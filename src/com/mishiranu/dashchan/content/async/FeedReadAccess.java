package com.mishiranu.dashchan.content.async;

import chan.content.Chan;
import chan.content.ChanManager;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.AdvancedPreferences;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.database.ChanDatabase;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** In-memory access identity for a complete feed page. No credential or digest is logged or saved to disk. */
final class FeedReadAccess {
	private FeedReadAccess() {}

	static String fingerprint(Chan chan) {
		if (chan.name == null || !ChanManager.getInstance().isBuiltInChan(chan.name)) return null;
		// Browser-session based extensions have additional state outside the standard cookie store.
		// Their snapshot is still displayed, but a conditional request requires a known access context.
		if ("arhivach".equals(chan.name) || "soyjak".equals(chan.name) || "onechancaexp".equals(chan.name)
				|| "fourchan".equals(chan.name)) return null;
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			add(digest, chan.name);
			add(digest, chan.locator.getPreferredHost());
			add(digest, Boolean.toString(chan.locator.isUseHttps()));
			add(digest, AdvancedPreferences.getUserAgent(chan.name));
			add(digest, "proxy");
			Map<String, String> proxy = Preferences.getProxy(chan);
			if (proxy == null) add(digest, null);
			else for (Map.Entry<String, String> entry : new TreeMap<>(proxy).entrySet()) {
				add(digest, entry.getKey()); add(digest, entry.getValue());
			}
			add(digest, "authorization");
			List<String> authorization = Preferences.getUserAuthorizationData(chan);
			if (authorization != null) for (String value : authorization) add(digest, value);
			if ("onechan".equals(chan.name)) add(digest, Preferences.getOnechanCaNewsSort().name());
			add(digest, "cookies");
			TreeMap<String, String> cookies = new TreeMap<>();
			try (ChanDatabase.CookieCursor cursor = ChanDatabase.getInstance().getCookies(chan.name)) {
				ChanDatabase.CookieItem item = new ChanDatabase.CookieItem();
				while (cursor.moveToNext()) {
					item.update(cursor);
					if (!item.blocked) cookies.put(item.name, item.value);
				}
			}
			for (Map.Entry<String, String> entry : cookies.entrySet()) {
				add(digest, entry.getKey()); add(digest, entry.getValue());
			}
			return StringUtils.formatHex(digest.digest());
		} catch (RuntimeException | NoSuchAlgorithmException e) {
			return null;
		}
	}

	private static void add(MessageDigest digest, String value) {
		byte[] bytes = value != null ? value.getBytes(StandardCharsets.UTF_8) : new byte[0];
		int size = value != null ? bytes.length : -1;
		digest.update((byte) (size >>> 24)); digest.update((byte) (size >>> 16));
		digest.update((byte) (size >>> 8)); digest.update((byte) size);
		digest.update(bytes);
	}
}
