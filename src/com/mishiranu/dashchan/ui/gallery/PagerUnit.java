package com.mishiranu.dashchan.ui.gallery;

import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.Shape;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.TextView;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import chan.content.Chan;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.HiddenThreadMedia;
import com.mishiranu.dashchan.ui.HiddenThreadUi;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.ImageLoader;
import com.mishiranu.dashchan.content.NetworkObserver;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.model.GalleryItem;
import com.mishiranu.dashchan.graphics.SimpleBitmapDrawable;
import com.mishiranu.dashchan.media.PlaybackSpeed;
import com.mishiranu.dashchan.media.VideoDiagnostics;
import com.mishiranu.dashchan.ui.DialogMenu;
import com.mishiranu.dashchan.ui.InstanceDialog;
import com.mishiranu.dashchan.ui.SearchImageDialog;
import com.mishiranu.dashchan.util.AnimationUtils;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.util.NavigationUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.InsetsLayout;
import com.mishiranu.dashchan.widget.PhotoView;
import com.mishiranu.dashchan.widget.PhotoViewPager;
import com.mishiranu.dashchan.widget.ThemeEngine;
import com.mishiranu.dashchan.widget.ViewFactory;
import java.io.File;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.function.Supplier;

public class PagerUnit implements PagerInstance.Callback {
	private final GalleryInstance galleryInstance;
	private final PagerInstance pagerInstance;
	private final Supplier<Bitmap> localAttachmentThumbnail;

	private final ImageUnit imageUnit;
	private final VideoUnit videoUnit;

	private final FrameLayout viewPagerParent;
	private final PhotoViewPager viewPager;
	private final PagerAdapter pagerAdapter;
	private final TextView volumeGestureView;
	private final TextView seekGestureView;
	private final TextView playbackSpeedHoldView;
	private final RectF playbackSpeedHoldFrame = new RectF();
	private final int[] playbackSpeedHoldLocation = new int[2];
	private final ImageButton imageTikTokButton;
	private final Runnable hideVolumeGesture;
	private final Runnable hideSeekGesture;
	private int seekGestureDirection;
	private int seekGestureSeconds;
	private long lastSeekGestureTime;
	private static final String EXTRA_TIKTOK_PAGING_SESSION = "tikTokPagingSession";
	private TikTokPagingSession tikTokSession = new TikTokPagingSession();
	private int tikTokFilter = Preferences.getTikTokMediaFilter();
	// Actual view routing follows this session, not each attachment's match alone.
	private boolean tikTokPagingActive;
	private enum VerticalGesture { NONE, VOLUME, TIKTOK }
	private VerticalGesture verticalGesture = VerticalGesture.NONE;
	private boolean viewsInitialized;
	private boolean finished;
	private float tikTokGestureDistance;
	private boolean tikTokGestureThresholdReached;
	private View tikTokTransitionView;
	private int tikTokTransitionIndex = -1;
	private boolean tikTokTransitionNext;
	private float tikTokTransitionOffset;
	private boolean tikTokTransitionRunning;
	private int tikTokTransitionGeneration;

	PagerUnit(GalleryInstance instance, Supplier<Bitmap> localAttachmentThumbnail, boolean attachmentPhotoPreview) {
		galleryInstance = instance;
		this.localAttachmentThumbnail = localAttachmentThumbnail;
		pagerInstance = new PagerInstance(instance, this);
		imageUnit = new ImageUnit(pagerInstance, attachmentPhotoPreview);
		AudioManager audioManager = (AudioManager) instance.context.getSystemService(Context.AUDIO_SERVICE);
		videoUnit = new VideoUnit(pagerInstance, audioManager, new VideoUnit.TikTokModeCallback() {
			@Override
			public boolean isEnabled() {
				return tikTokPagingActive;
			}

			@Override
			public void setEnabled(boolean enabled) {
				requestTikTokMode(enabled);
			}

			@Override
			public void showFilter() {
				showTikTokFilterDialog();
			}

			@Override public GalleryItem getNextItem() {
				int index = getCurrentIndex() + 1;
				if (tikTokPagingActive) index = findTikTokItem(index, 1, tikTokFilter);
				return index >= 0 && index < galleryInstance.galleryItems.size() ? galleryInstance.galleryItems.get(index) : null;
			}
			@Override public void onPageFrameAvailable() { refreshSideVideoFrames(); }
		}, this::showPlaybackSpeedHold);
		float density = ResourceUtils.obtainDensity(instance.context);
		viewPagerParent = new FrameLayout(instance.context);
		pagerAdapter = new PagerAdapter(instance.galleryItems);
		if (localAttachmentThumbnail == null) {
			pagerAdapter.setWaitBeforeNextVideo((InterfaceMotion.isEnabled()
					? InterfaceMotion.duration(InterfaceMotion.GALLERY_DURATION) : PhotoView.INITIAL_SCALE_TRANSITION_TIME) + 100);
		}
		viewPager = new PhotoViewPager(instance.context, pagerAdapter);
		viewPager.setInnerPadding((int) (16f * density));
		viewPager.setLayoutParams(new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
				FrameLayout.LayoutParams.MATCH_PARENT));
		viewPagerParent.addView(viewPager, FrameLayout.LayoutParams.MATCH_PARENT,
				FrameLayout.LayoutParams.MATCH_PARENT);
		volumeGestureView = createGestureBadge(22f, 20, 12);
		hideVolumeGesture = () -> volumeGestureView.setVisibility(View.GONE);
		viewPagerParent.addView(volumeGestureView, new FrameLayout.LayoutParams(
				FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
		seekGestureView = createGestureBadge(20f, 20, 12);
		hideSeekGesture = () -> {
			seekGestureView.setVisibility(View.GONE);
			seekGestureDirection = 0;
			seekGestureSeconds = 0;
		};
		FrameLayout.LayoutParams seekLayoutParams = new FrameLayout.LayoutParams(
				FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
				Gravity.CENTER_VERTICAL | Gravity.START);
		seekLayoutParams.setMarginStart((int) (32f * density));
		seekLayoutParams.setMarginEnd((int) (32f * density));
		viewPagerParent.addView(seekGestureView, seekLayoutParams);
		playbackSpeedHoldView = createGestureBadge(18f, 12, 6);
		playbackSpeedHoldView.setSingleLine(true);
		playbackSpeedHoldView.setIncludeFontPadding(false);
		playbackSpeedHoldView.setClickable(false);
		playbackSpeedHoldView.setFocusable(false);
		viewPagerParent.addView(playbackSpeedHoldView, new FrameLayout.LayoutParams(
				FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
				Gravity.TOP | Gravity.CENTER_HORIZONTAL));
		viewPagerParent.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> positionPlaybackSpeedHold());
		imageTikTokButton = new ImageButton(instance.context, null, android.R.attr.borderlessButtonStyle);
		imageTikTokButton.setImageResource(R.drawable.ic_tiktok_mode);
		imageTikTokButton.setImageTintList(ColorStateList.valueOf(Color.WHITE));
		imageTikTokButton.setScaleType(ImageButton.ScaleType.CENTER);
		imageTikTokButton.setVisibility(View.GONE);
		imageTikTokButton.setOnClickListener(v -> requestTikTokMode(!tikTokPagingActive));
		imageTikTokButton.setOnLongClickListener(v -> {
			showTikTokFilterDialog();
			return true;
		});
		FrameLayout.LayoutParams imageButtonParams = new FrameLayout.LayoutParams(
				(int) (48f * density), (int) (48f * density), Gravity.BOTTOM | Gravity.START);
		imageButtonParams.setMarginStart((int) (16f * density));
		imageButtonParams.bottomMargin = (int) (16f * density);
		viewPagerParent.addView(imageTikTokButton, imageButtonParams);
		viewPager.setCount(instance.galleryItems.size());
		PagerUnitViewModel viewModel = new ViewModelProvider(instance.callback).get(PagerUnitViewModel.class);
		viewModel.pagerUnit = new WeakReference<>(this);
	}

	public static class PagerUnitViewModel extends ViewModel {
		private WeakReference<PagerUnit> pagerUnit = new WeakReference<>(null);
	}

	private static PagerUnit resolveDialogPagerUnit(InstanceDialog.Provider provider) {
		Fragment parent = provider.getParentFragment();
		if (parent == null || !parent.isAdded() || parent.isRemoving()) return null;
		PagerUnit unit = new ViewModelProvider(parent).get(PagerUnitViewModel.class).pagerUnit.get();
		return unit != null && !unit.finished && unit.viewsInitialized ? unit : null;
	}

	public View getView() {
		return viewPagerParent;
	}

	public void addAndInitViews(FrameLayout frameLayout, int initialPosition) {
		videoUnit.addViews(frameLayout);
		// Select the item before applying its gesture mode or consuming a retained player.
		viewsInitialized = true;
		VideoDiagnostics.recordUi("gallery pager_ready index=" + Math.max(initialPosition, 0)
				+ " tiktok=" + tikTokSession.isEnabled());
		viewPager.setCurrentIndex(Math.max(initialPosition, 0));
	}

	void restoreLifecycleState(GalleryStateViewModel state, Bundle savedState) {
		videoUnit.setPendingLifecycleState(state.video);
		state.video = null;
		Bundle paging = savedState != null ? savedState.getBundle(EXTRA_TIKTOK_PAGING_SESSION) : null;
		if (paging != null) {
			int filter = paging.getInt("preferenceFilter", -1);
			if (filter >= Preferences.TIKTOK_FILTER_ALL && filter <= Preferences.TIKTOK_FILTER_IMAGE) {
				tikTokSession = new TikTokPagingSession(new TikTokPagingSession.Snapshot(
						paging.getBoolean("preferenceEnabled"), filter, paging.getBoolean("enabled")));
			}
		}
		// Preserve ordinary browsing across recreation/PiP unless the user actually
		// changed the saved preference after this snapshot was taken.
		syncTikTokPreferences();
	}

	void savePagingState(Bundle outState) {
		TikTokPagingSession.Snapshot snapshot = tikTokSession.snapshot();
		if (snapshot == null) return;
		Bundle paging = new Bundle();
		paging.putBoolean("preferenceEnabled", snapshot.preferenceEnabled);
		paging.putInt("preferenceFilter", snapshot.preferenceFilter);
		paging.putBoolean("enabled", snapshot.enabled);
		outState.putBundle(EXTRA_TIKTOK_PAGING_SESSION, paging);
	}

	private void syncTikTokPreferences() {
		tikTokFilter = Preferences.getTikTokMediaFilter();
		tikTokSession.syncPreferences(Preferences.isVideoTikTokMode(), tikTokFilter);
		if (viewsInitialized) updateTikTokPagingMode(getCurrentGalleryItem());
	}

	void saveLifecycleState(GalleryStateViewModel state) {
		VideoUnit.LifecycleState video = videoUnit.detachLifecycleState();
		if (state.video != null) state.video.dispose();
		state.video = state.cleared ? null : video;
		if (state.cleared && video != null) video.dispose();
	}

