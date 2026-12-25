package com.mishiranu.dashchan.content;

import android.app.ActivityManager;
import android.app.Application;
import android.app.NotificationManager;
import android.content.Context;
import android.content.res.Configuration;
import android.database.sqlite.SQLiteDatabase;
import android.os.Process;
import android.webkit.WebView;
import androidx.work.WorkManager;
import chan.content.ChanManager;
import chan.http.HttpClient;
import chan.util.CommonUtils;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.database.ChanDatabase;
import com.mishiranu.dashchan.content.database.CommonDatabase;
import com.mishiranu.dashchan.content.database.PagesDatabase;
import com.mishiranu.dashchan.content.net.UserAgentProvider;
import com.mishiranu.dashchan.content.push.ReplyPushManager;
import com.mishiranu.dashchan.content.service.BackgroundWatcherWorker;
import com.mishiranu.dashchan.content.security.AppSecurity;
import com.mishiranu.dashchan.content.security.PrivacyReset;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailCache;
import com.mishiranu.dashchan.util.IOUtils;
import com.mishiranu.dashchan.util.Logger;
import com.mishiranu.dashchan.util.PerformanceDiagnostics;
import java.io.File;
import java.util.List;

public class MainApplication extends Application {
	private static final String PROCESS_WEB_VIEW = "webview";
	private static final String PROCESS_TRANSLATION = "translation";
	private static final String PROCESS_PRIVATE_BROWSER = "private_browser";
	private static final String KEY_REMOVED_AUTO_BUMP_CLEANUP = "removed_auto_bump_cleanup";

	private static MainApplication instance;

	public MainApplication() {
		instance = this;
	}

	private boolean checkProcess(String suffix) {
		return CommonUtils.equals(suffix, processSuffix);
	}

	public boolean isMainProcess() {
		return checkProcess(null);
	}

	public boolean isPrivateBrowserProcess() {
		return checkProcess(PROCESS_PRIVATE_BROWSER);
	}

	private String processSuffix;
	private boolean securityRecoveryProcess;
	public boolean isSecurityRecoveryProcess() { return securityRecoveryProcess; }

	@Override
	protected void attachBaseContext(Context base) {
		super.attachBaseContext(base);
		// Before ContentProviders, database singletons, WorkManager and cached preferences.
		if (!Application.getProcessName().endsWith(":security")) {
			securityRecoveryProcess = PrivacyReset.requiresRecovery(base);
			if (!securityRecoveryProcess) {
				com.mishiranu.dashchan.content.security.ProfileVault.boot(base);
				if (Application.getProcessName().equals(base.getPackageName())) {
					securityRecoveryProcess = !com.mishiranu.dashchan.content.security.ProfileVault.discardAbandonedTransfer(base);
				}
			}
		}
	}

	@Override
	public void onCreate() {
		super.onCreate();
		if (securityRecoveryProcess) return;

		String processName = Application.getProcessName();
		if (StringUtils.isEmpty(processName)) {
			ActivityManager activityManager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
			List<ActivityManager.RunningAppProcessInfo> processes = activityManager != null
					? activityManager.getRunningAppProcesses() : null;
			if (processes != null) {
				int pid = Process.myPid();
				for (ActivityManager.RunningAppProcessInfo process : processes) {
					if (process.pid == pid) {
						processName = process.processName;
						break;
					}
				}
			}
		}
		if (!StringUtils.isEmpty(processName)) {
			int index = processName.indexOf(':');
			if (index >= 0) {
				processSuffix = StringUtils.nullIfEmpty(processName.substring(index + 1));
			}
		}
		if (isIsolatedWebViewProcess()) {
			WebView.setDataDirectorySuffix(processSuffix);
		}
		if (checkProcess("security")) return;
		com.mishiranu.dashchan.util.NetworkActivityDiagnostics.install(this, isMainProcess(), super.getCacheDir());
		if (isMainProcess() || isPrivateBrowserProcess()) AppSecurity.install(this, isMainProcess());
		if (isMainProcess() || isPrivateBrowserProcess() || checkProcess(PROCESS_TRANSLATION)) {
			com.mishiranu.dashchan.util.CrashReports.install(this, isMainProcess());
		}

		if (isMainProcess()) {
			Logger.init(this);
			com.mishiranu.dashchan.util.ScreenDiagnostics.install(this);
			FontManager.register(this);
			LauncherIconManager.apply(this, Preferences.getApplicationName());
			UserAgentProvider.initialize();
			PerformanceDiagnostics.run("startup.ChanManager", () -> ChanManager.getInstance());
			PerformanceDiagnostics.run("startup.HttpClient", () -> HttpClient.getInstance());
			PerformanceDiagnostics.run("startup.CommonDatabase", () -> CommonDatabase.getInstance());
			DataRetention.install();
			PerformanceDiagnostics.run("startup.PagesDatabase", () -> PagesDatabase.getInstance());
			PerformanceDiagnostics.run("startup.ChanDatabase", () -> ChanDatabase.getInstance());
			PerformanceDiagnostics.run("startup.CacheManager", () -> CacheManager.getInstance());
			PerformanceDiagnostics.run("startup.loadLibraries", () -> ChanManager.getInstance().loadLibraries());
			com.mishiranu.dashchan.content.service.WatcherSiteAvailability.install();
			BackgroundWatcherWorker.restoreSchedule(this);
			ReplyPushManager.restore(this);
			cleanupRemovedAutoBump();
		} else if (isIsolatedWebViewProcess()) {
			IOUtils.deleteRecursive(getIsolatedWebViewCacheDir());
			if (isPrivateBrowserProcess()) {
				UserAgentProvider.initialize();
			}
		}
	}

