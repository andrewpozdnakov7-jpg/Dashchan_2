package com.mishiranu.dashchan.content.security;

import static org.junit.Assert.*;
import org.junit.Test;

public class PrivacyResetPolicyTest {
	@Test public void localTreeCannotBeAVolumeRootOrContainTraversalSegments() {
		for (String id : new String[]{"primary:", "primary:.", "primary:..", "primary:Download/..",
				"primary:/Download", "primary:Download//nested", "primary:Download\\.."}) assertFalse(id, PrivacyResetPolicy.isSafeLocalTreeId(id));
		assertTrue(PrivacyResetPolicy.isSafeLocalTreeId("primary:Download/Slooop"));
		assertTrue(PrivacyResetPolicy.isSafeLocalTreeId("ABCD-1234:Pictures/.hidden"));
	}
	@Test public void downloadCleanupIsOptInAndNeverRetargetsNewOrUnavailableFolder() {
		assertNull(PrivacyResetPolicy.approvedDownloadTarget(null, "tree-A"));
		assertEquals("tree-A", PrivacyResetPolicy.approvedDownloadTarget("tree-A", "tree-B"));
		assertEquals("tree-A", PrivacyResetPolicy.approvedDownloadTarget("tree-A", null));
		assertEquals("tree-A", PrivacyResetPolicy.approvedDownloadTarget("tree-A", "tree-A"));
	}
	@Test public void appearanceSurvivesButPersonalValuesNeverDo() {
		for (String key : new String[]{"theme", "application_font", "text_scale", "experimental_new_posting_form",
				"posting_hide_email", "video_volume_gesture", "rounded_dialogs_radius"}) assertTrue(key, PrivacyResetPolicy.keepPreference(key));
		for (String key : new String[]{"dvach_proxy", "dvach_password", "dvach_domain", "dvach_user_authorization",
				"saved_last_video_position", "reply_push_installation_id", "captcha_solving", "reddit_communities",
				"my_boards", "settings_search_history", "some_future_account_key"}) assertFalse(key, PrivacyResetPolicy.keepPreference(key));
	}
	@Test public void playerButtonPlacementSurvivesWithoutAllowingArbitraryVideoPreferences() {
		assertTrue(PrivacyResetPolicy.keepPreference("video_buttons_layout_v1"));
		for (String key : new String[]{"video_buttons_layout_v2", "video_buttons_layout_v1_backup",
				"video_future_account_token", "video_proxy_password", "video_history", "saved_last_video_position"}) {
			assertFalse(key, PrivacyResetPolicy.keepPreference(key));
		}
	}
	@Test public void privacyAndDisplayRulesAreExactAndTyped() {
		for (String key : new String[]{"remember_history", "internal_browser", "private_browser",
				"data_retention_manual_downloads", "data_retention_manual_favorites", "data_retention_manual_archives",
				"experimental_compact_dialogs", "experimental_attachment_gallery", "video_tiktok_mode",
				"popup_toolbar_default_migrated", "cache_size_1gb_migrated", "posting_identity_hidden_migrated",
				"stable_media_defaults_v1_migrated", "device_compatibility_defaults_v1_migrated"}) {
			assertTrue(key, PrivacyResetPolicy.keepPreference(key));
			assertTrue(key, PrivacyResetPolicy.keepPreferenceValue(key, false));
			assertFalse(key, PrivacyResetPolicy.keepPreferenceValue(key, "private-fixture"));
		}
		assertTrue(PrivacyResetPolicy.keepPreferenceValue("data_retention_history", "5_minutes"));
		assertFalse(PrivacyResetPolicy.keepPreferenceValue("data_retention_history", "memory_only"));
		assertTrue(PrivacyResetPolicy.keepPreferenceValue("data_retention_translations", "memory_only"));
		assertTrue(PrivacyResetPolicy.keepPreferenceValue("video_panel_style_v1", "wide"));
		assertFalse(PrivacyResetPolicy.keepPreferenceValue("video_panel_style_v1", "unrecognized"));
		assertFalse(PrivacyResetPolicy.keepPreferenceValue("data_retention_media", "unrecognized"));
		for (String key : new String[]{"video_panel_style_v2", "data_retention_media_old_cache",
				"data_retention_future", "data_retention_manual_future", "attachment_gallery_last_album",
				"attachment_gallery_last_downloads_folder", "download_uri_tree", "saved_last_video_position"}) {
			assertFalse(key, PrivacyResetPolicy.keepPreference(key));
			assertFalse(key, PrivacyResetPolicy.keepPreferenceValue(key, true));
		}
	}

	@Test public void onlyThemesSurviveStorageCleanupIncludingRecoveryCopies() {
		for (String key : new String[]{"themes.json", "themes.backup.json", "themes.restore.json"}) assertTrue(PrivacyResetPolicy.keepStorageFile(key));
		for (String key : new String[]{"my-posts.json", "my-posts.backup.json", "drafts.restore.json", "favorites.json", "future.json"}) {
			assertFalse(PrivacyResetPolicy.keepStorageFile(key));
		}
	}
}
