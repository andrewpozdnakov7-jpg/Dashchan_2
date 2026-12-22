package com.mishiranu.dashchan.chan.fourchan;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import chan.content.Chan;
import chan.util.StringUtils;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.AdvancedPreferences;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics;
import com.mishiranu.dashchan.util.NavigationUtils;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.MessageDialog;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/**
 * Bounded, always-on 4chan access diagnostics.
 *
 * <p>Answers one question without a computer: whether the native transport can use the
 * clearance that the user has just obtained in the visible browser. Records only fixed
 * event names and primitive values: no cookie values, no email addresses, no page text,
 * no full addresses.</p>
 */
public final class FourchanDiagnostics {
	public static final String CHAN_NAME = FourchanBrowserSession.CHAN_NAME;
	public static final String CLEARANCE_COOKIE = "cf_clearance";

	private static final int MAX_LINES = 800;
	private static final int MAX_CHARS = 128 * 1024;
	private static final String PREFS_NAME = "fourchan.diagnostics";
	private static final String PREF_SAVED_AT = "clearance.savedAt";
	private static final String PREF_FINGERPRINT = "clearance.fingerprint";
	private static final String PREF_LENGTH = "clearance.length";

	private static final Object LOCK = new Object();
	private static final ArrayDeque<String> LINES = new ArrayDeque<>();
	private static final long STARTED = SystemClock.elapsedRealtime();
	private static int characters;
	private static long dropped;
	private static volatile String lastResponse = "none";

	private FourchanDiagnostics() {}

	public static boolean isFourchan(Chan chan) {
		return chan != null && CHAN_NAME.equals(chan.name);
	}

