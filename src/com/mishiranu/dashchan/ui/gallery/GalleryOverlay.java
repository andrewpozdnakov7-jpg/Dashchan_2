package com.mishiranu.dashchan.ui.gallery;

import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import android.app.ActionBar;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Pair;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import chan.content.Chan;
import com.mishiranu.dashchan.content.storage.SoyjakPendingMediaStorage;
import com.mishiranu.dashchan.util.NavigationUtils;
import chan.util.CommonUtils;
import chan.util.StringUtils;
import com.mishiranu.dashchan.C;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.CachedMedia;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.model.GalleryItem;
import com.mishiranu.dashchan.content.service.DownloadService;
import com.mishiranu.dashchan.graphics.GalleryBackgroundDrawable;
import com.mishiranu.dashchan.ui.posting.photo.PhotoFileOptionsSheet;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryScrubber;
import com.mishiranu.dashchan.media.VideoDiagnostics;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.ui.MainActivity;
import com.mishiranu.dashchan.ui.MainNavigationIntent;
import com.mishiranu.dashchan.util.AndroidUtils;
import com.mishiranu.dashchan.util.AnimationUtils;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.FlagUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.InsetsLayout;
import com.mishiranu.dashchan.widget.SoyjakPendingMediaNotice;
import com.mishiranu.dashchan.widget.ThemeEngine;
import com.mishiranu.dashchan.widget.ViewFactory;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.ui.navigator.PageFragment;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class GalleryOverlay extends DialogFragment implements GalleryDialog.Callback, GalleryInstance.Callback,
		MenuProvider {
	public interface AttachmentGalleryOrigin {
		ImageView findAttachmentThumbnail(String key);
		void finishVideoOpeningAnimation(String key);
	}

	public interface DraftPhotoOrigin extends AttachmentGalleryOrigin {
		int getDraftPhotoThumbnailBottomInset(String key);
		PhotoFileOptionsSheet createDraftPhotoOptions(android.app.Activity owner, String key, Runnable closed);

		@Override default void finishVideoOpeningAnimation(String key) {}
	}

	private PhotoFileOptionsSheet draftPhotoOptions;

	private static final String EXTRA_PIP_WINDOW_RETIRED = "pipWindowRetired";
	public enum NavigatePostMode {DISABLED, MANUALLY, ENABLED}

	private static final String EXTRA_URI = "uri";
	private static final String EXTRA_FILE_NAME = "fileName";
	private static final String EXTRA_ATTACHMENT_VIDEO_KEY = "attachmentVideoKey";
	private static final String EXTRA_ATTACHMENT_IMAGE_KEY = "attachmentImageKey";
	private static final String EXTRA_DRAFT_PHOTO = "draftPhoto";
	private static final String EXTRA_SOYJAK_PENDING_IMAGE = "soyjakPendingImage";
	private static final String EXTRA_CHAN_NAME = "chanName";
	private static final String EXTRA_IMAGE_INDEX = "imageIndex";
	private static final String EXTRA_THREAD_TITLE = "threadTitle";
	private static final String EXTRA_NAVIGATE_POST_MODE = "navigatePostMode";
	private static final String EXTRA_INITIAL_GALLERY_MODE = "initialGalleryMode";
	private static final String EXTRA_PIP_RESTORE_TOKEN = "pipRestoreToken";

	private static final String EXTRA_POSITION = "position";
	private static final String EXTRA_RESTORE = "restoreSnapshot";
	private static final String EXTRA_FILTER = "restoreFilter";
	private static final String EXTRA_SORT = "restoreSort";
	private static final String EXTRA_ATTACHMENT = "restoreAttachment";
	private static final String EXTRA_GRID_POSITION = "restoreGridPosition";
	private static final String EXTRA_GRID_VIEWPORT = "restoreGridViewport";
	private static final String EXTRA_SELECTED = "selected";
	private static final String EXTRA_GALLERY_WINDOW = "galleryWindow";
	private static final String EXTRA_GALLERY_MODE = "galleryMode";
	private static final String EXTRA_SYSTEM_UI_VISIBILITY = "systemUiVisibility";
	private static final String EXTRA_VIDEO_FULLSCREEN = "videoFullscreen";
	private static final String EXTRA_VIDEO_FULLSCREEN_PREVIOUS_ORIENTATION = "videoFullscreenPreviousOrientation";
	private static final String EXTRA_VIDEO_FULLSCREEN_PREVIOUS_SYSTEM_UI_FLAGS =
			"videoFullscreenPreviousSystemUiFlags";
	private static final String EXTRA_VIDEO_FULLSCREEN_REQUESTED_ORIENTATION =
			"videoFullscreenRequestedOrientation";
	private static final String FILTER_ALL = "all";
	private static final String FILTER_PICTURES = "pictures";
	private static final String FILTER_GIF = "gif";
	private static final String FILTER_VIDEO = "video";

	private enum GallerySort {
		POST_ORDER, NEWEST_FIRST, LARGEST_FIRST, SMALLEST_FIRST, HIGHEST_RESOLUTION, OLDEST_FIRST
	}

	private List<GalleryItem> queuedGalleryItems;
	private List<GalleryItem> allGalleryItems;
	private WeakReference<View> queuedFromView;
	private String queuedPictureInPictureRestoreToken;
	private VideoPipActivity.GalleryRestoreData queuedPictureInPictureRestoreData;

	private InsetsLayout rootView;
	private GalleryMotionController galleryMotion;
	private final GallerySwipeChrome swipeChrome = new GallerySwipeChrome();
	private boolean modernPhotoOpening;
	private boolean photoSwipeClosePending;
	private GalleryDialog photoSwipeWindow;
	private final Runnable photoSwipeOwner = this::completePhotoSwipeClose;
	private GalleryInstance instance;
	private PagerUnit pagerUnit;
	private GalleryItem shareMenuTarget;
	private GalleryStateViewModel galleryState;
	private GalleryViewportViewModel viewportState;
	private android.os.CancellationSignal restoreSignal;
	private Bundle restorationState;
	private boolean restoreUnavailable;
	private ListUnit listUnit;
	private AttachmentGalleryScrubber cachedMediaScrubber;
	private Bundle pendingDialogState;
	private GalleryDialog initializedDialog;
	private ViewTreeObserver restoreDrawObserver;
	private ViewTreeObserver.OnPreDrawListener restoreDrawListener;
	private View windowFocusView;
	private View.OnFocusChangeListener windowFocusListener;
	private Runnable pendingSystemUiFlags;

	private boolean galleryWindow;
	private boolean galleryMode;
	private boolean hiddenForPictureInPicture;
	private boolean retirePictureInPictureGallery;
	private final com.mishiranu.dashchan.widget.PredictiveBackMotion predictiveBackMotion =
			new com.mishiranu.dashchan.widget.PredictiveBackMotion();
	private GalleryDialog predictiveBackDialog;
	private com.mishiranu.dashchan.widget.PredictiveTransition photoBack;
	private GalleryReturnTargets predictiveSources;

	@Override public void onStillImageReady(GalleryItem item) {
		if (predictiveSources == null || item == null || instance == null) return;
		Uri uri = item.getFileUri(Chan.get(instance.chanName));
		com.mishiranu.dashchan.widget.AttachmentView target = predictiveSources.resolve(uri != null ? uri.toString() : null);
		if (target != null) target.refreshGroupedPreview();
	}
	private GalleryItem backGestureItem;
	private int backGestureIndex;
	private com.mishiranu.dashchan.widget.PhotoView backGesturePhoto;
	private View backGestureVideo;
	private boolean galleryBackGestureStarted, galleryBackGestureAborted, predictiveBackDismissPending;
	private boolean backGestureGrid, backGestureWindow, backGestureFullscreen, backGestureLocalAction;
	private boolean backGesturePhotoClosePending;
	private int backGestureLocalKind;
	private Object backGestureLocalOwner;
	private Runnable backGestureShowcase;
	private CornerAnimator cornerAnimator;
	private String galleryFilter = FILTER_ALL;
	private GallerySort gallerySort = GallerySort.POST_ORDER;
	private Runnable cancelGalleryRefresh;
	private boolean galleryRefreshing;
	private final Runnable galleryRefreshTimeout = () -> {
		if (galleryRefreshing) {
			endGalleryRefresh();
			ClickableToast.show(R.string.gallery_refresh_failed);
		}
	};

	private PageFragment getGalleryRefreshSource() {
		if (instance == null || allGalleryItems == null || allGalleryItems.isEmpty()
				|| !(getActivity() instanceof MainActivity) || getNavigatePostMode() == NavigatePostMode.DISABLED) return null;
		GalleryItem first = allGalleryItems.get(0);
		if (first.threadNumber == null) return null;
		for (GalleryItem item : allGalleryItems) {
			if (!java.util.Objects.equals(first.boardName, item.boardName)
					|| !java.util.Objects.equals(first.threadNumber, item.threadNumber)) return null;
		}
		return ((MainActivity) getActivity()).getGalleryRefreshSource(instance.chanName,
				first.boardName, first.threadNumber);
	}

	@Override
	public boolean canRefreshGallery() { return getGalleryRefreshSource() != null; }

	private void endGalleryRefresh() {
		galleryRefreshing = false;
		ConcurrentUtils.HANDLER.removeCallbacks(galleryRefreshTimeout);
		if (cancelGalleryRefresh != null) cancelGalleryRefresh.run();
		cancelGalleryRefresh = null;
		if (listUnit != null) listUnit.setRefreshBusy(false);
		invalidateOptionsMenu();
	}

	@Override
	public void refreshGallery() {
		if (galleryRefreshing) return;
		PageFragment source = getGalleryRefreshSource();
		if (source == null) {
			endGalleryRefresh();
			ClickableToast.show(R.string.gallery_refresh_unavailable);
			return;
		}
		galleryRefreshing = true;
		listUnit.setRefreshBusy(true);
		instance.logNavigation("refresh_start count=" + allGalleryItems.size());
		ConcurrentUtils.HANDLER.postDelayed(galleryRefreshTimeout, 120000);
		cancelGalleryRefresh = source.refreshGallery((items, newPosts, error) -> {
			if (!galleryRefreshing || instance == null) return;
			endGalleryRefresh();
			if (error != null) {
				instance.logNavigation("refresh_failed");
				ClickableToast.show(error);
				return;
			}
			Chan chan = Chan.get(instance.chanName);
			Map<String, GalleryItem> merged = new LinkedHashMap<>();
			for (GalleryItem item : allGalleryItems) merged.put(galleryItemKey(item, chan), item);
			int added = 0;
			for (GalleryItem item : items) {
				String key = galleryItemKey(item, chan);
				if (!merged.containsKey(key)) {
					merged.put(key, item);
					added++;
				}
			}
			// Keep existing objects, including an open attachment deleted remotely. Refresh
			// must not destroy the player's surface or turn a deletion into an index jump.
			if (added > 0) {
				allGalleryItems = new ArrayList<>(merged.values());
				allGalleryItems.sort((a, b) -> a.postNumber != null && b.postNumber != null
						? a.postNumber.compareTo(b.postNumber) : 0);
				galleryState.restoreToken = GalleryRestoreStore.save(instance.chanName, allGalleryItems);
				applyGalleryFilter(galleryFilter, gallerySort, true);
			}
			instance.logNavigation("refresh_complete media=" + added + " posts=" + newPosts);
			galleryState.refreshKnownPosts = source.getGalleryPostNumbers();
			ClickableToast.show(getString(R.string.gallery_refresh_result, added, newPosts));
		}, galleryState.refreshKnownPosts);
		if (cancelGalleryRefresh == null && galleryRefreshing) {
			endGalleryRefresh();
			ClickableToast.show(R.string.gallery_refresh_unavailable);
		}
		invalidateOptionsMenu();
	}

	private static String galleryItemKey(GalleryItem item, Chan chan) {
		return item.postNumber + "|" + item.getFileUri(chan);
	}

	private String viewportScope() {
		// Do not mix standalone files or galleries spanning different threads.
		if (allGalleryItems == null || allGalleryItems.isEmpty()
				|| AndroidUtils.getParcelable(requireArguments(), EXTRA_URI, Uri.class) != null) return null;
		GalleryItem first = allGalleryItems.get(0);
		if (first.threadNumber == null) return null;
		for (GalleryItem item : allGalleryItems) {
			if (!java.util.Objects.equals(first.boardName, item.boardName)
					|| !java.util.Objects.equals(first.threadNumber, item.threadNumber)) return null;
		}
		StringBuilder scope = new StringBuilder();
		for (String part : new String[] {getChanName(), first.boardName, first.threadNumber,
				getNavigatePostMode().name(), galleryFilter, gallerySort.name()}) {
			if (part == null) scope.append("-1:");
			else scope.append(part.length()).append(':').append(part);
		}
		return scope.toString();
	}

	private void rememberViewport() {
		if (listUnit == null) return;
		GalleryViewportMemory.Snapshot snapshot = listUnit.getViewport();
		galleryState.viewport = snapshot;
		if (snapshot != null) {
			viewportState.memory.put(viewportScope(), snapshot);
		}
	}
	private final boolean scrollThread = Preferences.isScrollThreadGallery();

	private Pair<CharSequence, CharSequence> titleSubtitle;
	private boolean screenOnFixed = false;
	private int systemUiVisibilityFlags = GalleryInstance.Flags.LOCKED_USER;
	private boolean videoFullscreen;
	private int videoFullscreenPreviousOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
	private int videoFullscreenPreviousSystemUiFlags = GalleryInstance.Flags.LOCKED_USER;
	private boolean videoFullscreenRequestedOrientation;

	private static final int ACTION_BAR_COLOR = 0xaa202020;
	private static final int BACKGROUND_COLOR = 0xf0101010;

	public GalleryOverlay() {}

	public GalleryOverlay(Uri uri) {
		this(uri, null);
	}

	public GalleryOverlay(Uri uri, String fileName) {
		this(uri, fileName, null, null, 0, null, null, NavigatePostMode.DISABLED, false, null);
	}

	public static GalleryOverlay forAttachmentVideo(Uri uri, String fileName, String key) {
		GalleryOverlay overlay = new GalleryOverlay(uri, fileName);
		overlay.requireArguments().putString(EXTRA_ATTACHMENT_VIDEO_KEY, key);
		return overlay;
	}

	public static GalleryOverlay forAttachmentImage(Uri uri, String fileName, String key) {
		GalleryOverlay overlay = new GalleryOverlay(uri, fileName);
		overlay.requireArguments().putString(EXTRA_ATTACHMENT_IMAGE_KEY, key);
		return overlay;
	}

	public static GalleryOverlay forDraftPhoto(Uri uri, String fileName, String key) {
		GalleryOverlay overlay = forAttachmentImage(uri, fileName, key);
		overlay.requireArguments().putBoolean(EXTRA_DRAFT_PHOTO, true);
		return overlay;
	}

	public static GalleryOverlay forSoyjakPendingImage(SoyjakPendingMediaStorage.LocalImage image, View thumbnail) {
		GalleryOverlay overlay = new GalleryOverlay(Uri.fromFile(image.file()), image.fileName(),
				null, null, 0, null, thumbnail, NavigatePostMode.DISABLED, false, null);
		overlay.requireArguments().putString(EXTRA_SOYJAK_PENDING_IMAGE, image.hash());
		return overlay;
	}

	@Override
	public boolean isSoyjakPendingImage() {
		return requireArguments().containsKey(EXTRA_SOYJAK_PENDING_IMAGE);
	}

	private boolean isDraftPhoto() {
		return requireArguments().getBoolean(EXTRA_DRAFT_PHOTO);
	}

	private void showDraftPhotoOptions() {
		if (draftPhotoOptions != null || isGalleryMotionBlocking() || getParentFragmentManager().isStateSaved()
				|| !(getParentFragment() instanceof DraftPhotoOrigin origin)) return;
		String key = requireArguments().getString(EXTRA_ATTACHMENT_IMAGE_KEY);
		draftPhotoOptions = origin.createDraftPhotoOptions(requireActivity(), key, () -> draftPhotoOptions = null);
		if (draftPhotoOptions != null) draftPhotoOptions.show();
	}

	private AttachmentGalleryOrigin getAttachmentGalleryOrigin(String key) {
		return key != null && getParentFragment() instanceof AttachmentGalleryOrigin origin ? origin : null;
	}

	private Bitmap getLocalAttachmentThumbnail(String argument) {
		String key = requireArguments().getString(argument);
		AttachmentGalleryOrigin origin = getAttachmentGalleryOrigin(key);
		ImageView image = origin != null ? origin.findAttachmentThumbnail(key) : null;
		return image != null && image.getDrawable() instanceof BitmapDrawable drawable ? drawable.getBitmap() : null;
	}

	public GalleryOverlay(String chanName, List<GalleryItem> galleryItems, int imageIndex, String threadTitle,
			View fromView, NavigatePostMode navigatePostMode, boolean initialGalleryMode) {
		this(null, null, chanName, galleryItems, imageIndex, threadTitle, fromView,
				navigatePostMode, initialGalleryMode, null);
	}

	static GalleryOverlay createForPictureInPictureRestore(VideoPipActivity.GalleryRestoreData data,
			String restoreToken) {
		GalleryOverlay overlay = new GalleryOverlay(null, null, data.chanName, data.galleryItems, data.imageIndex,
				data.threadTitle, null, data.navigatePostMode, false, restoreToken);
		overlay.queuedPictureInPictureRestoreData = data;
		return overlay;
	}

	public String getChanName() {
		return requireArguments().getString(EXTRA_CHAN_NAME);
	}

	public boolean isPictureInPictureRestore(String token) {
		return token != null && token.equals(requireArguments().getString(EXTRA_PIP_RESTORE_TOKEN));
	}

	private GalleryOverlay(Uri uri, String fileName, String chanName, List<GalleryItem> galleryItems, int imageIndex,
			String threadTitle,
			View fromView, NavigatePostMode navigatePostMode, boolean initialGalleryMode,
			String pictureInPictureRestoreToken) {
		Bundle args = new Bundle();
		args.putParcelable(EXTRA_URI, uri);
		args.putString(EXTRA_FILE_NAME, fileName);
		args.putString(EXTRA_CHAN_NAME, chanName);
		args.putInt(EXTRA_IMAGE_INDEX, imageIndex);
		args.putString(EXTRA_THREAD_TITLE, threadTitle);
		args.putString(EXTRA_NAVIGATE_POST_MODE, navigatePostMode.name());
		args.putBoolean(EXTRA_INITIAL_GALLERY_MODE, initialGalleryMode);
		args.putString(EXTRA_PIP_RESTORE_TOKEN, pictureInPictureRestoreToken);
		setArguments(args);
		this.queuedGalleryItems = galleryItems;
		this.queuedFromView = fromView != null ? new WeakReference<>(fromView) : null;
		this.queuedPictureInPictureRestoreToken = pictureInPictureRestoreToken;
	}

	private NavigatePostMode getNavigatePostMode() {
		String name = requireArguments().getString(EXTRA_NAVIGATE_POST_MODE);
		return name != null ? NavigatePostMode.valueOf(name) : NavigatePostMode.DISABLED;
	}

	private String getThreadTitle() {
		return requireArguments().getString(EXTRA_THREAD_TITLE);
	}

	@Override
	public void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);
		com.mishiranu.dashchan.util.CrashReports.record(com.mishiranu.dashchan.util.CrashReports.Event.GALLERY_OPEN);
		galleryState = new ViewModelProvider(this).get(GalleryStateViewModel.class);
		galleryState.retainSoyjakImage(requireArguments().getString(EXTRA_SOYJAK_PENDING_IMAGE));
		viewportState = new ViewModelProvider(requireActivity()).get(GalleryViewportViewModel.class);
		if (savedInstanceState != null) {
			restorationState = new Bundle(savedInstanceState);
			if (galleryState.viewport == null) {
				Bundle viewport = savedInstanceState.getBundle(EXTRA_GRID_VIEWPORT);
				if (viewport != null) {
					GalleryViewportMemory.Snapshot snapshot = new GalleryViewportMemory.Snapshot(
							viewport.getString("item"), viewport.getInt("offset"), viewport.getInt("width"),
							viewport.getInt("columns"));
					if (snapshot.isValid()) galleryState.viewport = snapshot;
				}
			}
			if (galleryState.restoreToken == null) galleryState.restoreToken = savedInstanceState.getString(EXTRA_RESTORE);
			if (galleryState.filter == null) galleryState.filter = savedInstanceState.getString(EXTRA_FILTER);
			if (galleryState.sort == null) galleryState.sort = savedInstanceState.getString(EXTRA_SORT);
		}
		if (queuedPictureInPictureRestoreToken == null) {
			queuedPictureInPictureRestoreToken = requireArguments().getString(EXTRA_PIP_RESTORE_TOKEN);
		}
		if (queuedPictureInPictureRestoreData != null) {
			VideoPipActivity.GalleryRestoreData data = queuedPictureInPictureRestoreData;
			queuedPictureInPictureRestoreData = null;
			galleryState.allItems = new ArrayList<>(data.allGalleryItems);
			galleryState.visibleItems = new ArrayList<>(data.galleryItems);
			galleryState.dialogState = new Bundle(data.dialogState);
			galleryState.gridState = data.gridState;
			galleryState.filter = data.filter;
			galleryState.sort = data.sort;
		}
		VideoUnit.LifecycleState video = galleryState.video;
		VideoUnit.PictureInPictureSource pipSource = video != null ? video.pipSource : null;
		retirePictureInPictureGallery = (savedInstanceState != null
				&& savedInstanceState.getBoolean(EXTRA_PIP_WINDOW_RETIRED))
				|| (pipSource != null && (!pipSource.active
						|| pipSource.snapshotAvailable && pipSource.enteredPictureInPicture));
		if (retirePictureInPictureGallery) {
			// Decide before DialogFragment prepares/restores the dialog. Showing a new
			// window and immediately hiding it can leave rotation waiting for a surface
			// that will never draw. PiP owns the player/download and the return snapshot.
			setShowsDialog(false);
			hiddenForPictureInPicture = true;
			if (pipSource != null) pipSource.closeGallery();
			VideoDiagnostics.recordUi("gallery pip_window_recreation skipped=true snapshot="
					+ (pipSource != null && pipSource.snapshotAvailable));
		}
		if (galleryState.allItems == null && queuedGalleryItems != null) {
			galleryState.allItems = new ArrayList<>(queuedGalleryItems);
		}
		if (galleryState.allItems != null && galleryState.restoreToken == null && !retirePictureInPictureGallery) {
			galleryState.restoreToken = GalleryRestoreStore.save(getChanName(), galleryState.allItems);
		}
		if (queuedPictureInPictureRestoreToken != null) {
			galleryState.pendingPictureInPictureToken = queuedPictureInPictureRestoreToken;
			VideoDiagnostics.recordUi("gallery pip_restore tiktok=" + Preferences.isVideoTikTokMode());
		}
		if (galleryState.dialogState != null) {
			savedInstanceState = galleryState.dialogState;
		}
		if (galleryState.filter != null) galleryFilter = galleryState.filter;
		if (galleryState.sort != null) {
			try { gallerySort = GallerySort.valueOf(galleryState.sort); }
			catch (IllegalArgumentException ignored) { gallerySort = GallerySort.POST_ORDER; }
		}
		if (savedInstanceState != null) {
			videoFullscreen = savedInstanceState.getBoolean(EXTRA_VIDEO_FULLSCREEN);
			videoFullscreenPreviousOrientation = savedInstanceState.getInt(
					EXTRA_VIDEO_FULLSCREEN_PREVIOUS_ORIENTATION, ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
			videoFullscreenPreviousSystemUiFlags = savedInstanceState.getInt(
					EXTRA_VIDEO_FULLSCREEN_PREVIOUS_SYSTEM_UI_FLAGS, GalleryInstance.Flags.LOCKED_USER);
			videoFullscreenRequestedOrientation = savedInstanceState.getBoolean(
					EXTRA_VIDEO_FULLSCREEN_REQUESTED_ORIENTATION);
		}
	}

	@NonNull
	@Override
	public GalleryDialog onCreateDialog(Bundle savedInstanceState) {
		predictiveBackDismissPending = galleryBackGestureStarted = galleryBackGestureAborted = false;
		if (galleryState.dialogState != null) savedInstanceState = galleryState.dialogState;
		pendingDialogState = savedInstanceState != null ? new Bundle(savedInstanceState) : null;
		return new GalleryDialog(this);
	}

	@Override
	public GalleryDialog getDialog() {
		return (GalleryDialog) super.getDialog();
	}

	@Override
	public void onDestroyView() {
		shareMenuTarget = null;
		if (cachedMediaScrubber != null) {
			cachedMediaScrubber.dispose();
			cachedMediaScrubber = null;
		}
		if (draftPhotoOptions != null) {
			draftPhotoOptions.detach();
			draftPhotoOptions = null;
		}
		predictiveSources = null;
		if (previewMemory != null) { previewMemory.close(); previewMemory = null; }
		if (listUnit != null) { listUnit.cancelPendingGridOpen(); listUnit.clearPredictiveGrid("gallery_closed"); }
		finishGalleryMotion();
		trimPredictiveGridPending = false; trimPredictiveGridPendingReason = null;
		swipeChrome.reset();
		if (restoreSignal != null) restoreSignal.cancel();
		restoreSignal = null;
		endGalleryRefresh();
		disableAnimationForWindowRecreation();
		if (getActivity() instanceof MainActivity) {
			((MainActivity) getActivity()).onPictureInPictureGalleryClosed(
					requireArguments().getString(EXTRA_PIP_RESTORE_TOKEN));
		}
		clearDialogCallbacks();
		if (cornerAnimator != null) {
			cornerAnimator.cancel();
			cornerAnimator = null;
		}
		if (rootView != null) rootView.removeCallbacks(returnToGalleryRunnable);
		if (instance != null) {
			instance.logNavigation("destroy_view gridMode=" + galleryMode + " index="
					+ (pagerUnit != null ? pagerUnit.getCurrentIndex() : -1));
			galleryState.dialogState = new Bundle();
			saveGalleryState(galleryState.dialogState);
			galleryState.allItems = new ArrayList<>(allGalleryItems);
			galleryState.visibleItems = new ArrayList<>(instance.galleryItems);
			galleryState.filter = galleryFilter;
			galleryState.sort = gallerySort.name();
			if (listUnit != null) {
				galleryState.gridState = listUnit.getRecyclerView().getLayoutManager().onSaveInstanceState();
			}
			if (pagerUnit != null) {
				pagerUnit.saveLifecycleState(galleryState);
				pagerUnit.onFinish();
			}
		}
		initializedDialog = null;
		pendingDialogState = null;
		resetPredictiveBackView(false);
		super.onDestroyView();
		destroyShowcase(false);
		rootView = null;
		galleryMotion = null;
		instance = null;
		pagerUnit = null;
		listUnit = null;
	}

	@Override
	public void onStart() {
		if (retirePictureInPictureGallery) {
			super.onStart(); // No dialog exists, so no window is registered with WindowManager.
			VideoDiagnostics.recordUi("gallery pip_window_retired dialog_created=" + (getDialog() != null));
			dismissAllowingStateLoss();
			return;
		}
		VideoUnit.LifecycleState video = galleryState.video;
		if (video != null && video.pipSource != null && !video.pipSource.active) {
			// PiP was closed while the host was being recreated. Do not resurrect its gallery.
			super.onStart();
			dismissAllowingStateLoss();
			return;
		}
		hiddenForPictureInPicture = video != null && video.pipSource != null
				|| hiddenForPictureInPicture;
		GalleryDialog dialog = getDialog();
		boolean initialize = dialog != null && dialog != initializedDialog;
		int[] imageViewPosition = initialize ? prepareGalleryWindow(dialog) : null;
		// DialogFragment owns showing the window and installing its lifecycle owners.
		super.onStart();
		if (initialize) {
			initializedDialog = dialog;
			if (instance == null && galleryState.allItems == null && queuedGalleryItems == null
					&& AndroidUtils.getParcelable(requireArguments(), EXTRA_URI, Uri.class) == null) {
				restoreGalleryWindow(dialog, pendingDialogState);
			} else {
				initializeGalleryWindow(dialog, pendingDialogState, imageViewPosition);
				observePictureInPictureRestoreFrame(dialog);
			}
			pendingDialogState = null;
			// Android may have restored the menu before the gallery units existed.
			// Rebuild it now that all callbacks can use the new window's state.
			dialog.invalidateOptionsMenu();
			if (isSoyjakPendingImage() && !galleryState.soyjakPendingStatusShown && rootView != null) {
				galleryState.soyjakPendingStatusShown = true;
				SoyjakPendingMediaNotice.show(rootView);
			}
		}
		if (dialog != null && hiddenForPictureInPicture) {
			dialog.hide();
		}
	}

	private void restoreGalleryWindow(GalleryDialog dialog, Bundle state) {
		restorationState = state != null ? new Bundle(state) : new Bundle();
		Bundle saved = new Bundle(restorationState);
		dialog.getActionBar().setDisplayHomeAsUpEnabled(true);
		android.widget.ProgressBar progress = new android.widget.ProgressBar(rootView.getContext());
		rootView.addView(progress, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
				ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
		android.os.CancellationSignal signal = new android.os.CancellationSignal();
		restoreSignal = signal;
		VideoDiagnostics.recordUi("gallery process_restore_start");
		GalleryRestoreStore.load(galleryState.restoreToken, getChanName(), signal, items -> {
			if (signal.isCanceled() || !isAdded() || getDialog() != dialog || initializedDialog != dialog
					|| rootView == null || retirePictureInPictureGallery) return;
			restoreSignal = null;
			rootView.removeView(progress);
			galleryState.allItems = items;
			List<GalleryItem> visible = filteredGalleryItems(items, Chan.get(getChanName()), galleryFilter, gallerySort);
			galleryState.visibleItems = visible;
			Bundle attachment = saved.getBundle(EXTRA_ATTACHMENT);
			if (attachment != null && !visible.isEmpty()) {
				GalleryRestoreCodec.Item selected = new GalleryRestoreCodec.Item(attachment.getString("uri"),
						null, null, attachment.getString("board"), attachment.getString("thread"),
						attachment.getString("post"), null, 0, 0, 0);
				List<GalleryRestoreCodec.Item> descriptors = new ArrayList<>(visible.size());
				Chan chan = Chan.get(getChanName());
				for (GalleryItem item : visible) descriptors.add(GalleryRestoreStore.describe(item, chan));
				saved.putInt(EXTRA_POSITION, GalleryRestoreCodec.find(descriptors, selected, saved.getInt(EXTRA_POSITION)));
			}
			// Old multi-selection indices are unsafe after recovery/filter fallback.
			saved.remove(EXTRA_SELECTED);
			restoreUnavailable = items.isEmpty();
			if (!getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
				pendingDialogState = saved;
				initializedDialog = null;
				return;
			}
			initializeGalleryWindow(dialog, saved, null);
			if (pagerUnit != null && isResumed()) pagerUnit.onResume();
			dialog.invalidateOptionsMenu();
			VideoDiagnostics.recordUi("gallery process_restore_complete count=" + items.size()
					+ " unavailable=" + restoreUnavailable);
		});
	}

	private int[] prepareGalleryWindow(GalleryDialog dialog) {
		View queuedFromView = this.queuedFromView != null ? this.queuedFromView.get() : null;
		this.queuedFromView = null;
		int[] imageViewPosition = null;
		if (queuedFromView != null) {
			int[] location = new int[2];
			queuedFromView.getLocationOnScreen(location);
			imageViewPosition = new int[] {location[0], location[1],
					queuedFromView.getWidth(), queuedFromView.getHeight()};
		}
		String attachmentImageKey = requireArguments().getString(EXTRA_ATTACHMENT_IMAGE_KEY);
		AttachmentGalleryOrigin attachmentOrigin = getAttachmentGalleryOrigin(attachmentImageKey);
		modernPhotoOpening = attachmentImageKey != null && InterfaceMotion.isEnabled() && ValueAnimator.areAnimatorsEnabled();
		if (InterfaceMotion.isEnabled() && queuedGalleryItems != null &&
				!requireArguments().getBoolean(EXTRA_INITIAL_GALLERY_MODE)) {
			int index = requireArguments().getInt(EXTRA_IMAGE_INDEX);
			if (index >= 0 && index < queuedGalleryItems.size()) {
				GalleryItem item = queuedGalleryItems.get(index);
				Chan chan = Chan.get(getChanName());
				modernPhotoOpening = item.isImage(chan) || item.isVideo(chan);
			}
		}
		boolean restoring = pendingDialogState != null || galleryState.video != null
				|| requireArguments().getString(EXTRA_PIP_RESTORE_TOKEN) != null;
		if (restoring) { imageViewPosition = null; modernPhotoOpening = false; }
		WindowManager.LayoutParams attributes = dialog.getWindow().getAttributes();
		int windowAnimations = restoring ? R.style.Animation_Gallery_Restore : imageViewPosition == null
				? R.style.Animation_Gallery_Full : R.style.Animation_Gallery_Partial;
		if (modernPhotoOpening || attachmentImageKey != null) windowAnimations = 0;
		attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams
				.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
		dialog.getWindow().setWindowAnimations(windowAnimations);
		VideoDiagnostics.recordUi("gallery window_prepare restoring=" + restoring
				+ " enter_animation=" + (!restoring && windowAnimations != 0)
				+ " attachment_photo=" + (attachmentImageKey != null) + " media_opening=" + modernPhotoOpening);

		if (rootView == null) {
			Context context = ThemeEngine.attach(new ContextThemeWrapper
					(MainApplication.getInstance().getLocalizedContext(), R.style.Theme_Gallery));
			rootView = new InsetsLayout(context) {
				@Override public boolean dispatchTouchEvent(MotionEvent event) {
					return cachedMediaScrubber != null && cachedMediaScrubber.dispatchHostTouchEvent(event)
							|| super.dispatchTouchEvent(event);
				}
			};
			rootView.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
				@Override
				public void onViewAttachedToWindow(View v) {
					if (!galleryMode) {
						displayShowcase();
					}
				}

				@Override
				public void onViewDetachedFromWindow(View v) {}
			});
			rootView.setOnApplyInsetsListener(apply -> {
				InsetsLayout.Insets insets = apply.get();
				if (listUnit != null) {
					boolean invalidate = listUnit.onApplyWindowInsets(insets);
					if (invalidate) {
						postInvalidateSystemUIVisibility();
					}
				}
				if (pagerUnit != null) {
					pagerUnit.onApplyWindowInsets(insets);
				}
				updateCachedMediaScrubber();
			});
			rootView.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.MATCH_PARENT));
			rootView.setBackground(new GalleryBackgroundDrawable(rootView,
					modernPhotoOpening ? null : imageViewPosition, isDraftPhoto() ? Color.BLACK : BACKGROUND_COLOR));
			galleryMotion = new GalleryMotionController(rootView);
		}
		if (galleryMotion != null) {
			if (attachmentOrigin != null) {
				ImageView thumbnail = attachmentOrigin.findAttachmentThumbnail(attachmentImageKey);
				boolean crop = !(attachmentOrigin instanceof DraftPhotoOrigin) || thumbnail != null
						&& thumbnail.getScaleType() == ImageView.ScaleType.CENTER_CROP;
				int bottomInset = thumbnail != null && attachmentOrigin instanceof DraftPhotoOrigin draft
						? draft.getDraftPhotoThumbnailBottomInset(attachmentImageKey) : 0;
				galleryMotion.setAttachmentSource(thumbnail, attachmentImageKey, crop, bottomInset);
			} else {
				galleryMotion.setSource(restoring ? null : queuedFromView);
			}
		}
		predictiveSources = null;
		if (!restoring && queuedFromView instanceof com.mishiranu.dashchan.widget.AttachmentView) {
			com.mishiranu.dashchan.widget.AttachmentView source = (com.mishiranu.dashchan.widget.AttachmentView) queuedFromView;
			predictiveSources = new GalleryReturnTargets(source, source.getMediaResource());
		}
		ViewUtils.removeFromParent(rootView);
		dialog.setContentView(rootView);
		return imageViewPosition;
	}

	private void initializeGalleryWindow(GalleryDialog dialog, Bundle savedInstanceState, int[] imageViewPosition) {
		if (savedInstanceState != null) {
			galleryMode = savedInstanceState.getBoolean(EXTRA_GALLERY_MODE);
			galleryWindow = savedInstanceState.getBoolean(EXTRA_GALLERY_WINDOW);
		}
		dialog.getActionBar().setDisplayHomeAsUpEnabled(true);
		clearDialogCallbacks();
		Runnable invalidateSystemUiFlags = () -> {
			if (getDialog() == dialog && dialog.isShowing()) {
				invalidateSystemUiFlags();
			}
		};
		pendingSystemUiFlags = invalidateSystemUiFlags;
		windowFocusView = dialog.getWindow().getDecorView();
		windowFocusListener = (v, hasFocus) -> {
			onPredictiveBackWindowFocusChanged(hasFocus);
			if (pagerUnit != null) {
				// Block touch events when dialogs are opened
				pagerUnit.setHasFocus(hasFocus);
			}
			ConcurrentUtils.HANDLER.removeCallbacks(invalidateSystemUiFlags);
			if (hasFocus) {
				// Re-apply visibility flags after dialogs closed
				ConcurrentUtils.HANDLER.postDelayed(invalidateSystemUiFlags, 100);
			}
		};
		ViewUtils.addWindowFocusListener(windowFocusView, windowFocusListener);

		Integer newImagePosition = null;
		if (instance == null) {
			Uri uri = AndroidUtils.getParcelable(requireArguments(), EXTRA_URI, Uri.class);
			String chanNameFromArguments = requireArguments().getString(EXTRA_CHAN_NAME);
			Chan chan = chanNameFromArguments == null && uri != null
					? Chan.getPreferred(null, uri) : Chan.get(chanNameFromArguments);
			boolean defaultLocator = chan.name == null;

			List<GalleryItem> galleryItems;
			int imagePosition;
			if (uri != null) {
				String boardName = null;
				String threadNumber = null;
				if (!defaultLocator) {
					boardName = chan.locator.safe(true).getBoardName(uri);
					threadNumber = chan.locator.safe(true).getThreadNumber(uri);
				}
				String fileName = requireArguments().getString(EXTRA_FILE_NAME);
				galleryItems = Collections.singletonList(new GalleryItem(uri, fileName, boardName, threadNumber));
				imagePosition = 0;
			} else {
				galleryItems = galleryState.allItems != null ? galleryState.allItems : queuedGalleryItems;
				queuedGalleryItems = null;
				imagePosition = savedInstanceState != null ? savedInstanceState.getInt(EXTRA_POSITION)
						: requireArguments().getInt(EXTRA_IMAGE_INDEX);
			}
			allGalleryItems = new ArrayList<>(galleryItems != null ? galleryItems : Collections.emptyList());
			if (queuedPictureInPictureRestoreToken != null) {
				galleryState.pendingPictureInPictureToken = queuedPictureInPictureRestoreToken;
			}
			instance = new GalleryInstance(rootView.getContext(), this, ACTION_BAR_COLOR, chan.name,
					new ArrayList<>(galleryState.visibleItems != null ? galleryState.visibleItems : allGalleryItems),
					galleryState.pendingPictureInPictureToken);
			instance.logNavigation("open argumentIndex=" + requireArguments().getInt(EXTRA_IMAGE_INDEX)
					+ " effectiveIndex=" + imagePosition + " savedState=" + (savedInstanceState != null)
					+ " gridState=" + (galleryState.gridState != null) + " count=" + instance.galleryItems.size()
					+ " initialGrid=" + requireArguments().getBoolean(EXTRA_INITIAL_GALLERY_MODE));
			queuedPictureInPictureRestoreToken = null;
			if (!instance.galleryItems.isEmpty()) {
				PageFragment refreshSource = getGalleryRefreshSource();
				if (galleryState.refreshKnownPosts == null && refreshSource != null) {
					galleryState.refreshKnownPosts = refreshSource.getGalleryPostNumbers();
				}
				listUnit = new ListUnit(instance);
				previewMemory = new com.mishiranu.dashchan.widget.PreviewMemoryPolicy(instance.context,
						this::trimPredictivePreviews, this::evictPredictivePreviews);
				GalleryViewportMemory.Snapshot viewport = galleryState.viewport != null ? galleryState.viewport
						: viewportState.memory.get(viewportScope());
				if (listUnit.setViewport(viewport)) instance.logNavigation("grid_session_restore available=true");
				// Gallery has a separate dark overlay theme; refresh belongs to the underlying thread.
				listUnit.setRefreshColor(ThemeEngine.getTheme(refreshSource != null && refreshSource.getView() != null
						? refreshSource.getView().getContext() : requireActivity()).accent);
				String localThumbnailArgument = isDraftPhoto() ? EXTRA_ATTACHMENT_IMAGE_KEY
						: requireArguments().containsKey(EXTRA_ATTACHMENT_VIDEO_KEY) ? EXTRA_ATTACHMENT_VIDEO_KEY : null;
				pagerUnit = new PagerUnit(instance, localThumbnailArgument != null
						? () -> getLocalAttachmentThumbnail(localThumbnailArgument) : null,
						requireArguments().containsKey(EXTRA_ATTACHMENT_IMAGE_KEY));
				pagerUnit.restoreLifecycleState(galleryState, savedInstanceState);
				rootView.addView(listUnit.getRecyclerView(), InsetsLayout.LayoutParams.MATCH_PARENT,
						InsetsLayout.LayoutParams.MATCH_PARENT);
				rootView.addView(pagerUnit.getView(), InsetsLayout.LayoutParams.MATCH_PARENT,
						InsetsLayout.LayoutParams.MATCH_PARENT);
				pagerUnit.addAndInitViews(rootView, imagePosition);
				if (isCachedMediaGallery()) {
					RecyclerView grid = listUnit.getRecyclerView();
					cachedMediaScrubber = new AttachmentGalleryScrubber(rootView, grid,
							(GridLayoutManager) grid.getLayoutManager(), ThemeEngine.getTheme(rootView.getContext()),
							position -> position < instance.galleryItems.size()
									? cachedMediaDate(instance.galleryItems.get(position)) : 0L, listUnit::beginUserGridScroll);
				}
			}
			newImagePosition = imagePosition;
		}

		if (instance.galleryItems.isEmpty()) {
			ViewFactory.ErrorHolder errorHolder = ViewFactory.createErrorLayout(rootView);
			errorHolder.text.setText(restoreUnavailable ? R.string.gallery_restore_unavailable : R.string.gallery_is_empty);
			rootView.addView(errorHolder.layout);
		} else {
			if (savedInstanceState != null && savedInstanceState.containsKey(EXTRA_GALLERY_MODE)) {
				galleryMode = savedInstanceState.getBoolean(EXTRA_GALLERY_MODE);
				galleryWindow = savedInstanceState.getBoolean(EXTRA_GALLERY_WINDOW);
				switchMode(galleryMode, false);
				modifySystemUiVisibility(GalleryInstance.Flags.LOCKED_USER,
						savedInstanceState.getBoolean(EXTRA_SYSTEM_UI_VISIBILITY));
			} else if (newImagePosition != null) {
				int imagePosition = newImagePosition;
				galleryWindow = imagePosition < 0 || requireArguments().getBoolean(EXTRA_INITIAL_GALLERY_MODE);
				if (galleryWindow) {
					listUnit.initializeGridPosition(imagePosition);
				}
				switchMode(galleryWindow, false);
			}
			if (newImagePosition != null) {
				pagerUnit.onViewsCreated(imageViewPosition);
			}
			if (!galleryMode) {
				displayShowcase();
			}
		}
		int[] selected = savedInstanceState != null ? savedInstanceState.getIntArray(EXTRA_SELECTED) : null;
		if (selected != null && galleryMode && listUnit != null && listUnit.areItemsSelectable()) {
			listUnit.startSelectionMode(selected);
		}
		if (listUnit != null && galleryState.gridState != null) {
			listUnit.logPosition("restore_grid_state_before");
			listUnit.getRecyclerView().getLayoutManager().onRestoreInstanceState(galleryState.gridState);
			listUnit.logPosition("restore_grid_state_submitted");
			galleryState.gridState = null;
		} else if (listUnit != null && galleryMode && savedInstanceState != null && listUnit.getViewport() == null) {
			int position = savedInstanceState.getInt(EXTRA_GRID_POSITION, savedInstanceState.getInt(EXTRA_POSITION));
			listUnit.scrollListToPosition(Math.max(0, Math.min(position, instance.galleryItems.size() - 1)), false);
		}

		if (newImagePosition == null) {
			Configuration configuration = getResources().getConfiguration();
			if (listUnit != null) {
				listUnit.onConfigurationChanged(configuration);
			}
			if (pagerUnit != null) {
				pagerUnit.onConfigurationChanged(configuration);
			}
		}
		if (titleSubtitle != null) {
			dialog.setTitleSubtitle(titleSubtitle.first, titleSubtitle.second);
		}
		Window window = getWindow();
		if (window != null) {
			int color = ACTION_BAR_COLOR;
			ViewUtils.setStatusBarColor(window, color);
			ViewUtils.setNavigationBarColor(window, color);
			ViewUtils.setWindowLayoutFullscreen(window);
		}
		setScreenOnFixed(screenOnFixed);
		invalidateSystemUiVisibility();
		if (galleryMotion != null && pagerUnit != null) {
			galleryMotion.setMediaChrome(pagerUnit.getMotionVideoControls());
			galleryMotion.enter(pagerUnit.getMotionMediaPhotoView(), pagerUnit.getCurrentGalleryItem(),
					dialog.getActionBarView(), !modernPhotoOpening || savedInstanceState != null,
					pagerUnit.getMotionVideoSurface());
		}
		// The window has already been shown. Retain its native exit for grid/forced dismiss.
		if (modernPhotoOpening && getWindow() != null && !requireArguments().containsKey(EXTRA_ATTACHMENT_IMAGE_KEY)) {
			getWindow().setWindowAnimations(R.style.Animation_Gallery_Partial);
		}
	}

	private void clearDialogCallbacks() {
		clearRestoreDrawListener();
		if (windowFocusView != null && windowFocusListener != null) {
			ViewUtils.removeWindowFocusListener(windowFocusView, windowFocusListener);
		}
		windowFocusView = null;
		windowFocusListener = null;
		if (pendingSystemUiFlags != null) {
			ConcurrentUtils.HANDLER.removeCallbacks(pendingSystemUiFlags);
			pendingSystemUiFlags = null;
		}
	}

	private void clearRestoreDrawListener() {
		if (restoreDrawObserver != null && restoreDrawObserver.isAlive() && restoreDrawListener != null) {
			restoreDrawObserver.removeOnPreDrawListener(restoreDrawListener);
		}
		restoreDrawObserver = null;
		restoreDrawListener = null;
	}

	private void observePictureInPictureRestoreFrame(GalleryDialog dialog) {
		String token = requireArguments().getString(EXTRA_PIP_RESTORE_TOKEN);
		if (token == null || rootView == null) return;
		View root = rootView;
		restoreDrawObserver = root.getViewTreeObserver();
		restoreDrawListener = () -> {
			if (!root.isShown() || root.getWidth() == 0 || root.getHeight() == 0) return true;
			clearRestoreDrawListener();
			boolean hardware = root.isHardwareAccelerated();
			Runnable drawn = () -> ConcurrentUtils.HANDLER.post(() -> {
				if (rootView != root || initializedDialog != dialog || !dialog.isShowing()) return;
				VideoDiagnostics.recordUi("pip_return gallery_window_frame hardware=" + hardware);
				Activity activity = getActivity();
				if (activity instanceof MainActivity) {
					((MainActivity) activity).onPictureInPictureGalleryDrawn(token);
				}
			});
			if (hardware) {
				root.getViewTreeObserver().registerFrameCommitCallback(drawn);
			} else {
				// Frame commit callbacks are not delivered by software rendering.
				root.post(drawn);
			}
			return true;
		};
		restoreDrawObserver.addOnPreDrawListener(restoreDrawListener);
	}

	@Override
	public void onResume() {
		super.onResume();
		galleryBackGestureAborted = false;

		if (hiddenForPictureInPicture) {
			GalleryDialog dialog = getDialog();
			if (dialog != null) {
				dialog.hide();
			}
		}
		if (pagerUnit != null) {
			pagerUnit.onResume();
		}
	}

	@Override
	public void onPause() {
		if (listUnit != null) listUnit.cancelPendingGridOpen();
		// Backgrounding stops the presentation, not the compatible grid's cache lifetime.
		finishPredictiveBack();
		galleryBackGestureStarted = false;
		finishGalleryMotion();
		swipeChrome.reset();
		disableAnimationForWindowRecreation();
		super.onPause();

		if (pagerUnit != null) {
			pagerUnit.onPause(getActivity() != null && requireActivity().isChangingConfigurations());
		}
	}

	private void disableAnimationForWindowRecreation() {
		if (getActivity() != null && requireActivity().isChangingConfigurations() && getDialog() != null) {
			// Recreating an existing gallery is not a user close/open animation.
			getDialog().getWindow().setWindowAnimations(0);
		}
	}

	@Override
	public void onDestroy() {
		if (isRemoving() && (getActivity() == null || !requireActivity().isChangingConfigurations())) {
			VideoPipActivity.cancelPendingGalleryReturn(
					requireArguments().getString(EXTRA_PIP_RESTORE_TOKEN), "gallery_removed");
		}
		if (videoFullscreen && getActivity() != null && !requireActivity().isChangingConfigurations()) {
			if (videoFullscreenRequestedOrientation) {
				requireActivity().setRequestedOrientation(videoFullscreenPreviousOrientation);
			}
			videoFullscreen = false;
		}
		super.onDestroy();

		if (cornerAnimator != null) {
			cornerAnimator.cancel();
		}
		if (pagerUnit != null) {
			pagerUnit.onFinish();
		}
	}

	private void invalidateListPosition() {
		instance.logNavigation("sync_grid_to_pager index=" + pagerUnit.getCurrentIndex());
		listUnit.requestReturnToGrid(pagerUnit.getCurrentIndex());
	}

	private Runnable returnToGalleryRunnable;
	private int returnToGalleryGeneration;

	private boolean returnToGallery() {
		if (pagerUnit == null) return false;
		if (instance != null) instance.logNavigation("return_to_grid window=" + galleryWindow
				+ " gridMode=" + galleryMode + " index=" + (pagerUnit != null ? pagerUnit.getCurrentIndex() : -1));
		if (galleryWindow && !galleryMode) {
			GalleryDialog expected = getDialog(); View root = rootView;
			GalleryItem item = pagerUnit.getCurrentGalleryItem();
			int generation = ++returnToGalleryGeneration;
			if (returnToGalleryRunnable != null) root.removeCallbacks(returnToGalleryRunnable);
			returnToGalleryRunnable = () -> {
				if (generation != returnToGalleryGeneration || rootView != root || getDialog() != expected
						|| !isAdded() || isRemoving() || hiddenForPictureInPicture || pagerUnit == null
						|| pagerUnit.getCurrentGalleryItem() != item || galleryMode || !galleryWindow) return;
				returnToGalleryRunnable = null;
				switchMode(true, true); invalidateListPosition();
			};
			// Ordinary Back is accepted here; read the displayed texture before hiding it.
			pagerUnit.publishVideoThumbnail();
			pagerUnit.onBackToGallery();
			rootView.post(returnToGalleryRunnable);
			return true;
		}
		return false;
	}

	@Override
	public boolean onBackPressed() {
		if (listUnit != null) listUnit.cancelPendingGridOpen();
		if (predictiveBackMotion.isBusy() || photoBack != null && photoBack.isBusy() || predictiveBackDismissPending) return true;
		if (destroyShowcase(true)) {
			return true;
		}
		if (videoFullscreen) {
			boolean handled = requestPhotoClose();
			if (!handled && pagerUnit != null) pagerUnit.publishVideoThumbnail();
			return handled;
		}
		if (photoSwipeClosePending) return true;
		boolean handled = returnToGallery() || requestPhotoClose();
		if (!handled && pagerUnit != null) pagerUnit.publishVideoThumbnail();
		return handled;
	}

	boolean isGalleryMotionBlocking() {
		return predictiveBackDismissPending || predictiveBackMotion.isBusy() || photoBack != null && photoBack.isBusy()
				|| rootView != null && GalleryMotionController.blocks(rootView) ||
				pagerUnit != null && pagerUnit.isModeMotionRunning() ||
				listUnit != null && GalleryMotionController.blocks(listUnit.getRecyclerView());
	}

	private void finishGalleryMotion() {
		if (galleryMotion != null) galleryMotion.finish();
		if (rootView != null) GalleryMotionController.finishHost(rootView);
		if (listUnit != null) GalleryMotionController.finishHost(listUnit.getRecyclerView());
		if (pagerUnit != null) pagerUnit.finishPhotoMotion();
	}

	private boolean requestPhotoClose() {
		if (photoSwipeClosePending) return true;
		if (galleryMotion == null || pagerUnit == null || hiddenForPictureInPicture || galleryMode) return false;
		if (pagerUnit.getMotionMediaPhotoView() == null || !InterfaceMotion.isEnabled()) return false;
		resetPredictiveBackView(false);
		GalleryDialog closing = getDialog();
		if (closing == null) return false;
		swipeChrome.reset();
		galleryMotion.setMediaChrome(pagerUnit.getMotionVideoControls());
		boolean animated = galleryMotion.close(pagerUnit.getMotionMediaPhotoView(), pagerUnit.getCurrentGalleryItem(),
				closing.getActionBarView(), () -> dismissPhotoAfterMotion(closing), pagerUnit.getMotionVideoSurface());
		if (animated && getWindow() != null) getWindow().setWindowAnimations(0);
		return animated;
	}

	private void dismissPhotoAfterMotion(GalleryDialog expected) {
		if (!isAdded() || isRemoving() || getDialog() != expected || expected == null) return;
		if (getParentFragmentManager().isDestroyed()) return;
		if (pagerUnit != null) pagerUnit.publishVideoThumbnail();
		if (getParentFragmentManager().isStateSaved()) dismissAllowingStateLoss(); else dismiss();
	}

	@Override public boolean deferPhotoSwipeClose(boolean down) {
		if (photoSwipeClosePending) return true;
		if (!InterfaceMotion.isEnabled() || down || galleryWindow || pagerUnit == null ||
				pagerUnit.getMotionPhotoView() == null || rootView == null || getDialog() == null) return false;
		finishGalleryMotion();
		photoSwipeClosePending = true;
		photoSwipeWindow = getDialog();
		rootView.setTag(R.id.gallery_motion_owner, photoSwipeOwner);
		if (getWindow() != null) getWindow().setWindowAnimations(0);
		return true;
	}
	@Override public boolean animatePhotoSwipeClose() {
		if (photoSwipeClosePending) return true;
		if (!InterfaceMotion.isEnabled() || galleryWindow || galleryMotion == null || pagerUnit == null ||
				pagerUnit.getMotionPhotoView() == null || rootView == null || getDialog() == null) return false;
		finishGalleryMotion();
		resetPredictiveBackView(false);
		photoSwipeClosePending = true;
		photoSwipeWindow = getDialog();
		if (!galleryMotion.closeFromSwipe(pagerUnit.getMotionPhotoView(), pagerUnit.getCurrentGalleryItem(),
				photoSwipeWindow.getActionBarView(), this::completePhotoSwipeClose)) {
			photoSwipeClosePending = false; photoSwipeWindow = null;
			return false;
		}
		if (getWindow() != null) getWindow().setWindowAnimations(0);
		return true;
	}

	@Override public void completePhotoSwipeClose() {
		if (!photoSwipeClosePending) return;
		photoSwipeClosePending = false;
		GalleryDialog closing = photoSwipeWindow;
		photoSwipeWindow = null;
		if (rootView != null && rootView.getTag(R.id.gallery_motion_owner) == photoSwipeOwner) rootView.setTag(R.id.gallery_motion_owner, null);
		dismissPhotoAfterMotion(closing);
	}

	@Override
	public void onPredictiveBackStarted(boolean fromLeft) {
		boolean recording = VideoDiagnostics.isExtendedRecording();
		String owner = recording ? predictivePhotoOwner() : null;
		String result = startPredictiveBackPreview(fromLeft);
		if (recording) VideoDiagnostics.recordUi("predictive_gallery preview_start result=" + result
				+ " grid=" + galleryWindow + " index=" + (pagerUnit != null ? pagerUnit.getCurrentIndex() : -1)
				+ " photo_owner=" + owner);
	}
	private String predictivePhotoOwner() {
		com.mishiranu.dashchan.widget.PhotoView photo = pagerUnit != null ? pagerUnit.getMotionMediaPhotoView() : null;
		Object owner = photo != null ? photo.getTag(R.id.gallery_motion_owner) : null;
		if (owner == null) return "none";
		if (owner instanceof GalleryMotionController.Reveal) return "reveal";
		if (owner instanceof GalleryMotionController.Scene) return "gallery_transition";
		if (owner instanceof PredictivePhotoPresentation) return "predictive";
		return "other";
	}
	private boolean backGestureFromLeft;
	private String startPredictiveBackPreview(boolean fromLeft) {
		if (listUnit != null) listUnit.cancelPendingGridOpen();
		if (photoBack != null && photoBack.isCommitting()) return "skip_media_committing";
		if (predictiveBackMotion.isCommitting()) return "skip_window_committing";
		if (photoBack != null && fromLeft == backGestureFromLeft && !galleryBackGestureStarted && !galleryBackGestureAborted
				&& isCurrentPhotoBackRoute(predictiveBackDialog, backGestureItem, backGestureIndex,
						backGestureWindow, backGestureFullscreen)
				&& photoBack.resumeCancelledGesture()) {
			galleryBackGestureStarted = true;
			return "resumed_media_recovery";
		}
		GalleryDialog recovering = predictiveBackDialog;
		if (galleryMode && backGestureGrid && galleryWindow == backGestureWindow && videoFullscreen == backGestureFullscreen
				&& !galleryBackGestureStarted && !galleryBackGestureAborted && recovering != null && recovering == getDialog()
				&& recovering.isShowing() && recovering.getWindow() != null && !recovering.hasLocalBackAction()
				&& InterfaceMotion.isPredictiveBackEnabled() && !hiddenForPictureInPicture && showcaseDestroy == null
				&& predictiveBackMotion.resumeCancelledGesture(recovering.getWindow().getDecorView(), fromLeft ? 1f : -1f)) {
			galleryBackGestureStarted = true;
			return "resumed_grid_recovery";
		}
		resetPredictiveBackView(false);
		if (!galleryMode && pagerUnit != null && InterfaceMotion.isPredictiveBackEnabled()
				&& pagerUnit.finishPendingPageSelection() && VideoDiagnostics.isExtendedRecording()) {
			VideoDiagnostics.recordUi("predictive_gallery page_settled_before_preview index=" + pagerUnit.getCurrentIndex());
		}
		galleryBackGestureStarted = true;
		backGestureFromLeft = fromLeft;
		galleryBackGestureAborted = false;
		backGestureLocalAction = getDialog() != null && getDialog().hasLocalBackAction();
		backGestureLocalKind = getDialog() != null ? getDialog().localBackAction() : 0;
		backGestureLocalOwner = getDialog() != null ? getDialog().localBackOwner() : null;
		backGestureShowcase = showcaseDestroy;
		backGesturePhotoClosePending = photoSwipeClosePending;
		backGestureGrid = galleryMode; backGestureWindow = galleryWindow; backGestureFullscreen = videoFullscreen;
		predictiveBackDialog = getDialog();
		backGestureItem = pagerUnit != null ? pagerUnit.getCurrentGalleryItem() : null;
		backGestureIndex = pagerUnit != null ? pagerUnit.getCurrentIndex() : -1;
		boolean opening = !galleryMode && galleryMotion != null && pagerUnit != null
				&& galleryMotion.canHandoffOpening(pagerUnit.getMotionMediaPhotoView(), backGestureItem)
				&& !pagerUnit.isModeMotionRunning()
				&& (listUnit == null || !GalleryMotionController.blocks(listUnit.getRecyclerView()));
		// Back-to-grid and showcase dismissal are local actions, not closing this window.
		if (!InterfaceMotion.isPredictiveBackEnabled()) return "skip_disabled";
		if (backGestureLocalAction) return "skip_local_action";
		if (predictiveBackDismissPending) return "skip_dismiss_pending";
		if (hiddenForPictureInPicture) return "skip_pip";
		if (photoSwipeClosePending) return "skip_swipe_close";
		if (showcaseDestroy != null) return "skip_showcase";
		if (isGalleryMotionBlocking() && !opening) return "skip_busy_animation";
		GalleryDialog dialog = getDialog();
		if (dialog == null || dialog.getWindow() == null) return "skip_no_window";
		if (!galleryMode) {
			com.mishiranu.dashchan.widget.PhotoView photo = opening ? pagerUnit.getMotionMediaPhotoView()
					: pagerUnit != null ? pagerUnit.getPredictiveMediaPhotoView() : null;
			if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return "skip_system_animations_disabled";
			if (photo == null || !photo.isPredictiveMediaAtRest()) return predictiveMediaUnavailableReason();
			View video = pagerUnit.getPredictiveVideoView();
			View surface = video != null ? pagerUnit.getMotionVideoSurface() : null;
			if (surface != null && (surface.getTag(R.id.gallery_motion_owner) != null
					&& !(opening && surface.getTag(R.id.gallery_motion_owner) == rootView.getTag(R.id.gallery_motion_owner))
					|| surface.getWidth() <= 0 || surface.getHeight() <= 0)) return "skip_video_surface_owned_or_unmeasured";
			GalleryItem item = backGestureItem; int index = backGestureIndex;
			boolean videoItem = item != null && item.isVideo(Chan.get(instance.chanName));
			String attachmentKey = requireArguments().getString(videoItem
					? EXTRA_ATTACHMENT_VIDEO_KEY : EXTRA_ATTACHMENT_IMAGE_KEY);
			AttachmentGalleryOrigin attachmentOrigin = getAttachmentGalleryOrigin(attachmentKey);
			boolean returnToGrid = galleryWindow && !videoFullscreen;
			android.graphics.Bitmap grid = returnToGrid && listUnit != null ? listUnit.getPredictiveGridSceneForReturn(item) : null;
			String gridReason = returnToGrid && listUnit != null ? listUnit.getPredictiveGridFailure() : "not_requested";
			PredictivePhotoPresentation.Target target = null;
			String targetReason = returnToGrid ? "grid_snapshot_unavailable" : "origin_not_found";
			android.graphics.Rect gridBounds = null;
			if (returnToGrid && grid != null) {
				gridBounds = new android.graphics.Rect();
				if (!listUnit.getPredictiveGridBounds(rootView, gridBounds)) { grid = null; gridBounds = null; }
				target = listUnit.getPredictiveGridTarget(item, photo);
				targetReason = target != null ? target.unavailableReason(photo) : "thumbnail_not_found";
				if (targetReason != null) target = null;
				// A PhotoView-local background cannot cover viewport pixels outside that View.
				// Use the full-root fade-through instead of a thumbnail morph with a clipped grid.
				int[] rootLocation = new int[2], photoLocation = new int[2];
				rootView.getLocationOnScreen(rootLocation); photo.getLocationOnScreen(photoLocation);
				android.graphics.Rect photoBounds = new android.graphics.Rect(photoLocation[0] - rootLocation[0],
						photoLocation[1] - rootLocation[1], photoLocation[0] - rootLocation[0] + photo.getWidth(),
						photoLocation[1] - rootLocation[1] + photo.getHeight());
				if (gridBounds == null || !photoBounds.contains(gridBounds)) {
					target = null;
					targetReason = "grid_outside_media_bounds";
				}
			} else if (!returnToGrid) {
				Uri resource = item != null ? item.getFileUri(Chan.get(instance.chanName)) : null;
				com.mishiranu.dashchan.widget.AttachmentView source = predictiveSources != null
						? predictiveSources.resolve(resource != null ? resource.toString() : null) : null;
				if (source != null) target = new PredictivePhotoPresentation.Target(source, photo);
				if (attachmentOrigin != null) {
					ImageView thumbnail = attachmentOrigin.findAttachmentThumbnail(attachmentKey);
					if (thumbnail != null) {
						boolean crop = !(attachmentOrigin instanceof DraftPhotoOrigin)
								|| thumbnail.getScaleType() == ImageView.ScaleType.CENTER_CROP;
						int bottomInset = attachmentOrigin instanceof DraftPhotoOrigin draft
								? draft.getDraftPhotoThumbnailBottomInset(attachmentKey) : 0;
						target = new PredictivePhotoPresentation.Target(thumbnail, photo, crop,
								view -> attachmentKey.equals(view.getTag(R.id.attachment_gallery_binding)),
								!videoItem, bottomInset);
					}
				}
				String unavailable = target != null ? target.unavailableReason(photo) : attachmentOrigin != null
						? "thumbnail_not_found" : "origin_not_found";
				if (attachmentKey != null && VideoDiagnostics.isExtendedRecording()) {
					VideoDiagnostics.recordUi("predictive_gallery attachment_target media=" + (videoItem ? "video" : "photo")
							+ " result=" + (unavailable == null ? "ready" : unavailable));
				}
				if (unavailable != null) target = null;
				targetReason = unavailable;
			}
			android.graphics.Bitmap expectedGrid = grid;
			boolean expectedWindow = galleryWindow;
			boolean expectedFullscreen = videoFullscreen;
			boolean reveal = GalleryMotionController.getActiveReveal(photo) != null;
			GalleryMotionController.OpeningFrame openingFrame = opening ? galleryMotion.takeOpening(photo, item) : null;
			if (opening && openingFrame == null) return "skip_opening_owner_changed";
			backGesturePhoto = photo;
			backGestureVideo = video;
			// Reveal the real attachment sheet before the player starts to shrink.
			if (videoItem && attachmentOrigin != null) attachmentOrigin.finishVideoOpeningAnimation(attachmentKey);
			if (videoItem) pagerUnit.beginPredictiveVideoBack();
			PredictivePhotoPresentation presentation = new PredictivePhotoPresentation(rootView, photo, dialog.getActionBarView(), target, grid, gridBounds,
							() -> isCurrentPhotoBackRoute(dialog, item, index, expectedWindow, expectedFullscreen) && InterfaceMotion.isPredictiveBackEnabled()
							&& pagerUnit.isPredictiveMediaCurrent(photo, item, video)
							&& (expectedGrid == null || listUnit != null && listUnit.getPredictiveGridScene() == expectedGrid),
							surface, pagerUnit.getPredictiveMediaControls(), item);
			presentation.setReturnToGrid(returnToGrid);
			if (VideoDiagnostics.isExtendedRecording()) {
				VideoDiagnostics.recordUi("predictive_gallery media_geometry " + photo.getGestureDiagnosticState()
						+ " target=" + (target != null) + " grid=" + gridReason
						+ " gridSnapshot=" + (grid != null) + " returnToGrid=" + returnToGrid
						+ " targetReason=" + (targetReason != null ? targetReason : "ready"));
			}
			if (openingFrame != null) presentation.startFromOpening(openingFrame);
			presentation.setRestoredCallback(() -> {
				if (videoItem && pagerUnit != null) pagerUnit.endPredictiveVideoBack();
				if (trimPredictiveGridPending) {
					trimPredictiveGridPending = false;
					releasePredictiveGrid("deferred_" + trimPredictiveGridPendingReason);
					trimPredictiveGridPendingReason = null;
				}
			});
			photoBack = new com.mishiranu.dashchan.widget.PredictiveTransition(rootView, presentation,
					openingFrame != null ? openingFrame.fraction : 0f);
			presentation.setFinishSession(photoBack::finish);
			return openingFrame != null ? "started_opening_handoff" : reveal ? "started_media_reveal_handoff"
					: target != null ? "started_media_thumbnail"
					: grid != null ? "started_media_fade_through_grid" : "started_media_fade_through_no_snapshot";
		}
		View decor = dialog.getWindow().getDecorView();
		if (predictiveBackMotion.start(decor, fromLeft ? 1f : -1f,
				Math.min(decor.getWidth() * com.mishiranu.dashchan.widget.BackMotionSpec.DIALOG_TRAVEL,
						com.mishiranu.dashchan.widget.BackMotionSpec.DIALOG_MAX_TRAVEL_DP * ResourceUtils.obtainDensity(decor)),
				com.mishiranu.dashchan.widget.BackMotionSpec.DIALOG_SHRINK)) {
			predictiveBackDialog = dialog;
			return "started_grid_window";
		}
		return "skip_window_surface_or_layout";
	}
	private String predictiveMediaUnavailableReason() {
		com.mishiranu.dashchan.widget.PhotoView current = pagerUnit != null ? pagerUnit.getMotionMediaPhotoView() : null;
		if (current == null) return "skip_media_unavailable";
		if (!current.isPredictiveMediaAtRest()) {
			if (VideoDiagnostics.isExtendedRecording()) VideoDiagnostics.recordUi(
					"predictive_gallery media_moving " + current.getGestureDiagnosticState());
			return "skip_media_moving";
		}
		if (current.getWidth() <= 0 || current.getHeight() <= 0) return "skip_media_unmeasured";
		return "skip_media_owned";
	}

	@Override
	public void onPredictiveBackProgressed(float progress, boolean fromLeft) {
		if (photoBack != null && photoBack.isTracking()) { photoBack.progress(progress); return; }
		predictiveBackMotion.progress(progress);
	}

	@Override
	public void onPredictiveBackCancelled() {
		if (VideoDiagnostics.isExtendedRecording()) {
			VideoDiagnostics.recordUi("predictive_gallery gesture_end outcome=cancelled tracking=" + isBackPreviewTracking());
		}
		backGestureLocalOwner = null;
		galleryBackGestureStarted = false;
		galleryBackGestureAborted = false;
		backGestureShowcase = null;
		predictiveBackMotion.cancel();
		if ((photoBack == null || !photoBack.isTracking()) && !predictiveBackMotion.isBusy()) predictiveBackDialog = null;
		if (photoBack != null) photoBack.cancel();
	}

	@Override
	public boolean onPredictiveBackCommitted() {
		boolean recording = VideoDiagnostics.isExtendedRecording();
		boolean tracking = recording && isBackPreviewTracking();
		boolean handled = commitPredictiveBack();
		if (recording) {
			VideoDiagnostics.recordUi("predictive_gallery gesture_end outcome=invoked tracking=" + tracking
					+ " handled=" + handled);
		}
		return handled;
	}

	private boolean isBackPreviewTracking() {
		return photoBack != null && photoBack.isTracking() || predictiveBackMotion.isTracking();
	}

	private boolean commitPredictiveBack() {
		if (photoBack != null && photoBack.isCommitting()) return true;
		if (photoBack != null && photoBack.isBusy() && !photoBack.isTracking()) { photoBack.finish(); photoBack = null; }
		if (predictiveBackMotion.isBusy() && !predictiveBackMotion.isTracking() && !predictiveBackMotion.isCommitting()) predictiveBackMotion.finish();
		if (predictiveBackDismissPending || predictiveBackMotion.isCommitting()) return true;
		if (galleryBackGestureAborted) {
			galleryBackGestureStarted = galleryBackGestureAborted = false; resetPredictiveBackView(false); return true;
		}
		if (galleryBackGestureStarted && (getDialog() != predictiveBackDialog ||
				getDialog() != null && (getDialog().localBackAction() != backGestureLocalKind || getDialog().localBackOwner() != backGestureLocalOwner) ||
				pagerUnit != null && (pagerUnit.getCurrentGalleryItem() != backGestureItem || pagerUnit.getCurrentIndex() != backGestureIndex) ||
				galleryMode != backGestureGrid || galleryWindow != backGestureWindow ||
				videoFullscreen != backGestureFullscreen || hiddenForPictureInPicture ||
				showcaseDestroy != backGestureShowcase || photoSwipeClosePending != backGesturePhotoClosePending ||
				(getDialog() != null && getDialog().hasLocalBackAction()) != backGestureLocalAction)) {
			if (VideoDiagnostics.isExtendedRecording()) {
				VideoDiagnostics.recordUi("predictive_gallery preview_commit result=route_changed_before_invocation");
			}
			galleryBackGestureStarted = false; resetPredictiveBackView(false); return true;
		}
		galleryBackGestureStarted = false;
		backGestureLocalOwner = null;
		backGestureShowcase = null;
		if (photoBack != null && photoBack.isTracking()) {
			GalleryDialog expected = predictiveBackDialog; GalleryItem item = backGestureItem; int index = backGestureIndex;
			boolean expectedWindow = backGestureWindow, expectedFullscreen = backGestureFullscreen;
			boolean grid = expectedWindow && !expectedFullscreen;
			com.mishiranu.dashchan.widget.PhotoView photo = backGesturePhoto;
			View video = backGestureVideo;
			return photoBack.commit(() -> {
				if (!isCurrentPhotoBackRoute(expected, item, index, expectedWindow, expectedFullscreen)
						|| !pagerUnit.isPredictiveMediaCurrent(photo, item, video)) {
					if (VideoDiagnostics.isExtendedRecording())
						VideoDiagnostics.recordUi("predictive_gallery preview_commit result=route_changed");
					return;
				}
				if (VideoDiagnostics.isExtendedRecording()) VideoDiagnostics.recordUi(
						"predictive_gallery preview_commit result=" + (grid ? "return_to_grid" : "dismiss_media"));
				if (grid) {
					pagerUnit.publishVideoThumbnail();
					pagerUnit.onBackToGallery(); switchMode(true, false); invalidateListPosition();
				} else {
					predictiveBackDismissPending = true;
					expected.getWindow().setWindowAnimations(0); dismissPhotoAfterMotion(expected);
				}
			});
		}
		if (!predictiveBackMotion.isTracking()) return predictiveBackMotion.isBusy();
		GalleryDialog expected = predictiveBackDialog;
		if (expected == null || getDialog() != expected || hiddenForPictureInPicture ||
				showcaseDestroy != null || galleryWindow && !galleryMode && !videoFullscreen) {
			resetPredictiveBackView(false); return true;
		}
		return predictiveBackMotion.commit(() -> {
			predictiveBackDialog = null;
			if (getDialog() != expected || !expected.isShowing() || hiddenForPictureInPicture ||
					!isAdded() || isRemoving() || expected.hasLocalBackAction() || showcaseDestroy != null ||
					photoSwipeClosePending || galleryMode != backGestureGrid || galleryWindow != backGestureWindow ||
					videoFullscreen != backGestureFullscreen) return;
			predictiveBackDismissPending = true;
			if (expected.getWindow() != null) expected.getWindow().setWindowAnimations(0);
			dismissPhotoAfterMotion(expected);
		});
	}

	private void resetPredictiveBackView(boolean animate) {
		backGestureLocalOwner = null;
		galleryBackGestureAborted |= galleryBackGestureStarted;
		// Keep late-invocation suppression separate from a live route. On focus
		// return an invocation-only Back must not validate an already cleared dialog.
		galleryBackGestureStarted = false;
		backGestureShowcase = null;
		predictiveBackDialog = null;
		if (animate) predictiveBackMotion.cancel(); else predictiveBackMotion.finish();
		if (photoBack != null) { if (animate) photoBack.cancel(); else photoBack.finish(); }
		if (!animate) photoBack = null;
		backGesturePhoto = null;
		backGestureVideo = null;
	}
	void onPredictiveBackWindowFocusChanged(boolean hasFocus) {
		if (hasFocus) galleryBackGestureAborted = false;
		else { resetPredictiveBackView(false); finishGalleryMotion(); }
	}
	private boolean isCurrentPhotoBackRoute(GalleryDialog dialog, GalleryItem item, int index, boolean expectedWindow,
			boolean expectedFullscreen) {
		return isAdded() && !isRemoving() && dialog != null && getDialog() == dialog && dialog.isShowing()
				&& pagerUnit != null && pagerUnit.getCurrentGalleryItem() == item && pagerUnit.getCurrentIndex() == index
				&& galleryWindow == expectedWindow && videoFullscreen == expectedFullscreen
				&& !galleryMode && !hiddenForPictureInPicture && showcaseDestroy == null
				&& !photoSwipeClosePending && !dialog.hasLocalBackAction();
	}

	void finishPredictiveBack() {
		resetPredictiveBackView(false);
	}
	void onPredictiveBackSettingsChanged() {
		finishPredictiveBack();
		if (!InterfaceMotion.isPredictiveBackEnabled()) releasePredictiveGrid("predictive_disabled");
	}
	private boolean trimPredictiveGridPending;
	private String trimPredictiveGridPendingReason;
	private com.mishiranu.dashchan.widget.PreviewMemoryPolicy previewMemory;
	private boolean evictPredictivePreviews() {
		if (photoBack != null && photoBack.isBusy()) return false;
		return releasePredictiveGrid("budget_pressure");
	}
	private boolean releasePredictiveGrid(String reason) {
		if (listUnit == null || !listUnit.hasPredictiveGrid()) return false;
		long before = com.mishiranu.dashchan.widget.BackPreviewBudget.usedBytes();
		listUnit.clearPredictiveGrid(reason);
		if (VideoDiagnostics.isExtendedRecording()) VideoDiagnostics.recordUi("predictive_gallery snapshot_removed reason="
				+ reason + " released_bytes=" + (before - com.mishiranu.dashchan.widget.BackPreviewBudget.usedBytes()));
		return true;
	}
	private void trimPredictivePreviews(String reason) {
		// Keep an in-flight photo's grid and route valid until it finishes. Its renderer owns a lease.
		if (photoBack != null && photoBack.isBusy()) {
			trimPredictiveGridPending = true; trimPredictiveGridPendingReason = reason;
			if (VideoDiagnostics.isExtendedRecording()) VideoDiagnostics.recordUi("predictive_gallery cache_clear_deferred reason=" + reason);
			return;
		}
		trimPredictiveGridPending = false; trimPredictiveGridPendingReason = null;
		releasePredictiveGrid(reason);
	}

	@Override
	public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
		// Dialog.onRestoreInstanceState can create the menu before Fragment.onStart.
		// Its static structure depends on the dialog theme, not on GalleryInstance.
		GalleryDialog dialog = getDialog();
		Context context = dialog != null ? dialog.getContext()
				: new ContextThemeWrapper(requireContext(), R.style.Theme_Gallery);
		if (isDraftPhoto()) {
			Drawable icon = context.getDrawable(R.drawable.ic_settings).mutate();
			icon.setTint(ResourceUtils.getColor(context, android.R.attr.textColorPrimary));
			menu.add(0, R.id.menu_draft_photo_options, 0, R.string.pe_file_options)
					.setIcon(icon).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
		}
		menu.add(0, R.id.menu_save, 0, R.string.save)
				.setIcon(ResourceUtils.getActionBarIcon(context, R.attr.iconActionSave))
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
		menu.add(0, R.id.menu_refresh, 0, R.string.refresh)
				.setIcon(ResourceUtils.getActionBarIcon(context, R.attr.iconActionRefresh))
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
		menu.add(0, R.id.menu_filter, 0, R.string.filter)
				.setIcon(R.drawable.ic_action_filter)
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
		menu.add(0, R.id.menu_select, 0, R.string.select)
				.setIcon(ResourceUtils.getActionBarIcon(context, R.attr.iconActionSelect))
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
		menu.add(0, R.id.menu_gallery_share_file, 0, R.string.share_file)
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
		menu.add(0, R.id.menu_soyjak_file_on_site, 0, R.string.soyjak_file_on_site);
		menu.add(0, R.id.menu_tiktok_filter, 0, R.string.tiktok_filter)
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
	}

	private boolean isGalleryMenuReady() {
		return initializedDialog != null && initializedDialog == getDialog()
				&& instance != null && pagerUnit != null && listUnit != null;
	}

	@Override
	public void onPrepareMenu(@NonNull Menu menu) {
		shareMenuTarget = null;
		for (int i = 0; i < menu.size(); i++) {
			menu.getItem(i).setVisible(false);
		}
		if (!isGalleryMenuReady() || isSoyjakPendingImage()) {
			return;
		}
		if (isDraftPhoto()) {
			menu.findItem(R.id.menu_draft_photo_options).setVisible(pagerUnit.getCurrentGalleryItem() != null);
			return;
		}
		GalleryItem currentItem = pagerUnit.getCurrentGalleryItem();
		boolean modernVideo = !galleryMode && Preferences.usesVideoPanelControls()
				&& currentItem != null && currentItem.isOpenableVideo(Chan.get(instance.chanName));
		// Let Toolbar remeasure the title/subtitle using the space released by this action.
		// Restore the original placement when paging to a photo or returning to the grid.
		menu.findItem(R.id.menu_refresh).setShowAsAction(modernVideo
				? MenuItem.SHOW_AS_ACTION_NEVER : MenuItem.SHOW_AS_ACTION_ALWAYS);
		if (!galleryMode) {
			menu.findItem(R.id.menu_tiktok_filter).setVisible(currentItem != null);
			menu.findItem(R.id.menu_soyjak_file_on_site).setVisible(currentItem != null && "soyjak".equals(instance.chanName));
			menu.findItem(R.id.menu_refresh).setEnabled(true).setTitle(R.string.refresh);
			PagerUnit.OptionsMenuCapabilities capabilities = pagerUnit != null
					? pagerUnit.obtainOptionsMenuCapabilities() : null;
			if (capabilities != null && capabilities.available) {
				menu.findItem(R.id.menu_save).setVisible(capabilities.save && !pagerUnit.hasVideoSaveControl());
				menu.findItem(R.id.menu_refresh).setVisible(capabilities.refresh);
				if (capabilities.shareFile && currentItem != null && currentItem.isVideo(Chan.get(instance.chanName))) {
					shareMenuTarget = currentItem;
					menu.findItem(R.id.menu_gallery_share_file).setVisible(true);
				}
			}
			if (pagerUnit != null) {
				pagerUnit.invalidatePopupMenu();
			}
		} else {
			MenuItem filterItem = menu.findItem(R.id.menu_filter);
			menu.findItem(R.id.menu_refresh).setVisible(canRefreshGallery()).setEnabled(!galleryRefreshing)
					.setTitle(R.string.gallery_refresh);
			filterItem.setVisible(listUnit.areItemsSelectable());
			Drawable filterIcon = instance.context.getDrawable(R.drawable.ic_action_filter).mutate();
			filterIcon.setTint(isGalleryFilterActive()
					? ThemeEngine.getTheme(instance.context).accent : Color.WHITE);
			filterItem.setIcon(filterIcon);
			menu.findItem(R.id.menu_select).setVisible(listUnit.areItemsSelectable());
		}
	}

	@Override
	public boolean onMenuItemSelected(@NonNull MenuItem item) {
		if (item.getItemId() == android.R.id.home) {
			if (!requestPhotoClose()) dismiss();
			return true;
		}
		// Ignore stale menu actions during creation/teardown or in an empty gallery.
		if (!isGalleryMenuReady() || isSoyjakPendingImage()) {
			return false;
		}
		if (item.getItemId() == R.id.menu_draft_photo_options && isDraftPhoto()) {
			showDraftPhotoOptions();
			return true;
		}
		PagerInstance.ViewHolder holder = pagerUnit.getCurrentHolder();
		if (item.getItemId() == R.id.menu_soyjak_file_on_site) {
			if (galleryMode || !"soyjak".equals(instance.chanName) || holder == null || holder.galleryItem == null) return false;
			Chan chan = Chan.get(instance.chanName);
			NavigationUtils.handleUri(requireContext(), null,
					holder.galleryItem.getFileUri(chan), NavigationUtils.BrowserType.EXTERNAL);
		} else if (item.getItemId() == R.id.menu_gallery_share_file) {
			if (galleryMode || isDraftPhoto() || shareMenuTarget == null) return false;
			pagerUnit.shareFile(shareMenuTarget);
		} else if (item.getItemId() == R.id.menu_save) {
			if (holder == null || holder.galleryItem == null) return false;
			downloadGalleryItem(holder.galleryItem);
		} else if (item.getItemId() == R.id.menu_refresh) {
			if (galleryMode) {
				refreshGallery();
				return true;
			}
			if (holder == null || holder.galleryItem == null) return false;
			pagerUnit.refreshCurrent();
		} else if (item.getItemId() == R.id.menu_filter) {
			showGalleryFilterDialog();
		} else if (item.getItemId() == R.id.menu_tiktok_filter) {
			pagerUnit.showTikTokFilterDialog();
		} else if (item.getItemId() == R.id.menu_select) {
			listUnit.startSelectionMode(null);
		}
		return true;
	}

	@Override
	public Window getWindow() {
		GalleryDialog dialog = getDialog();
		return dialog != null ? dialog.getWindow() : null;
	}

	@Override
	public View getGalleryToolbar() {
		GalleryDialog dialog = getDialog();
		return dialog != null ? dialog.getActionBarView() : null;
	}

	@Override
	public void downloadGalleryItem(GalleryItem galleryItem) {
		DownloadService.Binder binder = ((FragmentHandler) requireActivity()).getDownloadBinder();
		if (binder != null) {
			Chan chan = Chan.get(instance.chanName);
			Window window = getWindow();
			View feedbackView = galleryItem.isImage(chan) && window != null ? window.getDecorView() : null;
			binder.downloadStorage(new DownloadService.RequestItem(galleryItem.getFileUri(chan),
					galleryItem.getFileName(chan), galleryItem.originalName, feedbackView),
					chan.name, galleryItem.boardName, galleryItem.threadNumber, getThreadTitle());
		}
	}

	@Override
	public void downloadGalleryItems(List<GalleryItem> galleryItems) {
		String boardName = null;
		String threadNumber = null;
		Chan chan = Chan.get(instance.chanName);
		ArrayList<DownloadService.RequestItem> requestItems = new ArrayList<>();
		for (GalleryItem galleryItem : galleryItems) {
			if (requestItems.size() == 0) {
				boardName = galleryItem.boardName;
				threadNumber = galleryItem.threadNumber;
			} else if (boardName != null || threadNumber != null) {
				if (!CommonUtils.equals(boardName, galleryItem.boardName) ||
						!CommonUtils.equals(threadNumber, galleryItem.threadNumber)) {
					// Images from different threads, so don't use them to mark files and folders
					boardName = null;
					threadNumber = null;
				}
			}
			requestItems.add(new DownloadService.RequestItem(galleryItem.getFileUri(chan),
					galleryItem.getFileName(chan), galleryItem.originalName));
		}
		if (requestItems.size() > 0) {
			DownloadService.Binder binder = ((FragmentHandler) requireActivity()).getDownloadBinder();
			if (binder != null) {
				binder.downloadStorage(requestItems, true, instance.chanName,
						boardName, threadNumber, getThreadTitle());
			}
		}
	}

	@Override
	public void onSaveInstanceState(@NonNull Bundle outState) {
		super.onSaveInstanceState(outState);
		saveGalleryState(outState);
	}

	private void saveGalleryState(Bundle outState) {
		rememberViewport();
		if (instance == null && restorationState != null) outState.putAll(restorationState);
		GalleryRestoreDiagnostics.observe("Audit/Gallery/tokenInSavedState", galleryState.restoreToken);
		outState.putString(EXTRA_RESTORE, galleryState.restoreToken);
		outState.putString(EXTRA_FILTER, galleryFilter);
		outState.putString(EXTRA_SORT, gallerySort.name());
		GalleryViewportMemory.Snapshot viewport = galleryState.viewport;
		if (viewport != null) {
			Bundle snapshot = new Bundle();
			snapshot.putString("item", viewport.itemKey);
			snapshot.putInt("offset", viewport.offset);
			snapshot.putInt("width", viewport.width);
			snapshot.putInt("columns", viewport.columns);
			outState.putBundle(EXTRA_GRID_VIEWPORT, snapshot);
		}
		outState.putBoolean(EXTRA_PIP_WINDOW_RETIRED, retirePictureInPictureGallery || hiddenForPictureInPicture);
		if (instance == null) return;
		if (pagerUnit != null) {
			outState.putInt(EXTRA_POSITION, pagerUnit.getCurrentIndex());
			pagerUnit.savePagingState(outState);
			GalleryItem selected = pagerUnit.getCurrentGalleryItem();
			if (selected != null && selected.getFileUri(Chan.get(instance.chanName)) != null
					&& selected.getFileUri(Chan.get(instance.chanName)).toString().length() <= 8192) {
				GalleryRestoreCodec.Item item = GalleryRestoreStore.describe(selected, Chan.get(instance.chanName));
				Bundle attachment = new Bundle();
				attachment.putString("uri", item.uri());
				attachment.putString("board", item.board()); attachment.putString("thread", item.thread());
				attachment.putString("post", item.post());
				outState.putBundle(EXTRA_ATTACHMENT, attachment);
			}
		}
		if (listUnit != null) {
			outState.putIntArray(EXTRA_SELECTED, listUnit.getSelectedPositions());
			androidx.recyclerview.widget.RecyclerView.LayoutManager manager = listUnit.getRecyclerView().getLayoutManager();
			if (manager instanceof androidx.recyclerview.widget.LinearLayoutManager) {
				outState.putInt(EXTRA_GRID_POSITION, ((androidx.recyclerview.widget.LinearLayoutManager) manager)
						.findFirstVisibleItemPosition());
			}
		}
		outState.putBoolean(EXTRA_GALLERY_WINDOW, galleryWindow);
		outState.putBoolean(EXTRA_GALLERY_MODE, galleryMode);
		outState.putBoolean(EXTRA_SYSTEM_UI_VISIBILITY,
				FlagUtils.get(systemUiVisibilityFlags, GalleryInstance.Flags.LOCKED_USER));
		outState.putBoolean(EXTRA_VIDEO_FULLSCREEN, videoFullscreen);
		outState.putInt(EXTRA_VIDEO_FULLSCREEN_PREVIOUS_ORIENTATION, videoFullscreenPreviousOrientation);
		outState.putInt(EXTRA_VIDEO_FULLSCREEN_PREVIOUS_SYSTEM_UI_FLAGS,
				videoFullscreenPreviousSystemUiFlags);
		outState.putBoolean(EXTRA_VIDEO_FULLSCREEN_REQUESTED_ORIENTATION,
				videoFullscreenRequestedOrientation);
	}

	private static final int GALLERY_TRANSITION_DURATION = 150;

	private boolean isCachedMediaGallery() {
		return Preferences.isCachedMediaGalleryEnabled() && allGalleryItems != null && !allGalleryItems.isEmpty()
				&& CachedMedia.isCachedThumbnail(allGalleryItems.get(0).getThumbnailUri(Chan.get(getChanName())));
	}

	private long cachedMediaDate(GalleryItem item) {
		return CachedMedia.lastAccessSeconds(item.getThumbnailUri(Chan.get(getChanName())));
	}

	private void updateCachedMediaScrubber() {
		if (cachedMediaScrubber != null && listUnit != null) {
			RecyclerView grid = listUnit.getRecyclerView();
			ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) grid.getLayoutParams();
			cachedMediaScrubber.setRightInset(params.rightMargin);
			cachedMediaScrubber.geometry(galleryMode && (gallerySort == GallerySort.POST_ORDER
					|| gallerySort == GallerySort.OLDEST_FIRST), grid.getPaddingTop(), grid.getPaddingBottom());
		}
	}

	private void switchMode(boolean galleryMode, boolean animated) {
		resetPredictiveBackView(false);
		instance.logNavigation("mode_change fromGrid=" + this.galleryMode + " toGrid=" + galleryMode
				+ " index=" + pagerUnit.getCurrentIndex() + " animated=" + animated);
		finishGalleryMotion();
		int duration = animated ? (InterfaceMotion.isEnabled() ? 300 : GALLERY_TRANSITION_DURATION) : 0;
		pagerUnit.switchMode(galleryMode, duration);
		listUnit.switchMode(galleryMode, duration);
		if (galleryMode) {
			updateGalleryModeTitle();
		}
		modifySystemUiVisibility(GalleryInstance.Flags.LOCKED_GRID, galleryMode);
		this.galleryMode = galleryMode;
		updateCachedMediaScrubber();
		if (galleryMode) {
			new CornerAnimator(0xa0, 0xc0);
		} else {
			int alpha = Color.alpha(ACTION_BAR_COLOR);
			new CornerAnimator(alpha, alpha);
		}
		invalidateOptionsMenu();
		if (!galleryMode) {
			displayShowcase();
		}
	}

	public boolean enterPictureInPictureIfPlaying() {
		return pagerUnit != null && !hiddenForPictureInPicture
				&& pagerUnit.enterPictureInPictureIfPlaying();
	}

	private static class GalleryFilterOption {
		public final String value;
		public final String title;
		public final int count;

		public GalleryFilterOption(String value, String title, int count) {
			this.value = value;
			this.title = title;
			this.count = count;
		}
	}

	private static String getGalleryExtension(GalleryItem galleryItem, Chan chan) {
		String extension = StringUtils.getFileExtension(galleryItem.getFileName(chan));
		if (StringUtils.isEmpty(extension)) {
			return "";
		}
		extension = extension.toLowerCase(Locale.US);
		return "jpeg".equals(extension) ? "jpg" : extension;
	}

	private List<GalleryFilterOption> createGalleryFilterOptions() {
		Chan chan = Chan.get(instance.chanName);
		int pictures = 0;
		int gifs = 0;
		int videos = 0;
		for (GalleryItem galleryItem : allGalleryItems) {
			String extension = getGalleryExtension(galleryItem, chan);
			if ("gif".equals(extension)) {
				gifs++;
			} else if (galleryItem.isVideo(chan)) {
				videos++;
			} else if (galleryItem.isImage(chan)) {
				pictures++;
			}
		}

		ArrayList<GalleryFilterOption> options = new ArrayList<>();
		options.add(new GalleryFilterOption(FILTER_ALL, getString(R.string.gallery_filter_all_files),
				allGalleryItems.size()));
		if (pictures > 0) {
			options.add(new GalleryFilterOption(FILTER_PICTURES,
					getString(R.string.gallery_filter_pictures), pictures));
		}
		if (gifs > 0) {
			options.add(new GalleryFilterOption(FILTER_GIF, getString(R.string.gallery_filter_gif), gifs));
		}
		if (videos > 0) {
			options.add(new GalleryFilterOption(FILTER_VIDEO, getString(R.string.gallery_filter_video), videos));
		}
		return options;
	}

	private boolean matchesGalleryFilter(GalleryItem galleryItem, Chan chan, String filter) {
		String extension = getGalleryExtension(galleryItem, chan);
		switch (filter) {
			case FILTER_PICTURES: {
				return galleryItem.isImage(chan) && !"gif".equals(extension);
			}
			case FILTER_GIF: {
				return "gif".equals(extension);
			}
			case FILTER_VIDEO: {
				return galleryItem.isVideo(chan);
			}
			case FILTER_ALL: {
				return true;
			}
			default: {
				return false;
			}
		}
	}

	private static long getGalleryResolution(GalleryItem galleryItem) {
		return (long) galleryItem.width * galleryItem.height;
	}

	private static int compareKnownValues(long left, long right, boolean descending) {
		if (left <= 0 || right <= 0) {
			if (left <= 0 && right <= 0) {
				return 0;
			}
			return left <= 0 ? 1 : -1;
		}
		return descending ? Long.compare(right, left) : Long.compare(left, right);
	}

	private void applyGalleryFilter(String filter, GallerySort sort) {
		applyGalleryFilter(filter, sort, false);
	}

	private void applyGalleryFilter(String filter, GallerySort sort, boolean refresh) {
		List<GalleryItem> oldItems = refresh ? new ArrayList<>(instance.galleryItems) : null;
		// Capture the actual grid BEFORE replacing its backing list. The pager may
		// still point to the image used to enter the gallery, far from this viewport.
		ListUnit.FilterViewport viewport = !refresh && galleryMode ? listUnit.captureFilterViewport() : null;
		boolean preserveEdges = sort == gallerySort;
		GalleryItem currentGalleryItem = pagerUnit.getCurrentGalleryItem();
		if (refresh && currentGalleryItem == null && !instance.galleryItems.isEmpty()) {
			currentGalleryItem = instance.galleryItems.get(Math.max(0,
					Math.min(pagerUnit.getCurrentIndex(), instance.galleryItems.size() - 1)));
		}
		Chan chan = Chan.get(instance.chanName);
		List<GalleryItem> galleryItems = filteredGalleryItems(allGalleryItems, chan, filter, sort);
		instance.galleryItems.clear();
		instance.galleryItems.addAll(galleryItems);
		int position = currentGalleryItem != null ? instance.galleryItems.indexOf(currentGalleryItem) : -1;
		if (refresh) {
			if (position < 0) position = 0;
			listUnit.onGalleryItemsRefreshed(oldItems);
			pagerUnit.onGalleryItemsRefreshed(position);
			updateTitle();
			if (galleryMode) updateGalleryModeTitle();
			invalidateOptionsMenu();
			return;
		}
		int gridPosition = viewport != null ? GalleryFilterPosition.resolve(allGalleryItems,
				instance.galleryItems, viewport.item, viewport.atStart, viewport.atEnd, preserveEdges) : -1;
		if (position < 0) {
			position = gridPosition >= 0 ? gridPosition : GalleryFilterPosition.resolve(allGalleryItems,
					instance.galleryItems, currentGalleryItem, false, false, false);
			if (position < 0) position = 0;
		}
		listUnit.onGalleryItemsChanged();
		if (cachedMediaScrubber != null) {
			cachedMediaScrubber.reset();
			updateCachedMediaScrubber();
		}
		pagerUnit.onGalleryItemsChanged(position);
		if (galleryMode) {
			if (gridPosition < 0) gridPosition = position;
			int offset = viewport != null && !(preserveEdges && (viewport.atStart || viewport.atEnd))
					? viewport.offset : 0;
			listUnit.restoreFilterPosition(gridPosition, offset);
			instance.logNavigation("filter_position schema=1 index=" + gridPosition + " offset=" + offset
					+ " anchor=" + (viewport != null) + " preserveEdges=" + preserveEdges
					+ " start=" + (viewport != null && viewport.atStart)
					+ " end=" + (viewport != null && viewport.atEnd));
			updateGalleryModeTitle();
		} else {
			updateTitle();
		}
		invalidateOptionsMenu();
	}

	private List<GalleryItem> filteredGalleryItems(List<GalleryItem> source, Chan chan, String filter, GallerySort sort) {
		ArrayList<GalleryItem> galleryItems = new ArrayList<>();
		for (GalleryItem galleryItem : source) {
			if (matchesGalleryFilter(galleryItem, chan, filter)) {
				galleryItems.add(galleryItem);
			}
		}
		if (galleryItems.isEmpty()) {
			filter = FILTER_ALL;
			galleryItems.addAll(source);
		}
		switch (sort) {
			case NEWEST_FIRST: {
				Collections.reverse(galleryItems);
				break;
			}
			case OLDEST_FIRST: {
				galleryItems.sort(java.util.Comparator.comparingLong(this::cachedMediaDate));
				break;
			}
			case LARGEST_FIRST: {
				galleryItems.sort((left, right) -> compareKnownValues(left.size, right.size, true));
				break;
			}
			case SMALLEST_FIRST: {
				galleryItems.sort((left, right) -> compareKnownValues(left.size, right.size, false));
				break;
			}
			case HIGHEST_RESOLUTION: {
				galleryItems.sort((left, right) -> compareKnownValues(getGalleryResolution(left),
						getGalleryResolution(right), true));
				break;
			}
			case POST_ORDER: {
				break;
			}
		}

		galleryFilter = filter;
		gallerySort = sort;
		return galleryItems;
	}

	private void updateGalleryModeTitle() {
		int count = instance.galleryItems.size();
		int total = allGalleryItems.size();
		CharSequence subtitle = count == total ? getResources()
				.getQuantityString(R.plurals.number_files__format, count, count)
				: getString(R.string.gallery_filtered_count__format, count, total);
		getDialog().setTitleSubtitle(getString(isCachedMediaGallery() ? R.string.cached_media : R.string.gallery), subtitle);
		titleSubtitle = null;
	}

	private boolean isGalleryFilterActive() {
		return !FILTER_ALL.equals(galleryFilter) || gallerySort != GallerySort.POST_ORDER;
	}

	private TextView createGalleryFilterSection(Context context, int textResId, int topPadding) {
		TextView textView = new TextView(context);
		ThemeEngine.applyStyle(textView);
		textView.setText(textResId);
		textView.setTextColor(ThemeEngine.getTheme(context).accent);
		textView.setTextSize(14f);
		textView.setPadding(0, topPadding, 0, topPadding / 3);
		com.mishiranu.dashchan.widget.InterfaceAppearance.standardFieldLabel(textView);
		if (com.mishiranu.dashchan.widget.InterfaceAppearance.isEnabled(context))
			textView.setPadding(0, Math.round(16f * ResourceUtils.obtainDensity(context)), 0,
					Math.round(8f * ResourceUtils.obtainDensity(context)));
		return textView;
	}

	private static RadioButton createGalleryFilterRadio(Context context, CharSequence text) {
		RadioButton radioButton = new RadioButton(context);
		ThemeEngine.applyStyle(radioButton);
		radioButton.setId(View.generateViewId());
		radioButton.setText(text);
		return radioButton;
	}

	private void showGalleryFilterDialog() {
		Context context = getDialog().getContext();
		float density = ResourceUtils.obtainDensity(context);
		int horizontalPadding = (int) (24f * density);
		int verticalPadding = (int) (12f * density);
		LinearLayout container = new LinearLayout(context);
		container.setOrientation(LinearLayout.VERTICAL);
		container.setPadding(horizontalPadding, 0, horizontalPadding, verticalPadding);

		RadioGroup filterGroup = new RadioGroup(context);
		Map<Integer, String> filterValues = new LinkedHashMap<>();
		List<GalleryFilterOption> filterOptions = createGalleryFilterOptions();
		container.addView(createGalleryFilterSection(context, R.string.gallery_filter_show, verticalPadding));
		for (GalleryFilterOption option : filterOptions) {
			RadioButton radioButton = createGalleryFilterRadio(context,
					getString(R.string.gallery_filter_option_with_count__format, option.title, option.count));
			filterValues.put(radioButton.getId(), option.value);
			filterGroup.addView(radioButton);
			if (option.value.equals(galleryFilter)) {
				radioButton.setChecked(true);
			}
		}
		container.addView(filterGroup);

		container.addView(createGalleryFilterSection(context, R.string.sorting, verticalPadding));
		RadioGroup sortGroup = new RadioGroup(context);
		Map<Integer, GallerySort> sortValues = new LinkedHashMap<>();
		boolean cache = isCachedMediaGallery();
		int[] sortTitles = cache ? new int[] {R.string.gallery_sort_newest_first, R.string.cached_media_oldest_first}
				: new int[] {R.string.gallery_sort_post_order, R.string.gallery_sort_newest_first,
						R.string.gallery_sort_largest_first, R.string.gallery_sort_smallest_first,
						R.string.gallery_sort_highest_resolution};
		GallerySort[] sorts = cache ? new GallerySort[] {GallerySort.POST_ORDER, GallerySort.OLDEST_FIRST}
				: new GallerySort[] {GallerySort.POST_ORDER, GallerySort.NEWEST_FIRST, GallerySort.LARGEST_FIRST,
						GallerySort.SMALLEST_FIRST, GallerySort.HIGHEST_RESOLUTION};
		for (int i = 0; i < sorts.length; i++) {
			RadioButton radioButton = createGalleryFilterRadio(context, getString(sortTitles[i]));
			sortValues.put(radioButton.getId(), sorts[i]);
			sortGroup.addView(radioButton);
			if (sorts[i] == gallerySort) {
				radioButton.setChecked(true);
			}
		}
		container.addView(sortGroup);

		ScrollView scrollView = new ScrollView(context);
		scrollView.addView(container);
		com.mishiranu.dashchan.widget.InterfaceAppearance.standardCustomContent(container);
		MotionDialogBuilder.standard(context).setTitle(R.string.gallery_filter).setView(scrollView)
				.setNegativeButton(android.R.string.cancel, null)
				.setNeutralButton(R.string.gallery_filter_reset, (dialog, which) ->
						applyGalleryFilter(FILTER_ALL, GallerySort.POST_ORDER))
				.setPositiveButton(android.R.string.ok, (dialog, which) -> {
					String filter = filterValues.get(filterGroup.getCheckedRadioButtonId());
					GallerySort sort = sortValues.get(sortGroup.getCheckedRadioButtonId());
					applyGalleryFilter(filter != null ? filter : FILTER_ALL,
							sort != null ? sort : GallerySort.POST_ORDER);
				}).show();
	}

	private class CornerAnimator implements Runnable {
		private final long startTime = SystemClock.elapsedRealtime();
		private final int fromActionBarAlpha, toActionBarAlpha, fromStatusBarAlpha, toStatusBarAlpha;
		private ValueAnimator modernAnimator;
		private static final int INTERVAL = 200;

		public CornerAnimator(int actionBarAlpha, int statusBarAlpha) {
			if (cornerAnimator != null) cornerAnimator.cancel();
			Drawable drawable = getDialog().getActionBarView().getBackground();
			fromActionBarAlpha = Color.alpha(drawable instanceof ColorDrawable ? ((ColorDrawable) drawable).getColor() : statusBarAlpha);
			toActionBarAlpha = actionBarAlpha;
			fromStatusBarAlpha = Color.alpha(ViewUtils.getStatusBarColor(getWindow()));
			toStatusBarAlpha = statusBarAlpha;
			if (fromActionBarAlpha != toActionBarAlpha || fromStatusBarAlpha != toStatusBarAlpha) {
				cornerAnimator = this;
				if (InterfaceMotion.isEnabled()) {
					modernAnimator = ValueAnimator.ofFloat(0f, 1f);
					modernAnimator.setDuration(InterfaceMotion.duration(INTERVAL));
					modernAnimator.setInterpolator(InterfaceMotion.STANDARD);
					modernAnimator.addUpdateListener(value -> {
						if (cornerAnimator != this || !apply((float) value.getAnimatedValue())) cancel();
					});
					modernAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
						@Override public void onAnimationEnd(android.animation.Animator animation) {
							if (cornerAnimator == CornerAnimator.this) cornerAnimator = null;
						}
					});
					modernAnimator.start();
				} else run();
			}
		}
		private boolean apply(float progress) {
			GalleryDialog dialog = getDialog();
			if (dialog == null || rootView == null || getWindow() == null) return false;
			int actionBarColor = ((int) AnimationUtils.lerp(fromActionBarAlpha, toActionBarAlpha, progress) << 24)
					| (0x00ffffff & ACTION_BAR_COLOR);
			dialog.getActionBarView().setBackgroundColor(actionBarColor);
			View actionContextBar = dialog.getActionContextBarView();
			if (actionContextBar != null) actionContextBar.setBackgroundColor(actionBarColor);
			int color = ((int) AnimationUtils.lerp(fromStatusBarAlpha, toStatusBarAlpha, progress) << 24)
					| (0x00ffffff & ACTION_BAR_COLOR);
			ViewUtils.setStatusBarColor(getWindow(), color); ViewUtils.setNavigationBarColor(getWindow(), color);
			return true;
		}
		@Override public void run() {
			float progress = Math.min((float) (SystemClock.elapsedRealtime() - startTime) / INTERVAL, 1f);
			if (!apply(progress)) { cancel(); return; }
			if (progress < 1f) rootView.postOnAnimation(this);
			else if (cornerAnimator == this) cornerAnimator = null;
		}
		public void cancel() {
			if (rootView != null) rootView.removeCallbacks(this);
			if (modernAnimator != null) { modernAnimator.cancel(); modernAnimator = null; }
			if (cornerAnimator == this) cornerAnimator = null;
		}
	}

	@Override
	public void onCreateActionContextBarView() {
		GalleryDialog dialog = getDialog();
		Drawable drawable = dialog.getActionBarView().getBackground();
		if (drawable instanceof ColorDrawable) {
			dialog.getActionContextBarView().setBackgroundColor(((ColorDrawable) drawable).getColor());
		}
	}

	@Override
	public void modifyVerticalSwipeState(boolean ignoreIfGallery, float value) {
		if (ignoreIfGallery || galleryWindow) {
			value = 0f;
		}
		if (rootView == null) return;
		float amount = Math.max(0f, Math.min(1f, 1f - value));
		rootView.getBackground().setAlpha((int) (0xff * amount));
		GalleryDialog dialog = getDialog();
		if (InterfaceMotion.isEnabled() && dialog != null && amount < 1f) {
			swipeChrome.fade(amount, dialog.getActionBarView(), dialog.getActionContextBarView());
		} else swipeChrome.reset();
	}

	@Override
	public void updateTitle() {
		PagerInstance.ViewHolder holder = pagerUnit.getCurrentHolder();
		if (holder != null && holder.galleryItem != null) {
			setTitle(holder.galleryItem, holder.mediaSummary, pagerUnit.getCurrentIndex());
		}
	}

	private void setTitle(GalleryItem galleryItem, PagerInstance.MediaSummary mediaSummary, int position) {
		String fileName = galleryItem.getFileName(Chan.get(instance.chanName));
		if (!StringUtils.isEmpty(galleryItem.originalName)) {
			fileName = galleryItem.originalName;
		}
		int count = instance.galleryItems.size();
		StringBuilder builder = new StringBuilder().append(position + 1).append('/').append(count);
		if (mediaSummary.width > 0 && mediaSummary.height > 0) {
			builder.append(", ").append(mediaSummary.width).append('×').append(mediaSummary.height);
		}
		if (mediaSummary.size > 0) {
			builder.append(", ").append(StringUtils.formatFileSize(mediaSummary.size, false));
		}
		titleSubtitle = new Pair<>(fileName, builder);
		GalleryDialog dialog = getDialog();
		if (dialog != null) {
			dialog.setTitleSubtitle(fileName, builder);
		}
	}

	@Override
	public void navigateGalleryOrFinish(boolean enableGalleryMode) {
		if (enableGalleryMode && !galleryWindow && !isSoyjakPendingImage()) {
			galleryWindow = true;
		}
		if (!returnToGallery()) {
			getWindow().getDecorView().post(this::dismiss);
		}
	}

	@Override
	public VideoPipActivity.GalleryRestoreData createPictureInPictureGalleryRestoreData() {
		if (instance == null || pagerUnit == null || instance.galleryItems.isEmpty()) {
			return null;
		}
		int imageIndex = Math.max(0, Math.min(pagerUnit.getCurrentIndex(), instance.galleryItems.size() - 1));
		// Keep navigation state, but not the old window/player lifecycle. The return
		// always opens the selected video in a freshly prepared destination window.
		Bundle dialogState = new Bundle();
		dialogState.putInt(EXTRA_POSITION, imageIndex);
		pagerUnit.savePagingState(dialogState);
		dialogState.putBoolean(EXTRA_GALLERY_WINDOW, galleryWindow);
		dialogState.putBoolean(EXTRA_GALLERY_MODE, false);
		dialogState.putBoolean(EXTRA_SYSTEM_UI_VISIBILITY,
				FlagUtils.get(systemUiVisibilityFlags, GalleryInstance.Flags.LOCKED_USER));
		android.os.Parcelable gridState = listUnit != null
				&& listUnit.getRecyclerView().getLayoutManager() != null
				? listUnit.getRecyclerView().getLayoutManager().onSaveInstanceState() : null;
		return new VideoPipActivity.GalleryRestoreData(instance.chanName,
				new ArrayList<>(instance.galleryItems), imageIndex, getThreadTitle(), getNavigatePostMode(),
				new ArrayList<>(allGalleryItems != null ? allGalleryItems : instance.galleryItems),
				dialogState, gridState, galleryFilter, gallerySort.name());
	}

	@Override
	public void setGalleryVisibleForPictureInPicture(boolean visible) {
		hiddenForPictureInPicture = !visible;
		GalleryDialog dialog = getDialog();
		if (dialog != null) {
			if (visible) {
				dialog.show();
				invalidateSystemUiVisibility();
			} else {
				dialog.hide();
			}
		}
	}

	@Override
	public void bringGalleryToForeground(Context context) {
		Activity activity = getActivity();
		if (activity != null) {
			Intent intent = (activity instanceof MainActivity ? MainNavigationIntent.create(context)
					: new Intent(context, activity.getClass()))
					.setAction(C.ACTION_RETURN_FROM_PICTURE_IN_PICTURE)
					.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
							| Intent.FLAG_ACTIVITY_SINGLE_TOP);
			context.startActivity(intent);
		}
	}

	@Override
	public void closeGallery() {
		boolean wasHiddenForPictureInPicture = hiddenForPictureInPicture;
		hiddenForPictureInPicture = false;
		if (wasHiddenForPictureInPicture) {
			dismissAfterPlayerClose();
			return;
		}
		Window window = getWindow();
		if (window == null || !window.getDecorView().post(this::dismissAfterPlayerClose)) {
			dismissAfterPlayerClose();
		}
	}

	private void dismissAfterPlayerClose() {
		// A PiP player can finish after its source activity saved state or was destroyed.
		// Check at execution time as this method may also run from a posted callback.
		if (!isAdded() || isRemoving()) {
			VideoDiagnostics.recordUi("gallery player_close skipped=detached_or_removing");
			return;
		}
		FragmentManager fragmentManager = getParentFragmentManager();
		if (fragmentManager.isDestroyed()) {
			VideoDiagnostics.recordUi("gallery player_close skipped=manager_destroyed");
			return;
		}
		boolean stateSaved = fragmentManager.isStateSaved();
		VideoDiagnostics.recordUi("gallery player_close state_saved=" + stateSaved);
		if (stateSaved) {
			// Only a transient gallery is removed; do not interrupt player teardown to
			// preserve a fragment transaction after the host's state was already saved.
			dismissAllowingStateLoss();
		} else {
			dismiss();
		}
	}

	@Override
	public void navigatePageFromList(int position) {
		if (listUnit == null || instance == null || !galleryMode || position < 0 || position >= instance.galleryItems.size()) return;
		ListUnit expectedList = listUnit; GalleryInstance expectedInstance = instance; GalleryDialog expectedDialog = getDialog();
		GalleryItem item = instance.galleryItems.get(position);
		expectedList.openPageWhenReady(() -> {
			if (!isResumed() || isRemoving() || instance != expectedInstance || listUnit != expectedList
					|| getDialog() != expectedDialog || expectedDialog == null || !expectedDialog.isShowing()
					|| !galleryMode || expectedDialog.hasLocalBackAction()) return;
			int currentPosition = expectedInstance.galleryItems.indexOf(item);
			if (currentPosition < 0) return;
			listUnit.onPageOpenedFromGrid(currentPosition);
			switchMode(false, true);
			pagerUnit.navigatePageFromList(currentPosition, GALLERY_TRANSITION_DURATION);
		});
	}

	private boolean checkAllowNavigatePost(boolean manually) {
		NavigatePostMode navigatePostMode = getNavigatePostMode();
		return navigatePostMode == NavigatePostMode.ENABLED ||
				navigatePostMode == NavigatePostMode.MANUALLY && manually;
	}

	@Override
	public void navigatePost(GalleryItem galleryItem, boolean manually, boolean force) {
		if (VideoDiagnostics.isRecording()) {
			Uri media = galleryItem.getFileUri(Chan.get(instance.chanName));
			VideoDiagnostics.recordImageCache("thread_sync", "request", media != null ? media.toString() : null, null,
					"enabled=" + scrollThread + " allowed=" + checkAllowNavigatePost(manually)
							+ " manual=" + manually + " force=" + force + " grid=" + galleryMode);
		}
		if (checkAllowNavigatePost(manually) && (scrollThread || force)) {
			if (force) rememberViewport();
			((FragmentHandler) requireActivity()).scrollToPost(instance.chanName, galleryItem.boardName,
					galleryItem.threadNumber, galleryItem.postNumber);
			if (force) {
				dismiss();
			}
		}
	}

	@Override
	public boolean isAllowNavigatePostManually(boolean fromPager) {
		// Don't allow navigate to post from pager if thread is scrolling automatically with pager
		return checkAllowNavigatePost(true) && (!(scrollThread && checkAllowNavigatePost(false)) || !fromPager);
	}

	@Override
	public void invalidateOptionsMenu() {
		GalleryDialog dialog = getDialog();
		if (dialog != null) {
			dialog.invalidateOptionsMenu();
		}
	}

	@Override
	public void setScreenOnFixed(boolean fixed) {
		screenOnFixed = fixed;
		GalleryDialog dialog = getDialog();
		if (dialog != null) {
			Window window = getWindow();
			if (fixed) {
				window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
			} else {
				window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
			}
		}
	}

	@Override
	public boolean isGalleryWindow() {
		return galleryWindow;
	}

	@Override
	public boolean isGalleryMode() {
		return galleryMode;
	}

	private void postInvalidateSystemUIVisibility() {
		rootView.post(this::invalidateSystemUiVisibility);
	}

	private void invalidateSystemUiVisibility() {
		GalleryDialog dialog = getDialog();
		if (dialog != null) {
			ActionBar actionBar = dialog.getActionBar();
			boolean visible = isSystemUiVisible();
			boolean changed = visible != actionBar.isShowing();
			if (visible) {
				actionBar.show();
			} else {
				actionBar.hide();
			}
			invalidateSystemUiFlags();
			if (pagerUnit != null) {
				pagerUnit.invalidateControlsVisibility();
				if (changed) {
					pagerUnit.invalidatePopupMenu();
				}
			}
		}
	}

	private void invalidateSystemUiFlags() {
		boolean visible = isSystemUiVisible();
		Window window = getWindow();
		WindowInsetsController controller = window.getInsetsController();
		controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
		if (visible) {
			controller.show(WindowInsets.Type.systemBars());
		} else {
			controller.hide(WindowInsets.Type.systemBars());
		}
	}

	@Override
	public boolean isSystemUiVisible() {
		return systemUiVisibilityFlags != 0;
	}

	@Override
	public void modifySystemUiVisibility(int flag, boolean value) {
		systemUiVisibilityFlags = FlagUtils.set(systemUiVisibilityFlags, flag, value);
		invalidateSystemUiVisibility();
	}

	@Override
	public void toggleSystemUIVisibility(int flag) {
		modifySystemUiVisibility(flag, !FlagUtils.get(systemUiVisibilityFlags, flag));
	}

	@Override
	public boolean isVideoFullscreen() {
		return videoFullscreen;
	}

	@Override
	public void setVideoFullscreen(boolean fullscreen, boolean landscape) {
		if (videoFullscreen == fullscreen) {
			return;
		}
		if (fullscreen) {
			videoFullscreenPreviousOrientation = requireActivity().getRequestedOrientation();
			videoFullscreenPreviousSystemUiFlags = systemUiVisibilityFlags;
			videoFullscreen = true;
			systemUiVisibilityFlags = 0;
			boolean currentLandscape = getResources().getConfiguration().orientation
					== Configuration.ORIENTATION_LANDSCAPE;
			videoFullscreenRequestedOrientation = landscape != currentLandscape;
			if (videoFullscreenRequestedOrientation) {
				requireActivity().setRequestedOrientation(landscape
						? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
						: ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
			}
		} else {
			videoFullscreen = false;
			systemUiVisibilityFlags = videoFullscreenPreviousSystemUiFlags;
			if (videoFullscreenRequestedOrientation) {
				requireActivity().setRequestedOrientation(videoFullscreenPreviousOrientation);
			}
			videoFullscreenRequestedOrientation = false;
		}
		invalidateSystemUiVisibility();
	}

	private Runnable showcaseDestroy;

	private boolean destroyShowcase(boolean consume) {
		if (showcaseDestroy != null) {
			if (consume) {
				Preferences.consumeShowcaseGallery();
			}
			showcaseDestroy.run();
			showcaseDestroy = null;
			return true;
		}
		return false;
	}

	private void displayShowcase() {
		if (pagerUnit == null || showcaseDestroy != null || !Preferences.isShowcaseGalleryEnabled() ||
				!rootView.isAttachedToWindow()) {
			return;
		}

		Context context = getWindow().getContext();
		FrameLayout frameLayout = new com.mishiranu.dashchan.widget.GalleryShowcaseView(context, () -> destroyShowcase(true));

		WindowManager windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
		WindowManager.LayoutParams layoutParams = new WindowManager.LayoutParams();
		layoutParams.format = PixelFormat.TRANSLUCENT;
		layoutParams.width = WindowManager.LayoutParams.MATCH_PARENT;
		layoutParams.height = WindowManager.LayoutParams.MATCH_PARENT;
		layoutParams.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
				WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
		layoutParams.windowAnimations = R.style.Animation_Gallery_Full;
		layoutParams.flags |= WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS;
		windowManager.addView(frameLayout, layoutParams);

		showcaseDestroy = () -> windowManager.removeViewImmediate(frameLayout);
	}
}
