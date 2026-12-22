package com.mishiranu.dashchan.ui.preference;

import androidx.annotation.StringRes;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;

/** Shared descriptions for media and experimental toggles; screens and search use the same availability. */
final class ExperimentalPreferenceDescriptors {
	static final class Toggle {
		final String key;
		final boolean defaultValue;
		final boolean available;
		@StringRes final int titleResId;
		@StringRes final int summaryResId;

		private Toggle(String key, boolean defaultValue, boolean available,
				int titleResId, int summaryResId) {
			this.key = key;
			this.defaultValue = defaultValue;
			this.available = available;
			this.titleResId = titleResId;
			this.summaryResId = summaryResId;
		}
	}

	private ExperimentalPreferenceDescriptors() {}

	static Toggle compactDialogs() {
		return new Toggle(Preferences.KEY_COMPACT_DIALOGS, Preferences.DEFAULT_COMPACT_DIALOGS,
				true, R.string.compact_dialogs, R.string.compact_dialogs_summary);
	}

	static Toggle pixel8Android17VideoFix() {
		return new Toggle(Preferences.KEY_PIXEL_8_ANDROID_17_VIDEO_FIX, Preferences.DEFAULT_PIXEL_8_ANDROID_17_VIDEO_FIX,
				true, R.string.pixel_8_android_17_video_fix, R.string.pixel_8_android_17_video_fix_summary);
	}

	static Toggle lenovoTb375fcBackFix() {
		return new Toggle(Preferences.KEY_LENOVO_TB375FC_BACK_FIX, Preferences.DEFAULT_LENOVO_TB375FC_BACK_FIX,
				true, R.string.lenovo_tb375fc_back_fix, R.string.lenovo_tb375fc_back_fix_summary);
	}

	static Toggle onePlusLe2101BackFix() {
		return new Toggle(Preferences.KEY_ONEPLUS_LE2101_BACK_FIX, Preferences.DEFAULT_ONEPLUS_LE2101_BACK_FIX,
				true, R.string.oneplus_le2101_back_fix, R.string.oneplus_le2101_back_fix_summary);
	}

	static Toggle adaptiveWatcher() {
		return new Toggle(Preferences.KEY_ADAPTIVE_WATCHER, Preferences.DEFAULT_ADAPTIVE_WATCHER,
				true, R.string.adaptive_watcher, R.string.adaptive_watcher_summary);
	}

	static Toggle cachedMediaGallery() {
		return new Toggle(Preferences.KEY_CACHED_MEDIA_GALLERY, Preferences.DEFAULT_CACHED_MEDIA_GALLERY,
				true, R.string.cached_media_gallery, R.string.cached_media_gallery_summary);
	}

	static Toggle playerPreviewSpeedTypography() {
		return new Toggle(Preferences.KEY_PLAYER_PREVIEW_SPEED_TYPOGRAPHY,
				Preferences.DEFAULT_PLAYER_PREVIEW_SPEED_TYPOGRAPHY, BuildConfig.ENABLE_EXPERIMENTAL_INTERFACE_MOTION,
				R.string.player_preview_speed_typography, R.string.player_preview_speed_typography_summary);
	}

	static Toggle videoThumbnails() {
		return new Toggle(Preferences.KEY_UPDATE_VIDEO_THUMBNAILS, Preferences.DEFAULT_UPDATE_VIDEO_THUMBNAILS,
				true, R.string.update_video_thumbnails, R.string.update_video_thumbnails_summary);
	}
}
