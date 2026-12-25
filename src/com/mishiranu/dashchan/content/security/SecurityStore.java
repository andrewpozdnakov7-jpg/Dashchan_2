package com.mishiranu.dashchan.content.security;

import android.content.Context;
import android.os.Process;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import android.util.Base64;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import org.json.JSONObject;

/** Cross-process, atomic state; outside Android and manual application backups. */
public final class SecurityStore {
	public static final String ALLOW_SCREENSHOTS = "allow_screenshots";
	public static final String HIDE_PIP_VIDEO = "hide_pip_video";
	// Keep the persisted key and existing accessors: the user's previous choice now covers all notifications.
	public static final String HIDE_REPLY_TEXT_BACKGROUND = "hide_reply_text_background";

	public static boolean hideReplyTextInBackground(Context context) throws IOException {
		if (!com.mishiranu.dashchan.BuildConfig.ENABLE_APP_SECURITY_SETTINGS) return false;
		return update(context, s -> s.optBoolean(HIDE_REPLY_TEXT_BACKGROUND, true));
	}

	public static boolean shouldHideReplyText(Context context) {
		return shouldHideNotificationText(context);
	}

	/** One content-visibility policy for replies and all other app-owned notifications. */
	public static boolean shouldHideNotificationText(Context context) {
		if (!com.mishiranu.dashchan.BuildConfig.ENABLE_APP_SECURITY_SETTINGS) return false;
		try {
			return update(context, s -> {
				boolean enabled = authenticationMode(s) != null;
				boolean hidden = s.optBoolean(HIDE_REPLY_TEXT_BACKGROUND, true);
				return ReplyNotificationPrivacy.hide(enabled, hidden,
						!enabled || !hidden || SecuritySessionProvider.notificationForegroundUnlocked(context),
						s.optBoolean("reset_pending"));
			});
		} catch (IOException e) { return true; }
	}

	static void setHideReplyTextInBackground(Context context, boolean hidden,
			java.util.function.BooleanSupplier authorization) throws IOException {
		authorizedUpdate(context, authorization, s -> {
			if (authenticationMode(s) == null || s.optBoolean("reset_pending")) throw new IOException("Notification setting unavailable");
			s.put(HIDE_REPLY_TEXT_BACKGROUND, hidden); return null;
		});
		AppSecurity.notifyChanged(context);
	}

	public static boolean hidePipVideo(Context context) {
		if (!com.mishiranu.dashchan.BuildConfig.ENABLE_APP_SECURITY_SETTINGS) return false;
		try { return update(context, s -> s.optBoolean(HIDE_PIP_VIDEO, false)); }
		catch (IOException e) { return true; }
	}

	static void setHidePipVideo(Context context, boolean hidden,
			java.util.function.BooleanSupplier authorization) throws IOException {
		authorizedUpdate(context, authorization, s -> {
			if (authenticationMode(s) == null || s.optBoolean("reset_pending")) throw new IOException("PiP setting unavailable");
			s.put(HIDE_PIP_VIDEO, hidden); return null;
		});
		AppSecurity.notifyChanged(context);
	}
	private static final java.util.concurrent.locks.ReentrantLock MONITOR = new java.util.concurrent.locks.ReentrantLock();
	private static final String PIN_KEY = "slooop.app-lock.pin.v1";
	public interface Change<T> { T apply(JSONObject state) throws Exception; }
	/** Called only inside an authorized update; keep a new lock's defaults together. */
	static void clearProtectionConfiguration(JSONObject state) throws org.json.JSONException {
		state.remove("primary"); state.remove("additional");
		state.remove("biometric"); state.remove("biometric_alias"); state.remove(AuthenticationPolicy.KEY);
		state.remove("delete_downloads_uri"); state.remove("delete_downloads_label");
		state.remove(ALLOW_SCREENSHOTS); state.remove(HIDE_PIP_VIDEO); state.remove(HIDE_REPLY_TEXT_BACKGROUND);
		state.remove(ReauthenticationPolicy.KEY);
		state.put("unlocked", true);
	}
	public enum Result { PRIMARY, ADDITIONAL, FAILED, WAIT }
	private SecurityStore() {}