	public PhotoView getMotionPhotoView() {
		PagerInstance.ViewHolder holder = getCurrentHolder();
		return !galleryMode && holder != null && holder.galleryItem != null &&
				holder.galleryItem.isImage(Chan.get(galleryInstance.chanName))
				? holder.photoView : null;
	}
	public PhotoView getPredictiveMediaPhotoView() {
		PhotoView photo = getMotionMediaPhotoView();
		Object owner = photo != null ? photo.getTag(R.id.gallery_motion_owner) : null;
		return photo != null && (owner == null || owner instanceof PredictivePhotoPresentation
				|| owner instanceof GalleryMotionController.Reveal)
				&& photo.isPredictiveMediaAtRest() && photo.getWidth() > 0 && photo.getHeight() > 0 ? photo : null;
	}
	View getPredictiveVideoView() {
		return !galleryMode ? videoUnit.getPredictiveVideoView(getCurrentHolder()) : null;
	}
	boolean isPredictiveMediaCurrent(PhotoView photo, GalleryItem item, View video) {
		PagerInstance.ViewHolder holder = getCurrentHolder();
		return !galleryMode && holder != null && holder.galleryItem == item && holder.photoView == photo
				&& getMotionMediaPhotoView() == photo && (video == null || getPredictiveVideoView() == video)
				&& photo.isPredictiveMediaAtRest();
	}

	boolean finishPendingPageSelection() {
		return viewPager.finishPendingPageSelection();
	}
	void beginPredictiveVideoBack() {
		viewPager.cancelMediaHold();
		videoUnit.beginPredictiveBack();
	}
	void endPredictiveVideoBack() { videoUnit.endPredictiveBack(); }
	View[] getPredictiveMediaControls() {
		PagerInstance.ViewHolder holder = getCurrentHolder();
		if (holder == null) return new View[0];
		View[] playerControls = holder.galleryItem != null && holder.galleryItem.isVideo(Chan.get(galleryInstance.chanName))
				? getMotionVideoControls() : new View[0];
		View[] controls = java.util.Arrays.copyOf(playerControls, playerControls.length + 3);
		controls[playerControls.length] = holder.progressBar;
		controls[playerControls.length + 1] = holder.errorHolder.layout;
		controls[playerControls.length + 2] = holder.playButton;
		return controls;
	}
	private PhotoView getStaticMotionPhotoView() {
		PagerInstance.ViewHolder holder = getCurrentHolder();
		PhotoView photo = getMotionPhotoView();
		if (photo == null || holder == null) return null;
		return isStaticPhotoHolder(holder, Chan.get(galleryInstance.chanName)) && !holder.photoViewThumbnail ? photo : null;
	}
	private static boolean isStaticPhotoHolder(PagerInstance.ViewHolder holder, Chan chan) {
		if (holder == null || holder.galleryItem == null || !holder.galleryItem.isImage(chan)) return false;
		String name = holder.galleryItem.getFileName(chan);
		if (name.regionMatches(true, Math.max(0, name.length() - 4), ".gif", 0, 4)
				|| name.regionMatches(true, Math.max(0, name.length() - 5), ".apng", 0, 5)) return false;
		return holder.animatedPngDecoder == null && holder.gifDecoder == null && holder.animatedWebp == null;
	}
	public PhotoView getMotionMediaPhotoView() {
		PagerInstance.ViewHolder holder = getCurrentHolder();
		if (galleryMode || holder == null || holder.galleryItem == null || videoUnit.isPictureInPictureTransferred()) return null;
		Chan chan = Chan.get(galleryInstance.chanName);
		return holder.galleryItem.isImage(chan) || holder.galleryItem.isVideo(chan) ? holder.photoView : null;
	}
	public View getMotionVideoSurface() {
		PagerInstance.ViewHolder holder = getCurrentHolder();
		return holder != null && getMotionMediaPhotoView() != null && holder.galleryItem.isVideo(Chan.get(galleryInstance.chanName))
				? holder.surfaceParent : null;
	}
	public View[] getMotionVideoControls() {
		return getMotionVideoSurface() != null ? videoUnit.getGalleryMotionControls() : new View[0];
	}
	public boolean isModeMotionRunning() { return GalleryMotionController.blocks(viewPager); }
	public void finishPhotoMotion() {
		GalleryMotionController.finishHost(viewPager);
		for (PagerInstance.ViewHolder holder : new PagerInstance.ViewHolder[] {
				pagerInstance.leftHolder, pagerInstance.currentHolder, pagerInstance.rightHolder}) {
			if (holder != null) holder.photoView.finishGalleryPresentation();
		}
	}

	public void onViewsCreated(int[] imageViewPosition) {
		if (InterfaceMotion.isEnabled() && getMotionMediaPhotoView() != null) return;
		if (!galleryInstance.callback.isGalleryWindow() && imageViewPosition != null) {
			View view = viewPager.getCurrentView();
			if (view != null) {
				int[] location = new int[2];
				view.getLocationOnScreen(location);
				PagerInstance.ViewHolder holder = (PagerInstance.ViewHolder) view.getTag();
				if (holder.photoView.hasImage()) {
					holder.photoView.setInitialScaleAnimationData(imageViewPosition, Preferences.isCutThumbnails());
				}
			}
		}
	}

	private boolean resumed = false;

	public void onResume() {
		resumed = true;
		imageUnit.setResumed(true);
		pagerInstance.mediaPreloader.setResumed(true);
		syncTikTokPreferences();
		videoUnit.onResume();
		refreshSideVideoFrames();
		startCachedImagePreload();
	}

	public void onPause(boolean changingConfigurations) {
		viewPager.cancelMediaHold();
		finishPhotoMotion();
		resumed = false;
		imageUnit.setResumed(false);
		pagerInstance.mediaPreloader.setResumed(false);
		endVolumeGesture();
		verticalGesture = VerticalGesture.NONE;
		cancelTikTokTransitionImmediately();
		volumeGestureView.removeCallbacks(hideVolumeGesture);
		volumeGestureView.setVisibility(View.GONE);
		seekGestureView.removeCallbacks(hideSeekGesture);
		hideSeekGesture.run();
		videoUnit.onPause(changingConfigurations);
	}

	public boolean enterPictureInPictureIfPlaying() {
		return videoUnit.enterPictureInPictureIfPlaying();
	}

	public int getCurrentIndex() {
		return viewPager.getCurrentIndex();
	}

	public GalleryItem getCurrentGalleryItem() {
		PagerInstance.ViewHolder holder = pagerInstance.currentHolder;
		return holder != null ? holder.galleryItem : null;
	}

	private void setTikTokMode(boolean enabled) {
		tikTokSession.selectMode(enabled, tikTokFilter);
		if (viewsInitialized) updateTikTokPagingMode(getCurrentGalleryItem());
	}

	private void updateTikTokPagingMode(GalleryItem item) {
		Chan chan = Chan.get(galleryInstance.chanName);
		// Null holders occur while the grid is open; they are not a user selection.
		boolean active = item != null && tikTokSession.selectItem(matchesTikTokFilter(item, tikTokFilter));
		if (tikTokPagingActive != active) {
			endVolumeGesture();
			verticalGesture = VerticalGesture.NONE;
			cancelTikTokTransitionImmediately();
			tikTokGestureDistance = 0f;
			tikTokGestureThresholdReached = false;
			tikTokPagingActive = active;
			PagerInstance.ViewHolder holder = pagerInstance.currentHolder;
			if (holder != null && holder.photoView != null) holder.photoView.resetScale();
			volumeGestureView.removeCallbacks(hideVolumeGesture);
			volumeGestureView.setVisibility(View.GONE);
			seekGestureView.removeCallbacks(hideSeekGesture);
			hideSeekGesture.run();
			videoUnit.onTikTokModeChanged();
			VideoDiagnostics.recordUi("gallery tiktok_paging active=" + active
					+ " saved=" + Preferences.isVideoTikTokMode() + " session=" + tikTokSession.isEnabled()
					+ " filter=" + tikTokFilter + " index=" + viewPager.getCurrentIndex());
		}
		viewPager.setVerticalPagingMode(active, active && item.isImage(chan));
		updateImageTikTokButton(item);
	}

	private boolean matchesTikTokFilter(GalleryItem item, int filter) {
		if (item == null) return false;
		Chan chan = Chan.get(galleryInstance.chanName);
		return filter != Preferences.TIKTOK_FILTER_VIDEO && item.isImage(chan)
				|| filter != Preferences.TIKTOK_FILTER_IMAGE && item.isVideo(chan) && item.isOpenableVideo(chan);
	}

	private void updateImageTikTokButton(GalleryItem item) {
		boolean visible = !galleryMode && item != null && item.isImage(Chan.get(galleryInstance.chanName))
				&& galleryInstance.callback.isSystemUiVisible();
		imageTikTokButton.setVisibility(visible ? View.VISIBLE : View.GONE);
		imageTikTokButton.setActivated(tikTokPagingActive);
		imageTikTokButton.setAlpha(tikTokPagingActive ? 1f : 0.45f);
		imageTikTokButton.setContentDescription(galleryInstance.context.getString(tikTokPagingActive
				? R.string.disable_video_tiktok_mode : R.string.enable_video_tiktok_mode));
	}

	private void requestTikTokMode(boolean enabled) {
		if (Preferences.consumeTikTokFilterHint()) ClickableToast.show(R.string.tiktok_filter_hint);
		if (enabled && !matchesTikTokFilter(getCurrentGalleryItem(), tikTokFilter)) {
			showTikTokFilterDialog(true);
			return;
		}
		Preferences.setVideoTikTokMode(enabled);
		setTikTokMode(enabled);
	}

	public void showTikTokFilterDialog() {
		showTikTokFilterDialog(false);
	}

	private void showTikTokFilterDialog(boolean enable) {
		new InstanceDialog(galleryInstance.callback.getChildFragmentManager(),
				PagerUnit.class.getName() + ":TikTokFilter", provider -> {
			PagerUnit unit = resolveDialogPagerUnit(provider);
			if (unit == null) return provider.createDismissDialog();
			String[] choices = {provider.getContext().getString(R.string.tiktok_filter_all),
					provider.getContext().getString(R.string.tiktok_filter_video),
					provider.getContext().getString(R.string.tiktok_filter_image)};
			return MotionDialogBuilder.standard(provider.getContext()).setTitle(R.string.tiktok_filter)
					.setSingleChoiceItems(choices, unit.tikTokFilter, (dialog, which) -> {
						provider.dismiss();
						unit.selectTikTokFilter(which, enable);
					}).setNegativeButton(android.R.string.cancel, null).create();
		});
	}

	private void selectTikTokFilter(int filter, boolean enable) {
		if (finished || !viewsInitialized) return;
		boolean active = enable || tikTokSession.isEnabled();
		int target = viewPager.getCurrentIndex();
		if (active && !matchesTikTokFilter(getCurrentGalleryItem(), filter)) {
			target = findTikTokItem(target + 1, 1, filter);
			if (target < 0) {
				int first = findTikTokItem(0, 1, filter);
				if (first < 0) {
					ClickableToast.show(R.string.tiktok_filter_empty);
				} else {
					new InstanceDialog(galleryInstance.callback.getChildFragmentManager(),
							PagerUnit.class.getName() + ":TikTokFirst", provider -> {
						PagerUnit unit = resolveDialogPagerUnit(provider);
						if (unit == null) return provider.createDismissDialog();
						return MotionDialogBuilder.standard(provider.getContext()).setMessage(R.string.tiktok_filter_first)
								.setPositiveButton(android.R.string.ok, (d, w) -> {
									int index = unit.findTikTokItem(0, 1, filter);
									if (index >= 0) unit.applyTikTokFilter(filter, true, index);
								}).setNegativeButton(android.R.string.cancel, null).create();
					});
				}
				return;
			}
		}
		applyTikTokFilter(filter, active, target);
	}

