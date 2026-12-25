package com.mishiranu.dashchan.content.security;

import static com.mishiranu.dashchan.content.security.PrivacyResetFiles.clearChildren;
import static com.mishiranu.dashchan.content.security.PrivacyResetFiles.delete;

import android.app.ActivityManager;
import android.app.NotificationManager;
import android.app.job.JobScheduler;
import android.content.Context;
import android.os.Process;
import com.mishiranu.dashchan.BuildConfig;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.util.List;
import java.util.Map;

/** Internal reset precedes application startup; optional approved SAF cleanup runs in the reset process. */
public final class PrivacyReset {
	private PrivacyReset() {}
	public enum RecoveryState { RESET_PENDING, COMPLETED_RECEIPT, NORMAL_START }

	public static RecoveryState recoveryState(Context context) throws IOException {
		if (!BuildConfig.ENABLE_APP_SECURITY_SETTINGS) return RecoveryState.NORMAL_START;
		return SecurityStore.update(context, s -> recoveryState(s,
				android.provider.Settings.Global.getInt(context.getContentResolver(),
						android.provider.Settings.Global.BOOT_COUNT, -1)));
	}

	static RecoveryState recoveryState(org.json.JSONObject state, int boot) {
		if (state.optBoolean("reset_pending")) return RecoveryState.RESET_PENDING;
		if (hasReceipt(state, boot)) return RecoveryState.COMPLETED_RECEIPT;
		return RecoveryState.NORMAL_START;
	}

	private static boolean hasReceipt(org.json.JSONObject state, int boot) {
		return state.has("empty_launch") && boot >= 0 && boot == state.optInt("empty_launch_boot", -1)
				&& state.optLong("empty_launch_generation", -1) == state.optLong("profile_generation");
	}

	/** Called in the recovery worker after stopping the gated main process. Null means normal PIN startup. */
	static String launchToken(Context context) throws IOException {
		return SecurityStore.update(context, s -> {
			if (s.optBoolean("reset_pending")) throw new IOException("Profile cleanup is still pending");
			int boot = android.provider.Settings.Global.getInt(context.getContentResolver(),
					android.provider.Settings.Global.BOOT_COUNT, -1);
			return hasReceipt(s, boot) && android.os.SystemClock.elapsedRealtime() <= s.optLong("empty_launch_until")
					? s.getString("empty_launch") : null;
		});
	}

	public static boolean requiresRecovery(Context context) {
		if (!BuildConfig.ENABLE_APP_SECURITY_SETTINGS) return false;
		try {
			return SecurityStore.update(context, state -> state.optBoolean("reset_pending")
					|| state.has(VaultExit.PENDING) || state.has(VaultExit.CLEANUP));
		} catch (IOException e) {
			// No normal stores/providers/components on an unreadable recovery record.
			return true;
		}
	}

	public static void run(Context context) throws IOException {
		run(context, false);
	}