	public static File directory(Context context) {
		return new File(context.getNoBackupFilesDir(), "app-security-v1");
	}

	public static <T> T update(Context context, Change<T> change) throws IOException {
		return authorizedUpdate(context, () -> true, change);
	}

	public static <T> T authorizedUpdate(Context context, java.util.function.BooleanSupplier authorization,
			Change<T> change) throws IOException {
		boolean acquired;
		try { acquired = MONITOR.tryLock(250, java.util.concurrent.TimeUnit.MILLISECONDS); }
		catch (InterruptedException e) { Thread.currentThread().interrupt(); revokeAfterFailure(context); throw new IOException("Security operation interrupted"); }
		if (!acquired) { revokeAfterFailure(context); throw new IOException("Security storage busy"); }
		try {
			File directory = directory(context);
			if (!directory.isDirectory() && !directory.mkdirs()) {
				revokeAfterFailure(context);
				throw new IOException("Security storage unavailable");
			}
			AtomicFile file = new AtomicFile(new File(directory, "state.json"));
			try (RandomAccessFile mutex = new RandomAccessFile(new File(directory, "state.lock"), "rw");
					FileLock lock = acquireFileLock(mutex)) {
				if (!lock.isValid()) throw new IOException("Security lock unavailable");
				JSONObject state;
				byte[] previousBytes;
				// Never turn a corrupt security record into a disabled lock.
				if (file.getBaseFile().exists() || new File(directory, "state.json.bak").exists()) {
					previousBytes = SecurityStateCodec.read(file, SecurityStateCodec.LEGACY_READ_BYTES);
					state = SecurityStateCodec.decode(previousBytes);
				} else { state = new JSONObject(); previousBytes = "{}".getBytes(StandardCharsets.UTF_8); }
				if (!authorization.getAsBoolean()) throw new IOException("Authorization expired");
				String previousPrimary = state.optString("primary"), previousAdditional = state.optString("additional");
				int previousInterval = state.optInt(ReauthenticationPolicy.KEY, 0);
				String previousMode = state.optString(AuthenticationPolicy.KEY), previousBiometricAlias = state.optString("biometric_alias");
				boolean previousBiometric = state.optBoolean("biometric");
				long previousProfile = state.optLong("profile_generation");
				boolean hadVault = state.has(VaultKeys.FIELD);
				boolean wasTransferringVault = state.has(VaultExit.PENDING);
				boolean wasResetting = state.optBoolean("reset_pending");
				T result = change.apply(state);
				boolean finishingTransfer = wasTransferringVault && state.optBoolean(VaultExit.CLEANUP)
						&& !state.has(VaultExit.PENDING)
						&& previousProfile + 1 == state.optLong("profile_generation");
				if (hadVault && !state.has(VaultKeys.FIELD)
						&& !(wasResetting && state.optBoolean("reset_pending")) && !finishingTransfer) {
					throw new IOException("Protected key record cannot be removed");
				}
				if (hadVault && state.has(VaultKeys.FIELD) && (!previousMode.equals(state.optString(AuthenticationPolicy.KEY))
						|| !previousBiometricAlias.equals(state.optString("biometric_alias"))
						|| !previousPrimary.equals(state.optString("primary")) && !state.optBoolean("vault_rewrapped"))) {
					throw new IOException("Protected credential change requires key rewrap");
				}
				state.remove("vault_rewrapped");
				boolean revoke = !previousPrimary.equals(state.optString("primary")) || !previousAdditional.equals(state.optString("additional"))
						|| previousInterval != state.optInt(ReauthenticationPolicy.KEY, 0)
						|| !previousMode.equals(state.optString(AuthenticationPolicy.KEY))
						|| !previousBiometricAlias.equals(state.optString("biometric_alias"))
						|| previousBiometric != state.optBoolean("biometric") || previousProfile != state.optLong("profile_generation")
						|| state.optBoolean("reset_pending");
				if (revoke) {
					// Invalidate the independent key BEFORE writing: even a failed disk commit
					// cannot make the old receipt reusable after a later process restart.
					RememberedAuthentication.revoke(context);
					state.remove(RememberedAuthentication.KEY);
				}
				byte[] expected = SecurityStateCodec.encode(state); // BEFORE startWrite: failed size checks leave the old file intact.
				if (!Arrays.equals(previousBytes, expected)) {
					FileOutputStream output = null;
					try {
						output = file.startWrite();
						output.write(expected);
						output.getFD().sync();
						if (!authorization.getAsBoolean()) throw new IOException("Authorization expired");
						file.finishWrite(output);
						output = null;
						if (!Arrays.equals(expected, SecurityStateCodec.read(file, SecurityStateCodec.MAX_BYTES))) throw new IOException("Security state commit failed");
						if (revoke) SecuritySessionProvider.revoke(context);
						if (!previousPrimary.equals(state.optString("primary"))
								|| !previousMode.equals(state.optString(AuthenticationPolicy.KEY))) AppSecurity.notifyChanged(context);
					} catch (IOException e) {
						if (output != null) file.failWrite(output);
						throw e;
					}
				}
				return result;
			} catch (IOException e) { revokeAfterFailure(context); throw e; }
			catch (Exception e) { revokeAfterFailure(context); throw new IOException("Security operation failed", e); }
		} finally { MONITOR.unlock(); }
	}

