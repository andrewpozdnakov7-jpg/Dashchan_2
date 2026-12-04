package com.mishiranu.dashchan.util;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.net.Proxy;
import android.net.ProxyInfo;
import android.util.Pair;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewDatabase;
import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewFeature;
import chan.http.HttpClient;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.net.UserAgentProvider;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.Executor;

public class WebViewUtils {
	/** Only call for the specific renderer-dead view. Never log page URLs or cookies. */
	public static void destroyAfterRendererGone(WebView view, android.webkit.RenderProcessGoneDetail detail,
			String owner) {
		android.util.Log.w("WebViewRecovery", "renderer_gone owner=" + owner
				+ " crashed=" + detail.didCrash() + " priority=" + detail.rendererPriorityAtExit());
		view.setOnLongClickListener(null);
		view.setDownloadListener(null);
		view.setWebChromeClient(null);
		view.setWebViewClient(null);
		ViewUtils.removeFromParent(view);
		view.destroy();
	}

	@SuppressWarnings("deprecation")
	public static void configureCommonSettings(WebSettings settings) {
		settings.setAllowFileAccess(false);
		settings.setAllowContentAccess(false);
		settings.setAllowFileAccessFromFileURLs(false);
		settings.setAllowUniversalAccessFromFileURLs(false);
		settings.setSafeBrowsingEnabled(true);
		settings.setUserAgentString(UserAgentProvider.getInstance().getUserAgent());
	}

	public static void clearCookie(Runnable completion) {
		// The Arhivach native copy must not outlive the WebView cookies it was taken from.
		com.mishiranu.dashchan.chan.arhivach.ArhivachBrowserSession.clearStoredClearance("webview_clear");
		// The same applies to the 1chan.ca native copy.
		com.mishiranu.dashchan.chan.onechan.OnechanBrowserSession.clearStoredClearance("webview_clear");
		CookieManager.getInstance().removeAllCookies(removed -> {
			if (completion != null) completion.run();
		});
	}

	public static void clearAll(WebView webView, Runnable completion) {
		if (webView != null) {
			webView.clearCache(true);
		}
		WebViewDatabase webViewDatabase = WebViewDatabase.getInstance(MainApplication.getInstance());
		webViewDatabase.clearHttpAuthUsernamePassword();
		WebStorage.getInstance().deleteAllData();
		// Both true (removed) and false (already empty) mean the asynchronous operation finished.
		clearCookie(completion);
	}

	public static String getProviderSummary(Context context) {
		PackageInfo packageInfo = null;
		try {
			packageInfo = WebView.getCurrentWebViewPackage();
		} catch (RuntimeException e) {
			e.printStackTrace();
		}
		if (packageInfo == null) {
			return null;
		}

		CharSequence label = null;
		ApplicationInfo applicationInfo = packageInfo.applicationInfo;
		if (applicationInfo != null) {
			try {
				label = applicationInfo.loadLabel(context.getPackageManager());
			} catch (RuntimeException e) {
				e.printStackTrace();
			}
		}

		String packageName = packageInfo.packageName;
		String versionName = packageInfo.versionName;
		StringBuilder builder = new StringBuilder(!StringUtils.isEmpty(label)
				? label.toString() : StringUtils.emptyIfNull(packageName));
		if (!StringUtils.isEmpty(versionName)) {
			if (builder.length() > 0) {
				builder.append(' ');
			}
			builder.append(versionName);
		}
		if (!StringUtils.isEmpty(packageName)) {
			if (builder.length() > 0) {
				builder.append(" (").append(packageName).append(')');
			} else {
				builder.append(packageName);
			}
		}
		return builder.length() > 0 ? builder.toString() : null;
	}

	// Never inspect hidden Android fields for normal, PROXY_OVERRIDE-capable WebViews.
	// Keep the old best-effort fallback isolated for outdated/vendor providers.
	private static class LegacyProxyFields {
		private static final Field APPLICATION_LOADED_APK;
		private static final Field LOADED_APK_RECEIVERS;

		static {
			Field applicationLoadedApkField = null;
			Field loadedApkReceiversField = null;
			try {
				applicationLoadedApkField = Application.class.getField("mLoadedApk");
				loadedApkReceiversField = applicationLoadedApkField.getType().getDeclaredField("mReceivers");
				loadedApkReceiversField.setAccessible(true);
			} catch (Exception e) {
				applicationLoadedApkField = null;
				loadedApkReceiversField = null;
			}
			APPLICATION_LOADED_APK = applicationLoadedApkField;
			LOADED_APK_RECEIVERS = loadedApkReceiversField;
		}
	}

	private static BroadcastReceiver findProxyChangeReceiver(Map<?, ?> receivers) {
		for (Map.Entry<?, ?> entry : receivers.entrySet()) {
			Object value = entry.getValue();
			if (value instanceof Map) {
				BroadcastReceiver result = findProxyChangeReceiver((Map<?, ?>) value);
				if (result != null) {
					return result;
				}
			} else {
				Object key = entry.getKey();
				if (key instanceof BroadcastReceiver && key.getClass().getName().contains("ProxyChangeListener")) {
					return (BroadcastReceiver) key;
				}
			}
		}
		return null;
	}

	private static final Executor EXECUTOR = Runnable::run;

	public static void setProxy(Context context, HttpClient.ProxyData proxyData, Runnable callback) {
		if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
			if (proxyData != null) {
				String uriString = (proxyData.socks ? "socks" : "http") + "://"
						+ proxyData.host + ":" + proxyData.port;
				ProxyController.getInstance().setProxyOverride(new ProxyConfig.Builder()
						.addProxyRule(uriString).build(), EXECUTOR, callback);
			} else {
				ProxyController.getInstance().clearProxyOverride(EXECUTOR, callback);
			}
		} else {
			setHttpProxy(context, proxyData != null && !proxyData.socks
					? new Pair<>(proxyData.host, proxyData.port) : null);
			if (callback != null) {
				callback.run();
			}
		}
	}

	private static void setHttpProxy(Context context, Pair<String, Integer> proxy) {
		String hostProperty = proxy != null ? proxy.first : "";
		String portProperty = proxy != null ? proxy.second.toString() : "";
		System.setProperty("http.proxyHost", hostProperty);
		System.setProperty("http.proxyPort", portProperty);
		System.setProperty("https.proxyHost", hostProperty);
		System.setProperty("https.proxyPort", portProperty);

		if (LegacyProxyFields.APPLICATION_LOADED_APK != null && LegacyProxyFields.LOADED_APK_RECEIVERS != null) {
			Context applicationContext = context.getApplicationContext();
			Map<?, ?> receivers = null;
			try {
				Object loadedApk = LegacyProxyFields.APPLICATION_LOADED_APK.get(applicationContext);
				receivers = (Map<?, ?>) LegacyProxyFields.LOADED_APK_RECEIVERS.get(loadedApk);
			} catch (Exception e) {
				e.printStackTrace();
			}
			BroadcastReceiver proxyChangeListener = receivers != null ? findProxyChangeReceiver(receivers) : null;
			if (proxyChangeListener != null) {
				Intent intent = new Intent(Proxy.PROXY_CHANGE_ACTION);
				String name = "android.intent.extra.PROXY_INFO";
				intent.putExtra(name, proxy != null ? ProxyInfo.buildDirectProxy(proxy.first, proxy.second) : null);
				proxyChangeListener.onReceive(applicationContext, intent);
			}
		}
	}
}
