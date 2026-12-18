package com.mishiranu.dashchan.ui.preference;

import android.os.Bundle;
import android.view.View;
import androidx.annotation.NonNull;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailCache;
import com.mishiranu.dashchan.ui.preference.core.PreferenceFragment;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.SharedPreferences;
import com.mishiranu.dashchan.widget.ClickableToast;

public class AttachmentGallerySettingsFragment extends PreferenceFragment {
	@Override
	protected SharedPreferences getPreferences() {
		return Preferences.PREFERENCES;
	}

	@Override
	public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
		super.onViewCreated(view, savedInstanceState);
		addCheck(true, Preferences.KEY_ATTACHMENT_GALLERY, Preferences.DEFAULT_ATTACHMENT_GALLERY,
				R.string.attachment_gallery_use, R.string.attachment_gallery_summary);
		Preferences.AttachmentGalleryStart[] starts = Preferences.AttachmentGalleryStart.values();
		addList(Preferences.KEY_ATTACHMENT_GALLERY_START, enumList(starts, start -> start.value),
				Preferences.DEFAULT_ATTACHMENT_GALLERY_START.value, R.string.attachment_gallery_start,
				enumResList(starts, start -> start.titleResId));
		Preferences.AttachmentGalleryDownloadsView[] views = Preferences.AttachmentGalleryDownloadsView.values();
		addList(Preferences.KEY_ATTACHMENT_GALLERY_DOWNLOADS_VIEW, enumList(views, mode -> mode.value),
				Preferences.DEFAULT_ATTACHMENT_GALLERY_DOWNLOADS_VIEW.value, R.string.attachment_gallery_downloads_view,
				enumResList(views, mode -> mode.titleResId));
		addCheck(true, Preferences.KEY_ATTACHMENT_GALLERY_CACHED_MEDIA, Preferences.DEFAULT_ATTACHMENT_GALLERY_CACHED_MEDIA,
				R.string.attachment_gallery_show_cached_media, R.string.attachment_gallery_show_cached_media_summary);
		addDependency(Preferences.KEY_ATTACHMENT_GALLERY_CACHED_MEDIA, Preferences.KEY_ATTACHMENT_GALLERY, true);
		Preferences.AttachmentGalleryAttachSide[] sides = Preferences.AttachmentGalleryAttachSide.values();
		addList(Preferences.KEY_ATTACHMENT_GALLERY_ATTACH_SIDE, enumList(sides, side -> side.value),
				Preferences.DEFAULT_ATTACHMENT_GALLERY_ATTACH_SIDE.value, R.string.attachment_gallery_attach_side,
				enumResList(sides, side -> side.titleResId));
		addDependency(Preferences.KEY_ATTACHMENT_GALLERY_START, Preferences.KEY_ATTACHMENT_GALLERY, true);
		addDependency(Preferences.KEY_ATTACHMENT_GALLERY_DOWNLOADS_VIEW, Preferences.KEY_ATTACHMENT_GALLERY, true);
		addDependency(Preferences.KEY_ATTACHMENT_GALLERY_ATTACH_SIDE, Preferences.KEY_ATTACHMENT_GALLERY, true);
		addSeek(Preferences.KEY_ATTACHMENT_THUMBNAILS_CACHE_SIZE, Preferences.DEFAULT_ATTACHMENT_THUMBNAILS_CACHE_SIZE,
				getString(R.string.attachment_gallery_cache_size), "%d MB", null,
				Preferences.MIN_CACHE_SIZE, Preferences.MAX_CACHE_SIZE, Preferences.STEP_CACHE_SIZE)
				.setOnAfterChangeListener(p -> ConcurrentUtils.PARALLEL_EXECUTOR.execute(
						CacheManager.getInstance()::trimAttachmentThumbnailsCache));
		addButton(R.string.attachment_gallery_clear_cache, R.string.attachment_gallery_clear_cache_summary)
				.setOnClickListener(preference -> {
					preference.setEnabled(false);
					ConcurrentUtils.PARALLEL_EXECUTOR.execute(() -> {
						boolean success = clearThumbnailCache();
						ConcurrentUtils.HANDLER.post(() -> {
							AttachmentGalleryThumbnailCache.onDiskCacheCleared();
							preference.setEnabled(true);
							if (getView() != null) {
								ClickableToast.show(success ? R.string.attachment_gallery_cache_cleared
										: R.string.attachment_gallery_cache_clear_failed);
							}
						});
					});
				});
	}

	private static boolean clearThumbnailCache() {
		try {
			return CacheManager.getInstance().eraseAttachmentThumbnailsCache();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		} catch (SecurityException e) {
			return false;
		}
	}

	@Override
	public void onViewStateRestored(Bundle savedInstanceState) {
		super.onViewStateRestored(savedInstanceState);
		((FragmentHandler) requireActivity()).setTitleSubtitle(getString(R.string.attachment_gallery), null);
	}
}