	private static void revokeAfterFailure(Context context) {
		ProfileVault.close();
		SecuritySessionProvider.revoke(context);
		try { RememberedAuthentication.revoke(context); }
		catch (IOException ignored) { /* Authority remains locked; unreadable storage never authorizes. */ }
	}

	private static FileLock acquireFileLock(RandomAccessFile mutex) throws IOException {
		long end = SystemClock.elapsedRealtime() + 250;
		while (true) {
			FileLock lock = mutex.getChannel().tryLock();
			if (lock != null) return lock;
			if (SystemClock.elapsedRealtime() >= end) throw new IOException("Security storage busy");
			try { Thread.sleep(10); }
			catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Security operation interrupted"); }
		}
	}

	public static boolean enabled(Context context) throws IOException {
		if (!com.mishiranu.dashchan.BuildConfig.ENABLE_APP_SECURITY_SETTINGS) return false;
		return update(context, s -> authenticationMode(s) != null);
	}
	public static AuthenticationPolicy.Mode authenticationMode(JSONObject state) {
		return AuthenticationPolicy.read(state.has(AuthenticationPolicy.KEY) ? state.optString(AuthenticationPolicy.KEY) : null,
				state.has("primary"), state.optBoolean("biometric"));
	}
	public static AuthenticationPolicy.Mode authenticationMode(Context context) throws IOException {
		if (!com.mishiranu.dashchan.BuildConfig.ENABLE_APP_SECURITY_SETTINGS) return null;
		return update(context, SecurityStore::authenticationMode);
	}

	public static boolean pending(Context context) throws IOException {
		if (!com.mishiranu.dashchan.BuildConfig.ENABLE_APP_SECURITY_SETTINGS) return false;
		return update(context, s -> s.optBoolean("reset_pending"));
	}

	public static boolean screenCaptureBlocked(Context context) {
		if (!com.mishiranu.dashchan.BuildConfig.ENABLE_APP_SECURITY_SETTINGS) return false;
		try {
			return update(context, s -> ScreenCapturePolicy.blocked(authenticationMode(s) != null, s.optBoolean("reset_pending"),
					SecuritySessionProvider.isUnlocked(context), s.optBoolean(ALLOW_SCREENSHOTS, false)));
		} catch (IOException e) { return true; }
	}

	/** Read-only approval for all app-owned windows during the temporary design period. */
	static boolean designCaptureAllowed(Context context) {
		if (!com.mishiranu.dashchan.BuildConfig.ENABLE_APP_SECURITY_SETTINGS) return false;
		try {
			return update(context, s -> ScreenCapturePolicy.designAllowed(
					com.mishiranu.dashchan.BuildConfig.VERSION_NAME, authenticationMode(s) != null,
					s.optBoolean(ALLOW_SCREENSHOTS, false)));
		} catch (IOException e) { return false; }
	}