	private static void run(Context context, boolean bootstrap) throws IOException {
		File security = SecurityStore.directory(context);
		try (RandomAccessFile mutex = new RandomAccessFile(new File(security, "reset.lock"), "rw");
				FileLock lock = mutex.getChannel().lock()) {
			if (!SecurityStore.pending(context)) return;
			stopOtherProcesses(context);
			// The reset record is already durable. Destroy the only device wrapper before
			// touching any cache or archive, even when a removable volume is unavailable.
			ProfileVault.reset(context);
			try { HiddenThreadSecrets.clear(context); }
			catch (Exception e) { throw new IOException("Cannot clear HiddenThread data", e); }
			if (!bootstrap) {
				ActivityManager manager = context.getSystemService(ActivityManager.class);
				if (manager == null) throw new IOException("Cannot clear application tasks");
				for (ActivityManager.AppTask task : manager.getAppTasks()) {
					ActivityManager.RecentTaskInfo info = task.getTaskInfo();
					if (info.baseActivity == null || !PrivacyResetActivity.class.getName().equals(info.baseActivity.getClassName())) {
						task.finishAndRemoveTask();
					}
				}
			}
			if (!SecurityStore.update(context, s -> s.optBoolean("reset_local_done"))) {
			JobScheduler scheduler = context.getSystemService(JobScheduler.class);
			if (scheduler != null) scheduler.cancelAll();
			NotificationManager notifications = context.getSystemService(NotificationManager.class);
			AppSecurity.clearNotificationContents();
			if (notifications != null) notifications.cancelAll();
			preservePresentationPreferences(context);
			File data = context.getDataDir().getCanonicalFile();
			// Writers are stopped. Remember uncertainty before deleting the private journal.
			// A temporary document outside the approved tree is never a reset deletion target.
			if (hasInterruptedTransfers(new File(data, "shared_prefs"))) {
				SecurityStore.update(context, s -> {
					if (!s.optBoolean("reset_pending")) throw new IOException("Reset no longer pending");
					ExternalCleanupLedger.noteInterruptedTransfers(s);
					return null;
				});
			}
			// Every target is inside app-owned storage. No URI traversal and no symlink following.
			clearChildren(new File(data, "databases"), name -> false);
			clearChildren(new File(data, "shared_prefs"), name -> "preferences.xml".equals(name) || "startup-notices.xml".equals(name));
			File files = context.getFilesDir();
			clearChildren(files, name -> "storage".equals(name) || "translation".equals(name) || "wallpapers".equals(name));
			clearChildren(new File(files, "storage"), PrivacyResetPolicy::keepStorageFile);
			clearChildren(new File(files, "translation"), name -> "models".equals(name));
			clearChildren(context.getNoBackupFilesDir(), name -> "app-security-v1".equals(name));
			clearChildren(context.getCacheDir(), name -> false);
			for (File cache : context.getExternalCacheDirs()) {
				if (cache == null) throw new IOException("Application external storage unavailable");
				clearChildren(cache, name -> false);
			}
			for (File external : context.getExternalFilesDirs(null)) {
				if (external == null) throw new IOException("Application external storage unavailable");
				// This is the application's own temporary WebView screenshot, not downloaded media.
				if (external != null) {
					delete(new File(external, "webview.png"));
					// AdvancedPreferences reads cookies from this app-owned legacy file.
					for (String name : new String[]{"advanced.json", "advanced.json.bak", "advanced.json.backup"}) {
						delete(new File(external, name));
					}
				}
			}
			File[] root = data.listFiles();
			if (root == null) throw new IOException("Cannot enumerate application storage");
			for (File entry : root) {
				if (entry.getName().startsWith("app_webview")) delete(entry);
			}
			for (File cache : context.getExternalCacheDirs()) {
				if (cache == null) continue;
				File parent = cache.getParentFile();
				if (parent != null) { delete(new File(parent, "logs")); delete(new File(parent, "errors")); }
			}
				SecurityStore.update(context, s -> { s.put("reset_local_done", true); return null; });
			}
			// The internal profile is now empty. Allow the UI to present a retry/recovery screen
			// rather than crash forever when a removable SD card or SAF permission is unavailable.
			if (bootstrap) return;
			String tree = SecurityStore.update(context, s -> s.optString("reset_tree", null));
			if (tree != null) {
				DownloadTreeCleanup.clear(context, tree);
				SecurityStore.update(context, s -> { resolveExternalCleanup(s, tree, false); return null; });
			}
			complete(context);
		}
	}

	// Persist the outcome and retire the request in the same security-state write.
	// A restart before grant release must never turn a warning into a new delete request.
	static void resolveExternalCleanup(org.json.JSONObject state, String tree, boolean skipped)
			throws IOException, org.json.JSONException {
		if (!state.optBoolean("reset_pending") || !state.optBoolean("reset_local_done")
				|| tree == null || tree.isEmpty() || !tree.equals(state.optString("reset_tree", null))) {
			throw new IOException("No matching external cleanup");
		}
		if (skipped) ExternalCleanupLedger.skipped(state, tree);
		else ExternalCleanupLedger.cleared(state, tree);
		state.remove("reset_tree");
	}

	static void skipExternalCleanup(Context context, java.util.function.BooleanSupplier authorization,
			BiometricAttempt biometric) throws IOException {
		// Serialize the decision with run(), including the provider call outside the state lock.
		try (RandomAccessFile mutex = new RandomAccessFile(new File(SecurityStore.directory(context), "reset.lock"), "rw");
				FileLock lock = mutex.getChannel().lock()) {
			SecurityStore.authorizedUpdate(context, authorization, s -> {
				AuthenticationPolicy.Mode mode = SecurityStore.authenticationMode(s);
				if (biometric != null) {
					if (mode != AuthenticationPolicy.Mode.BIOMETRIC_ONLY || !biometric.matchesCurrent(context, s)) {
						throw new IOException("Recovery credential changed");
					}
				} else if (mode == null || !mode.pin) throw new IOException("Recovery credential changed");
				resolveExternalCleanup(s, s.optString("reset_tree", null), true);
				return null;
			});
		}
	}

	private static boolean readyToComplete(org.json.JSONObject state) {
		return state.optBoolean("reset_pending") && state.optBoolean("reset_local_done") && !state.has("reset_tree");
	}

