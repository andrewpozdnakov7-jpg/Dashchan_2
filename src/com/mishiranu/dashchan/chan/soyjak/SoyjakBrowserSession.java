package com.mishiranu.dashchan.chan.soyjak;

import android.net.Uri;
import android.webkit.CookieManager;
import chan.content.Chan;
import chan.util.StringUtils;
import com.mishiranu.dashchan.chan.SiteAccess;

/**
 * Continues the session opened by the user in the visible Soyjak browser.
 *
 * <p>The user solves the site verification in a regular, visible WebView. Its clearance
 * cookie is kept under the same key that the standard CloudFlare resolver reads, so native
 * requests carry it and the reader does not ask to open the browser for every resource.
 * Nothing is resolved in the background: without a successful visible verification the
 * stored cookie stays empty and the regular browser challenge is shown.</p>
 *
 * <p>Every step is reported to {@link SoyjakDiagnostics} without the cookie value, so a
 * device test can show whether the clearance was actually captured.</p>
 */
public final class SoyjakBrowserSession {
	private SoyjakBrowserSession() {}

	/** Keep the separate full-session reset in forum settings for posting issues. */
	public static boolean resetAccess() {
		Chan chan = Chan.get(SoyjakDiagnostics.CHAN_NAME);
		chan.configuration.storeCookie(SoyjakDiagnostics.CLEARANCE_COOKIE, null, null);
		chan.configuration.commit();
		return SiteAccess.expire(SoyjakDiagnostics.CHAN_NAME, SoyjakDiagnostics.CLEARANCE_COOKIE,
				"soyjak.st", "soyjak.st", "www.soyjak.st", "4.p.soyjak.st", "6.p.soyjak.st");
	}

	/** Copies the clearance of the visible browser session. Must be called from the UI thread. */
	public static boolean storeCookies(String url) {
		if (url == null) return false;
		Uri uri = Uri.parse(url);
		if (!SoyjakReaderPage.isSite(uri)) return false;
		String clearance = findCookie(CookieManager.getInstance().getCookie(url), SoyjakDiagnostics.CLEARANCE_COOKIE);
		SoyjakDiagnostics.event("webview_page", "route=" + SoyjakDiagnostics.route(uri)
				+ " host=" + uri.getHost()
				+ " clearance=" + (StringUtils.isEmpty(clearance) ? "none" : "present"));
		if (StringUtils.isEmpty(clearance)) return false;
		Chan chan = Chan.get(SoyjakDiagnostics.CHAN_NAME);
		if (chan == null || !SoyjakDiagnostics.CHAN_NAME.equals(chan.name)) return false;
		// Use the exact host that passed the check in the WebView. A clearance issued for
		// www.* is not necessarily accepted on the bare host, and vice versa. Do this even
		// when the cookie value is unchanged, because the host may have changed.
		String host = uri.getHost();
		if (chan.locator.isConvertableChanHost(host) && !host.equals(chan.locator.getPreferredHost())) {
			chan.locator.setPreferredHost(host);
			SoyjakDiagnostics.event("preferred_host", "host=" + host);
		}
		String stored = chan.configuration.getCookie(SoyjakDiagnostics.CLEARANCE_COOKIE);
		if (clearance.equals(stored)) {
			SoyjakDiagnostics.event("clearance_same", "len=" + clearance.length()
					+ " fp=" + SoyjakDiagnostics.fingerprint(clearance));
			return false;
		}
		chan.configuration.storeCookie(SoyjakDiagnostics.CLEARANCE_COOKIE, clearance, "CloudFlare");
		chan.configuration.commit();
		SoyjakDiagnostics.onClearanceStored(clearance);
		SoyjakDiagnostics.event("clearance_stored", "len=" + clearance.length()
				+ " fp=" + SoyjakDiagnostics.fingerprint(clearance)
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