	static void setScreenshotsAllowed(Context context, boolean allowed,
			java.util.function.BooleanSupplier authorization) throws IOException {
		authorizedUpdate(context, authorization, s -> {
			if (authenticationMode(s) == null || s.optBoolean("reset_pending")) throw new IOException("Capture setting unavailable");
			s.put(ALLOW_SCREENSHOTS, allowed);
			return null;
		});
		AppSecurity.notifyChanged(context);
	}

	private static boolean locked(Context context, JSONObject state) {
		return state.optBoolean("reset_pending") || state.has(VaultExit.PENDING) || state.has(VaultExit.CLEANUP)
				|| authenticationMode(state) != null
				&& (!SecuritySessionProvider.isUnlocked(context) || ProfileVault.uiKeyMissing());
	}

	public static boolean locked(Context context) {
		if (!com.mishiranu.dashchan.BuildConfig.ENABLE_APP_SECURITY_SETTINGS) return false;
		try { return update(context, state -> locked(context, state)); }
		catch (IOException e) { return true; }
	}

	public static boolean canExportArchive(Context context, long generation) {
		if (!com.mishiranu.dashchan.BuildConfig.ENABLE_APP_SECURITY_SETTINGS) return generation == 0;
		try {
			return update(context, state -> generation == state.optLong("profile_generation") && !locked(context, state));
		} catch (IOException e) { return false; }
	}

