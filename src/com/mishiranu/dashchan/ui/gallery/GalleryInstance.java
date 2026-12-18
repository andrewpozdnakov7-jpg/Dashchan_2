package com.mishiranu.dashchan.ui.gallery;

import android.content.Context;
import android.util.Log;
import android.view.View;
import android.view.Window;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelStoreOwner;
import com.mishiranu.dashchan.content.model.GalleryItem;
import com.mishiranu.dashchan.ui.InstanceDialog;
import java.util.List;

public class GalleryInstance {
	public interface Flags {
		int LOCKED_USER = 0x00000001;
		int LOCKED_GRID = 0x00000002;
		int LOCKED_ERROR = 0x00000004;
	}

	public final Context context;
	public final Callback callback;
	public final int actionBarColor;

	public final String chanName;
	public final List<GalleryItem> galleryItems;
	public final String pictureInPictureRestoreToken;

	// Permanent event-only diagnostics: keep these events after navigation bugs are fixed.
	// Log indices/geometry only, never URLs, filenames or post contents.
	void logNavigation(String message) {
		Log.i("GalleryNavigation", "session=" + Integer.toHexString(System.identityHashCode(this))
				+ " " + message);
	}

	public GalleryInstance(Context context, Callback callback, int actionBarColor,
			String chanName, List<GalleryItem> galleryItems, String pictureInPictureRestoreToken) {
		this.context = context;
		this.callback = callback;
		this.actionBarColor = actionBarColor;
		this.chanName = chanName;
		this.galleryItems = galleryItems;
		this.pictureInPictureRestoreToken = pictureInPictureRestoreToken;
	}

	public static Callback getCallback(InstanceDialog.Provider provider) {
		return (Callback) provider.getParentFragment();
	}

	public interface Callback extends ViewModelStoreOwner {
		Window getWindow();
		default boolean isSoyjakPendingImage() { return false; }
		default void onStillImageReady(GalleryItem item) {}
		default View getGalleryToolbar() { return null; }
		FragmentManager getChildFragmentManager();

		void downloadGalleryItem(GalleryItem galleryItem);
		void downloadGalleryItems(List<GalleryItem> galleryItems);

		void modifyVerticalSwipeState(boolean ignoreIfGallery, float value);
		void updateTitle();
		boolean canRefreshGallery();
		void refreshGallery();

		void navigateGalleryOrFinish(boolean enableGalleryMode);
		default boolean deferPhotoSwipeClose(boolean down) { return false; }
		default boolean animatePhotoSwipeClose() { return false; }
		default void completePhotoSwipeClose() {}
		VideoPipActivity.GalleryRestoreData createPictureInPictureGalleryRestoreData();
		void setGalleryVisibleForPictureInPicture(boolean visible);
		void bringGalleryToForeground(Context context);
		void closeGallery();
		void navigatePageFromList(int position);
		void navigatePost(GalleryItem galleryItem, boolean manually, boolean force);

		boolean isAllowNavigatePostManually(boolean fromPager);

		void invalidateOptionsMenu();
		void setScreenOnFixed(boolean fixed);

		boolean isGalleryWindow();
		boolean isGalleryMode();

		boolean isSystemUiVisible();
		void modifySystemUiVisibility(int flag, boolean value);
		void toggleSystemUIVisibility(int flag);

		boolean isVideoFullscreen();
		void setVideoFullscreen(boolean fullscreen, boolean landscape);
	}
}
