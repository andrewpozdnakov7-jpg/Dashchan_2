package com.mishiranu.dashchan.chan.onechan;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;
import android.webkit.CookieManager;
import chan.content.Chan;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.AdvancedPreferences;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.net.UserAgentProvider;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Continues the session opened by the user in the visible 1chan.ca browser.
 *
 * <p>The user passes the site verification in a regular visible WebView. Its clearance
 * cookie is stored under the key the standard CloudFlare resolver reads, so native
 * requests carry it. Nothing is resolved in the background.</p>
 *
 * <p>The stored copy is deliberately short-lived and revocable: it expires after
 * {@link #TTL_MS}, it is deleted on a repeated challenge, on an explicit reset and when
 * the WebView cookies are cleared. Ending of the browser session itself is not observed,
 * so the TTL is the upper bound of the copy lifetime.</p>
 *
 * <p>Only the 1chan.ca channel ({@link #CHAN_NAME}) takes part. The 1chan.ink channel
 * reuses the same Java package but keeps its own configuration and is not affected.</p>
 */
public final class OnechanBrowserSession {
	public static final String TAG = "OnechanBridge";
	public static final String CHAN_NAME = "onechancaexp";
	public static final long TTL_MS = 7L * 24L * 60L * 60L * 1000L;

	private static final String CLEARANCE_COOKIE = "cf_clearance";
	private static final String PREFS_NAME = "onechanca.bridge";
	private static final String PREF_SAVED_AT = "clearance.savedAt";
	private static final String SITE_URL = "https://1chan.ca/";
	private static final AtomicBoolean RETRY_AFTER_BROWSER = new AtomicBoolean();

	private OnechanBrowserSession() {}

	public static void log(String message) {
		Log.i(TAG, message);
		OnechanDiagnostics.event(message, null);
	}

	public static String fingerprint(String value) {
		if (StringUtils.isEmpty(value)) return "none";
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
			StringBuilder builder = new StringBuilder(8);
			for (int i = 0; i < 4; i++) builder.append(String.format(Locale.US, "%02x", digest[i] & 0xff));
			return builder.toString();
		} catch (Exception e) {
			return "error";
		}
	}

	private static SharedPreferences preferences() {
		return MainApplication.getInstance().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
	}

	private static String storedClearance() {
		Chan chan = Chan.get(CHAN_NAME);
		return chan != null && chan.configuration != null
				? chan.configuration.getCookie(CLEARANCE_COOKIE) : null;
	}

	private static boolean isExpired() {
		long savedAt = preferences().getLong(PREF_SAVED_AT, 0L);
		return savedAt > 0L && System.currentTimeMillis() - savedAt > TTL_MS;
	}

	/** Drops the stored copy. Does not touch the WebView cookies. */
	public static void clearStoredClearance(String reason) {
		Chan chan = Chan.get(CHAN_NAME);
		if (chan != null && chan.configuration != null) {
			chan.configuration.storeCookie(CLEARANCE_COOKIE, null, null);
			chan.configuration.commit();
		}
		preferences().edit().remove(PREF_SAVED_AT).apply();
		log("clearance_cleared reason=" + reason);
	}

	/** Drops the stored copy after the site answered a request with HTTP 403. */
	public static void clearOnForbidden(int responseCode) {
		if (responseCode == HttpURLConnection.HTTP_FORBIDDEN) clearStoredClearance("http_403");
	}

	/**
	 * Drops the stored copy when Cloudflare rejects it. The challenge is reported as
	 * FIREWALL_BLOCK with response code 0, so checking only for HTTP 403 is not enough.
	 */
	public static void clearOnChallenge(int responseCode, String errorType) {
		if (responseCode == HttpURLConnection.HTTP_FORBIDDEN
				|| "FIREWALL_BLOCK".equals(errorType) || "BROWSER_CHALLENGE".equals(errorType)) {
			clearStoredClearance("challenge");
		}
	}

	/** Explicit user action: clears both the stored copy and the site cookies in the WebView. */
	public static void resetAccess() {
		clearStoredClearance("user_reset");
		try {
			CookieManager manager = CookieManager.getInstance();
			// The clearance is a domain cookie (.1chan.ca); expire every variant the
			// WebView might have stored so a stale copy cannot be picked up again.
			manager.setCookie(SITE_URL, CLEARANCE_COOKIE + "=; Max-Age=0; Path=/");
			manager.setCookie(SITE_URL, CLEARANCE_COOKIE + "=; Max-Age=0; Path=/; Domain=1chan.ca");
			manager.setCookie(SITE_URL, CLEARANCE_COOKIE + "=; Max-Age=0; Path=/; Domain=.1chan.ca");
			manager.setCookie("https://www.1chan.ca/",
					CLEARANCE_COOKIE + "=; Max-Age=0; Path=/; Domain=1chan.ca");
			manager.flush();
			log("webview_cookies_cleared");
		} catch (RuntimeException e) {
			log("webview_cookies_clear_failed " + e.getClass().getSimpleName());
		}
	}

	public static String cookieStatus() {
		String cookie = storedClearance();
		if (StringUtils.isEmpty(cookie)) return "cookie=none";
		if (isExpired()) {
			clearStoredClearance("ttl_expired");
			return "cookie=none expired=true";
		}
		return "cookie=present len=" + cookie.length() + " fp=" + fingerprint(cookie);
	}

	public static boolean hasClearance() {
		String cookie = storedClearance();
		return !StringUtils.isEmpty(cookie) && !isExpired();
	}

	/** True while the WebView still shows a Cloudflare interstitial instead of the site. */
	public static boolean isChallengeTitle(String title) {
		if (StringUtils.isEmpty(title)) return true;
		return "Just a moment...".equals(title)
				|| "Attention Required! | Cloudflare".equals(title)
				|| title.startsWith("Один момент")
				|| title.startsWith("Выполнение проверки");
	}

	/** Requests one automatic retry when the verification browser is closed. */
	public static void requestRetryAfterBrowser() {
		RETRY_AFTER_BROWSER.set(true);
	}

	public static boolean consumeRetryAfterBrowser() {
		return RETRY_AFTER_BROWSER.getAndSet(false);
	}

	public static String userAgentStatus() {
		String webView = UserAgentProvider.getInstance().getUserAgent();
		String nativeUserAgent = AdvancedPreferences.getUserAgent(CHAN_NAME);
		return "uaWebViewFp=" + fingerprint(webView) + " uaNativeFp=" + fingerprint(nativeUserAgent)
				+ " same=" + (webView != null && webView.equals(nativeUserAgent));
	}

	public static boolean isSite(Uri uri) {
		if (uri == null) return false;
		String host = uri.getHost();
		return "1chan.ca".equals(host) || "www.1chan.ca".equals(host);
	}

	/** Copies the clearance of the visible browser session. Must be called from the UI thread. */
	public static boolean storeCookies(String url) {
		if (url == null) return false;
		Uri uri = Uri.parse(url);
		if (!isSite(uri)) return false;
		String clearance = findCookie(CookieManager.getInstance().getCookie(url), CLEARANCE_COOKIE);
		log("webview_page host=" + uri.getHost()
				+ (StringUtils.isEmpty(clearance) ? " clearance=none"
				: " clearance=present len=" + clearance.length() + " fp=" + fingerprint(clearance)));
		if (StringUtils.isEmpty(clearance)) return false;
		Chan chan = Chan.get(CHAN_NAME);
		if (chan == null || !CHAN_NAME.equals(chan.name)) return false;
		// Use the exact host that passed the check in the WebView. A clearance issued for
		// www.* is not necessarily accepted on the bare host, and vice versa. Do this even
		// when the cookie value is unchanged, because the host may have changed.
		String host = uri.getHost();
		if (chan.locator.isConvertableChanHost(host) && !host.equals(chan.locator.getPreferredHost())) {
			chan.locator.setPreferredHost(host);
			log("preferred_host host=" + host);
		}
		String stored = chan.configuration.getCookie(CLEARANCE_COOKIE);
		if (clearance.equals(stored) && !isExpired()) {
			log("clearance_same len=" + clearance.length() + " fp=" + fingerprint(clearance));
			return false;
		}
		chan.configuration.storeCookie(CLEARANCE_COOKIE, clearance, "CloudFlare");
		chan.configuration.commit();
		preferences().edit().putLong(PREF_SAVED_AT, System.currentTimeMillis()).apply();
		OnechanDiagnostics.onClearanceStored(clearance);
		log("clearance_stored len=" + clearance.length() + " fp=" + fingerprint(clearance)
				+ " ttlDays=" + (TTL_MS / (24L * 60L * 60L * 1000L))
				+ " replaced=" + !StringUtils.isEmpty(stored));
		return true;
	}

	private static String findCookie(String cookies, String name) {
		if (StringUtils.isEmpty(cookies)) return null;
		String prefix = name + '=';
		for (String pair : cookies.split(";\\s*")) {
			if (pair.startsWith(prefix) && pair.length() > prefix.length()) {
				return pair.substring(prefix.length());
			}
		}
		return null;
	}
}