	private void applyTikTokFilter(int filter, boolean enabled, int target) {
		if (finished || !viewsInitialized) return;
		cancelTikTokTransitionImmediately();
		tikTokFilter = filter;
		Preferences.setTikTokMediaFilter(filter);
		Preferences.setVideoTikTokMode(enabled);
		tikTokSession.selectMode(enabled, filter);
		// Resolve the explicit choice against its destination, not the excluded
		// attachment that was visible when the filter dialog opened.
		if (target != viewPager.getCurrentIndex()) {
			viewPager.setCurrentIndex(target);
		} else {
			updateTikTokPagingMode(getCurrentGalleryItem());
		}
	}

	private float getTikTokGestureThreshold(PhotoViewPager view) {
		// Keep the same device-relative threshold, but require 40% less finger travel.
		return Math.max(64f * ResourceUtils.obtainDensity(view), view.getHeight() * 0.12f) * 0.6f;
	}

	private int findTikTokItem(int start, int step, int filter) {
		for (int index = start;
				index >= 0 && index < galleryInstance.galleryItems.size(); index += step) {
			GalleryItem item = galleryInstance.galleryItems.get(index);
			if (matchesTikTokFilter(item, filter)) {
				return index;
			}
		}
		return -1;
	}

	private void removeTikTokTransitionView() {
		viewPager.setClipBounds(null);
		if (tikTokTransitionView != null) {
			tikTokTransitionView.animate().cancel();
			pagerAdapter.recycleTikTokTransitionView(tikTokTransitionView);
			viewPagerParent.removeView(tikTokTransitionView);
			tikTokTransitionView = null;
		}
		tikTokTransitionIndex = -1;
		tikTokTransitionOffset = 0f;
	}

	private Rect getTikTokContentBounds(PagerInstance.ViewHolder holder, int width, int height) {
		RectF bounds = new RectF();
		boolean resolved = false;
		if (holder != null) {
			// The actual video may have more accurate dimensions than its thumbnail.
			if (holder.surfaceParent.getChildCount() == 1) {
				View video = holder.surfaceParent.getChildAt(0);
				if (video.getWidth() > 0 && video.getHeight() > 0) {
					bounds.set(video.getLeft(), video.getTop(), video.getRight(), video.getBottom());
					bounds.offset(holder.surfaceParent.getLeft(), holder.surfaceParent.getTop());
					resolved = true;
				}
			}
			if (!resolved && holder.photoView.getImageDisplayRect(bounds) != null) {
				bounds.offset(holder.photoView.getLeft(), holder.photoView.getTop());
				resolved = !bounds.isEmpty();
			}
			if (!resolved && holder.mediaSummary != null && holder.mediaSummary.width > 0
					&& holder.mediaSummary.height > 0) {
				float contentHeight = Math.min(height,
						(float) width * holder.mediaSummary.height / holder.mediaSummary.width);
				bounds.set(0f, (height - contentHeight) / 2f, width, (height + contentHeight) / 2f);
				resolved = true;
			}
		}
		if (!resolved || !bounds.intersect(0f, 0f, width, height)) {
			return new Rect(0, 0, width, height);
		}
		// Keep the full width; only the vertical letterboxing separates adjacent clips.
		return new Rect(0, (int) Math.floor(bounds.top), width, (int) Math.ceil(bounds.bottom));
	}

	private void cancelTikTokTransitionImmediately() {
		tikTokTransitionGeneration++;
		viewPager.animate().cancel();
		viewPager.setTranslationY(0f);
		viewPager.setActive(true);
		removeTikTokTransitionView();
		tikTokTransitionRunning = false;
	}

