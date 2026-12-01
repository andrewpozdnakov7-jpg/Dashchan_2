package com.mishiranu.dashchan.util;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Browser;
import android.util.Pair;
import androidx.browser.customtabs.CustomTabColorSchemeParams;
import androidx.browser.customtabs.CustomTabsIntent;
import chan.content.Chan;
import chan.content.ChanLocator;
import chan.content.ChanManager;
import chan.http.CookieBuilder;
import chan.http.FirewallResolver;
import chan.util.CommonUtils;
import chan.util.StringUtils;
import com.mishiranu.dashchan.ui.MainNavigationIntent;
import com.mishiranu.dashchan.C;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.AdvancedPreferences;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.RestartActivity;
import com.mishiranu.dashchan.content.service.AudioPlayerService;
import com.mishiranu.dashchan.media.VideoPlayer;
import com.mishiranu.dashchan.ui.PrivateBrowserActivity;
import com.mishiranu.dashchan.ui.YouTubePlayerActivity;
import com.mishiranu.dashchan.widget.ThemeEngine;
import com.mishiranu.dashchan.widget.ClickableToast;
import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

public class NavigationUtils {
	public enum BrowserType {AUTO, INTERNAL, EXTERNAL, APP_WEBVIEW}

	public static void openSystemBrowser(Context context, Uri uri) {
		Intent intent = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER)
				.setData(uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
		try {
			context.startActivity(intent);
		} catch (ActivityNotFoundException e) {
			// Some Android variants do not expose CATEGORY_APP_BROWSER. Fall back to a regular external URI.
			try {
				context.startActivity(new Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
						.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
			} catch (ActivityNotFoundException exception) {
				ClickableToast.show(R.string.unknown_address);
			} catch (Exception exception) {
				ClickableToast.show(exception.getMessage());
			}
		} catch (Exception e) {
			ClickableToast.show(e.getMessage());
		}
	}

	public static void handleUri(Context context, String chanName, Uri uri, BrowserType browserType) {
		if (chanName != null) {
			uri = Chan.get(chanName).locator.convert(uri);
		}
		if (handleYouTubeUri(context, uri)) {
			return;
		}
		boolean isWeb = Chan.getFallback().locator.isWebScheme(uri);
		Intent intent;
		boolean forceWebView = browserType == BrowserType.APP_WEBVIEW;
		boolean internalBrowser = isWeb && (forceWebView || browserType == BrowserType.INTERNAL || browserType == BrowserType.AUTO &&
				Preferences.isUseInternalBrowser());
		if (internalBrowser && browserType == BrowserType.AUTO) {
			ChanManager manager = ChanManager.getInstance();
			PackageManager packageManager = context.getPackageManager();
			HashSet<ComponentName> names = new HashSet<>();
			List<ResolveInfo> infos = packageManager.queryIntentActivities(new Intent(Intent.ACTION_VIEW, uri),
					PackageManager.MATCH_DEFAULT_ONLY);
			for (ResolveInfo info : infos) {
				ActivityInfo activityInfo = info.activityInfo;
				String packageName = activityInfo.applicationInfo.packageName;
				if (!manager.isExtensionPackage(packageName)) {
					names.add(new ComponentName(packageName, activityInfo.name));
				}
			}
			infos = packageManager.queryIntentActivities(new Intent(Intent.ACTION_VIEW, Uri.parse("http://google.com")),
					PackageManager.MATCH_DEFAULT_ONLY);
			for (ResolveInfo info : infos) {
				ActivityInfo activityInfo = info.activityInfo;
				names.remove(new ComponentName(activityInfo.applicationInfo.packageName, activityInfo.name));
			}
			internalBrowser = names.size() == 0;
		}
		if (internalBrowser) {
			if (Preferences.isUsePrivateBrowser()) {
				intent = PrivateBrowserActivity.createIntent(context, uri);
			} else if (!forceWebView && openCustomTab(context, uri)) {
				return;
			} else {
				// Keep an in-app fallback for devices without a Custom Tabs provider.
				intent = MainNavigationIntent.create(context).setAction(C.ACTION_BROWSER).setData(uri);
			}
		} else {
			boolean attachmentUri = chanName != null && Chan.get(chanName).locator.safe(false).isAttachmentUri(uri);
			boolean allowCustomTab = browserType != BrowserType.AUTO || Preferences.isUseInternalBrowser();
			if (isWeb && !attachmentUri && allowCustomTab && openCustomTab(context, uri)) {
				return;
			}
			intent = new Intent(Intent.ACTION_VIEW, uri);
			intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
			intent.putExtra(Browser.EXTRA_APPLICATION_ID, context.getPackageName());
			intent.putExtra(C.EXTRA_FROM_CLIENT, true);
			if (chanName != null) {
				Chan chan = Chan.get(chanName);
				if (chan.locator.safe(false).isAttachmentUri(uri)) {
					String userAgent = AdvancedPreferences.getUserAgent(chanName);
					FirewallResolver.Identifier resolverIdentifier = new FirewallResolver
							.Identifier(userAgent, true);
					CookieBuilder cookieBuilder = FirewallResolver.Implementation.getInstance()
							.collectCookies(chan, uri, resolverIdentifier, true);
					if (!cookieBuilder.isEmpty()) {
						// For MX Player, see https://sites.google.com/site/mxvpen/api
						intent.putExtra("headers", new String[] {"User-Agent", userAgent,
								"Cookie", cookieBuilder.build()});
					}
				}
			}
			if (!isWeb) {
				intent = Intent.createChooser(intent, null);
			}
		}
		try {
			context.startActivity(intent);
		} catch (ActivityNotFoundException e) {
			ClickableToast.show(R.string.unknown_address);
		} catch (Exception e) {
			ClickableToast.show(e.getMessage());
		}
	}

	public static boolean handleYouTubeUri(Context context, Uri uri) {
		if (!YouTubePlayerActivity.isYouTubeUri(uri)) {
			return false;
		}
		if (Preferences.getYouTubeOpenMode() == Preferences.YouTubeOpenMode.SLOOOP) {
			try {
				Intent intent = YouTubePlayerActivity.createIntent(context, uri);
				if (!(context instanceof Activity)) {
					intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
				}
				context.startActivity(intent);
			} catch (ActivityNotFoundException | SecurityException | IllegalStateException e) {
				openYouTubeExternal(context, uri);
			}
		} else {
			openYouTubeExternal(context, uri);
		}
		return true;
	}

	private static void openYouTubeExternal(Context context, Uri uri) {
		try {
			context.startActivity(YouTubePlayerActivity.createExternalPlayerIntent(uri)
					.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
		} catch (ActivityNotFoundException | SecurityException e) {
			try {
				context.startActivity(new Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
						.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
			} catch (ActivityNotFoundException | SecurityException exception) {
				ClickableToast.show(R.string.unknown_address);
			}
		}
	}

	private static boolean openCustomTab(Context context, Uri uri) {
		try {
			int toolbarColor = ThemeEngine.getTheme(context).primary | 0xff000000;
			CustomTabColorSchemeParams colorSchemeParams = new CustomTabColorSchemeParams.Builder()
					.setToolbarColor(toolbarColor)
					.build();
			CustomTabsIntent customTabsIntent = new CustomTabsIntent.Builder()
					.setShowTitle(true)
					.setDefaultColorSchemeParams(colorSchemeParams)
					.build();
			customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
			customTabsIntent.intent.putExtra(Browser.EXTRA_APPLICATION_ID, context.getPackageName());
			customTabsIntent.launchUrl(context, uri);
			return true;
		} catch (ActivityNotFoundException e) {
			return false;
		} catch (RuntimeException e) {
			e.printStackTrace();
			return false;
		}
	}

	public static void handleUriInternal(Context context, String chanName, Uri uri) {
		Chan uriChan = Chan.getPreferred(null, uri);
		if (uriChan.name != null) {
			chanName = uriChan.name;
		}
		ChanLocator locator = Chan.getFallback().locator;
		boolean handled = false;
		if (chanName != null && locator.safe(false).isAttachmentUri(uri)) {
			Uri internalUri = locator.convert(uri);
			String fileName = locator.createAttachmentFileName(internalUri);
			if (locator.isImageUri(internalUri) || locator.isVideoUri(internalUri) && isOpenableVideoPath(fileName)) {
				openImageVideo(context, internalUri);
				handled = true;
			} else if (locator.isAudioUri(internalUri)) {
				AudioPlayerService.start(context, chanName, internalUri, fileName);
				handled = true;
			}
		}
		if (!handled && locator.isWebScheme(uri)) {
			String path = uri.getPath();
			if (locator.isImageExtension(path) || locator.isVideoExtension(path) && isOpenableVideoPath(path)) {
				openImageVideo(context, uri);
				handled = true;
			}
		}
		if (!handled) {
			handleUri(context, chanName, uri, BrowserType.AUTO);
		}
	}

	public static void openImageVideo(Context context, Uri uri) {
		context.startActivity(MainNavigationIntent.create(context).setAction(C.ACTION_GALLERY).setData(uri));
	}

	public static boolean isOpenableVideoPath(String path) {
		return isOpenableVideoExtension(StringUtils.getFileExtension(path));
	}

	public static boolean isOpenableVideoExtension(String extension) {
		return Preferences.isUseVideoPlayer() && VideoPlayer.isLoaded() &
				C.OPENABLE_VIDEO_EXTENSIONS.contains(extension);
	}

	public static void shareText(Context context, String subject, String text, Uri uri) {
		Intent intent = new Intent(Intent.ACTION_SEND);
		intent.setType("text/plain");
		intent.putExtra(Intent.EXTRA_SUBJECT, subject);
		intent.putExtra(Intent.EXTRA_TEXT, text);
		intent = Intent.createChooser(intent, null);
		if (uri != null) {
			List<ResolveInfo> activities = context.getPackageManager().queryIntentActivities
					(new Intent(Intent.ACTION_VIEW).setData(uri), PackageManager.MATCH_DEFAULT_ONLY);
			if (activities != null && !activities.isEmpty()) {
				HashSet<String> filterPackageNames = new HashSet<>();
				filterPackageNames.add(context.getPackageName());
				for (ChanManager.ExtensionItem extensionItem : ChanManager.getInstance().getExtensionItems()) {
					filterPackageNames.add(extensionItem.packageName);
				}
				ArrayList<Intent> browserIntents = new ArrayList<>();
				for (ResolveInfo resolveInfo : activities) {
					if (!filterPackageNames.contains(resolveInfo.activityInfo.packageName)) {
						browserIntents.add(new Intent(Intent.ACTION_VIEW).setData(uri)
								.setComponent(new ComponentName(resolveInfo.activityInfo.packageName,
								resolveInfo.activityInfo.name)));
					}
				}
				if (!browserIntents.isEmpty()) {
					intent.putExtra(Intent.EXTRA_INITIAL_INTENTS, CommonUtils.toArray(browserIntents, Intent.class));
				}
			}
		}
		context.startActivity(intent);
	}

	public static void shareLink(Context context, String subject, Uri uri) {
		shareText(context, subject, uri.toString(), uri);
	}

	public static void shareFile(Context context, File file, String fileName) {
		Pair<Uri, String> data = CacheManager.getInstance().prepareAttachmentForShare(file, fileName);
		if (data == null) {
			ClickableToast.show(R.string.cache_is_unavailable);
			return;
		}
		Intent shareIntent = new Intent(Intent.ACTION_SEND)
				.setType(data.second)
				.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
				.putExtra(Intent.EXTRA_STREAM, data.first);
		shareIntent.setClipData(ClipData.newUri(context.getContentResolver(), fileName, data.first));
		context.startActivity(Intent.createChooser(shareIntent, null));
	}

	public static boolean copyFileToClipboard(Context context, File file, String fileName) {
		Pair<Uri, String> data = CacheManager.getInstance().prepareFileForShare(file, fileName);
		if (data == null) {
			ClickableToast.show(R.string.cache_is_unavailable);
			return false;
		}
		ClipboardManager clipboardManager = context.getSystemService(ClipboardManager.class);
		if (clipboardManager == null) {
			ClickableToast.show(R.string.unknown_error);
			return false;
		}
		clipboardManager.setPrimaryClip(ClipData.newUri(context.getContentResolver(), fileName, data.first));
		return true;
	}

	public static void restartApplication(Context context) {
		context.startActivity(RestartActivity.createIntent(context));
		System.exit(0);
	}
}
