package com.mishiranu.dashchan.ui.preference;

import android.content.Context;
import android.os.Bundle;
import chan.content.Chan;
import chan.content.ChanConfiguration;
import chan.content.ChanManager;
import chan.util.StringUtils;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.DownloadDirectoryPolicy;
import com.mishiranu.dashchan.content.ReplyNotificationTargets;
import com.mishiranu.dashchan.content.push.ReplyPushManager;
import com.mishiranu.dashchan.ui.ContentFragment;
import com.mishiranu.dashchan.ui.preference.core.PreferenceFragment;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public final class SettingsSearchIndex {
	static final String AUTHENTICATION_TARGET = "security_authentication_target";
	private SettingsSearchIndex() {}

	private enum Screen {
		SECURITY(R.string.security_title) {
			@Override
			ContentFragment createFragment() { return new SecurityFragment(); }
		},
		DATA_RETENTION(R.string.security_title, R.string.security_storage_title) {
			@Override ContentFragment createFragment() { return SecurityFragment.createStorageSettings(); }
		},
		GENERAL(R.string.general) {
			@Override
			ContentFragment createFragment() { return new GeneralFragment(); }
		},
		FORUMS(R.string.forums) {
			@Override
			ContentFragment createFragment() { return new ChansFragment(); }
		},
		REDDIT(R.string.forums, R.string.forum_reddit) {
			@Override
			ContentFragment createFragment() { return new RedditFragment(); }
		},
		EXPERIMENTAL(R.string.experimental_features) {
			@Override
			ContentFragment createFragment() { return new ExperimentalFragment(); }
		},
		ATTACHMENT_GALLERY(R.string.experimental_features, R.string.attachment_gallery) {
			@Override ContentFragment createFragment() { return new AttachmentGallerySettingsFragment(); }
		},
		THREAD_FAB(R.string.user_interface, R.string.thread_view_settings, R.string.thread_fab_menu) {
			@Override ContentFragment createFragment() { return new ThreadFabSettingsFragment(); }
		},
		CRASH_REPORTS(R.string.about, R.string.settings_diagnostics, R.string.crash_reports_saved) {
			@Override ContentFragment createFragment() { return new CrashReportsFragment(); }
		},
		DIAGNOSTICS(R.string.about, R.string.settings_diagnostics) {
			@Override ContentFragment createFragment() { return new DiagnosticsFragment(); }
		},
		VIDEO_COMPRESSION(R.string.media, R.string.compression_title) {
			@Override ContentFragment createFragment() { return new VideoCompressionFragment(); }
		},
		MATERIAL3_DESIGN(R.string.user_interface, R.string.appearance, R.string.material3_design_settings) {
			@Override
			ContentFragment createFragment() { return new Material3DesignFragment(); }
		},
		REPLY_NOTIFICATIONS(R.string.contents, R.string.replies_and_notifications) {
			@Override
			ContentFragment createFragment() { return new ReplyNotificationsFragment(); }
		},
		REPLY_ADVANCED(R.string.contents, R.string.replies_and_notifications, R.string.reply_advanced) {
			@Override ContentFragment createFragment() { return ReplyNotificationsFragment.subpage(ReplyNotificationsFragment.ADVANCED); }
		},
		REPLY_QUIET(R.string.contents, R.string.replies_and_notifications, R.string.reply_advanced, R.string.reply_push_quiet_hours) {
			@Override ContentFragment createFragment() { return ReplyNotificationsFragment.subpage(ReplyNotificationsFragment.QUIET); }
		},
		REPLY_REGISTRATION(R.string.contents, R.string.replies_and_notifications, R.string.reply_advanced, R.string.reply_push_installation) {
			@Override ContentFragment createFragment() { return ReplyNotificationsFragment.subpage(ReplyNotificationsFragment.REGISTRATION); }
		},
		OFFLINE_TRANSLATION(R.string.contents, R.string.local_translation) {
			@Override
			ContentFragment createFragment() { return new OfflineTranslationFragment(); }
		},
		FAVORITES(R.string.contents, R.string.favorites) {
			@Override
			ContentFragment createFragment() { return new FavoritesFragment(); }
		},
		INTERFACE(R.string.user_interface) {
			@Override
			ContentFragment createFragment() { return new InterfaceFragment(); }
		},
		APPEARANCE(R.string.user_interface, R.string.appearance) {
			@Override ContentFragment createFragment() { return new AppearanceSettingsFragment(); }
		},
		BACK_GESTURES(R.string.user_interface, R.string.gesture_controls) {
			@Override ContentFragment createFragment() { return new PredictiveBackSettingsFragment(); }
		},
		POST_LIST(R.string.user_interface, R.string.thread_view_settings) {
			@Override ContentFragment createFragment() { return new PostsListSettingsFragment(); }
		},
		COMBINED_FEEDS(R.string.forums, R.string.combined_feeds) {
			@Override
			ContentFragment createFragment() { return new CombinedFeedsFragment(); }
		},
		GESTURES(R.string.media, R.string.video_player, R.string.gesture_controls) {
			@Override
			ContentFragment createFragment() { return new GestureSettingsFragment(); }
		},
		THREAD_NAVIGATION(R.string.user_interface, R.string.navigation, R.string.scroll_arrows) {
			@Override
			ContentFragment createFragment() { return new ThreadQuickNavigationFragment(); }
		},
		POST_MARKS(R.string.user_interface, R.string.thread_view_settings, R.string.post_marks_colors) {
			@Override
			ContentFragment createFragment() { return new PostMarksColorsFragment(); }
		},
		POPUP_APPEARANCE(R.string.user_interface, R.string.appearance, R.string.popup_appearance) {
			@Override
			ContentFragment createFragment() { return new PopupAppearanceFragment(); }
		},
		POSTING_APPEARANCE(R.string.user_interface, R.string.submission_form, R.string.posting_appearance) {
			@Override
			ContentFragment createFragment() { return new PostingAppearanceFragment(); }
		},
		CONTENTS(R.string.contents) {
			@Override
			ContentFragment createFragment() { return new ContentsFragment(); }
		},
		MEDIA(R.string.media) {
			@Override
			ContentFragment createFragment() { return new MediaFragment(); }
		},
		MEDIA_GALLERY(R.string.media, R.string.gallery) {
			@Override
			ContentFragment createFragment() { return new GallerySettingsFragment(); }
		},
		MEDIA_IMAGES(R.string.media, R.string.media_images_attachments) {
			@Override
			ContentFragment createFragment() { return new ImageAttachmentsFragment(); }
		},
		MEDIA_DOWNLOADS(R.string.media, R.string.downloads) {
			@Override
			ContentFragment createFragment() { return new DownloadsFragment(); }
		},
		MEDIA_DOWNLOAD_FOLDERS(R.string.media, R.string.downloads, R.string.download_folder_names) {
			@Override
			ContentFragment createFragment() { return new DownloadFoldersFragment(); }
		},
		MEDIA_PLAYER(R.string.media, R.string.video_player) {
			@Override
			ContentFragment createFragment() { return new VideoPlayerSettingsFragment(); }
		},
		PLAYER_PANEL(R.string.media, R.string.video_player, R.string.video_panel_title) {
			@Override
			ContentFragment createFragment() { return new PlayerPanelFragment(); }
		},
		PLAYER_BUTTONS(R.string.media, R.string.video_player, R.string.player_buttons_layout) {
			@Override
			ContentFragment createFragment() { return new PlayerButtonsFragment(); }
		},
		VIDEO_PRELOAD(R.string.media, R.string.media_preload) {
			@Override
			ContentFragment createFragment() { return new VideoPreloadFragment(); }
		},
		NAVIGATION_DRAWER(R.string.user_interface, R.string.navigation_drawer) {
			@Override
			ContentFragment createFragment() { return new NavigationDrawerSettingsFragment(); }
		},
		DRAWER_ORDER(R.string.user_interface, R.string.navigation_drawer, R.string.drawer_section_order) {
			@Override
			ContentFragment createFragment() { return new DrawerOrderFragment(); }
		},
		PAGE_CLEANUP(R.string.user_interface, R.string.navigation_drawer, R.string.page_cleanup) {
			@Override ContentFragment createFragment() { return new PageCleanupSettingsFragment(); }
		},
		TOOLBAR_TITLE(R.string.user_interface, R.string.appearance, R.string.toolbar_title_sizes) {
			@Override
			ContentFragment createFragment() { return new ToolbarTitleSettingsFragment(); }
		},
		PLAYBACK_SPEED(R.string.media, R.string.video_player, R.string.playback_speed) {
			@Override
			ContentFragment createFragment() { return new PlaybackSpeedFragment(); }
		},
		AUTOHIDE(R.string.autohide) {
			@Override
			ContentFragment createFragment() { return new AutohideFragment(); }
		},
		AUTOHIDE_SETTINGS(R.string.autohide, R.string.autohide_settings) {
			@Override
			ContentFragment createFragment() { return new AutohideSettingsFragment(); }
		},
		ABOUT(R.string.about) {
			@Override
			ContentFragment createFragment() { return new AboutFragment(); }
		},
		SHORTCUT(R.string.custom_application_shortcut) {
			@Override
			ContentFragment createFragment() { return new CustomShortcutFragment(); }
		},
		ACCESSIBILITY(R.string.accessibility) {
			@Override
			ContentFragment createFragment() { return new AccessibilityFragment(); }
		},
		POST_TEXT_SIZES(R.string.user_interface, R.string.appearance, R.string.post_text_sizes) {
			@Override
			ContentFragment createFragment() { return new PostTextSizesFragment(); }
		};

		private final int[] breadcrumbResIds;

		Screen(int... breadcrumbResIds) {
			this.breadcrumbResIds = breadcrumbResIds;
		}

		abstract ContentFragment createFragment();

		String getBreadcrumb(Context context) {
			StringBuilder builder = new StringBuilder();
			for (int resId : breadcrumbResIds) {
				if (builder.length() > 0) {
					builder.append(" \u203a ");
				}
				builder.append(context.getString(resId));
			}
			return builder.toString();
		}
	}

	public static final class Entry {
		private final Screen screen;
		private final String chanName;
		private final String preferenceKey;
		private final String title;
		private final String breadcrumb;
		private final SettingsSearchMatcher.Text searchableText;

		private Entry(Context context, Screen screen, int titleResId, int summaryResId, String preferenceKey) {
			this(screen, context.getString(titleResId), summaryResId != 0 ? context.getString(summaryResId) : null,
					screen.getBreadcrumb(context), null, preferenceKey);
		}

		private Entry(Screen screen, CharSequence title, CharSequence summary, String breadcrumb,
				String chanName, String preferenceKey) {
			this.screen = screen;
			this.chanName = chanName;
			this.preferenceKey = preferenceKey;
			this.title = title.toString();
			this.breadcrumb = breadcrumb;
			searchableText = new SettingsSearchMatcher.Text(title + " " + breadcrumb + " " + (summary != null ? summary : ""));
		}

		public String getTitle() {
			return title;
		}

		public String getBreadcrumb() {
			return breadcrumb;
		}

		public ContentFragment createFragment() {
			ContentFragment fragment = chanName != null ? new ChanFragment(chanName) : screen.createFragment();
			if (fragment instanceof PreferenceFragment) {
				Bundle arguments = fragment.getArguments();
				if (arguments == null) {
					arguments = new Bundle();
					fragment.setArguments(arguments);
				}
				PreferenceFragment.putSearchTarget(arguments, preferenceKey, title);
			}
			return fragment;
		}
	}

	private static void addExperimentalToggle(Context context, List<Entry> entries,
			ExperimentalPreferenceDescriptors.Toggle toggle) {
		addToggle(context, entries, Screen.EXPERIMENTAL, toggle);
	}

	private static void addToggle(Context context, List<Entry> entries, Screen screen,
			ExperimentalPreferenceDescriptors.Toggle toggle) {
		if (toggle.available) {
			add(context, entries, screen, toggle.titleResId, toggle.summaryResId, toggle.key);
		}
	}

	private static void add(Context context, List<Entry> entries, Screen screen, int titleResId,
			int summaryResId, String preferenceKey) {
		entries.add(new Entry(context, screen, titleResId, summaryResId, preferenceKey));
	}

	private static void addWithAlias(Context context, List<Entry> entries, Screen screen, int titleResId,
			int summaryResId, String preferenceKey, int aliasResId) {
		String searchSummary = context.getString(summaryResId) + " " + context.getString(aliasResId);
		entries.add(new Entry(screen, context.getString(titleResId), searchSummary, screen.getBreadcrumb(context),
				null, preferenceKey));
	}

	private static void add(Context context, List<Entry> entries, Screen screen, int titleResId) {
		add(context, entries, screen, titleResId, 0, null);
	}

	private static void add(List<Entry> entries, Screen screen, CharSequence title, CharSequence summary,
			String breadcrumb, String chanName, String preferenceKey) {
		entries.add(new Entry(screen, title, summary, breadcrumb, chanName, preferenceKey));
	}

	private static void addChan(Context context, List<Entry> entries, String breadcrumb, String chanName,
			int titleResId, int summaryResId, String preferenceKey) {
		add(entries, Screen.FORUMS, context.getText(titleResId),
				summaryResId != 0 ? context.getText(summaryResId) : null, breadcrumb, chanName, preferenceKey);
	}

	private static void addChanEntries(Context context, List<Entry> entries) {
		ChanManager manager = ChanManager.getInstance();
		for (Chan chan : manager.getAvailableChans()) {
			CharSequence chanTitle = "dvach".equals(chan.name) ? context.getText(R.string.forum_dvach)
					: "fourchan".equals(chan.name) ? context.getText(R.string.forum_fourchan)
					: "ejchan".equals(chan.name) ? context.getText(R.string.forum_ejchan)
					: "apachan".equals(chan.name) ? context.getText(R.string.forum_apachan)
					: "arhivach".equals(chan.name) ? context.getText(R.string.forum_arhivach)
					: chan.configuration.getTitle();
			if (StringUtils.isEmpty(chanTitle)) {
				chanTitle = chan.name;
			}
			String forumsBreadcrumb = Screen.FORUMS.getBreadcrumb(context);
			String breadcrumb = forumsBreadcrumb + " \u203a " + chanTitle;
			if (!ChanManager.BUILTIN_ONECHAN_CA_NAME.equals(chan.name)) {
				add(entries, Screen.FORUMS, chanTitle, null, forumsBreadcrumb, chan.name, null);
			}
			ChanConfiguration.Board board = chan.configuration.safe().obtainBoard(null);
			ChanConfiguration.Deleting deleting = board.allowDeleting
					? chan.configuration.safe().obtainDeleting(null) : null;

			if (!chan.configuration.getOption(ChanConfiguration.OPTION_SINGLE_BOARD_MODE)) {
				addChan(context, entries, breadcrumb, chan.name, R.string.default_starting_board,
						R.string.default_starting_board__summary,
						Preferences.KEY_DEFAULT_BOARD_NAME.bind(chan.name));
			}
			if (board.allowCatalog) {
				addChan(context, entries, breadcrumb, chan.name, R.string.load_catalog, R.string.load_catalog__summary,
						Preferences.KEY_LOAD_CATALOG.bind(chan.name));
			}
			if (chan.configuration.getOption(ChanConfiguration.OPTION_AI_POSTING)) {
				addChan(context, entries, breadcrumb, chan.name, R.string.hide_ai_posts, 0,
						Preferences.KEY_HIDE_AI_POSTS.bind(chan.name));
				addChan(context, entries, breadcrumb, chan.name, R.string.classic_monkey_responses,
						R.string.classic_monkey_responses__summary,
						Preferences.KEY_CLASSIC_MONKEY_RESPONSES.bind(chan.name));
			}
			if (deleting != null && deleting.password) {
				addChan(context, entries, breadcrumb, chan.name, R.string.password_for_removal,
						R.string.password_for_removal__summary, Preferences.KEY_PASSWORD.bind(chan.name));
			}
			if (chan.configuration.getSupportedCaptchaTypes() != null
					&& chan.configuration.getSupportedCaptchaTypes().size() > 1) {
				addChan(context, entries, breadcrumb, chan.name, R.string.captcha_type, 0,
						Preferences.KEY_CAPTCHA.bind(chan.name));
			}
			if (chan.configuration.getOption(ChanConfiguration.OPTION_ALLOW_CAPTCHA_PASS)) {
				ChanConfiguration.Authorization authorization = chan.configuration.safe().obtainCaptchaPass();
				if (authorization != null && authorization.fieldsCount > 0) {
					addChan(context, entries, breadcrumb, chan.name, R.string.captcha_pass, R.string.captcha_pass__summary,
							Preferences.KEY_CAPTCHA_PASS.bind(chan.name));
				}
			}
			if (chan.configuration.getOption(ChanConfiguration.OPTION_ALLOW_USER_AUTHORIZATION)) {
				ChanConfiguration.Authorization authorization = chan.configuration.safe().obtainUserAuthorization();
				if (authorization != null && authorization.fieldsCount > 0) {
					addChan(context, entries, breadcrumb, chan.name, R.string.user_authorization, 0,
							Preferences.KEY_USER_AUTHORIZATION.bind(chan.name));
				}
			}
			Map<String, Boolean> customPreferences = chan.configuration.getCustomPreferences();
			if (customPreferences != null) {
				for (String key : customPreferences.keySet()) {
					ChanConfiguration.CustomPreference preference =
							chan.configuration.safe().obtainCustomPreference(key);
					if (preference != null && preference.title != null) {
						add(entries, Screen.FORUMS, preference.title, preference.summary, breadcrumb, chan.name, key);
					}
				}
			}
			addChan(context, entries, breadcrumb, chan.name, R.string.manage_cookies, 0, null);
			if (ChanManager.BUILTIN_ONECHAN_CA_NAME.equals(chan.name)) {
				addChan(context, entries, breadcrumb, chan.name, R.string.onechan_ca_news_sort, 0,
						Preferences.KEY_ONECHAN_CA_NEWS_SORT);
			}

			ArrayList<String> domains = chan.locator.getChanHosts(true);
			boolean localMode = chan.configuration.getOption(ChanConfiguration.OPTION_LOCAL_MODE) || domains.isEmpty();
			if (!localMode) {
				addChan(context, entries, breadcrumb, chan.name, R.string.domain_name, 0,
						Preferences.KEY_DOMAIN.bind(chan.name));
				addChan(context, entries, breadcrumb, chan.name, R.string.proxy, 0,
						Preferences.KEY_PROXY.bind(chan.name));
			}
			if (chan.locator.isHttpsConfigurable()) {
				addChan(context, entries, breadcrumb, chan.name, R.string.secure_connection,
						R.string.secure_connection__summary, Preferences.KEY_USE_HTTPS.bind(chan.name));
			}
			if (chan.configuration.getOption(ChanConfiguration.OPTION_READ_THREAD_PARTIALLY)) {
				addChan(context, entries, breadcrumb, chan.name, R.string.partial_thread_loading,
						R.string.partial_thread_loading__summary,
						Preferences.KEY_PARTIAL_THREAD_LOADING.bind(chan.name));
			}
			if (!manager.isBuiltInChan(chan.name)) {
				addChan(context, entries, breadcrumb, chan.name, R.string.uninstall_extension, 0, null);
			}
		}
	}

	public static List<Entry> create(Context context) {
		ArrayList<Entry> entries = new ArrayList<>();

		add(context, entries, Screen.GENERAL, R.string.general);
		if (BuildConfig.ENABLE_APP_SECURITY_SETTINGS) {
			add(context, entries, Screen.SECURITY, R.string.security_title);
			add(context, entries, Screen.SECURITY, BuildConfig.ENABLE_EXPERIMENTAL_SECURITY_SETTINGS
					? R.string.security_change_pin : R.string.security_primary_pin);
			if (BuildConfig.ENABLE_EXPERIMENTAL_SECURITY_SETTINGS) {
				addWithAlias(context, entries, Screen.SECURITY, R.string.security_additional_action,
						R.string.security_additional_summary, null, R.string.security_additional_pin);
			} else {
				add(context, entries, Screen.SECURITY, R.string.security_additional_pin);
			}
			add(context, entries, Screen.SECURITY, R.string.security_authentication_mode,
					R.string.security_authentication_mode_search, AUTHENTICATION_TARGET);
			add(context, entries, Screen.SECURITY, BuildConfig.ENABLE_EXPERIMENTAL_SECURITY_SETTINGS
					? R.string.security_reentry : R.string.security_reauthentication);
			add(context, entries, Screen.SECURITY, R.string.security_allow_screenshots);
			add(context, entries, Screen.SECURITY, R.string.security_hide_pip_video, R.string.security_hide_pip_video_summary, null);
			add(context, entries, Screen.SECURITY, R.string.security_hide_reply_text, R.string.security_hide_reply_text_summary, null);
			add(context, entries, Screen.SECURITY, R.string.security_delete_downloads);
			add(context, entries, Screen.SECURITY, com.mishiranu.dashchan.widget.CompactDialogUi.isEnabled()
					? R.string.pin_help_title : R.string.security_limits, R.string.security_limits_summary, null);
			add(context, entries, Screen.SECURITY, R.string.security_guide);
			if (BuildConfig.ENABLE_EXPERIMENTAL_SECURITY_SETTINGS) {
				add(context, entries, Screen.DATA_RETENTION, R.string.security_storage_title, R.string.security_storage_summary, null);
				add(context, entries, Screen.DATA_RETENTION, R.string.security_storage_thumbnails, R.string.security_storage_thumbnails_description, null);
				add(context, entries, Screen.DATA_RETENTION, R.string.security_storage_attachment_thumbnails,
						R.string.security_storage_attachment_description, null);
				if (BuildConfig.ENABLE_LOCAL_TRANSLATION) {
					add(context, entries, Screen.DATA_RETENTION, R.string.security_storage_translations,
							R.string.security_storage_translations_description, null);
				}
				add(context, entries, Screen.DATA_RETENTION, R.string.security_storage_history, R.string.security_storage_history_description, null);
			}
		}
		add(context, entries, Screen.FORUMS, R.string.forums);
		add(context, entries, Screen.FORUMS, R.string.onechan_ca, R.string.onechan_ca_summary,
				Preferences.getChanEnabledKey(ChanManager.BUILTIN_ONECHAN_CA_NAME));
		add(context, entries, Screen.FORUMS, R.string.automatic_domain_selection,
				R.string.automatic_domain_selection__summary, Preferences.KEY_AUTOMATIC_DOMAIN_SELECTION);
		add(context, entries, Screen.FORUMS, R.string.combined_feeds,
				R.string.combined_feeds__summary, Preferences.KEY_COMBINED_FEEDS_ENABLED);
		add(context, entries, Screen.EXPERIMENTAL, R.string.experimental_features);
		add(context, entries, Screen.NAVIGATION_DRAWER, R.string.navigation_drawer,
				R.string.navigation_drawer_settings_summary, null);
		add(context, entries, Screen.PAGE_CLEANUP, R.string.page_cleanup, R.string.page_cleanup_summary, null);
		add(context, entries, Screen.PAGE_CLEANUP, R.string.page_cleanup_enabled, 0, Preferences.KEY_PAGE_CLEANUP_ENABLED);
		add(context, entries, Screen.PAGE_CLEANUP, R.string.page_cleanup_deleted,
				R.string.page_cleanup_deleted_summary, Preferences.KEY_PAGE_CLEANUP_DELETED);
		add(context, entries, Screen.PAGE_CLEANUP, R.string.page_cleanup_age, 0, Preferences.KEY_PAGE_CLEANUP_AGE);
		add(context, entries, Screen.PAGE_CLEANUP, R.string.page_cleanup_limit, 0, Preferences.KEY_PAGE_CLEANUP_LIMIT);
		add(context, entries, Screen.PAGE_CLEANUP, R.string.page_cleanup_keep_favorites,
				R.string.page_cleanup_keep_favorites_summary, Preferences.KEY_PAGE_CLEANUP_KEEP_FAVORITES);
		add(context, entries, Screen.NAVIGATION_DRAWER, R.string.drawer_section_order,
				R.string.drawer_section_order_entry_summary, null);
		add(context, entries, Screen.DRAWER_ORDER, R.string.drawer_custom_order,
				R.string.drawer_section_order_summary, Preferences.KEY_DRAWER_CUSTOM_ORDER);
		add(context, entries, Screen.DRAWER_ORDER, R.string.drawer_section_visibility,
				R.string.drawer_section_visibility_summary, "drawer_section_" + Preferences.DrawerSection.MY_BOARDS.key);
		add(context, entries, Screen.POST_LIST, R.string.show_original_post_title,
				R.string.show_original_post_title__summary, Preferences.KEY_SHOW_ORIGINAL_POST_TITLE);
		add(context, entries, Screen.INTERFACE, R.string.user_interface);
		add(context, entries, Screen.APPEARANCE, R.string.appearance, R.string.appearance_settings_summary, null);
		addWithAlias(context, entries, Screen.POST_LIST, R.string.thread_view_settings,
				R.string.thread_view_settings_summary, null, R.string.posts_list);
		add(context, entries, Screen.NAVIGATION_DRAWER, R.string.collapse_long_open_threads,
				R.string.collapse_long_open_threads__summary, Preferences.KEY_COLLAPSE_LONG_OPEN_THREADS);
		add(context, entries, Screen.CONTENTS, R.string.contents);
		add(context, entries, Screen.MEDIA, R.string.media);
		add(context, entries, Screen.AUTOHIDE, R.string.autohide);
		add(context, entries, Screen.ABOUT, R.string.about);
		add(context, entries, Screen.SHORTCUT, R.string.custom_application_shortcut);
		add(context, entries, Screen.ACCESSIBILITY, R.string.accessibility);

		add(context, entries, Screen.GENERAL, R.string.language, 0, Preferences.KEY_LOCALE);
		add(context, entries, Screen.GENERAL, R.string.date_format, 0, Preferences.KEY_DISPLAY_DATE_FORMAT);
		add(context, entries, Screen.GENERAL, R.string.close_pages, R.string.close_pages__summary,
				Preferences.KEY_CLOSE_ON_BACK);
		add(context, entries, Screen.GENERAL, R.string.restore_pages, R.string.restore_pages__summary,
				Preferences.KEY_RESTORE_PAGES);
		add(context, entries, Screen.GENERAL, R.string.remember_history, 0, Preferences.KEY_REMEMBER_HISTORY);
		add(context, entries, Screen.GENERAL, R.string.merge_pages, R.string.merge_pages__summary,
				Preferences.KEY_MERGE_CHANS);
		add(context, entries, Screen.GENERAL, R.string.internal_browser, R.string.internal_browser__sumamry,
				Preferences.KEY_INTERNAL_BROWSER);
		add(context, entries, Screen.GENERAL, R.string.private_browser, R.string.private_browser__summary,
				Preferences.KEY_PRIVATE_BROWSER);

		add(context, entries, Screen.TOOLBAR_TITLE, R.string.toolbar_title_sizes,
				R.string.toolbar_title_sizes__summary, null);
		add(context, entries, Screen.POST_LIST, R.string.thread_gallery_button,
				R.string.thread_gallery_button__summary, Preferences.KEY_THREAD_GALLERY_BUTTON);
		add(context, entries, Screen.TOOLBAR_TITLE, R.string.toolbar_title_customization,
				R.string.toolbar_title_customization__summary, Preferences.KEY_TOOLBAR_TITLE_CUSTOMIZATION);
		add(context, entries, Screen.TOOLBAR_TITLE, R.string.toolbar_title_adaptive,
				R.string.toolbar_title_sizes_description, Preferences.KEY_TOOLBAR_ADAPTIVE_TITLE);
		add(context, entries, Screen.TOOLBAR_TITLE, R.string.toolbar_title_hyphenation,
				R.string.toolbar_title_hyphenation__summary, Preferences.KEY_TOOLBAR_TITLE_HYPHENATION);
		add(context, entries, Screen.TOOLBAR_TITLE, R.string.toolbar_title_size_normal);
		add(context, entries, Screen.TOOLBAR_TITLE, R.string.toolbar_title_size_minimum);
		add(context, entries, Screen.TOOLBAR_TITLE, R.string.toolbar_title_size_step);
		add(context, entries, Screen.TOOLBAR_TITLE, R.string.toolbar_title_size_compact);
		add(context, entries, Screen.FORUMS, R.string.forum_reddit, R.string.reddit_public_web_reader__summary,
				Preferences.KEY_REDDIT_WEB_READER_ENABLED);
		add(context, entries, Screen.REDDIT, R.string.reddit_sign_in,
				R.string.reddit_sign_in__summary, null);
		add(context, entries, Screen.REDDIT, R.string.reddit_my_communities,
				R.string.reddit_my_communities_summary, null);
		add(context, entries, Screen.REDDIT, R.string.open_reddit_web_reader,
				R.string.reddit_public_web_reader__summary, null);
		add(context, entries, Screen.REDDIT, R.string.reddit_slooop_style,
				R.string.reddit_slooop_style__summary, Preferences.KEY_REDDIT_WEB_READER_STYLE);
		add(context, entries, Screen.REDDIT, R.string.reddit_board_style,
				R.string.reddit_board_style__summary, Preferences.KEY_REDDIT_BOARD_STYLE);
		add(context, entries, Screen.MEDIA_PLAYER, R.string.hardware_video_acceleration,
				R.string.hardware_video_acceleration__summary, Preferences.KEY_HARDWARE_VIDEO_ACCELERATION);
		add(context, entries, Screen.EXPERIMENTAL, R.string.s24_ultra_oneui9_toolbar_fix,
				R.string.s24_ultra_oneui9_toolbar_fix_summary, Preferences.KEY_S24_ULTRA_ONEUI9_TOOLBAR_FIX);
		addExperimentalToggle(context, entries, ExperimentalPreferenceDescriptors.lenovoTb375fcBackFix());
		addExperimentalToggle(context, entries, ExperimentalPreferenceDescriptors.onePlusLe2101BackFix());
		addExperimentalToggle(context, entries, ExperimentalPreferenceDescriptors.adaptiveWatcher());
		addExperimentalToggle(context, entries, ExperimentalPreferenceDescriptors.cachedMediaGallery());
		addExperimentalToggle(context, entries, ExperimentalPreferenceDescriptors.pixel8Android17VideoFix());
		addExperimentalToggle(context, entries, ExperimentalPreferenceDescriptors.playerPreviewSpeedTypography());
		add(context, entries, Screen.DIAGNOSTICS, R.string.crash_report_prompt_enabled,
				R.string.crash_report_prompt_summary, Preferences.KEY_CRASH_REPORT_PROMPTS);
		add(context, entries, Screen.CRASH_REPORTS, R.string.crash_reports_saved, R.string.crash_reports_saved_summary, null);
		add(context, entries, Screen.DIAGNOSTICS, R.string.crash_test_title, R.string.crash_test_summary, null);
		add(context, entries, Screen.DIAGNOSTICS, R.string.settings_diagnostics, R.string.settings_diagnostics_summary, null);
		add(context, entries, Screen.MEDIA_IMAGES, R.string.open_configured_attachment_folder,
				R.string.open_configured_attachment_folder__summary,
				Preferences.KEY_OPEN_CONFIGURED_ATTACHMENT_FOLDER);
		add(context, entries, Screen.POST_LIST, R.string.swipe_reply,
				R.string.swipe_reply__summary, Preferences.KEY_SWIPE_REPLY);
		add(context, entries, Screen.POST_LIST, R.string.swipe_reply_in_replies, 0,
				Preferences.KEY_SWIPE_REPLY_IN_REPLIES);
		if (BuildConfig.ENABLE_LOCAL_TRANSLATION) {
			add(context, entries, Screen.OFFLINE_TRANSLATION, R.string.persistent_translation_cache,
					R.string.persistent_translation_cache_summary, Preferences.KEY_PERSISTENT_TRANSLATION_CACHE);
			add(context, entries, Screen.OFFLINE_TRANSLATION, R.string.local_translation,
					R.string.local_translation_entry_summary, Preferences.KEY_LOCAL_TRANSLATION);
			add(context, entries, Screen.OFFLINE_TRANSLATION, R.string.translation_native_language, 0,
					Preferences.KEY_TRANSLATION_NATIVE_LANGUAGE);
			add(context, entries, Screen.OFFLINE_TRANSLATION, R.string.translation_engine, 0,
					Preferences.KEY_TRANSLATION_ENGINE);
			add(context, entries, Screen.OFFLINE_TRANSLATION, R.string.translation_automatic,
					R.string.translation_automatic__summary, Preferences.KEY_TRANSLATION_AUTO);
			add(context, entries, Screen.OFFLINE_TRANSLATION, R.string.translation_language_package);
			add(context, entries, Screen.OFFLINE_TRANSLATION, R.string.clear_translation_cache);
		}
		add(context, entries, Screen.GESTURES, R.string.video_zoom_gestures,
				R.string.video_zoom_gestures__summary, Preferences.KEY_VIDEO_ZOOM_GESTURES);
		add(context, entries, Screen.REPLY_NOTIFICATIONS, R.string.replies_and_notifications, R.string.replies_and_notifications_entry_summary, null);
		add(context, entries, Screen.REPLY_NOTIFICATIONS, R.string.highlight_my_posts,
				0, Preferences.KEY_SHOW_MY_POSTS);
		add(context, entries, Screen.REPLY_NOTIFICATIONS, R.string.track_replies,
				R.string.reply_history_search, Preferences.KEY_TRACK_MY_POSTS);
		if (Preferences.isTrackMyPostsEnabled()) {
			add(context, entries, Screen.REPLY_NOTIFICATIONS, R.string.reply_method,
					ReplyPushManager.isSupported() ? R.string.reply_search_methods : R.string.reply_search_local, null);
			add(context, entries, Screen.REPLY_NOTIFICATIONS, R.string.reply_advanced, R.string.reply_advanced_summary, null);
			if (Preferences.isTrackedRepliesLocalCheckEnabled()) {
				add(context, entries, Screen.REPLY_ADVANCED, R.string.tracked_replies_refresh_interval, 0,
						Preferences.KEY_TRACKED_REPLIES_REFRESH_INTERVAL);
			}
			add(context, entries, Screen.REPLY_NOTIFICATIONS, R.string.reply_sources, R.string.reply_search_sources, null);
			if (Preferences.getReplyAlertTargets() != ReplyNotificationTargets.NONE) {
				add(context, entries, Screen.REPLY_ADVANCED, R.string.reply_filter, R.string.reply_search_sources, null);
				add(context, entries, Screen.REPLY_ADVANCED, R.string.reply_push_quiet_hours);
				if (Preferences.isReplyPushQuietHoursEnabled()) {
					add(context, entries, Screen.REPLY_QUIET, R.string.reply_push_quiet_hours_start);
					add(context, entries, Screen.REPLY_QUIET, R.string.reply_push_quiet_hours_end);
				}
			}
			if (ReplyPushManager.isSupported() && Preferences.isReplyPushEnabled()) {
				add(context, entries, Screen.REPLY_ADVANCED, R.string.reply_push_installation, R.string.reply_search_server, null);
				add(context, entries, Screen.REPLY_REGISTRATION, R.string.reply_push_reset_identity);
			}
		}
		add(context, entries, Preferences.isTrackMyPostsEnabled() ? Screen.REPLY_ADVANCED : Screen.REPLY_NOTIFICATIONS, R.string.reply_erase);
		add(context, entries, Screen.DIAGNOSTICS, R.string.network_activity_title, R.string.network_activity_summary, null);
		add(context, entries, Screen.DIAGNOSTICS, R.string.video_diagnostics_start,
				R.string.app_diagnostics_summary, null);
		add(context, entries, Screen.APPEARANCE, R.string.wallpaper_background,
				R.string.wallpaper_background__summary, Preferences.KEY_WALLPAPER_ENABLED);
		add(context, entries, Screen.COMBINED_FEEDS, R.string.configure_combined_feeds,
				R.string.configure_combined_feeds__summary, null);

		add(context, entries, Screen.INTERFACE, R.string.application_name, 0, Preferences.KEY_APPLICATION_NAME);
		add(context, entries, Screen.INTERFACE, R.string.application_logo);
		add(context, entries, Screen.APPEARANCE, R.string.thumbnail_scale, 0, Preferences.KEY_THUMBNAILS_SCALE);
		add(context, entries, Screen.APPEARANCE, R.string.crop_thumbnails, R.string.crop_thumbnails__summary,
				Preferences.KEY_CUT_THUMBNAILS);
		add(context, entries, Screen.APPEARANCE, R.string.active_scrollbar, 0, Preferences.KEY_ACTIVE_SCROLLBAR);
		add(context, entries, Screen.APPEARANCE, R.string.scroll_thread_when_scrolling_gallery, 0,
				Preferences.KEY_SCROLL_THREAD_GALLERY);
		add(context, entries, Screen.APPEARANCE, R.string.themes);
		add(context, entries, Screen.APPEARANCE, R.string.automatic_day_night_themes,
				R.string.automatic_day_night_themes__summary, Preferences.KEY_AUTOMATIC_DAY_NIGHT_THEME);
		add(context, entries, Screen.APPEARANCE, R.string.day_theme, 0, Preferences.KEY_DAY_THEME);
		add(context, entries, Screen.APPEARANCE, R.string.night_theme, 0, Preferences.KEY_NIGHT_THEME);
		if (BuildConfig.ENABLE_PREDICTIVE_BACK) {
			add(context, entries, Screen.BACK_GESTURES, R.string.gesture_controls,
					R.string.predictive_back_settings_summary, null);
			add(context, entries, Screen.BACK_GESTURES, R.string.predictive_back_title,
					R.string.predictive_back_settings_summary, null);
			add(context, entries, Screen.BACK_GESTURES, R.string.posting_back_single_gesture,
					R.string.posting_back_single_gesture_summary, Preferences.KEY_POSTING_BACK_SINGLE_GESTURE);
		}
		add(context, entries, Screen.GESTURES, R.string.gesture_controls, R.string.gesture_controls__summary, null);
		add(context, entries, Screen.NAVIGATION_DRAWER, R.string.headers_order, 0, Preferences.KEY_PAGES_LIST);
		add(context, entries, Screen.NAVIGATION_DRAWER, R.string.initial_position, 0, Preferences.KEY_DRAWER_INITIAL_POSITION);
		add(context, entries, Screen.INTERFACE, R.string.paged_board_navigation,
				R.string.paged_board_navigation__summary, Preferences.KEY_PAGE_BY_PAGE);
		add(context, entries, Screen.AUTOHIDE_SETTINGS, R.string.remove_hidden_threads,
				R.string.remove_hidden_threads__summary, Preferences.KEY_REMOVE_HIDDEN_THREADS);
		add(context, entries, Screen.INTERFACE, R.string.hide_threads_with_swipe, 0,
				Preferences.KEY_HIDE_THREADS_WITH_SWIPE);
		addWithAlias(context, entries, Screen.THREAD_NAVIGATION, R.string.scroll_arrows_position,
				R.string.scroll_arrows_summary, Preferences.KEY_THREAD_QUICK_NAVIGATION, R.string.thread_quick_navigation);
		add(context, entries, Screen.THREAD_NAVIGATION, R.string.thread_quick_navigation_transparency,
				0, Preferences.KEY_THREAD_QUICK_NAVIGATION_TRANSPARENCY);
		add(context, entries, Screen.AUTOHIDE_SETTINGS, R.string.remove_hidden_posts, R.string.remove_hidden_posts__summary,
				Preferences.KEY_REMOVE_HIDDEN_POSTS);
		add(context, entries, Screen.APPEARANCE, R.string.display_post_year, 0, Preferences.KEY_DISPLAY_POST_YEAR);
		add(context, entries, Screen.POST_LIST, R.string.hide_thread_title, R.string.hide_thread_title__summary,
				Preferences.KEY_HIDE_THREAD_TITLE);
		addWithAlias(context, entries, Screen.POST_LIST, R.string.post_line_limit, R.string.post_line_limit_summary,
				Preferences.KEY_POST_MAX_LINES, R.string.max_lines_count);
		addWithAlias(context, entries, Screen.APPEARANCE, R.string.show_all_post_thumbnails,
				R.string.show_all_post_thumbnails_summary, Preferences.KEY_ALL_ATTACHMENTS, R.string.all_attachments);
		add(context, entries, Screen.POST_LIST, R.string.highlight_unread_posts, 0,
				Preferences.KEY_HIGHLIGHT_UNREAD);
		add(context, entries, Screen.POST_MARKS, R.string.post_marks_colors);
		add(context, entries, Screen.APPEARANCE, R.string.touch_feedback,
				R.string.touch_feedback_intensity, Preferences.KEY_TOUCH_FEEDBACK);
		add(context, entries, Screen.POPUP_APPEARANCE, R.string.popup_appearance,
				R.string.popup_appearance__summary, null);
		add(context, entries, Screen.APPEARANCE, R.string.rounded_dialogs, R.string.rounded_dialogs__summary,
				Preferences.KEY_ROUNDED_DIALOGS);
		add(context, entries, Screen.APPEARANCE, R.string.rounded_dialogs_radius, 0,
				Preferences.KEY_ROUNDED_DIALOGS_RADIUS);
		add(context, entries, Screen.POPUP_APPEARANCE, R.string.popup_color_style, 0,
				Preferences.KEY_POPUP_COLOR_MODE);
		add(context, entries, Screen.POPUP_APPEARANCE, R.string.popup_background_color, 0,
				Preferences.KEY_POPUP_BACKGROUND);
		add(context, entries, Screen.POPUP_APPEARANCE, R.string.popup_text_color, 0,
				Preferences.KEY_POPUP_FOREGROUND);
		add(context, entries, Screen.POPUP_APPEARANCE, R.string.popup_preview);
		add(context, entries, Screen.POST_LIST, R.string.advanced_search, R.string.advanced_search__summary,
				Preferences.KEY_ADVANCED_SEARCH);
		add(context, entries, Screen.APPEARANCE, R.string.display_post_icons, R.string.display_post_icons__summary,
				Preferences.KEY_DISPLAY_ICONS);
		add(context, entries, Screen.POSTING_APPEARANCE, R.string.posting_appearance,
				R.string.posting_appearance_summary, null);
		add(context, entries, Screen.POSTING_APPEARANCE, R.string.posting_editor_height,
				0, Preferences.KEY_POSTING_EDITOR_HEIGHT);
		add(context, entries, Screen.POSTING_APPEARANCE, R.string.posting_fixed_lines, 0,
				Preferences.KEY_POSTING_EDITOR_LINES);
		add(context, entries, Screen.POSTING_APPEARANCE, R.string.posting_hide_name,
				R.string.posting_hide_field_summary, Preferences.KEY_POSTING_HIDE_NAME);
		add(context, entries, Screen.POSTING_APPEARANCE, R.string.posting_hide_email,
				R.string.posting_hide_field_summary, Preferences.KEY_POSTING_HIDE_EMAIL);
		add(context, entries, Screen.POSTING_APPEARANCE, R.string.posting_hide_password,
				R.string.posting_hide_password_summary, Preferences.KEY_POSTING_HIDE_PASSWORD);
		add(context, entries, Screen.POSTING_APPEARANCE, R.string.posting_hide_subject,
				R.string.posting_hide_subject_summary, Preferences.KEY_POSTING_HIDE_SUBJECT);
		add(context, entries, Screen.POSTING_APPEARANCE, R.string.posting_preview,
				R.string.posting_preview_summary, null);
		add(context, entries, Screen.INTERFACE, R.string.huge_captcha, 0, Preferences.KEY_HUGE_CAPTCHA);

		add(context, entries, Screen.GESTURES, R.string.video_volume_gesture,
				R.string.video_volume_gesture__summary, Preferences.KEY_VIDEO_VOLUME_GESTURE);
		add(context, entries, Screen.GESTURES, R.string.video_volume_gesture_target, 0,
				Preferences.KEY_VIDEO_VOLUME_GESTURE_TARGET);
		add(context, entries, Screen.GESTURES, R.string.video_volume_gesture_sensitivity,
				R.string.video_volume_gesture_sensitivity__search_summary,
				Preferences.KEY_VIDEO_VOLUME_GESTURE_SENSITIVITY);
		add(context, entries, Screen.GESTURES, R.string.video_volume_gesture_area);
		add(context, entries, Screen.GESTURES, R.string.video_double_tap_seek,
				R.string.video_double_tap_seek__summary, Preferences.KEY_VIDEO_DOUBLE_TAP_SEEK);
		add(context, entries, Screen.GESTURES, R.string.video_double_tap_seek_interval, 0,
				Preferences.KEY_VIDEO_DOUBLE_TAP_SEEK_INTERVAL);

		add(context, entries, Screen.POST_MARKS, R.string.post_marks_color_source, 0,
				Preferences.KEY_POST_MARKS_COLOR_MODE);
		add(context, entries, Screen.POST_MARKS, R.string.user_posts_color, 0,
				Preferences.KEY_USER_POST_MARK_COLOR);
		add(context, entries, Screen.POST_MARKS, R.string.replies_to_me_color, 0,
				Preferences.KEY_REPLY_POST_MARK_COLOR);
		add(context, entries, Screen.POST_MARKS, R.string.reset_post_marks_colors,
				R.string.reset_post_marks_colors__summary, null);

		add(context, entries, Screen.CONTENTS, R.string.refresh_open_thread, 0,
				Preferences.KEY_AUTO_REFRESH_INTERVAL);
		add(context, entries, Screen.CONTENTS, R.string.cyclical_threads_refresh_mode, 0,
				Preferences.KEY_CYCLICAL_REFRESH);
		add(context, entries, Screen.FAVORITES, R.string.favorites, R.string.favorites_settings_summary, null);
		add(context, entries, Screen.FAVORITES, R.string.favorite_folders,
				R.string.favorite_folders_summary, Preferences.KEY_FAVORITE_FOLDERS);
		add(context, entries, Screen.FAVORITES, R.string.favorite_folder_manage);
		add(context, entries, Screen.FAVORITES, R.string.favorites_group_by_board,
				R.string.favorites_group_by_board_summary, Preferences.KEY_FAVORITES_GROUP_BY_BOARD);
		add(context, entries, Screen.FAVORITES, R.string.favorites_unread_first,
				R.string.favorites_unread_first_summary, Preferences.KEY_FAVORITES_UNREAD_FIRST);
		add(context, entries, Screen.FAVORITES, R.string.favorite_threads_order, 0,
				Preferences.KEY_FAVORITES_ORDER);
		add(context, entries, Screen.FAVORITES, R.string.add_thread_on_reply, 0,
				Preferences.KEY_FAVORITE_ON_REPLY);
		add(context, entries, Screen.FAVORITES, R.string.watch_initially, R.string.watch_initially__summary,
				Preferences.KEY_WATCHER_WATCH_INITIALLY);
		add(context, entries, Screen.FAVORITES, R.string.refresh_favorites, 0,
				Preferences.KEY_WATCHER_REFRESH_INTERVAL);
		add(context, entries, Screen.FAVORITES, R.string.background_reply_check,
				R.string.background_reply_check__summary, Preferences.KEY_BACKGROUND_REPLY_CHECK);
		add(context, entries, Screen.CONTENTS, R.string.wifi_only, R.string.reply_wifi_scope, Preferences.KEY_WATCHER_WIFI_ONLY);
		add(context, entries, Screen.FAVORITES, R.string.favorites_watcher);
		add(context, entries, Screen.CONTENTS, R.string.clear_cache);
		if (BuildConfig.ENABLE_EXPERIMENTAL_INTERFACE_MOTION) {
			add(context, entries, Screen.MATERIAL3_DESIGN, R.string.material3_design_settings,
					R.string.material3_design_settings_summary, null);
			add(context, entries, Screen.MATERIAL3_DESIGN, R.string.material3_enable_design,
					R.string.new_interface_motion_summary, Preferences.KEY_NEW_INTERFACE_MOTION);
			add(context, entries, Screen.MATERIAL3_DESIGN, R.string.material3_posting_form,
					R.string.material3_posting_form_summary, Preferences.KEY_NEW_POSTING_FORM);
			add(context, entries, Screen.MATERIAL3_DESIGN, R.string.material3_video_player,
					R.string.material3_video_player_summary, Preferences.KEY_NEW_VIDEO_PLAYER);
		}
		add(context, entries, Screen.POST_LIST, R.string.thread_toolbar_action,
				R.string.thread_toolbar_action__summary, Preferences.KEY_THREAD_TOOLBAR_ACTION);
		addExperimentalToggle(context, entries, ExperimentalPreferenceDescriptors.compactDialogs());
		add(context, entries, Screen.ATTACHMENT_GALLERY, R.string.attachment_gallery);
		add(context, entries, Screen.ATTACHMENT_GALLERY, R.string.attachment_gallery_use,
				R.string.attachment_gallery_summary, Preferences.KEY_ATTACHMENT_GALLERY);
		add(context, entries, Screen.ATTACHMENT_GALLERY, R.string.attachment_gallery_start, 0,
				Preferences.KEY_ATTACHMENT_GALLERY_START);
		add(context, entries, Screen.ATTACHMENT_GALLERY, R.string.attachment_gallery_downloads_view, 0,
				Preferences.KEY_ATTACHMENT_GALLERY_DOWNLOADS_VIEW);
		add(context, entries, Screen.ATTACHMENT_GALLERY, R.string.attachment_gallery_show_cached_media,
				R.string.attachment_gallery_show_cached_media_summary, Preferences.KEY_ATTACHMENT_GALLERY_CACHED_MEDIA);
		add(context, entries, Screen.ATTACHMENT_GALLERY, R.string.attachment_gallery_attach_side, 0,
				Preferences.KEY_ATTACHMENT_GALLERY_ATTACH_SIDE);
		add(context, entries, Screen.ATTACHMENT_GALLERY, R.string.attachment_gallery_cache_size, 0,
				Preferences.KEY_ATTACHMENT_THUMBNAILS_CACHE_SIZE);
		add(context, entries, Screen.ATTACHMENT_GALLERY, R.string.attachment_gallery_clear_cache,
				R.string.attachment_gallery_clear_cache_summary, null);
		add(context, entries, Screen.THREAD_FAB, R.string.thread_fab_menu,
				R.string.thread_fab_menu_summary, Preferences.KEY_THREAD_FAB_MENU);
		add(context, entries, Screen.THREAD_FAB, R.string.thread_fab_custom_order, R.string.thread_fab_order_summary,
				Preferences.KEY_THREAD_FAB_CUSTOM_ORDER);
		add(context, entries, Screen.THREAD_FAB, R.string.thread_fab_click, 0, Preferences.KEY_THREAD_FAB_CLICK);
		add(context, entries, Screen.THREAD_FAB, R.string.thread_fab_hold, 0, Preferences.KEY_THREAD_FAB_HOLD);
		add(context, entries, Screen.THREAD_FAB, R.string.thread_fab_refresh_long_press, 0,
				Preferences.KEY_THREAD_FAB_REFRESH_LONG_PRESS);
		for (Preferences.ThreadFabAction action : Preferences.ThreadFabAction.values()) {
			add(context, entries, Screen.THREAD_FAB, action.titleResId, 0, action.key);
		}
		addToggle(context, entries, Screen.MEDIA_GALLERY, ExperimentalPreferenceDescriptors.videoThumbnails());
		if (BuildConfig.ENABLE_VIDEO_COMPRESSION) {
			add(context, entries, Screen.VIDEO_COMPRESSION, R.string.compression_title, R.string.compression_summary, null);
			add(context, entries, Screen.VIDEO_COMPRESSION, R.string.compression_enabled, R.string.compression_enabled_summary,
					com.mishiranu.dashchan.media.compression.CompressionSettings.ENABLED);
			add(context, entries, Screen.VIDEO_COMPRESSION, R.string.compression_codec, 0,
					com.mishiranu.dashchan.media.compression.CompressionSettings.CODEC);
			add(context, entries, Screen.VIDEO_COMPRESSION, R.string.compression_engine, R.string.compression_engine_summary, null);
			add(context, entries, Screen.VIDEO_COMPRESSION, R.string.compression_always, R.string.compression_always_summary,
					com.mishiranu.dashchan.media.compression.CompressionSettings.ALWAYS);
			add(context, entries, Screen.VIDEO_COMPRESSION, R.string.compression_total_limit, 0,
					com.mishiranu.dashchan.media.compression.CompressionSettings.TOTAL_LIMIT);
			add(context, entries, Screen.VIDEO_COMPRESSION, R.string.compression_file_limit, 0,
					com.mishiranu.dashchan.media.compression.CompressionSettings.FILE_LIMIT);
			add(context, entries, Screen.VIDEO_COMPRESSION, R.string.compression_system_test);
		}
		add(context, entries, Screen.CONTENTS, R.string.thread_page_preload,
				R.string.thread_page_preload__summary, Preferences.KEY_THREAD_PAGE_PRELOAD);

		add(context, entries, Screen.VIDEO_PRELOAD, R.string.media_preload, R.string.media_preload_summary, null);
		add(context, entries, Screen.MEDIA_GALLERY, R.string.gallery, R.string.media_gallery_summary, null);
		add(context, entries, Screen.MEDIA_IMAGES, R.string.media_images_attachments,
				R.string.media_images_attachments_summary, null);
		add(context, entries, Screen.MEDIA_DOWNLOADS, R.string.downloads, R.string.media_downloads_summary, null);
		add(context, entries, Screen.MEDIA_PLAYER, R.string.video_player, R.string.media_video_player_summary, null);
		addWithAlias(context, entries, Screen.PLAYER_PANEL, R.string.video_panel_title,
				R.string.video_panel_wide, null, R.string.video_panel_seek);
		add(context, entries, Screen.MEDIA_PLAYER, R.string.playback_speed, R.string.playback_speed_settings__summary, null);
		if (BuildConfig.ENABLE_EXPERIMENTAL_INTERFACE_MOTION) {
			add(context, entries, Screen.PLAYER_BUTTONS, R.string.player_buttons_layout,
					R.string.player_buttons_layout_summary, null);
			add(context, entries, Screen.PLAYER_BUTTONS, R.string.player_buttons_per_row,
					R.string.player_buttons_help, null);
		}

		add(context, entries, Screen.MEDIA_IMAGES, R.string.load_thumbnails, 0, Preferences.KEY_LOAD_THUMBNAILS);
		add(context, entries, Screen.MEDIA_GALLERY, R.string.close_gallery_on_background_tap,
				R.string.close_gallery_on_background_tap__summary, Preferences.KEY_CLOSE_GALLERY_ON_BACKGROUND_TAP);
		add(context, entries, Screen.MEDIA_GALLERY, R.string.close_gallery_grid_on_background_tap,
				R.string.close_gallery_grid_on_background_tap__summary, Preferences.KEY_CLOSE_GALLERY_GRID_ON_BACKGROUND_TAP);
		add(context, entries, Screen.MEDIA_GALLERY, R.string.scroll_gallery_to_current_file,
				R.string.scroll_gallery_to_current_file__summary, Preferences.KEY_SCROLL_GALLERY_TO_CURRENT_FILE);
		add(context, entries, Screen.VIDEO_PRELOAD, R.string.load_nearest_image, 0, Preferences.KEY_IMAGE_PRELOAD);
		add(context, entries, Screen.MEDIA_IMAGES, R.string.image_editor,
				R.string.image_editor__summary, Preferences.KEY_IMAGE_EDITOR);
		add(context, entries, Screen.MEDIA_IMAGES, R.string.unique_hash, 0,
				Preferences.KEY_DEFAULT_ATTACHMENT_UNIQUE_HASH);
		add(context, entries, Screen.MEDIA_IMAGES, R.string.reencode_image, 0,
				Preferences.KEY_DEFAULT_ATTACHMENT_REENCODING);
		add(context, entries, Screen.MEDIA_IMAGES, R.string.remove_file_name, 0,
				Preferences.KEY_DEFAULT_ATTACHMENT_REMOVE_FILE_NAME);
		add(context, entries, Screen.MEDIA_IMAGES, R.string.remove_metadata, 0,
				Preferences.KEY_DEFAULT_ATTACHMENT_REMOVE_METADATA);
		add(context, entries, Screen.MEDIA_DOWNLOADS, R.string.detailed_file_name, R.string.detailed_file_name__summary,
				Preferences.KEY_DOWNLOAD_DETAIL_NAME);
		add(context, entries, Screen.MEDIA_DOWNLOADS, R.string.original_file_name, R.string.original_file_name__summary,
				Preferences.KEY_DOWNLOAD_ORIGINAL_NAME);
		add(context, entries, Screen.MEDIA_DOWNLOADS, R.string.download_directory);
		add(context, entries, Screen.MEDIA_DOWNLOADS, R.string.download_type_folders,
				R.string.download_type_folders_summary, Preferences.KEY_DOWNLOAD_TYPE_FOLDERS);
		add(context, entries, Screen.MEDIA_DOWNLOADS, R.string.download_folder_names,
				R.string.download_folder_names_summary, null);
		for (DownloadDirectoryPolicy.Type type : DownloadDirectoryPolicy.Type.values()) {
			add(context, entries, Screen.MEDIA_DOWNLOAD_FOLDERS, DownloadFoldersFragment.getTitleResId(type),
					R.string.download_folder_name_hint, type.preferenceKey);
		}
		add(context, entries, Screen.MEDIA_DOWNLOADS, R.string.if_file_already_exists, 0,
				Preferences.KEY_DOWNLOAD_CONFLICT_MODE);
		add(context, entries, Screen.MEDIA_DOWNLOADS, R.string.show_download_configuration_dialog, R.string.download_configuration_summary,
				Preferences.KEY_DOWNLOAD_SUBDIR);
		add(context, entries, Screen.MEDIA_DOWNLOADS, R.string.subdirectory_pattern, R.string.download_subdirectory_summary, Preferences.KEY_SUBDIR_PATTERN);
		add(context, entries, Screen.MEDIA_DOWNLOADS, R.string.notify_when_download_is_completed,
				R.string.notify_when_download_is_completed__summary, Preferences.KEY_NOTIFY_DOWNLOAD_COMPLETE);
		add(context, entries, Screen.MEDIA_PLAYER, R.string.use_built_in_video_player,
				R.string.use_built_in_video_player__summary, Preferences.KEY_USE_VIDEO_PLAYER);
		add(context, entries, Screen.MEDIA_PLAYER, R.string.start_videos_muted,
				R.string.start_videos_muted__summary, Preferences.KEY_VIDEO_START_MUTED);
		add(context, entries, Screen.MEDIA_PLAYER, R.string.remember_last_video_position,
				R.string.remember_last_video_position__summary, Preferences.KEY_REMEMBER_LAST_VIDEO_POSITION);
		add(context, entries, Screen.MEDIA_PLAYER, R.string.ignore_audio_focus,
				R.string.ignore_audio_focus__summary, Preferences.KEY_IGNORE_AUDIO_FOCUS);
		add(context, entries, Screen.MEDIA_PLAYER, R.string.video_audio_boost,
				R.string.video_audio_boost__summary, Preferences.KEY_VIDEO_AUDIO_BOOST);
		add(context, entries, Screen.MEDIA_PLAYER, R.string.video_audio_boost_level, 0,
				Preferences.KEY_VIDEO_AUDIO_BOOST_DB);
		add(context, entries, Screen.MEDIA_PLAYER, R.string.action_on_playback_completion, 0,
				Preferences.KEY_VIDEO_COMPLETION);
		add(context, entries, Screen.MEDIA_PLAYER, R.string.play_after_scroll, R.string.play_after_scroll__summary,
				Preferences.KEY_VIDEO_PLAY_AFTER_SCROLL);
		add(context, entries, Screen.MEDIA_PLAYER, R.string.seek_any_frame, R.string.seek_any_frame__summary,
				Preferences.KEY_VIDEO_SEEK_ANY_FRAME);
		add(context, entries, Screen.MEDIA_PLAYER, R.string.youtube_open_mode, 0,
				Preferences.KEY_YOUTUBE_OPEN_MODE);
		add(context, entries, Screen.MEDIA_PLAYER, R.string.video_picture_in_picture,
				R.string.video_picture_in_picture__summary, Preferences.KEY_VIDEO_PICTURE_IN_PICTURE);
		add(context, entries, Screen.MEDIA_PLAYER, R.string.video_picture_in_picture_auto,
				R.string.video_picture_in_picture_auto__summary, Preferences.KEY_VIDEO_PICTURE_IN_PICTURE_AUTO);
		add(context, entries, Screen.MEDIA_PLAYER, R.string.video_screen_off_action,
				R.string.video_screen_off_action__summary, Preferences.KEY_VIDEO_SCREEN_OFF_ACTION);
		add(context, entries, Screen.VIDEO_PRELOAD, R.string.video_preload_enable,
				R.string.video_preload_description, Preferences.KEY_VIDEO_PRELOAD);
		add(context, entries, Screen.VIDEO_PRELOAD, R.string.image_preload_enable,
				R.string.image_preload_description, Preferences.KEY_IMAGE_PRELOAD);
		add(context, entries, Screen.VIDEO_PRELOAD, R.string.video_preload_network, 0,
				Preferences.KEY_IMAGE_PRELOAD_NETWORK);
		add(context, entries, Screen.VIDEO_PRELOAD, R.string.image_preload_count, 0,
				Preferences.KEY_IMAGE_PRELOAD_COUNT);
		add(context, entries, Screen.VIDEO_PRELOAD, R.string.image_preload_size, 0,
				Preferences.KEY_IMAGE_PRELOAD_SIZE_MB);
		add(context, entries, Screen.VIDEO_PRELOAD, R.string.video_preload_network, 0,
				Preferences.KEY_VIDEO_PRELOAD_NETWORK);
		add(context, entries, Screen.VIDEO_PRELOAD, R.string.video_preload_count, 0,
				Preferences.KEY_VIDEO_PRELOAD_COUNT);
		add(context, entries, Screen.VIDEO_PRELOAD, R.string.video_preload_size, 0,
				Preferences.KEY_VIDEO_PRELOAD_SIZE_MB);
		add(context, entries, Screen.PLAYBACK_SPEED, R.string.enable_video_playback_speed_control,
				R.string.enable_video_playback_speed_control__summary, Preferences.KEY_VIDEO_PLAYBACK_SPEED_CONTROL);
		add(context, entries, Screen.PLAYBACK_SPEED, R.string.playback_speed_presets,
				R.string.playback_speed_presets__summary, Preferences.KEY_VIDEO_PLAYBACK_SPEED_PRESETS);
		add(context, entries, Screen.PLAYBACK_SPEED, R.string.custom_video_playback_speed,
				R.string.custom_video_playback_speed__summary, Preferences.KEY_VIDEO_CUSTOM_PLAYBACK_SPEED);
		add(context, entries, Screen.PLAYBACK_SPEED, R.string.video_hold_speed_enabled,
				R.string.video_hold_speed_enabled__summary, Preferences.KEY_VIDEO_HOLD_SPEED_ENABLED);
		add(context, entries, Screen.PLAYBACK_SPEED, R.string.video_hold_speed);
		add(context, entries, Screen.PLAYBACK_SPEED, R.string.remember_video_playback_speed,
				R.string.remember_video_playback_speed__summary, Preferences.KEY_REMEMBER_VIDEO_PLAYBACK_SPEED);
		add(context, entries, Screen.PLAYBACK_SPEED, R.string.persist_video_playback_speed,
				R.string.persist_video_playback_speed__summary, Preferences.KEY_PERSIST_VIDEO_PLAYBACK_SPEED);
		add(context, entries, Screen.MEDIA_PLAYER, R.string.attachment_video_preview,
				R.string.attachment_video_preview__summary, Preferences.KEY_ATTACHMENT_VIDEO_PREVIEW);
		add(context, entries, Screen.MEDIA, R.string.cache_size, 0, Preferences.KEY_CACHE_SIZE);
		add(context, entries, Screen.MEDIA, R.string.cache_browser, R.string.cache_browser_summary, null);
		add(context, entries, Screen.MEDIA, R.string.clear_cache);

		add(context, entries, Screen.ACCESSIBILITY, R.string.application_font, 0,
				Preferences.KEY_APPLICATION_FONT);
		add(context, entries, Screen.ACCESSIBILITY, R.string.font_catalog,
				R.string.font_catalog_open__summary, null);
		add(context, entries, Screen.ACCESSIBILITY, R.string.install_custom_font,
				R.string.install_custom_font__summary, null);
		add(context, entries, Screen.ACCESSIBILITY, R.string.delete_installed_font);
		add(context, entries, Screen.POST_TEXT_SIZES, R.string.post_text_sizes, R.string.post_text_sizes_summary, null);
		add(context, entries, Screen.POST_TEXT_SIZES, R.string.post_subject_text_size, 0, Preferences.KEY_SUBJECT_TEXT_SCALE);
		add(context, entries, Screen.POST_TEXT_SIZES, R.string.post_body_text_size, 0, Preferences.KEY_TEXT_SCALE);
		add(context, entries, Screen.POST_TEXT_SIZES, R.string.post_metadata_text_size, 0, Preferences.KEY_METADATA_TEXT_SCALE);
		add(context, entries, Screen.POST_TEXT_SIZES, R.string.settings_text_size, 0, Preferences.KEY_SETTINGS_TEXT_SCALE);
		add(context, entries, Screen.POST_TEXT_SIZES, R.string.drawer_text_size, R.string.history, Preferences.KEY_DRAWER_TEXT_SCALE);
		add(context, entries, Screen.ACCESSIBILITY, R.string.volume_buttons_text_scale,
				R.string.volume_buttons_text_scale__summary, Preferences.KEY_VOLUME_BUTTONS_TEXT_SCALE);
		add(context, entries, Screen.ACCESSIBILITY, R.string.video_right_hand_controls,
				R.string.video_right_hand_controls__summary, Preferences.KEY_VIDEO_RIGHT_HAND_CONTROLS);

		add(context, entries, Screen.ABOUT, R.string.statistics);
		add(context, entries, Screen.ABOUT, R.string.backup_data, R.string.backup_data__summary, null);
		add(context, entries, Screen.ABOUT, R.string.changelog);
		add(context, entries, Screen.ABOUT, R.string.privacy_policy);
		if (BuildConfig.ALLOW_APPLICATION_SELF_UPDATE) {
			if (BuildConfig.ALLOW_BETA_UPDATE_CHANNEL) {
				add(context, entries, Screen.ABOUT, R.string.update_channel, 0, Preferences.KEY_UPDATE_CHANNEL);
			}
			add(context, entries, Screen.ABOUT, R.string.automatic_update_check, 0,
					Preferences.KEY_UPDATE_AUTO_CHECK_ENABLED);
			add(context, entries, Screen.ABOUT, R.string.check_for_updates);
		}
		add(context, entries, Screen.ABOUT, R.string.project_author);
		add(context, entries, Screen.ABOUT, R.string.based_on_dashchan, R.string.based_on_dashchan__summary, null);
		add(context, entries, Screen.ABOUT, R.string.contact_email);
		add(context, entries, Screen.ABOUT, R.string.foss_licenses, R.string.foss_licenses__summary, null);

		addChanEntries(context, entries);

		Collections.sort(entries, (first, second) ->
				normalize(first.title).compareTo(normalize(second.title)));
		return entries;
	}

	public static List<Entry> search(List<Entry> entries, String query) {
		SettingsSearchMatcher.Query matcher = new SettingsSearchMatcher.Query(query);
		if (matcher.isEmpty()) return Collections.emptyList();
		ArrayList<Match> matches = new ArrayList<>();
		for (Entry entry : entries) {
			int score = matcher.score(entry.searchableText);
			if (score >= 0) matches.add(new Match(entry, score));
		}
		// Stable sort: preserve the existing title order within equal relevance.
		Collections.sort(matches, (first, second) -> Integer.compare(first.score, second.score));
		ArrayList<Entry> result = new ArrayList<>(matches.size());
		for (Match match : matches) result.add(match.entry);
		return result;
	}

	private static final class Match {
		final Entry entry;
		final int score;
		Match(Entry entry, int score) { this.entry = entry; this.score = score; }
	}

	private static String normalize(String value) { return SettingsSearchMatcher.normalize(value); }
}
