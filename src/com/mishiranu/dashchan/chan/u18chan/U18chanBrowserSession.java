package com.mishiranu.dashchan.chan.u18chan;

import android.net.Uri;
import android.webkit.CookieManager;
import chan.content.Chan;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.AdvancedPreferences;
import java.util.Locale;

/**
 * Manages the browser-verified Cloudflare clearance and PHP session cookies for U-18Chan.
 *
 * <p>U-18Chan allows GET reads without Cloudflare clearance, but multipart image uploads to
 * {@code /board/u18chan/<board>/post/} trigger Cloudflare's Managed Challenge unless a valid
 * {@code cf_clearance} cookie bound to the same HTTP/2 User-Agent is present.</p>
 */
public final class U18chanBrowserSession {
	public static final String CHAN_NAME = "u18chan";
	public static final String CLEARANCE_COOKIE = "cf_clearance";
	public static final String SESSION_COOKIE = "PHPSESSID";

	private U18chanBrowserSession() {}

	public static boolean isSite(Uri uri) {
		if (uri == null) return false;
		String host = uri.getHost();
		return "u18chan.com".equalsIgnoreCase(host) || "www.u18chan.com".equalsIgnoreCase(host);
	}

	public static boolean isChallengeTitle(String title) {
		if (StringUtils.isEmpty(title)) return true;
		String lower = title.toLowerCase(Locale.ROOT);
		return lower.contains("just a moment")
				|| lower.contains("attention required")
				|| title.startsWith("\u041e\u0434\u0438\u043d \u043c\u043e\u043c\u0435\u043d\u0442")
				|| title.startsWith("\u0412\u044b\u043f\u043e\u043b\u043d\u0435\u043d\u0438\u0435 \u043f\u0440\u043e\u0432\u0435\u0440\u043a\u0438");
	}

	public static Uri verificationUri(String boardName) {
		String board = sanitizeBoardName(boardName);
		return Uri.parse("https://u18chan.com/board/u18chan/" + board + "/");
	}

	public static String sanitizeBoardName(String boardName) {
		if (boardName != null && boardName.matches("[a-z0-9_]+")) {
			return boardName;
		}
		return "tech";
	}

	public static String webViewUserAgent() {
		return AdvancedPreferences.getUserAgent(CHAN_NAME);
	}

	public static boolean hasClearance() {
		Chan chan = Chan.get(CHAN_NAME);
		return chan != null && chan.configuration != null
				&& !StringUtils.isEmpty(chan.configuration.getCookie(CLEARANCE_COOKIE));
	}

	public static void clearStoredClearance() {
		Chan chan = Chan.get(CHAN_NAME);
		if (chan != null && chan.configuration != null) {
			chan.configuration.storeCookie(CLEARANCE_COOKIE, null, null);
			chan.configuration.commit();
		}
	}

	public static void expireWebViewClearance() {
		try {
			CookieManager manager = CookieManager.getInstance();
			manager.setCookie("https://u18chan.com", CLEARANCE_COOKIE + "=; Max-Age=0; Path=/");
			manager.setCookie("https://u18chan.com", CLEARANCE_COOKIE + "=; Max-Age=0; Path=/; Domain=.u18chan.com");
			manager.flush();
		} catch (Throwable ignored) {}
	}

	public static boolean storeCookies(String url) {
		if (url == null) return false;
		Uri uri = Uri.parse(url);
		if (!isSite(uri)) return false;
		String cookieHeader;
		try {
			cookieHeader = CookieManager.getInstance().getCookie(url);
		} catch (Throwable e) {
			return false;
		}
		if (StringUtils.isEmpty(cookieHeader)) return false;
		Chan chan = Chan.get(CHAN_NAME);
		if (chan == null || !CHAN_NAME.equals(chan.name) || chan.configuration == null) return false;

		String session = findCookie(cookieHeader, SESSION_COOKIE);
		if (!StringUtils.isEmpty(session)) {
			chan.configuration.storeCookie(SESSION_COOKIE, session, null);
		}
		String clearance = findCookie(cookieHeader, CLEARANCE_COOKIE);
		if (StringUtils.isEmpty(clearance)) {
			chan.configuration.commit();
			return false;
		}
		String previous = chan.configuration.getCookie(CLEARANCE_COOKIE);
		chan.configuration.storeCookie(CLEARANCE_COOKIE, clearance, "CloudFlare");
		chan.configuration.commit();
		return !clearance.equals(previous);
	}

	private static String findCookie(String cookies, String name) {
		if (StringUtils.isEmpty(cookies)) return null;
		String prefix = name + "=";
		for (String part : cookies.split(";\\s*")) {
			if (part.startsWith(prefix)) {
				String value = part.substring(prefix.length()).trim();
				if (!value.isEmpty()) return value;
			}
		}
		return null;
	}
}