	static String pinAlias(Context context) throws GeneralSecurityException {
		String actual = directory(context).getAbsolutePath();
		String production = directory(context.getApplicationContext()).getAbsolutePath();
		if (actual.equals(production)) return PIN_KEY;
		// ContextWrapper test sandboxes must never share the real installation's verifier key.
		byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(actual.getBytes(StandardCharsets.UTF_8));
		StringBuilder suffix = new StringBuilder();
		for (byte value : digest) suffix.append(String.format(java.util.Locale.US, "%02x", value & 255));
		return PIN_KEY + ".test." + suffix;
	}
	private static Mac pinMac(Context context) throws GeneralSecurityException, IOException {
		String alias = pinAlias(context);
		KeyStore store = KeyStore.getInstance("AndroidKeyStore");
		store.load(null);
		if (!store.containsAlias(alias)) {
			KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore");
			generator.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
					.setDigests(KeyProperties.DIGEST_SHA256).build());
			generator.generateKey();
		}
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init((SecretKey) store.getKey(alias, null));
		return mac;
	}

	public static boolean usesPassword(Context context) throws IOException {
		return update(context, SecurityStore::hasPassword);
	}

	public static boolean hasPassword(JSONObject state) {
		JSONObject primary = state.optJSONObject("primary");
		return primary != null && primary.optBoolean("password");
	}

	private static JSONObject credential(Context context, char[] pin) throws Exception {
		byte[] salt = PinCredential.salt();
		byte[] derived = PinCredential.derive(pin, salt);
		try { return new JSONObject().put("version", 1).put("iterations", PinCredential.ITERATIONS)
				.put("salt", encode(salt)).put("verifier", encode(pinMac(context).doFinal(derived))); }
		finally { Arrays.fill(derived, (byte) 0); }
	}

	private static boolean matches(Context context, JSONObject record, char[] pin) throws Exception {
		if (record == null) return false;
		if (record.optInt("version") != 1 || record.optInt("iterations") != PinCredential.ITERATIONS) throw new IOException("Unsupported credential record");
		byte[] derived = PinCredential.derive(pin, Base64.decode(record.getString("salt"), Base64.NO_WRAP));
		try { return PinCredential.equal(pinMac(context).doFinal(derived), Base64.decode(record.getString("verifier"), Base64.NO_WRAP)); }
		finally { Arrays.fill(derived, (byte) 0); }
	}

	public static Result verify(Context context, char[] pin, boolean primaryOnly) throws IOException {
		JSONObject snapshot = update(context, s -> {
			if (s.optBoolean("reset_pending") && !primaryOnly || delayed(context, s)) return null;
			return new JSONObject(s.toString());
		});
		if (snapshot == null) return Result.WAIT;
		final boolean primary, additional;
		try {
			// Expensive derivation must never hold a lock needed by main-thread lifecycle gates.
			AuthenticationPolicy.Mode mode = authenticationMode(snapshot);
			primary = mode != null && mode.pin && (PinCredential.isValid(pin) || PinCredential.password(pin))
					&& matches(context, snapshot.optJSONObject("primary"), pin);
			additional = !primaryOnly && PinCredential.isValid(pin) && matches(context, snapshot.optJSONObject("additional"), pin);
		} catch (Exception e) { throw new IOException("Credential verification unavailable"); }
		return update(context, s -> {
			if (s.optBoolean("reset_pending") && !primaryOnly || delayed(context, s)
					|| !sameCredentials(snapshot, s)) return Result.WAIT;
			if (primary || additional) {
				s.remove("failures"); s.remove("retry_wall"); s.remove("retry_elapsed"); s.remove("retry_boot");
				return additional ? Result.ADDITIONAL : Result.PRIMARY;
			}
			int failures = Math.min(30, s.optInt("failures") + 1);
			s.put("failures", failures);
			if (failures >= 5) {
				long delay = PinRetryPolicy.delayForFailures(failures);
				s.remove("retry_wall");
				s.put("retry_elapsed", SystemClock.elapsedRealtime() + delay).put("retry_boot", bootCount(context));
			}
			return Result.FAILED;
		});
	}

	private static boolean sameCredentials(JSONObject first, JSONObject second) {
		return first.optString("primary").equals(second.optString("primary"))
				&& first.optString("additional").equals(second.optString("additional"))
				&& first.optString(AuthenticationPolicy.KEY).equals(second.optString(AuthenticationPolicy.KEY))
				&& first.optBoolean("biometric") == second.optBoolean("biometric")
				&& first.optString("biometric_alias").equals(second.optString("biometric_alias"));
	}

	private static boolean delayed(Context context, JSONObject s) throws org.json.JSONException {
		if (!s.has("retry_elapsed")) return false;
		int boot = bootCount(context);
		if (boot < 0) throw new IllegalStateException("Boot counter unavailable");
		long now = SystemClock.elapsedRealtime();
		if (s.optInt("retry_boot", -1) != boot) {
			// The elapsed clock restarts at boot. Persist the new anchor once, so every
			// later verification in this boot sees the same bounded deadline.
			s.put("retry_boot", boot).put("retry_elapsed", now + PinRetryPolicy.delayForFailures(s.optInt("failures")));
		}
		s.remove("retry_wall");
		return PinRetryPolicy.remaining(s.optLong("retry_elapsed"), now) > 0;
	}

	private static int bootCount(Context context) {
		return android.provider.Settings.Global.getInt(context.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, -1);
	}

	public static void setPin(Context context, char[] pin, boolean additional) throws IOException {
		setPin(context, pin, additional, () -> true);
	}

	public static void setPin(Context context, char[] pin, boolean additional,
			java.util.function.BooleanSupplier authorization) throws IOException {
		JSONObject snapshot = authorizedUpdate(context, authorization, s -> {
			JSONObject primary = s.optJSONObject("primary");
			boolean password = !additional && PinCredential.password(pin)
					&& (s.has(VaultKeys.FIELD) || primary != null && primary.optBoolean("password"));
			if (!password && !PinCredential.isValid(pin) || additional && authenticationMode(s) == null || s.optBoolean("reset_pending")) throw new IOException("Invalid PIN");
			pinMac(context); // Serialize only initial Keystore key creation, never PBKDF2.
			return new JSONObject(s.toString());
		});
		final JSONObject candidate, replacement;
		try {
			if (matches(context, snapshot.optJSONObject(additional ? "primary" : "additional"), pin)) throw new IOException("PINs must differ");
			candidate = credential(context, pin);
			if (PinCredential.password(pin)) candidate.put("password", true);
			replacement = !additional && snapshot.has(VaultKeys.FIELD) ? ProfileVault.rewrap(context, pin) : null;
		} catch (Exception e) { throw new IOException("Credential setup unavailable"); }
		authorizedUpdate(context, authorization, s -> {
			if (!sameCredentials(snapshot, s) || s.optBoolean("reset_pending")) throw new IOException("Security settings changed");
			if (replacement != null) {
				JSONObject vault = s.getJSONObject(VaultKeys.FIELD);
				if (!vault.getString("id").equals(replacement.getString("id"))) throw new IOException("Profile changed");
				vault.put("salt", replacement.getString("salt")).put("pin", replacement.getString("pin"));
				s.put("vault_rewrapped", true);
			}
			s.put(additional ? "additional" : "primary", candidate);
			return null;
		});
	}
	static JSONObject preparePrimaryCredential(Context context, char[] pin,
			java.util.function.BooleanSupplier authorization) throws IOException {
		JSONObject snapshot = authorizedUpdate(context, authorization, s -> {
			if (!PinCredential.isValid(pin) || s.optBoolean("reset_pending")) throw new IOException("Invalid PIN");
			pinMac(context); return new JSONObject(s.toString());
		});
		try {
			if (matches(context, snapshot.optJSONObject("additional"), pin)) throw new IOException("PINs must differ");
			return credential(context, pin);
		} catch (Exception e) { throw new IOException("Credential setup unavailable"); }
	}
	static void commitAuthenticationMode(Context context, AuthenticationPolicy.Mode mode, JSONObject primary,
			BiometricAttempt biometric, java.util.function.BooleanSupplier authorization) throws IOException {
		authorizedUpdate(context, authorization, s -> {
			if (mode == null || s.optBoolean("reset_pending")) throw new IOException("Authentication mode unavailable");
			if (mode.pin && primary == null && !s.has("primary")) throw new IOException("Main PIN required");
			if (mode.biometric) {
				if (biometric == null) throw new IOException("Biometric proof required");
				s.put("biometric_alias", biometric.retainForCommit());
				BiometricAttempt.activeAlias(context, s); // Reject another sandbox/install's key reference.
			} else s.remove("biometric_alias");
			if (mode.pin) { if (primary != null) s.put("primary", primary); }
			else s.remove("primary");
			s.put("biometric", mode.biometric).put(AuthenticationPolicy.KEY, mode.value);
			return null;
		});
	}

	public static void unlock(Context context) throws IOException {
		unlock(context, SecuritySessionProvider.generation(context));
	}
	static boolean consumeEmptyProfileToken(Context context, String token, long lease) throws IOException {
		boolean consumed = authorizedUpdate(context,
				() -> lease >= 0 && lease == SecuritySessionProvider.generation(context), s -> {
			int boot = bootCount(context);
			if (!s.optBoolean("reset_pending") && token != null && token.equals(s.optString("empty_launch"))
					&& boot >= 0 && boot == s.optInt("empty_launch_boot", -1)
					&& s.optLong("empty_launch_generation", -1) == s.optLong("profile_generation")
					&& SystemClock.elapsedRealtime() <= s.optLong("empty_launch_until")) {
				s.remove("empty_launch"); return true;
			}
			return false;
		});
		if (consumed) unlock(context, lease);
		return consumed;
	}
	public static void unlock(Context context, long generation) throws IOException {
		unlock(context, generation, false, -1);
	}
	/** Only call after accepted PRIMARY/biometric verification, never for an empty-profile receipt. */
	static void authenticatedUnlock(Context context, long generation) throws IOException {
		authenticatedUnlock(context, generation, SystemClock.elapsedRealtime());
	}
	static void authenticatedUnlock(Context context, long generation, long authenticatedAt) throws IOException {
		if (authenticatedAt < 0 || authenticatedAt > SystemClock.elapsedRealtime()) throw new IOException("Invalid authentication time");
		unlock(context, generation, true, authenticatedAt);
	}
	private static void unlock(Context context, long generation, boolean authenticated, long authenticatedAt) throws IOException {
		Integer minutes = authorizedUpdate(context, () -> generation >= 0 && generation == SecuritySessionProvider.generation(context), s -> {
			if (s.optBoolean("reset_pending")) return null;
			// A limited session must work after ENOSPC. Do not write a persistent unlock receipt.
			if (authenticated && s.has(VaultKeys.FIELD) && ProfileVault.migrating())
				return ReauthenticationPolicy.normalize(s.optInt(ReauthenticationPolicy.KEY, 0));
			s.put("unlocked", true); s.remove("empty_launch");
			if (authenticated && !ProfileVault.migrating()) RememberedAuthentication.save(context, s, authenticatedAt);
			else { s.remove(RememberedAuthentication.KEY); RememberedAuthentication.revoke(context); }
			return ReauthenticationPolicy.normalize(s.optInt(ReauthenticationPolicy.KEY, 0));
		});
		if (minutes != null) {
			if (authenticated) {
				SecuritySessionProvider.grantAuthenticated(context, generation, minutes, authenticatedAt);
				ProfileVault.interval(minutes);
				AppSecurity.watchIdle();
			}
			else SecuritySessionProvider.grant(context, generation);
		}
	}

	/** Settings continuation after fresh PRIMARY, or strong biometrics in BIOMETRIC_ONLY, plus foreground guards. */
	static void restoreSettingsSession(Context context, long verifiedLease) throws IOException {
		authenticatedUnlock(context, verifiedLease);
		if (!SecuritySessionProvider.isUnlocked(context)) throw new IOException("Authorization unavailable");
	}

	public static void lock(Context context) throws IOException {
		ProfileVault.close();
		SecuritySessionProvider.revoke(context); // Revoke before disk I/O can fail.
		update(context, s -> {
			// Serialize against a concurrent fresh authentication as well.
			SecuritySessionProvider.revoke(context); RememberedAuthentication.revoke(context);
			s.remove(RememberedAuthentication.KEY); return null;
		});
	}
	/** Screen-off closes RAM access and starts one bounded absence, even before onStop. */
	static void suspend(Context context) {
		try { rememberBackground(context, SecuritySessionProvider.suspend(context)); }
		catch (IOException ignored) { /* Failed writes revoke the receipt and remain locked. */ }
	}
	private static void rememberBackground(Context context, SecuritySessionProvider.BackgroundGrant grant) throws IOException {
		if (grant == null) return; // Duplicate inactive callbacks must not slide the deadline.
		long vaultDeadline = ProfileVault.backgroundDeadline();
		authorizedUpdate(context, () -> SecuritySessionProvider.canRememberBackground(context, grant), s -> {
			if (s.has(VaultKeys.FIELD)) {
				RememberedAuthentication.keepVaultDeadline(context, s, grant.at, vaultDeadline);
			} else {
				RememberedAuthentication.startBackgroundInterval(context, s, grant.at);
			}
			return null;
		});
	}

	public static void processStarted(Context context, boolean main) throws IOException {
		// A process restart closes RAM access, but is NOT a manual lock or a reboot.
		if (main) SecuritySessionProvider.suspend(context);
		SecuritySessionProvider.foreground(context, false);
	}

	public static void foreground(Context context, boolean active) throws IOException {
		if (active) {
			android.os.PowerManager power = context.getSystemService(android.os.PowerManager.class);
			if (power == null || !power.isInteractive()) return;
		}
		SecuritySessionProvider.BackgroundGrant background = SecuritySessionProvider.foreground(context, active);
		if (ProfileVault.enabled() && com.mishiranu.dashchan.content.MainApplication.getInstance() != null
				&& com.mishiranu.dashchan.content.MainApplication.getInstance().isMainProcess()) ProfileVault.visibility(active);
		if (!active) rememberBackground(context, background);
		if (active) {
			long lease = SecuritySessionProvider.generation(context);
			if (SecuritySessionProvider.isUnlocked(context)) return; // No surprise timeout while actively reading.
			RememberedAuthentication receipt = authorizedUpdate(context,
					() -> lease >= 0 && lease == SecuritySessionProvider.generation(context),
					s -> RememberedAuthentication.read(context, s));
			if (receipt != null && !ProfileVault.uiKeyMissing()) SecuritySessionProvider.restore(context, lease, receipt.minutes, receipt.authenticatedAt);
		}
	}

	static String encode(byte[] bytes) { return Base64.encodeToString(bytes, Base64.NO_WRAP); }
}