	public static String fingerprint(String value) {
		if (StringUtils.isEmpty(value)) return "none";
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256")
					.digest(value.getBytes(StandardCharsets.UTF_8));
			StringBuilder builder = new StringBuilder(8);
			for (int i = 0; i < 4; i++) {
				builder.append(String.format(Locale.US, "%02x", digest[i] & 0xff));
			}
			return builder.toString();
		} catch (NoSuchAlgorithmException e) {
			return "error";
		}
	}

	/** Fixed event names and primitive fields only. Never pass cookies, emails or page text. */
	public static void event(String name, String details) {
		String line = "t=+" + (SystemClock.elapsedRealtime() - STARTED) + "ms " + name
				+ (StringUtils.isEmpty(details) ? "" : " " + details);
		synchronized (LOCK) {
			LINES.addLast(line);
			characters += line.length();
			while (LINES.size() > MAX_LINES || characters > MAX_CHARS) {
				String removed = LINES.removeFirst();
				characters -= removed.length();
				dropped++;
			}
		}
		if (PostingFormDiagnostics.isRecording()) {
			PostingFormDiagnostics.recordNetwork(PostingFormDiagnostics.captureId(), "fourchan " + line);
		}
	}

	public static void clear() {
		synchronized (LOCK) {
			LINES.clear();
			characters = 0;
			dropped = 0;
		}
	}

	private static SharedPreferences preferences() {
		return MainApplication.getInstance().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
	}

	static void onClearanceStored(String clearance) {
		SharedPreferences.Editor editor = preferences().edit();
		editor.putLong(PREF_SAVED_AT, System.currentTimeMillis());
		editor.putString(PREF_FINGERPRINT, fingerprint(clearance));
		editor.putInt(PREF_LENGTH, clearance.length());
		editor.apply();
	}

	private static String storedClearance(Chan chan) {
		try {
			return chan != null && chan.configuration != null
					? chan.configuration.getCookie(CLEARANCE_COOKIE) : null;
		} catch (RuntimeException e) {
			return null;
		}
	}

	public static String cookieReport() {
		Chan chan = Chan.get(CHAN_NAME);
		String clearance = storedClearance(chan);
		if (StringUtils.isEmpty(clearance)) {
			return "cookie=none";
		}
		SharedPreferences preferences = preferences();
		long savedAt = preferences.getLong(PREF_SAVED_AT, 0L);
		String saved = savedAt > 0 ? (System.currentTimeMillis() - savedAt) + "ms" : "unknown";
		String host = FourchanBrowserSession.clearanceHost();
		return "cookie=present len=" + clearance.length()
				+ " fp=" + fingerprint(clearance)
				+ " storedFromHost=" + host
				+ " sysHostVerified=" + "sys.4chan.org".equals(host)
				+ " savedAgeMs=" + saved
				+ " key=" + CLEARANCE_COOKIE
				+ " matchesLastStore=" + fingerprint(clearance).equals(preferences.getString(PREF_FINGERPRINT, ""));
	}

	public static String userAgentReport() {
		String nativeUserAgent = AdvancedPreferences.getUserAgent(CHAN_NAME);
		String webViewUserAgent = FourchanBrowserSession.webViewUserAgent();
		return "uaSame=" + (nativeUserAgent != null && nativeUserAgent.equals(webViewUserAgent))
				+ " uaNativeFp=" + fingerprint(nativeUserAgent)
				+ " uaWebViewFp=" + fingerprint(webViewUserAgent)
				+ " webViewUaRecorded=" + FourchanBrowserSession.hasRecordedWebViewUserAgent()
				+ "\nuaNative=" + nativeUserAgent
				+ "\nuaWebView=" + webViewUserAgent;
	}

	static void setLastResponse(String value) {
		lastResponse = value;
	}

	public static String snapshot() {
		Chan chan = Chan.get(CHAN_NAME);
		StringBuilder builder = new StringBuilder();
		builder.append("Slooop 4chan diagnostics\n")
				.append("schema=1\n")
				.append("app=").append(BuildConfig.VERSION_NAME).append(" code=").append(BuildConfig.VERSION_CODE).append('\n')
				.append("reportUtcMillis=").append(System.currentTimeMillis()).append('\n')
				.append("uptimeMs=").append(SystemClock.elapsedRealtime() - STARTED).append('\n')
				.append("chanInstalled=").append(chan != null && CHAN_NAME.equals(chan.name)).append('\n')
				.append(cookieReport()).append('\n')
				.append(userAgentReport()).append('\n')
				.append("preferredHost=").append(chan != null ? chan.locator.getPreferredHost() : "none").append('\n')
				.append("lastResponse=").append(lastResponse).append('\n');
		synchronized (LOCK) {
			builder.append("dropped=").append(dropped).append(" retained=").append(LINES.size()).append('\n');
			builder.append("--- events ---\n");
			for (String line : LINES) {
				builder.append(line).append('\n');
			}
		}
		return builder.toString();
	}

	/** Screen entry point: full report with share and copy. */
	public static void showReport(Context context) {
		if (!isUsable(context)) return;
		String report = snapshot();
		new MessageDialog.Builder(context).withPredictiveDismissal()
				.setTitle(R.string.fourchan_diagnostics_title)
				.setMessage(report)
				.setPositiveButton(R.string.share_file, (dialog, which) -> shareReport(context))
				.setNegativeButton(R.string.copy, (dialog, which) -> StringUtils.copyToClipboard(context, report))
				.show();
	}

	/** Writes the report to a .txt file and opens the system share sheet. */
	public static void shareReport(Context context) {
		if (!(context instanceof Activity activity) || !isUsable(activity)) return;
		File file = null;
		try {
			String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
			file = new File(activity.getCacheDir(), "fourchan-diagnostics-" + stamp + ".txt");
			try (FileOutputStream output = new FileOutputStream(file)) {
				output.write(snapshot().getBytes(StandardCharsets.UTF_8));
			}
			NavigationUtils.shareFile(activity, file, file.getName());
		} catch (IOException | RuntimeException e) {
			ClickableToast.show(R.string.unknown_error);
		} finally {
			if (file != null) file.delete();
		}
	}

	private static boolean isUsable(Context context) {
		if (context == null) return true;
		if (context instanceof Activity activity) {
			return !activity.isFinishing() && !activity.isDestroyed();
		}
		return true;
	}
}
