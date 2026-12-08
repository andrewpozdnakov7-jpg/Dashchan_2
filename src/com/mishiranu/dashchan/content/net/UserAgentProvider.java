package com.mishiranu.dashchan.content.net;

import android.content.pm.PackageInfo;
import android.webkit.WebView;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class UserAgentProvider {
	private static final UserAgentProvider INSTANCE = new UserAgentProvider();
	private static final Pattern CHROMIUM_MAJOR_PATTERN = Pattern.compile("^([1-9][0-9]{0,5})(?:\\.|$)");
	private static final int FALLBACK_CHROMIUM_MAJOR = 100;
	private static final String USER_AGENT_FORMAT = "Mozilla/5.0 (Linux; Android 10; K; wv) " +
			"AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/%d.0.0.0 Mobile Safari/537.36";

	public static void initialize() {
		try {
			// Looking up package metadata does not start the WebView engine.
			PackageInfo provider = WebView.getCurrentWebViewPackage();
			INSTANCE.userAgent = fromWebViewVersion(provider != null ? provider.versionName : null);
		} catch (RuntimeException e) {
			e.printStackTrace();
		}
	}

	public static UserAgentProvider getInstance() {
		return INSTANCE;
	}

	private String userAgent = formatUserAgent(FALLBACK_CHROMIUM_MAJOR);

	private UserAgentProvider() {}

	static String fromWebViewVersion(String versionName) {
		int chromiumMajor = FALLBACK_CHROMIUM_MAJOR;
		if (versionName != null) {
			Matcher matcher = CHROMIUM_MAJOR_PATTERN.matcher(versionName);
			if (matcher.find()) {
				chromiumMajor = Integer.parseInt(matcher.group(1));
			}
		}
		return formatUserAgent(chromiumMajor);
	}

	private static String formatUserAgent(int chromiumMajor) {
		return String.format(Locale.US, USER_AGENT_FORMAT, chromiumMajor);
	}

	public String getUserAgent() {
		return userAgent;
	}
}