	private void prepareTikTokTransition(boolean next) {
		int targetIndex = findTikTokItem(viewPager.getCurrentIndex() + (next ? 1 : -1), next ? 1 : -1, tikTokFilter);
		if (tikTokTransitionView != null && tikTokTransitionNext == next
				&& tikTokTransitionIndex == targetIndex) {
			return;
		}
		removeTikTokTransitionView();
		tikTokTransitionNext = next;
		tikTokTransitionIndex = targetIndex;
		if (targetIndex >= 0) {
			tikTokTransitionView = pagerAdapter.createTikTokTransitionView(targetIndex);
			viewPagerParent.addView(tikTokTransitionView, 1, new FrameLayout.LayoutParams(
					FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
			int width = Math.max(1, viewPager.getWidth());
			int height = Math.max(1, viewPager.getHeight());
			// Resolve the preview's fit before its first draw, not halfway through the gesture.
			tikTokTransitionView.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
					View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
			tikTokTransitionView.layout(0, 0, width, height);
			Rect currentBounds = getTikTokContentBounds(pagerInstance.currentHolder, width, height);
			Rect targetBounds = getTikTokContentBounds(
					(PagerInstance.ViewHolder) tikTokTransitionView.getTag(), width, height);
			tikTokTransitionOffset = next ? currentBounds.bottom - targetBounds.top
					: currentBounds.top - targetBounds.bottom;
			viewPager.setClipBounds(currentBounds);
			tikTokTransitionView.setClipBounds(targetBounds);
		}
	}

	private void updateTikTokTransition(PhotoViewPager view, float distance) {
		if (tikTokTransitionRunning) {
			return;
		}
		if (distance == 0f) {
			view.setTranslationY(0f);
			removeTikTokTransitionView();
			return;
		}
		boolean next = distance > 0f;
		prepareTikTokTransition(next);
		float travel = tikTokTransitionView != null ? Math.max(1f, Math.abs(tikTokTransitionOffset))
				: Math.max(1f, view.getHeight());
		float clampedDistance = Math.max(-travel, Math.min(travel, distance));
		float translation = -clampedDistance;
		if (tikTokTransitionView == null) {
			translation *= 0.18f;
		}
		view.setTranslationY(translation);
		if (tikTokTransitionView != null) {
			tikTokTransitionView.setTranslationY(tikTokTransitionOffset + translation);
		}
	}

	private void finishTikTokTransition(PhotoViewPager view, boolean complete) {
		int generation = ++tikTokTransitionGeneration;
		View transitionView = tikTokTransitionView;
		int targetIndex = tikTokTransitionIndex;
		float offset = tikTokTransitionOffset;
		tikTokTransitionRunning = true;
		view.setActive(false);
		if (complete && transitionView != null && targetIndex >= 0) {
			transitionView.animate().translationY(0f).setDuration(220L)
					.setInterpolator(AnimationUtils.DECELERATE_INTERPOLATOR).start();
			view.animate().translationY(-offset).setDuration(220L)
					.setInterpolator(AnimationUtils.DECELERATE_INTERPOLATOR).withEndAction(() -> {
						if (tikTokTransitionGeneration != generation) {
							return;
						}
						view.setTranslationY(0f);
						view.setCurrentIndex(targetIndex);
						removeTikTokTransitionView();
						view.setActive(true);
						tikTokTransitionRunning = false;
					}).start();
		} else {
			if (transitionView != null) {
				transitionView.animate().translationY(offset).setDuration(180L)
						.setInterpolator(AnimationUtils.DECELERATE_INTERPOLATOR).start();
			}
			view.animate().translationY(0f).setDuration(180L)
					.setInterpolator(AnimationUtils.DECELERATE_INTERPOLATOR).withEndAction(() -> {
						if (tikTokTransitionGeneration != generation) {
							return;
						}
						removeTikTokTransitionView();
						view.setActive(true);
						tikTokTransitionRunning = false;
					}).start();
		}
	}

	public void onGalleryItemsChanged(int position) {
		if (galleryInstance.galleryItems.isEmpty()) {
			return;
		}
		cancelTikTokTransitionImmediately();
		interrupt(true, VideoPageFrames.Transition.ITEMS_CHANGED);
		pagerAdapter.recycleAll();
		viewPager.setCount(galleryInstance.galleryItems.size());
		viewPager.setCurrentIndex(Math.max(0, Math.min(position, galleryInstance.galleryItems.size() - 1)));
	}

	public void onGalleryItemsRefreshed(int position) {
		// Retain the current media object and surface: no interrupt, recycle or load.
		if (tikTokTransitionRunning || tikTokTransitionView != null) cancelTikTokTransitionImmediately();
		viewPager.rebaseCurrentIndex(galleryInstance.galleryItems.size(), position);
		pagerAdapter.previousIndex = position;
		updateActive();
		if (galleryMode || pagerInstance.currentHolder == null) return;
		View left = viewPager.getPageView(position - 1);
		View right = viewPager.getPageView(position + 1);
		pagerInstance.leftHolder = left != null ? (PagerInstance.ViewHolder) left.getTag() : null;
		pagerInstance.rightHolder = right != null ? (PagerInstance.ViewHolder) right.getTag() : null;
		if (pagerInstance.leftHolder != null) pagerAdapter.applySideViewData(pagerInstance.leftHolder, position - 1, false);
		if (pagerInstance.rightHolder != null) pagerAdapter.applySideViewData(pagerInstance.rightHolder, position + 1, false);
	}

	public void onApplyWindowInsets(InsetsLayout.Insets insets) {
		videoUnit.onApplyWindowInsets(insets.left, insets.right, insets.bottom);
		positionPlaybackSpeedHold();
		int padding = (int) (16f * ResourceUtils.obtainDensity(imageTikTokButton));
		FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) imageTikTokButton.getLayoutParams();
		params.rightMargin = insets.right + padding;
		params.leftMargin = insets.left + padding;
		params.setMarginStart((imageTikTokButton.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL
				? insets.right : insets.left) + padding);
		params.bottomMargin = insets.bottom + padding;
		imageTikTokButton.setLayoutParams(params);
	}

	public void invalidateControlsVisibility() {
		videoUnit.invalidateControlsVisibility();
		updateImageTikTokButton(getCurrentGalleryItem());
	}

	public void onBackToGallery() {
		videoUnit.forcePause();
		videoUnit.showHideVideoView(false);
	}
	void publishVideoThumbnail() { videoUnit.publishVideoThumbnail(); }

	private static final float PAGER_SCALE = 0.9f;

	private boolean galleryMode = false;
	private boolean hasFocus = true;

	private void updateActive() {
		viewPager.setActive(!galleryMode && hasFocus);
	}

	public void setHasFocus(boolean hasFocus) {
		this.hasFocus = hasFocus;
		videoUnit.onWindowFocusChanged(hasFocus);
		updateActive();
	}

	private int cachedPhotoModeGeneration;

	private void discardCachedPhotoPages() {
		Chan chan = Chan.get(galleryInstance.chanName);
		for (int i = 0; i < viewPager.getChildCount(); i++) {
			PagerInstance.ViewHolder holder = (PagerInstance.ViewHolder) viewPager.getChildAt(i).getTag();
			discardCompletedCachedPhoto(holder, chan);
		}
	}

	public void switchMode(boolean galleryMode, int duration) {
		int modeGeneration = ++cachedPhotoModeGeneration;
		boolean reopeningFromGrid = this.galleryMode && !galleryMode;
		if (reopeningFromGrid) {
			// The outgoing grid transition may retain the old frame. Discard it before
			// making the pager visible again, including a selection of the same index.
			discardCachedPhotoPages();
		}
		this.galleryMode = galleryMode;
		updateImageTikTokButton(getCurrentGalleryItem());
		updateActive();
		if (galleryMode) {
			interrupt(true, VideoPageFrames.Transition.GRID);
			pagerInstance.leftHolder = null;
			pagerInstance.currentHolder = null;
			pagerInstance.rightHolder = null;
			invalidatePopupMenu();
			if (GalleryMotionController.mode(viewPager, false, duration, false)) {
				// Shared mode clock owns only rendering and final visibility.
			} else if (duration > 0) {
				viewPager.setAlpha(1f);
				viewPager.setScaleX(1f);
				viewPager.setScaleY(1f);
				viewPager.animate().alpha(0f).scaleX(PAGER_SCALE).scaleY(PAGER_SCALE).setDuration(duration)
						.setListener(new AnimationUtils.VisibilityListener(viewPager, View.GONE)).start();
			} else {
				viewPager.setVisibility(View.GONE);
			}
			// The closing animation may use the decoded original. Once grid mode is
			// committed, release it unless the user has already opened another page.
			if (duration > 0) {
				viewPager.postDelayed(() -> {
					if (this.galleryMode && cachedPhotoModeGeneration == modeGeneration) discardCachedPhotoPages();
				}, duration);
			} else {
				discardCachedPhotoPages();
			}
		} else {
			viewPager.setVisibility(View.VISIBLE);
			if (GalleryMotionController.mode(viewPager, true, duration, false)) {
				// Shared mode clock owns only rendering and final visibility.
			} else if (duration > 0) {
				viewPager.setAlpha(0f);
				viewPager.setScaleX(PAGER_SCALE);
				viewPager.setScaleY(PAGER_SCALE);
				viewPager.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(duration).setListener(null).start();
			} else {
				viewPager.setAlpha(1f); viewPager.setScaleX(1f); viewPager.setScaleY(1f);
			}
		}
	}

	public void navigatePageFromList(int position, int duration) {
		galleryInstance.logNavigation("pager_select_from_grid index=" + position
				+ " previous=" + viewPager.getCurrentIndex());
		pagerAdapter.setWaitBeforeNextVideo(duration);
		viewPager.setCurrentIndex(position);
	}

	public void onConfigurationChanged(Configuration newConfig) {
		videoUnit.onConfigurationChanged(newConfig);
	}

	public void refreshCurrent() {
		if (pagerInstance.currentHolder != null) {
			loadImageVideo(true, false, 0);
		}
	}

	public static class OptionsMenuCapabilities {
		public final boolean available;
		public final boolean save;
		public final boolean refresh;
		public final boolean viewMetadata;
		public final boolean searchImage;
		public final boolean navigatePost;
		public final boolean shareFile;

		public OptionsMenuCapabilities(boolean available, boolean save, boolean refresh, boolean viewMetadata,
				boolean searchImage, boolean navigatePost, boolean shareFile) {
			this.available = available;
			this.save = save;
			this.refresh = refresh;
			this.viewMetadata = viewMetadata;
			this.searchImage = searchImage;
			this.navigatePost = navigatePost;
			this.shareFile = shareFile;
		}
	}

	public OptionsMenuCapabilities obtainOptionsMenuCapabilities() {
		PagerInstance.ViewHolder holder = getPopupHolder();
		boolean available = false;
		boolean save = false;
		boolean refresh = false;
		boolean viewMetadata = false;
		boolean searchImage = false;
		boolean navigatePost = false;
		boolean shareFile = false;
		if (holder != null) {
			available = true;
			GalleryItem galleryItem = holder.galleryItem;
			Chan chan = Chan.get(galleryInstance.chanName);
			boolean isVideo = galleryItem.isVideo(chan);
			boolean isOpenableVideo = isVideo && galleryItem.isOpenableVideo(chan);
			boolean isVideoInitialized = isOpenableVideo && videoUnit.isInitialized();
			boolean imageHasMetadata = imageUnit.hasMetadata();
			save = holder.loadState == PagerInstance.LoadState.COMPLETE ||
					isVideo && (!isOpenableVideo || holder.loadState == PagerInstance.LoadState.ERROR);
			refresh = !isVideo || isVideoInitialized || holder.loadState == PagerInstance.LoadState.ERROR;
			viewMetadata = isVideoInitialized || imageHasMetadata;
			searchImage = galleryItem.getDisplayImageUri(chan) != null;
			navigatePost = galleryItem.postNumber != null;
			shareFile = holder.loadState == PagerInstance.LoadState.COMPLETE;
		}
		return new OptionsMenuCapabilities(available, save, refresh, viewMetadata,
				searchImage, navigatePost, shareFile);
	}

	boolean hasVideoSaveControl() {
		return videoUnit.hasSaveControl();
	}

	public PagerInstance.ViewHolder getCurrentHolder() {
		return pagerInstance.currentHolder;
	}

	private void interrupt(boolean force) {
		interrupt(force, force ? VideoPageFrames.Transition.CLOSE : null);
	}
	private void interrupt(boolean force, VideoPageFrames.Transition transition) {
		seekGestureView.removeCallbacks(hideSeekGesture);
		hideSeekGesture.run();
		imageUnit.interrupt(force);
		videoUnit.interrupt(force, transition);
		CacheManager.getInstance().retainMedia(this, null);
	}

	public void onFinish() {
		finishPhotoMotion();
		finished = true;
		invalidatePopupMenu();
		pagerInstance.mediaPreloader.setResumed(false);
		endVolumeGesture();
		verticalGesture = VerticalGesture.NONE;
		cancelTikTokTransitionImmediately();
		volumeGestureView.removeCallbacks(hideVolumeGesture);
		seekGestureView.removeCallbacks(hideSeekGesture);
		hideSeekGesture.run();
		PagerInstance.ViewHolder[] holders = {pagerInstance.leftHolder,
				pagerInstance.currentHolder, pagerInstance.rightHolder};
		for (PagerInstance.ViewHolder holder : holders) {
			if (holder != null && holder.thumbnailTarget != null) {
				ImageLoader.getInstance().cancel(holder.thumbnailTarget);
			}
		}
		interrupt(true);
		// Release owned resources after the closing animation; let ART schedule GC.
		viewPager.postDelayed(pagerAdapter::recycleAll, 200);
	}

	private void startCachedImagePreload() {
		PagerInstance.ViewHolder holder = pagerInstance.currentHolder;
		if (resumed && !finished && holder != null && holder.galleryItem != null
				&& holder.loadState == PagerInstance.LoadState.COMPLETE
				&& holder.galleryItem.isImage(Chan.get(galleryInstance.chanName))) {
			pagerInstance.mediaPreloader.start(holder.galleryItem);
			videoUnit.prepareNextVideo();
		}
	}

	private void loadImageVideo(final boolean reload, boolean mayShowThumbnailOnly, int waitBeforeVideo) {
		if (finished) return;
		if (videoUnit.restoreLifecycleState()) {
			return;
		}
		if (VideoPipActivity.restorePendingGalleryPlayer(videoUnit,
				galleryInstance.pictureInPictureRestoreToken)) {
			return;
		}
		// The active player belongs to VideoPipActivity until it is explicitly restored or closed.
		// A background pager rebind must not replace it with a second player or invalidate its return target.
		if (videoUnit.isPictureInPictureTransferred()) {
			return;
		}
		PagerInstance.ViewHolder holder = pagerInstance.currentHolder;
		if (holder == null) {
			return;
		}
		GalleryItem galleryItem = holder.galleryItem;
		Chan chan = Chan.get(galleryInstance.chanName);
		if (reload) videoUnit.invalidatePageFrame(galleryItem);
		videoUnit.selectVideoControlsPage(galleryItem.isVideo(chan) && galleryItem.isOpenableVideo(chan)
				&& !mayShowThumbnailOnly);
		interrupt(false);
		holder.loadState = PagerInstance.LoadState.PREVIEW_OR_LOADING;
		galleryInstance.callback.invalidateOptionsMenu();
		CacheManager cacheManager = CacheManager.getInstance();
		galleryInstance.callback.modifySystemUiVisibility(GalleryInstance.Flags.LOCKED_ERROR, false);
		holder.errorHolder.layout.setVisibility(View.GONE);
		if (holder.videoPageFrame != null && videoUnit.findPageFrame(galleryItem) != holder.videoPageFrame) {
			holder.recyclePhotoView();
		}
		boolean thumbnailReady = !reload && holder.photoViewThumbnail;
		if (!thumbnailReady) {
			holder.recyclePhotoView();
			thumbnailReady = presetThumbnail(holder, reload);
		}
		boolean isImage = galleryItem.isImage(chan);
		boolean isVideo = galleryItem.isVideo(chan);
		boolean isOpenableVideo = isVideo && galleryItem.isOpenableVideo(chan);
		Uri uri = galleryItem.getFileUri(chan);
		if (waitBeforeVideo > 0 && thumbnailReady && isOpenableVideo && !mayShowThumbnailOnly
				&& holder.videoPageFrame == null
				&& !videoUnit.isNextVideoPrepared(galleryItem)) {
			// A cached video's container can supply its presentation geometry before the
			// opening animation. Waiting here would expand the site's coded-size thumbnail
			// first and then abruptly resize it as soon as the decoder initializes.
			File availableFile = !reload && uri != null ? cacheManager.getMediaFile(uri, false) : null;
			if (availableFile == null || !availableFile.isFile()) {
				viewPagerParent.postDelayed(() -> {
					if (pagerInstance.currentHolder == holder && holder.galleryItem == galleryItem) {
						loadImageVideo(reload, false, 0);
					}
				}, waitBeforeVideo);
				return;
			}
			VideoDiagnostics.recordUi("gallery video_open_geometry_before_animation source=local_file");
		}
		if (isVideo && !isOpenableVideo || isOpenableVideo && mayShowThumbnailOnly) {
			holder.playButton.setVisibility(View.VISIBLE);
			holder.photoView.setDrawDimForCurrentImage(true);
			return;
		} else {
			holder.playButton.setVisibility(View.GONE);
			holder.photoView.setDrawDimForCurrentImage(false);
		}
		holder.playButton.setVisibility(View.GONE);
		File cachedFile;
		if (uri != null && "file".equals(uri.getScheme())) {
			String path = uri.getPath();
			cachedFile = path != null ? new File(path) : null;
			if (!cacheManager.retainReadableMedia(this, cachedFile)) cachedFile = null;
		} else {
			cachedFile = reload ? null : cacheManager.getMediaFile(uri, true);
			if (cachedFile == null) cachedFile = cacheManager.getMediaFileForWrite(uri);
			cacheManager.retainMedia(this, cachedFile);
		}
		if (cachedFile == null) {
			showError(holder, galleryInstance.context.getString(R.string.cache_is_unavailable));
		} else if (isImage) {
			imageUnit.applyImage(uri, cachedFile, reload);
		} else if (isVideo) {
			imageUnit.interrupt(true);
			videoUnit.applyVideo(uri, cachedFile, reload);
		}
	}

	private static class PageTarget extends ImageLoader.Target {
		public final WeakReference<GalleryInstance> galleryInstance;
		public final WeakReference<PagerInstance.ViewHolder> holder;

		public boolean awaitImmediate;
		public boolean keepScale;

		public PageTarget(GalleryInstance galleryInstance, PagerInstance.ViewHolder holder) {
			this.galleryInstance = new WeakReference<>(galleryInstance);
			this.holder = new WeakReference<>(holder);
		}

		@Override
		public void onResult(String key, Bitmap bitmap, boolean error, boolean instantly) {
			GalleryInstance galleryInstance = this.galleryInstance.get();
			PagerInstance.ViewHolder holder = this.holder.get();
			if (galleryInstance != null && holder != null && bitmap != null) {
				Chan chan = Chan.get(galleryInstance.chanName);
				boolean matchingResource = holder.galleryItem != null && key.equals(CacheManager.getInstance()
						.getCachedFileKey(holder.galleryItem.getThumbnailUri(chan)));
				boolean setImage = canApplyThumbnail(holder, awaitImmediate, matchingResource);
				if (VideoDiagnostics.isRecording()) {
					Uri media = holder.galleryItem != null ? holder.galleryItem.getFileUri(chan) : null;
					Uri thumbnail = holder.galleryItem != null ? holder.galleryItem.getThumbnailUri(chan) : null;
					VideoDiagnostics.recordImageCache("pager_thumbnail", setImage ? "apply" : "reject",
							media != null ? media.toString() : null, thumbnail != null ? thumbnail.toString() : null,
							"instant=" + instantly + " await_immediate=" + awaitImmediate + " matches=" + matchingResource
									+ " page_frame=" + (holder.videoPageFrame != null) + " has_image=" + holder.photoView.hasImage());
				}
				if (setImage) {
					int width = holder.galleryItem.width, height = holder.galleryItem.height;
					SimpleBitmapDrawable next = width > 0 && height > 0
							? new SimpleBitmapDrawable(bitmap, width, height, false) : new SimpleBitmapDrawable(bitmap, false);
					boolean fitScreen = holder.galleryItem.isVideo(chan);
					boolean keepScale = this.keepScale && !fitScreen;
					boolean predictive = holder.photoView.getTag(R.id.gallery_motion_owner) instanceof PredictivePhotoPresentation;
					if ((predictive || isStaticPhotoHolder(holder, chan) && holder.decoderDrawable == null) &&
							holder.photoView.replaceGalleryOpeningImage(holder.galleryItem, next, bitmap.hasAlpha(), fitScreen, keepScale)) {
						if (holder.simpleBitmapDrawable != null) holder.simpleBitmapDrawable.recycle();
						holder.simpleBitmapDrawable = next; holder.jpegData = null; holder.videoPageFrame = null;
					} else {
						holder.recyclePhotoView(); holder.simpleBitmapDrawable = next;
						holder.photoView.setImage(next, bitmap.hasAlpha(), fitScreen, keepScale);
					}
					holder.photoViewThumbnail = true;
				}
			}
		}
	}

	private boolean presetThumbnail(PagerInstance.ViewHolder holder, boolean keepScale) {
		if (presetVideoPageFrame(holder)) return true;
		if (holder.videoPageFrame != null) holder.recyclePhotoView();
		Bitmap localThumbnail = localAttachmentThumbnail != null ? localAttachmentThumbnail.get() : null;
		if (localThumbnail != null && !localThumbnail.isRecycled()) {
			holder.recyclePhotoView();
			holder.simpleBitmapDrawable = new SimpleBitmapDrawable(localThumbnail, false);
			holder.photoView.setImage(holder.simpleBitmapDrawable, localThumbnail.hasAlpha(), true, false);
			holder.photoViewThumbnail = true;
			return true;
		}
		PageTarget target = (PageTarget) holder.thumbnailTarget;
		if (target == null) {
			target = new PageTarget(galleryInstance, holder);
			holder.thumbnailTarget = target;
		}
		if (holder.galleryItem == null) {
			return false;
		}
		Chan chan = Chan.get(galleryInstance.chanName);
		Uri uri = holder.galleryItem.getThumbnailUri(chan);
		if (VideoDiagnostics.isRecording()) {
			Uri media = holder.galleryItem.getFileUri(chan);
			VideoDiagnostics.recordImageCache("pager_thumbnail", "fallback", media != null ? media.toString() : null,
					uri != null ? uri.toString() : null, "source=site_thumbnail reason=no_matching_page_frame");
		}
		if (uri != null && (holder.galleryItem.width > 0 && holder.galleryItem.height > 0
				|| holder.galleryItem.isImage(chan) && com.mishiranu.dashchan.content.CachedMedia.isCachedThumbnail(uri))) {
			target.awaitImmediate = true;
			target.keepScale = keepScale;
			try {
				boolean allowLoad = galleryInstance.callback.isGalleryWindow() ||
						Preferences.getLoadThumbnails().isNetworkAvailable(NetworkObserver.getInstance());
				return ImageLoader.getInstance().loadImage(chan, uri, null, !allowLoad, target);
			} finally {
				target.awaitImmediate = false;
				target.keepScale = false;
			}
		}
		return false;
	}

	private boolean presetVideoPageFrame(PagerInstance.ViewHolder holder) {
		if (holder == null) return false;
		VideoPageFrame frame = videoUnit.findPageFrame(holder.galleryItem);
		return bindVideoPageFrame(holder, frame);
	}

	static boolean canApplyThumbnail(PagerInstance.ViewHolder holder, boolean awaitImmediate, boolean matchingResource) {
		return holder.videoPageFrame == null && (awaitImmediate || matchingResource && !holder.photoView.hasImage());
	}

	/** End an owned-media viewing session; the next entry must acquire a fresh readable-file lease. */
	static boolean discardCompletedCachedPhoto(PagerInstance.ViewHolder holder, Chan chan) {
		if (holder == null || holder.loadState != PagerInstance.LoadState.COMPLETE || holder.galleryItem == null
				|| !holder.galleryItem.isImage(chan) || holder.animatedPngDecoder != null || holder.gifDecoder != null
				|| holder.animatedWebp != null) {
			return false;
		}
		Uri uri = holder.galleryItem.getFileUri(chan);
		if (uri == null || !"file".equals(uri.getScheme()) || uri.getPath() == null
				|| !CacheManager.getInstance().isOwnedMedia(new File(uri.getPath()))) return false;
		if (holder.thumbnailTarget != null) ImageLoader.getInstance().cancel(holder.thumbnailTarget);
		holder.recyclePhotoView();
		holder.loadState = PagerInstance.LoadState.PREVIEW_OR_LOADING;
		return true;
	}

	static boolean bindVideoPageFrame(PagerInstance.ViewHolder holder, VideoPageFrame frame) {
		if (frame == null) return false;
		if (holder.videoPageFrame == frame && holder.photoView.hasImage()) return true;
		if (holder.thumbnailTarget != null) ImageLoader.getInstance().cancel(holder.thumbnailTarget);
		holder.recyclePhotoView();
		holder.videoPageFrame = frame;
		holder.simpleBitmapDrawable = new SimpleBitmapDrawable(frame.bitmap, frame.width, frame.height, false);
		holder.photoView.setImage(holder.simpleBitmapDrawable, false, true, false);
		holder.photoViewThumbnail = true;
		VideoDiagnostics.recordUi("gallery page_frame phase=bound holder=" + System.identityHashCode(holder));
		if (VideoDiagnostics.isRecording()) {
			VideoDiagnostics.recordImageCacheBitmap("pager_frame", "bind", null, null,
					"holder=" + System.identityHashCode(holder) + " frame=" + System.identityHashCode(frame), frame.bitmap);
		}
		return true;
	}

	private void refreshSideVideoFrames() {
		if (finished || !resumed || galleryMode) return;
		refreshSideVideoFrame(pagerInstance.leftHolder);
		refreshSideVideoFrame(pagerInstance.rightHolder);
		if (tikTokTransitionView != null) {
			refreshSideVideoFrame((PagerInstance.ViewHolder) tikTokTransitionView.getTag());
		}
	}

	private void refreshSideVideoFrame(PagerInstance.ViewHolder holder) {
		if (holder != null && !presetVideoPageFrame(holder) && holder.videoPageFrame != null) {
			presetThumbnail(holder, false); // Invalidate a stale frame before the next gesture can expose it.
		}
	}

	@Override
	public void showError(PagerInstance.ViewHolder holder, String message) {
		if (holder == pagerInstance.currentHolder) {
			videoUnit.selectVideoControlsPage(false);
			galleryInstance.callback.modifySystemUiVisibility(GalleryInstance.Flags.LOCKED_ERROR, true);
			holder.photoView.clearInitialScaleAnimationData();
			holder.recyclePhotoView();
			interrupt(false);
			holder.errorHolder.layout.setVisibility(View.VISIBLE);
			holder.errorHolder.text.setText(!StringUtils.isEmpty(message) ? message
					: galleryInstance.context.getString(R.string.unknown_error));
			holder.progressBar.cancelVisibilityTransient();
			holder.loadState = PagerInstance.LoadState.ERROR;
			galleryInstance.callback.invalidateOptionsMenu();
		}
	}

	private boolean canHandleTikTokTap(PhotoView photoView) {
		PagerInstance.ViewHolder holder = pagerInstance.currentHolder;
		return resumed && !tikTokTransitionRunning && tikTokGestureDistance == 0f
				&& !videoUnit.isPictureInPictureTransferred() && holder != null && holder.photoView == photoView
				&& matchesTikTokFilter(holder.galleryItem, tikTokFilter);
	}

	private final PhotoView.Listener photoViewListener = new PhotoView.Listener() {
		@Override
		public void onClick(PhotoView photoView, boolean image, float x, float y) {
			if (tikTokPagingActive && !canHandleTikTokTap(photoView)) return;
			PagerInstance.ViewHolder holder = pagerInstance.currentHolder;
			if (holder == null || holder.photoView != photoView || holder.galleryItem == null) return;
			GalleryItem galleryItem = holder.galleryItem;
			Chan chan = Chan.get(galleryInstance.chanName);
			View playButton = holder.playButton;
			if (playButton.getVisibility() == View.VISIBLE && galleryItem.isVideo(chan)
					&& !videoUnit.isCreated()) {
				int centerX = playButton.getLeft() + playButton.getWidth() / 2;
				int centerY = playButton.getTop() + playButton.getHeight() / 2;
				int size = Math.min(playButton.getWidth(), playButton.getHeight());
				float distance = (float) Math.sqrt((centerX - x) * (centerX - x) + (centerY - y) * (centerY - y));
				if (distance <= size / 3f * 2f) {
					if (!galleryItem.isOpenableVideo(chan)) {
						NavigationUtils.handleUri(galleryInstance.callback.getWindow().getContext(),
								galleryInstance.chanName, galleryItem.getFileUri(chan),
								NavigationUtils.BrowserType.EXTERNAL);
					} else {
						loadImageVideo(false, false, 0);
					}
					return;
				}
			}
			// Letterbox space is part of the video tap target unless explicitly configured to close.
			boolean videoBackgroundTap = galleryItem.isVideo(chan) && videoUnit.isCreated()
					&& !Preferences.isCloseGalleryOnBackgroundTap();
			if (image || tikTokPagingActive || videoBackgroundTap) {
				galleryInstance.callback.toggleSystemUIVisibility(GalleryInstance.Flags.LOCKED_USER);
			} else if (Preferences.isCloseGalleryOnBackgroundTap()) {
				galleryInstance.callback.navigateGalleryOrFinish(false);
			}
		}

		@Override
		public boolean onDoubleClick(PhotoView photoView, float x, float y) {
			if (tikTokPagingActive) {
				if (canHandleTikTokTap(photoView)) {
					if (getCurrentGalleryItem().isImage(Chan.get(galleryInstance.chanName))) return false;
					videoUnit.togglePlayback();
				}
				return true;
			}
			PagerInstance.ViewHolder holder = pagerInstance.currentHolder;
			if (holder == null || holder.galleryItem == null
					|| !holder.galleryItem.isVideo(Chan.get(galleryInstance.chanName))) {
				return false;
			}
			if (Preferences.isVideoZoomGesturesEnabled() && photoView.resetZoom(true)) {
				return true;
			}
			if (!Preferences.isVideoDoubleTapSeek()) {
				videoUnit.togglePlayback();
				return true;
			}
			float zoneWidth = photoView.getWidth() / 3f;
			if (x >= zoneWidth && x < 2f * zoneWidth) {
				videoUnit.togglePlayback();
				return true;
			}
			int direction = x < zoneWidth ? -1 : 1;
			int seconds = Preferences.getVideoDoubleTapSeekInterval();
			VideoUnit.SeekResult result = videoUnit.seekBy(direction * seconds * 1000L);
			if (result != null) {
				showSeekGesture(direction, seconds, result);
			}
			return true;
		}

		@Override
		public void onLongClick(PhotoView photoView, float x, float y) {
			PagerInstance.ViewHolder holder = getPopupHolder();
			if (holder == null || holder.photoView != photoView) return;
			float centerLeft = photoView.getWidth() / 3f;
			if (!tikTokPagingActive || canHandleTikTokTap(photoView) && x >= centerLeft && x < centerLeft * 2f) {
				displayPopupMenu(galleryInstance.callback.getChildFragmentManager(), holder.galleryItem);
			}
		}

		@Override
		public void onTransformChanged(PhotoView photoView, float left, float top, float right, float bottom) {
			if (!tikTokPagingActive) {
				videoUnit.applyVideoTransform(photoView, left, top, right, bottom);
				positionPlaybackSpeedHold();
			}
		}

		private boolean swiping = false;

		@Override
		public void onVerticalSwipe(PhotoView photoView, boolean down, float value) {
			if (tikTokPagingActive) {
				return;
			}
			boolean swiping = value != 0f;
			if (this.swiping != swiping) {
				this.swiping = swiping;
				videoUnit.handleSwipingContent(swiping, true);
			}
			galleryInstance.callback.modifyVerticalSwipeState(down, value);
		}

		@Override
		public void onCloseAnimationFinished(PhotoView photoView) {
			galleryInstance.callback.completePhotoSwipeClose();
		}
		@Override
		public boolean isPhotoMotionEnabled(PhotoView photoView) {
			return photoView == getMotionPhotoView();
		}

		@Override
		public boolean onClose(PhotoView photoView, boolean down) {
			if (galleryInstance.callback.deferPhotoSwipeClose(down)) return true;
			galleryInstance.callback.navigateGalleryOrFinish(down);
			return true;
		}
		@Override
		public boolean onCloseWithPresentation(PhotoView photoView, boolean down) {
			return !down && photoView == getStaticMotionPhotoView() && !photoView.isZoomed() && !photoView.isScaling()
					&& galleryInstance.callback.animatePhotoSwipeClose();
		}
	};

	private void showSeekGesture(int direction, int seconds, VideoUnit.SeekResult result) {
		long now = SystemClock.uptimeMillis();
		if (direction == seekGestureDirection && now - lastSeekGestureTime <= 900L) {
			seekGestureSeconds += seconds;
		} else {
			seekGestureDirection = direction;
			seekGestureSeconds = seconds;
		}
		lastSeekGestureTime = now;
		if (result.position <= 0L) {
			seekGestureView.setText(R.string.video_seek_beginning);
		} else if (result.position >= result.duration) {
			seekGestureView.setText(R.string.video_seek_end);
		} else {
			seekGestureView.setText(galleryInstance.context.getString(direction < 0
					? R.string.video_seek_backward__format : R.string.video_seek_forward__format,
					seekGestureSeconds));
		}
		FrameLayout.LayoutParams layoutParams = (FrameLayout.LayoutParams) seekGestureView.getLayoutParams();
		layoutParams.gravity = Gravity.CENTER_VERTICAL | (direction < 0 ? Gravity.START : Gravity.END);
		seekGestureView.setLayoutParams(layoutParams);
		seekGestureView.removeCallbacks(hideSeekGesture);
		seekGestureView.setVisibility(View.VISIBLE);
		seekGestureView.postDelayed(hideSeekGesture, 700L);
	}

	private void endVolumeGesture() {
		if (verticalGesture == VerticalGesture.VOLUME) {
			videoUnit.onVolumeGestureEnd();
			VideoDiagnostics.recordUi("gallery volume_gesture end local=" + videoUnit.isVolumeGestureLocal());
			verticalGesture = VerticalGesture.NONE;
		}
	}

	private void updateVolumeGestureText(int percent) {
		if (videoUnit.isVolumeGestureLocal()) {
			volumeGestureView.setText(galleryInstance.context.getString(
					R.string.video_local_volume__format, percent));
		} else {
			volumeGestureView.setText(galleryInstance.context.getString(
					R.string.video_volume__format, percent));
		}
	}

	private static class PlayShape extends Shape {
		private final Path path = new Path();

		@Override
		public void draw(Canvas canvas, Paint paint) {
			float width = getWidth();
			float height = getHeight();
			float size = Math.min(width, height);
			int radius = (int) (size * 38f / 48f / 2f + 0.5f);
			paint.setStrokeWidth(size / 48f * 4f);
			paint.setStyle(Paint.Style.STROKE);
			paint.setColor(Color.WHITE);
			canvas.drawCircle(width / 2f, height / 2f, radius, paint);
			paint.setStyle(Paint.Style.FILL);
			Path path = this.path;
			float side = size / 48f * 16f;
			float altitude = (float) (side * Math.sqrt(3f) / 2f);
			path.moveTo(width / 2f + altitude * 2f / 3f, height / 2f);
			path.lineTo(width / 2f - altitude  / 3f, height / 2f - side / 2f);
			path.lineTo(width / 2f - altitude  / 3f, height / 2f + side / 2f);
			path.close();
			canvas.drawPath(path, paint);
			path.rewind();
		}
	}

	private TextView createGestureBadge(float textSize, int horizontalDp, int verticalDp) {
		Context context = galleryInstance.context;
		float density = ResourceUtils.obtainDensity(context);
		TextView badge = new TextView(context);
		ThemeEngine.applyStyle(badge);
		badge.setTextColor(Color.WHITE);
		badge.setTextSize(textSize);
		badge.setGravity(Gravity.CENTER);
		int horizontal = (int) (horizontalDp * density);
		int vertical = (int) (verticalDp * density);
		badge.setPadding(horizontal, vertical, horizontal, vertical);
		GradientDrawable background = new GradientDrawable();
		background.setColor(0xcc202020);
		background.setCornerRadius(4f * density);
		badge.setBackground(background);
		badge.setVisibility(View.GONE);
		return badge;
	}

	private void showPlaybackSpeedHold(int speed) {
		if (speed == 0) {
			viewPager.disqualifyPlaybackSpeedHold();
			if (playbackSpeedHoldView.getText().length() > 0) {
				playbackSpeedHoldView.setText(null);
				playbackSpeedHoldView.setVisibility(View.GONE);
			}
		} else {
			playbackSpeedHoldView.setText(PlaybackSpeed.formatHoldSpeed(speed, galleryInstance.context
					.getResources().getConfiguration().getLocales().get(0)));
			positionPlaybackSpeedHold();
		}
	}

	private void positionPlaybackSpeedHold() {
		if (playbackSpeedHoldView.getText().length() == 0) return;
		RectF frame = playbackSpeedHoldFrame;
		if (!videoUnit.getVisibleVideoFrame(frame)) {
			playbackSpeedHoldView.setVisibility(View.INVISIBLE);
			return;
		}
		frame.offset(viewPager.getLeft(), viewPager.getTop());
		viewPagerParent.getLocationInWindow(playbackSpeedHoldLocation);
		int parentLeft = playbackSpeedHoldLocation[0];
		int parentTop = playbackSpeedHoldLocation[1];
		WindowInsets insets = viewPagerParent.getRootWindowInsets();
		Insets safe = insets != null ? insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars()
				| WindowInsets.Type.displayCutout()) : Insets.NONE;
		View root = viewPagerParent.getRootView();
		if (!frame.intersect(Math.max(0, safe.left - parentLeft), Math.max(0, safe.top - parentTop),
				Math.min(viewPagerParent.getWidth(), root.getWidth() - safe.right - parentLeft),
				Math.min(viewPagerParent.getHeight(), root.getHeight() - safe.bottom - parentTop))) {
			playbackSpeedHoldView.setVisibility(View.INVISIBLE);
			return;
		}
		View toolbar = galleryInstance.callback.getGalleryToolbar();
		int toolbarHeight = toolbar != null ? Math.max(toolbar.getHeight(), toolbar.getMeasuredHeight()) : 0;
		if (toolbarHeight == 0) {
			TypedArray attributes = galleryInstance.context.obtainStyledAttributes(new int[] {android.R.attr.actionBarSize});
			toolbarHeight = attributes.getDimensionPixelSize(0, 0);
			attributes.recycle();
		} else {
			toolbarHeight = Math.max(0, toolbarHeight - toolbar.getPaddingTop());
		}
		int toolbarBottom = safe.top + toolbarHeight - parentTop;
		if (toolbar != null && toolbar.isShown() && toolbar.getHeight() > 0) {
			toolbar.getLocationInWindow(playbackSpeedHoldLocation);
			toolbarBottom = Math.max(toolbarBottom, playbackSpeedHoldLocation[1] + toolbar.getHeight() - parentTop);
		}
		int maxWidth = Math.max(1, (int) frame.width());
		int maxHeight = Math.max(1, (int) frame.height());
		if (playbackSpeedHoldView.getMaxWidth() != maxWidth) playbackSpeedHoldView.setMaxWidth(maxWidth);
		if (playbackSpeedHoldView.getMaxHeight() != maxHeight) playbackSpeedHoldView.setMaxHeight(maxHeight);
		playbackSpeedHoldView.measure(View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
				View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST));
		float gap = 12f * ResourceUtils.obtainDensity(playbackSpeedHoldView);
		float preferredTop = Math.max(frame.top, toolbarBottom) + gap;
		playbackSpeedHoldView.setTranslationX(frame.centerX() - viewPagerParent.getWidth() * .5f);
		playbackSpeedHoldView.setTranslationY(Math.max(frame.top,
				Math.min(preferredTop, frame.bottom - playbackSpeedHoldView.getMeasuredHeight())));
		playbackSpeedHoldView.setVisibility(View.VISIBLE);
	}

	private class PagerAdapter implements PhotoViewPager.Adapter {
		private final List<GalleryItem> galleryItems;

		private int waitBeforeVideo = 0;

		public PagerAdapter(List<GalleryItem> galleryItems) {
			this.galleryItems = galleryItems;
		}

		public void setWaitBeforeNextVideo(int waitBeforeVideo) {
			this.waitBeforeVideo = waitBeforeVideo;
		}

		@Override
		public View onCreateView(ViewGroup parent) {
			FrameLayout view = (FrameLayout) LayoutInflater.from(galleryInstance.context)
					.inflate(R.layout.list_item_gallery, parent, false);
			PagerInstance.ViewHolder holder = new PagerInstance.ViewHolder();
			holder.photoView = view.findViewById(R.id.photo_view);
			holder.hiddenThreadPreview = view.findViewById(R.id.hidden_thread_preview);
			holder.surfaceParent = view.findViewById(R.id.surface_parent);
			holder.errorHolder = ViewFactory.createErrorLayout(view);
			holder.progressBar = view.findViewById(android.R.id.progress);
			holder.playButton = view.findViewById(R.id.play);
			holder.playButton.setBackground(new ShapeDrawable(new PlayShape()));
			holder.photoView.setListener(photoViewListener);
			view.addView(holder.errorHolder.layout);
			view.setTag(holder);
			return view;
		}

		@Override
		public PhotoView getPhotoView(View view) {
			return ((PagerInstance.ViewHolder) view.getTag()).photoView;
		}

		@Override
		public Object getPlaybackSpeedHoldTarget(PhotoViewPager view, float x, float y) {
			if (!Preferences.isVideoHoldSpeedEnabled() || !resumed || finished || tikTokTransitionRunning
					|| galleryInstance.callback.isGalleryMode()) return null;
			PagerInstance.ViewHolder holder = pagerInstance.currentHolder;
			if (holder == null || holder.galleryItem == null || holder.photoView.getParent() != view.getCurrentView()
					|| !holder.galleryItem.isVideo(Chan.get(galleryInstance.chanName))) return null;
			return videoUnit.getVisibleVideoFrame(playbackSpeedHoldFrame) && playbackSpeedHoldFrame.contains(x, y)
					? videoUnit.getPlaybackSpeedHoldTarget() : null;
		}

		@Override
		public boolean onStartPlaybackSpeedHold() {
			return videoUnit.startPlaybackSpeedHold();
		}

		@Override
		public void onEndPlaybackSpeedHold() {
			videoUnit.endPlaybackSpeedHold();
		}

		private void applySideViewData(PagerInstance.ViewHolder holder, int index, boolean active) {
			GalleryItem galleryItem = galleryItems.get(index);
			if (!active || holder.galleryItem != galleryItem) {
				discardCompletedCachedPhoto(holder, Chan.get(galleryInstance.chanName));
			}
			holder.playButton.setVisibility(View.GONE);
			holder.errorHolder.layout.setVisibility(View.GONE);
			if (!active) {
				holder.progressBar.setVisible(false, true);
			}
			boolean hasValidImage = holder.galleryItem == galleryItem &&
					holder.loadState == PagerInstance.LoadState.COMPLETE &&
					!galleryItem.isVideo(Chan.get(galleryInstance.chanName));
			if (hasValidImage) {
				if (holder.animatedPngDecoder != null || holder.gifDecoder != null || holder.animatedWebp != null) {
					holder.recyclePhotoView();
					hasValidImage = false;
				} else {
					if (holder.decoderDrawable != null) {
						holder.decoderDrawable.setEnabled(active);
					}
					holder.photoView.resetScale();
				}
			}
			if (!hasValidImage) {
				holder.loadState = PagerInstance.LoadState.PREVIEW_OR_LOADING;
				holder.galleryItem = galleryItem;
				holder.mediaSummary = new PagerInstance.MediaSummary(galleryItem);
				boolean success = presetThumbnail(holder, false);
				if (!success) {
					holder.recyclePhotoView();
				}
			}
		}

		private int previousIndex = -1;

		@Override
		public void onPositionChange(PhotoViewPager view, int index, View centerView, View leftView, View rightView,
				boolean manually) {
			galleryInstance.logNavigation("pager_position index=" + index + " previous=" + previousIndex
					+ " manually=" + manually + " gridMode=" + galleryMode
					+ " finished=" + finished + " initialized=" + viewsInitialized);
			if (finished || !viewsInitialized) return;
			com.mishiranu.dashchan.util.CrashReports.record(com.mishiranu.dashchan.util.CrashReports.Event.GALLERY_PAGE);
			boolean mayShowThumbnailOnly = galleryMode || (!manually && !Preferences.isVideoPlayAfterScroll());
			PagerInstance.ViewHolder holder = (PagerInstance.ViewHolder) centerView.getTag();
			if (index < previousIndex) {
				pagerInstance.scrollingLeft = true;
			} else if (index > previousIndex) {
				pagerInstance.scrollingLeft = false;
			}
			previousIndex = index;
			pagerInstance.leftHolder = leftView != null ? (PagerInstance.ViewHolder) leftView.getTag() : null;
			pagerInstance.currentHolder = holder;
			pagerInstance.rightHolder = rightView != null ? (PagerInstance.ViewHolder) rightView.getTag() : null;
			GalleryItem selectedItem = galleryItems.get(index);
			Chan selectedChan = Chan.get(galleryInstance.chanName);
			videoUnit.selectVideoControlsPage(selectedItem.isVideo(selectedChan)
					&& selectedItem.isOpenableVideo(selectedChan) && !mayShowThumbnailOnly);
			interrupt(false);
			updateTikTokPagingMode(galleryItems.get(index));
			if (pagerInstance.leftHolder != null) {
				applySideViewData(pagerInstance.leftHolder, index - 1, false);
			}
			if (pagerInstance.rightHolder != null) {
				applySideViewData(pagerInstance.rightHolder, index + 1, false);
			}
			applySideViewData(holder, index, true);
			videoUnit.updateTikTokModeButton();
			GalleryItem galleryItem = galleryItems.get(index);
			if (holder.galleryItem != galleryItem || holder.loadState != PagerInstance.LoadState.COMPLETE) {
				holder.galleryItem = galleryItem;
				holder.mediaSummary = new PagerInstance.MediaSummary(galleryItem);
				loadImageVideo(false, mayShowThumbnailOnly, waitBeforeVideo);
				waitBeforeVideo = 0;
			} else {
				galleryInstance.callback.invalidateOptionsMenu();
				galleryInstance.callback.modifySystemUiVisibility(GalleryInstance.Flags.LOCKED_ERROR, false);
				startCachedImagePreload();
			}
			galleryInstance.callback.updateTitle();
			if (galleryItem.postNumber != null && resumed && !galleryInstance.callback.isGalleryMode()) {
				galleryInstance.callback.navigatePost(galleryItem, false, false);
			}
		}

		@Override
		public void onSwipingStateChange(PhotoViewPager view, boolean swiping) {
			if (finished || !viewsInitialized) return;
			videoUnit.handleSwipingContent(swiping, false);
		}

		@Override
		public boolean onVerticalGestureStart(PhotoViewPager view, float x, float y) {
			endVolumeGesture();
			verticalGesture = VerticalGesture.NONE;
			if (!resumed || finished || tikTokTransitionRunning) {
				recordVerticalGesture(view, "reject", !resumed ? "not_resumed"
						: finished ? "finished" : "transition");
				return false;
			}
			// Claim the configured volume edge before considering video paging. The
			// selected gesture stays fixed until release, even if the finger moves away.
			if (tryStartVolumeGesture(view, x, y)) {
				verticalGesture = VerticalGesture.VOLUME;
				VideoDiagnostics.recordUi("gallery volume_gesture start tiktok=" + tikTokSession.isEnabled()
						+ " local=" + videoUnit.isVolumeGestureLocal());
				recordVerticalGesture(view, "start", "volume_edge");
				return true;
			}
			if (tikTokPagingActive) {
				PagerInstance.ViewHolder holder = pagerInstance.currentHolder;
				if (holder == null || holder.photoView.isScaling() || holder.photoView.isZoomed()) {
					recordVerticalGesture(view, "reject", holder == null ? "no_holder"
							: holder.photoView.isScaling() ? "scaling" : "zoomed");
					return false;
				}
				tikTokGestureDistance = 0f;
				tikTokGestureThresholdReached = false;
				verticalGesture = VerticalGesture.TIKTOK;
				recordVerticalGesture(view, "start", "paging");
				return true;
			}
			recordVerticalGesture(view, "reject", "paging_inactive");
			return false;
		}

		private void recordVerticalGesture(PhotoViewPager view, String event, String reason) {
			if (!VideoDiagnostics.isExtendedRecording()) return;
			PagerInstance.ViewHolder holder = pagerInstance.currentHolder;
			VideoDiagnostics.recordUi("gallery vertical_gesture " + event + " reason=" + reason
					+ " index=" + view.getCurrentIndex() + " tiktok=" + tikTokSession.isEnabled()
					+ " active=" + tikTokPagingActive + " filter=" + tikTokFilter
					+ " resumed=" + resumed + " finished=" + finished + " transition=" + tikTokTransitionRunning
					+ " video=" + (holder != null && holder.galleryItem != null
							&& holder.galleryItem.isVideo(Chan.get(galleryInstance.chanName)))
					+ (holder != null ? " " + holder.photoView.getGestureDiagnosticState() : " holder=none"));
		}

		private boolean tryStartVolumeGesture(PhotoViewPager view, float x, float y) {
			boolean landscape = galleryInstance.context.getResources().getConfiguration().orientation
					== Configuration.ORIENTATION_LANDSCAPE;
			int widthPercent = Preferences.getVideoVolumeGestureWidth(landscape);
			int[] insets = Preferences.getVideoVolumeGestureInsets(landscape);
			boolean leftEdge = Preferences.isVideoRightHandControls();
			if (!Preferences.isVideoVolumeGesture()
					|| (leftEdge && x > view.getWidth() * widthPercent / 100f)
					|| (!leftEdge && x < view.getWidth() * (100 - widthPercent) / 100f)
					|| y < view.getHeight() * insets[0] / 100f
					|| y > view.getHeight() * (100 - insets[1]) / 100f
					|| !videoUnit.isAudioPresent()) {
				return false;
			}
			PagerInstance.ViewHolder holder = pagerInstance.currentHolder;
			if (holder == null || holder.galleryItem == null
					|| !holder.galleryItem.isVideo(Chan.get(galleryInstance.chanName))) {
				return false;
			}
			int percent = videoUnit.onVolumeGestureStart();
			if (percent < 0) {
				return false;
			}
			volumeGestureView.removeCallbacks(hideVolumeGesture);
			updateVolumeGestureText(percent);
			volumeGestureView.setVisibility(View.VISIBLE);
			return true;
		}

		@Override
		public void onVerticalGestureProgress(PhotoViewPager view, float distance) {
			if (verticalGesture == VerticalGesture.TIKTOK) {
				tikTokGestureDistance = distance;
				updateTikTokTransition(view, distance);
				boolean thresholdReached = tikTokTransitionIndex >= 0
						&& Math.abs(distance) >= getTikTokGestureThreshold(view);
				if (thresholdReached && !tikTokGestureThresholdReached) {
					view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
				}
				tikTokGestureThresholdReached = thresholdReached;
				return;
			}
			if (verticalGesture == VerticalGesture.VOLUME) {
				int percent = videoUnit.onVolumeGestureProgress(distance / Math.max(1f, view.getHeight()));
				updateVolumeGestureText(percent);
			}
		}

		@Override
		public void onVerticalGestureEnd(PhotoViewPager view, boolean cancelled) {
			if (verticalGesture == VerticalGesture.TIKTOK) {
				verticalGesture = VerticalGesture.NONE;
				boolean complete = !cancelled && tikTokTransitionIndex >= 0
						&& Math.abs(tikTokGestureDistance) >= getTikTokGestureThreshold(view);
				if (VideoDiagnostics.isExtendedRecording()) {
					VideoDiagnostics.recordUi("gallery vertical_gesture end index=" + view.getCurrentIndex()
							+ " target=" + tikTokTransitionIndex + " distance=" + tikTokGestureDistance
							+ " threshold=" + getTikTokGestureThreshold(view) + " cancelled=" + cancelled
							+ " complete=" + complete);
				}
				if (!cancelled && tikTokTransitionIndex < 0
						&& Math.abs(tikTokGestureDistance) >= getTikTokGestureThreshold(view)) {
					ClickableToast.show(tikTokGestureDistance > 0f ? R.string.tiktok_no_next_item
							: R.string.tiktok_no_previous_item);
				}
				finishTikTokTransition(view, complete);
				tikTokGestureDistance = 0f;
				tikTokGestureThresholdReached = false;
				return;
			}
			if (verticalGesture != VerticalGesture.VOLUME) return;
			endVolumeGesture();
			volumeGestureView.removeCallbacks(hideVolumeGesture);
			volumeGestureView.postDelayed(hideVolumeGesture, 600);
		}

		public void recycleAll() {
			for (int i = 0; i < viewPager.getChildCount(); i++) {
				PagerInstance.ViewHolder holder = (PagerInstance.ViewHolder) viewPager.getChildAt(i).getTag();
				holder.recyclePhotoView();
				holder.loadState = PagerInstance.LoadState.PREVIEW_OR_LOADING;
			}
		}

		public View createTikTokTransitionView(int index) {
			View view = onCreateView(viewPagerParent);
			view.setBackgroundColor(Color.BLACK);
			PagerInstance.ViewHolder holder = (PagerInstance.ViewHolder) view.getTag();
			applySideViewData(holder, index, false);
			return view;
		}

		public void recycleTikTokTransitionView(View view) {
			PagerInstance.ViewHolder holder = (PagerInstance.ViewHolder) view.getTag();
			if (holder.thumbnailTarget != null) {
				ImageLoader.getInstance().cancel(holder.thumbnailTarget);
			}
			holder.recyclePhotoView();
			holder.surfaceParent.removeAllViews();
		}
	}

	private static final String TAG_POPUP_MENU = PagerUnit.class.getName() + ":PopupMenu";

	/** A long press and its deferred dialog can straddle paging, grid entry or view teardown. */
	private PagerInstance.ViewHolder getPopupHolder() {
		if (finished || !viewsInitialized || galleryMode) return null;
		PagerInstance.ViewHolder holder = pagerInstance.currentHolder;
		return holder != null && holder.galleryItem != null ? holder : null;
	}

	private void addPopupAction(DialogMenu menu, GalleryItem expectedItem, int title, Runnable action) {
		menu.add(title, () -> {
			PagerInstance.ViewHolder holder = getPopupHolder();
			if (holder != null && holder.galleryItem == expectedItem) action.run();
		});
	}

	// Either menu can outlive the page or its completed download.
	void shareFile(GalleryItem expectedItem) {
		PagerInstance.ViewHolder holder = getPopupHolder();
		if (expectedItem == null || holder == null || holder.galleryItem != expectedItem
				|| holder.loadState != PagerInstance.LoadState.COMPLETE
				|| galleryInstance.callback.isSoyjakPendingImage()) return;
		Window window = galleryInstance.callback.getWindow();
		if (window == null) return;
		Chan chan = Chan.get(galleryInstance.chanName);
		File file = CacheManager.getInstance().getMediaFile(expectedItem.getFileUri(chan), false);
		if (file == null) {
			ClickableToast.show(R.string.cache_is_unavailable);
			return;
		}
		videoUnit.forcePause();
		NavigationUtils.shareFile(window.getContext(), file, expectedItem.getFileName(chan));
	}

	private DialogMenu buildPopupMenu(Context dialogContext) {
		if (galleryInstance.callback.isSoyjakPendingImage()) return null;
		PagerInstance.ViewHolder holder = getPopupHolder();
		if (holder == null) return null;
		GalleryItem galleryItem = holder.galleryItem;
		OptionsMenuCapabilities capabilities = obtainOptionsMenuCapabilities();
		if (capabilities != null && capabilities.available) {
			Chan chan = Chan.get(galleryInstance.chanName);
			Context context = galleryInstance.callback.getWindow().getContext();
			// Gallery chrome has its own dark theme; dialogs must use the application's theme.
			DialogMenu dialogMenu = new DialogMenu(dialogContext);
			dialogMenu.setTitle(!StringUtils.isEmpty(galleryItem.originalName)
					? galleryItem.originalName : galleryItem.getFileName(chan));
			addPopupAction(dialogMenu, galleryItem, R.string.tiktok_filter, this::showTikTokFilterDialog);
			if (!galleryInstance.callback.isSystemUiVisible()) {
				if (capabilities.save) {
					addPopupAction(dialogMenu, galleryItem, R.string.save, () -> galleryInstance.callback
							.downloadGalleryItem(galleryItem));
				}
				if (capabilities.refresh) {
					addPopupAction(dialogMenu, galleryItem, R.string.refresh, this::refreshCurrent);
				}
			}
			if (HiddenThreadMedia.available(context) && !Preferences.isSfwMode()
					&& HiddenThreadMedia.pngName(galleryItem.getFileName(chan))) {
				addPopupAction(dialogMenu, galleryItem, R.string.hidden_thread_read, () -> {
					var activity = HiddenThreadUi.activity(context);
					if (activity != null) HiddenThreadUi.read(activity,
							HiddenThreadMedia.cached(galleryItem.getFileUri(chan)),
							() -> !finished && pagerInstance.currentHolder != null
									&& pagerInstance.currentHolder.galleryItem == galleryItem
									&& !galleryInstance.callback.isGalleryMode());
				});
			}
			if (capabilities.viewMetadata) {
				addPopupAction(dialogMenu, galleryItem, R.string.metadata, () -> {
					if (galleryItem.isImage(chan)) {
						imageUnit.viewMetadata();
					} else if (galleryItem.isVideo(chan)) {
						videoUnit.viewMetadata();
					}
				});
			}
			if (capabilities.searchImage) {
				addPopupAction(dialogMenu, galleryItem, R.string.search_image, () -> {
					videoUnit.forcePause();
					new SearchImageDialog(galleryInstance.chanName, galleryItem.getDisplayImageUri(chan),
							galleryItem.getThumbnailUri(chan))
							.show(galleryInstance.callback.getChildFragmentManager(), null);
				});
			}
			if (galleryInstance.callback.isAllowNavigatePostManually(true) && capabilities.navigatePost) {
				addPopupAction(dialogMenu, galleryItem, R.string.go_to_post, () -> galleryInstance.callback
						.navigatePost(galleryItem, true, true));
			}
			if (capabilities.shareFile && galleryItem.isImage(chan)) {
				addPopupAction(dialogMenu, galleryItem, R.string.copy_image, () -> {
					File file = CacheManager.getInstance().getMediaFile(galleryItem.getFileUri(chan), false);
					if (file == null) {
						ClickableToast.show(R.string.cache_is_unavailable);
					} else if (NavigationUtils.copyFileToClipboard(context, file, galleryItem.getFileName(chan))) {
						ClickableToast.show(R.string.image_copied);
					}
				});
			}
			addPopupAction(dialogMenu, galleryItem, R.string.copy_link, () -> StringUtils.copyToClipboard(context,
					galleryItem.getFileUri(chan).toString()));
			addPopupAction(dialogMenu, galleryItem, R.string.share_link, () -> {
				videoUnit.forcePause();
				NavigationUtils.shareLink(context, null, galleryItem.getFileUri(chan));
			});
			if (capabilities.shareFile) {
				addPopupAction(dialogMenu, galleryItem, R.string.share_file, () -> shareFile(galleryItem));
			}
			return dialogMenu;
		}
		return null;
	}

	private static void displayPopupMenu(FragmentManager fragmentManager, GalleryItem expectedItem) {
		new InstanceDialog(fragmentManager, TAG_POPUP_MENU, provider -> {
			PagerUnit pagerUnit = resolveDialogPagerUnit(provider);
			if (pagerUnit == null || pagerUnit.getCurrentGalleryItem() != expectedItem) {
				VideoDiagnostics.recordUi("gallery popup_skipped reason=owner_or_item_changed");
				return provider.createDismissDialog();
			}
			DialogMenu dialogMenu = pagerUnit.buildPopupMenu(provider.getContext());
			if (dialogMenu != null) {
				return dialogMenu.create();
			} else {
				return provider.createDismissDialog();
			}
		});
	}

	public void invalidatePopupMenu() {
		InstanceDialog instanceDialog = (InstanceDialog) galleryInstance.callback
				.getChildFragmentManager().findFragmentByTag(TAG_POPUP_MENU);
		if (instanceDialog != null) {
			if (getPopupHolder() == null) {
				// A menu has no user operation to retain after its attachment was closed.
				instanceDialog.dismissAllowingStateLoss();
				return;
			}
			android.app.Dialog currentDialog = instanceDialog.getDialog();
			if (currentDialog instanceof AlertDialog) {
				AlertDialog dialog = (AlertDialog) currentDialog;
				DialogMenu dialogMenu = buildPopupMenu(dialog.getContext());
				if (dialogMenu != null) {
					dialogMenu.update(dialog);
				} else {
					instanceDialog.dismiss();
				}
			}
		}
	}
}
