package com.mishiranu.dashchan.chan.fourchan;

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
 * Continues the session opened by the user in the visible 4chan browser.
 *
 * <p>The user passes the site verification in a regular visible WebView. Its clearance
 * cookie is stored under the key the native transport reads, so the 4chan CAPTCHA and the
 * reply POST can reuse the same session. Nothing is resolved in the background.</p>
 *
 * <p>The stored copy is deliberately short-lived and revocable: it expires after
 * {@link #TTL_MS}, it is deleted on a repeated challenge, on an explicit reset and when
 * the WebView cookies are cleared. Ending of the browser session itself is not observed,
 * so the TTL is the upper bound of the copy lifetime.</p>
 */
public final class FourchanBrowserSession {
	public static final String TAG = "FourchanBridge";
	public static final String CHAN_NAME = "fourchan";
	public static final long TTL_MS = 7L * 24L * 60L * 60L * 1000L;

	private static final String CLEARANCE_COOKIE = "cf_clearance";
	private static final String PREFS_NAME = "fourchan.bridge";
	private static final String PREF_SAVED_AT = "clearance.savedAt";
	private static final String PREF_CLEARANCE_HOST = "clearance.host";
	private static final String PREF_WEBVIEW_UA = "webview.userAgent";
	private static final String PREF_COOKIE_PREFIX = "webview.cookies.";
	private static final String LEGACY_COOKIE_HEADER = "webview.cookies";
	private static final String PREF_FIREWALL_AT = "webview.firewallAt";
	private static final int MAX_COOKIE_HEADER = 8192;
	private static final String SITE_URL = "https://sys.4chan.org/";
	/** Page on the host that actually serves the CAPTCHA, so its clearance also covers sys. */
	public static final String VERIFICATION_URL = "https://sys.4chan.org/signin";
	private static final AtomicBoolean RETRY_POSTING = new AtomicBoolean();
	private static final AtomicBoolean RETRY_PAGE = new AtomicBoolean();
	private static final java.util.concurrent.atomic.AtomicReference<String> WEBVIEW_CHALLENGE =
			new java.util.concurrent.atomic.AtomicReference<>();
	private static volatile long webViewChallengeAt;

	private FourchanBrowserSession() {}

	public static void log(String message) {
		Log.i(TAG, message);
		FourchanDiagnostics.event("bridge", message);
	}

	/**
	 * Visible page that belongs to the protected host. Passing CloudFlare there stores a
	 * clearance issued for {@code sys.4chan.org}, which is exactly the host of the native
	 * CAPTCHA and reply POST.
	 */
	public static Uri verificationUri() {
		return Uri.parse(VERIFICATION_URL);
	}

	/**
	 * The CAPTCHA URL itself, opened as a navigation. 4chan answers the native XHR with the
	 * anti-bot refusal while a browser navigation gets the firewall page that loads
	 * {@code mcl.spur.us/d/mcl.js} and grants the session. The same approach is used by the
	 * Chance client: render that page in a WebView, keep its cookies, then retry.
	 */
	public static Uri firewallUri(String boardName, String threadNumber) {
		Uri.Builder builder = Uri.parse(VERIFICATION_URL).buildUpon()
				.path("/captcha")
				.appendQueryParameter("board", boardName);
		if (!StringUtils.isEmpty(threadNumber)) {
			builder.appendQueryParameter("thread_id", threadNumber);
		}
		return builder.build();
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

	public static String getClearance() {
		String cookie = storedClearance();
		if (StringUtils.isEmpty(cookie)) return null;
		if (isExpired()) {
			clearStoredClearance("ttl_expired");
			return null;
		}
		return cookie;
	}

	/** Drops the stored copy. Does not touch the WebView cookies. */
	public static void clearStoredClearance(String reason) {
		Chan chan = Chan.get(CHAN_NAME);
		if (chan != null && chan.configuration != null) {
			chan.configuration.storeCookie(CLEARANCE_COOKIE, null, null);
			chan.configuration.commit();
		}
		preferences().edit().remove(PREF_SAVED_AT).remove(PREF_CLEARANCE_HOST).apply();
		log("clearance_cleared reason=" + reason);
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
		discardWebViewChallenge("user_reset");
		android.content.SharedPreferences.Editor editor = preferences().edit();
		for (String key : preferences().getAll().keySet()) {
			if (key.startsWith(PREF_COOKIE_PREFIX) || LEGACY_COOKIE_HEADER.equals(key)) {
				editor.remove(key);
			}
		}
		editor.apply();
		try {
			CookieManager manager = CookieManager.getInstance();
			// The clearance can belong to a bare host or to the whole domain, and the
			// safe-for-work mirror uses a different domain. Expire every variant so a
			// stale copy cannot be picked up again.
			for (String url : new String[] {"https://4chan.org/", "https://www.4chan.org/",
					"https://boards.4chan.org/", SITE_URL, "https://4channel.org/",
					"https://boards.4channel.org/"}) {
				for (String domain : new String[] {"", "; Domain=4chan.org", "; Domain=.4chan.org",
						"; Domain=4channel.org", "; Domain=.4channel.org"}) {
					manager.setCookie(url, CLEARANCE_COOKIE + "=; Max-Age=0; Path=/" + domain);
				}
			}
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
		return "cookie=present len=" + cookie.length() + " fp=" + fingerprint(cookie)
				+ " host=" + clearanceHost();
	}

	public static boolean hasClearance() {
		return !StringUtils.isEmpty(getClearance());
	}

	/** True while the WebView still shows a Cloudflare interstitial instead of the site. */
	public static boolean isChallengeTitle(String title) {
		if (StringUtils.isEmpty(title)) return true;
		String normalized = title.trim().toLowerCase(Locale.ROOT);
		// Cloudflare localizes the interstitial: "Just a moment...", "Один момент…",
		// "Einen Moment...", "Un instant...", etc.
		return normalized.contains("just a moment") || normalized.contains("moment")
				|| normalized.contains("момент") || normalized.contains("instant")
				|| normalized.contains("attention required")
				|| normalized.contains("checking your browser")
				|| normalized.contains("проверка браузера")
				|| normalized.contains("cf-challenge");
	}

	/** Requests one automatic retry when the verification browser is closed. */
	public static void requestRetryAfterBrowser(boolean posting) {
		(posting ? RETRY_POSTING : RETRY_PAGE).set(true);
	}

	/** Requests one automatic retry of the page behind a browsing WebView. */
	public static void requestRetryPage() {
		RETRY_PAGE.set(true);
	}

	public static boolean consumeRetryPosting() {
		return RETRY_POSTING.getAndSet(false);
	}

	public static boolean consumeRetryPage() {
		return RETRY_PAGE.getAndSet(false);
	}

	public static String userAgentStatus() {
		String webView = webViewUserAgent();
		String nativeUserAgent = AdvancedPreferences.getUserAgent(CHAN_NAME);
		return "uaWebViewFp=" + fingerprint(webView) + " uaNativeFp=" + fingerprint(nativeUserAgent)
				+ " same=" + (webView != null && webView.equals(nativeUserAgent))
				+ " webViewUaRecorded=" + hasRecordedWebViewUserAgent();
	}

	/** Stores the user agent the visible WebView actually sent, for the diagnostics report. */
	public static void recordWebViewUserAgent(String userAgent) {
		if (StringUtils.isEmpty(userAgent)) return;
		preferences().edit().putString(PREF_WEBVIEW_UA, userAgent).apply();
	}

	/** The last user agent applied to the 4chan WebView, or the default one before the first visit. */
	public static String webViewUserAgent() {
		String recorded = preferences().getString(PREF_WEBVIEW_UA, null);
		return !StringUtils.isEmpty(recorded) ? recorded
				: UserAgentProvider.getInstance().getUserAgent();
	}

	public static boolean hasRecordedWebViewUserAgent() {
		return !StringUtils.isEmpty(preferences().getString(PREF_WEBVIEW_UA, null));
	}

	/** Host the stored clearance was issued for. Shows whether it covers {@code sys.4chan.org}. */
	public static String clearanceHost() {
		return preferences().getString(PREF_CLEARANCE_HOST, "none");
	}

	/**
	 * Stores the twister payload read from the firewall WebView page. A browser navigation to
	 * /captcha receives the real challenge, while the native XHR of the same URL is refused
	 * by the anti-bot layer or answered with a cooldown. The performer consumes this payload
	 * instead of making another native request.
	 */
	public static void storeWebViewChallenge(String payload) {
		if (StringUtils.isEmpty(payload) || payload.length() > 1024 * 1024) {
			log("webview_challenge_invalid len=" + (payload != null ? payload.length() : -1));
			return;
		}
		WEBVIEW_CHALLENGE.set(payload);
		webViewChallengeAt = System.currentTimeMillis();
		log("webview_challenge_stored len=" + payload.length()
				+ " challenge=" + payload.contains("\"challenge\"")
				+ " tasks=" + payload.contains("\"tasks\"")
				+ " ticket=" + payload.contains("\"ticket\"")
				+ " error=" + payload.contains("\"error\""));
	}

	/** Returns the stored WebView twister payload once, or null. */
	public static String consumeWebViewChallenge() {
		String payload = WEBVIEW_CHALLENGE.getAndSet(null);
		if (payload != null) {
			long age = System.currentTimeMillis() - webViewChallengeAt;
			if (age > 120_000L) {
				log("webview_challenge_expired ageMs=" + age);
				return null;
			}
			log("webview_challenge_consumed len=" + payload.length() + " ageMs=" + age);
		}
		return payload;
	}

	public static void discardWebViewChallenge(String reason) {
		String payload = WEBVIEW_CHALLENGE.getAndSet(null);
		if (payload != null) {
			log("webview_challenge_discarded reason=" + reason + " len=" + payload.length());
		}
	}

	/**
	 * Raw cookie header of the visible 4chan session for one host. The anti-bot check that
	 * 4chan runs on the CAPTCHA (spur.us / mcl.io) stores its own cookies on sys.4chan.org,
	 * so the native request has to send the whole browser session of its own host. Cookies
	 * are kept per host: visiting boards.4chan.org must not replace the sys.4chan.org set.
	 */
	public static String getStoredCookies(String host) {
		return preferences().getString(PREF_COOKIE_PREFIX + normalizeHost(host), "");
	}

	/**
	 * Refreshes the timestamps of the {@code _tcs} anti-bot cookie while keeping the browser
	 * fingerprint fields unchanged. 4chan's page sets it as
	 * {@code <now>.<timezone>.<serverTime>.<evalLength>..<headChildren>..} with a short
	 * lifetime, about as long as the CAPTCHA request cooldown, so a stored copy is already
	 * stale when the cooldown ends.
	 */
	public static void refreshTcsCookie(String host) {
		String cookies = getStoredCookies(host);
		if (StringUtils.isEmpty(cookies)) return;
		String[] pairs = cookies.split(";\\s*");
		long now = System.currentTimeMillis() / 1000L;
		boolean changed = false;
		String oldValue = null;
		String newValue = null;
		for (int i = 0; i < pairs.length; i++) {
			int equals = pairs[i].indexOf('=');
			if (equals <= 0) continue;
			String name = pairs[i].substring(0, equals).trim();
			if (!"_tcs".equals(name)) continue;
			oldValue = pairs[i].substring(equals + 1);
			String updated = refreshTcsValue(oldValue, now);
			if (updated != null) {
				newValue = updated;
				pairs[i] = name + "=" + updated;
				changed = true;
			}
			break;
		}
		if (changed) {
			storeCookieHeader(host, String.join("; ", pairs));
			log("tcs_refreshed host=" + host + " t=" + now
					+ " old=" + truncate(oldValue, 200) + " new=" + truncate(newValue, 200));
		} else {
			log("tcs_refresh_skipped host=" + host + " cookies=" + cookieNames(cookies));
		}
	}

	private static String truncate(String value, int limit) {
		if (value == null) return "null";
		return value.length() > limit ? value.substring(0, limit) + "…" : value;
	}

	private static String refreshTcsValue(String value, long now) {
		String[] parts = value.split("\\.", -1);
		// <t1>.<timezone>.<t2>.<evalLen>..<headLen>..
		if (parts.length < 5 || !parts[0].matches("[0-9]{9,11}")
				|| !parts[2].matches("[0-9]{9,11}")) return null;
		StringBuilder builder = new StringBuilder();
		builder.append(now);
		for (int i = 1; i < parts.length; i++) {
			builder.append('.');
			builder.append(i == 2 ? Long.toString(now) : parts[i]);
		}
		return builder.toString();
	}

	/** Names of the forwarded session cookies of a host, for the diagnostics log. */
	public static String storedCookieNames(String host) {
		return cookieNames(getStoredCookies(host));
	}

	/**
	 * Values of the forwarded session cookies for the diagnostics log. Secrets
	 * (CloudFlare clearance, the 4chan pass, the pass id) are reduced to length and
	 * fingerprint; every other cookie value is logged in full so that format changes
	 * (for example _tcs timestamps or csrf) are visible in a shared log.
	 */
	public static String storedCookieValues(String host) {
		String cookies = getStoredCookies(host);
		if (StringUtils.isEmpty(cookies)) return "none";
		StringBuilder builder = new StringBuilder();
		for (String pair : cookies.split(";\\s*")) {
			int equals = pair.indexOf('=');
			if (equals <= 0) continue;
			String name = pair.substring(0, equals).trim();
			String value = pair.substring(equals + 1);
			if (builder.length() > 0) builder.append("; ");
			builder.append(name).append('=');
			if (isSecretCookie(name)) {
				builder.append("len:").append(value.length()).append(":fp:")
						.append(fingerprint(value));
			} else {
				builder.append(value.length() > 200 ? value.substring(0, 200) + "…" : value);
			}
		}
		return builder.length() == 0 ? "none" : builder.toString();
	}

	private static boolean isSecretCookie(String name) {
		return "cf_clearance".equals(name) || "4chan_pass".equals(name)
				|| "pass_id".equals(name) || "pass_enabled".equals(name);
	}

	/**
	 * Merges the Set-Cookie headers of a native response into the stored cookie set of the
	 * host. 4chan (or its anti-bot layer) can rotate csrf/_tcs/__cf_bm on any response, and
	 * those already saved values would otherwise stay stale for the following request.
	 */
	public static void applyResponseCookies(String host,
			java.util.Map<String, java.util.List<String>> headers) {
		if (headers == null) return;
		java.util.List<String> setCookies = null;
		for (java.util.Map.Entry<String, java.util.List<String>> entry : headers.entrySet()) {
			if (entry.getKey() != null && "Set-Cookie".equalsIgnoreCase(entry.getKey())) {
				setCookies = entry.getValue();
				break;
			}
		}
		if (setCookies == null || setCookies.isEmpty()) return;
		String cookies = getStoredCookies(host);
		java.util.List<String> pairs = new java.util.ArrayList<>();
		if (!StringUtils.isEmpty(cookies)) {
			for (String pair : cookies.split(";\\s*")) {
				if (!pair.isEmpty()) pairs.add(pair);
			}
		}
		StringBuilder changed = new StringBuilder();
		for (String header : setCookies) {
			if (StringUtils.isEmpty(header)) continue;
			int semicolon = header.indexOf(';');
			String pair = semicolon >= 0 ? header.substring(0, semicolon).trim() : header.trim();
			int equals = pair.indexOf('=');
			if (equals <= 0) continue;
			String name = pair.substring(0, equals).trim();
			String value = pair.substring(equals + 1);
			boolean removed = value.isEmpty();
			int index = -1;
			for (int i = 0; i < pairs.size(); i++) {
				int pairEquals = pairs.get(i).indexOf('=');
				if (pairEquals > 0 && name.equals(pairs.get(i).substring(0, pairEquals).trim())) {
					index = i;
					break;
				}
			}
			if (removed) {
				if (index >= 0) {
					pairs.remove(index);
					appendChange(changed, name, "removed");
				}
			} else if (index >= 0) {
				if (!pairs.get(index).equals(name + "=" + value)) {
					pairs.set(index, name + "=" + value);
					appendChange(changed, name, "updated");
				}
			} else {
				pairs.add(name + "=" + value);
				appendChange(changed, name, "added");
			}
		}
		if (changed.length() == 0) return;
		storeCookieHeader(host, String.join("; ", pairs));
		log("cookies_from_response host=" + normalizeHost(host) + " set=" + changed
				+ " now=" + cookieNames(String.join("; ", pairs)));
	}

	private static void appendChange(StringBuilder builder, String name, String action) {
		if (builder.length() > 0) builder.append(',');
		builder.append(name).append(':').append(action);
	}

	private static String normalizeHost(String host) {
		return host != null ? host.toLowerCase(Locale.ROOT) : "";
	}

	/** Records that the firewall page has finished loading and refreshed its cookies. */
	public static void noteFirewallPage() {
		preferences().edit().putLong(PREF_FIREWALL_AT, System.currentTimeMillis()).apply();
	}

	/** Age of the last firewall page load; Long.MAX_VALUE when it has not run yet. */
	public static long firewallAgeMillis() {
		long at = preferences().getLong(PREF_FIREWALL_AT, 0L);
		return at > 0L ? Math.max(0L, System.currentTimeMillis() - at) : Long.MAX_VALUE;
	}

	private static void storeCookieHeader(String host, String cookies) {
		if (cookies.length() > MAX_COOKIE_HEADER) return;
		preferences().edit().putString(PREF_COOKIE_PREFIX + normalizeHost(host), cookies).apply();
	}

	private static String cookieNames(String cookies) {
		if (StringUtils.isEmpty(cookies)) return "none";
		java.util.TreeSet<String> names = new java.util.TreeSet<>();
		for (String pair : cookies.split(";\\s*")) {
			int equals = pair.indexOf('=');
			String name = (equals > 0 ? pair.substring(0, equals) : pair).trim();
			if (!name.isEmpty()) names.add(name);
		}
		StringBuilder builder = new StringBuilder();
		for (String name : names) {
			if (builder.length() + name.length() > 120) {
				builder.append(",…");
				break;
			}
			if (builder.length() > 0) builder.append(',');
			builder.append(name);
		}
		return builder.toString();
	}

	public static boolean isSite(Uri uri) {
		if (uri == null) return false;
		String host = uri.getHost();
		if (host == null) return false;
		host = host.toLowerCase(Locale.ROOT);
		return "4chan.org".equals(host) || host.endsWith(".4chan.org")
				|| "4channel.org".equals(host) || host.endsWith(".4channel.org");
	}

	/** Copies the clearance and the session cookies of the visible browser. UI thread only. */
	public static boolean storeCookies(String url) {
		if (url == null) return false;
		Uri uri = Uri.parse(url);
		if (!isSite(uri)) return false;
		String host = normalizeHost(uri.getHost());
		String cookies = CookieManager.getInstance().getCookie(url);
		String clearance = findCookie(cookies, CLEARANCE_COOKIE);
		log("webview_page host=" + host
				+ (StringUtils.isEmpty(clearance) ? " clearance=none"
				: " clearance=present len=" + clearance.length() + " fp=" + fingerprint(clearance))
				+ " cookies=" + cookieNames(cookies));
		if (!StringUtils.isEmpty(cookies)) storeCookieHeader(host, cookies);
		log("webview_cookie_values host=" + host + " values=" + storedCookieValues(host));
		if (!"sys.4chan.org".equals(host)) {
			// Keep the sys set fresh too: the CAPTCHA and the reply POST go to sys.4chan.org.
			try {
				String sysCookies = CookieManager.getInstance().getCookie("https://sys.4chan.org/");
				if (!StringUtils.isEmpty(sysCookies)) {
					storeCookieHeader("sys.4chan.org", sysCookies);
					log("sys_cookie_values values=" + storedCookieValues("sys.4chan.org"));
				}
			} catch (RuntimeException e) {
				// CookieManager access is best effort here.
			}
		}
		if (StringUtils.isEmpty(clearance)) return false;
		Chan chan = Chan.get(CHAN_NAME);
		if (chan == null || !CHAN_NAME.equals(chan.name)) return false;
		String stored = chan.configuration.getCookie(CLEARANCE_COOKIE);
		if (clearance.equals(stored) && !isExpired()) {
			// The same cookie seen on another host: remember the strongest host we know.
			if (!host.equals(clearanceHost())) {
				preferences().edit().putString(PREF_CLEARANCE_HOST, host).apply();
			}
			log("clearance_same len=" + clearance.length() + " fp=" + fingerprint(clearance)
					+ " host=" + host);
			return false;
		}
		chan.configuration.storeCookie(CLEARANCE_COOKIE, clearance, "CloudFlare");
		chan.configuration.commit();
		preferences().edit().putLong(PREF_SAVED_AT, System.currentTimeMillis())
				.putString(PREF_CLEARANCE_HOST, host).apply();
		FourchanDiagnostics.onClearanceStored(clearance);
		log("clearance_stored len=" + clearance.length() + " fp=" + fingerprint(clearance)
				+ " host=" + host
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
