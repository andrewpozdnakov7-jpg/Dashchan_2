package com.mishiranu.dashchan.content;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.UriPermission;
import android.content.res.Configuration;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Pair;
import chan.content.Chan;
import chan.content.ChanConfiguration;
import chan.content.ChanManager;
import chan.util.StringUtils;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.media.PlaybackSpeed;
import com.mishiranu.dashchan.media.PlayerButtonsLayout;
import com.mishiranu.dashchan.media.VideoPanelStyle;
import com.mishiranu.dashchan.content.translation.TranslationEngine;
import com.mishiranu.dashchan.util.SharedPreferences;
import com.mishiranu.dashchan.util.SystemNavigationMode;
import com.mishiranu.dashchan.widget.ClickableToast;
import java.io.File;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public class Preferences {
	public static final String KEY_DRAWER_CUSTOM_ORDER = "drawer_custom_order";
	private static final String KEY_DRAWER_SECTION_ORDER = "drawer_section_order";
	public static final String KEY_DRAWER_HIDDEN_SECTIONS = "drawer_hidden_sections";

	public enum DrawerSection {
		MY_BOARDS("my_boards", R.string.combined_feeds),
		PAGES("pages", R.string.open_pages__noun),
		FAVORITE_THREADS("favorite_threads", R.string.favorite_threads),
		FAVORITE_BOARDS("favorite_boards", R.string.favorite_boards),
		BOARDS("boards", R.string.boards),
		USER_BOARDS("user_boards", R.string.user_boards),
		REPLIES("replies", R.string.replies),
		HISTORY("history", R.string.history),
		ARCHIVES("archives", R.string.local_archives),
		CACHED_MEDIA("cached_media", R.string.cached_media),
		REDDIT_APP("reddit_app", R.string.reddit_official_app),
		SETTINGS("settings", R.string.preferences);

		public final String key;
		public final int titleResId;

		DrawerSection(String key, int titleResId) {
			this.key = key;
			this.titleResId = titleResId;
		}

		public boolean canHide() { return this != SETTINGS; }
		public boolean isAvailable() { return this != CACHED_MEDIA || isCachedMediaGalleryEnabled(); }
	}

	public static boolean isDrawerCustomOrderEnabled() {
		return PREFERENCES.getBoolean(KEY_DRAWER_CUSTOM_ORDER, false);
	}

	public static List<DrawerSection> getDefaultDrawerSectionOrder() {
		ArrayList<DrawerSection> result = new ArrayList<>(Arrays.asList(DrawerSection.values()));
		if (getPagesListMode() == PagesListMode.FAVORITES_FIRST) {
			result.remove(DrawerSection.FAVORITE_THREADS);
			result.remove(DrawerSection.FAVORITE_BOARDS);
			result.add(0, DrawerSection.FAVORITE_BOARDS);
			result.add(0, DrawerSection.FAVORITE_THREADS);
		}
		return result;
	}

	public static List<DrawerSection> getDrawerSectionOrder() {
		ArrayList<DrawerSection> result = new ArrayList<>();
		String saved = PREFERENCES.getString(KEY_DRAWER_SECTION_ORDER, "");
		for (String key : saved.split(",")) {
			for (DrawerSection section : DrawerSection.values()) {
				if (section.key.equals(key) && !result.contains(section)) result.add(section);
			}
		}
		// Recover incomplete/old settings without duplicates or losing newly added sections.
		for (DrawerSection section : getDefaultDrawerSectionOrder()) {
			if (!result.contains(section)) {
				if (section == DrawerSection.CACHED_MEDIA && result.contains(DrawerSection.ARCHIVES)) {
					result.add(result.indexOf(DrawerSection.ARCHIVES) + 1, section);
				} else result.add(section);
			}
		}
		return result;
	}

	public static void setDrawerSectionOrder(List<DrawerSection> sections) {
		ArrayList<String> keys = new ArrayList<>();
		for (DrawerSection section : sections) {
			if (!keys.contains(section.key)) keys.add(section.key);
		}
		if (!keys.contains(DrawerSection.CACHED_MEDIA.key)) {
			int position = getDrawerSectionOrder().indexOf(DrawerSection.CACHED_MEDIA);
			keys.add(Math.max(0, Math.min(position, keys.size())), DrawerSection.CACHED_MEDIA.key);
		}
		PREFERENCES.editAsync().put(KEY_DRAWER_SECTION_ORDER, String.join(",", keys)).close();
	}

	public static void resetDrawerSectionOrder() {
		PREFERENCES.editAsync().remove(KEY_DRAWER_SECTION_ORDER).close();
	}

	/** Visibility is independent of custom ordering and of each forum's available features. */
	public static Set<DrawerSection> getHiddenDrawerSections() {
		Set<String> keys = PREFERENCES.getStringSet(KEY_DRAWER_HIDDEN_SECTIONS, Collections.emptySet());
		Set<DrawerSection> result = java.util.EnumSet.noneOf(DrawerSection.class);
		for (DrawerSection section : DrawerSection.values()) {
			if (section.canHide() && keys.contains(section.key)) result.add(section);
		}
		return result;
	}

	public static boolean isDrawerSectionVisible(DrawerSection section) {
		return !section.canHide() || !PREFERENCES.getStringSet(KEY_DRAWER_HIDDEN_SECTIONS,
				Collections.emptySet()).contains(section.key);
	}

	public static void setDrawerSectionVisible(DrawerSection section, boolean visible) {
		if (!section.canHide()) return;
		// Copy Android's set before editing. Preserve unknown keys for newer app versions.
		Set<String> hidden = new HashSet<>(PREFERENCES.getStringSet(KEY_DRAWER_HIDDEN_SECTIONS,
				Collections.emptySet()));
		if (visible) hidden.remove(section.key); else hidden.add(section.key);
		hidden.remove(DrawerSection.SETTINGS.key);
		try (SharedPreferences.Editor editor = PREFERENCES.editAsync()) {
			if (hidden.isEmpty()) editor.remove(KEY_DRAWER_HIDDEN_SECTIONS);
			else editor.put(KEY_DRAWER_HIDDEN_SECTIONS, hidden);
		}
	}

	public static void resetDrawerMenu() {
		try (SharedPreferences.Editor editor = PREFERENCES.editAsync()) {
			editor.remove(KEY_DRAWER_SECTION_ORDER);
			editor.remove(KEY_DRAWER_HIDDEN_SECTIONS);
			editor.remove(KEY_DRAWER_CUSTOM_ORDER);
		}
	}

	public static final SharedPreferences PREFERENCES;

	private static final String PREFERENCES_NAME = "preferences";
	private static final String PREFERENCES_RESTORE_NAME = "preferences.restore";

	static {
		MainApplication application = MainApplication.getInstance();
		if (application.isMainProcess()) {
			File newFile = getPreferencesFile(application, PREFERENCES_NAME);
			File newBackupFile = new File(newFile.getParentFile(), newFile.getName() + ".bak");
			if (!newFile.exists() && !newBackupFile.exists()) {
				// Rename preferences file
				File oldFile = getPreferencesFile(application, application.getPackageName() + "_preferences");
				File oldBackupFile = new File(oldFile.getParentFile(), oldFile.getName() + ".bak");
				if (oldBackupFile.exists()) {
					oldBackupFile.renameTo(newBackupFile);
				}
				if (oldFile.exists()) {
					oldFile.renameTo(newFile);
				}
			}
			File restoreFile = getPreferencesFile(application, PREFERENCES_RESTORE_NAME);
			try {
				com.mishiranu.dashchan.content.security.PreferencesRestore.applyPending(application, restoreFile, newFile);
			} catch (java.io.IOException e) {
				// Keep the restore pending and the current settings. Never switch the folder if
				// the separately stored destructive-deletion consent cannot be durably revoked.
				android.util.Log.w("Preferences", "Settings restore deferred: safety state unavailable");
			}
			// Check after legacy rename/restore, before opening the store: a missing logo key
			// in existing preferences means the historical default, not a fresh installation.
			boolean existingSettings = newFile.exists() || newBackupFile.exists() || restoreFile.exists();
			PREFERENCES = new SharedPreferences(application, PREFERENCES_NAME);
			LauncherIconManager.initializeInstallationLogo(PREFERENCES, existingSettings);
		} else if (application.isPrivateBrowserProcess()) {
			// The private browser has no settings controls. It only needs a fresh snapshot for locale, theme,
			// certificate verification, and other presentation choices during its short-lived process.
			PREFERENCES = new SharedPreferences(application, PREFERENCES_NAME);
		} else {
			PREFERENCES = null;
		}
	}

	private static final String SPECIAL_CHAN_NAME_GENERAL = "general";
	private static final String SPECIAL_CHAN_NAME_CLOUDFLARE = "cloudflare";

	public static final String[] SPECIAL_EXTENSION_NAMES = {
			SPECIAL_CHAN_NAME_GENERAL,
			SPECIAL_CHAN_NAME_CLOUDFLARE
	};

	public static class ChanKey {
		private final String key;

		private ChanKey(String key) {
			this.key = key;
		}

		public String bind(String chanName) {
			return chanName + "_" + key;
		}
	}

	private static File getPreferencesFile(MainApplication application, String name) {
		return new File(application.getSharedPrefsDir(), name + ".xml");
	}

	public static Pair<File, File> getFilesForBackup() {
		File preferences = getPreferencesFile(MainApplication.getInstance(), PREFERENCES_NAME);
		File restore = getPreferencesFile(MainApplication.getInstance(), PREFERENCES_RESTORE_NAME);
		return new Pair<>(preferences, restore);
	}

	public static File getFileForRestore() {
		return getPreferencesFile(MainApplication.getInstance(), PREFERENCES_RESTORE_NAME);
	}

	public static List<String> unpackOrCastMultipleValues(String value, int count) {
		ArrayList<String> values = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			values.add(null);
		}
		if (value != null) {
			try {
				JSONArray jsonArray = new JSONArray(value);
				int length = Math.min(count, jsonArray.length());
				for (int i = 0; i < length; i++) {
					values.set(i, jsonArray.isNull(i) ? null : StringUtils.nullIfEmpty(jsonArray.getString(i)));
				}
				return values;
			} catch (JSONException e) {
				// Backward compatibility
				if (value.length() > 0 && !value.startsWith("[")) {
					values.set(0, value);
				}
			}
		}
		return values;
	}

	public static Map<String, String> unpackOrCastMultipleValues(String value, List<String> keys) {
		HashMap<String, String> values = new HashMap<>(keys.size());
		if (value != null) {
			try {
				JSONObject jsonObject = new JSONObject(value);
				for (String key : keys) {
					String stringValue = jsonObject.optString(key);
					if (!StringUtils.isEmpty(stringValue)) {
						values.put(key, stringValue);
					}
				}
			} catch (JSONException e) {
				// Migration
				List<String> list = unpackOrCastMultipleValues(value, keys.size());
				if (list != null && list.size() == keys.size()) {
					for (int i = 0; i < keys.size(); i++) {
						values.put(keys.get(i), list.get(i));
					}
				}
			}
		}
		return values;
	}

	public static boolean checkHasMultipleValues(List<String> values) {
		boolean hasValues = false;
		if (values != null) {
			for (String value : values) {
				if (value != null) {
					hasValues = true;
					break;
				}
			}
		}
		return hasValues;
	}

	private interface EnumValueProvider<T extends Enum<T>> {
		String getValue(T enumValue);
	}

	private static <T extends Enum<T>> T getEnumValue(String key, T[] values, T defaultValue,
			EnumValueProvider<T> enumValueProvider) {
		String stringValue = PREFERENCES.getString(key, enumValueProvider.getValue(defaultValue));
		for (T value : values) {
			if (enumValueProvider.getValue(value).equals(stringValue)) {
				return value;
			}
		}
		return defaultValue;
	}

	public static final String KEY_APPLICATION_NAME = "application_name";
	private static final String KEY_LOCAL_ARCHIVE_URI_TREES = "local_archive_uri_trees";
	private static final String KEY_EXPANDED_BOARD_CATEGORIES = "expanded_board_categories_";
	private static final String KEY_PIKABU_CUSTOM_COMMUNITIES = "pikabu_custom_communities";
	private static final String KEY_PIKABU_COMMUNITY_CATALOG_VERSION = "pikabu_community_catalog_version";
	private static final int PIKABU_COMMUNITY_CATALOG_VERSION = 1;

	public static List<String> getLocalArchiveUriTrees() {
		Set<String> values = PREFERENCES.getStringSet(KEY_LOCAL_ARCHIVE_URI_TREES, Collections.emptySet());
		return new ArrayList<>(values);
	}

	public static void addLocalArchiveUriTree(Uri uri) {
		HashSet<String> values = new HashSet<>(getLocalArchiveUriTrees());
		values.add(uri.toString());
		PREFERENCES.edit().put(KEY_LOCAL_ARCHIVE_URI_TREES, values).close();
	}

	public static void removeLocalArchiveUriTrees(Collection<String> uriStrings) {
		HashSet<String> values = new HashSet<>(getLocalArchiveUriTrees());
		values.removeAll(uriStrings);
		PREFERENCES.edit().put(KEY_LOCAL_ARCHIVE_URI_TREES, values).close();
	}

	public static final String DEFAULT_APPLICATION_NAME = LauncherIconManager.VALUE_DVACH;
	public static final String KEY_APPLICATION_LOGO = "application_logo";
	public static final String DEFAULT_APPLICATION_LOGO = LauncherIconManager.LOGO_DEFAULT;
	private static final String KEY_FUTURE_POST_TEXT = "future_post_text";

	public static String getApplicationName() {
		String value = PREFERENCES.getString(KEY_APPLICATION_NAME, DEFAULT_APPLICATION_NAME);
		if (LauncherIconManager.VALUE_TOGDACH.equals(value)) {
			value = DEFAULT_APPLICATION_NAME;
			PREFERENCES.edit().put(KEY_APPLICATION_NAME, value).close();
		} else if (LauncherIconManager.VALUE_SLOPCHAN_1.equals(value)
				|| LauncherIconManager.VALUE_SLOPCHAN_2.equals(value)) {
			value = LauncherIconManager.VALUE_SLOPCHAN_PLAIN;
			PREFERENCES.edit().put(KEY_APPLICATION_NAME, value).close();
		}
		return LauncherIconManager.isValidValue(value) ? value : DEFAULT_APPLICATION_NAME;
	}

	public static void setApplicationName(String value) {
		if (LauncherIconManager.isValidValue(value)) {
			PREFERENCES.edit().put(KEY_APPLICATION_NAME, value).close();
		}
	}

	public static String getApplicationLogo() {
		String value = PREFERENCES.getString(KEY_APPLICATION_LOGO, DEFAULT_APPLICATION_LOGO);
		return LauncherIconManager.isValidLogoValue(value) ? value : DEFAULT_APPLICATION_LOGO;
	}

	public static void setApplicationLogo(String value) {
		PREFERENCES.edit().put(KEY_APPLICATION_LOGO,
				LauncherIconManager.isValidLogoValue(value) ? value : DEFAULT_APPLICATION_LOGO).close();
	}

	public static synchronized void storeFuturePostText(String text) {
		text = text != null ? StringUtils.nullIfEmpty(text.trim()) : null;
		if (text != null) {
			String previous = PREFERENCES.getString(KEY_FUTURE_POST_TEXT, null);
			String value = StringUtils.isEmpty(previous) ? text : previous + '\n' + text;
			PREFERENCES.edit().put(KEY_FUTURE_POST_TEXT, value).close();
		}
	}

	public static synchronized String consumeFuturePostText() {
		String text = PREFERENCES.getString(KEY_FUTURE_POST_TEXT, null);
		if (text != null) {
			PREFERENCES.edit().remove(KEY_FUTURE_POST_TEXT).close();
		}
		return text;
	}

	public enum NetworkMode {
		ALWAYS("always", R.string.always, o -> true),
		// Keep the serialized value so existing settings/backups retain the selected mode.
		WIFI_MOBILE("wifi_3g", R.string.wifi_or_mobile, NetworkObserver::isWifiOrMobileConnected),
		WIFI("wifi", R.string.wifi_only, NetworkObserver::isWifiConnected),
		NEVER("never", R.string.never, o -> false);

		private static final EnumValueProvider<NetworkMode> VALUE_PROVIDER = o -> o.value;

		private interface Check {
			boolean isNetworkAvailable(NetworkObserver networkObserver);
		}

		public final String value;
		public final int titleResId;
		private final Check check;

		NetworkMode(String value, int titleResId, Check check) {
			this.value = value;
			this.titleResId = titleResId;
			this.check = check;
		}

		public boolean isNetworkAvailable(NetworkObserver networkObserver) {
			return check.isNetworkAvailable(networkObserver);
		}
	}

	private static NetworkMode getNetworkModeGeneric(String key, NetworkMode defaultValue) {
		return getEnumValue(key, NetworkMode.values(), defaultValue, NetworkMode.VALUE_PROVIDER);
	}

	public static final ChanKey KEY_HIDE_AI_POSTS = new ChanKey("hide_ai_posts");
	public static final boolean DEFAULT_HIDE_AI_POSTS = true;

	public static boolean isHideAIPosts(Chan chan) {
		if (chan.configuration.getOption(ChanConfiguration.OPTION_AI_POSTING)) {
			return PREFERENCES.getBoolean(KEY_HIDE_AI_POSTS.bind(chan.name), DEFAULT_HIDE_AI_POSTS);
		} else {
			return false;
		}
	}

	public static final ChanKey KEY_CLASSIC_MONKEY_RESPONSES = new ChanKey("classic_monkey_responses");
	public static final boolean DEFAULT_CLASSIC_MONKEY_RESPONSES = false;

	public static boolean isClassicMonkeyResponses(Chan chan) {
		if (chan.configuration.getOption(ChanConfiguration.OPTION_AI_POSTING)) {
			return PREFERENCES.getBoolean(KEY_CLASSIC_MONKEY_RESPONSES.bind(chan.name),
					DEFAULT_CLASSIC_MONKEY_RESPONSES);
		} else {
			return false;
		}
	}

	public static final String KEY_TOUCH_FEEDBACK = "touch_feedback";
	public static final String DEFAULT_TOUCH_FEEDBACK = "normal";
	public static final String KEY_TOUCH_FEEDBACK_INTENSITY = "touch_feedback_intensity";
	public static final int DEFAULT_TOUCH_FEEDBACK_INTENSITY = 30;

	public static int getTouchFeedbackIntensity() {
		String mode = PREFERENCES.getString(KEY_TOUCH_FEEDBACK, DEFAULT_TOUCH_FEEDBACK);
		if ("off".equals(mode)) return 0;
		if (!"dimmed".equals(mode)) return 100;
		return Math.max(0, Math.min(100, PREFERENCES.getInt(KEY_TOUCH_FEEDBACK_INTENSITY,
				DEFAULT_TOUCH_FEEDBACK_INTENSITY)));
	}

	public static final String KEY_ACTIVE_SCROLLBAR = "active_scrollbar";
	public static final String KEY_THREAD_QUICK_NAVIGATION = "thread_quick_navigation";
	public static final String DEFAULT_THREAD_QUICK_NAVIGATION = "right";
	public static final String KEY_THREAD_QUICK_NAVIGATION_TRANSPARENCY = "thread_quick_navigation_transparency";
	public static final int DEFAULT_THREAD_QUICK_NAVIGATION_TRANSPARENCY = 90;

	public static int getThreadQuickNavigationTransparency() {
		return Math.max(0, Math.min(100, PREFERENCES.getInt(KEY_THREAD_QUICK_NAVIGATION_TRANSPARENCY,
				DEFAULT_THREAD_QUICK_NAVIGATION_TRANSPARENCY)));
	}

	public static String getThreadQuickNavigation() {
		return PREFERENCES.getString(KEY_THREAD_QUICK_NAVIGATION, DEFAULT_THREAD_QUICK_NAVIGATION);
	}

	public static final boolean DEFAULT_ACTIVE_SCROLLBAR = true;

	public static boolean isActiveScrollbar() {
		return PREFERENCES.getBoolean(KEY_ACTIVE_SCROLLBAR, DEFAULT_ACTIVE_SCROLLBAR);
	}

	public enum PopupColorMode {
		CONTRAST("contrast", R.string.popup_colors_contrast),
		THEME("theme", R.string.popup_colors_theme),
		TOOLBAR("toolbar", R.string.popup_colors_toolbar),
		CUSTOM("custom", R.string.popup_colors_custom);

		public final String value;
		public final int titleResId;

		PopupColorMode(String value, int titleResId) {
			this.value = value;
			this.titleResId = titleResId;
		}
	}

	public static final String KEY_POPUP_COLOR_MODE = "popup_color_mode";
	public static final PopupColorMode DEFAULT_POPUP_COLOR_MODE = PopupColorMode.TOOLBAR;
	public static final String KEY_POPUP_BACKGROUND = "popup_background";
	public static final String KEY_POPUP_FOREGROUND = "popup_foreground";
	private static final String KEY_POPUP_TOOLBAR_DEFAULT_MIGRATED = "popup_toolbar_default_migrated";

	static {
		// Apply the new default once, including explicitly selected old modes.
		// Preserve custom color values and all choices made after this migration.
		if (PREFERENCES != null && MainApplication.getInstance().isMainProcess()
				&& !PREFERENCES.getBoolean(KEY_POPUP_TOOLBAR_DEFAULT_MIGRATED, false)) {
			try (SharedPreferences.Editor editor = PREFERENCES.edit()) {
				editor.put(KEY_POPUP_COLOR_MODE, DEFAULT_POPUP_COLOR_MODE.value);
				editor.put(KEY_POPUP_TOOLBAR_DEFAULT_MIGRATED, true);
			}
		}
	}

	public static PopupColorMode getPopupColorMode() {
		return getEnumValue(KEY_POPUP_COLOR_MODE, PopupColorMode.values(), DEFAULT_POPUP_COLOR_MODE, o -> o.value);
	}

	public static int getPopupBackground() {
		return PREFERENCES.getInt(KEY_POPUP_BACKGROUND, 0xff303030) | 0xff000000;
	}

	public static int getPopupForeground() {
		return PREFERENCES.getInt(KEY_POPUP_FOREGROUND, 0xffffffff) | 0xff000000;
	}

	public static void resetPopupColors() {
		PREFERENCES.edit().remove(KEY_POPUP_COLOR_MODE).remove(KEY_POPUP_BACKGROUND)
				.remove(KEY_POPUP_FOREGROUND).close();
	}

	public enum PostMarksColorMode {
		DEFAULT("default", R.string.post_marks_colors_default),
		THEME("theme", R.string.post_marks_colors_theme),
		CUSTOM("custom", R.string.post_marks_colors_custom);

		private static final EnumValueProvider<PostMarksColorMode> VALUE_PROVIDER = o -> o.value;

		public final String value;
		public final int titleResId;

		PostMarksColorMode(String value, int titleResId) {
			this.value = value;
			this.titleResId = titleResId;
		}
	}

	public static final String KEY_POST_MARKS_COLOR_MODE = "post_marks_color_mode";
	public static final PostMarksColorMode DEFAULT_POST_MARKS_COLOR_MODE = PostMarksColorMode.DEFAULT;
	public static final String KEY_USER_POST_MARK_COLOR = "user_post_mark_color";
	public static final String KEY_REPLY_POST_MARK_COLOR = "reply_post_mark_color";
	public static final int DEFAULT_USER_POST_MARK_COLOR = 0xff4cae4f;
	public static final int DEFAULT_REPLY_POST_MARK_COLOR = 0xfff76e64;

	public static PostMarksColorMode getPostMarksColorMode() {
		return getEnumValue(KEY_POST_MARKS_COLOR_MODE, PostMarksColorMode.values(),
				DEFAULT_POST_MARKS_COLOR_MODE, PostMarksColorMode.VALUE_PROVIDER);
	}

	public static int getUserPostMarkColor() {
		return PREFERENCES.getInt(KEY_USER_POST_MARK_COLOR, DEFAULT_USER_POST_MARK_COLOR) | 0xff000000;
	}

	public static int getReplyPostMarkColor() {
		return PREFERENCES.getInt(KEY_REPLY_POST_MARK_COLOR, DEFAULT_REPLY_POST_MARK_COLOR) | 0xff000000;
	}

	public static void setUserPostMarkColor(int color) {
		PREFERENCES.edit().put(KEY_USER_POST_MARK_COLOR, color | 0xff000000).close();
	}

	public static void setReplyPostMarkColor(int color) {
		PREFERENCES.edit().put(KEY_REPLY_POST_MARK_COLOR, color | 0xff000000).close();
	}

	public static void resetPostMarksColors() {
		PREFERENCES.edit().remove(KEY_POST_MARKS_COLOR_MODE)
				.remove(KEY_USER_POST_MARK_COLOR).remove(KEY_REPLY_POST_MARK_COLOR).close();
	}

	public static final String KEY_ADVANCED_SEARCH = "advanced_search";
	public static final boolean DEFAULT_ADVANCED_SEARCH = false;

	public static boolean isAdvancedSearch() {
		return PREFERENCES.getBoolean(KEY_ADVANCED_SEARCH, DEFAULT_ADVANCED_SEARCH);
	}

	public static final String KEY_ALL_ATTACHMENTS = "all_attachments";
	public static final boolean DEFAULT_ALL_ATTACHMENTS = false;

	public static boolean isAllAttachments() {
		return PREFERENCES.getBoolean(KEY_ALL_ATTACHMENTS, DEFAULT_ALL_ATTACHMENTS);
	}

	public static final String KEY_AUTO_REFRESH_INTERVAL = "auto_refresh_interval";
	public static final int DISABLED_AUTO_REFRESH_INTERVAL = 0;
	public static final int MIN_AUTO_REFRESH_INTERVAL = 15;
	public static final int MAX_AUTO_REFRESH_INTERVAL = 90;
	public static final int STEP_AUTO_REFRESH_INTERVAL = 5;
	public static final int DEFAULT_AUTO_REFRESH_INTERVAL = DISABLED_AUTO_REFRESH_INTERVAL;

	public static int getAutoRefreshInterval() {
		int value = PREFERENCES.getInt(KEY_AUTO_REFRESH_INTERVAL, DEFAULT_AUTO_REFRESH_INTERVAL);
		return value > MAX_AUTO_REFRESH_INTERVAL ? MAX_AUTO_REFRESH_INTERVAL
				: value < MIN_AUTO_REFRESH_INTERVAL ? DISABLED_AUTO_REFRESH_INTERVAL : value;
	}

	static {
		if (PREFERENCES != null) {
			String key = "auto_refresh_mode";
			String value = PREFERENCES.getString(key, null);
			if (value != null) {
				boolean enabled = "enabled".equals(value);
				try (SharedPreferences.Editor editor = PREFERENCES.edit()) {
					editor.remove(value);
					if (!enabled) {
						editor.put(KEY_AUTO_REFRESH_INTERVAL, DISABLED_AUTO_REFRESH_INTERVAL);
					}
				}
			}
		}
	}

	public static final String KEY_CACHE_SIZE = "cache_size";
	private static final String KEY_CACHE_SIZE_1GB_MIGRATED = "cache_size_1gb_migrated";
	public static final int MIN_CACHE_SIZE = 300;
	public static final int MAX_CACHE_SIZE = 8000;
	public static final int STEP_CACHE_SIZE = 100;
	public static final int DEFAULT_CACHE_SIZE = 1000;
	public static final String KEY_ATTACHMENT_THUMBNAILS_CACHE_SIZE = "attachment_thumbnails_cache_size";
	public static final int DEFAULT_ATTACHMENT_THUMBNAILS_CACHE_SIZE = 500;

	static {
		if (PREFERENCES != null && !PREFERENCES.getBoolean(KEY_CACHE_SIZE_1GB_MIGRATED, false)) {
			Object value = PREFERENCES.getAll().get(KEY_CACHE_SIZE);
			try (SharedPreferences.Editor editor = PREFERENCES.edit()) {
				editor.put(KEY_CACHE_SIZE_1GB_MIGRATED, true);
				if (value instanceof Integer && (int) value < DEFAULT_CACHE_SIZE) {
					editor.put(KEY_CACHE_SIZE, DEFAULT_CACHE_SIZE);
				}
			}
		}
	}

	public static int getCacheSize() {
		return Math.max(MIN_CACHE_SIZE, Math.min(MAX_CACHE_SIZE,
				PREFERENCES.getInt(KEY_CACHE_SIZE, DEFAULT_CACHE_SIZE)));
	}

	public static int getAttachmentThumbnailsCacheSize() {
		return Math.max(MIN_CACHE_SIZE, Math.min(MAX_CACHE_SIZE, PREFERENCES.getInt(
				KEY_ATTACHMENT_THUMBNAILS_CACHE_SIZE, DEFAULT_ATTACHMENT_THUMBNAILS_CACHE_SIZE)));
	}

	public static final ChanKey KEY_CAPTCHA = new ChanKey("captcha");
	private static final String VALUE_CAPTCHA_START = "captcha_";

	public static String getCaptchaTypeForChan(Chan chan) {
		Collection<String> supportedCaptchaTypes = chan.configuration.getSupportedCaptchaTypes();
		if (supportedCaptchaTypes == null || supportedCaptchaTypes.isEmpty()) {
			return null;
		}
		String defaultCaptchaType = supportedCaptchaTypes.iterator().next();
		String captchaTypeValue = PREFERENCES.getString(KEY_CAPTCHA.bind(chan.name),
				transformCaptchaTypeToValue(defaultCaptchaType));
		String captchaType;
		if (captchaTypeValue != null && captchaTypeValue.startsWith(VALUE_CAPTCHA_START)) {
			captchaType = captchaTypeValue.substring(VALUE_CAPTCHA_START.length());
			for (String supportedCaptchaType : supportedCaptchaTypes) {
				if (supportedCaptchaType.equals(captchaType)) {
					return captchaType;
				}
			}
		}
		return defaultCaptchaType;
	}

	public static List<String> getCaptchaTypeValues(Collection<String> captchaTypes) {
		ArrayList<String> values = new ArrayList<>();
		for (String captchaType : captchaTypes) {
			values.add(transformCaptchaTypeToValue(captchaType));
		}
		return values;
	}

	public static List<CharSequence> getCaptchaTypeEntries(Chan chan, Collection<String> captchaTypes) {
		ArrayList<CharSequence> entries = new ArrayList<>();
		for (String captchaType : captchaTypes) {
			entries.add(chan.configuration.safe().obtainCaptcha(captchaType).title);
		}
		return entries;
	}

	public static String getCaptchaTypeDefaultValue(Chan chan) {
		Collection<String> supportedCaptchaTypes = chan.configuration.getSupportedCaptchaTypes();
		if (supportedCaptchaTypes == null || supportedCaptchaTypes.isEmpty()) {
			return null;
		}
		return transformCaptchaTypeToValue(supportedCaptchaTypes.iterator().next());
	}

	private static String transformCaptchaTypeToValue(String captchaType) {
		return VALUE_CAPTCHA_START + captchaType;
	}

	public static final ChanKey KEY_CAPTCHA_PASS = new ChanKey("captcha_pass");

	public static List<String> getCaptchaPass(Chan chan) {
		ChanConfiguration.Authorization authorization = chan.configuration.safe().obtainCaptchaPass();
		if (authorization != null && authorization.fieldsCount > 0) {
			String value = PREFERENCES.getString(KEY_CAPTCHA_PASS.bind(chan.name), null);
			return unpackOrCastMultipleValues(value, authorization.fieldsCount);
		} else {
			return null;
		}
	}

	public enum CatalogSort {
		UNSORTED("unsorted", R.id.menu_unsorted, R.string.unsorted, null),
		CREATED("created", R.id.menu_date_created, R.string.date_created,
				(lhs, rhs) -> Long.compare(rhs.getTimestamp(), lhs.getTimestamp())),
		REPLIES("replies", R.id.menu_replies, R.string.replies_count,
				(lhs, rhs) -> Integer.compare(rhs.getThreadPostsCount(), lhs.getThreadPostsCount())),
		RATING("rating", R.id.menu_rating, R.string.rating,
				(lhs, rhs) -> Integer.compare(rhs.getThreadRating(), lhs.getThreadRating()));

		private static final EnumValueProvider<CatalogSort> VALUE_PROVIDER = o -> o.value;

		public interface Comparable {
			long getTimestamp();
			int getThreadPostsCount();
			int getThreadRating();
		}

		private final String value;
		public final int menuItemId;
		public final int titleResId;
		public final Comparator<Comparable> comparator;

		CatalogSort(String value, int menuItemId, int titleResId, Comparator<Comparable> comparator) {
			this.value = value;
			this.menuItemId = menuItemId;
			this.titleResId = titleResId;
			this.comparator = comparator;
		}
	}

	public static final String KEY_CATALOG_SORT = "catalog_sort";
	public static final CatalogSort DEFAULT_CATALOG_SORT = CatalogSort.UNSORTED;

	public static CatalogSort getCatalogSort() {
		return getEnumValue(KEY_CATALOG_SORT, CatalogSort.values(), DEFAULT_CATALOG_SORT, CatalogSort.VALUE_PROVIDER);
	}

	public static void setCatalogSort(CatalogSort catalogSort) {
		PREFERENCES.edit().put(KEY_CATALOG_SORT, catalogSort != null ? catalogSort.value : null).close();
	}

	public static final String KEY_CHANS_ORDER = "chans_order";
	private static final String KEY_LAST_VISITED_FORUM = "last_visited_forum";
	private static final String KEY_CHAN_ENABLED_PREFIX = "chan_enabled_";

	public static String getChanEnabledKey(String chanName) {
		return KEY_CHAN_ENABLED_PREFIX + chanName;
	}

	public static String getChanNameByEnabledKey(String key) {
		return key != null && key.startsWith(KEY_CHAN_ENABLED_PREFIX)
				? key.substring(KEY_CHAN_ENABLED_PREFIX.length()) : null;
	}

	public static boolean isChanEnabledByDefault(String chanName) {
		return "dvach".equals(chanName) || "pikabu".equals(chanName);
	}

	public static boolean isChanEnabled(String chanName) {
		return PREFERENCES.getBoolean(getChanEnabledKey(chanName), isChanEnabledByDefault(chanName));
	}

	public static String getLastVisitedForum() {
		return PREFERENCES.getString(KEY_LAST_VISITED_FORUM, null);
	}

	public static void setLastVisitedForum(String forumName) {
		String previousForumName = getLastVisitedForum();
		if (forumName == null ? previousForumName != null : !forumName.equals(previousForumName)) {
			PREFERENCES.edit().put(KEY_LAST_VISITED_FORUM, forumName).close();
		}
	}

	public static ArrayList<String> getChansOrder() {
		String data = PREFERENCES.getString(KEY_CHANS_ORDER, null);
		if (data != null) {
			try {
				JSONArray jsonArray = new JSONArray(data);
				ArrayList<String> chanNames = new ArrayList<>();
				for (int i = 0; i < jsonArray.length(); i++) {
					chanNames.add(jsonArray.getString(i));
				}
				return chanNames;
			} catch (JSONException e) {
				// Invalid or unspecified data, ignore exception
			}
		}
		return null;
	}

	public static void setChansOrder(List<String> chanNames) {
		JSONArray jsonArray = new JSONArray();
		for (String chanName : chanNames) {
			jsonArray.put(chanName);
		}
		PREFERENCES.edit().put(KEY_CHANS_ORDER, jsonArray.toString()).close();
	}

	public static final String KEY_CHECK_UPDATES_ON_START = "check_updates_on_start";
	public static final boolean DEFAULT_CHECK_UPDATES_ON_START = true;

	public static boolean isCheckUpdatesOnStart() {
		return isUpdateAutoCheckEnabled();
	}

	public static void setCheckUpdatesOnStart(boolean checkUpdatesOnStart) {
		setUpdateAutoCheckEnabled(checkUpdatesOnStart);
	}

	public static final String KEY_UPDATE_AUTO_CHECK_ENABLED = "update_auto_check_enabled";
	public static final boolean DEFAULT_UPDATE_AUTO_CHECK_ENABLED = true;

	public static boolean isUpdateAutoCheckEnabled() {
		if (!BuildConfig.ALLOW_APPLICATION_SELF_UPDATE) {
			return false;
		}
		if (PREFERENCES.getAll().containsKey(KEY_UPDATE_AUTO_CHECK_ENABLED)) {
			return PREFERENCES.getBoolean(KEY_UPDATE_AUTO_CHECK_ENABLED, DEFAULT_UPDATE_AUTO_CHECK_ENABLED);
		}
		return PREFERENCES.getBoolean(KEY_CHECK_UPDATES_ON_START, DEFAULT_UPDATE_AUTO_CHECK_ENABLED);
	}

	public static void setUpdateAutoCheckEnabled(boolean updateAutoCheckEnabled) {
		if (!BuildConfig.ALLOW_APPLICATION_SELF_UPDATE) {
			return;
		}
		PREFERENCES.edit()
				.put(KEY_UPDATE_AUTO_CHECK_ENABLED, updateAutoCheckEnabled)
				.put(KEY_CHECK_UPDATES_ON_START, updateAutoCheckEnabled)
				.close();
	}

	public enum UpdateChannel {
		STABLE("stable", R.string.update_channel_stable),
		BETA("beta", R.string.update_channel_beta);

		public final String value;
		public final int titleResId;

		UpdateChannel(String value, int titleResId) {
			this.value = value;
			this.titleResId = titleResId;
		}
	}

	public static final String KEY_UPDATE_CHANNEL = "update_channel";
	public static final UpdateChannel DEFAULT_UPDATE_CHANNEL = UpdateChannel.STABLE;

	public static UpdateChannel getUpdateChannel() {
		if (!BuildConfig.ALLOW_BETA_UPDATE_CHANNEL) {
			if (PREFERENCES != null && PREFERENCES.contains(KEY_UPDATE_CHANNEL)) {
				PREFERENCES.edit().remove(KEY_UPDATE_CHANNEL).close();
			}
			return UpdateChannel.STABLE;
		}
		String value = PREFERENCES.getString(KEY_UPDATE_CHANNEL, DEFAULT_UPDATE_CHANNEL.value);
		for (UpdateChannel channel : UpdateChannel.values()) {
			if (channel.value.equals(value)) {
				return channel;
			}
		}
		return DEFAULT_UPDATE_CHANNEL;
	}

	public static void resetUpdatePromptState() {
		PREFERENCES.edit()
				.remove(KEY_UPDATE_LAST_CHECK_TIME)
				.remove(KEY_UPDATE_LAST_ERROR)
				.remove(KEY_UPDATE_SKIPPED_VERSION_CODE)
				.remove(KEY_UPDATE_REMIND_AFTER_TIME)
				.remove(KEY_UPDATE_LAST_SEEN_VERSION_CODE)
				.remove(KEY_UPDATE_LAST_SOURCE)
				.close();
	}

	public static final String KEY_UPDATE_LAST_CHECK_TIME = "update_last_check_time";

	public static long getUpdateLastCheckTime() {
		return PREFERENCES.getLong(KEY_UPDATE_LAST_CHECK_TIME, 0L);
	}

	public static void setUpdateLastCheckTime(long updateLastCheckTime) {
		PREFERENCES.edit().put(KEY_UPDATE_LAST_CHECK_TIME, updateLastCheckTime).close();
	}

	public static final String KEY_UPDATE_LAST_ERROR = "update_last_error";

	public static String getUpdateLastError() {
		return PREFERENCES.getString(KEY_UPDATE_LAST_ERROR, null);
	}

	public static void setUpdateLastError(String updateLastError) {
		PREFERENCES.edit().put(KEY_UPDATE_LAST_ERROR, updateLastError).close();
	}

	public static final String KEY_UPDATE_SKIPPED_VERSION_CODE = "update_skipped_version_code";

	public static int getUpdateSkippedVersionCode() {
		return PREFERENCES.getInt(KEY_UPDATE_SKIPPED_VERSION_CODE, 0);
	}

	public static void setUpdateSkippedVersionCode(int updateSkippedVersionCode) {
		PREFERENCES.edit().put(KEY_UPDATE_SKIPPED_VERSION_CODE, updateSkippedVersionCode).close();
	}

	public static final String KEY_UPDATE_REMIND_AFTER_TIME = "update_remind_after_time";

	public static long getUpdateRemindAfterTime() {
		return PREFERENCES.getLong(KEY_UPDATE_REMIND_AFTER_TIME, 0L);
	}

	public static void setUpdateRemindAfterTime(long updateRemindAfterTime) {
		PREFERENCES.edit().put(KEY_UPDATE_REMIND_AFTER_TIME, updateRemindAfterTime).close();
	}

	public static final String KEY_UPDATE_LAST_SEEN_VERSION_CODE = "update_last_seen_version_code";

	public static int getUpdateLastSeenVersionCode() {
		return PREFERENCES.getInt(KEY_UPDATE_LAST_SEEN_VERSION_CODE, 0);
	}

	public static void setUpdateLastSeenVersionCode(int updateLastSeenVersionCode) {
		PREFERENCES.edit().put(KEY_UPDATE_LAST_SEEN_VERSION_CODE, updateLastSeenVersionCode).close();
	}

	public static final String KEY_UPDATE_LAST_SOURCE = "update_last_source";

	public static String getUpdateLastSource() {
		return PREFERENCES.getString(KEY_UPDATE_LAST_SOURCE, null);
	}

	public static void setUpdateLastSource(String updateLastSource) {
		PREFERENCES.edit().put(KEY_UPDATE_LAST_SOURCE, updateLastSource).close();
	}

	public static final String KEY_CLOSE_ON_BACK = "close_on_back";
	public static final boolean DEFAULT_CLOSE_ON_BACK = false;

	public static boolean isCloseOnBack() {
		return PREFERENCES.getBoolean(KEY_CLOSE_ON_BACK, DEFAULT_CLOSE_ON_BACK);
	}

	public static final String KEY_RESTORE_PAGES = "restore_pages";
	public static final boolean DEFAULT_RESTORE_PAGES = true;

	public static boolean isRestorePages() {
		return PREFERENCES.getBoolean(KEY_RESTORE_PAGES, DEFAULT_RESTORE_PAGES);
	}

	public static final String KEY_CUT_THUMBNAILS = "cut_thumbnails";
	public static final boolean DEFAULT_CUT_THUMBNAILS = true;

	public static boolean isCutThumbnails() {
		return PREFERENCES.getBoolean(KEY_CUT_THUMBNAILS, DEFAULT_CUT_THUMBNAILS);
	}

	public enum CyclicalRefreshMode {
		DEFAULT("default", R.string.use_forum_settings),
		FULL_LOAD("full_load", R.string.load_full_thread),
		FULL_LOAD_CLEANUP("full_load_cleanup", R.string.load_full_thread_and_clear_old_posts);

		private static final EnumValueProvider<CyclicalRefreshMode> VALUE_PROVIDER = o -> o.value;

		public final String value;
		public final int titleResId;

		CyclicalRefreshMode(String value, int titleResId) {
			this.value = value;
			this.titleResId = titleResId;
		}
	}

	public static final String KEY_CYCLICAL_REFRESH = "cyclical_refresh";
	public static final CyclicalRefreshMode DEFAULT_CYCLICAL_REFRESH = CyclicalRefreshMode.DEFAULT;

	public static CyclicalRefreshMode getCyclicalRefreshMode() {
		return getEnumValue(KEY_CYCLICAL_REFRESH, CyclicalRefreshMode.values(),
				DEFAULT_CYCLICAL_REFRESH, CyclicalRefreshMode.VALUE_PROVIDER);
	}

	public static final ChanKey KEY_DEFAULT_BOARD_NAME = new ChanKey("default_board_name");

	public static String getDefaultBoardName(Chan chan) {
		return chan.configuration.getOption(ChanConfiguration.OPTION_SINGLE_BOARD_MODE)
				? chan.configuration.getSingleBoardName()
				: StringUtils.validateBoardName(PREFERENCES.getString(KEY_DEFAULT_BOARD_NAME.bind(chan.name), null));
	}

	public static void setDefaultBoardName(String chanName, String boardName) {
		PREFERENCES.edit().put(KEY_DEFAULT_BOARD_NAME.bind(chanName), boardName).close();
	}

	public static final String KEY_DISPLAY_HIDDEN_THREADS = "display_hidden_threads";
	public static final boolean DEFAULT_DISPLAY_HIDDEN_THREADS = true;
	public static final String KEY_REMOVE_HIDDEN_THREADS = "remove_hidden_threads";
	public static final boolean DEFAULT_REMOVE_HIDDEN_THREADS = false;

	public static boolean isDisplayHiddenThreads() {
		return !isRemoveHiddenThreads();
	}

	public static boolean isRemoveHiddenThreads() {
		if (PREFERENCES.contains(KEY_REMOVE_HIDDEN_THREADS)) {
			return PREFERENCES.getBoolean(KEY_REMOVE_HIDDEN_THREADS, DEFAULT_REMOVE_HIDDEN_THREADS);
		}
		return !PREFERENCES.getBoolean(KEY_DISPLAY_HIDDEN_THREADS, DEFAULT_DISPLAY_HIDDEN_THREADS);
	}

	public static final String KEY_REMOVE_HIDDEN_POSTS = "remove_hidden_posts";
	public static final boolean DEFAULT_REMOVE_HIDDEN_POSTS = false;

	public static boolean isRemoveHiddenPosts() {
		return PREFERENCES.getBoolean(KEY_REMOVE_HIDDEN_POSTS, DEFAULT_REMOVE_HIDDEN_POSTS);
	}

	public static final String KEY_HIDE_THREADS_WITH_SWIPE = "hide_threads_with_swipe";
	public static final boolean DEFAULT_HIDE_THREADS_WITH_SWIPE = true;

	public static boolean isHideThreadsWithSwipe() {
		return PREFERENCES.getBoolean(KEY_HIDE_THREADS_WITH_SWIPE, DEFAULT_HIDE_THREADS_WITH_SWIPE);
	}

	public static final String KEY_DISPLAY_ICONS = "display_icons";
	public static final boolean DEFAULT_DISPLAY_ICONS = true;

	public static boolean isDisplayIcons() {
		return PREFERENCES.getBoolean(KEY_DISPLAY_ICONS, DEFAULT_DISPLAY_ICONS);
	}

	public static final String KEY_DISPLAY_POST_YEAR = "display_post_year";
	public static final boolean DEFAULT_DISPLAY_POST_YEAR = false;

	public static boolean isDisplayPostYear() {
		return PREFERENCES.getBoolean(KEY_DISPLAY_POST_YEAR, DEFAULT_DISPLAY_POST_YEAR);
	}

	public static final String KEY_HIDE_THREAD_TITLE = "hide_thread_title";
	public static final boolean DEFAULT_HIDE_THREAD_TITLE = false;

	public static boolean isHideThreadTitle() {
		return PREFERENCES.getBoolean(KEY_HIDE_THREAD_TITLE, DEFAULT_HIDE_THREAD_TITLE);
	}

	public static final String KEY_SHOW_ORIGINAL_POST_TITLE = "show_original_post_title";
	public static final boolean DEFAULT_SHOW_ORIGINAL_POST_TITLE = false;

	public static boolean isShowOriginalPostTitle() {
		return PREFERENCES.getBoolean(KEY_SHOW_ORIGINAL_POST_TITLE, DEFAULT_SHOW_ORIGINAL_POST_TITLE);
	}

	public static void setShowOriginalPostTitle(boolean show) {
		PREFERENCES.edit().put(KEY_SHOW_ORIGINAL_POST_TITLE, show).close();
	}

	public static final ChanKey KEY_DOMAIN = new ChanKey("domain");
	public static final String KEY_AUTOMATIC_DOMAIN_SELECTION = "automatic_domain_selection";
	public static final boolean DEFAULT_AUTOMATIC_DOMAIN_SELECTION = true;

	public static boolean isAutomaticDomainSelectionEnabled() {
		return PREFERENCES.getBoolean(KEY_AUTOMATIC_DOMAIN_SELECTION,
				DEFAULT_AUTOMATIC_DOMAIN_SELECTION);
	}

	public static String getDomainUnhandled(Chan chan) {
		return PREFERENCES.getString(KEY_DOMAIN.bind(chan.name), "");
	}

	public static void setDomainUnhandled(Chan chan, String domain) {
		PREFERENCES.edit().put(KEY_DOMAIN.bind(chan.name), domain).close();
	}

	public static final String KEY_DOWNLOAD_DETAIL_NAME = "download_detail_name";
	public static final boolean DEFAULT_DOWNLOAD_DETAIL_NAME = false;

	public static boolean isDownloadDetailName() {
		return PREFERENCES.getBoolean(KEY_DOWNLOAD_DETAIL_NAME, DEFAULT_DOWNLOAD_DETAIL_NAME);
	}

	public static final String KEY_DOWNLOAD_ORIGINAL_NAME = "download_original_name";
	public static final boolean DEFAULT_DOWNLOAD_ORIGINAL_NAME = false;

	public static boolean isDownloadOriginalName() {
		return PREFERENCES.getBoolean(KEY_DOWNLOAD_ORIGINAL_NAME, DEFAULT_DOWNLOAD_ORIGINAL_NAME);
	}

	public enum DownloadConflictMode {
		RENAME("rename", R.string.save_copy_with_new_name),
		REPLACE("replace", R.string.replace),
		SKIP("skip", R.string.skip),
		ASK("ask", R.string.ask_every_time);

		private static final EnumValueProvider<DownloadConflictMode> VALUE_PROVIDER = o -> o.value;

		public final String value;
		public final int titleResId;

		DownloadConflictMode(String value, int titleResId) {
			this.value = value;
			this.titleResId = titleResId;
		}
	}

	public static final String KEY_DOWNLOAD_CONFLICT_MODE = "download_conflict_mode";
	public static final DownloadConflictMode DEFAULT_DOWNLOAD_CONFLICT_MODE = DownloadConflictMode.RENAME;

	public static DownloadConflictMode getDownloadConflictMode() {
		return getEnumValue(KEY_DOWNLOAD_CONFLICT_MODE, DownloadConflictMode.values(),
				DEFAULT_DOWNLOAD_CONFLICT_MODE, DownloadConflictMode.VALUE_PROVIDER);
	}

	public static final String KEY_DOWNLOAD_URI_TREE = "download_uri_tree";
	private static final String KEY_DOWNLOAD_DIRECTORY_SETUP_PROMPTED = "download_directory_setup_prompted";

	public static Uri getDownloadUriTree(Context context) {
		ContentResolver contentResolver = context.getContentResolver();
		List<UriPermission> uriPermissions = contentResolver.getPersistedUriPermissions();
		String configuredUriString = PREFERENCES.getString(KEY_DOWNLOAD_URI_TREE, null);
		// Older versions did not store the downloads URI explicitly. Their storage picker released every unrelated
		// non-archive grant, so a single remaining candidate can be migrated without changing existing setups.
		HashSet<String> localArchiveUriTrees = new HashSet<>(getLocalArchiveUriTrees());
		ArrayList<DownloadDirectoryAccess.Grant> grants = new ArrayList<>();
		boolean hasConfiguredUri = !StringUtils.isEmpty(configuredUriString);
		if (uriPermissions != null) {
			for (UriPermission uriPermission : uriPermissions) {
				String value = uriPermission.getUri().toString();
				if (hasConfiguredUri ? !configuredUriString.equals(value)
						: localArchiveUriTrees.contains(value)) continue;
				grants.add(new DownloadDirectoryAccess.Grant(value, uriPermission.isReadPermission(),
						uriPermission.isWritePermission(), uriPermission.isReadPermission()
						&& uriPermission.isWritePermission() && isUriTreeAvailable(contentResolver, uriPermission.getUri())));
			}
		}
		DownloadDirectoryAccess.Selection selection = DownloadDirectoryAccess.select(configuredUriString,
				grants, localArchiveUriTrees);
		if (selection.uri != null) {
			if (!selection.uri.equals(configuredUriString)) {
				PREFERENCES.edit().put(KEY_DOWNLOAD_URI_TREE, selection.uri).close();
			}
			return Uri.parse(selection.uri);
		}
		if (selection.clearConfiguredUri) {
			// Backups restore URI strings, not Android's persisted permission. Also covers revocation/unavailable trees.
			PREFERENCES.edit().remove(KEY_DOWNLOAD_URI_TREE).put(KEY_DOWNLOAD_DIRECTORY_SETUP_PROMPTED, false).close();
		}
		return null;
	}

	private static boolean isUriTreeAvailable(ContentResolver contentResolver, Uri treeUri) {
		try {
			if (!ContentResolver.SCHEME_CONTENT.equals(treeUri.getScheme()) || !DocumentsContract.isTreeUri(treeUri)) {
				return false;
			}
			Uri uri = DocumentsContract.buildDocumentUriUsingTree(treeUri,
					DocumentsContract.getTreeDocumentId(treeUri));
			try (Cursor cursor = contentResolver.query(uri, null, null, null, null)) {
				return cursor != null && cursor.moveToFirst();
			}
		} catch (RuntimeException e) {
			return false;
		}
	}

	public static boolean shouldRequestDownloadDirectorySetup(Context context) {
		if (getDownloadUriTree(context) != null) {
			return false;
		}
		if (!StringUtils.isEmpty(PREFERENCES.getString(KEY_DOWNLOAD_URI_TREE, null))) {
			// A preferences backup may restore the URI string after reinstalling the app, but Android does not restore
			// the corresponding persistable permission. Treat that state as a new unresolved setup and ask once again.
			PREFERENCES.edit().remove(KEY_DOWNLOAD_URI_TREE)
					.put(KEY_DOWNLOAD_DIRECTORY_SETUP_PROMPTED, false).close();
			return true;
		}
		return !PREFERENCES.getBoolean(KEY_DOWNLOAD_DIRECTORY_SETUP_PROMPTED, false);
	}

	public static void setDownloadDirectorySetupPrompted() {
		PREFERENCES.edit().put(KEY_DOWNLOAD_DIRECTORY_SETUP_PROMPTED, true).close();
	}

	public static void setDownloadUriTree(Context context, Uri uri, int uriFlags) {
		ContentResolver contentResolver = context.getContentResolver();
		int requiredFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
		if (uri == null || !ContentResolver.SCHEME_CONTENT.equals(uri.getScheme()) || !DocumentsContract.isTreeUri(uri)
				|| "com.android.providers.downloads.documents".equals(uri.getAuthority())
				|| (uriFlags & requiredFlags) != requiredFlags) {
			// Downloads provider fails when ".nomedia" files present
			ClickableToast.show(R.string.no_access_to_memory);
		} else {
			try {
				contentResolver.takePersistableUriPermission(uri, requiredFlags);
			} catch (SecurityException | IllegalArgumentException e) {
				ClickableToast.show(R.string.no_access_to_memory);
				return;
			}
			List<UriPermission> uriPermissions = contentResolver.getPersistedUriPermissions();
			boolean persisted = false;
			if (uriPermissions != null) {
				for (UriPermission permission : uriPermissions) {
					if (uri.equals(permission.getUri()) && permission.isReadPermission() && permission.isWritePermission()) {
						persisted = true;
						break;
					}
				}
			}
			if (!persisted || !isUriTreeAvailable(contentResolver, uri)) {
				ClickableToast.show(R.string.no_access_to_memory);
				return;
			}
			try {
				if (BuildConfig.ENABLE_APP_SECURITY_SETTINGS) com.mishiranu.dashchan.content.security.SecurityStore.update(context, state -> {
					if (!uri.toString().equals(state.optString("delete_downloads_uri"))) {
						state.remove("delete_downloads_uri"); state.remove("delete_downloads_label");
					}
					return null;
				});
			} catch (java.io.IOException e) {
				// Do not commit a folder switch if its old deletion approval could not be revoked.
				ClickableToast.show(R.string.security_unavailable);
				return;
			}
			PREFERENCES.edit().put(KEY_DOWNLOAD_URI_TREE, uri.toString())
					.put(KEY_DOWNLOAD_DIRECTORY_SETUP_PROMPTED, true).close();
			HashSet<String> localArchiveUriTrees = new HashSet<>(getLocalArchiveUriTrees());
			for (UriPermission uriPermission : contentResolver.getPersistedUriPermissions()) {
				if (!uri.equals(uriPermission.getUri())
						&& !localArchiveUriTrees.contains(uriPermission.getUri().toString())) {
					int flags = (uriPermission.isReadPermission() ? Intent.FLAG_GRANT_READ_URI_PERMISSION : 0) |
							(uriPermission.isWritePermission() ? Intent.FLAG_GRANT_WRITE_URI_PERMISSION : 0);
					if (flags != 0) {
						contentResolver.releasePersistableUriPermission(uriPermission.getUri(), flags);
					}
				}
			}
		}
	}

	public enum DownloadSubdirMode {
		DISABLED("disabled", R.string.never, multiple -> false),
		MULTIPLE_ONLY("multiple_only", R.string.on_multiple_downloading, multiple -> multiple),
		ENABLED("enabled", R.string.always, multiple -> true);

		private static final EnumValueProvider<DownloadSubdirMode> VALUE_PROVIDER = o -> o.value;

		private interface Check {
			boolean isEnabled(boolean multiple);
		}

		public final String value;
		public final int titleResId;
		private final Check check;

		DownloadSubdirMode(String value, int titleResId, Check check) {
			this.value = value;
			this.titleResId = titleResId;
			this.check = check;
		}

		public boolean isEnabled(boolean multiple) {
			return check.isEnabled(multiple);
		}
	}

	public static final String KEY_DOWNLOAD_TYPE_FOLDERS = "download_type_folders";
	private static final String KEY_DOWNLOAD_BACKUP_FOLDER_HISTORY = "download_backup_folder_history";

	public static String getDownloadFolderName(DownloadDirectoryPolicy.Type type) {
		String name = DownloadDirectoryPolicy.normalizeName(PREFERENCES.getString(type.preferenceKey, type.defaultName));
		return name != null ? name : type.defaultName;
	}

	public static DownloadDirectoryPolicy getDownloadDirectoryPolicy() {
		Map<String, ?> values = PREFERENCES.getAll();
		java.util.EnumMap<DownloadDirectoryPolicy.Type, String> names =
				new java.util.EnumMap<>(DownloadDirectoryPolicy.Type.class);
		for (DownloadDirectoryPolicy.Type type : DownloadDirectoryPolicy.Type.values()) {
			Object value = values.get(type.preferenceKey);
			names.put(type, value instanceof String ? (String) value : type.defaultName);
		}
		return new DownloadDirectoryPolicy(Boolean.TRUE.equals(values.get(KEY_DOWNLOAD_TYPE_FOLDERS)), names);
	}

	public static Set<String> getBackupDownloadFolderNames() {
		Set<String> names = new HashSet<>();
		names.add(DownloadDirectoryPolicy.Type.BACKUPS.defaultName);
		names.add(getDownloadFolderName(DownloadDirectoryPolicy.Type.BACKUPS));
		for (String value : PREFERENCES.getStringSet(KEY_DOWNLOAD_BACKUP_FOLDER_HISTORY, Collections.emptySet())) {
			String name = DownloadDirectoryPolicy.normalizeName(value);
			if (name != null) names.add(name);
		}
		return names;
	}

	public static void rememberBackupDownloadFolder(String newName) {
		Set<String> names = getBackupDownloadFolderNames();
		String name = DownloadDirectoryPolicy.normalizeName(newName);
		if (name != null) names.add(name);
		PREFERENCES.edit().put(KEY_DOWNLOAD_BACKUP_FOLDER_HISTORY, names).close();
	}

	public static final String KEY_DOWNLOAD_SUBDIR = "download_subdir";
	public static final DownloadSubdirMode DEFAULT_DOWNLOAD_SUBDIR = DownloadSubdirMode.DISABLED;

	public static DownloadSubdirMode getDownloadSubdirMode() {
		return getEnumValue(KEY_DOWNLOAD_SUBDIR, DownloadSubdirMode.values(),
				DEFAULT_DOWNLOAD_SUBDIR, DownloadSubdirMode.VALUE_PROVIDER);
	}

	public enum DrawerInitialPosition {
		CLOSED("closed", R.string.closed),
		FAVORITES("favorites", R.string.favorites),
		FORUMS("forums", R.string.forums);

		public static final EnumValueProvider<DrawerInitialPosition> VALUE_PROVIDER = o -> o.value;

		public final String value;
		public final int titleResId;

		DrawerInitialPosition(String value, int titleResId) {
			this.value = value;
			this.titleResId = titleResId;
		}
	}

	public static final String KEY_DRAWER_INITIAL_POSITION = "drawer_initial_position";
	public static final DrawerInitialPosition DEFAULT_DRAWER_INITIAL_POSITION = DrawerInitialPosition.CLOSED;

	public static DrawerInitialPosition getDrawerInitialPosition() {
		return getEnumValue(KEY_DRAWER_INITIAL_POSITION, DrawerInitialPosition.values(),
				DEFAULT_DRAWER_INITIAL_POSITION, DrawerInitialPosition.VALUE_PROVIDER);
	}

	public static final String KEY_EXPANDED_SCREEN = "expanded_screen";
	public static final boolean DEFAULT_EXPANDED_SCREEN = false;

	public static boolean isExpandedScreen() {
		return PREFERENCES.getBoolean(KEY_EXPANDED_SCREEN, DEFAULT_EXPANDED_SCREEN);
	}

	public static void setExpandedScreen(boolean expandedScreen) {
		PREFERENCES.edit().put(KEY_EXPANDED_SCREEN, expandedScreen).close();
	}

	public enum FavoriteOnReplyMode {
		DISABLED("disabled", R.string.disabled, sage -> false),
		ENABLED("enabled", R.string.enabled, sage -> true),
		WITHOUT_SAGE("without_sage", R.string.only_if_without_sage, sage -> !sage);

		private static final EnumValueProvider<FavoriteOnReplyMode> VALUE_PROVIDER = o -> o.value;

		private interface Check {
			boolean isEnabled(boolean sage);
		}

		public final String value;
		public final int titleResId;
		private final Check check;

		FavoriteOnReplyMode(String value, int titleResId, Check check) {
			this.value = value;
			this.titleResId = titleResId;
			this.check = check;
		}

		public boolean isEnabled(boolean sage) {
			return check.isEnabled(sage);
		}
	}

	public static final String KEY_FAVORITE_ON_REPLY = "favorite_on_reply";
	public static final FavoriteOnReplyMode DEFAULT_FAVORITE_ON_REPLY = FavoriteOnReplyMode.DISABLED;

	public static FavoriteOnReplyMode getFavoriteOnReply() {
		return getEnumValue(KEY_FAVORITE_ON_REPLY, FavoriteOnReplyMode.values(),
				DEFAULT_FAVORITE_ON_REPLY, FavoriteOnReplyMode.VALUE_PROVIDER);
	}

	static {
		if (PREFERENCES != null) {
			String key = "favorite_on_reply";
			Object value = PREFERENCES.getAll().get(key);
			if (value instanceof Boolean) {
				FavoriteOnReplyMode favoriteOnReplyMode = (boolean) value
						? FavoriteOnReplyMode.ENABLED : FavoriteOnReplyMode.DISABLED;
				PREFERENCES.edit().remove(key).put(KEY_FAVORITE_ON_REPLY, favoriteOnReplyMode.value).close();
			}
		}
	}

	public enum FavoritesOrder {
		DATE_DESC("date_desc", R.string.add_to_top__imperfective),
		DATE_ASC("date_asc", R.string.add_to_bottom__imperfective),
		TITLE("title", R.string.order_by_title);

		private static final EnumValueProvider<FavoritesOrder> VALUE_PROVIDER = o -> o.value;

		public final String value;
		public final int titleResId;

		FavoritesOrder(String value, int titleResId) {
			this.value = value;
			this.titleResId = titleResId;
		}
	}

	public static final String KEY_FAVORITES_ORDER = "favorites_order";
	public static final FavoritesOrder DEFAULT_FAVORITES_ORDER = FavoritesOrder.DATE_DESC;
	public static final String KEY_FAVORITE_FOLDERS = "favorite_folders";
	public static final boolean DEFAULT_FAVORITE_FOLDERS = false;
	public static final String KEY_FAVORITES_GROUP_BY_BOARD = "favorites_group_by_board";
	public static final boolean DEFAULT_FAVORITES_GROUP_BY_BOARD = false;
	public static final String KEY_FAVORITES_UNREAD_FIRST = "favorites_unread_first";
	public static final boolean DEFAULT_FAVORITES_UNREAD_FIRST = true;
	private static final String KEY_FAVORITE_BOARD_GROUPS_COLLAPSED = "favorite_board_groups_collapsed";

	public static boolean isFavoriteFoldersEnabled() {
		return PREFERENCES.getBoolean(KEY_FAVORITE_FOLDERS, DEFAULT_FAVORITE_FOLDERS);
	}

	public static void enableFavoriteFolders() {
		PREFERENCES.edit().put(KEY_FAVORITE_FOLDERS, true).close();
	}

	public static boolean isFavoritesGroupedByBoard() {
		return PREFERENCES.getBoolean(KEY_FAVORITES_GROUP_BY_BOARD, DEFAULT_FAVORITES_GROUP_BY_BOARD);
	}
	public static boolean isFavoritesUnreadFirst() {
		return PREFERENCES.getBoolean(KEY_FAVORITES_UNREAD_FIRST, DEFAULT_FAVORITES_UNREAD_FIRST);
	}
	public static String favoriteBoardGroupKey(String forum, String board) {
		return (forum != null ? forum.length() + ":" + forum : "-1:")
				+ (board != null ? board.length() + ":" + board : "-1:");
	}
	public static Set<String> getCollapsedFavoriteBoardGroups() {
		return new HashSet<>(PREFERENCES.getStringSet(KEY_FAVORITE_BOARD_GROUPS_COLLAPSED, Collections.emptySet()));
	}
	public static void setFavoriteBoardGroupCollapsed(String forum, String board, boolean collapsed) {
		Set<String> groups = getCollapsedFavoriteBoardGroups();
		String key = favoriteBoardGroupKey(forum, board);
		if (collapsed) groups.add(key); else groups.remove(key);
		PREFERENCES.edit().put(KEY_FAVORITE_BOARD_GROUPS_COLLAPSED, groups).close();
	}

	public static FavoritesOrder getFavoritesOrder() {
		return getEnumValue(KEY_FAVORITES_ORDER, FavoritesOrder.values(),
				DEFAULT_FAVORITES_ORDER, FavoritesOrder.VALUE_PROVIDER);
	}

	private static final String KEY_LEGACY_FAVORITES_HIDED_ALL = "favorites_hided_all";

	public static final String KEY_FAVORITES_HIDED_DELETED = "favorites_hided_deleted";
	public static final boolean DEFAULT_FAVORITES_HIDED_DELETED = false;

	public static boolean isFavoritesHidedDeleted() {
		return PREFERENCES.getBoolean(KEY_FAVORITES_HIDED_DELETED, DEFAULT_FAVORITES_HIDED_DELETED);
	}

	public static void setFavoritesHideDeleted(boolean flag) {
		PREFERENCES.edit().put(KEY_FAVORITES_HIDED_DELETED, flag).close();
	}

	public static final String KEY_HIDE_PERSONAL_DATA = "hide_personal_data";
	public static final boolean DEFAULT_HIDE_PERSONAL_DATA = false;

	public static boolean isHidePersonalData() {
		return PREFERENCES.getBoolean(KEY_HIDE_PERSONAL_DATA, DEFAULT_HIDE_PERSONAL_DATA);
	}

	public static final String KEY_POSTING_EDITOR_HEIGHT = "posting_editor_height";
	public static final String KEY_POSTING_EDITOR_LINES = "posting_editor_lines";
	public static final String KEY_POSTING_HIDE_NAME = "posting_hide_name";
	public static final String KEY_POSTING_HIDE_EMAIL = "posting_hide_email";
	public static final boolean DEFAULT_POSTING_HIDE_NAME = true;
	public static final boolean DEFAULT_POSTING_HIDE_EMAIL = true;
	private static final String KEY_POSTING_IDENTITY_HIDDEN_MIGRATED = "posting_identity_hidden_migrated";
	public static final String KEY_POSTING_HIDE_PASSWORD = "posting_hide_password";
	public static final boolean DEFAULT_POSTING_HIDE_PASSWORD = true;
	public static final String KEY_POSTING_HIDE_SUBJECT = "posting_hide_subject";

	static {
		if (PREFERENCES != null && MainApplication.getInstance().isMainProcess()) {
			migratePostingIdentityVisibility(PREFERENCES);
		}
	}

	static void migratePostingIdentityVisibility(SharedPreferences preferences) {
		if (!preferences.getBoolean(KEY_POSTING_IDENTITY_HIDDEN_MIGRATED, false)) {
			// Apply once to all installations, including explicitly visible old fields.
			// Keep identity values/drafts; later user choices must never be reset on launch.
			try (SharedPreferences.Editor editor = preferences.edit()) {
				editor.put(KEY_POSTING_HIDE_NAME, DEFAULT_POSTING_HIDE_NAME);
				editor.put(KEY_POSTING_HIDE_EMAIL, DEFAULT_POSTING_HIDE_EMAIL);
				editor.put(KEY_POSTING_IDENTITY_HIDDEN_MIGRATED, true);
			}
		}
	}

	public static boolean isPostingNameHidden() {
		return PREFERENCES.getBoolean(KEY_POSTING_HIDE_NAME, DEFAULT_POSTING_HIDE_NAME);
	}

	public static boolean isPostingEmailHidden() {
		return PREFERENCES.getBoolean(KEY_POSTING_HIDE_EMAIL, DEFAULT_POSTING_HIDE_EMAIL);
	}

	public static boolean isPostingPasswordHidden() {
		return PREFERENCES.getBoolean(KEY_POSTING_HIDE_PASSWORD, DEFAULT_POSTING_HIDE_PASSWORD);
	}

	public static com.mishiranu.dashchan.ui.posting.EditorHeightPolicy.Mode getPostingEditorHeightMode() {
		String value = PREFERENCES.getString(KEY_POSTING_EDITOR_HEIGHT, "automatic");
		switch (value) {
			case "compact": return com.mishiranu.dashchan.ui.posting.EditorHeightPolicy.Mode.COMPACT;
			case "expanded": return com.mishiranu.dashchan.ui.posting.EditorHeightPolicy.Mode.EXPANDED;
			case "fixed": return com.mishiranu.dashchan.ui.posting.EditorHeightPolicy.Mode.FIXED;
			default: return com.mishiranu.dashchan.ui.posting.EditorHeightPolicy.Mode.AUTOMATIC;
		}
	}

	public static int getPostingEditorFixedLines() {
		return com.mishiranu.dashchan.ui.posting.EditorHeightPolicy.clampLines(PREFERENCES.getInt(
				KEY_POSTING_EDITOR_LINES, com.mishiranu.dashchan.ui.posting.EditorHeightPolicy.DEFAULT_LINES));
	}

	public static boolean isPostingSubjectHidden() {
		return PREFERENCES.getBoolean(KEY_POSTING_HIDE_SUBJECT, false);
	}

	public enum HighlightUnreadMode {
		AUTOMATICALLY("automatically", R.string.hide_eventually__imperfective),
		MANUALLY("manually", R.string.hide_on_tap__imperfective),
		NEVER("never", R.string.never_highlight);

		private static final EnumValueProvider<HighlightUnreadMode> VALUE_PROVIDER = o -> o.value;

		public final String value;
		public final int titleResId;

		HighlightUnreadMode(String value, int titleResId) {
			this.value = value;
			this.titleResId = titleResId;
		}
	}

	public static final String KEY_HIGHLIGHT_UNREAD = "highlight_unread_posts";
	public static final HighlightUnreadMode DEFAULT_HIGHLIGHT_UNREAD = HighlightUnreadMode.AUTOMATICALLY;

	public static HighlightUnreadMode getHighlightUnreadMode() {
		return getEnumValue(KEY_HIGHLIGHT_UNREAD, HighlightUnreadMode.values(),
				DEFAULT_HIGHLIGHT_UNREAD, HighlightUnreadMode.VALUE_PROVIDER);
	}

	public static final String KEY_HUGE_CAPTCHA = "huge_captcha";
	public static final boolean DEFAULT_HUGE_CAPTCHA = false;

	public static boolean isHugeCaptcha() {
		return PREFERENCES.getBoolean(KEY_HUGE_CAPTCHA, DEFAULT_HUGE_CAPTCHA);
	}

	public static final String KEY_INTERNAL_BROWSER = "internal_browser";
	public static final boolean DEFAULT_INTERNAL_BROWSER = false;

	public static boolean isUseInternalBrowser() {
		return PREFERENCES.getBoolean(KEY_INTERNAL_BROWSER, DEFAULT_INTERNAL_BROWSER);
	}

	public static final String KEY_PRIVATE_BROWSER = "private_browser";
	public static final boolean DEFAULT_PRIVATE_BROWSER = false;

	public static boolean isUsePrivateBrowser() {
		return PREFERENCES.getBoolean(KEY_PRIVATE_BROWSER, DEFAULT_PRIVATE_BROWSER);
	}

	public static final String KEY_LAST_UPDATE_CHECK = "last_update_check";

	public static long getLastUpdateCheck() {
		return PREFERENCES.getLong(KEY_LAST_UPDATE_CHECK, 0L);
	}

	public static void setLastUpdateCheck(long lastUpdateCheck) {
		PREFERENCES.edit().put(KEY_LAST_UPDATE_CHECK, lastUpdateCheck).close();
	}

	public static final ChanKey KEY_LOAD_CATALOG = new ChanKey("load_catalog");
	public static final boolean DEFAULT_LOAD_CATALOG = false;

	public enum OnechanCaNewsSort {
		BUMP("bump", R.string.onechan_ca_news_sort_bump),
		CREATED("created", R.string.onechan_ca_news_sort_created);

		public final String value;
		public final int titleResId;

		OnechanCaNewsSort(String value, int titleResId) {
			this.value = value;
			this.titleResId = titleResId;
		}
	}

	public static final String KEY_ONECHAN_CA_NEWS_SORT = "onechan_ca_news_sort";
	public static final OnechanCaNewsSort DEFAULT_ONECHAN_CA_NEWS_SORT = OnechanCaNewsSort.BUMP;

	public static OnechanCaNewsSort getOnechanCaNewsSort() {
		return getEnumValue(KEY_ONECHAN_CA_NEWS_SORT, OnechanCaNewsSort.values(),
				DEFAULT_ONECHAN_CA_NEWS_SORT, sort -> sort.value);
	}

	public static boolean isLoadCatalog(Chan chan) {
		return PREFERENCES.getBoolean(KEY_LOAD_CATALOG.bind(chan.name), DEFAULT_LOAD_CATALOG);
	}

	public static final String KEY_LOAD_NEAREST_IMAGE = "load_nearest_image";
	public static final NetworkMode DEFAULT_LOAD_NEAREST_IMAGE = NetworkMode.NEVER;

	public static NetworkMode getLoadNearestImage() {
		return getNetworkModeGeneric(KEY_LOAD_NEAREST_IMAGE, DEFAULT_LOAD_NEAREST_IMAGE);
	}

	public static final String KEY_LOAD_THUMBNAILS = "load_thumbnails";
	public static final NetworkMode DEFAULT_LOAD_THUMBNAILS = NetworkMode.ALWAYS;

	public static NetworkMode getLoadThumbnails() {
		return getNetworkModeGeneric(KEY_LOAD_THUMBNAILS, DEFAULT_LOAD_THUMBNAILS);
	}

	public static final String KEY_LOCALE = "locale";

	public static String getLocale() {
		return PREFERENCES.getString(KEY_LOCALE, LocaleManager.DEFAULT_LOCALE);
	}

	public enum DisplayDateFormat {
		SYSTEM("system", R.string.date_format_system, null, null),
		DAY_FIRST("day_first", R.string.date_format_day_first, "dd/MM/yy", "dd/MM"),
		MONTH_FIRST("month_first", R.string.date_format_month_first, "MM/dd/yy", "MM/dd"),
		YEAR_FIRST("year_first", R.string.date_format_year_first, "yyyy-MM-dd", "MM-dd");

		public final String value;
		public final int titleResId;
		public final String pattern;
		public final String shortPattern;

		DisplayDateFormat(String value, int titleResId, String pattern, String shortPattern) {
			this.value = value;
			this.titleResId = titleResId;
			this.pattern = pattern;
			this.shortPattern = shortPattern;
		}
	}

	public static final String KEY_DISPLAY_DATE_FORMAT = "display_date_format";
	public static final DisplayDateFormat DEFAULT_DISPLAY_DATE_FORMAT = DisplayDateFormat.SYSTEM;

	public static DisplayDateFormat getDisplayDateFormat() {
		return getEnumValue(KEY_DISPLAY_DATE_FORMAT, DisplayDateFormat.values(),
				DEFAULT_DISPLAY_DATE_FORMAT, format -> format.value);
	}

	public static final String KEY_LOCK_DRAWER = "lock_drawer";
	private static final String KEY_FAVORITE_THREADS_COLLAPSED = "favorite_threads_collapsed";

	public static boolean isFavoriteThreadsCollapsed() {
		boolean collapsed = PREFERENCES.getBoolean(KEY_FAVORITE_THREADS_COLLAPSED, false);
		if (PREFERENCES.contains(KEY_LEGACY_FAVORITES_HIDED_ALL)) {
			// Preserve either old way of hiding the list, then keep only the disclosure state.
			collapsed |= PREFERENCES.getBoolean(KEY_LEGACY_FAVORITES_HIDED_ALL, false);
			PREFERENCES.edit().put(KEY_FAVORITE_THREADS_COLLAPSED, collapsed)
					.remove(KEY_LEGACY_FAVORITES_HIDED_ALL).close();
		}
		return collapsed;
	}

	public static void setFavoriteThreadsCollapsed(boolean collapsed) {
		PREFERENCES.edit().put(KEY_FAVORITE_THREADS_COLLAPSED, collapsed)
				.remove(KEY_LEGACY_FAVORITES_HIDED_ALL).close();
	}

	public static final boolean DEFAULT_LOCK_DRAWER = false;

	public static boolean isDrawerLocked() {
		return PREFERENCES.getBoolean(KEY_LOCK_DRAWER, DEFAULT_LOCK_DRAWER);
	}

	public static void setDrawerLocked(boolean locked) {
		PREFERENCES.edit().put(KEY_LOCK_DRAWER, locked).close();
	}

	public static final String KEY_MERGE_CHANS = "merge_chans";
	public static final boolean DEFAULT_MERGE_CHANS = false;

	public static boolean isMergeChans() {
		return PREFERENCES.getBoolean(KEY_MERGE_CHANS, DEFAULT_MERGE_CHANS) &&
				ChanManager.getInstance().hasMultipleAvailableChans();
	}

	public static final String KEY_NOTIFY_DOWNLOAD_COMPLETE = "notify_download_complete";
	public static final boolean DEFAULT_NOTIFY_DOWNLOAD_COMPLETE = true;

	public static boolean isNotifyDownloadComplete() {
		return PREFERENCES.getBoolean(KEY_NOTIFY_DOWNLOAD_COMPLETE, DEFAULT_NOTIFY_DOWNLOAD_COMPLETE);
	}

	public static final String KEY_PAGE_BY_PAGE = "page_by_page";
	public static final boolean DEFAULT_PAGE_BY_PAGE = false;

	public static boolean isPageByPage() {
		return PREFERENCES.getBoolean(KEY_PAGE_BY_PAGE, DEFAULT_PAGE_BY_PAGE);
	}

	public static final String KEY_POSTING_BACK_SINGLE_GESTURE = "posting_back_single_gesture";
	public static final boolean DEFAULT_POSTING_BACK_SINGLE_GESTURE = true;

	public static boolean isPostingBackSingleGestureEnabled() {
		return PREFERENCES.getBoolean(KEY_POSTING_BACK_SINGLE_GESTURE, DEFAULT_POSTING_BACK_SINGLE_GESTURE);
	}

	public enum PagesListMode {
		PAGES_FIRST("pages_first", R.string.pages_first),
		FAVORITES_FIRST("favorites_first", R.string.favorites_first),
		HIDE_PAGES("hide_pages", R.string.hide_pages);

		public static final EnumValueProvider<PagesListMode> VALUE_PROVIDER = o -> o.value;

		public final String value;
		public final int titleResId;

		PagesListMode(String value, int titleResId) {
			this.value = value;
			this.titleResId = titleResId;
		}
	}

	public static final String KEY_PAGES_LIST = "pages_list";
	public static final String KEY_PAGE_CLEANUP_ENABLED = "page_cleanup_enabled";
	public static final String KEY_PAGE_CLEANUP_DELETED = "page_cleanup_deleted";
	public static final String KEY_PAGE_CLEANUP_AGE = "page_cleanup_age";
	public static final String KEY_PAGE_CLEANUP_LIMIT = "page_cleanup_limit";
	public static final String KEY_PAGE_CLEANUP_KEEP_FAVORITES = "page_cleanup_keep_favorites";
	public static final String[] PAGE_CLEANUP_AGES = {"0", "1", "3", "7", "14", "30"};
	public static final String[] PAGE_CLEANUP_LIMITS = {"0", "10", "20", "30", "50", "100", "200"};

	public static boolean isPageCleanupEnabled() { return PREFERENCES.getBoolean(KEY_PAGE_CLEANUP_ENABLED, false); }
	public static boolean isPageCleanupDeleted() { return PREFERENCES.getBoolean(KEY_PAGE_CLEANUP_DELETED, true); }
	public static boolean isPageCleanupKeepFavorites() {
		return PREFERENCES.getBoolean(KEY_PAGE_CLEANUP_KEEP_FAVORITES, true);
	}
	public static int getPageCleanupAgeDays() { return getPageCleanupValue(KEY_PAGE_CLEANUP_AGE, PAGE_CLEANUP_AGES); }
	public static int getPageCleanupLimit() { return getPageCleanupValue(KEY_PAGE_CLEANUP_LIMIT, PAGE_CLEANUP_LIMITS); }
	private static int getPageCleanupValue(String key, String[] values) {
		String stored = PREFERENCES.getString(key, "0");
		for (String value : values) if (value.equals(stored)) return Integer.parseInt(value);
		return 0;
	}
	public static boolean isPageCleanupKey(String key) {
		return KEY_PAGE_CLEANUP_ENABLED.equals(key) || KEY_PAGE_CLEANUP_DELETED.equals(key)
				|| KEY_PAGE_CLEANUP_AGE.equals(key) || KEY_PAGE_CLEANUP_LIMIT.equals(key)
				|| KEY_PAGE_CLEANUP_KEEP_FAVORITES.equals(key);
	}

	public static final PagesListMode DEFAULT_PAGES_LIST = PagesListMode.PAGES_FIRST;

	public static PagesListMode getPagesListMode() {
		return getEnumValue(KEY_PAGES_LIST, PagesListMode.values(),
				DEFAULT_PAGES_LIST, PagesListMode.VALUE_PROVIDER);
	}

	public static final ChanKey KEY_PARTIAL_THREAD_LOADING = new ChanKey("partial_thread_loading");
	public static final boolean DEFAULT_PARTIAL_THREAD_LOADING = true;

	public static boolean isPartialThreadLoading(Chan chan) {
		if (chan.configuration.getOption(ChanConfiguration.OPTION_READ_THREAD_PARTIALLY)) {
			return PREFERENCES.getBoolean(KEY_PARTIAL_THREAD_LOADING.bind(chan.name),
					DEFAULT_PARTIAL_THREAD_LOADING);
		} else {
			return false;
		}
	}

	public static final ChanKey KEY_PASSWORD = new ChanKey("password");
	private static final SecureRandom PASSWORD_RANDOM = new SecureRandom();

	private static String generatePassword() {
		StringBuilder password = new StringBuilder();
		for (int i = 0, count = 10 + PASSWORD_RANDOM.nextInt(6); i < count; i++) {
			int value = PASSWORD_RANDOM.nextInt(26 + 26 + 10);
			if (value < 26) {
				value = 0x41 + value;
			} else if (value < 26 + 26) {
				value = 0x61 + value - 26;
			} else {
				value = 0x30 + value - 26 - 26;
			}
			password.append((char) value);
		}
		return password.toString();
	}

	public static String getPassword(Chan chan) {
		String key = KEY_PASSWORD.bind(chan.name);
		String password = PREFERENCES.getString(key, null);
		if (StringUtils.isEmpty(password)) {
			password = generatePassword();
			PREFERENCES.edit().put(key, password).close();
		}
		return password;
	}

	public static final String KEY_POST_MAX_LINES = "post_max_lines";
	public static final String DEFAULT_POST_MAX_LINES = "20";

	public static int getPostMaxLines() {
		try {
			return Integer.parseInt(PREFERENCES.getString(KEY_POST_MAX_LINES, DEFAULT_POST_MAX_LINES));
		} catch (Exception e) {
			return Integer.parseInt(DEFAULT_POST_MAX_LINES);
		}
	}

	public static final ChanKey KEY_PROXY = new ChanKey("proxy");
	public static final String SUB_KEY_PROXY_HOST = "host";
	public static final String SUB_KEY_PROXY_PORT = "port";
	public static final String SUB_KEY_PROXY_TYPE = "type";
	public static final String SUB_KEY_PROXY_USERNAME = "username";
	public static final String SUB_KEY_PROXY_PASSWORD = "password";
	public static final String SUB_KEY_PROXY_AUTH_INVALID = "auth_invalid";
	public static final List<String> KEYS_PROXY = Arrays
			.asList(SUB_KEY_PROXY_HOST, SUB_KEY_PROXY_PORT, SUB_KEY_PROXY_TYPE);
	public static final List<String> KEYS_PROXY_EDITOR = Arrays.asList(SUB_KEY_PROXY_HOST,
			SUB_KEY_PROXY_PORT, SUB_KEY_PROXY_TYPE, SUB_KEY_PROXY_USERNAME, SUB_KEY_PROXY_PASSWORD);
	public static final String VALUE_PROXY_TYPE_HTTP = "http";
	public static final String VALUE_PROXY_TYPE_SOCKS = "socks";
	public static final List<CharSequence> ENTRIES_PROXY_TYPE = Arrays.asList("HTTP", "SOCKS");
	public static final List<String> VALUES_PROXY_TYPE = Arrays
			.asList(VALUE_PROXY_TYPE_HTTP, VALUE_PROXY_TYPE_SOCKS);

	public static Map<String, String> getProxy(Chan chan) {
		if (chan.configuration.getOption(ChanConfiguration.OPTION_LOCAL_MODE)) {
			return null;
		}
		String value = PREFERENCES.getString(KEY_PROXY.bind(chan.name), null);
		return unpackProxy(chan.name, value);
	}

	public static Map<String, String> unpackProxy(String chanName, String value) {
		Map<String, String> map = unpackOrCastMultipleValues(value, KEYS_PROXY);
		if (value != null) {
			try {
				String encrypted = new JSONObject(value).optString("auth");
				if (!encrypted.isEmpty()) {
					try {
						String[] credentials = ProxyCredentials.decrypt(chanName, encrypted);
						map.put(SUB_KEY_PROXY_USERNAME, credentials[0]);
						map.put(SUB_KEY_PROXY_PASSWORD, credentials[1]);
					} catch (Exception e) {
						// A restored preference may have lost its device-bound keystore key. Never use it directly.
						map.put(SUB_KEY_PROXY_AUTH_INVALID, "1");
					}
				}
			} catch (JSONException e) {
				// Legacy list-form proxy preference has no credentials.
			}
		}
		return map;
	}

	public static final String KEY_REMEMBER_HISTORY = "remember_history";
	public static final boolean DEFAULT_REMEMBER_HISTORY = true;

	public static boolean isRememberHistory() {
		return PREFERENCES.getBoolean(KEY_REMEMBER_HISTORY, DEFAULT_REMEMBER_HISTORY);
	}

	public static final String KEY_SCROLL_THREAD_GALLERY = "scroll_thread_gallery";
	public static final boolean DEFAULT_SCROLL_THREAD_GALLERY = false;

	public static boolean isScrollThreadGallery() {
		return PREFERENCES.getBoolean(KEY_SCROLL_THREAD_GALLERY, DEFAULT_SCROLL_THREAD_GALLERY);
	}

	public static final String KEY_SHOWCASE_GALLERY = "showcase_gallery";

	public static final String KEY_SCROLL_GALLERY_TO_CURRENT_FILE = "scroll_gallery_to_current_file";
	public static final boolean DEFAULT_SCROLL_GALLERY_TO_CURRENT_FILE = true;

	public static boolean isScrollGalleryToCurrentFile() {
		return PREFERENCES.getBoolean(KEY_SCROLL_GALLERY_TO_CURRENT_FILE, DEFAULT_SCROLL_GALLERY_TO_CURRENT_FILE);
	}

	public static final String KEY_CLOSE_GALLERY_ON_BACKGROUND_TAP = "close_gallery_on_background_tap";
	public static final boolean DEFAULT_CLOSE_GALLERY_ON_BACKGROUND_TAP = false;

	public static boolean isCloseGalleryOnBackgroundTap() {
		return PREFERENCES.getBoolean(KEY_CLOSE_GALLERY_ON_BACKGROUND_TAP, DEFAULT_CLOSE_GALLERY_ON_BACKGROUND_TAP);
	}

	public static final String KEY_CLOSE_GALLERY_GRID_ON_BACKGROUND_TAP = "close_gallery_grid_on_background_tap";
	public static final boolean DEFAULT_CLOSE_GALLERY_GRID_ON_BACKGROUND_TAP = false;

	public static boolean isCloseGalleryGridOnBackgroundTap() {
		return PREFERENCES.getBoolean(KEY_CLOSE_GALLERY_GRID_ON_BACKGROUND_TAP,
				DEFAULT_CLOSE_GALLERY_GRID_ON_BACKGROUND_TAP);
	}

	public static void consumeShowcaseGallery() {
		PREFERENCES.edit().put(KEY_SHOWCASE_GALLERY, false).close();
	}

	public static boolean isShowcaseGalleryEnabled() {
		return PREFERENCES.getBoolean(KEY_SHOWCASE_GALLERY, true);
	}

	public static final String KEY_SFW_MODE = "sfw_mode";
	public static final boolean DEFAULT_SFW_MODE = false;

	public static boolean isSfwMode() {
		return PREFERENCES.getBoolean(KEY_SFW_MODE, DEFAULT_SFW_MODE);
	}

	public static void setSfwMode(boolean sfwMode) {
		PREFERENCES.edit().put(KEY_SFW_MODE, sfwMode).close();
	}

	public static final String KEY_SHOW_MY_POSTS = "show_my_posts";
	public static final boolean DEFAULT_SHOW_MY_POSTS = true;

	public static boolean isShowMyPosts() {
		return PREFERENCES.getBoolean(KEY_SHOW_MY_POSTS, DEFAULT_SHOW_MY_POSTS);
	}

	public static void setShowMyPosts(boolean showMyPosts) {
		PREFERENCES.edit().put(KEY_SHOW_MY_POSTS, showMyPosts).close();
	}

	public static final String KEY_SHOW_SPOILERS = "show_spoilers";
	public static final boolean DEFAULT_SHOW_SPOILERS = false;

	public static boolean isShowSpoilers() {
		return PREFERENCES.getBoolean(KEY_SHOW_SPOILERS, DEFAULT_SHOW_SPOILERS);
	}

	public static void setShowSpoilers(boolean showSpoilers) {
		PREFERENCES.edit().put(KEY_SHOW_SPOILERS, showSpoilers).close();
	}

	public static final String KEY_SUBDIR_PATTERN = "subdir_pattern";
	public static final String DEFAULT_SUBDIR_PATTERN = "\\c-<\\b->\\t";

	public static String getSubdir(String chanName, String chanTitle, String boardName,
			String threadNumber, String threadTitle) {
		if (threadNumber == null) {
			return null;
		}
		String pattern = StringUtils.emptyIfNull(PREFERENCES.getString(KEY_SUBDIR_PATTERN, DEFAULT_SUBDIR_PATTERN));
		return formatSubdir(pattern, chanName, chanTitle, boardName, threadNumber, threadTitle);
	}

	public static String formatSubdir(String pattern, String chanName, String chanTitle, String boardName,
			String threadNumber, String threadTitle) {
		StringBuilder builder = new StringBuilder(pattern);
		for (int i = builder.length() - 2; i >= 0; i--) {
			char c = builder.charAt(i);
			if (c == '\\') {
				char cn = builder.charAt(i + 1);
				boolean replace = false;
				String replaceTo = null;
				switch (cn) {
					case 'c': {
						replace = true;
						replaceTo = chanName;
						break;
					}
					case 'd': {
						replace = true;
						replaceTo = chanTitle;
						break;
					}
					case 'b': {
						replace = true;
						replaceTo = boardName;
						break;
					}
					case 't': {
						replace = true;
						replaceTo = threadNumber;
						break;
					}
					case 'e': {
						replace = true;
						replaceTo = threadTitle;
						break;
					}
				}
				if (!replace) {
					continue;
				}
				replaceTo = StringUtils.nullIfEmpty(replaceTo);
				if (replaceTo == null) {
					int optStart = -1;
					int optEnd = -1;
					for (int j = i - 1; j >= 0; j--) {
						char cj = builder.charAt(j);
						if (cj == '<') {
							optStart = j;
							break;
						} else if (cj == '\\') {
							break;
						}
					}
					for (int j = i + 2; j < builder.length(); j++) {
						char cj = builder.charAt(j);
						if (cj == '>') {
							optEnd = j + 1;
							break;
						} else if (cj == '\\') {
							break;
						}
					}
					if (optEnd > optStart && optStart >= 0) {
						builder.replace(optStart, optEnd, "");
						i = optStart - 1;
					} else {
						replaceTo = "null";
					}
				}
				if (replaceTo != null) {
					builder.replace(i, i + 2, replaceTo);
				}
			}
		}
		return builder.toString().replaceAll("[:\\\\*?|]", "_").replaceAll("[<>]", "");
	}

	public static final String KEY_TEXT_SCALE = "text_scale";
	public static final String KEY_SUBJECT_TEXT_SCALE = "subject_text_scale";
	public static final String KEY_METADATA_TEXT_SCALE = "metadata_text_scale";
	public static final String KEY_SETTINGS_TEXT_SCALE = "settings_text_scale";
	public static final String KEY_DRAWER_TEXT_SCALE = "drawer_text_scale";
	public static final int MIN_TEXT_SCALE = 30;
	public static final int MAX_TEXT_SCALE = 500;
	public static final int STEP_TEXT_SCALE = 5;
	public static final int DEFAULT_TEXT_SCALE = 100;

	public static int getSettingsTextScalePercent() {
		return Math.max(MIN_TEXT_SCALE, Math.min(PREFERENCES.getInt(KEY_SETTINGS_TEXT_SCALE,
				DEFAULT_TEXT_SCALE), MAX_TEXT_SCALE));
	}

	public static void setSettingsTextScalePercent(int value) {
		try (SharedPreferences.Editor editor = PREFERENCES.editAsync()) {
			editor.put(KEY_SETTINGS_TEXT_SCALE, Math.max(MIN_TEXT_SCALE, Math.min(value, MAX_TEXT_SCALE)));
		}
	}

	public static int getDrawerTextScalePercent() {
		return Math.max(MIN_TEXT_SCALE, Math.min(PREFERENCES.getInt(KEY_DRAWER_TEXT_SCALE,
				DEFAULT_TEXT_SCALE), MAX_TEXT_SCALE));
	}

	public static void setDrawerTextScalePercent(int value) {
		try (SharedPreferences.Editor editor = PREFERENCES.editAsync()) {
			editor.put(KEY_DRAWER_TEXT_SCALE, Math.max(MIN_TEXT_SCALE, Math.min(value, MAX_TEXT_SCALE)));
		}
	}

	public static int getTextScalePercent() {
		return Math.max(MIN_TEXT_SCALE, Math.min(PREFERENCES.getInt(KEY_TEXT_SCALE,
				DEFAULT_TEXT_SCALE), MAX_TEXT_SCALE));
	}

	public static float getTextScale() {
		return getTextScalePercent() / 100f;
	}

	public static void setTextScalePercent(int value) {
		setPostTextScalePercent(KEY_TEXT_SCALE, value);
	}

	public static int getPostTextScalePercent(String key) {
		checkPostTextScaleKey(key);
		// Until the first adjustment, inherit the old common scale without changing appearance.
		return Math.max(MIN_TEXT_SCALE, Math.min(PREFERENCES.getInt(key, getTextScalePercent()), MAX_TEXT_SCALE));
	}

	public static float getSubjectTextScale() {
		return getPostTextScalePercent(KEY_SUBJECT_TEXT_SCALE) / 100f;
	}

	public static float getMetadataTextScale() {
		return getPostTextScalePercent(KEY_METADATA_TEXT_SCALE) / 100f;
	}

	public static void setPostTextScalePercent(String key, int value) {
		checkPostTextScaleKey(key);
		// Snapshot all roles atomically before changing one, including changes via volume keys.
		int subject = getPostTextScalePercent(KEY_SUBJECT_TEXT_SCALE);
		int metadata = getPostTextScalePercent(KEY_METADATA_TEXT_SCALE);
		try (SharedPreferences.Editor editor = PREFERENCES.editAsync()) {
			editor.put(KEY_SUBJECT_TEXT_SCALE, subject).put(KEY_METADATA_TEXT_SCALE, metadata)
					.put(key, Math.max(MIN_TEXT_SCALE, Math.min(value, MAX_TEXT_SCALE)));
		}
	}

	public static void resetPostTextScales() {
		try (SharedPreferences.Editor editor = PREFERENCES.editAsync()) {
			editor.put(KEY_TEXT_SCALE, DEFAULT_TEXT_SCALE).put(KEY_SUBJECT_TEXT_SCALE, DEFAULT_TEXT_SCALE)
					.put(KEY_METADATA_TEXT_SCALE, DEFAULT_TEXT_SCALE);
		}
	}

	private static void checkPostTextScaleKey(String key) {
		if (!KEY_TEXT_SCALE.equals(key) && !KEY_SUBJECT_TEXT_SCALE.equals(key) &&
				!KEY_METADATA_TEXT_SCALE.equals(key)) throw new IllegalArgumentException("Unknown text scale key");
	}

	public static int getNextVolumeButtonTextScalePercent(int currentValue, int direction) {
		int current = Math.max(MIN_TEXT_SCALE, Math.min(currentValue, MAX_TEXT_SCALE));
		if (direction > 0) {
			int step;
			int upperBound;
			if (current < 50) {
				step = 10;
				upperBound = 50;
			} else if (current < 150) {
				step = 5;
				upperBound = 150;
			} else if (current < 250) {
				step = 10;
				upperBound = 250;
			} else {
				step = 25;
				upperBound = MAX_TEXT_SCALE;
			}
			return Math.min((current / step + 1) * step, upperBound);
		} else if (direction < 0) {
			int step;
			int lowerBound;
			if (current > 250) {
				step = 25;
				lowerBound = 250;
			} else if (current > 150) {
				step = 10;
				lowerBound = 150;
			} else if (current > 50) {
				step = 5;
				lowerBound = 50;
			} else {
				step = 10;
				lowerBound = MIN_TEXT_SCALE;
			}
			return Math.max((current - 1) / step * step, lowerBound);
		}
		return current;
	}

	public static final String KEY_VOLUME_BUTTONS_TEXT_SCALE = "volume_buttons_text_scale";
	public static final boolean DEFAULT_VOLUME_BUTTONS_TEXT_SCALE = false;

	public static boolean isVolumeButtonsTextScale() {
		return PREFERENCES.getBoolean(KEY_VOLUME_BUTTONS_TEXT_SCALE, DEFAULT_VOLUME_BUTTONS_TEXT_SCALE);
	}

	public static final String KEY_VIDEO_RIGHT_HAND_CONTROLS = "video_right_hand_controls";
	public static final boolean DEFAULT_VIDEO_RIGHT_HAND_CONTROLS = false;

	public static boolean isVideoRightHandControls() {
		return PREFERENCES.getBoolean(KEY_VIDEO_RIGHT_HAND_CONTROLS, DEFAULT_VIDEO_RIGHT_HAND_CONTROLS);
	}

	public static final String KEY_APPLICATION_FONT = "application_font";

	public static String getApplicationFont() {
		return PREFERENCES.getString(KEY_APPLICATION_FONT, FontManager.FONT_SYSTEM);
	}

	public static void setApplicationFont(String value) {
		PREFERENCES.edit().put(KEY_APPLICATION_FONT, value).close();
	}

	public static final String KEY_THEME = "theme";
	public static final String KEY_AUTOMATIC_DAY_NIGHT_THEME = "automatic_day_night_theme";
	public static final String KEY_DAY_THEME = "day_theme";
	public static final String KEY_NIGHT_THEME = "night_theme";
	public static final boolean DEFAULT_AUTOMATIC_DAY_NIGHT_THEME = false;

	public static String getTheme() {
		return PREFERENCES.getString(KEY_THEME, null);
	}

	public static String getTheme(Context context) {
		if (isAutomaticDayNightTheme()) {
			return PREFERENCES.getString(isNightMode(context) ? KEY_NIGHT_THEME : KEY_DAY_THEME, null);
		}
		return getTheme();
	}

	public static boolean isAutomaticDayNightTheme() {
		return PREFERENCES.getBoolean(KEY_AUTOMATIC_DAY_NIGHT_THEME, DEFAULT_AUTOMATIC_DAY_NIGHT_THEME);
	}

	public static boolean isNightMode(Context context) {
		return (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
				== Configuration.UI_MODE_NIGHT_YES;
	}

	public static void setTheme(String value) {
		PREFERENCES.editAsync().put(KEY_THEME, value).close();
	}

	public static void setThemeForCurrentMode(Context context, String value) {
		SharedPreferences.Editor editor = PREFERENCES.editAsync().put(KEY_THEME, value);
		if (isAutomaticDayNightTheme()) {
			editor.put(isNightMode(context) ? KEY_NIGHT_THEME : KEY_DAY_THEME, value);
		}
		editor.close();
	}

	public enum ThreadsView {
		LIST("list", R.id.menu_list, R.string.list),
		CARDS("cards", R.id.menu_cards, R.string.cards),
		LARGE_GRID("large_grid", R.id.menu_large_grid, R.string.large_grid),
		SMALL_GRID("small_grid", R.id.menu_small_grid, R.string.small_grid);

		private static final EnumValueProvider<ThreadsView> VALUE_PROVIDER = o -> o.value;

		private final String value;
		public final int menuItemId;
		public final int titleResId;

		ThreadsView(String value, int menuItemId, int titleResId) {
			this.value = value;
			this.menuItemId = menuItemId;
			this.titleResId = titleResId;
		}
	}

	public static final String KEY_THREADS_VIEW = "threads_view";
	public static final ThreadsView DEFAULT_THREADS_VIEW = ThreadsView.CARDS;

	public static ThreadsView getThreadsView() {
		return getEnumValue(KEY_THREADS_VIEW, ThreadsView.values(), DEFAULT_THREADS_VIEW, ThreadsView.VALUE_PROVIDER);
	}

	public static void setThreadsView(ThreadsView threadsView) {
		PREFERENCES.editAsync().put(KEY_THREADS_VIEW, threadsView != null ? threadsView.value : null).close();
	}

	static {
		if (PREFERENCES != null) {
			Object threadsGridMode = PREFERENCES.getAll().get("threads_grid_mode");
			if (threadsGridMode instanceof Boolean) {
				String value = (boolean) threadsGridMode ? ThreadsView.LARGE_GRID.value : ThreadsView.CARDS.value;
				PREFERENCES.edit().remove("threads_grid_mode").put(KEY_THREADS_VIEW, value).close();
			}
		}
	}

	public static final String KEY_THUMBNAILS_SCALE = "thumbnails_scale";
	public static final int MIN_THUMBNAILS_SCALE = 100;
	public static final int MAX_THUMBNAILS_SCALE = 200;
	public static final int STEP_THUMBNAILS_SCALE = 10;
	public static final int DEFAULT_THUMBNAILS_SCALE = 100;

	public static float getThumbnailsScale() {
		return Math.max(MIN_THUMBNAILS_SCALE, Math.min(PREFERENCES.getInt(KEY_THUMBNAILS_SCALE,
				DEFAULT_THUMBNAILS_SCALE), MAX_THUMBNAILS_SCALE)) / 100f;
	}

	public static final String KEY_ROUNDED_DIALOGS = "rounded_dialogs";
	public static final boolean DEFAULT_ROUNDED_DIALOGS = false;
	public static final String KEY_ROUNDED_DIALOGS_RADIUS = "rounded_dialogs_radius";
	public static final int MIN_ROUNDED_DIALOGS_RADIUS = 0;
	public static final int MAX_ROUNDED_DIALOGS_RADIUS = 64;
	public static final int DEFAULT_ROUNDED_DIALOGS_RADIUS = 28;

	public static boolean isRoundedDialogs() {
		return PREFERENCES.getBoolean(KEY_ROUNDED_DIALOGS, DEFAULT_ROUNDED_DIALOGS);
	}

	public static int getRoundedDialogsRadius() {
		return Math.max(MIN_ROUNDED_DIALOGS_RADIUS, Math.min(PREFERENCES.getInt(KEY_ROUNDED_DIALOGS_RADIUS,
				DEFAULT_ROUNDED_DIALOGS_RADIUS), MAX_ROUNDED_DIALOGS_RADIUS));
	}

	public static final String KEY_TRUSTED_EXSTENSIONS = "trusted_extensions";

	public static boolean isExtensionTrusted(String packageName, String fingerprint) {
		String packageNameFingerprint = packageName + ":" + fingerprint;
		Set<String> packageNameFingerprints = PREFERENCES.getStringSet(KEY_TRUSTED_EXSTENSIONS, null);
		return packageNameFingerprints != null && packageNameFingerprints.contains(packageNameFingerprint);
	}

	public static void setExtensionTrusted(String packageName, String fingerprint) {
		String packageNameFingerprint = packageName + ":" + fingerprint;
		Set<String> packageNameFingerprints = PREFERENCES.getStringSet(KEY_TRUSTED_EXSTENSIONS, null);
		packageNameFingerprints = packageNameFingerprints != null
				? new HashSet<>(packageNameFingerprints) : new HashSet<>();
		packageNameFingerprints.add(packageNameFingerprint);
		PREFERENCES.edit().put(KEY_TRUSTED_EXSTENSIONS, packageNameFingerprints).close();
	}

	public static final String KEY_USE_GMS_PROVIDER = "use_gms_provider";
	public static final boolean DEFAULT_USE_GMS_PROVIDER = false;

	public static boolean isUseGmsProvider() {
		return BuildConfig.ALLOW_GMS_SECURITY_PROVIDER &&
				PREFERENCES.getBoolean(KEY_USE_GMS_PROVIDER, DEFAULT_USE_GMS_PROVIDER);
	}

	public static final ChanKey KEY_USE_HTTPS = new ChanKey("use_https");
	public static final boolean DEFAULT_USE_HTTPS = true;

	public static boolean isUseHttps(Chan chan) {
		return PREFERENCES.getBoolean(KEY_USE_HTTPS.bind(chan.name), DEFAULT_USE_HTTPS);
	}

	public static void setUseHttps(Chan chan, boolean useHttps) {
		PREFERENCES.edit().put(KEY_USE_HTTPS.bind(chan.name), useHttps).close();
	}

	public static final String KEY_USE_VIDEO_PLAYER = "use_video_player";
	public static final boolean DEFAULT_USE_VIDEO_PLAYER = true;

	public static boolean isUseVideoPlayer() {
		return PREFERENCES.getBoolean(KEY_USE_VIDEO_PLAYER, DEFAULT_USE_VIDEO_PLAYER);
	}

	public static final String KEY_VIDEO_PRELOAD = "video_preload";
	public static final boolean DEFAULT_VIDEO_PRELOAD = true;
	public static final String KEY_VIDEO_PRELOAD_NETWORK = "video_preload_network";
	public static final String DEFAULT_VIDEO_PRELOAD_NETWORK = "all";
	public static final String KEY_VIDEO_PRELOAD_COUNT = "video_preload_count";
	public static final int DEFAULT_VIDEO_PRELOAD_COUNT = 2;
	public static final String KEY_VIDEO_PRELOAD_SIZE_MB = "video_preload_size_mb";
	public static final int DEFAULT_VIDEO_PRELOAD_SIZE_MB = 20;
	public static final String KEY_IMAGE_PRELOAD = "image_preload";
	public static final String KEY_IMAGE_PRELOAD_NETWORK = "image_preload_network";
	public static final String KEY_IMAGE_PRELOAD_COUNT = "image_preload_count";
	public static final int DEFAULT_IMAGE_PRELOAD_COUNT = 3;
	public static final String KEY_IMAGE_PRELOAD_SIZE_MB = "image_preload_size_mb";
	public static final int DEFAULT_IMAGE_PRELOAD_SIZE_MB = 3;

	public static boolean isImagePreload() {
		boolean defaultValue = !PREFERENCES.contains(KEY_LOAD_NEAREST_IMAGE)
				|| getLoadNearestImage() != NetworkMode.NEVER;
		return PREFERENCES.getBoolean(KEY_IMAGE_PRELOAD, defaultValue);
	}

	public static String getImagePreloadNetwork() {
		String defaultValue = "all";
		if (PREFERENCES.contains(KEY_LOAD_NEAREST_IMAGE)) {
			NetworkMode oldMode = getLoadNearestImage();
			if (oldMode == NetworkMode.WIFI) defaultValue = "wifi";
			else if (oldMode == NetworkMode.WIFI_MOBILE) defaultValue = "wifi_3g";
		}
		String value = PREFERENCES.getString(KEY_IMAGE_PRELOAD_NETWORK, defaultValue);
		return "all".equals(value) || "wifi_3g".equals(value) ? value : "wifi";
	}

	public static int getImagePreloadCount() {
		return clamp(PREFERENCES.getInt(KEY_IMAGE_PRELOAD_COUNT, DEFAULT_IMAGE_PRELOAD_COUNT), 1, 5);
	}

	public static long getImagePreloadMaxBytes() {
		return clamp(PREFERENCES.getInt(KEY_IMAGE_PRELOAD_SIZE_MB, DEFAULT_IMAGE_PRELOAD_SIZE_MB), 1, 500)
				* 1024L * 1024L;
	}

	public static boolean isVideoPreload() {
		return PREFERENCES.getBoolean(KEY_VIDEO_PRELOAD, DEFAULT_VIDEO_PRELOAD);
	}

	public static boolean isVideoPreloadWifiOnly() {
		return !"all".equals(PREFERENCES.getString(KEY_VIDEO_PRELOAD_NETWORK, DEFAULT_VIDEO_PRELOAD_NETWORK));
	}

	public static int getVideoPreloadCount() {
		return clamp(PREFERENCES.getInt(KEY_VIDEO_PRELOAD_COUNT, DEFAULT_VIDEO_PRELOAD_COUNT), 1, 5);
	}

	public static long getVideoPreloadMaxBytes() {
		return clamp(PREFERENCES.getInt(KEY_VIDEO_PRELOAD_SIZE_MB, DEFAULT_VIDEO_PRELOAD_SIZE_MB), 1, 500)
				* 1024L * 1024L;
	}

	public static final String KEY_IGNORE_AUDIO_FOCUS = "ignore_audio_focus";
	public static final boolean DEFAULT_IGNORE_AUDIO_FOCUS = false;

	public static boolean isIgnoreAudioFocusEnabled() {
		return PREFERENCES.getBoolean(KEY_IGNORE_AUDIO_FOCUS, DEFAULT_IGNORE_AUDIO_FOCUS);
	}

	public static final String KEY_VIDEO_START_MUTED = "video_start_muted";
	public static final boolean DEFAULT_VIDEO_START_MUTED = false;

	public static boolean isVideoStartMuted() {
		return PREFERENCES.getBoolean(KEY_VIDEO_START_MUTED, DEFAULT_VIDEO_START_MUTED);
	}

	public static final String KEY_HARDWARE_VIDEO_ACCELERATION = "hardware_video_acceleration";
	public static final String KEY_EXTENDED_VIDEO_DIAGNOSTICS = "extended_video_diagnostics";
	public static final String KEY_S24_ULTRA_ONEUI9_TOOLBAR_FIX = "experimental_s24_ultra_oneui9_toolbar_fix";
	public static final String KEY_CRASH_REPORT_PROMPTS = "crash_report_prompts";
	public static final boolean DEFAULT_CRASH_REPORT_PROMPTS = true;
	public static boolean isCrashReportPromptEnabled() {
		return PREFERENCES.getBoolean(KEY_CRASH_REPORT_PROMPTS, DEFAULT_CRASH_REPORT_PROMPTS);
	}
	public static final boolean DEFAULT_S24_ULTRA_ONEUI9_TOOLBAR_FIX = false;

	public static boolean isS24UltraOneUi9ToolbarFixEnabled() {
		return PREFERENCES.getBoolean(KEY_S24_ULTRA_ONEUI9_TOOLBAR_FIX, DEFAULT_S24_ULTRA_ONEUI9_TOOLBAR_FIX);
	}

	public static final String KEY_PIXEL_8_ANDROID_17_VIDEO_FIX = "experimental_pixel_8_android_17_video_fix";
	public static final boolean DEFAULT_PIXEL_8_ANDROID_17_VIDEO_FIX = true;

	public static boolean isPixel8Android17VideoFixEnabled() {
		return PREFERENCES.getBoolean(KEY_PIXEL_8_ANDROID_17_VIDEO_FIX, DEFAULT_PIXEL_8_ANDROID_17_VIDEO_FIX);
	}

	public static final String KEY_LENOVO_TB375FC_BACK_FIX = "experimental_lenovo_tb375fc_back_fix";
	public static final boolean DEFAULT_LENOVO_TB375FC_BACK_FIX = true;
	private static final String KEY_DEVICE_COMPATIBILITY_DEFAULTS_MIGRATED = "device_compatibility_defaults_v1_migrated";

	static {
		if (PREFERENCES != null && MainApplication.getInstance().isMainProcess()) {
			migrateDeviceCompatibilityDefaults(PREFERENCES);
		}
	}

	static void migrateDeviceCompatibilityDefaults(SharedPreferences preferences) {
		if (!preferences.getBoolean(KEY_DEVICE_COMPATIBILITY_DEFAULTS_MIGRATED, false)) {
			// Enable both fixes for existing installations once, then preserve subsequent choices.
			try (SharedPreferences.Editor editor = preferences.edit()) {
				editor.put(KEY_LENOVO_TB375FC_BACK_FIX, DEFAULT_LENOVO_TB375FC_BACK_FIX);
				editor.put(KEY_PIXEL_8_ANDROID_17_VIDEO_FIX, DEFAULT_PIXEL_8_ANDROID_17_VIDEO_FIX);
				editor.put(KEY_DEVICE_COMPATIBILITY_DEFAULTS_MIGRATED, true);
			}
		}
	}

	public static boolean isLenovoTb375fcBackFixEnabled() {
		return PREFERENCES.getBoolean(KEY_LENOVO_TB375FC_BACK_FIX, DEFAULT_LENOVO_TB375FC_BACK_FIX);
	}

	public static final String KEY_ONEPLUS_LE2101_BACK_FIX = "experimental_oneplus_le2101_back_fix";
	public static final boolean DEFAULT_ONEPLUS_LE2101_BACK_FIX = false;

	public static boolean isOnePlusLe2101BackFixEnabled() {
		return PREFERENCES.getBoolean(KEY_ONEPLUS_LE2101_BACK_FIX, DEFAULT_ONEPLUS_LE2101_BACK_FIX);
	}

	public static final String KEY_CACHED_MEDIA_GALLERY = "experimental_cached_media_gallery";
	public static final boolean DEFAULT_CACHED_MEDIA_GALLERY = false;

	public static boolean isCachedMediaGalleryEnabled() {
		return PREFERENCES.getBoolean(KEY_CACHED_MEDIA_GALLERY, DEFAULT_CACHED_MEDIA_GALLERY);
	}

	public static final String KEY_ATTACHMENT_GALLERY = "experimental_attachment_gallery";
	public static final boolean DEFAULT_ATTACHMENT_GALLERY = true;

	public static boolean isAttachmentGalleryEnabled() {
		return PREFERENCES.getBoolean(KEY_ATTACHMENT_GALLERY, DEFAULT_ATTACHMENT_GALLERY);
	}

	public static final String KEY_ATTACHMENT_GALLERY_CACHED_MEDIA = "attachment_gallery_cached_media";
	public static final boolean DEFAULT_ATTACHMENT_GALLERY_CACHED_MEDIA = true;

	public static boolean isAttachmentGalleryCachedMediaEnabled() {
		return PREFERENCES.getBoolean(KEY_ATTACHMENT_GALLERY_CACHED_MEDIA, DEFAULT_ATTACHMENT_GALLERY_CACHED_MEDIA);
	}

	public enum AttachmentGalleryStart {
		ALL_MEDIA("all", R.string.attachment_gallery_all_media),
		DOWNLOADS("downloads", R.string.attachment_gallery_downloads),
		LAST_ALBUM("last", R.string.attachment_gallery_last_album);

		public final String value;
		public final int titleResId;

		AttachmentGalleryStart(String value, int titleResId) {
			this.value = value;
			this.titleResId = titleResId;
		}
	}

	public static final String KEY_ATTACHMENT_GALLERY_START = "attachment_gallery_start";
	public static final AttachmentGalleryStart DEFAULT_ATTACHMENT_GALLERY_START = AttachmentGalleryStart.LAST_ALBUM;
	private static final String KEY_ATTACHMENT_GALLERY_LAST_ALBUM = "attachment_gallery_last_album";

	public static AttachmentGalleryStart getAttachmentGalleryStart() {
		return getEnumValue(KEY_ATTACHMENT_GALLERY_START, AttachmentGalleryStart.values(),
				DEFAULT_ATTACHMENT_GALLERY_START, start -> start.value);
	}

	public static String getAttachmentGalleryLastAlbum() {
		return PREFERENCES.getString(KEY_ATTACHMENT_GALLERY_LAST_ALBUM, null);
	}

	public static void setAttachmentGalleryLastAlbum(String album) {
		PREFERENCES.edit().put(KEY_ATTACHMENT_GALLERY_LAST_ALBUM, album).close();
	}

	public enum AttachmentGalleryDownloadsView {
		ALL_FILES("all", R.string.attachment_gallery_downloads_view_all),
		FOLDERS("folders", R.string.attachment_gallery_downloads_view_folders);

		public final String value;
		public final int titleResId;

		AttachmentGalleryDownloadsView(String value, int titleResId) {
			this.value = value;
			this.titleResId = titleResId;
		}
	}

	public static final String KEY_ATTACHMENT_GALLERY_DOWNLOADS_VIEW = "attachment_gallery_downloads_view";
	public static final AttachmentGalleryDownloadsView DEFAULT_ATTACHMENT_GALLERY_DOWNLOADS_VIEW =
			AttachmentGalleryDownloadsView.ALL_FILES;
	private static final String KEY_ATTACHMENT_GALLERY_LAST_DOWNLOADS_FOLDER = "attachment_gallery_last_downloads_folder";

	public static AttachmentGalleryDownloadsView getAttachmentGalleryDownloadsView() {
		return getEnumValue(KEY_ATTACHMENT_GALLERY_DOWNLOADS_VIEW, AttachmentGalleryDownloadsView.values(),
				DEFAULT_ATTACHMENT_GALLERY_DOWNLOADS_VIEW, view -> view.value);
	}

	public static String getAttachmentGalleryLastDownloadsFolder() {
		return PREFERENCES.getString(KEY_ATTACHMENT_GALLERY_LAST_DOWNLOADS_FOLDER, null);
	}

	public static void setAttachmentGalleryLastDownloadsFolder(String folder) {
		PREFERENCES.edit().put(KEY_ATTACHMENT_GALLERY_LAST_DOWNLOADS_FOLDER, folder).close();
	}

	public enum AttachmentGalleryAttachSide {
		LEFT("left", R.string.player_buttons_zone_left),
		RIGHT("right", R.string.player_buttons_zone_right);

		public final String value;
		public final int titleResId;

		AttachmentGalleryAttachSide(String value, int titleResId) {
			this.value = value;
			this.titleResId = titleResId;
		}
	}

	public static final String KEY_ATTACHMENT_GALLERY_ATTACH_SIDE = "attachment_gallery_attach_side";
	public static final AttachmentGalleryAttachSide DEFAULT_ATTACHMENT_GALLERY_ATTACH_SIDE = AttachmentGalleryAttachSide.LEFT;

	public static AttachmentGalleryAttachSide getAttachmentGalleryAttachSide() {
		return getEnumValue(KEY_ATTACHMENT_GALLERY_ATTACH_SIDE, AttachmentGalleryAttachSide.values(),
				DEFAULT_ATTACHMENT_GALLERY_ATTACH_SIDE, side -> side.value);
	}

	public static final String KEY_COMPACT_DIALOGS = "experimental_compact_dialogs";
	public static final boolean DEFAULT_COMPACT_DIALOGS = false;
	public static boolean isCompactDialogsEnabled() {
		return PREFERENCES.getBoolean(KEY_COMPACT_DIALOGS, DEFAULT_COMPACT_DIALOGS);
	}

	public static final boolean DEFAULT_HARDWARE_VIDEO_ACCELERATION = true;
	public static final String KEY_IMAGE_EDITOR = "image_editor";
	public static final boolean DEFAULT_IMAGE_EDITOR = true;
	private static final String KEY_IMAGE_EDITOR_ENABLED_FOR_ALL = "image_editor_enabled_for_all_v1";

	static {
		if (PREFERENCES != null && !PREFERENCES.getBoolean(KEY_IMAGE_EDITOR_ENABLED_FOR_ALL, false)) {
			PREFERENCES.edit().put(KEY_IMAGE_EDITOR, true).put(KEY_IMAGE_EDITOR_ENABLED_FOR_ALL, true).close();
		}
	}

	public static final String KEY_DEFAULT_ATTACHMENT_UNIQUE_HASH = "default_attachment_unique_hash";
	public static final boolean DEFAULT_ATTACHMENT_UNIQUE_HASH = true;
	public static final String KEY_DEFAULT_ATTACHMENT_REENCODING = "default_attachment_reencoding";
	public static final boolean DEFAULT_ATTACHMENT_REENCODING = true;
	public static final String KEY_DEFAULT_ATTACHMENT_REMOVE_FILE_NAME = "default_attachment_remove_file_name";
	public static final boolean DEFAULT_ATTACHMENT_REMOVE_FILE_NAME = true;
	public static final String KEY_DEFAULT_ATTACHMENT_REMOVE_METADATA = "default_attachment_remove_metadata";
	public static final boolean DEFAULT_ATTACHMENT_REMOVE_METADATA = true;
	public static final String KEY_OPEN_CONFIGURED_ATTACHMENT_FOLDER = "open_configured_attachment_folder";
	public static final boolean DEFAULT_OPEN_CONFIGURED_ATTACHMENT_FOLDER = false;
	public static final String KEY_WINDOWED_THREAD_LOADING = "windowed_thread_loading";
	public static final String KEY_THREAD_PAGE_PRELOAD = "experimental_thread_page_preload";
	public static final boolean DEFAULT_THREAD_PAGE_PRELOAD = true;

	public static boolean isThreadPagePreloadEnabled() {
		return PREFERENCES.getBoolean(KEY_THREAD_PAGE_PRELOAD, DEFAULT_THREAD_PAGE_PRELOAD);
	}

	public static final boolean DEFAULT_WINDOWED_THREAD_LOADING = false;
	public static final String KEY_SWIPE_REPLY = "swipe_reply";
	public static final String KEY_SWIPE_REPLY_IN_REPLIES = "swipe_reply_in_replies";
	public static final String KEY_TOOLBAR_TITLE_SIZE = "toolbar_title_size";
	public static final String KEY_THREAD_GALLERY_BUTTON = "thread_gallery_button";
	public static final boolean DEFAULT_THREAD_GALLERY_BUTTON = false;

	public static boolean isThreadGalleryButtonEnabled() {
		return PREFERENCES.getBoolean(KEY_THREAD_GALLERY_BUTTON, DEFAULT_THREAD_GALLERY_BUTTON);
	}

	public static final String KEY_TOOLBAR_TITLE_CUSTOMIZATION = "toolbar_title_customization";
	public static final boolean DEFAULT_TOOLBAR_TITLE_CUSTOMIZATION = false;
	public static final String KEY_TOOLBAR_COMPACT_TITLE_SIZE = "toolbar_compact_title_size";
	public static final String KEY_TOOLBAR_ADAPTIVE_TITLE = "toolbar_adaptive_title";
	public static final String KEY_TOOLBAR_TITLE_HYPHENATION = "toolbar_title_hyphenation";
	public static final String KEY_TOOLBAR_MIN_TITLE_SIZE = "toolbar_min_title_size";
	public static final String KEY_TOOLBAR_TITLE_SIZE_STEP = "toolbar_title_size_step";
	public static final int MIN_TOOLBAR_TITLE_SIZE = 10;
	public static final int MAX_TOOLBAR_TITLE_SIZE = 32;

	public static float getToolbarTitleSize(boolean compact) {
		float fallback = compact ? 18f : 20f;
		float value = PREFERENCES.getFloat(compact ? KEY_TOOLBAR_COMPACT_TITLE_SIZE : KEY_TOOLBAR_TITLE_SIZE, fallback);
		return value >= MIN_TOOLBAR_TITLE_SIZE && value <= MAX_TOOLBAR_TITLE_SIZE ? value : fallback;
	}

	public static boolean isToolbarTitleCustomizationEnabled() {
		return PREFERENCES.getBoolean(KEY_TOOLBAR_TITLE_CUSTOMIZATION, DEFAULT_TOOLBAR_TITLE_CUSTOMIZATION);
	}

	public static boolean isToolbarTitleAdaptive() {
		return PREFERENCES.getBoolean(KEY_TOOLBAR_ADAPTIVE_TITLE, true);
	}

	public static boolean isToolbarTitleHyphenationEnabled() {
		return PREFERENCES.getBoolean(KEY_TOOLBAR_TITLE_HYPHENATION, false);
	}

	public static float getToolbarMinTitleSize() {
		float value = PREFERENCES.getFloat(KEY_TOOLBAR_MIN_TITLE_SIZE, 14f);
		return Math.min(getToolbarTitleSize(false),
				value >= MIN_TOOLBAR_TITLE_SIZE && value <= MAX_TOOLBAR_TITLE_SIZE ? value : 14f);
	}

	public static float getToolbarTitleSizeStep() {
		float value = PREFERENCES.getFloat(KEY_TOOLBAR_TITLE_SIZE_STEP, 2f);
		return value >= 1f && value <= 10f ? value : 2f;
	}

	public static void setToolbarTitleSizes(float normal, float compact, boolean adaptive, float minimum, float step) {
		if (!(normal >= MIN_TOOLBAR_TITLE_SIZE && normal <= MAX_TOOLBAR_TITLE_SIZE
				&& compact >= MIN_TOOLBAR_TITLE_SIZE && compact <= normal
				&& minimum >= MIN_TOOLBAR_TITLE_SIZE && minimum <= normal && step >= 1f && step <= 10f)) {
			throw new IllegalArgumentException("Invalid toolbar title sizes");
		}
		PREFERENCES.edit().put(KEY_TOOLBAR_TITLE_SIZE, normal)
				.put(KEY_TOOLBAR_COMPACT_TITLE_SIZE, compact).put(KEY_TOOLBAR_ADAPTIVE_TITLE, adaptive)
				.put(KEY_TOOLBAR_MIN_TITLE_SIZE, minimum).put(KEY_TOOLBAR_TITLE_SIZE_STEP, step).close();
	}

	public static void resetToolbarTitleSizes() {
		PREFERENCES.edit().remove(KEY_TOOLBAR_TITLE_SIZE).remove(KEY_TOOLBAR_COMPACT_TITLE_SIZE)
				.remove(KEY_TOOLBAR_ADAPTIVE_TITLE).remove(KEY_TOOLBAR_MIN_TITLE_SIZE)
				.remove(KEY_TOOLBAR_TITLE_SIZE_STEP).remove(KEY_TOOLBAR_TITLE_HYPHENATION).close();
	}

	public static final boolean DEFAULT_SWIPE_REPLY = true;
	public static final boolean DEFAULT_SWIPE_REPLY_IN_REPLIES = true;
	public static final String KEY_COLLAPSE_LONG_OPEN_THREADS = "collapse_long_open_threads";
	public static final boolean DEFAULT_COLLAPSE_LONG_OPEN_THREADS = true;
	public static final String KEY_COMBINED_FEEDS_ENABLED = "combined_feeds_enabled";
	public static final boolean DEFAULT_COMBINED_FEEDS_ENABLED = true;
	public static final String KEY_REDDIT_WEB_READER_ENABLED = "reddit_web_reader_enabled";
	public static final boolean DEFAULT_REDDIT_WEB_READER_ENABLED = false;
	public static final String KEY_REDDIT_WEB_READER_STYLE = "reddit_web_reader_style";
	public static final boolean DEFAULT_REDDIT_WEB_READER_STYLE = false;
	public static final String KEY_REDDIT_BOARD_STYLE = "reddit_board_style";
	public static final boolean DEFAULT_REDDIT_BOARD_STYLE = false;
	private static final String KEY_REDDIT_SIGNED_IN = "reddit_signed_in";
	public static final String KEY_WALLPAPER_ENABLED = "wallpaper_enabled";
	public static final boolean DEFAULT_WALLPAPER_ENABLED = false;
	public static final String KEY_WALLPAPER_ID = "wallpaper_id";
	public static final String KEY_WALLPAPER_TITLE = "wallpaper_title";
	public static final String KEY_WALLPAPER_DIM_AMOUNT = "wallpaper_dim_amount";
	public static final int DEFAULT_WALLPAPER_DIM_AMOUNT = 35;
	public static final String KEY_WALLPAPER_CARD_OPACITY = "wallpaper_card_opacity";
	public static final int DEFAULT_WALLPAPER_CARD_OPACITY = 88;
	public static final String KEY_LOCAL_TRANSLATION = "local_translation";
	public static final boolean DEFAULT_LOCAL_TRANSLATION = false;
	public static final String KEY_PERSISTENT_TRANSLATION_CACHE = "experimental_translation_cache";
	public static final boolean DEFAULT_PERSISTENT_TRANSLATION_CACHE = false;
	public static final String KEY_THREAD_FAB_MENU = "thread_fab_menu";
	public static final boolean DEFAULT_THREAD_FAB_MENU = false;
	public static final String KEY_THREAD_FAB_CUSTOM_ORDER = "thread_fab_custom_order";
	private static final String KEY_THREAD_FAB_ORDER = "thread_fab_order";
	public static final String KEY_THREAD_FAB_CLICK = "thread_fab_click";
	public static final String KEY_THREAD_FAB_HOLD = "thread_fab_hold";
	public static final String KEY_THREAD_FAB_REFRESH_LONG_PRESS = "thread_fab_refresh_long_press";
	public static final ThreadFabRefreshLongPress DEFAULT_THREAD_FAB_REFRESH_LONG_PRESS =
			ThreadFabRefreshLongPress.RELOAD;

	public enum ThreadFabRefreshLongPress {
		RELOAD("reload", R.id.menu_reload, R.string.thread_fab_reload),
		ERASE("erase", R.id.menu_erase, R.string.erase),
		CLEAR_OLD("clear_old", R.id.menu_clear_old, R.string.clear_old),
		CLEAR_DELETED("clear_deleted", R.id.menu_clear_deleted, R.string.clear_deleted);

		public final String value;
		public final int menuId;
		public final int titleResId;

		ThreadFabRefreshLongPress(String value, int menuId, int titleResId) {
			this.value = value;
			this.menuId = menuId;
			this.titleResId = titleResId;
		}
	}

	public static ThreadFabRefreshLongPress getThreadFabRefreshLongPress() {
		return getEnumValue(KEY_THREAD_FAB_REFRESH_LONG_PRESS, ThreadFabRefreshLongPress.values(),
				DEFAULT_THREAD_FAB_REFRESH_LONG_PRESS, option -> option.value);
	}

	public enum ThreadFabAction {
		REPLY("reply", R.string.reply, true),
		REFRESH("refresh", R.string.thread_fab_refresh, true),
		FAVORITE("favorite", R.string.favorites, true),
		ARCHIVE("archive", R.string.thread_fab_save, true),
		GALLERY("gallery", R.string.gallery, false);

		public final String key;
		public final int titleResId;
		public final boolean enabledByDefault;

		ThreadFabAction(String key, int titleResId, boolean enabledByDefault) {
			this.key = "thread_fab_action_" + key;
			this.titleResId = titleResId;
			this.enabledByDefault = enabledByDefault;
		}
	}

	public enum ThreadFabPressAction {
		AUTO("auto", R.string.thread_fab_press_auto, null),
		MENU("menu", R.string.thread_fab_open_menu, null),
		NONE("none", R.string.thread_fab_press_none, null),
		REPLY(ThreadFabAction.REPLY),
		REFRESH(ThreadFabAction.REFRESH),
		FAVORITE(ThreadFabAction.FAVORITE),
		ARCHIVE(ThreadFabAction.ARCHIVE),
		GALLERY(ThreadFabAction.GALLERY);

		public final String value;
		public final int titleResId;
		public final ThreadFabAction action;

		ThreadFabPressAction(ThreadFabAction action) {
			this(action.key, action.titleResId, action);
		}

		ThreadFabPressAction(String value, int titleResId, ThreadFabAction action) {
			this.value = value;
			this.titleResId = titleResId;
			this.action = action;
		}
	}

	public static ThreadFabPressAction getThreadFabPressAction(boolean longPress) {
		ThreadFabPressAction option = getEnumValue(longPress ? KEY_THREAD_FAB_HOLD : KEY_THREAD_FAB_CLICK,
				ThreadFabPressAction.values(), ThreadFabPressAction.AUTO, action -> action.value);
		return !longPress && option == ThreadFabPressAction.NONE ? ThreadFabPressAction.AUTO : option;
	}

	public static boolean isThreadFabMenuEnabled() {
		return PREFERENCES.getBoolean(KEY_THREAD_FAB_MENU, DEFAULT_THREAD_FAB_MENU);
	}

	public static boolean isThreadFabCustomOrderEnabled() {
		return PREFERENCES.getBoolean(KEY_THREAD_FAB_CUSTOM_ORDER, PREFERENCES.contains(KEY_THREAD_FAB_ORDER));
	}

	public static List<ThreadFabAction> getThreadFabActionOrder() {
		ThreadFabAction[] actions = ThreadFabAction.values();
		if (!isThreadFabCustomOrderEnabled()) return new ArrayList<>(Arrays.asList(actions));
		ArrayList<ThreadFabAction> order = new ArrayList<>(actions.length);
		for (String key : PREFERENCES.getString(KEY_THREAD_FAB_ORDER, "").split(",")) {
			for (ThreadFabAction action : actions) {
				if (action.key.equals(key) && !order.contains(action)) order.add(action);
			}
		}
		for (ThreadFabAction action : actions) {
			if (!order.contains(action)) order.add(action);
		}
		return order;
	}

	public static List<ThreadFabAction> getEnabledThreadFabActions() {
		List<ThreadFabAction> actions = getThreadFabActionOrder();
		actions.removeIf(action -> !PREFERENCES.getBoolean(action.key, action.enabledByDefault));
		return actions;
	}

	public static void setThreadFabActionOrder(List<ThreadFabAction> order) {
		ArrayList<String> keys = new ArrayList<>(order.size());
		for (ThreadFabAction action : order) keys.add(action.key);
		PREFERENCES.editAsync().put(KEY_THREAD_FAB_ORDER, String.join(",", keys)).close();
	}

	public static final String KEY_OUTBOX_JOURNAL = "experimental_outbox_journal";
	public static final boolean DEFAULT_OUTBOX_JOURNAL = false;
	public static final String KEY_DISCUSSION_CONTEXT = "experimental_discussion_context";
	public static final boolean DEFAULT_DISCUSSION_CONTEXT = false;
	public static final String KEY_NEW_INTERFACE_MOTION = "experimental_new_interface_motion";
	public static final boolean DEFAULT_NEW_INTERFACE_MOTION = true;
	public static final String KEY_NEW_POSTING_FORM = "experimental_new_posting_form";
	public static final boolean DEFAULT_NEW_POSTING_FORM = true;
	public static final String KEY_NEW_VIDEO_PLAYER = "experimental_new_video_player";
	// Preserve the modern player for users who already enabled the new interface.
	public static final boolean DEFAULT_NEW_VIDEO_PLAYER = true;
	public static final String KEY_UPDATE_VIDEO_THUMBNAILS = "experimental_update_video_thumbnails";
	public static final boolean DEFAULT_UPDATE_VIDEO_THUMBNAILS = true;
	private static final String KEY_STABLE_MEDIA_DEFAULTS_MIGRATED = "stable_media_defaults_v1_migrated";
	static {
		if (PREFERENCES != null && MainApplication.getInstance().isMainProcess()) {
			migrateStableMediaDefaults(PREFERENCES);
		}
	}
	static void migrateStableMediaDefaults(SharedPreferences preferences) {
		if (!preferences.getBoolean(KEY_STABLE_MEDIA_DEFAULTS_MIGRATED, false)) {
			// One upgrade-wide opt-in, including old explicit false values. Later choices remain intact.
			try (SharedPreferences.Editor editor = preferences.edit()) {
				editor.put(KEY_UPDATE_VIDEO_THUMBNAILS, true);
				editor.put(KEY_STABLE_MEDIA_DEFAULTS_MIGRATED, true);
			}
		}
	}
	public static boolean isUpdateVideoThumbnails() {
		return PREFERENCES.getBoolean(KEY_UPDATE_VIDEO_THUMBNAILS, DEFAULT_UPDATE_VIDEO_THUMBNAILS);
	}
	public enum ThreadToolbarAction {
		AUTOMATIC("automatic", R.string.thread_toolbar_automatic),
		BACK("back", R.string.thread_toolbar_back),
		THREAD_LIST("thread_list", R.string.thread_toolbar_list),
		HIDDEN("hidden", R.string.thread_toolbar_hidden);

		private static final EnumValueProvider<ThreadToolbarAction> VALUE_PROVIDER = o -> o.value;
		public final String value;
		public final int titleResId;

		ThreadToolbarAction(String value, int titleResId) {
			this.value = value;
			this.titleResId = titleResId;
		}

		public ThreadToolbarAction resolve(boolean predictiveBackEnabled) {
			if (this == AUTOMATIC) return predictiveBackEnabled ? HIDDEN : BACK;
			return this;
		}
	}

	public static final String KEY_THREAD_TOOLBAR_ACTION = "experimental_thread_toolbar_action";
	public static final ThreadToolbarAction DEFAULT_THREAD_TOOLBAR_ACTION = ThreadToolbarAction.AUTOMATIC;

	public static ThreadToolbarAction getThreadToolbarAction() {
		return getEnumValue(KEY_THREAD_TOOLBAR_ACTION, ThreadToolbarAction.values(),
				DEFAULT_THREAD_TOOLBAR_ACTION, ThreadToolbarAction.VALUE_PROVIDER);
	}

	public static ThreadToolbarAction getEffectiveThreadToolbarAction() {
		return getThreadToolbarAction().resolve(SystemNavigationMode.isPredictiveBackEnabled());
	}

	public static final String KEY_PIP_DIAGNOSTIC_MODE = "experimental_pip_diagnostic_mode";
	public static final String DEFAULT_PIP_DIAGNOSTIC_MODE = "normal";
	public static final String KEY_TRANSLATION_NATIVE_LANGUAGE = "translation_native_language";
	public static final String DEFAULT_TRANSLATION_NATIVE_LANGUAGE = "ru";
	public static final String KEY_TRANSLATION_AUTO = "translation_auto";
	public static final boolean DEFAULT_TRANSLATION_AUTO = true;
	public static final String KEY_TRANSLATION_ENGINE = "translation_engine";
	public static final String DEFAULT_TRANSLATION_ENGINE = "mozilla";
	public static final String KEY_VIDEO_AUDIO_BOOST = "video_audio_boost";
	public static final boolean DEFAULT_VIDEO_AUDIO_BOOST = false;
	public static final String KEY_VIDEO_ZOOM_GESTURES = "video_zoom_gestures";
	public static final boolean DEFAULT_VIDEO_ZOOM_GESTURES = true;
	public static final String KEY_VIDEO_AUDIO_BOOST_DB = "video_audio_boost_db";
	public static final int DEFAULT_VIDEO_AUDIO_BOOST_DB = 6;
	public static final int MIN_VIDEO_AUDIO_BOOST_DB = 3;
	public static final int MAX_VIDEO_AUDIO_BOOST_DB = 12;

	public static boolean isHardwareVideoAcceleration() {
		return PREFERENCES.getBoolean(KEY_HARDWARE_VIDEO_ACCELERATION, DEFAULT_HARDWARE_VIDEO_ACCELERATION);
	}

	public static boolean isImageEditorEnabled() {
		return PREFERENCES.getBoolean(KEY_IMAGE_EDITOR, DEFAULT_IMAGE_EDITOR);
	}

	public static boolean isNewInterfaceMotionEnabled() {
		return BuildConfig.ENABLE_EXPERIMENTAL_INTERFACE_MOTION &&
				PREFERENCES.getBoolean(KEY_NEW_INTERFACE_MOTION, DEFAULT_NEW_INTERFACE_MOTION);
	}

	public static boolean isNewPostingFormEnabled() {
		return isNewInterfaceMotionEnabled()
				&& PREFERENCES.getBoolean(KEY_NEW_POSTING_FORM, DEFAULT_NEW_POSTING_FORM);
	}

	public static boolean isNewVideoPlayerEnabled() {
		return isNewInterfaceMotionEnabled()
				&& PREFERENCES.getBoolean(KEY_NEW_VIDEO_PLAYER, DEFAULT_NEW_VIDEO_PLAYER);
	}

	public static final String KEY_VIDEO_PANEL_STYLE = "video_panel_style_v1";

	public static VideoPanelStyle getVideoPanelStyle() {
		return VideoPanelStyle.decode(PREFERENCES.getString(KEY_VIDEO_PANEL_STYLE, null));
	}

	public static void setVideoPanelStyle(VideoPanelStyle style) {
		PREFERENCES.edit().put(KEY_VIDEO_PANEL_STYLE, style.id).close();
	}

	/** Explicitly choosing Wide enables just the player controls, without writing any Material switches. */
	public static boolean usesVideoPanelControls() {
		return isNewVideoPlayerEnabled() || getVideoPanelStyle() == VideoPanelStyle.WIDE;
	}

	public static final String KEY_VIDEO_BUTTONS_LAYOUT = "video_buttons_layout_v1";
	public static final String KEY_PLAYER_PREVIEW_SPEED_TYPOGRAPHY = "experimental_player_preview_speed_typography";
	public static final boolean DEFAULT_PLAYER_PREVIEW_SPEED_TYPOGRAPHY = false;

	public static boolean isPlayerPreviewSpeedTypographyEnabled() {
		return PREFERENCES.getBoolean(KEY_PLAYER_PREVIEW_SPEED_TYPOGRAPHY, DEFAULT_PLAYER_PREVIEW_SPEED_TYPOGRAPHY);
	}

	public static PlayerButtonsLayout getVideoButtonsLayout() {
		return PlayerButtonsLayout.decode(PREFERENCES.getString(KEY_VIDEO_BUTTONS_LAYOUT, null));
	}

	public static void setVideoButtonsLayout(PlayerButtonsLayout layout) {
		PREFERENCES.edit().put(KEY_VIDEO_BUTTONS_LAYOUT, layout.encode()).close();
	}

	public static String getPipDiagnosticMode() {
		// Retired diagnostic trials must not survive an upgrade or backup restore.
		return DEFAULT_PIP_DIAGNOSTIC_MODE;
	}

	public static boolean isDefaultAttachmentUniqueHash() {
		return PREFERENCES.getBoolean(KEY_DEFAULT_ATTACHMENT_UNIQUE_HASH, DEFAULT_ATTACHMENT_UNIQUE_HASH);
	}

	public static boolean isDefaultAttachmentReencoding() {
		return PREFERENCES.getBoolean(KEY_DEFAULT_ATTACHMENT_REENCODING, DEFAULT_ATTACHMENT_REENCODING);
	}

	public static boolean isDefaultAttachmentRemoveFileName() {
		return PREFERENCES.getBoolean(KEY_DEFAULT_ATTACHMENT_REMOVE_FILE_NAME,
				DEFAULT_ATTACHMENT_REMOVE_FILE_NAME);
	}

	public static boolean isDefaultAttachmentRemoveMetadata() {
		return PREFERENCES.getBoolean(KEY_DEFAULT_ATTACHMENT_REMOVE_METADATA,
				DEFAULT_ATTACHMENT_REMOVE_METADATA);
	}

	public static boolean isOpenConfiguredAttachmentFolderEnabled() {
		return PREFERENCES.getBoolean(KEY_OPEN_CONFIGURED_ATTACHMENT_FOLDER,
				DEFAULT_OPEN_CONFIGURED_ATTACHMENT_FOLDER);
	}

	public static boolean isWindowedThreadLoadingEnabled() {
		// Retired experiment: ignore old saved opt-ins, including restored backups.
		return false;
	}

	public static boolean isSwipeReplyEnabled() {
		return PREFERENCES.getBoolean(KEY_SWIPE_REPLY, DEFAULT_SWIPE_REPLY);
	}

	public static boolean isSwipeReplyInRepliesEnabled() {
		return PREFERENCES.getBoolean(KEY_SWIPE_REPLY_IN_REPLIES, DEFAULT_SWIPE_REPLY_IN_REPLIES);
	}

	public static boolean isCollapseLongOpenThreadsEnabled() {
		return PREFERENCES.getBoolean(KEY_COLLAPSE_LONG_OPEN_THREADS,
				DEFAULT_COLLAPSE_LONG_OPEN_THREADS);
	}

	public static boolean isCombinedFeedsEnabled() {
		return PREFERENCES.getBoolean(KEY_COMBINED_FEEDS_ENABLED, DEFAULT_COMBINED_FEEDS_ENABLED);
	}

	public static boolean isRedditWebReaderEnabled() {
		return PREFERENCES.getBoolean(KEY_REDDIT_WEB_READER_ENABLED, DEFAULT_REDDIT_WEB_READER_ENABLED);
	}

	public static boolean isRedditWebReaderStyleEnabled() {
		return PREFERENCES.getBoolean(KEY_REDDIT_WEB_READER_STYLE, DEFAULT_REDDIT_WEB_READER_STYLE);
	}

	public static boolean isRedditBoardStyleEnabled() {
		return PREFERENCES.getBoolean(KEY_REDDIT_BOARD_STYLE, DEFAULT_REDDIT_BOARD_STYLE);
	}

	public static boolean isRedditSignedIn() {
		return PREFERENCES.getBoolean(KEY_REDDIT_SIGNED_IN, false);
	}

	public static void setRedditSignedIn(boolean signedIn) {
		if (isRedditSignedIn() != signedIn) {
			PREFERENCES.edit().put(KEY_REDDIT_SIGNED_IN, signedIn).close();
		}
	}

	public static boolean isWallpaperEnabled() {
		return PREFERENCES.getBoolean(KEY_WALLPAPER_ENABLED, DEFAULT_WALLPAPER_ENABLED);
	}

	public static String getWallpaperId() {
		return PREFERENCES.getString(KEY_WALLPAPER_ID, null);
	}

	public static String getWallpaperTitle() {
		return PREFERENCES.getString(KEY_WALLPAPER_TITLE, null);
	}

	public static int getWallpaperDimAmount() {
		return clamp(PREFERENCES.getInt(KEY_WALLPAPER_DIM_AMOUNT, DEFAULT_WALLPAPER_DIM_AMOUNT), 0, 80);
	}

	public static int getWallpaperCardOpacity() {
		return clamp(PREFERENCES.getInt(KEY_WALLPAPER_CARD_OPACITY, DEFAULT_WALLPAPER_CARD_OPACITY), 50, 100);
	}

	public static boolean isLocalTranslationEnabled() {
		return BuildConfig.ENABLE_LOCAL_TRANSLATION &&
				PREFERENCES.getBoolean(KEY_LOCAL_TRANSLATION, DEFAULT_LOCAL_TRANSLATION);
	}

	public static boolean isPersistentTranslationCacheEnabled() {
		return BuildConfig.ENABLE_LOCAL_TRANSLATION && PREFERENCES.getBoolean(
				KEY_PERSISTENT_TRANSLATION_CACHE, DEFAULT_PERSISTENT_TRANSLATION_CACHE);
	}

	public static boolean isOutboxJournalEnabled() {
		// Retired experiment: ignore old saved opt-ins, including restored backups.
		return false;
	}

	public static boolean isDiscussionContextEnabled() {
		// Retired experiment: ignore old saved opt-ins, including restored backups.
		return false;
	}

	public static String getTranslationNativeLanguage() {
		String language = PREFERENCES.getString(KEY_TRANSLATION_NATIVE_LANGUAGE,
				DEFAULT_TRANSLATION_NATIVE_LANGUAGE);
		return "en".equals(language) ? "en" : "ru";
	}

	public static boolean isTranslationAutoEnabled() {
		return PREFERENCES.getBoolean(KEY_TRANSLATION_AUTO, DEFAULT_TRANSLATION_AUTO);
	}

	public static TranslationEngine getTranslationEngine() {
		TranslationEngine engine = TranslationEngine.fromValue(PREFERENCES.getString(KEY_TRANSLATION_ENGINE,
				DEFAULT_TRANSLATION_ENGINE));
		return engine.isAvailable() ? engine : TranslationEngine.MOZILLA;
	}

	public static boolean isVideoAudioBoost() {
		return PREFERENCES.getBoolean(KEY_VIDEO_AUDIO_BOOST, DEFAULT_VIDEO_AUDIO_BOOST);
	}

	public static boolean isVideoZoomGesturesEnabled() {
		return PREFERENCES.getBoolean(KEY_VIDEO_ZOOM_GESTURES, DEFAULT_VIDEO_ZOOM_GESTURES);
	}

	public static int getVideoAudioBoostDb() {
		return clamp(PREFERENCES.getInt(KEY_VIDEO_AUDIO_BOOST_DB, DEFAULT_VIDEO_AUDIO_BOOST_DB),
				MIN_VIDEO_AUDIO_BOOST_DB, MAX_VIDEO_AUDIO_BOOST_DB);
	}

	public static final String KEY_USER_AGENT_REFERENCE = "user_agent_reference";

	public static String getUserAgentReference() {
		return PREFERENCES.getString(KEY_USER_AGENT_REFERENCE, null);
	}

	public static void setUserAgentReference(String userAgentReference) {
		PREFERENCES.edit().put(KEY_USER_AGENT_REFERENCE, userAgentReference).close();
	}

	public static final ChanKey KEY_USER_AUTHORIZATION = new ChanKey("user_authorization");

	public static List<String> getUserAuthorizationData(Chan chan) {
		ChanConfiguration.Authorization authorization = chan.configuration.safe().obtainUserAuthorization();
		if (authorization != null && authorization.fieldsCount > 0) {
			String value = PREFERENCES.getString(KEY_USER_AUTHORIZATION.bind(chan.name), null);
			return unpackOrCastMultipleValues(value, authorization.fieldsCount);
		} else {
			return null;
		}
	}

	public static boolean isVerifyCertificate() {
		// Certificate and hostname verification is mandatory. The former opt-out
		// exposed all HTTPS traffic to active interception.
		return true;
	}

	public enum VideoCompletionMode {
		NOTHING("nothing", R.string.do_nothing),
		LOOP("loop", R.string.play_again);

		private static final EnumValueProvider<VideoCompletionMode> VALUE_PROVIDER = o -> o.value;

		public final String value;
		public final int titleResId;

		VideoCompletionMode(String value, int titleResId) {
			this.value = value;
			this.titleResId = titleResId;
		}
	}

	public static final String KEY_VIDEO_COMPLETION = "video_completion";
	public static final VideoCompletionMode DEFAULT_VIDEO_COMPLETION = VideoCompletionMode.NOTHING;

	public static VideoCompletionMode getVideoCompletionMode() {
		return getEnumValue(KEY_VIDEO_COMPLETION, VideoCompletionMode.values(),
				DEFAULT_VIDEO_COMPLETION, VideoCompletionMode.VALUE_PROVIDER);
	}

	public static final String KEY_VIDEO_PLAY_AFTER_SCROLL = "video_play_after_scroll";
	public static final boolean DEFAULT_VIDEO_PLAY_AFTER_SCROLL = false;

	public static boolean isVideoPlayAfterScroll() {
		return PREFERENCES.getBoolean(KEY_VIDEO_PLAY_AFTER_SCROLL, DEFAULT_VIDEO_PLAY_AFTER_SCROLL);
	}

	public static final String KEY_VIDEO_SEEK_ANY_FRAME = "video_seek_any_frame";
	public static final boolean DEFAULT_VIDEO_SEEK_ANY_FRAME = false;

	public static boolean isVideoSeekAnyFrame() {
		return PREFERENCES.getBoolean(KEY_VIDEO_SEEK_ANY_FRAME, DEFAULT_VIDEO_SEEK_ANY_FRAME);
	}

	public static final String KEY_VIDEO_VOLUME_GESTURE = "video_volume_gesture";
	public static final boolean DEFAULT_VIDEO_VOLUME_GESTURE = true;
	private static final String LEGACY_KEY_VIDEO_LOCAL_VOLUME = "video_local_volume";

	public enum VideoVolumeGestureTarget {
		VIDEO("video", R.string.video_volume_gesture_target_video,
				R.string.video_volume_gesture_target_video__summary),
		SYSTEM("system", R.string.video_volume_gesture_target_system,
				R.string.video_volume_gesture_target_system__summary);

		private static final EnumValueProvider<VideoVolumeGestureTarget> VALUE_PROVIDER = o -> o.value;

		public final String value;
		public final int titleResId;
		public final int summaryResId;

		VideoVolumeGestureTarget(String value, int titleResId, int summaryResId) {
			this.value = value;
			this.titleResId = titleResId;
			this.summaryResId = summaryResId;
		}
	}

	public static final String KEY_VIDEO_VOLUME_GESTURE_TARGET = "video_volume_gesture_target";
	public static final VideoVolumeGestureTarget DEFAULT_VIDEO_VOLUME_GESTURE_TARGET =
			VideoVolumeGestureTarget.VIDEO;
	public static final String KEY_VIDEO_VOLUME_GESTURE_SENSITIVITY = "video_volume_gesture_sensitivity";
	public static final int DEFAULT_VIDEO_VOLUME_GESTURE_SENSITIVITY = 300;
	public static final int MIN_VIDEO_VOLUME_GESTURE_SENSITIVITY = 50;
	public static final int MAX_VIDEO_VOLUME_GESTURE_SENSITIVITY = 600;
	private static final String KEY_VIDEO_LOCAL_VOLUME_LEVEL = "video_local_volume_level";
	public static final int DEFAULT_VIDEO_LOCAL_VOLUME_LEVEL = 100;
	public static final String KEY_VIDEO_VOLUME_GESTURE_PORTRAIT_WIDTH = "video_volume_gesture_portrait_width";
	public static final String KEY_VIDEO_VOLUME_GESTURE_PORTRAIT_TOP = "video_volume_gesture_portrait_top";
	public static final String KEY_VIDEO_VOLUME_GESTURE_PORTRAIT_BOTTOM = "video_volume_gesture_portrait_bottom";
	public static final String KEY_VIDEO_VOLUME_GESTURE_LANDSCAPE_WIDTH = "video_volume_gesture_landscape_width";
	public static final String KEY_VIDEO_VOLUME_GESTURE_LANDSCAPE_TOP = "video_volume_gesture_landscape_top";
	public static final String KEY_VIDEO_VOLUME_GESTURE_LANDSCAPE_BOTTOM = "video_volume_gesture_landscape_bottom";
	public static final int DEFAULT_VIDEO_VOLUME_GESTURE_PORTRAIT_WIDTH = 30;
	public static final int DEFAULT_VIDEO_VOLUME_GESTURE_PORTRAIT_TOP = 0;
	public static final int DEFAULT_VIDEO_VOLUME_GESTURE_PORTRAIT_BOTTOM = 0;
	public static final int DEFAULT_VIDEO_VOLUME_GESTURE_LANDSCAPE_WIDTH = 30;
	public static final int DEFAULT_VIDEO_VOLUME_GESTURE_LANDSCAPE_TOP = 40;
	public static final int DEFAULT_VIDEO_VOLUME_GESTURE_LANDSCAPE_BOTTOM = 0;
	public static final int MIN_VIDEO_VOLUME_GESTURE_WIDTH = 10;
	public static final int MAX_VIDEO_VOLUME_GESTURE_WIDTH = 50;
	public static final int MAX_VIDEO_VOLUME_GESTURE_INSET = 70;
	public static final int MIN_VIDEO_VOLUME_GESTURE_HEIGHT = 20;

	public static boolean isVideoVolumeGesture() {
		return PREFERENCES.getBoolean(KEY_VIDEO_VOLUME_GESTURE, DEFAULT_VIDEO_VOLUME_GESTURE);
	}

	public static VideoVolumeGestureTarget getVideoVolumeGestureTarget() {
		if (!PREFERENCES.contains(KEY_VIDEO_VOLUME_GESTURE_TARGET)
				&& PREFERENCES.contains(LEGACY_KEY_VIDEO_LOCAL_VOLUME)) {
			return PREFERENCES.getBoolean(LEGACY_KEY_VIDEO_LOCAL_VOLUME, true)
					? VideoVolumeGestureTarget.VIDEO : VideoVolumeGestureTarget.SYSTEM;
		}
		return getEnumValue(KEY_VIDEO_VOLUME_GESTURE_TARGET, VideoVolumeGestureTarget.values(),
				DEFAULT_VIDEO_VOLUME_GESTURE_TARGET, VideoVolumeGestureTarget.VALUE_PROVIDER);
	}

	public static boolean isVideoLocalVolume() {
		return getVideoVolumeGestureTarget() == VideoVolumeGestureTarget.VIDEO;
	}

	public static int getVideoVolumeGestureSensitivity() {
		return clamp(PREFERENCES.getInt(KEY_VIDEO_VOLUME_GESTURE_SENSITIVITY,
				DEFAULT_VIDEO_VOLUME_GESTURE_SENSITIVITY), MIN_VIDEO_VOLUME_GESTURE_SENSITIVITY,
				MAX_VIDEO_VOLUME_GESTURE_SENSITIVITY);
	}

	public static int getVideoLocalVolume() {
		return clamp(PREFERENCES.getInt(KEY_VIDEO_LOCAL_VOLUME_LEVEL,
				DEFAULT_VIDEO_LOCAL_VOLUME_LEVEL), 0, 100);
	}

	public static void setVideoLocalVolume(int volume) {
		PREFERENCES.edit().put(KEY_VIDEO_LOCAL_VOLUME_LEVEL, clamp(volume, 0, 100)).close();
	}

	public static int getVideoVolumeGestureWidth(boolean landscape) {
		return clamp(PREFERENCES.getInt(landscape ? KEY_VIDEO_VOLUME_GESTURE_LANDSCAPE_WIDTH
				: KEY_VIDEO_VOLUME_GESTURE_PORTRAIT_WIDTH, landscape
				? DEFAULT_VIDEO_VOLUME_GESTURE_LANDSCAPE_WIDTH
				: DEFAULT_VIDEO_VOLUME_GESTURE_PORTRAIT_WIDTH),
				MIN_VIDEO_VOLUME_GESTURE_WIDTH, MAX_VIDEO_VOLUME_GESTURE_WIDTH);
	}

	public static int[] getVideoVolumeGestureInsets(boolean landscape) {
		int top = clamp(PREFERENCES.getInt(landscape ? KEY_VIDEO_VOLUME_GESTURE_LANDSCAPE_TOP
				: KEY_VIDEO_VOLUME_GESTURE_PORTRAIT_TOP, landscape
				? DEFAULT_VIDEO_VOLUME_GESTURE_LANDSCAPE_TOP
				: DEFAULT_VIDEO_VOLUME_GESTURE_PORTRAIT_TOP), 0, MAX_VIDEO_VOLUME_GESTURE_INSET);
		int bottom = clamp(PREFERENCES.getInt(landscape ? KEY_VIDEO_VOLUME_GESTURE_LANDSCAPE_BOTTOM
				: KEY_VIDEO_VOLUME_GESTURE_PORTRAIT_BOTTOM, landscape
				? DEFAULT_VIDEO_VOLUME_GESTURE_LANDSCAPE_BOTTOM
				: DEFAULT_VIDEO_VOLUME_GESTURE_PORTRAIT_BOTTOM), 0, MAX_VIDEO_VOLUME_GESTURE_INSET);
		int maximumInsets = 100 - MIN_VIDEO_VOLUME_GESTURE_HEIGHT;
		if (top + bottom > maximumInsets) {
			bottom = maximumInsets - top;
			if (bottom < 0) {
				bottom = 0;
				top = maximumInsets;
			}
		}
		return new int[] {top, bottom};
	}

	public static void setVideoVolumeGestureArea(boolean landscape, int width, int top, int bottom) {
		width = clamp(width, MIN_VIDEO_VOLUME_GESTURE_WIDTH, MAX_VIDEO_VOLUME_GESTURE_WIDTH);
		top = clamp(top, 0, MAX_VIDEO_VOLUME_GESTURE_INSET);
		bottom = clamp(bottom, 0, MAX_VIDEO_VOLUME_GESTURE_INSET);
		bottom = Math.min(bottom, 100 - MIN_VIDEO_VOLUME_GESTURE_HEIGHT - top);
		try (SharedPreferences.Editor editor = PREFERENCES.edit()) {
			editor.put(landscape ? KEY_VIDEO_VOLUME_GESTURE_LANDSCAPE_WIDTH
					: KEY_VIDEO_VOLUME_GESTURE_PORTRAIT_WIDTH, width);
			editor.put(landscape ? KEY_VIDEO_VOLUME_GESTURE_LANDSCAPE_TOP
					: KEY_VIDEO_VOLUME_GESTURE_PORTRAIT_TOP, top);
			editor.put(landscape ? KEY_VIDEO_VOLUME_GESTURE_LANDSCAPE_BOTTOM
					: KEY_VIDEO_VOLUME_GESTURE_PORTRAIT_BOTTOM, bottom);
		}
	}

	private static int clamp(int value, int minimum, int maximum) {
		return Math.max(minimum, Math.min(maximum, value));
	}

	public static final String KEY_VIDEO_DOUBLE_TAP_SEEK = "video_double_tap_seek";
	public static final boolean DEFAULT_VIDEO_DOUBLE_TAP_SEEK = false;

	public static boolean isVideoDoubleTapSeek() {
		return PREFERENCES.getBoolean(KEY_VIDEO_DOUBLE_TAP_SEEK, DEFAULT_VIDEO_DOUBLE_TAP_SEEK);
	}

	public enum YouTubeOpenMode {
		EXTERNAL("external", R.string.youtube_open_mode_external),
		SLOOOP("slooop", R.string.youtube_open_mode_slooop);

		private static final EnumValueProvider<YouTubeOpenMode> VALUE_PROVIDER = o -> o.value;

		public final String value;
		public final int titleResId;

		YouTubeOpenMode(String value, int titleResId) {
			this.value = value;
			this.titleResId = titleResId;
		}
	}

	public static final String KEY_YOUTUBE_OPEN_MODE = "youtube_open_mode";
	public static final YouTubeOpenMode DEFAULT_YOUTUBE_OPEN_MODE = YouTubeOpenMode.EXTERNAL;

	public static YouTubeOpenMode getYouTubeOpenMode() {
		return getEnumValue(KEY_YOUTUBE_OPEN_MODE, YouTubeOpenMode.values(),
				DEFAULT_YOUTUBE_OPEN_MODE, YouTubeOpenMode.VALUE_PROVIDER);
	}

	public static final String KEY_VIDEO_PICTURE_IN_PICTURE = "video_picture_in_picture";
	public static final boolean DEFAULT_VIDEO_PICTURE_IN_PICTURE = true;

	public static boolean isVideoPictureInPicture() {
		return PREFERENCES.getBoolean(KEY_VIDEO_PICTURE_IN_PICTURE, DEFAULT_VIDEO_PICTURE_IN_PICTURE);
	}

	public static final String KEY_VIDEO_PICTURE_IN_PICTURE_AUTO = "video_picture_in_picture_auto";
	public static final boolean DEFAULT_VIDEO_PICTURE_IN_PICTURE_AUTO = true;

	public static boolean isVideoPictureInPictureAuto() {
		return PREFERENCES.getBoolean(KEY_VIDEO_PICTURE_IN_PICTURE_AUTO,
				DEFAULT_VIDEO_PICTURE_IN_PICTURE_AUTO);
	}

	public enum VideoScreenOffAction {
		PAUSE("pause", R.string.video_screen_off_action_pause,
				R.string.video_screen_off_action_pause__summary),
		CONTINUE("continue", R.string.video_screen_off_action_continue,
				R.string.video_screen_off_action_continue__summary);

		private static final EnumValueProvider<VideoScreenOffAction> VALUE_PROVIDER = o -> o.value;

		public final String value;
		public final int titleResId;
		public final int summaryResId;

		VideoScreenOffAction(String value, int titleResId, int summaryResId) {
			this.value = value;
			this.titleResId = titleResId;
			this.summaryResId = summaryResId;
		}
	}

	public static final String KEY_VIDEO_SCREEN_OFF_ACTION = "video_screen_off_action";
	public static final VideoScreenOffAction DEFAULT_VIDEO_SCREEN_OFF_ACTION = VideoScreenOffAction.PAUSE;

	public static VideoScreenOffAction getVideoScreenOffAction() {
		return getEnumValue(KEY_VIDEO_SCREEN_OFF_ACTION, VideoScreenOffAction.values(),
				DEFAULT_VIDEO_SCREEN_OFF_ACTION, VideoScreenOffAction.VALUE_PROVIDER);
	}

	public static final String KEY_VIDEO_DOUBLE_TAP_SEEK_INTERVAL = "video_double_tap_seek_interval";
	public static final String DEFAULT_VIDEO_DOUBLE_TAP_SEEK_INTERVAL = "5";

	public static int getVideoDoubleTapSeekInterval() {
		try {
			int value = Integer.parseInt(PREFERENCES.getString(KEY_VIDEO_DOUBLE_TAP_SEEK_INTERVAL,
					DEFAULT_VIDEO_DOUBLE_TAP_SEEK_INTERVAL));
			for (int allowed : new int[] {5, 10, 15, 30, 60}) {
				if (value == allowed) {
					return value;
				}
			}
		} catch (Exception e) {
			return Integer.parseInt(DEFAULT_VIDEO_DOUBLE_TAP_SEEK_INTERVAL);
		}
		return Integer.parseInt(DEFAULT_VIDEO_DOUBLE_TAP_SEEK_INTERVAL);
	}

	public static final String KEY_VIDEO_PLAYBACK_SPEED_CONTROL = "video_playback_speed_control";
	public static final boolean DEFAULT_VIDEO_PLAYBACK_SPEED_CONTROL = true;
	public static final String KEY_VIDEO_PLAYBACK_SPEED_PRESETS = "video_playback_speed_presets";
	private static final String DEFAULT_VIDEO_PLAYBACK_SPEED_PRESETS = "800,1000,1250,1500,2000,4000";
	private static final int[] DEFAULT_VIDEO_PLAYBACK_SPEED_PRESET_VALUES = {800, 1000, 1250, 1500, 2000, 4000};

	public static boolean isVideoPlaybackSpeedControl() {
		return PREFERENCES.getBoolean(KEY_VIDEO_PLAYBACK_SPEED_CONTROL, DEFAULT_VIDEO_PLAYBACK_SPEED_CONTROL);
	}

	public static Set<String> getExpandedBoardCategories(String chanName) {
		return new HashSet<>(PREFERENCES.getStringSet(KEY_EXPANDED_BOARD_CATEGORIES + chanName,
				Collections.emptySet()));
	}

	public static void setExpandedBoardCategories(String chanName, Set<String> categories) {
		PREFERENCES.edit().put(KEY_EXPANDED_BOARD_CATEGORIES + chanName, new HashSet<>(categories)).close();
	}

	public static synchronized List<String> getPikabuCustomCommunities() {
		ArrayList<String> communities = new ArrayList<>();
		String value = PREFERENCES.getString(KEY_PIKABU_CUSTOM_COMMUNITIES, null);
		if (!StringUtils.isEmpty(value)) {
			try {
				JSONArray array = new JSONArray(value);
				for (int i = 0; i < array.length(); i++) {
					String boardName = StringUtils.nullIfEmpty(array.optString(i, null));
					if (boardName != null && !communities.contains(boardName)) communities.add(boardName);
				}
			} catch (JSONException e) {
				// Ignore damaged optional navigation data.
			}
		}
		return communities;
	}

	public static synchronized boolean addPikabuCustomCommunity(String boardName) {
		ArrayList<String> communities = new ArrayList<>(getPikabuCustomCommunities());
		if (communities.contains(boardName)) return false;
		communities.add(boardName);
		setPikabuCustomCommunities(communities);
		return true;
	}

	public static synchronized boolean removePikabuCustomCommunity(String boardName) {
		ArrayList<String> communities = new ArrayList<>(getPikabuCustomCommunities());
		if (!communities.remove(boardName)) return false;
		setPikabuCustomCommunities(communities);
		return true;
	}

	private static void setPikabuCustomCommunities(List<String> communities) {
		JSONArray array = new JSONArray();
		for (String community : communities) array.put(community);
		PREFERENCES.edit().put(KEY_PIKABU_CUSTOM_COMMUNITIES,
				array.length() > 0 ? array.toString() : null).close();
	}

	public static boolean isPikabuCommunityCatalogCurrent() {
		return PREFERENCES.getInt(KEY_PIKABU_COMMUNITY_CATALOG_VERSION, 0)
				>= PIKABU_COMMUNITY_CATALOG_VERSION;
	}

	public static void setPikabuCommunityCatalogCurrent() {
		PREFERENCES.edit().put(KEY_PIKABU_COMMUNITY_CATALOG_VERSION,
				PIKABU_COMMUNITY_CATALOG_VERSION).close();
	}

	public static int[] getVideoPlaybackSpeedPresets() {
		String value = PREFERENCES.getString(KEY_VIDEO_PLAYBACK_SPEED_PRESETS,
				DEFAULT_VIDEO_PLAYBACK_SPEED_PRESETS);
		return PlaybackSpeed.parsePresets(value, DEFAULT_VIDEO_PLAYBACK_SPEED_PRESET_VALUES);
	}

	public static void setVideoPlaybackSpeedPresets(int[] presets) {
		String value = PlaybackSpeed.encodePresets(presets, DEFAULT_VIDEO_PLAYBACK_SPEED_PRESETS);
		PREFERENCES.edit().put(KEY_VIDEO_PLAYBACK_SPEED_PRESETS, value).close();
	}

	public static int[] getDefaultVideoPlaybackSpeedPresets() {
		return DEFAULT_VIDEO_PLAYBACK_SPEED_PRESET_VALUES.clone();
	}

	public static final String KEY_VIDEO_HOLD_SPEED_ENABLED = "video_hold_speed_enabled";
	public static final boolean DEFAULT_VIDEO_HOLD_SPEED_ENABLED = true;
	private static final String KEY_VIDEO_HOLD_SPEED = "video_hold_speed";
	public static final int DEFAULT_VIDEO_HOLD_SPEED = 2000;

	public static boolean isVideoHoldSpeedEnabled() {
		return PREFERENCES.getBoolean(KEY_VIDEO_HOLD_SPEED_ENABLED, DEFAULT_VIDEO_HOLD_SPEED_ENABLED);
	}

	public static int getVideoHoldSpeed() {
		int speed = PREFERENCES.getInt(KEY_VIDEO_HOLD_SPEED, DEFAULT_VIDEO_HOLD_SPEED);
		return PlaybackSpeed.normalizeCustom(PlaybackSpeed.clamp(speed));
	}

	public static void setVideoHoldSpeed(int speed) {
		PREFERENCES.edit().put(KEY_VIDEO_HOLD_SPEED, PlaybackSpeed.normalizeCustom(PlaybackSpeed.clamp(speed))).close();
	}

	public static final String KEY_VIDEO_CUSTOM_PLAYBACK_SPEED = "video_custom_playback_speed";
	public static final boolean DEFAULT_VIDEO_CUSTOM_PLAYBACK_SPEED = false;
	private static final String KEY_VIDEO_CUSTOM_PLAYBACK_SPEED_VALUE = "video_custom_playback_speed_value";
	public static final int DEFAULT_VIDEO_CUSTOM_PLAYBACK_SPEED_VALUE = 1000;

	public static boolean isVideoCustomPlaybackSpeed() {
		return PREFERENCES.getBoolean(KEY_VIDEO_CUSTOM_PLAYBACK_SPEED, DEFAULT_VIDEO_CUSTOM_PLAYBACK_SPEED);
	}

	public static int getVideoCustomPlaybackSpeedValue() {
		int value = PREFERENCES.getInt(KEY_VIDEO_CUSTOM_PLAYBACK_SPEED_VALUE,
				DEFAULT_VIDEO_CUSTOM_PLAYBACK_SPEED_VALUE);
		return PlaybackSpeed.clamp(value);
	}

	public static void setVideoCustomPlaybackSpeedValue(int playbackSpeed) {
		int value = PlaybackSpeed.normalizeCustom(playbackSpeed);
		PREFERENCES.edit().put(KEY_VIDEO_CUSTOM_PLAYBACK_SPEED_VALUE, value).close();
	}

	public static final String KEY_REMEMBER_LAST_VIDEO_POSITION = "remember_last_video_position";
	public static final boolean DEFAULT_REMEMBER_LAST_VIDEO_POSITION = true;
	private static final String KEY_SAVED_LAST_VIDEO_POSITION = "saved_last_video_position";

	public static boolean isRememberLastVideoPosition() {
		return PREFERENCES.getBoolean(KEY_REMEMBER_LAST_VIDEO_POSITION, DEFAULT_REMEMBER_LAST_VIDEO_POSITION);
	}

	public static String getSavedLastVideoPosition() {
		return PREFERENCES.getString(KEY_SAVED_LAST_VIDEO_POSITION, null);
	}

	public static void setSavedLastVideoPosition(String position) {
		if (!java.util.Objects.equals(position, getSavedLastVideoPosition())) {
			PREFERENCES.edit().put(KEY_SAVED_LAST_VIDEO_POSITION, position).close();
		}
	}

	public static final String KEY_REMEMBER_VIDEO_PLAYBACK_SPEED = "remember_video_playback_speed";
	public static final boolean DEFAULT_REMEMBER_VIDEO_PLAYBACK_SPEED = true;

	public static boolean isRememberVideoPlaybackSpeed() {
		return PREFERENCES.getBoolean(KEY_REMEMBER_VIDEO_PLAYBACK_SPEED, DEFAULT_REMEMBER_VIDEO_PLAYBACK_SPEED);
	}

	public static final String KEY_PERSIST_VIDEO_PLAYBACK_SPEED = "persist_video_playback_speed";
	public static final boolean DEFAULT_PERSIST_VIDEO_PLAYBACK_SPEED = false;
	private static final String KEY_SAVED_VIDEO_PLAYBACK_SPEED = "saved_video_playback_speed";
	public static final int DEFAULT_SAVED_VIDEO_PLAYBACK_SPEED = 1000;

	public static boolean isPersistVideoPlaybackSpeed() {
		return PREFERENCES.getBoolean(KEY_PERSIST_VIDEO_PLAYBACK_SPEED, DEFAULT_PERSIST_VIDEO_PLAYBACK_SPEED);
	}

	public static int getSavedVideoPlaybackSpeed() {
		return PREFERENCES.getInt(KEY_SAVED_VIDEO_PLAYBACK_SPEED, DEFAULT_SAVED_VIDEO_PLAYBACK_SPEED);
	}

	public static void setSavedVideoPlaybackSpeed(int playbackSpeed) {
		PREFERENCES.edit().put(KEY_SAVED_VIDEO_PLAYBACK_SPEED, playbackSpeed).close();
	}

	private static final String KEY_VIDEO_TIKTOK_MODE = "video_tiktok_mode";

	public static boolean isVideoTikTokMode() {
		return PREFERENCES.getBoolean(KEY_VIDEO_TIKTOK_MODE, false);
	}

	public static void setVideoTikTokMode(boolean enabled) {
		PREFERENCES.edit().put(KEY_VIDEO_TIKTOK_MODE, enabled).close();
	}

	private static final String KEY_VIDEO_TIKTOK_MODE_HINT_COUNT = "video_tiktok_mode_hint_count";
	public static final int TIKTOK_FILTER_ALL = 0;
	public static final int TIKTOK_FILTER_VIDEO = 1;
	public static final int TIKTOK_FILTER_IMAGE = 2;
	private static final String KEY_TIKTOK_MEDIA_FILTER = "tiktok_media_filter";

	public static int getTikTokMediaFilter() {
		int filter = PREFERENCES.getInt(KEY_TIKTOK_MEDIA_FILTER, TIKTOK_FILTER_VIDEO);
		return filter >= TIKTOK_FILTER_ALL && filter <= TIKTOK_FILTER_IMAGE ? filter : TIKTOK_FILTER_VIDEO;
	}

	public static void setTikTokMediaFilter(int filter) {
		if (filter >= TIKTOK_FILTER_ALL && filter <= TIKTOK_FILTER_IMAGE) {
			PREFERENCES.edit().put(KEY_TIKTOK_MEDIA_FILTER, filter).close();
		}
	}

	private static final int MAX_VIDEO_TIKTOK_MODE_HINT_COUNT = 3;
	private static final String KEY_TIKTOK_FILTER_HINT_COUNT = "tiktok_filter_hint_count";

	public static boolean consumeTikTokFilterHint() {
		int count = PREFERENCES.getInt(KEY_TIKTOK_FILTER_HINT_COUNT, 0);
		if (count >= 3) return false;
		PREFERENCES.edit().put(KEY_TIKTOK_FILTER_HINT_COUNT, count + 1).close();
		return true;
	}

	public static boolean shouldShowVideoTikTokModeHint() {
		return PREFERENCES.getInt(KEY_VIDEO_TIKTOK_MODE_HINT_COUNT, 0) < MAX_VIDEO_TIKTOK_MODE_HINT_COUNT;
	}

	public static void markVideoTikTokModeHintShown() {
		int count = PREFERENCES.getInt(KEY_VIDEO_TIKTOK_MODE_HINT_COUNT, 0);
		if (count < MAX_VIDEO_TIKTOK_MODE_HINT_COUNT) {
			PREFERENCES.edit().put(KEY_VIDEO_TIKTOK_MODE_HINT_COUNT, count + 1).close();
		}
	}

	public static final String KEY_ATTACHMENT_VIDEO_PREVIEW = "attachment_video_preview";
	public static final boolean DEFAULT_ATTACHMENT_VIDEO_PREVIEW = true;

	public static boolean isAttachmentVideoPreview() {
		return PREFERENCES.getBoolean(KEY_ATTACHMENT_VIDEO_PREVIEW, DEFAULT_ATTACHMENT_VIDEO_PREVIEW);
	}

	public static final String KEY_ADAPTIVE_WATCHER = "experimental_adaptive_watcher";
	public static final boolean DEFAULT_ADAPTIVE_WATCHER = false;

	public static boolean isAdaptiveWatcherEnabled() {
		return PREFERENCES.getBoolean(KEY_ADAPTIVE_WATCHER, DEFAULT_ADAPTIVE_WATCHER);
	}

	public static long getExplicitFavoriteWatcherInterval() {
		return PREFERENCES.contains(KEY_WATCHER_REFRESH_INTERVAL) ? getWatcherRefreshInterval() * 1000L : 0L;
	}

	public static final String KEY_WATCHER_REFRESH_INTERVAL = "watcher_refresh_interval";
	public static final int DISABLED_WATCHER_REFRESH_INTERVAL = 0;
	public static final int MIN_WATCHER_REFRESH_INTERVAL = 15;
	public static final int MAX_WATCHER_REFRESH_INTERVAL = 60;
	public static final int STEP_WATCHER_REFRESH_INTERVAL = 5;
	public static final int DEFAULT_WATCHER_REFRESH_INTERVAL = 30;

	public static int getWatcherRefreshInterval() {
		int value = PREFERENCES.getInt(KEY_WATCHER_REFRESH_INTERVAL, DEFAULT_WATCHER_REFRESH_INTERVAL);
		return value > MAX_WATCHER_REFRESH_INTERVAL ? MAX_WATCHER_REFRESH_INTERVAL
				: value < MIN_WATCHER_REFRESH_INTERVAL ? DISABLED_WATCHER_REFRESH_INTERVAL : value;
	}

	static {
		if (PREFERENCES != null) {
			String key = "watcher_refresh_periodically";
			Object value = PREFERENCES.getAll().get(key);
			if (value instanceof Boolean) {
				try (SharedPreferences.Editor editor = PREFERENCES.edit()) {
					editor.remove(key);
					if (!((boolean) value)) {
						editor.put(KEY_WATCHER_REFRESH_INTERVAL, DISABLED_WATCHER_REFRESH_INTERVAL);
					}
				}
			}
		}
	}

	public enum NotificationFeature {
		ENABLED("enabled", R.string.enabled),
		IMPORTANT("important", R.string.important__plural),
		SOUND("sound", R.string.sound),
		VIBRATION("vibration", R.string.vibration);

		public final String value;
		public final int titleResId;

		NotificationFeature(String value, int titleResId) {
			this.value = value;
			this.titleResId = titleResId;
		}

		private static NotificationFeature find(String value) {
			for (NotificationFeature notificationFeature : values()) {
				if (notificationFeature.value.equals(value)) {
					return notificationFeature;
				}
			}
			return null;
		}
	}

	public static final String KEY_WATCHER_NOTIFICATIONS = "watcher_notifications";
	public static final Set<NotificationFeature> DEFAULT_WATCHER_NOTIFICATIONS = Collections
			.unmodifiableSet(new HashSet<>(Arrays.asList(NotificationFeature.IMPORTANT,
					NotificationFeature.SOUND, NotificationFeature.VIBRATION)));

	public static Set<NotificationFeature> getWatcherNotifications() {
		Set<String> strings = PREFERENCES.getStringSet(KEY_WATCHER_NOTIFICATIONS, null);
		if (strings == null) {
			return DEFAULT_WATCHER_NOTIFICATIONS;
		} else {
			HashSet<NotificationFeature> notificationFeatures = new HashSet<>(strings.size());
			for (String value : strings) {
				NotificationFeature notificationFeature = NotificationFeature.find(value);
				if (notificationFeature != null) {
					notificationFeatures.add(notificationFeature);
				}
			}
			return notificationFeatures;
		}
	}

	public static void setWatcherNotifications(Collection<NotificationFeature> notificationFeatures) {
		Set<String> strings;
		if (notificationFeatures == null || notificationFeatures.isEmpty()) {
			strings = Collections.emptySet();
		} else {
			strings = new HashSet<>();
			for (NotificationFeature notificationFeature : notificationFeatures) {
				strings.add(notificationFeature.value);
			}
		}
		PREFERENCES.edit().put(KEY_WATCHER_NOTIFICATIONS, strings).close();
	}

	private static final String KEY_LAST_REPLY_ALERT_SCOPE = "last_reply_alert_scope";

	public static ReplyNotificationTargets getReplyAlertTargets() {
		boolean favorites = getWatcherNotifications().contains(NotificationFeature.ENABLED);
		return ReplyNotificationTargets.of(favorites, isTrackedRepliesNotificationsEnabled());
	}

	public static boolean setReplyAlertsEnabled(boolean enabled) {
		ReplyNotificationTargets current = getReplyAlertTargets();
		ReplyNotificationTargets scope = current != ReplyNotificationTargets.NONE ? current
				: ReplyNotificationTargets.restoreScope(PREFERENCES.getString(KEY_LAST_REPLY_ALERT_SCOPE, null));
		return writeReplyAlerts(enabled, scope);
	}

	/** The existing two gates remain authoritative at delivery. Save their scope and both flags together. */
	public static boolean writeReplyAlerts(boolean enabled, ReplyNotificationTargets scope) {
		if (scope == ReplyNotificationTargets.NONE) throw new IllegalArgumentException("Empty scope");
		Set<String> stored = PREFERENCES.getStringSet(KEY_WATCHER_NOTIFICATIONS, null);
		Set<String> features = stored != null ? new HashSet<>(stored) : new HashSet<>();
		if (stored == null) {
			for (NotificationFeature feature : DEFAULT_WATCHER_NOTIFICATIONS) features.add(feature.value);
		}
		if (enabled && scope != ReplyNotificationTargets.TRACKED) features.add(NotificationFeature.ENABLED.value);
		else features.remove(NotificationFeature.ENABLED.value);
		return PREFERENCES.edit().put(KEY_TRACKED_REPLIES_NOTIFICATIONS, enabled && scope != ReplyNotificationTargets.FAVORITE)
				.put(KEY_WATCHER_NOTIFICATIONS, features).put(KEY_LAST_REPLY_ALERT_SCOPE, scope.name()).commitChecked();
	}

	public static final String KEY_NOTIFICATION_PERMISSION_REQUESTED = "notification_permission_requested";

	public static boolean isNotificationPermissionRequested() {
		return PREFERENCES.getBoolean(KEY_NOTIFICATION_PERMISSION_REQUESTED, false);
	}

	public static void setNotificationPermissionRequested() {
		PREFERENCES.edit().put(KEY_NOTIFICATION_PERMISSION_REQUESTED, true).close();
	}

	public static final String KEY_WATCHER_WATCH_INITIALLY = "watcher_watch_initially";
	public static final boolean DEFAULT_WATCHER_WATCH_INITIALLY = true;
	private static final String KEY_WATCHER_DEFAULT_ENABLED_MIGRATED = "watcher_default_enabled_migrated";

	static {
		if (PREFERENCES != null && MainApplication.getInstance().isMainProcess()) {
			migrateWatcherDefaultEnabled(PREFERENCES);
		}
	}

	static void migrateWatcherDefaultEnabled(SharedPreferences preferences) {
		if (!preferences.getBoolean(KEY_WATCHER_DEFAULT_ENABLED_MIGRATED, false)) {
			try (SharedPreferences.Editor editor = preferences.edit()) {
				editor.put(KEY_WATCHER_WATCH_INITIALLY, true);
				editor.put(KEY_WATCHER_DEFAULT_ENABLED_MIGRATED, true);
			}
		}
	}

	public static boolean isWatcherWatchInitially() {
		return PREFERENCES.getBoolean(KEY_WATCHER_WATCH_INITIALLY, DEFAULT_WATCHER_WATCH_INITIALLY);
	}

	public static final String KEY_TRACK_MY_POSTS = "track_my_posts";
	public static final boolean DEFAULT_TRACK_MY_POSTS = true;
	public static final String KEY_REPLY_HISTORY_DELETE_PENDING = "reply_history_delete_pending";
	public static final String KEY_TRACKED_REPLIES_LOCAL_CHECK = "tracked_replies_local_check";
	public static final boolean DEFAULT_TRACKED_REPLIES_LOCAL_CHECK = true;
	public static final String KEY_TRACKED_REPLIES_REFRESH_INTERVAL = "tracked_replies_refresh_interval";
	public static final String DEFAULT_TRACKED_REPLIES_REFRESH_INTERVAL = "5";
	public static final int MIN_TRACKED_REPLIES_REFRESH_INTERVAL = 1;
	public static final int MAX_TRACKED_REPLIES_REFRESH_INTERVAL = 1440;
	public static final String KEY_TRACKED_REPLIES_NOTIFICATIONS = "tracked_replies_notifications";
	public static final boolean DEFAULT_TRACKED_REPLIES_NOTIFICATIONS = true;
	public static final String KEY_REPLY_PUSH_ENABLED = "reply_push_enabled";
	public static final boolean DEFAULT_REPLY_PUSH_ENABLED = false;
	public static final String KEY_REPLY_PUSH_QUIET_HOURS_ENABLED = "reply_push_quiet_hours_enabled";
	public static final boolean DEFAULT_REPLY_PUSH_QUIET_HOURS_ENABLED = false;
	public static final String KEY_REPLY_PUSH_QUIET_HOURS_START = "reply_push_quiet_hours_start";
	public static final int DEFAULT_REPLY_PUSH_QUIET_HOURS_START = 2 * 60;
	public static final String KEY_REPLY_PUSH_QUIET_HOURS_END = "reply_push_quiet_hours_end";
	public static final int DEFAULT_REPLY_PUSH_QUIET_HOURS_END = 9 * 60;
	private static final String KEY_REPLY_PUSH_INSTALLATION_ID = "reply_push_installation_id";
	private static final String KEY_REPLY_PUSH_HANDLED_EVENTS = "reply_push_handled_events";
	private static final String KEY_REPLY_PUSH_NOTIFIED_REPLIES = "reply_push_notified_replies";

	public static boolean isTrackMyPostsEnabled() {
		return PREFERENCES.getBoolean(KEY_TRACK_MY_POSTS, DEFAULT_TRACK_MY_POSTS);
	}

	public static boolean isReplyHistoryDeletePending() {
		return PREFERENCES.getBoolean(KEY_REPLY_HISTORY_DELETE_PENDING, false);
	}

	public static void setReplyHistoryDeletePending(boolean pending) {
		PREFERENCES.edit().put(KEY_REPLY_HISTORY_DELETE_PENDING, pending).close();
	}

	public static boolean isTrackedRepliesLocalCheckEnabled() {
		return PREFERENCES.getBoolean(KEY_TRACKED_REPLIES_LOCAL_CHECK,
				DEFAULT_TRACKED_REPLIES_LOCAL_CHECK);
	}

	public static int getTrackedRepliesRefreshIntervalMinutes() {
		int value;
		try {
			value = Integer.parseInt(PREFERENCES.getString(KEY_TRACKED_REPLIES_REFRESH_INTERVAL,
					DEFAULT_TRACKED_REPLIES_REFRESH_INTERVAL));
		} catch (NumberFormatException e) {
			value = Integer.parseInt(DEFAULT_TRACKED_REPLIES_REFRESH_INTERVAL);
		}
		return clamp(value, MIN_TRACKED_REPLIES_REFRESH_INTERVAL, MAX_TRACKED_REPLIES_REFRESH_INTERVAL);
	}

	public static int getTrackedRepliesRefreshInterval() {
		return getTrackedRepliesRefreshIntervalMinutes() * 60 * 1000;
	}

	public static boolean isTrackedRepliesNotificationsEnabled() {
		return PREFERENCES.getBoolean(KEY_TRACKED_REPLIES_NOTIFICATIONS,
				DEFAULT_TRACKED_REPLIES_NOTIFICATIONS);
	}

	public static boolean isReplyPushEnabled() {
		return PREFERENCES.getBoolean(KEY_REPLY_PUSH_ENABLED, DEFAULT_REPLY_PUSH_ENABLED);
	}

	public static void setReplyPushEnabled(boolean enabled) {
		PREFERENCES.edit().put(KEY_REPLY_PUSH_ENABLED, enabled).close();
	}

	public static boolean isReplyPushQuietHoursEnabled() {
		return PREFERENCES.getBoolean(KEY_REPLY_PUSH_QUIET_HOURS_ENABLED,
				DEFAULT_REPLY_PUSH_QUIET_HOURS_ENABLED);
	}

	public static int getReplyPushQuietHoursStart() {
		return clamp(PREFERENCES.getInt(KEY_REPLY_PUSH_QUIET_HOURS_START,
				DEFAULT_REPLY_PUSH_QUIET_HOURS_START), 0, 24 * 60 - 1);
	}

	public static void setReplyPushQuietHoursStart(int minutes) {
		PREFERENCES.edit().put(KEY_REPLY_PUSH_QUIET_HOURS_START,
				clamp(minutes, 0, 24 * 60 - 1)).close();
	}

	public static int getReplyPushQuietHoursEnd() {
		return clamp(PREFERENCES.getInt(KEY_REPLY_PUSH_QUIET_HOURS_END,
				DEFAULT_REPLY_PUSH_QUIET_HOURS_END), 0, 24 * 60 - 1);
	}

	public static void setReplyPushQuietHoursEnd(int minutes) {
		PREFERENCES.edit().put(KEY_REPLY_PUSH_QUIET_HOURS_END,
				clamp(minutes, 0, 24 * 60 - 1)).close();
	}

	public static boolean isReplyPushQuietHoursActive() {
		if (!isTrackMyPostsEnabled() || !isReplyPushQuietHoursEnabled()) {
			return false;
		}
		Calendar calendar = Calendar.getInstance();
		int currentMinute = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE);
		return com.mishiranu.dashchan.content.push.ReplyPushContract.isMinuteInQuietHours(currentMinute,
				getReplyPushQuietHoursStart(), getReplyPushQuietHoursEnd());
	}

	public static String takeLegacyReplyPushInstallationId() {
		String installationId = PREFERENCES.getString(KEY_REPLY_PUSH_INSTALLATION_ID, null);
		if (installationId != null) {
			PREFERENCES.edit().remove(KEY_REPLY_PUSH_INSTALLATION_ID).close();
		}
		return installationId;
	}

	public static Set<String> getReplyPushHandledEvents() {
		Set<String> events = PREFERENCES.getStringSet(KEY_REPLY_PUSH_HANDLED_EVENTS, Collections.emptySet());
		return new HashSet<>(events);
	}

	public static void setReplyPushHandledEvents(Set<String> events) {
		PREFERENCES.edit().put(KEY_REPLY_PUSH_HANDLED_EVENTS, new HashSet<>(events)).close();
	}

	public static Set<String> getReplyPushNotifiedReplies() {
		Set<String> replies = PREFERENCES.getStringSet(KEY_REPLY_PUSH_NOTIFIED_REPLIES,
				Collections.emptySet());
		return new HashSet<>(replies);
	}

	public static void setReplyPushNotifiedReplies(Set<String> replies) {
		PREFERENCES.edit().put(KEY_REPLY_PUSH_NOTIFIED_REPLIES, new HashSet<>(replies)).close();
	}

	public static final String KEY_WATCHER_WIFI_ONLY = "watcher_wifi_only";
	public static final boolean DEFAULT_WATCHER_WIFI_ONLY = false;

	public static boolean isWatcherWifiOnly() {
		return PREFERENCES.getBoolean(KEY_WATCHER_WIFI_ONLY, DEFAULT_WATCHER_WIFI_ONLY);
	}

	public static final String KEY_BACKGROUND_REPLY_CHECK = "background_reply_check";
	public static final boolean DEFAULT_BACKGROUND_REPLY_CHECK = false;

	public static boolean isBackgroundReplyCheckEnabled() {
		return PREFERENCES.getBoolean(KEY_BACKGROUND_REPLY_CHECK, DEFAULT_BACKGROUND_REPLY_CHECK);
	}

}