	@Override
	public void onConfigurationChanged(Configuration newConfig) {
		super.onConfigurationChanged(newConfig);
		if (securityRecoveryProcess) return;
		if (isMainProcess()) {
			com.mishiranu.dashchan.util.CrashReports.record(
					com.mishiranu.dashchan.util.CrashReports.Event.CONFIGURATION_CHANGED);
			LocaleManager.getInstance().onConfigurationChanged(newConfig);
		}
	}

	@Override
	public void onTrimMemory(int level) {
		super.onTrimMemory(level);
		if (securityRecoveryProcess) return;
		if (isMainProcess()) {
			com.mishiranu.dashchan.util.CrashReports.recordMemoryTrim(level);
			// PreviewMemoryPolicy owns the single process callback for predictive caches.
			PostsWindowCache.getInstance().onTrimMemory(level);
			ImageLoader.getInstance().onTrimMemory(level);
			AttachmentGalleryThumbnailCache.onTrimMemory(level);
		}
	}

	private void cleanupRemovedAutoBump() {
		if (Preferences.PREFERENCES.getBoolean(KEY_REMOVED_AUTO_BUMP_CLEANUP, false)) {
			return;
		}
		WorkManager.getInstance(this).cancelUniqueWork("auto-bump");
		File storageDirectory = new File(getFilesDir(), "storage");
		new File(storageDirectory, "auto_bump.json").delete();
		new File(storageDirectory, "auto_bump.backup.json").delete();
		new File(storageDirectory, "auto_bump.restore.json").delete();
		Preferences.PREFERENCES.edit().remove("auto_bump_enabled")
				.put(KEY_REMOVED_AUTO_BUMP_CLEANUP, true).close();
		NotificationManager notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
		if (notificationManager != null) {
			notificationManager.deleteNotificationChannel("autoBump");
		}
	}

	public static MainApplication getInstance() {
		return instance;
	}

	public Context getLocalizedContext() {
		return LocaleManager.getInstance().applyApplication(this);
	}

	public boolean isLowRam() {
		ActivityManager activityManager = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
		return activityManager != null && activityManager.isLowRamDevice();
	}

	private boolean isIsolatedWebViewProcess() {
		return checkProcess(PROCESS_WEB_VIEW) || checkProcess(PROCESS_TRANSLATION)
				|| checkProcess(PROCESS_PRIVATE_BROWSER);
	}

	public File getSharedPrefsDir() {
		return new File(getCacheDir().getParentFile(), "shared_prefs");
	}

	private File getIsolatedWebViewCacheDir() {
		return new File(super.getCacheDir(), processSuffix != null ? processSuffix : "webview");
	}

	@Override
	public File getCacheDir() {
		if (isIsolatedWebViewProcess()) {
			File dir = new File(getIsolatedWebViewCacheDir(), "cache");
			dir.mkdirs();
			return dir;
		}
		return super.getCacheDir();
	}

	@Override
	public File getDir(String name, int mode) {
		if (isIsolatedWebViewProcess()) {
			File dir = new File(getIsolatedWebViewCacheDir(), name);
			dir.mkdirs();
			return dir;
		} else {
			return super.getDir(name, mode);
		}
	}

	@Override
	public SQLiteDatabase openOrCreateDatabase(String name, int mode, SQLiteDatabase.CursorFactory factory) {
		if ("http_auth.db".equals(name)) {
			// Create in-memory database for WebView
			return SQLiteDatabase.create(factory);
		} else {
			return super.openOrCreateDatabase(name, mode, factory);
		}
	}
}
