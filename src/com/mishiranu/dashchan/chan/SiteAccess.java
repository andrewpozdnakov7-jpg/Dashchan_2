package com.mishiranu.dashchan.chan;

import android.webkit.CookieManager;
import chan.content.Chan;
import chan.util.StringUtils;
import com.mishiranu.dashchan.chan.arhivach.ArhivachBrowserSession;
import com.mishiranu.dashchan.chan.fourchan.FourchanBrowserSession;
import com.mishiranu.dashchan.chan.onechan.OnechanBrowserSession;
import com.mishiranu.dashchan.chan.soyjak.SoyjakBrowserSession;
import com.mishiranu.dashchan.chan.soyjak.SoyjakDiagnostics;

/** Explicit reset of reader access for one built-in site. Never clear the shared WebView profile. */
public final class SiteAccess {
	private SiteAccess() {}

	public static boolean supports(String name) {
		return ArhivachBrowserSession.CHAN_NAME.equals(name) || OnechanBrowserSession.CHAN_NAME.equals(name)
				|| FourchanBrowserSession.CHAN_NAME.equals(name) || SoyjakDiagnostics.CHAN_NAME.equals(name);
	}

	public static boolean reset(String name) {
		if (!supports(name)) return false;
		try {
			Chan chan = Chan.get(name);
			if (chan == null || !name.equals(chan.name)) return false;
			return switch (name) {
				case ArhivachBrowserSession.CHAN_NAME -> ArhivachBrowserSession.resetAccess();
				case OnechanBrowserSession.CHAN_NAME -> OnechanBrowserSession.resetAccess();
				case FourchanBrowserSession.CHAN_NAME -> FourchanBrowserSession.resetAccess();
				case SoyjakDiagnostics.CHAN_NAME -> SoyjakBrowserSession.resetAccess();
				default -> false;
			};
		} catch (RuntimeException e) {
			return false;
		}
	}

	/** Fixed hosts supplied by the site implementation. Check the result before reporting success. */
	public static boolean expire(String name, String key, String domain, String... hosts) {
		CookieManager manager = CookieManager.getInstance();
		String expired = key + "=; Max-Age=0; Path=/; Secure";
		for (String host : hosts) {
			String url = "https://" + host + "/";
			manager.setCookie(url, expired);
			manager.setCookie(url, expired + "; Domain=" + domain);
		}
		manager.flush();
		for (String host : hosts) {
			String cookies = manager.getCookie("https://" + host + "/");
			if (cookies != null) {
				for (String pair : cookies.split(";")) {
					if (pair.trim().startsWith(key + "=")) return false;
				}
			}
		}
		return StringUtils.isEmpty(Chan.get(name).configuration.getCookie(key));
	}
}