	public static void complete(Context context) throws IOException {
		complete(context, () -> true);
	}
	static void complete(Context context, java.util.function.BooleanSupplier authorization) throws IOException {
			if (!authorization.getAsBoolean()) throw new IOException("Recovery authorization expired");
			if (!SecurityStore.update(context, PrivacyReset::readyToComplete)) throw new IOException("Profile cleanup is incomplete");
			for (android.content.UriPermission permission : context.getContentResolver().getPersistedUriPermissions()) {
				if (!authorization.getAsBoolean()) throw new IOException("Recovery authorization expired");
				int flags = (permission.isReadPermission() ? android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION : 0)
						| (permission.isWritePermission() ? android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION : 0);
				if (flags != 0) context.getContentResolver().releasePersistableUriPermission(permission.getUri(), flags);
			}
			SecurityStore.authorizedUpdate(context, authorization, s -> {
				if (!readyToComplete(s)) throw new IOException("Profile cleanup is incomplete");
				s.remove("foreground"); s.put("unlocked", false);
				s.put("empty_launch", SecurityStore.encode(PinCredential.salt()));
				s.put("empty_launch_generation", s.optLong("profile_generation"));
				s.put("empty_launch_boot", android.provider.Settings.Global.getInt(context.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, -1));
				s.put("empty_launch_until", android.os.SystemClock.elapsedRealtime() + 60_000);
				s.remove("reset_pending"); s.remove("reset_local_done"); s.remove("reset_tree");
				s.remove("delete_downloads_uri"); s.remove("delete_downloads_label");
				return null;
			});
	}

	static void stopOtherProcesses(Context context) throws IOException {
		ActivityManager manager = context.getSystemService(ActivityManager.class);
		List<ActivityManager.RunningAppProcessInfo> processes = manager != null ? manager.getRunningAppProcesses() : null;
		if (processes == null) throw new IOException("Cannot stop application writers");
		for (ActivityManager.RunningAppProcessInfo process : processes) {
			if (process.uid == Process.myUid() && process.pid != Process.myPid()
					&& (process.processName.equals(context.getPackageName())
					|| process.processName.startsWith(context.getPackageName() + ":"))) {
				Process.killProcess(process.pid);
				// Do not proceed while a killed writer still has files open.
				long end = android.os.SystemClock.elapsedRealtime() + 5000;
				while (new File("/proc/" + process.pid).exists()) {
					if (android.os.SystemClock.elapsedRealtime() >= end) throw new IOException("Application writer still running");
					android.os.SystemClock.sleep(20);
				}
			}
		}
	}

	static boolean hasInterruptedTransfers(File preferences) {
		File journal = new File(preferences, chan.util.DataFile.TRANSFER_PREFERENCES + ".xml");
		try {
			// An unfinished preferences commit is ambiguous. Do not recover, rewrite or
			// follow any of those files just to decide whether to display a warning.
			if (java.nio.file.Files.isSymbolicLink(preferences.toPath())) return true;
			for (String suffix : List.of(".bak", ".new")) {
				if (!java.nio.file.Files.notExists(new File(journal.getPath() + suffix).toPath(),
						java.nio.file.LinkOption.NOFOLLOW_LINKS)) return true;
			}
			if (java.nio.file.Files.notExists(journal.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return false;
			if (!java.nio.file.Files.isRegularFile(journal.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return true;
			boolean[] found = {false};
			PresentationPreferencesFile.read(new android.util.AtomicFile(journal), key -> {
				found[0] = true;
				return false; // Do not collect names, URIs or preference values.
			});
			return found[0];
		} catch (IOException | RuntimeException e) {
			return true;
		}
	}

	private static void preservePresentationPreferences(Context context) throws IOException {
		// Called only after stopOtherProcesses: no normal preference writers remain.
		// A live :security session provider may outlast several resets. Do not ask
		// Context.getSharedPreferences() for its stale process-cached map here.
		File directory = new File(context.getDataDir(), "shared_prefs");
		Map<String, Object> forced = new java.util.LinkedHashMap<>();
		for (String key : new String[]{"track_my_posts", "reply_push_enabled", "background_reply_check", "tracked_replies_local_check"}) {
			forced.put(key, false);
		}
		forced.put("watcher_refresh_interval", 0);
		PresentationPreferencesFile.retainProfile(new File(directory, "preferences.xml"), forced);
		if (BuildConfig.ENABLE_EXPERIMENTAL_INTERFACE_MOTION) {
			// A lambda body becomes a synthetic method even when this branch is folded
			// away for F-Droid. Bind a method reference instead, keeping notice keys
			// entirely inside the distribution-gated branch.
			java.util.Set<String> noticeKeys = new java.util.HashSet<>(java.util.Arrays.asList(
					"material3-acknowledgements", "material3-default-design-acknowledgements-v1"));
			PresentationPreferencesFile.retain(new File(directory, "startup-notices.xml"),
					noticeKeys::contains, java.util.Collections.emptyMap());
		}
	}
}
