package com.mishiranu.dashchan.ui.gallery;

import com.mishiranu.dashchan.widget.ElementMotion;
import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.RectF;
import android.media.AudioManager;
import android.net.Uri;
import android.os.SystemClock;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.fragment.app.FragmentManager;
import chan.content.Chan;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.media.PlaybackSpeed;
import com.mishiranu.dashchan.media.PlayerButtonsLayout;
import com.mishiranu.dashchan.media.VideoPanelStyle;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.content.model.GalleryItem;
import com.mishiranu.dashchan.graphics.BaseDrawable;
import com.mishiranu.dashchan.graphics.SimpleBitmapDrawable;
import com.mishiranu.dashchan.media.VideoPlayer;
import com.mishiranu.dashchan.media.VideoDiagnostics;
import com.mishiranu.dashchan.media.VolumeGestureUtils;
import com.mishiranu.dashchan.ui.InstanceDialog;
import com.mishiranu.dashchan.ui.preference.PlaybackSpeedDialog;
import com.mishiranu.dashchan.util.AnimationUtils;
import com.mishiranu.dashchan.util.AudioFocus;
import com.mishiranu.dashchan.util.CrashReports;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.widget.ThemeEngine;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.SummaryLayout;
import com.mishiranu.dashchan.widget.VideoThumbnailPreview;
import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.ArrayList;
import java.util.function.IntConsumer;

public class VideoUnit {
	interface TikTokModeCallback {
		boolean isEnabled();
		void setEnabled(boolean enabled);
		void showFilter();
		default GalleryItem getNextItem() { return null; }
		default void onPageFrameAvailable() {}
	}

	enum PictureInPictureRestoreState {
		READY,
		TRANSFER_INACTIVE,
		PLAYER_MISMATCH,
		NOT_INITIALIZED,
		HOLDER_UNAVAILABLE
	}

	private static final long CONTROLS_HIDE_DELAY_MS = 2000L;
	private long controlsHideDeadline;
	private boolean controlsTouchInProgress;
	private boolean controlsWindowHasFocus = true;
	private boolean volumeGestureInProgress;
	private final Runnable hideControlsRunnable = this::hideControlsAfterInactivity;
	private final VideoScrubSession scrubSession = new VideoScrubSession();

	private final PagerInstance instance;
	private boolean preloadResumed;
	private final LinearLayout controlsView;
	private ImageButton centerPlayPauseButton;
	private final AudioFocus audioFocus;
	private VideoPlaybackHandoff playbackHandoff;
	private final AudioManager audioManager;
	private final TikTokModeCallback tikTokModeCallback;

	private int layoutConfiguration = -1;
	private boolean rightHandControls;
	private boolean modernControls;
	private String buttonsLayoutSpec;
	private LinearLayout configurationView;
	private WidePlayerPanel widePanel;
	private TextView timeTextView;
	private TextView totalTimeTextView;
	private SeekBar seekBar;
	private ImageButton playPauseButton;
	private TextView playbackSpeedButton;
	private ImageButton muteButton;
	private ImageButton saveButton;
	private ImageButton pictureInPictureButton;
	private ImageButton tikTokModeButton;
	private ImageButton fullscreenButton;
	private PopupMenu playbackSpeedPopupMenu;
	private PlayerSpeedMenu modernPlaybackSpeedMenu;

	private VideoPlayer player;
	private BackgroundDrawable backgroundDrawable;
	private VideoStartupPreview startupPreview;
	private final NextVideoPreparation nextVideoPreparation;
	private final VideoPageFrames<VideoPageFrame> pageFrames = new VideoPageFrames<>(this::recordPageFrameCache);
	private void recordPageFrameCache(String event, String reason, VideoPreparationIdentity requested,
			VideoPreparationIdentity stored, VideoPageFrame frame, int entries) {
		if (!VideoDiagnostics.isRecording()) return;
		String details = "owner=" + System.identityHashCode(this) + " reason=" + reason + " entries=" + entries
				+ " frame=" + (frame != null ? System.identityHashCode(frame) : 0)
				+ " requested_ms=" + (requested != null ? requested.requestedPosition : -1)
				+ " cached_ms=" + (stored != null ? stored.requestedPosition : -1);
		VideoDiagnostics.recordImageCacheBitmap("page_frame", event,
				requested != null ? requested.resource : null, null, details, frame != null ? frame.bitmap : null);
	}
	private VideoPreparationIdentity startupFrameIdentity;
	private Bitmap preparedStartupFrame;
	private boolean firstFrameReady;
	private boolean videoThumbnailPublished;
	private int playbackSpeed = 1000;
	private VideoPlayer playbackSpeedHoldPlayer;
	private final IntConsumer playbackSpeedHoldChanged;
	private boolean muted;
	private boolean muteSupported = true;
	private boolean initialized;
	private boolean wasPlaying;
	private final com.mishiranu.dashchan.media.PlaybackLockState playbackLock = new com.mishiranu.dashchan.media.PlaybackLockState();
	private boolean pausedByTransientLossOfFocus;
	private boolean finishedPlayback;
	private boolean trackingNow;
	private boolean scrubPreviewScheduled;
	private boolean hideSurfaceOnInit;
	private boolean pictureInPictureTransferred;
	private ImageView pictureInPictureReturnPreview;
	private ViewTreeObserver returnPreviewObserver;
	private ViewTreeObserver.OnPreDrawListener returnPreviewDrawListener;
	private long returnPreviewGeneration;
	private PendingPictureInPictureRestore pendingPictureInPictureRestore;

	// Binding a pager item is earlier than laying out its window. Moving a TextureView
	// at bind time gives it transient geometry and leaves the old window empty meanwhile.
	private final class PendingPictureInPictureRestore implements ViewTreeObserver.OnPreDrawListener,
			View.OnAttachStateChangeListener {
		final String token;
		final PagerInstance.ViewHolder holder;
		final ViewTreeObserver observer;

		PendingPictureInPictureRestore(String token, PagerInstance.ViewHolder holder) {
			this.token = token;
			this.holder = holder;
			observer = holder.surfaceParent.getViewTreeObserver();
			observer.addOnPreDrawListener(this);
			holder.surfaceParent.addOnAttachStateChangeListener(this);
			holder.surfaceParent.invalidate();
		}

		void clear() {
			if (observer.isAlive()) observer.removeOnPreDrawListener(this);
			else holder.surfaceParent.getViewTreeObserver().removeOnPreDrawListener(this);
			holder.surfaceParent.removeOnAttachStateChangeListener(this);
			if (pendingPictureInPictureRestore == this) pendingPictureInPictureRestore = null;
		}

		@Override
		public boolean onPreDraw() {
			if (instance.currentHolder != holder || player != null) {
				clear();
				VideoPipActivity.cancelPendingGalleryReturn(token, "holder_changed");
				return true;
			}
			if (!preloadResumed || !holder.surfaceParent.isAttachedToWindow()
					|| !holder.surfaceParent.isShown() || holder.surfaceParent.getWidth() <= 0
					|| holder.surfaceParent.getHeight() <= 0) return true;
			clear();
			VideoDiagnostics.recordUi("pip_return target_layout size=" + holder.surfaceParent.getWidth()
					+ "x" + holder.surfaceParent.getHeight());
			boolean restored = VideoPipActivity.completePendingGalleryPlayer(VideoUnit.this, token);
			if (restored) {
				// Adoption adds the texture and controls. Measure them before the first visible draw.
				holder.surfaceParent.requestLayout();
			}
			return !restored;
		}

		@Override
		public void onViewAttachedToWindow(View view) {}

		@Override
		public void onViewDetachedFromWindow(View view) {
			clear();
			VideoPipActivity.cancelPendingGalleryReturn(token, "target_detached");
		}
	}

	boolean preparePendingPictureInPictureRestore(String token) {
		if (player != null || instance.currentHolder == null) return false;
		if (pendingPictureInPictureRestore != null) pendingPictureInPictureRestore.clear();
		pendingPictureInPictureRestore = new PendingPictureInPictureRestore(token, instance.currentHolder);
		return true;
	}

	void clearPendingPictureInPictureRestore(String token) {
		if (pendingPictureInPictureRestore != null && pendingPictureInPictureRestore.token.equals(token)) {
			pendingPictureInPictureRestore.clear();
		}
	}

	void showPendingPictureInPictureRestoreError(String token) {
		PendingPictureInPictureRestore pending = pendingPictureInPictureRestore;
		if (pending != null && pending.token.equals(token)) {
			pending.clear();
			if (instance.currentHolder == pending.holder && player == null) {
				pending.holder.progressBar.setVisible(false, false);
				instance.callback.showError(pending.holder, new ErrorItem(ErrorItem.Type.UNKNOWN).toString());
			}
		}
	}

	private void cancelPendingPictureInPictureRestore(String reason) {
		PendingPictureInPictureRestore pending = pendingPictureInPictureRestore;
		if (pending != null) {
			pending.clear();
			VideoPipActivity.cancelPendingGalleryReturn(pending.token, reason);
		}
	}

	private void hidePictureInPictureReturnPreview() {
		returnPreviewGeneration++;
		if (returnPreviewDrawListener != null) {
			if (returnPreviewObserver != null && returnPreviewObserver.isAlive()) {
				returnPreviewObserver.removeOnPreDrawListener(returnPreviewDrawListener);
			} else if (pictureInPictureReturnPreview != null) {
				pictureInPictureReturnPreview.getViewTreeObserver()
						.removeOnPreDrawListener(returnPreviewDrawListener);
			}
			returnPreviewObserver = null;
			returnPreviewDrawListener = null;
		}
		if (pictureInPictureReturnPreview != null) {
			// Keep the child attached during frame delivery; removal during drawing
			// has caused platform rendering crashes on some devices.
			pictureInPictureReturnPreview.setVisibility(View.INVISIBLE);
			pictureInPictureReturnPreview.setImageDrawable(null);
		}
	}

	private void showPictureInPictureReturnPreview(VideoPlayer owner, Bitmap frame) {
		if (frame == null || instance.currentHolder == null) return;
		clearStartupPreview();
		hidePictureInPictureReturnPreview();
		ImageView preview = pictureInPictureReturnPreview != null
				&& pictureInPictureReturnPreview.getParent() == instance.currentHolder.surfaceParent
				? pictureInPictureReturnPreview : new ImageView(instance.galleryInstance.context);
		preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
		preview.setImageBitmap(frame);
		preview.setVisibility(View.VISIBLE);
		pictureInPictureReturnPreview = preview;
		if (preview.getParent() == null) {
			instance.currentHolder.surfaceParent.addView(preview, new FrameLayout.LayoutParams(
					FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER));
		}
		preview.bringToFront();
		long generation = returnPreviewGeneration;
		long started = SystemClock.elapsedRealtime();
		owner.setVideoViewFrameCallback(() -> {
			if (returnPreviewGeneration != generation || pictureInPictureReturnPreview != preview
					|| player != owner) return;
			VideoDiagnostics.recordUi("gallery return_preview_texture_ready elapsed_ms="
					+ (SystemClock.elapsedRealtime() - started));
			// Change visibility before drawing, not through an unbounded queue after the
			// TextureView callback. Keep the child attached to avoid renderer teardown races.
			returnPreviewObserver = preview.getViewTreeObserver();
			returnPreviewDrawListener = () -> {
				if (returnPreviewGeneration == generation && pictureInPictureReturnPreview == preview
						&& player == owner) {
					hidePictureInPictureReturnPreview();
					VideoDiagnostics.recordUi("gallery return_preview_first_frame elapsed_ms="
							+ (SystemClock.elapsedRealtime() - started));
					if (VideoDiagnostics.isExtendedRecording() && preview.isHardwareAccelerated()) {
						preview.getViewTreeObserver().registerFrameCommitCallback(() ->
								VideoDiagnostics.recordUi("gallery return_preview_frame_committed elapsed_ms="
										+ (SystemClock.elapsedRealtime() - started)));
					}
				}
				return true;
			};
			returnPreviewObserver.addOnPreDrawListener(returnPreviewDrawListener);
			preview.invalidate();
		});
		VideoDiagnostics.recordUi("gallery return_preview_shown");
	}
	private int lastNonZeroSystemVolume;
	private int localVolume;
	private int lastNonZeroLocalVolume;
	private boolean localVolumeSupported = true;
	private boolean volumeGestureLocal;
	private int volumeGestureStart;
	private final RectF videoTransformRect = new RectF();
	private int volumeGestureCurrent;
	private int volumeGestureMaximum;
	private int volumeGestureSensitivity;
	private File sourceFile;

	private VideoDownloadSession downloadSession;
	private LifecycleState pendingLifecycleState;
	private PictureInPictureSource pictureInPictureSource;

	// PiP keeps a stable return address, not the destroyed gallery's view hierarchy.
	static final class PictureInPictureSource {
		private java.lang.ref.WeakReference<VideoUnit> target;
		boolean active = true;
		boolean galleryClosed;
		boolean snapshotAvailable;
		boolean enteredPictureInPicture;

		void attach(VideoUnit unit) {
			target = unit != null ? new java.lang.ref.WeakReference<>(unit) : null;
		}

		void closeGallery() {
			galleryClosed = true;
			attach(null);
			VideoDiagnostics.recordUi("gallery pip_return_target closed");
		}

		VideoUnit get() { return target != null ? target.get() : null; }
	}

	static final class LifecycleState {
		VideoPlayer player;
		VideoPlaybackHandoff handoff;
		VideoDownloadSession download;
		File file;
		GalleryItem item;
		int speed;
		boolean muted;
		boolean playing;
		boolean finished;
		PictureInPictureSource pipSource;
		java.lang.ref.WeakReference<VideoPlayer> pipPlayer;

		void dispose() {
			VideoPositionMemory.save(player, finished);
			if (handoff != null) handoff.stop("state_disposed");
			handoff = null;
			if (download != null) download.cancel();
			if (player != null) {
				player.setListener(null);
				player.releaseVideoViewAndDestroyAsync();
			}
			// PiP owns its player and download until it explicitly returns or closes.
			if (pipSource != null) pipSource.closeGallery();
			player = null;
			download = null;
		}
	}

	void setPendingLifecycleState(LifecycleState state) {
		pendingLifecycleState = state;
		// A hidden dialog has no bound pager holder yet. Publish the return target
		// now, so PiP can show the dialog before waiting for that holder.
		if (state != null && state.pipSource != null && state.pipSource.active) {
			state.pipSource.attach(this);
		}
	}

	LifecycleState detachLifecycleState() {
		endPlaybackSpeedHold();
		clearStartupPreview();
		cancelScrubbing();
		hidePictureInPictureReturnPreview();
		if (pendingLifecycleState != null) {
			LifecycleState state = pendingLifecycleState;
			pendingLifecycleState = null;
			if (state.pipSource != null && state.pipSource.get() == this) state.pipSource.attach(null);
			return state;
		}
		if (player == null || instance.currentHolder == null) return null;
		if (!pictureInPictureTransferred) VideoPositionMemory.save(player, finishedPlayback);
		LifecycleState state = new LifecycleState();
		state.file = sourceFile;
		state.item = instance.currentHolder.galleryItem;
		state.speed = playbackSpeed;
		state.muted = muted;
		state.playing = wasPlaying;
		state.finished = finishedPlayback;
		if (pictureInPictureTransferred) {
			state.pipSource = pictureInPictureSource;
			state.pipPlayer = new java.lang.ref.WeakReference<>(player);
			if (pictureInPictureSource != null) pictureInPictureSource.attach(null);
		} else {
			state.player = player;
			state.download = downloadSession;
			if (downloadSession != null) downloadSession.setListener(null);
			player.setListener(null);
			player.setVideoViewFrameCallback(null);
			state.handoff = playbackHandoff;
			playbackHandoff = null;
			if (state.handoff == null) {
				player.setPlaying(false);
				audioFocus.release();
			}
			player.releaseVideoViewForTransfer();
		}
		player = null;
		downloadSession = null;
		initialized = false;
		pictureInPictureTransferred = false;
		pictureInPictureSource = null;
		VideoDiagnostics.recordUi("gallery detach_player pip=" + (state.pipSource != null)
				+ " speed=" + state.speed + " playing=" + state.playing + " muted=" + state.muted);
		return state;
	}

	boolean restoreLifecycleState() {
		LifecycleState state = pendingLifecycleState;
		if (state == null || instance.currentHolder == null) return false;
		pendingLifecycleState = null;
		if (state.item != instance.currentHolder.galleryItem) {
			state.dispose();
			return false;
		}
		playbackSpeed = state.speed;
		muted = state.muted;
		wasPlaying = state.playing;
		finishedPlayback = state.finished;
		sourceFile = state.file;
		if (state.pipSource != null) {
			player = state.pipPlayer.get();
			if (!state.pipSource.active || player == null) {
				state.dispose();
				player = null;
				instance.galleryInstance.callback.closeGallery();
				return true;
			}
			pictureInPictureSource = state.pipSource;
			pictureInPictureSource.attach(this);
			pictureInPictureTransferred = true;
			initialized = true; // Decoder ready; the new surface is created only on PiP return.
		} else {
			player = state.player;
			downloadSession = state.download;
			playbackHandoff = state.handoff;
			state.handoff = null;
			if (playbackHandoff != null) {
				playbackHandoff.adopt(audioFocus);
				wasPlaying = playbackHandoff.isPlaying();
			}
			state.player = null;
			state.download = null;
			player.setListener(playerListener);
			if (downloadSession != null) downloadSession.setListener(downloadListener);
			if (downloadSession == null || downloadSession.isReady()) {
				initializePlayer();
			} else {
				instance.currentHolder.progressBar.setIndeterminate(true);
				instance.currentHolder.progressBar.setVisible(true, false);
			}
			updateDownloadState();
		}
		VideoDiagnostics.recordUi("gallery restore_player pip=" + pictureInPictureTransferred
				+ " speed=" + playbackSpeed + " playing=" + wasPlaying);
		return true;
	}
	private boolean playbackSpeedControl;
	private boolean pictureInPictureControl;
	private final View.OnLayoutChangeListener surfaceParentLayoutChangeListener;

	public VideoUnit(PagerInstance instance, AudioManager audioManager, TikTokModeCallback tikTokModeCallback,
			IntConsumer playbackSpeedHoldChanged) {
		this.playbackSpeedHoldChanged = playbackSpeedHoldChanged;
		this.instance = instance;
		this.audioManager = audioManager;
		this.tikTokModeCallback = tikTokModeCallback;
		nextVideoPreparation = new NextVideoPreparation(instance.galleryInstance.context);
		nextVideoPreparation.setOnReady(() -> {
			cachePreparedPageFrame();
			this.tikTokModeCallback.onPageFrameAvailable();
		});
		instance.mediaPreloader.setOnVideoCached(this::prepareNextVideo);
		surfaceParentLayoutChangeListener = this::onSurfaceParentLayoutChanged;
		if (audioManager != null) {
			int volume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
			if (volume > 0) {
				lastNonZeroSystemVolume = volume;
			}
		}
		localVolume = Preferences.getVideoLocalVolume();
		lastNonZeroLocalVolume = localVolume > 0 ? localVolume
				: Preferences.DEFAULT_VIDEO_LOCAL_VOLUME_LEVEL;
		if (Preferences.isVideoCustomPlaybackSpeed()) {
			playbackSpeed = normalizePlaybackSpeed(Preferences.getVideoCustomPlaybackSpeedValue());
		}
		if (Preferences.isRememberVideoPlaybackSpeed() && Preferences.isPersistVideoPlaybackSpeed()) {
			playbackSpeed = normalizePlaybackSpeed(Preferences.getSavedVideoPlaybackSpeed());
		}
		controlsView = new LinearLayout(instance.galleryInstance.context) {
			@Override
			public boolean dispatchTouchEvent(MotionEvent event) {
				if (ElementMotion.blocksInput(this)) return true;
				onControlsTouchEvent(event, true);
				boolean handled = false;
				try {
					handled = super.dispatchTouchEvent(event);
					return handled;
				} finally {
					if (!handled && event.getActionMasked() == MotionEvent.ACTION_DOWN && controlsTouchInProgress) {
						controlsTouchInProgress = false;
						updateControlsAutoHide();
					}
					onControlsTouchEvent(event, false);
				}
			}
		};
		controlsView.setOrientation(LinearLayout.VERTICAL);
		controlsView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> positionCenterButton());
		controlsView.setVisibility(View.GONE);
		audioFocus = AudioFocus.forVideo(instance.galleryInstance.context, change -> {
			if (player == null || pictureInPictureTransferred) return;
			switch (change) {
				case LOSS: {
					setPlaying(false, false);
					updatePlayState();
					break;
				}
				case LOSS_TRANSIENT: {
					boolean playing = player.isPlaying();
					setPlaying(false, false);
					if (playing) {
						pausedByTransientLossOfFocus = true;
					}
					updatePlayState();
					break;
				}
				case GAIN: {
					if (pausedByTransientLossOfFocus) {
						setPlaying(true, false);
					}
					updatePlayState();
					break;
				}
			}
		});
	}

	public void addViews(FrameLayout frameLayout) {
		frameLayout.addView(controlsView, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
				FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
		updateCenterPlayPauseButton(ResourceUtils.obtainDensity(frameLayout.getContext()));
		// A retained gallery may miss configuration updates while its PiP window is active.
		// Reconcile against the actual gallery viewport once it has been laid out again.
		frameLayout.addOnLayoutChangeListener((view, left, top, right, bottom,
				oldLeft, oldTop, oldRight, oldBottom) -> {
			if (!pictureInPictureTransferred && layoutConfiguration >= 0
					&& layoutConfiguration != getVideoControlsLayout()) {
				recreateVideoControls();
			}
		});
	}

	public void onResume() {
		preloadResumed = true;
		if (player == null && instance.currentHolder != null && pendingPictureInPictureRestore == null) {
			VideoPipActivity.restorePendingGalleryPlayer(this, instance.galleryInstance.pictureInPictureRestoreToken);
		}
		if (pendingPictureInPictureRestore != null) {
			pendingPictureInPictureRestore.holder.surfaceParent.invalidate();
		}
		startVideoPreload();
		prepareNextVideo();
		if (pictureInPictureTransferred) {
			return;
		}
		if (layoutConfiguration >= 0) {
			recreateVideoControls();
		}
		if (player != null && initialized) {
			finishPlaybackHandoff();
			setPlaying(wasPlaying, true);
			updatePlayState();
		} else {
			wasPlaying = true;
		}
	}

	public void onPause(boolean changingConfigurations) {
		endPlaybackSpeedHold();
		nextVideoPreparation.stop();
		pageFrames.onTransition(changingConfigurations ? VideoPageFrames.Transition.CONFIGURATION : VideoPageFrames.Transition.PAUSE);
		finishControlsMotion();
		preloadResumed = false;
		dismissPlaybackSpeedPopupMenu();
		cancelControlsAutoHide();
		controlsTouchInProgress = false;
		volumeGestureInProgress = false;
		cancelScrubbing();
		if (pendingPictureInPictureRestore != null) {
			VideoPipActivity.releasePendingGalleryTarget(this,
					pendingPictureInPictureRestore.token, changingConfigurations);
		}
		instance.mediaPreloader.stop();
		if (pictureInPictureTransferred) {
			return;
		}
		if (changingConfigurations && player != null && initialized && !finishedPlayback && !playbackLock.hasPendingResume()
				&& !com.mishiranu.dashchan.content.security.SecurityStore.locked(instance.galleryInstance.context)) {
			wasPlaying = player.isPlaying();
			if (playbackHandoff == null) playbackHandoff = new VideoPlaybackHandoff(
					instance.galleryInstance.context, player, audioFocus, "configuration");
			return;
		}
		stopPlaybackHandoff("gallery_paused");
		if (player != null && initialized) {
			long duration = player.getDuration();
			if (finishedPlayback || duration > 0L && player.getPosition() >= duration) {
				markPlaybackFinished();
				preserveFinishedPlaybackFrame();
			} else {
				wasPlaying = playbackLock.beforePause(player.isPlaying());
				setPlaying(false, true);
			}
		} else {
			wasPlaying = false;
			playbackLock.reset();
		}
	}

	public void onConfigurationChanged(Configuration newConfig) {
		if (newConfig.orientation != Configuration.ORIENTATION_UNDEFINED) {
			if (!pictureInPictureTransferred && layoutConfiguration != -1) {
				recreateVideoControls(ResourceUtils.isTabletOrLandscape(newConfig) ? 1 : 0);
			}
		}
	}

	public void onApplyWindowInsets(int left, int right, int bottom) {
		controlsView.setPadding(left, 0, right, bottom);
		if (centerPlayPauseButton != null && centerPlayPauseButton.getLayoutParams() instanceof FrameLayout.LayoutParams) {
			FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) centerPlayPauseButton.getLayoutParams();
			params.setMargins(left, 0, right, bottom);
			centerPlayPauseButton.setLayoutParams(params);
		}
	}

	public boolean isInitialized() {
		return initialized;
	}

	public boolean isAudioPresent() {
		return initialized && player != null && player.isAudioPresent();
	}

	public boolean isCreated() {
		return player != null;
	}

	View[] getGalleryMotionControls() {
		finishControlsMotion();
		return pictureInPictureTransferred ? new View[0] : new View[] {controlsView, centerPlayPauseButton};
	}
	private boolean predictiveBackActive;
	void beginPredictiveBack() {
		resetPanelGesture();
		finishControlsMotion();
		predictiveBackActive = true;
		cancelControlsAutoHide();
	}
	void endPredictiveBack() {
		if (!predictiveBackActive) return;
		predictiveBackActive = false;
		updateControlsAutoHide();
	}
	View getPredictiveVideoView(PagerInstance.ViewHolder holder) {
		// Read ownership only: never create/reattach the player's TextureView for a preview.
		View view = getOwnedVideoView(holder);
		return view != null && view.isAttachedToWindow() && view.isShown()
				&& holder.galleryItem != null
				&& holder.galleryItem.isVideo(Chan.get(instance.galleryInstance.chanName)) ? view : null;
	}
	void publishVideoThumbnail() {
		PagerInstance.ViewHolder holder = instance.currentHolder;
		if (!Preferences.isUpdateVideoThumbnails() || videoThumbnailPublished || !initialized || !firstFrameReady
				|| holder == null || holder.galleryItem == null || getOwnedVideoView(holder) == null) return;
		Chan chan = Chan.get(instance.galleryInstance.chanName);
		if (!holder.galleryItem.isVideo(chan)) return;
		Uri uri = holder.galleryItem.getFileUri(chan);
		if (uri == null) return;
		VideoPlayer owner = player;
		if (owner.isSeekPending()) return;
		videoThumbnailPublished = true;
		VideoThumbnailPreview.publish(instance.galleryInstance.context, uri.toString(),
				owner.getPosition(),
				() -> owner == player && getOwnedVideoView(holder) != null
						? owner.getCommittedPageFrame(VideoThumbnailPreview.MAX_EDGE) : null);
	}

	public void interrupt(boolean force) {
		interrupt(force, force ? VideoPageFrames.Transition.CLOSE : null);
	}
	void interrupt(boolean force, VideoPageFrames.Transition transition) {
		endPlaybackSpeedHold();
		playbackLock.reset();
		if (force) controlsBinding.clear();
		startupFrameIdentity = null;
		if (transition != null) pageFrames.onTransition(transition);
		PagerInstance.ViewHolder selected = instance.currentHolder;
		if (force || !preloadResumed || pictureInPictureTransferred) nextVideoPreparation.stop();
		else nextVideoPreparation.retainFor(selected != null && selected.galleryItem != null
				? selected.galleryItem.getFileUri(Chan.get(instance.galleryInstance.chanName)) : null);
		clearStartupPreview();
		finishControlsMotion();
		cancelControlsAutoHide();
		controlsTouchInProgress = false;
		volumeGestureInProgress = false;
		cancelScrubbing();
		if (!pictureInPictureTransferred) VideoPositionMemory.save(player, finishedPlayback);
		cancelPendingPictureInPictureRestore("target_interrupted");
		stopPlaybackHandoff("gallery_interrupted");
		hidePictureInPictureReturnPreview();
		instance.mediaPreloader.stop();
		dismissPlaybackSpeedPopupMenu();
		if (force && pendingLifecycleState != null) {
			pendingLifecycleState.dispose();
			pendingLifecycleState = null;
		}
		if (seekBar != null) {
			seekBar.removeCallbacks(progressRunnable);
			seekBar.removeCallbacks(scrubPreviewRunnable);
		}
		if (pictureInPictureTransferred && !force) {
			// PagerUnit may be rebound while its dialog is hidden behind VideoPipActivity. The native player
			// and this VideoUnit are still the two endpoints of the active transfer, so a soft interrupt must
			// preserve the complete return target. PagerUnit also suppresses the competing media reload.
			return;
		}
		if (downloadSession != null) {
			downloadSession.cancel();
			downloadSession = null;
		}
		if (initialized && !pictureInPictureTransferred) {
			audioFocus.release();
			initialized = false;
		}
		updateMediaControlReadiness(false);
		invalidateControlsVisibility();
		if (player != null && !pictureInPictureTransferred) {
			VideoPlayer workPlayer = player;
			player = null;
			workPlayer.setPlaying(false);
			workPlayer.releaseVideoViewAndDestroyAsync();
			instance.currentHolder.progressBar.setVisible(false, false);
		}
		if (pictureInPictureTransferred) {
			if (pictureInPictureSource != null) pictureInPictureSource.attach(null);
			pictureInPictureSource = null;
			pictureInPictureTransferred = false;
			player = null;
			initialized = false;
		}
		sourceFile = null;
		if (backgroundDrawable != null) {
			backgroundDrawable.recycle();
			backgroundDrawable = null;
		}
		interruptHolder(instance.leftHolder);
		interruptHolder(instance.currentHolder);
		interruptHolder(instance.rightHolder);
	}

	private void interruptHolder(PagerInstance.ViewHolder holder) {
		if (holder != null) {
			holder.surfaceParent.removeOnLayoutChangeListener(surfaceParentLayoutChangeListener);
			for (int i = 0; i < holder.surfaceParent.getChildCount(); i++) {
				resetVideoTransform(holder.surfaceParent.getChildAt(i));
			}
			holder.surfaceParent.removeAllViews();
		}
	}

	private void onSurfaceParentLayoutChanged(View view, int left, int top, int right, int bottom,
			int oldLeft, int oldTop, int oldRight, int oldBottom) {
		if (right - left == oldRight - oldLeft && bottom - top == oldBottom - oldTop) {
			return;
		}
		PagerInstance.ViewHolder holder = instance.currentHolder;
		if (holder == null || holder.surfaceParent != view) {
			return;
		}
		View videoView = getOwnedVideoView(holder);
		if (videoView == null) {
			return;
		}
		resetVideoTransform(videoView);
		if (Preferences.isVideoZoomGesturesEnabled() && !tikTokModeCallback.isEnabled()) {
			captureAndApplyVideoTransform(holder, videoView);
		}
	}

	private void attachSurfaceParentLayoutListener(PagerInstance.ViewHolder holder) {
		holder.surfaceParent.removeOnLayoutChangeListener(surfaceParentLayoutChangeListener);
		holder.surfaceParent.addOnLayoutChangeListener(surfaceParentLayoutChangeListener);
	}

	// The player survives a PiP transfer, but its current view then belongs to another window.
	// Gallery callbacks (including queued ones) must never obtain/create and mutate that view.
	private View getOwnedVideoView(PagerInstance.ViewHolder holder) {
		if (!initialized || pictureInPictureTransferred || player == null || holder == null
				|| holder != instance.currentHolder || holder.surfaceParent.getChildCount() != 1) {
			return null;
		}
		View view = holder.surfaceParent.getChildAt(0);
		return view.getParent() == holder.surfaceParent && player.isVideoView(view) ? view : null;
	}

	private static void resetVideoTransform(View videoView) {
		videoView.setPivotX(0f);
		videoView.setPivotY(0f);
		videoView.setScaleX(1f);
		videoView.setScaleY(1f);
		videoView.setTranslationX(0f);
		videoView.setTranslationY(0f);
	}

	public void applyVideoTransform(com.mishiranu.dashchan.widget.PhotoView photoView,
			float left, float top, float right, float bottom) {
		PagerInstance.ViewHolder holder = instance.currentHolder;
		if (!Preferences.isVideoZoomGesturesEnabled() || tikTokModeCallback.isEnabled()
				|| holder == null || holder.photoView != photoView) {
			return;
		}
		View videoView = getOwnedVideoView(holder);
		if (videoView == null) {
			return;
		}
		videoTransformRect.set(left, top, right, bottom);
		applyVideoTransform(videoView);
	}

	private void applyVideoTransform(View videoView) {
		if (videoView == null || videoView != getOwnedVideoView(instance.currentHolder)
				|| videoView.getWidth() <= 0 || videoView.getHeight() <= 0 || videoTransformRect.isEmpty()) {
			return;
		}
		videoView.setPivotX(0f);
		videoView.setPivotY(0f);
		videoView.setScaleX(videoTransformRect.width() / videoView.getWidth());
		videoView.setScaleY(videoTransformRect.height() / videoView.getHeight());
		videoView.setTranslationX(videoTransformRect.left - videoView.getLeft());
		videoView.setTranslationY(videoTransformRect.top - videoView.getTop());
	}

	private void captureAndApplyVideoTransform(PagerInstance.ViewHolder holder, View videoView) {
		if (videoView != null && videoView == getOwnedVideoView(holder) && holder.photoView != null
				&& Preferences.isVideoZoomGesturesEnabled() && !tikTokModeCallback.isEnabled()
				&& holder.photoView.getImageDisplayRect(videoTransformRect) != null) {
			applyVideoTransform(videoView);
		}
	}

	public void forcePause() {
		nextVideoPreparation.stop();
		wasPlaying = false;
		if (initialized) {
			setPlaying(false, true);
		}
	}

	private void startVideoPreload() {
		if (preloadResumed && !pictureInPictureTransferred && player != null && sourceFile != null
				&& sourceFile.isFile() && instance.currentHolder != null
				&& (downloadSession == null || downloadSession.isComplete())) {
			instance.mediaPreloader.start(instance.currentHolder.galleryItem);
		}
	}

	/** Preparation is local only; MediaPreloader still owns all optional network traffic. */
	void prepareNextVideo() {
		PagerInstance.ViewHolder holder = instance.currentHolder;
		if (!preloadResumed || pictureInPictureTransferred || holder == null || holder.galleryItem == null
				|| instance.galleryInstance.callback.isGalleryMode() || !Preferences.isUseVideoPlayer()) {
			nextVideoPreparation.stop(); return;
		}
		updatePageFrameWindow();
		Chan chan = Chan.get(instance.galleryInstance.chanName);
		if (holder.galleryItem.isVideo(chan) && (!initialized || !firstFrameReady)
				|| holder.galleryItem.isImage(chan) && holder.loadState != PagerInstance.LoadState.COMPLETE) return;
		GalleryItem next = tikTokModeCallback.getNextItem();
		if (next == null || !next.isOpenableVideo(chan)) { nextVideoPreparation.stop(); return; }
		Uri uri = next.getFileUri(chan);
		File file = uri != null ? CacheManager.getInstance().getMediaFile(uri, false) : null;
		nextVideoPreparation.request(uri, file);
	}

	boolean isNextVideoPrepared(GalleryItem item) {
		return item != null && nextVideoPreparation.isReady(item.getFileUri(Chan.get(instance.galleryInstance.chanName)));
	}

	private void cachePreparedPageFrame() {
		VideoPreparationIdentity identity = nextVideoPreparation.readyIdentity();
		if (identity == null || !pageFrames.retains(identity.resource) || pageFrames.get(identity) != null) return;
		VideoPageFrame frame = nextVideoPreparation.copyReadyFrame();
		if (frame != null) {
			pageFrames.put(identity, frame);
			VideoDiagnostics.recordUi("gallery page_frame phase=published source=prepared");
		}
	}

	VideoPageFrame findPageFrame(GalleryItem item) {
		if (item == null || !Preferences.isUseVideoPlayer() || !nextVideoPreparation.allowsPageFrames()) {
			VideoDiagnostics.recordImageCache("page_frame", "miss", null, null,
					"owner=" + System.identityHashCode(this) + " reason=" + (item == null ? "no_item"
							: !Preferences.isUseVideoPlayer() ? "player_disabled" : "low_ram_policy"));
			return null;
		}
		updatePageFrameWindow();
		Chan chan = Chan.get(instance.galleryInstance.chanName);
		if (!item.isOpenableVideo(chan)) return null;
		Uri uri = item.getFileUri(chan);
		File file = uri != null ? CacheManager.getInstance().getMediaFile(uri, false) : null;
		if (uri == null || file == null || !file.isFile()) {
			VideoDiagnostics.recordImageCache("page_frame", "miss", uri != null ? uri.toString() : null, null,
					"owner=" + System.identityHashCode(this) + " reason=local_file_unavailable");
			return null;
		}
		cachePreparedPageFrame();
		return pageFrames.get(NextVideoPreparation.identity(uri, file));
	}

	/** Frame retention follows the same video-slot count as file preloading; no extra workers. */
	private void updatePageFrameWindow() {
		PagerInstance.ViewHolder holder = instance.currentHolder;
		if (holder == null || holder.galleryItem == null) return;
		GalleryInstance gallery = instance.galleryInstance;
		Chan chan = Chan.get(gallery.chanName);
		GalleryItem selected = holder.galleryItem;
		Uri currentUri = selected.getFileUri(chan);
		ArrayList<String> following = new ArrayList<>();
		int remaining = Preferences.isVideoPreload() && Preferences.isUseVideoPlayer()
				? Preferences.getVideoPreloadCount() : 0;
		int index = gallery.galleryItems.indexOf(selected);
		if (index >= 0) for (int i = index + 1; i < gallery.galleryItems.size() && remaining > 0; i++) {
			GalleryItem item = gallery.galleryItems.get(i);
			if (!item.isVideo(chan)) continue;
			remaining--; // Duplicate/unsupported entries consume the same slots as MediaPreloader.
			if (!item.isOpenableVideo(chan)) continue;
			Uri uri = item.getFileUri(chan);
			if (uri != null) following.add(uri.toString());
		}
		pageFrames.setWindow(currentUri != null ? currentUri.toString() : null, following);
	}

	void invalidatePageFrame(GalleryItem item) {
		if (item == null) return;
		Uri uri = item.getFileUri(Chan.get(instance.galleryInstance.chanName));
		if (uri != null) pageFrames.remove(uri.toString());
		nextVideoPreparation.stop();
	}

	public void applyVideo(Uri uri, File file, boolean reload) {
		playbackLock.reset();
		if (reload && uri != null) VideoThumbnailPreview.invalidate(uri.toString());
		instance.mediaPreloader.stop();
		updatePageFrameWindow();
		startupFrameIdentity = !reload && file.isFile() ? NextVideoPreparation.identity(uri, file) : null;
		sourceFile = file;
		wasPlaying = true;
		finishedPlayback = false;
		hideSurfaceOnInit = false;
		if (!reload && Preferences.isVideoStartMuted()) {
			muted = true;
		}
		VideoDiagnostics.recordUi("gallery video_open tiktok=" + tikTokModeCallback.isEnabled()
				+ " muted=" + muted + " start_muted=" + Preferences.isVideoStartMuted()
				+ " local_volume=" + localVolume + " reload=" + reload);
		if (!Preferences.isVideoPlaybackSpeedControl()) {
			playbackSpeed = 1000;
		} else if (!reload && !Preferences.isRememberVideoPlaybackSpeed()) {
			playbackSpeed = Preferences.isVideoCustomPlaybackSpeed()
					? normalizePlaybackSpeed(Preferences.getVideoCustomPlaybackSpeedValue()) : 1000;
		}
		dismissPlaybackSpeedPopupMenu();
		boolean seekAnyFrame = Preferences.isVideoSeekAnyFrame();
		VideoPlayer.PreparedPlayback prepared = nextVideoPreparation.take(uri, file, reload);
		VideoPlayer player = prepared != null ? prepared.takePlayer(playerListener) : null;
		Bitmap preparedFrame = player != null ? prepared.takeFrame() : null;
		if (prepared != null) {
			if (player != null) prepared.close(); // Empty owner after transfer; no native destruction here.
			else NextVideoPreparation.dispose(prepared);
		}
		boolean loadedFromFile = player != null;
		boolean local = uri != null && "file".equals(uri.getScheme());
		if (player == null) player = new VideoPlayer(playerListener, seekAnyFrame);
		if (!loadedFromFile && (!reload || local) && file.exists()) {
			try {
				player.init(file, null);
				loadedFromFile = true;
			} catch (IOException e) {
				// Also close failures before native init (for example, opening the file).
				player.close();
				// Create a new one and try to download a new video file.
				player = new VideoPlayer(playerListener, seekAnyFrame);
			}
		}
		this.player = player;
		if (CacheManager.getInstance().isOwnedMedia(file)) CacheManager.getInstance().retainMedia(player, file);
		if (loadedFromFile) {
			initializePlayer(preparedFrame);
			startVideoPreload();
			seekBar.setSecondaryProgress(seekBar.getMax());
			if (instance.currentHolder.mediaSummary.updateSize(file.length())) {
				instance.galleryInstance.callback.updateTitle();
			}
			instance.currentHolder.loadState = PagerInstance.LoadState.COMPLETE;
			updateSaveButton();
			updatePictureInPictureButton();
			instance.galleryInstance.callback.invalidateOptionsMenu();
		} else if (local) {
			player.close(); this.player = null;
			instance.callback.showError(instance.currentHolder,
					instance.galleryInstance.context.getString(R.string.cache_browser_file_unavailable));
		} else {
			instance.currentHolder.progressBar.setIndeterminate(true);
			instance.currentHolder.progressBar.setVisible(true, false);
			downloadSession = new VideoDownloadSession(player, instance.galleryInstance.chanName, uri, file);
			downloadSession.start(downloadListener);
		}
	}

	boolean adoptPictureInPicturePlayer(VideoPlayer player, File sourceFile, long position,
			int playbackSpeed, boolean muted, boolean playing, VideoDownloadSession session, Bitmap previewFrame) {
		return adoptPictureInPicturePlayer(player, sourceFile, position, playbackSpeed, muted, playing,
				session, previewFrame, null);
	}

	boolean adoptPictureInPicturePlayer(VideoPlayer player, File sourceFile, long position,
			int playbackSpeed, boolean muted, boolean playing, VideoDownloadSession session, Bitmap previewFrame,
			VideoPlaybackHandoff handoff) {
		PagerInstance.ViewHolder holder = instance.currentHolder;
		if (this.player != null || holder == null || sourceFile == null) {
			return false;
		}
		dismissPlaybackSpeedPopupMenu();
		if (downloadSession != null) {
			downloadSession.cancel();
		}
		downloadSession = session;
		if (session != null) session.setListener(downloadListener);
		this.player = player;
		playbackHandoff = handoff;
		if (handoff != null) {
			handoff.adopt(audioFocus);
			playing = handoff.isPlaying();
		}
		this.sourceFile = sourceFile;
		this.playbackSpeed = normalizePlaybackSpeed(playbackSpeed);
		this.muted = muted;
		wasPlaying = playing;
		finishedPlayback = false;
		hideSurfaceOnInit = false;
		pictureInPictureTransferred = false;
		player.releaseVideoViewForTransfer();
		player.setListener(playerListener);
		initializePlayer();
		showPictureInPictureReturnPreview(player, previewFrame);
		seekBar.setProgress((int) Math.min(position, Integer.MAX_VALUE));
		updateDownloadState();
		instance.galleryInstance.callback.invalidateOptionsMenu();
		return true;
	}

	private boolean setPlaying(boolean playing, boolean resetFocus) {
		// Cover every native resume path (lifecycle, initialization and focus return),
		// before acquiring audio focus or asking the decoder to start.
		boolean requestedPlayback = playing;
		playing = playbackLock.request(playing, playing
				&& com.mishiranu.dashchan.content.security.SecurityStore.locked(instance.galleryInstance.context));
		if (!playing) endPlaybackSpeedHold();
		if (requestedPlayback && !playing) resetFocus = true;
		// EOF may already have stopped the decoder. Focus still needs explicit release,
		// even when the requested playback state equals the decoder's current state.
		if (resetFocus) {
			if (playing && player.isAudioPresent() && !muted) {
				if (!audioFocus.acquire()) {
					return false;
				}
			} else {
				audioFocus.release();
			}
			pausedByTransientLossOfFocus = false;
		}
		if (player.isPlaying() != playing) {
			player.setPlaying(playing);
			pausedByTransientLossOfFocus = false;
		}
		if (resetFocus && !playing) VideoPositionMemory.save(player, finishedPlayback);
		updateControlsAutoHide();
		return true;
	}

	private void clearStartupPreview() {
		if (startupPreview != null) {
			startupPreview.close();
			startupPreview = null;
		}
		if (preparedStartupFrame != null) { preparedStartupFrame.recycle(); preparedStartupFrame = null; }
	}

	private void initializePlayer() {
		initializePlayer(null);
	}

	private void initializePlayer(Bitmap preparedFrame) {
		CrashReports.record(CrashReports.Event.VIDEO_START);
		Object motionOwner = instance.currentHolder.photoView.getTag(com.mishiranu.dashchan.R.id.gallery_motion_owner);
		boolean animateEntrance = !(motionOwner instanceof com.mishiranu.dashchan.widget.PhotoView.GalleryVideoReplacementOwner)
				&& !predictiveBackActive && !controlsBinding.retainsControls();
		bindingMediaControls = true;
		try {
			initializePlayerControls(preparedFrame, animateEntrance);
		} finally {
			bindingMediaControls = false;
			controlsBinding.complete();
		}
	}

	private void initializePlayerControls(Bitmap preparedFrame, boolean animateEntrance) {
		clearStartupPreview();
		preparedStartupFrame = preparedFrame;
		firstFrameReady = false;
		videoThumbnailPublished = false;
		PagerInstance.ViewHolder holder = instance.currentHolder;
		holder.progressBar.setVisible(false, false);
		Object motionOwner = holder.photoView.getTag(com.mishiranu.dashchan.R.id.gallery_motion_owner);
		com.mishiranu.dashchan.widget.PhotoView.GalleryVideoReplacementOwner presentation =
				motionOwner instanceof com.mishiranu.dashchan.widget.PhotoView.GalleryVideoReplacementOwner
						? (com.mishiranu.dashchan.widget.PhotoView.GalleryVideoReplacementOwner) motionOwner : null;
		Point dimensions = player.getDimensions();
		if (holder.mediaSummary.updateDimensions(dimensions.x, dimensions.y)) {
			instance.galleryInstance.callback.updateTitle();
		}
		backgroundDrawable = new BackgroundDrawable();
		backgroundDrawable.width = dimensions.x;
		backgroundDrawable.height = dimensions.y;
		// Thumbnail drawables borrow ImageLoader's bitmap (allowRecycle=false). Keep that
		// existing preview over the empty texture until its first frame, not a timed delay.
		SimpleBitmapDrawable startupThumbnail = preparedFrame != null
				? new SimpleBitmapDrawable(preparedFrame, dimensions.x, dimensions.y, false)
				: holder.photoViewThumbnail ? holder.simpleBitmapDrawable : null;
		boolean pageFrameAvailable = holder.videoPageFrame != null;
		VideoStartupPreview.Geometry startupGeometry = preparedFrame == null && startupThumbnail != null
				? VideoStartupPreview.captureGeometry(holder.photoView, holder.surfaceParent,
						presentation != null ? presentation.getPhotoAlphaForHandoff() : holder.photoView.getAlpha()) : null;
		if (VideoDiagnostics.isExtendedRecording()) {
			VideoDiagnostics.recordUi("gallery startup_handoff schema=1 phase=before_photo_clear holder="
					+ System.identityHashCode(holder) + " parent=" + System.identityHashCode(holder.surfaceParent)
					+ " thumbnail_flag=" + holder.photoViewThumbnail + " thumbnail_available=" + (startupThumbnail != null)
					+ " prepared_frame=" + (preparedFrame != null)
					+ " page_frame=" + pageFrameAvailable
					+ " hide_surface=" + hideSurfaceOnInit + " dimensions=" + dimensions.x + "x" + dimensions.y);
			VideoDiagnostics.recordViewGeometry("startup_before_photo_clear", holder.photoView);
		}
		boolean zoomGestures = Preferences.isVideoZoomGesturesEnabled();
		boolean preserved = presentation != null && holder.photoView.replaceGalleryOpeningImage(holder.galleryItem,
				backgroundDrawable, false, !zoomGestures, false, zoomGestures ? 10f : 0f);
		if (preserved) {
			if (holder.simpleBitmapDrawable != null) holder.simpleBitmapDrawable.recycle();
			holder.simpleBitmapDrawable = null; holder.jpegData = null;
			holder.videoPageFrame = null; holder.photoViewThumbnail = false;
		} else {
			holder.recyclePhotoView();
			holder.photoView.setImage(backgroundDrawable, false, !zoomGestures, false, zoomGestures ? 10f : 0f);
		}
		View videoView = player.getVideoView(instance.galleryInstance.context);
		resetVideoTransform(videoView);
		holder.surfaceParent.setClickable(false);
		holder.surfaceParent.setFocusable(false);
		attachSurfaceParentLayoutListener(holder);
		holder.surfaceParent.addView(videoView, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
				FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER));
		if (VideoDiagnostics.isExtendedRecording()) {
			VideoDiagnostics.recordUi("gallery startup_handoff schema=1 phase=texture_attached holder="
					+ System.identityHashCode(holder) + " texture=" + System.identityHashCode(videoView)
					+ " parent=" + System.identityHashCode(holder.surfaceParent)
					+ " preview_available=" + (startupThumbnail != null)
					+ " prepared_frame=" + (preparedFrame != null)
					+ " page_frame=" + pageFrameAvailable
					+ " preload_resumed=" + preloadResumed + " retained_handoff=" + (playbackHandoff != null));
		}
		VideoThumbnailPreview.OpeningFrame openingFrame = null;
		if (preparedFrame == null && !pageFrameAvailable && startupFrameIdentity != null) {
			openingFrame = VideoThumbnailPreview.acquireOpeningFrame(startupFrameIdentity.resource);
			if (openingFrame != null) {
				long requested = VideoPreparationIdentity.startPosition(startupFrameIdentity.requestedPosition,
						player.getDuration());
				startupThumbnail = new SimpleBitmapDrawable(openingFrame.bitmap, dimensions.x, dimensions.y, false);
				VideoDiagnostics.recordUi("gallery startup_preview_source source=last_viewed_frame"
						+ " captured_position_ms=" + openingFrame.positionMs + " resume_position_ms=" + requested);
			}
		}
		if (startupThumbnail != null) {
			VideoPlayer owner = player;
			startupPreview = new VideoStartupPreview(holder.surfaceParent, videoView, owner, startupThumbnail, startupGeometry,
					dimensions.x, dimensions.y, openingFrame,
					instance.galleryInstance.callback.getWindow(),
					() -> player == owner && instance.currentHolder == holder && !pictureInPictureTransferred,
					() -> onFirstVideoFrame(owner, holder));
		} else {
			VideoPlayer owner = player;
			player.setVideoViewFrameCallback(() -> onFirstVideoFrame(owner, holder));
		}
		applyPlayerVolume(player);
		muteSupported = !player.isAudioPresent() || player.setMuted(muted);
		if (!muteSupported) {
			muted = false;
		}
		VideoPositionMemory.restoreOnce(player, sourceFile, preparedFrame != null);
		// The single persisted bookmark now belongs to this video. A previous page's
		// start frame may become valid again even though no new frame was published.
		tikTokModeCallback.onPageFrameAvailable();
		VideoDiagnostics.recordUi("gallery page_frame phase=refresh reason=bookmark_owner_changed");
		recreateVideoControls();
		playPauseButton.setEnabled(true);
		seekBar.setEnabled(true);
		initialized = true;
		CrashReports.record(CrashReports.Event.VIDEO_READY);
		updateMediaControlReadiness(true);
		if (zoomGestures && !tikTokModeCallback.isEnabled()) {
			videoView.post(() -> captureAndApplyVideoTransform(holder, videoView));
		}
		setPlaybackSpeed(playbackSpeed);
		pausedByTransientLossOfFocus = false;
		if (hideSurfaceOnInit) {
			showHideVideoView(false);
		}
		invalidateControlsVisibility(animateEntrance);
		if (playbackHandoff != null) wasPlaying = playbackHandoff.isPlaying();
		setPlaying((preloadResumed || playbackHandoff != null && playbackHandoff.isPlaying()) && wasPlaying, true);
		if (preloadResumed) finishPlaybackHandoff();
		updatePlayState();
		if (preserved) {
			presentation.attachVideoSurface(holder.surfaceParent, getGalleryMotionControls(),
					() -> getOwnedVideoView(holder) == videoView);
		}
		if (VideoDiagnostics.isExtendedRecording()) {
			VideoDiagnostics.recordUi("gallery startup_handoff schema=1 phase=presentation_promoted preserved=" + preserved
					+ " owner=" + (motionOwner != null ? motionOwner.getClass().getSimpleName() : "none"));
		}
	}

	private void onFirstVideoFrame(VideoPlayer owner, PagerInstance.ViewHolder holder) {
		if (player != owner || instance.currentHolder != holder || pictureInPictureTransferred) return;
		firstFrameReady = true;
		updatePageFrameWindow();
		if (preloadResumed && startupFrameIdentity != null && nextVideoPreparation.allowsPageFrames()
				&& pageFrames.get(startupFrameIdentity) == null) {
			Bitmap frame = owner.getCommittedPageFrame(640);
			if (frame != null) {
				Point size = owner.getDimensions();
				pageFrames.put(startupFrameIdentity, new VideoPageFrame(frame, size.x, size.y));
				VideoDiagnostics.recordUi("gallery page_frame phase=published source=committed");
			}
		}
		startupFrameIdentity = null;
		// Rebind both neighbours also when the current start frame already existed.
		// Reverse navigation must not depend on another successful forward preparation.
		tikTokModeCallback.onPageFrameAvailable();
		prepareNextVideo();
	}

	private void finishPlaybackHandoff() {
		if (playbackHandoff != null) {
			wasPlaying = playbackHandoff.isPlaying();
			playbackHandoff.finish();
			playbackHandoff = null;
		}
	}

	private void stopPlaybackHandoff(String reason) {
		if (playbackHandoff != null) {
			playbackHandoff.stop(reason);
			playbackHandoff = null;
		}
	}

	private int getVideoControlsLayout() {
		if (controlsView.getParent() instanceof View) {
			View viewport = (View) controlsView.getParent();
			int width = viewport.getWidth();
			int height = viewport.getHeight();
			if (width > 0 && height > 0) {
				float density = ResourceUtils.obtainDensity(viewport.getContext());
				return width > height || Math.min(width, height) / density >= 600f ? 1 : 0;
			}
		}
		return ResourceUtils.isTabletOrLandscape(instance.galleryInstance.callback.getWindow()
				.getContext().getResources().getConfiguration()) ? 1 : 0;
	}

	private void recreateVideoControls() {
		recreateVideoControls(getVideoControlsLayout());
	}

	private void recreateVideoControls(int targetLayoutConfiguration) {
		Context context = instance.galleryInstance.context;
		float density = ResourceUtils.obtainDensity(context);
		boolean wide = Preferences.getVideoPanelStyle() == VideoPanelStyle.WIDE;
		boolean modern = wide || Preferences.isNewVideoPlayerEnabled();
		PlayerButtonsLayout buttonsLayout = modern ? Preferences.getVideoButtonsLayout() : null;
		String buttonsSpec = modern ? buttonsLayout.encode() : null;
		boolean speedControl = Preferences.isVideoPlaybackSpeedControl();
		if (modern) speedControl = buttonsLayout.isShown(PlayerButtonsLayout.Button.SPEED, speedControl);
		boolean pictureInPictureControl = Preferences.isVideoPictureInPicture() && context.getPackageManager()
				.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
		boolean rightHandControls = Preferences.isVideoRightHandControls();
		if (targetLayoutConfiguration != layoutConfiguration || speedControl != playbackSpeedControl
				|| pictureInPictureControl != this.pictureInPictureControl
				|| rightHandControls != this.rightHandControls || modern != modernControls || wide != (widePanel != null)
				|| !java.util.Objects.equals(buttonsSpec, buttonsLayoutSpec)) {
			boolean firstTimeLayout = layoutConfiguration < 0;
			layoutConfiguration = targetLayoutConfiguration;
			playbackSpeedControl = speedControl;
			this.pictureInPictureControl = pictureInPictureControl;
			this.rightHandControls = rightHandControls;
			modernControls = modern;
			buttonsLayoutSpec = buttonsSpec;
			controlsTouchInProgress = false;
			dismissPlaybackSpeedPopupMenu();
			cancelControlsAutoHide();

			finishControlsMotion();
			controlsView.removeAllViews();
			if (seekBar != null) {
				seekBar.removeCallbacks(progressRunnable);
				seekBar.removeCallbacks(scrubPreviewRunnable);
			}
			cancelScrubbing();
			widePanel = null;
			controlsView.setMotionEventSplittingEnabled(!wide);
			playbackSpeedButton = null;
			muteButton = null;
			saveButton = null;
			pictureInPictureButton = null;
			tikTokModeButton = null;
			fullscreenButton = null;

			if (wide) {
				configurationView = null;
			} else if (modern) {
				configurationView = new LinearLayout(context);
				configurationView.setOrientation(LinearLayout.HORIZONTAL);
				configurationView.setGravity(Gravity.CENTER_VERTICAL);
				configurationView.setPadding((int) (8f * density), (int) (4f * density),
						(int) (8f * density), (int) (4f * density));
				configurationView.setBackground(PlayerControlsStyle.panel(density, 16));
				configurationView.setClickable(true);
				LinearLayout.LayoutParams configurationParams = new LinearLayout.LayoutParams(
						LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
				configurationParams.gravity = Gravity.LEFT;
				configurationParams.setMargins((int) (8f * density), 0, (int) (8f * density),
						(int) (4f * density));
				controlsView.addView(configurationView, configurationParams);

			} else {
				configurationView = new LinearLayout(context);
				configurationView.setOrientation(LinearLayout.HORIZONTAL);
				configurationView.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
				configurationView.setPadding((int) (8f * density), 0, (int) (8f * density), 0);
				controlsView.addView(configurationView, LinearLayout.LayoutParams.MATCH_PARENT,
						LinearLayout.LayoutParams.WRAP_CONTENT);

			}

			CharSequence oldTimeText = timeTextView != null ? timeTextView.getText() : null;
			timeTextView = new TextView(context, null, android.R.attr.textAppearanceListItem);
			styleTimeText(timeTextView, modern);
			if (oldTimeText != null) timeTextView.setText(oldTimeText);
			totalTimeTextView = new TextView(context, null, android.R.attr.textAppearanceListItem);
			styleTimeText(totalTimeTextView, modern);
			LinearLayout timeGroup = null;
			if (modern) {
				TextView timeSeparator = new TextView(context);
				PlayerControlsStyle.text(timeSeparator, 11);
				timeSeparator.setText(" / ");
				timeGroup = new LinearLayout(context);
				timeGroup.setGravity(Gravity.CENTER_VERTICAL);
				timeGroup.setPadding((int) (4f * density), 0, (int) (4f * density), 0);
				timeGroup.addView(timeTextView);
				timeGroup.addView(timeSeparator);
				timeGroup.addView(totalTimeTextView);

			}

			int oldMaximum = seekBar != null ? seekBar.getMax() : 100;
			int oldProgress = seekBar != null ? seekBar.getProgress() : 0;
			int oldSecondaryProgress = seekBar != null ? seekBar.getSecondaryProgress() : 0;
			boolean seekingEnabled = seekBar == null || seekBar.isEnabled();
			boolean playbackEnabled = playPauseButton == null || playPauseButton.isEnabled();
			seekBar = new SeekBar(context);
			seekBar.setMax(oldMaximum);
			seekBar.setProgress(oldProgress);
			seekBar.setSecondaryProgress(oldSecondaryProgress);
			seekBar.setEnabled(seekingEnabled);
			seekBar.setOnSeekBarChangeListener(seekBarListener);
			if (modern) PlayerControlsStyle.slider(seekBar, density, wide);
			if (wide) seekBar.setContentDescription(context.getString(R.string.video_panel_seek));
			seekBar.setOnTouchListener((view, event) -> {
				if (view == seekBar && event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
					cancelScrubbing(true);
					seekBar.removeCallbacks(progressRunnable);
					if (initialized && player != null && !pictureInPictureTransferred) {
						seekBar.post(progressRunnable);
					}
				}
				return false;
			});

			playPauseButton = new ImageButton(context, null, android.R.attr.borderlessButtonStyle);
			playPauseButton.setScaleType(modern ? ImageButton.ScaleType.FIT_CENTER : ImageButton.ScaleType.CENTER);
			playPauseButton.setOnClickListener(playPauseClickListener);
			playPauseButton.setEnabled(playbackEnabled);
			if (modern) {
				PlayerControlsStyle.button(playPauseButton, density, false);
				PlayerControlsStyle.playbackReadiness(playPauseButton, retainPlaybackButtonAppearance);
			}

			if (playbackSpeedControl) {
				playbackSpeedButton = new TextView(context, null, android.R.attr.textAppearanceListItem);
				styleTimeText(playbackSpeedButton, modern);
				playbackSpeedButton.setGravity(Gravity.CENTER);
				if (modern) playbackSpeedButton.setMinimumWidth((int) (32f * density));
				playbackSpeedButton.setContentDescription(context.getString(R.string.playback_speed));
				int speedPadding = (int) ((modern ? 4f : 8f) * density);
				playbackSpeedButton.setPadding(speedPadding, 0, speedPadding, 0);
				ViewUtils.setSelectableItemBackground(playbackSpeedButton);
				playbackSpeedButton.setOnClickListener(playbackSpeedClickListener);
				updatePlaybackSpeedButton();
			}
			muteButton = new ImageButton(context, null, android.R.attr.borderlessButtonStyle);
			muteButton.setScaleType(modern ? ImageButton.ScaleType.FIT_CENTER : ImageButton.ScaleType.CENTER);
			muteButton.setOnClickListener(muteClickListener);
			if (modern) PlayerControlsStyle.button(muteButton, density, false);
			if (pictureInPictureControl) {
				pictureInPictureButton = new ImageButton(context, null, android.R.attr.borderlessButtonStyle);
				pictureInPictureButton.setScaleType(modern ? ImageButton.ScaleType.FIT_CENTER : ImageButton.ScaleType.CENTER);
				pictureInPictureButton.setImageResource(R.drawable.ic_picture_in_picture);
				pictureInPictureButton.setContentDescription(context.getString(R.string.enter_picture_in_picture));
				pictureInPictureButton.setOnClickListener(pictureInPictureClickListener);
				if (modern) PlayerControlsStyle.button(pictureInPictureButton, density, false);
			}
			tikTokModeButton = new ImageButton(context, null, android.R.attr.borderlessButtonStyle);
			tikTokModeButton.setScaleType(modern ? ImageButton.ScaleType.FIT_CENTER : ImageButton.ScaleType.CENTER);
			if (modern) PlayerControlsStyle.button(tikTokModeButton, density, false);
			tikTokModeButton.setImageResource(R.drawable.ic_tiktok_mode);
			tikTokModeButton.setContentDescription(context.getString(R.string.video_tiktok_mode));
			tikTokModeButton.setOnClickListener(tikTokModeClickListener);
			tikTokModeButton.setOnLongClickListener(v -> {
				tikTokModeCallback.showFilter();
				return true;
			});
			updateTikTokModeButton();
			fullscreenButton = new ImageButton(context, null, android.R.attr.borderlessButtonStyle);
			fullscreenButton.setScaleType(modern ? ImageButton.ScaleType.FIT_CENTER : ImageButton.ScaleType.CENTER);
			if (modern) PlayerControlsStyle.button(fullscreenButton, density, false);
			fullscreenButton.setOnClickListener(fullscreenClickListener);
			updateFullscreenButton();

			if (modern) {
				saveButton = new ImageButton(context, null, android.R.attr.borderlessButtonStyle);
				saveButton.setScaleType(ImageButton.ScaleType.FIT_CENTER);
				PlayerControlsStyle.button(saveButton, density, false);
				saveButton.setImageResource(R.drawable.ic_save);
				saveButton.setContentDescription(context.getString(R.string.save));
				saveButton.setTooltipText(context.getString(R.string.save));
				saveButton.setOnClickListener(v -> {
					recordControlsInteraction();
					if (hasSaveControl() && seekBar.isEnabled()) {
						instance.galleryInstance.callback.downloadGalleryItem(instance.currentHolder.galleryItem);
					}
				});
				ArrayList<View> leftButtons = obtainModernButtons(buttonsLayout.getVisibleLeft());
				ArrayList<View> rightButtons = obtainModernButtons(buttonsLayout.getVisibleRight());
				View controls;
				if (wide) {
					widePanel = new WidePlayerPanel(context, playPauseButton, timeGroup, seekBar, leftButtons,
							rightButtons, buttonsLayout.columns, targetLayoutConfiguration == 1, false);
					controls = widePanel;
				} else {
					if (!leftButtons.isEmpty()) configurationView.addView(PlayerControlsStyle.createButtonGrid(context,
							leftButtons, buttonsLayout.columns));
					configurationView.setVisibility(leftButtons.isEmpty() ? View.GONE : View.VISIBLE);
					controls = PlayerControlsStyle.createBar(context, playPauseButton, timeGroup,
							seekBar, rightButtons.toArray(new View[0]));
				}
				LinearLayout.LayoutParams controlsParams = new LinearLayout.LayoutParams(
						LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
				int side = PlayerControlsStyle.dp(density, wide ? 12 : 8);
				// WidePlayerPanel includes the bottom inset in its own measurement.
				controlsParams.setMargins(side, 0, side, wide ? 0 : PlayerControlsStyle.dp(density, 16));
				controlsView.addView(controls, controlsParams);
			} else {
				addLegacyControls(context, density, targetLayoutConfiguration == 1);
			}
			updateCenterPlayPauseButton(density);
			if (firstTimeLayout) {
				if (!modern) AnimationUtils.measureDynamicHeight(controlsView);
				controlsView.setTranslationY(modern ? PlayerControlsStyle.dp(density, 12)
						: controlsView.getMeasuredHeight());
				controlsView.setAlpha(0f);
			}
		}
		if (player != null) {
			if (!modern) {
				configurationView.removeAllViews();
				View spacer = new View(context);
				if (rightHandControls) {
					configurationView.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
					configurationView.addView(muteButton, (int) (48f * density), (int) (48f * density));
					configurationView.addView(tikTokModeButton, (int) (48f * density), (int) (48f * density));
					if (pictureInPictureButton != null) {
						configurationView.addView(pictureInPictureButton, (int) (48f * density),
								(int) (48f * density));
					}
					if (playbackSpeedButton != null) {
						configurationView.addView(playbackSpeedButton, (int) (56f * density),
								(int) (48f * density));
					}
				} else {
					if (playbackSpeedButton != null) {
						configurationView.addView(playbackSpeedButton, (int) (56f * density),
								(int) (48f * density));
					}
					if (pictureInPictureButton != null) {
						configurationView.addView(pictureInPictureButton, (int) (48f * density),
								(int) (48f * density));
					}
					configurationView.addView(tikTokModeButton, (int) (48f * density), (int) (48f * density));
					configurationView.addView(muteButton, (int) (48f * density), (int) (48f * density));
					configurationView.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
				}
			}
			updateMuteButton();
			updatePictureInPictureButton();
			updateDuration(player.getDuration());
		}
		seekBar.removeCallbacks(progressRunnable);
		seekBar.post(progressRunnable);
		updatePlayState();
		updateSaveButton();
	}

	private ArrayList<View> obtainModernButtons(java.util.List<PlayerButtonsLayout.Button> order) {
		ArrayList<View> result = new ArrayList<>();
		for (PlayerButtonsLayout.Button button : order) {
			View view;
			switch (button) {
				case SPEED: view = playbackSpeedButton; break;
				case PIP: view = pictureInPictureButton; break;
				case TIKTOK: view = tikTokModeButton; break;
				case SAVE: view = saveButton; break;
				case MUTE: view = muteButton; break;
				case FULLSCREEN: view = fullscreenButton; break;
				default: throw new IllegalArgumentException();
			}
			// Unavailable features do not leave a phantom cell or change the saved order.
			if (view != null) result.add(view);
		}
		return result;
	}

	private static void styleTimeText(TextView view, boolean modern) {
		if (modern) {
			PlayerControlsStyle.text(view, PlayerControlsStyle.TIME_LABEL_SIZE_SP);
		} else {
			ThemeEngine.applyStyle(view);
			ViewUtils.setTextSizeScaled(view, 14);
			view.setGravity(Gravity.CENTER_HORIZONTAL);
			view.setTypeface(ResourceUtils.TYPEFACE_MEDIUM);
		}
	}

	private void addLegacyControls(Context context, float density, boolean longLayout) {
		LinearLayout controls = new LinearLayout(context);
		controls.setOrientation(longLayout ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
		controls.setBackgroundColor(instance.galleryInstance.actionBarColor);
		controls.setPadding((int) (8f * density), longLayout ? 0 : (int) (8f * density), (int) (8f * density), 0);
		controls.setClickable(true);
		controlsView.addView(controls, LinearLayout.LayoutParams.MATCH_PARENT,
				LinearLayout.LayoutParams.WRAP_CONTENT);

		if (longLayout) {
			controls.setGravity(Gravity.CENTER_VERTICAL);
			controls.addView(timeTextView, (int) (48f * density), LinearLayout.LayoutParams.WRAP_CONTENT);
			controls.addView(seekBar, new LinearLayout.LayoutParams(0,
					LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
			controls.addView(playPauseButton, (int) (80f * density), LinearLayout.LayoutParams.WRAP_CONTENT);
			controls.addView(totalTimeTextView, (int) (48f * density),
					LinearLayout.LayoutParams.WRAP_CONTENT);
			controls.addView(fullscreenButton, (int) (48f * density),
					LinearLayout.LayoutParams.WRAP_CONTENT);
		} else {
			LinearLayout controls1 = new LinearLayout(context);
			controls1.setOrientation(LinearLayout.HORIZONTAL);
			controls1.setGravity(Gravity.CENTER_VERTICAL);
			controls1.setPadding(0, (int) (8f * density), 0, (int) (8f * density));
			LinearLayout controls2 = new LinearLayout(context);
			controls2.setOrientation(LinearLayout.HORIZONTAL);
			controls2.setGravity(Gravity.CENTER_VERTICAL);
			controls.addView(controls1, LinearLayout.LayoutParams.MATCH_PARENT,
					LinearLayout.LayoutParams.WRAP_CONTENT);
			controls.addView(controls2, LinearLayout.LayoutParams.MATCH_PARENT,
					LinearLayout.LayoutParams.WRAP_CONTENT);
			controls1.addView(seekBar, LinearLayout.LayoutParams.MATCH_PARENT,
					LinearLayout.LayoutParams.WRAP_CONTENT);
			controls2.addView(timeTextView, new LinearLayout.LayoutParams(0,
					LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
			controls2.addView(playPauseButton, (int) (80f * density), LinearLayout.LayoutParams.WRAP_CONTENT);
			controls2.addView(totalTimeTextView, new LinearLayout.LayoutParams(0,
					LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
			controls2.addView(fullscreenButton, (int) (48f * density),
					LinearLayout.LayoutParams.WRAP_CONTENT);
		}
	}

	private void updateCenterPlayPauseButton(float density) {
		if (!modernControls) {
			if (centerPlayPauseButton != null) {
				centerPlayPauseButton.animate().setListener(null).cancel();
				if (centerPlayPauseButton.getParent() instanceof FrameLayout) {
					((FrameLayout) centerPlayPauseButton.getParent()).removeView(centerPlayPauseButton);
				}
				centerPlayPauseButton = null;
			}
			return;
		}
		if (centerPlayPauseButton == null && controlsView.getParent() instanceof FrameLayout) {
			FrameLayout host = (FrameLayout) controlsView.getParent();
			centerPlayPauseButton = new ImageButton(host.getContext());
			centerPlayPauseButton.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> positionCenterButton());
			centerPlayPauseButton.setOnTouchListener((view, event) -> {
				// Observe interaction only. The ordinary button retains touch, click and accessibility dispatch.
				onControlsTouchEvent(event, true);
				onControlsTouchEvent(event, false);
			return false;
			});
			centerPlayPauseButton.setScaleType(ImageButton.ScaleType.FIT_CENTER);
			PlayerControlsStyle.button(centerPlayPauseButton, density, true);
			PlayerControlsStyle.playbackReadiness(centerPlayPauseButton, retainPlaybackButtonAppearance);
			centerPlayPauseButton.setOnClickListener(playPauseClickListener);
			int size = PlayerControlsStyle.dp(density, 72);
			FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(size, size, Gravity.CENTER);
			params.setMargins(controlsView.getPaddingLeft(), 0, controlsView.getPaddingRight(),
					controlsView.getPaddingBottom());
			host.addView(centerPlayPauseButton, params);
		}
		if (centerPlayPauseButton != null) {
			boolean visible = controlsVisible && (initialized || controlsBinding.retainsControls()) && !pictureInPictureTransferred
					&& instance.galleryInstance.callback.isSystemUiVisible();
			centerPlayPauseButton.animate().setListener(null).cancel();
			ElementMotion.finish(centerPlayPauseButton);
			centerPlayPauseButton.setAlpha(visible ? 1f : 0f);
			centerPlayPauseButton.setVisibility(visible ? View.VISIBLE : View.GONE);
			centerPlayPauseButton.setClickable(visible && initialized);
			centerPlayPauseButton.setImportantForAccessibility(visible
					? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
		}
	}


	// FrameLayout lays the center button out last. Keep it above even a multi-row panel,
	// without competing with the gallery animations for translationY or alpha.
	private void positionCenterButton() {
		ImageButton button = centerPlayPauseButton;
		if (widePanel == null || button == null || button.getHeight() == 0
				|| controlsView.getParent() != button.getParent() || controlsView.getHeight() == 0) return;
		int available = controlsView.getTop() - PlayerControlsStyle.dp(ResourceUtils.obtainDensity(button.getContext()), 4);
		int center = (controlsView.getBottom() - controlsView.getPaddingBottom() - button.getHeight()) / 2;
		// In an exceptionally short split window only the lower play button is reachable.
		int top = available < button.getHeight() ? -button.getHeight() : Math.min(center, available - button.getHeight());
		button.offsetTopAndBottom(top - button.getTop());
	}

	private String formatVideoTime(long position) {
		if (widePanel != null) return PlayerPanelSpec.clock(position, seekBar.getMax());
		long seconds = Math.max(0L, position) / 1000;
		return String.format(java.util.Locale.US, "%02d:%02d", seconds / 60, seconds % 60);
	}

	private void updateDuration(long duration) {
		duration = Math.max(duration, 0L);
		int maximum = (int) Math.min(duration, Integer.MAX_VALUE);
		int progress = Math.min(seekBar.getProgress(), maximum);
		int secondaryProgress = Math.min(seekBar.getSecondaryProgress(), maximum);
		seekBar.setMax(maximum);
		totalTimeTextView.setText(formatVideoTime(duration));
		if (widePanel != null) timeTextView.setText(formatVideoTime(progress));
		seekBar.setProgress(progress);
		seekBar.setSecondaryProgress(secondaryProgress);
	}

	private static String formatPlaybackSpeed(int speed) {
		return PlaybackSpeed.format(speed);
	}

	private static int normalizePlaybackSpeed(int speed) {
		if (Preferences.isVideoCustomPlaybackSpeed()) {
			return PlaybackSpeed.normalizeCustom(speed);
		}
		return PlaybackSpeed.normalizePreset(speed, Preferences.getVideoPlaybackSpeedPresets());
	}

	private void updatePlaybackSpeedButton() {
		if (playbackSpeedButton != null) {
			playbackSpeedButton.setText(formatPlaybackSpeed(playbackSpeed));
		}
	}

	private void setPlaybackSpeed(int playbackSpeed) {
		endPlaybackSpeedHold();
		this.playbackSpeed = normalizePlaybackSpeed(playbackSpeed);
		updatePlaybackSpeedButton();
		if (player != null && initialized) {
			player.setPlaybackSpeed(this.playbackSpeed);
		}
	}

	VideoPlayer getPlaybackSpeedHoldTarget() {
		return initialized && player != null && player.isPlaying() && !finishedPlayback && controlsWindowHasFocus
				&& !pictureInPictureTransferred && !predictiveBackActive && !trackingNow
				&& playbackSpeedPopupMenu == null && modernPlaybackSpeedMenu == null ? player : null;
	}

	boolean getVisibleVideoFrame(RectF rect) {
		PagerInstance.ViewHolder holder = instance.currentHolder;
		View surface = getOwnedVideoView(holder);
		if (surface == null || !surface.isShown() || surface.getWidth() <= 0 || surface.getHeight() <= 0) return false;
		rect.set(0f, 0f, surface.getWidth(), surface.getHeight());
		surface.getMatrix().mapRect(rect);
		FrameLayout parent = holder.surfaceParent;
		rect.offset(parent.getLeft() + surface.getLeft(), parent.getTop() + surface.getTop());
		return rect.intersect(parent.getLeft(), parent.getTop(), parent.getRight(), parent.getBottom());
	}

	boolean startPlaybackSpeedHold() {
		VideoPlayer target = getPlaybackSpeedHoldTarget();
		int speed = Preferences.getVideoHoldSpeed();
		if (playbackSpeedHoldPlayer != null || target == null || !target.trySetPlaybackSpeed(speed)) return false;
		playbackSpeedHoldPlayer = target;
		playbackSpeedHoldChanged.accept(speed);
		VideoDiagnostics.recordUi("gallery playback_speed_hold start speed_milli=" + speed);
		return true;
	}

	void endPlaybackSpeedHold() {
		VideoPlayer owner = playbackSpeedHoldPlayer;
		playbackSpeedHoldPlayer = null;
		playbackSpeedHoldChanged.accept(0);
		if (owner != null && owner == player && initialized && !pictureInPictureTransferred) {
			owner.setPlaybackSpeed(playbackSpeed);
			VideoDiagnostics.recordUi("gallery playback_speed_hold end speed_milli=" + playbackSpeed);
		}
	}

	private void dismissPlaybackSpeedPopupMenu() {
		if (modernPlaybackSpeedMenu != null) {
			PlayerSpeedMenu menu = modernPlaybackSpeedMenu;
			modernPlaybackSpeedMenu = null;
			menu.dismiss();
		}
		if (playbackSpeedPopupMenu != null) {
			PopupMenu popupMenu = playbackSpeedPopupMenu;
			playbackSpeedPopupMenu = null;
			popupMenu.dismiss();
		}
	}

	private final View.OnClickListener playbackSpeedClickListener = new View.OnClickListener() {
		@Override
		public void onClick(View v) {
			recordControlsInteraction();
			if (!Preferences.isVideoPlaybackSpeedControl()) {
				return;
			}
			if (playbackSpeedPopupMenu != null || modernPlaybackSpeedMenu != null) {
				dismissPlaybackSpeedPopupMenu();
				return;
			}
			int[] playbackSpeeds = Preferences.getVideoPlaybackSpeedPresets();
			// Freeze the final HUD geometry before anchoring the popup to its capsule.
			if (modernControls) finishControlsMotion();
			PlayerSpeedMenu modernMenu = PlayerSpeedMenu.create(v, controlsView, playbackSpeeds, playbackSpeed,
					Preferences.isVideoCustomPlaybackSpeed(), index -> selectPlaybackSpeed(index, playbackSpeeds));
			if (modernMenu != null) {
				modernMenu.setOnDismissListener(() -> {
					if (modernPlaybackSpeedMenu == modernMenu) modernPlaybackSpeedMenu = null;
					recordControlsInteraction();
				});
				modernPlaybackSpeedMenu = modernMenu;
				updateControlsAutoHide();
				if (modernMenu.show()) return;
				if (!v.isAttachedToWindow() || v.getWindowToken() == null || !v.isShown()
						|| !controlsView.isShown() || pictureInPictureTransferred) return;
				// Insufficient headroom: use the existing platform menu anchored at the same button.
			}
			Context context = v.getContext();
			int resId = ResourceUtils.getResourceId(context, android.R.attr.popupTheme, 0);
			Context popupContext = resId != 0 ? new ContextThemeWrapper(context, resId) : context;
			PopupMenu popupMenu = new PopupMenu(com.mishiranu.dashchan.widget.SurfaceMotion.popupContext(popupContext),
					v, Gravity.START, 0,
					com.mishiranu.dashchan.widget.SurfaceMotion.popupStyle(R.style.Widget_OverlapPopupMenu));
			popupMenu.getMenu().setGroupCheckable(0, true, true);
			boolean presetSelected = false;
			for (int i = 0; i < playbackSpeeds.length; i++) {
				boolean selected = playbackSpeeds[i] == playbackSpeed;
				presetSelected |= selected;
				popupMenu.getMenu().add(0, i, i, formatPlaybackSpeed(playbackSpeeds[i]))
						.setCheckable(true).setChecked(selected);
			}
			if (Preferences.isVideoCustomPlaybackSpeed()) {
				popupMenu.getMenu().add(0, playbackSpeeds.length, playbackSpeeds.length,
						R.string.custom_playback_speed).setCheckable(true).setChecked(!presetSelected);
			}
			popupMenu.setOnMenuItemClickListener(item -> {
				return selectPlaybackSpeed(item.getItemId(), playbackSpeeds);
			});
			popupMenu.setOnDismissListener(menu -> {
				if (playbackSpeedPopupMenu == popupMenu) {
					playbackSpeedPopupMenu = null;
				}
				recordControlsInteraction();
			});
			playbackSpeedPopupMenu = popupMenu;
			updateControlsAutoHide();
			popupMenu.show();
		}
	};

	private boolean selectPlaybackSpeed(int itemId, int[] playbackSpeeds) {
		if (itemId == playbackSpeeds.length && Preferences.isVideoCustomPlaybackSpeed()) {
			PlaybackSpeedDialog.show(instance.galleryInstance.callback.getChildFragmentManager(),
					Preferences.getVideoCustomPlaybackSpeedValue(), selectedPlaybackSpeed -> {
						Preferences.setVideoCustomPlaybackSpeedValue(selectedPlaybackSpeed);
						setPlaybackSpeed(selectedPlaybackSpeed);
						if (Preferences.isRememberVideoPlaybackSpeed() && Preferences.isPersistVideoPlaybackSpeed()) {
							Preferences.setSavedVideoPlaybackSpeed(playbackSpeed);
						}
					});
			return true;
		}
		if (itemId < 0 || itemId >= playbackSpeeds.length) return false;
		setPlaybackSpeed(playbackSpeeds[itemId]);
		if (Preferences.isRememberVideoPlaybackSpeed() && Preferences.isPersistVideoPlaybackSpeed()) {
			Preferences.setSavedVideoPlaybackSpeed(playbackSpeed);
		}
		return true;
	}

	private void updateMuteButton() {
		if (muteButton != null) {
			boolean audioPresent = player != null && player.isAudioPresent();
			boolean systemMuted = audioManager != null
					&& audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) <= 0;
			boolean localVolumeActive = isLocalVolumeActive();
			boolean effectiveMuted = muted || (localVolumeActive ? localVolume <= 0 : systemMuted);
			boolean enabled = audioPresent && (muteSupported || (!localVolumeActive && systemMuted));
			boolean showMuted = !audioPresent || effectiveMuted;
			Context context = muteButton.getContext();
			muteButton.setEnabled(enabled);
			muteButton.setActivated(enabled && effectiveMuted);
			muteButton.setAlpha(enabled ? 1f : 0.45f);
			setControlIcon(muteButton, modernControls ? (showMuted ? R.drawable.ic_volume_off : R.drawable.ic_volume_up)
					: ResourceUtils.getResourceId(context,
							showMuted ? R.attr.iconActionVolumeOff : R.attr.iconActionVolumeOn, 0));
			muteButton.setImageTintList(ColorStateList.valueOf(!modernControls && enabled && effectiveMuted
					? 0xffff5252 : Color.WHITE));
			muteButton.setContentDescription(context.getString(!audioPresent ? R.string.video_has_no_audio
					: effectiveMuted ? R.string.unmute_video : R.string.mute_video));
		}
	}

	private boolean isLocalVolumeActive() {
		return Preferences.isVideoLocalVolume() && localVolumeSupported;
	}

	private int getLocalVolumeBoostDb() {
		return Preferences.isVideoAudioBoost() ? Preferences.getVideoAudioBoostDb() : 0;
	}

	private boolean setPlayerLocalVolume(int volume) {
		return player.setVolume(volume, getLocalVolumeBoostDb());
	}

	private void applyPlayerVolume(VideoPlayer player) {
		if (player == null || !player.isAudioPresent()) {
			localVolumeSupported = true;
			return;
		}
		int volume = Preferences.isVideoLocalVolume() ? localVolume : 100;
		localVolumeSupported = player.setVolume(volume,
				Preferences.isVideoLocalVolume() ? getLocalVolumeBoostDb() : 0);
	}

	int onVolumeGestureStart() {
		if (!initialized || player == null || !player.isAudioPresent()) {
			return -1;
		}
		volumeGestureLocal = isLocalVolumeActive();
		if (volumeGestureLocal) {
			if (!setPlayerLocalVolume(localVolume)) {
				localVolumeSupported = false;
				volumeGestureLocal = false;
			}
		} else if (localVolumeSupported) {
			// The legacy mode controls STREAM_MUSIC. Remove a previously applied
			// per-player attenuation so the two volume scales are never multiplied.
			player.setVolume(100, 0);
		}
		if (volumeGestureLocal) {
			volumeGestureMaximum = 100;
			volumeGestureStart = localVolume;
		} else {
			if (audioManager == null || audioManager.isVolumeFixed()) {
				return -1;
			}
			volumeGestureMaximum = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
			if (volumeGestureMaximum <= 0) {
				return -1;
			}
			volumeGestureStart = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
			if (volumeGestureStart > 0) {
				lastNonZeroSystemVolume = volumeGestureStart;
			}
		}
		volumeGestureCurrent = volumeGestureStart;
		volumeGestureSensitivity = Preferences.getVideoVolumeGestureSensitivity();
		volumeGestureInProgress = true;
		recordControlsInteraction();
		updateMuteButton();
		return Math.round(100f * volumeGestureCurrent / volumeGestureMaximum);
	}

	int onVolumeGestureProgress(float distanceFraction) {
		int volume = VolumeGestureUtils.calculateVolume(volumeGestureStart, volumeGestureMaximum,
				distanceFraction, volumeGestureSensitivity);
		if (volume != volumeGestureCurrent) {
			if (volumeGestureLocal) {
				if (!setPlayerLocalVolume(volume)) {
					localVolumeSupported = false;
					return Math.round(100f * volumeGestureCurrent / volumeGestureMaximum);
				}
				localVolume = volume;
				if (volume > 0) {
					lastNonZeroLocalVolume = volume;
				}
			} else {
				audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0);
				if (volume > 0) {
					lastNonZeroSystemVolume = volume;
				}
			}
			volumeGestureCurrent = volume;
			if (volume > 0 && muted) {
				setMuted(false);
			} else {
				updateMuteButton();
			}
		}
		return Math.round(100f * volumeGestureCurrent / volumeGestureMaximum);
	}

	void onVolumeGestureEnd() {
		volumeGestureInProgress = false;
		recordControlsInteraction();
		if (volumeGestureLocal) {
			Preferences.setVideoLocalVolume(localVolume);
		}
		updateMuteButton();
	}

	boolean isVolumeGestureLocal() {
		return volumeGestureLocal;
	}

	private void setMuted(boolean muted) {
		if (player == null || !initialized || !player.isAudioPresent() || !muteSupported || this.muted == muted) {
			return;
		}
		boolean acquiredFocus = false;
		if (!muted && player.isPlaying()) {
			acquiredFocus = audioFocus.acquire();
			if (!acquiredFocus) {
				return;
			}
		}
		if (player.setMuted(muted)) {
			this.muted = muted;
			VideoDiagnostics.recordUi("gallery mute_applied muted=" + muted);
			if (muted) {
				audioFocus.release();
			}
		} else {
			if (acquiredFocus) {
				audioFocus.release();
			}
			muteSupported = false;
		}
		updateMuteButton();
	}

	private final View.OnClickListener muteClickListener = v -> handleMuteClick();

	private void updatePictureInPictureButton() {
		if (pictureInPictureButton != null) {
			boolean enabled = canEnterPictureInPicture();
			pictureInPictureButton.setEnabled(enabled);
			pictureInPictureButton.setAlpha(enabled ? 1f : 0.45f);
		}
	}

	private boolean canEnterPictureInPicture() {
		return !pictureInPictureTransferred && initialized && player != null && sourceFile != null
				&& instance.currentHolder != null && (downloadSession != null
				? downloadSession.isReady() : sourceFile.isFile());
	}

	private final View.OnClickListener pictureInPictureClickListener = this::handlePictureInPictureClick;

	private final View.OnClickListener tikTokModeClickListener = this::handleTikTokModeClick;

	private void handleTikTokModeClick(View view) {
		recordControlsInteraction();
		boolean enabled = !tikTokModeCallback.isEnabled();
		tikTokModeCallback.setEnabled(enabled);
		updateTikTokModeButton();
	}

	void updateTikTokModeButton() {
		if (tikTokModeButton != null) {
			boolean enabled = tikTokModeCallback.isEnabled();
			tikTokModeButton.setActivated(enabled);
			tikTokModeButton.setAlpha(enabled ? 1f : 0.45f);
			tikTokModeButton.setImageTintList(ColorStateList.valueOf(Color.WHITE));
			tikTokModeButton.setContentDescription(tikTokModeButton.getContext().getString(enabled
					? R.string.disable_video_tiktok_mode : R.string.enable_video_tiktok_mode));
		}
	}

	void onTikTokModeChanged() {
		View videoView = getOwnedVideoView(instance.currentHolder);
		if (tikTokModeCallback.isEnabled() && videoView != null) {
			videoTransformRect.setEmpty();
			resetVideoTransform(videoView);
		}
		updateTikTokModeButton();
	}

	private void handlePictureInPictureClick(View v) {
		recordControlsInteraction();
		enterPictureInPicture(v.getContext(), false);
	}

	boolean enterPictureInPictureIfPlaying() {
		return Preferences.isVideoPictureInPicture() && Preferences.isVideoPictureInPictureAuto()
				&& enterPictureInPicture(instance.galleryInstance.context, true);
	}

	private boolean enterPictureInPicture(Context context, boolean requirePlaying) {
		if (!canEnterPictureInPicture() || requirePlaying && !player.isPlaying()) {
			return false;
		}
		endPlaybackSpeedHold();
		nextVideoPreparation.stop();
		CrashReports.record(CrashReports.Event.PIP_ENTER);
		clearStartupPreview();
		cancelScrubbing();
		boolean playing = player.isPlaying();
		long position = player.getPosition();
		Bitmap previewFrame = createPictureInPicturePreview();
		VideoPlayer transferredPlayer = player;
		VideoDownloadSession transferredSession = downloadSession;
		VideoPipActivity.GalleryRestoreData galleryRestoreData =
				instance.galleryInstance.callback.createPictureInPictureGalleryRestoreData();
		pictureInPictureSource = new PictureInPictureSource();
		pictureInPictureSource.snapshotAvailable = galleryRestoreData != null && sourceFile != null;
		pictureInPictureSource.attach(this);
		Intent intent = VideoPipActivity.createIntent(context, sourceFile, position,
				playbackSpeed, muted, playing, pictureInPictureSource, transferredPlayer, previewFrame, galleryRestoreData,
				transferredSession);
		if (transferredSession != null) transferredSession.setListener(null);
		downloadSession = null;
		VideoDiagnostics.recordUi("pip transfer download_complete="
				+ (transferredSession == null || transferredSession.isComplete()));
		wasPlaying = false;
		setPlaying(false, true);
		finishControlsMotion();
		pictureInPictureTransferred = true;
		videoTransformRect.setEmpty();
		instance.currentHolder.surfaceParent.removeOnLayoutChangeListener(surfaceParentLayoutChangeListener);
		transferredPlayer.releaseVideoView();
		instance.mediaPreloader.stop();
		instance.galleryInstance.callback.setGalleryVisibleForPictureInPicture(false);
		try {
			if (VideoPipActivity.reusePictureInPicture(intent)) return true;
			instance.galleryInstance.callback.getWindow().getContext().startActivity(intent);
			return true;
		} catch (RuntimeException e) {
			VideoPipActivity.cancelPendingTransfer(pictureInPictureSource, transferredPlayer);
			restorePictureInPicturePlayer(transferredPlayer, position, playbackSpeed, muted, playing,
					transferredSession);
			ClickableToast.show(R.string.unknown_error);
			return false;
		}
	}

	private Bitmap createPictureInPicturePreview() {
		Bitmap frame = player != null ? player.getCurrentFrame() : null;
		if (frame == null) {
			return null;
		}
		int width = frame.getWidth();
		int height = frame.getHeight();
		int maximumSize = 720;
		if (width <= maximumSize && height <= maximumSize) {
			return frame;
		}
		float scale = (float) maximumSize / Math.max(width, height);
		Bitmap scaled = Bitmap.createScaledBitmap(frame, Math.max(1, Math.round(width * scale)),
				Math.max(1, Math.round(height * scale)), true);
		if (scaled != frame) {
			frame.recycle();
		}
		return scaled;
	}

	boolean restorePictureInPicturePlayer(VideoPlayer transferredPlayer, long position, int playbackSpeed,
			boolean muted, boolean playing, VideoDownloadSession session) {
		return restorePictureInPicturePlayer(transferredPlayer, position, playbackSpeed, muted, playing, session, null);
	}

	boolean restorePictureInPicturePlayer(VideoPlayer transferredPlayer, long position, int playbackSpeed,
			boolean muted, boolean playing, VideoDownloadSession session, AudioFocus sourceFocus) {
		if (getPictureInPictureRestoreState(transferredPlayer) != PictureInPictureRestoreState.READY) {
			return false;
		}
		VideoPlaybackHandoff handoff = sourceFocus != null ? new VideoPlaybackHandoff(
				instance.galleryInstance.context, transferredPlayer, sourceFocus, "pip_direct_return") : null;
		if (pictureInPictureSource != null) pictureInPictureSource.active = false;
		pictureInPictureSource = null;
		Bitmap previewFrame = transferredPlayer.getCurrentFrame();
		if (backgroundDrawable == null) {
			// A recreated gallery has a new holder and no controls/surface yet.
			player = null;
			initialized = false;
			boolean restored = adoptPictureInPicturePlayer(transferredPlayer, sourceFile, position,
					playbackSpeed, muted, playing, session, previewFrame, handoff);
			if (!restored && handoff != null) handoff.stop("adoption_failed");
			if (restored) instance.galleryInstance.callback.setGalleryVisibleForPictureInPicture(true);
			return restored;
		}
		playbackHandoff = handoff;
		if (handoff != null) {
			handoff.adopt(audioFocus);
			playing = handoff.isPlaying();
		}
		transferredPlayer.releaseVideoViewForTransfer();
		transferredPlayer.setListener(playerListener);
		View videoView = transferredPlayer.getVideoView(instance.galleryInstance.context);
		resetVideoTransform(videoView);
		attachSurfaceParentLayoutListener(instance.currentHolder);
		instance.currentHolder.surfaceParent.addView(videoView, new FrameLayout.LayoutParams(
				FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER));
		showPictureInPictureReturnPreview(transferredPlayer, previewFrame);
		pictureInPictureTransferred = false;
		downloadSession = session;
		if (session != null) session.setListener(downloadListener);
		if (Preferences.isVideoZoomGesturesEnabled() && !tikTokModeCallback.isEnabled()) {
			PagerInstance.ViewHolder holder = instance.currentHolder;
			videoView.post(() -> captureAndApplyVideoTransform(holder, videoView));
		}
		this.playbackSpeed = normalizePlaybackSpeed(playbackSpeed);
		this.muted = muted;
		transferredPlayer.setPlaybackSpeed(this.playbackSpeed);
		applyPlayerVolume(transferredPlayer);
		muteSupported = !transferredPlayer.isAudioPresent() || transferredPlayer.setMuted(muted);
		instance.galleryInstance.callback.setGalleryVisibleForPictureInPicture(true);
		recreateVideoControls();
		if (seekBar != null) {
			seekBar.setProgress((int) position);
		}
		if (timeTextView != null) {
			timeTextView.setText(formatVideoTime(position));
		}
		updatePlaybackSpeedButton();
		updateMuteButton();
		finishedPlayback = false;
		wasPlaying = playing;
		setPlaying(playing, true);
		if (preloadResumed) finishPlaybackHandoff();
		updatePlayState();
		updateDownloadState();
		return true;
	}

	boolean isPictureInPictureTransferred() {
		return pictureInPictureTransferred;
	}

	boolean preparePictureInPicturePlayerRestore(VideoPlayer transferredPlayer) {
		PictureInPictureRestoreState state = getPictureInPictureRestoreState(transferredPlayer);
		if (state != PictureInPictureRestoreState.READY
				&& state != PictureInPictureRestoreState.HOLDER_UNAVAILABLE) {
			return false;
		}
		instance.galleryInstance.callback.setGalleryVisibleForPictureInPicture(true);
		return true;
	}

	boolean hasPictureInPictureGalleryFocus() {
		android.view.Window window = instance.galleryInstance.callback.getWindow();
		return window != null && window.getDecorView().isShown()
				&& window.getDecorView().hasWindowFocus();
	}

	void cancelPictureInPictureGalleryPreparation() {
		if ((pictureInPictureTransferred || pendingLifecycleState != null
				&& pendingLifecycleState.pipSource != null) && !hasPictureInPictureGalleryFocus()) {
			instance.galleryInstance.callback.setGalleryVisibleForPictureInPicture(false);
		}
	}

	PictureInPictureRestoreState getPictureInPictureRestoreState(VideoPlayer transferredPlayer) {
		LifecycleState pending = pendingLifecycleState;
		if (pending != null && pending.pipSource != null && pending.pipSource.active
				&& pending.pipPlayer != null && pending.pipPlayer.get() == transferredPlayer) {
			return PictureInPictureRestoreState.HOLDER_UNAVAILABLE;
		}
		if (!pictureInPictureTransferred) {
			return PictureInPictureRestoreState.TRANSFER_INACTIVE;
		}
		if (player != transferredPlayer) {
			return PictureInPictureRestoreState.PLAYER_MISMATCH;
		}
		if (!initialized) {
			return PictureInPictureRestoreState.NOT_INITIALIZED;
		}
		if (instance.currentHolder == null) {
			return PictureInPictureRestoreState.HOLDER_UNAVAILABLE;
		}
		return PictureInPictureRestoreState.READY;
	}

	boolean detachPictureInPicturePlayer(VideoPlayer transferredPlayer) {
		if (!pictureInPictureTransferred || player != transferredPlayer) {
			return false;
		}
		pictureInPictureTransferred = false;
		player = null;
		initialized = false;
		wasPlaying = false;
		sourceFile = null;
		audioFocus.release();
		instance.galleryInstance.callback.closeGallery();
		return true;
	}

	void bringGalleryToForeground(Context context) {
		instance.galleryInstance.callback.bringGalleryToForeground(context);
	}

	boolean closePictureInPicturePlayer(VideoPlayer transferredPlayer) {
		if (!pictureInPictureTransferred || player != transferredPlayer) {
			return false;
		}
		pictureInPictureTransferred = false;
		VideoPositionMemory.save(transferredPlayer, false);
		audioFocus.release();
		transferredPlayer.setListener(null);
		transferredPlayer.setPlaying(false);
		transferredPlayer.releaseVideoViewAndDestroyAsync();
		player = null;
		initialized = false;
		wasPlaying = false;
		sourceFile = null;
		instance.galleryInstance.callback.closeGallery();
		return true;
	}

	private void handleMuteClick() {
		recordControlsInteraction();
		if (isLocalVolumeActive()) {
			if (localVolume <= 0) {
				int volume = Math.max(1, Math.min(lastNonZeroLocalVolume, 100));
				if (setPlayerLocalVolume(volume)) {
					localVolume = volume;
					lastNonZeroLocalVolume = volume;
					Preferences.setVideoLocalVolume(volume);
					if (muted) {
						setMuted(false);
					} else {
						updateMuteButton();
					}
				} else {
					localVolumeSupported = false;
					updateMuteButton();
				}
			} else {
				setMuted(!muted);
			}
			return;
		}
		if (audioManager != null && audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) <= 0) {
			int maximum = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
			int volume = lastNonZeroSystemVolume > 0 ? Math.min(lastNonZeroSystemVolume, maximum)
					: Math.max(1, Math.round(maximum * 0.5f));
			audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0);
			lastNonZeroSystemVolume = volume;
			if (muted) {
				setMuted(false);
			} else {
				updateMuteButton();
			}
		} else {
			if (!muted && audioManager != null) {
				int volume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
				if (volume > 0) {
					lastNonZeroSystemVolume = volume;
				}
			}
			setMuted(!muted);
		}
	}

	boolean togglePlayback() {
		recordControlsInteraction();
		if (!initialized || player == null) {
			return false;
		}
		cancelScrubbing();
		if (finishedPlayback) {
			finishedPlayback = false;
			player.setPosition(0);
			restoreVideoViewAfterFinishedPlayback();
			setPlaying(true, true);
		} else {
			boolean playing = !player.isPlaying();
			setPlaying(playing, true);
		}
		updatePlayState();
		return true;
	}

	private final View.OnClickListener playPauseClickListener = v -> togglePlayback();

	private final View.OnClickListener fullscreenClickListener = v -> toggleFullscreen();

	private void toggleFullscreen() {
		recordControlsInteraction();
		boolean fullscreen = instance.galleryInstance.callback.isVideoFullscreen();
		if (fullscreen) {
			instance.galleryInstance.callback.setVideoFullscreen(false, false);
		} else if (player != null) {
			instance.galleryInstance.callback.setVideoFullscreen(true, true);
		}
		updateFullscreenButton();
	}

	private void updateFullscreenButton() {
		if (fullscreenButton != null) {
			boolean fullscreen = instance.galleryInstance.callback.isVideoFullscreen();
			fullscreenButton.setImageResource(fullscreen
					? R.drawable.ic_fullscreen_exit : R.drawable.ic_fullscreen);
			fullscreenButton.setContentDescription(instance.galleryInstance.context.getString(fullscreen
					? R.string.exit_fullscreen : R.string.enter_fullscreen));
		}
	}

	public static class SeekResult {
		public final long position;
		public final long duration;

		private SeekResult(long position, long duration) {
			this.position = position;
			this.duration = duration;
		}
	}

	public SeekResult seekBy(long offset) {
		recordControlsInteraction();
		if (!initialized || player == null) {
			return null;
		}
		cancelScrubbing();
		long duration = player.getDuration();
		if (duration <= 0L) {
			return null;
		}
		long position = player.getPosition();
		long nextPosition = Math.max(0L, Math.min(duration, position + offset));
		startupFrameIdentity = null;
		player.setPosition(nextPosition);
		VideoPositionMemory.save(player, nextPosition >= duration);
		seekBar.setProgress((int) nextPosition);
		timeTextView.setText(formatVideoTime(nextPosition));
		if (finishedPlayback && nextPosition < duration) {
			finishedPlayback = false;
			restoreVideoViewAfterFinishedPlayback();
			updatePlayState();
		}
		return new SeekResult(nextPosition, duration);
	}

	private final Runnable progressRunnable = new Runnable() {
		@Override
		public void run() {
			if (initialized) {
				int position;
				if (trackingNow) {
					position = seekBar.getProgress();
				} else {
					position = (int) player.getPosition();
					seekBar.setProgress(position);
				}
				timeTextView.setText(formatVideoTime(position));
			}
			seekBar.postDelayed(this, 200);
		}
	};

	private void resetPanelGesture() {
		if (widePanel != null) {
			controlsTouchInProgress = false;
			cancelScrubbing();
		}
	}

	private void cancelScrubbing() {
		cancelScrubbing(false);
	}

	private void cancelScrubbing(boolean animate) {
		if (widePanel != null) widePanel.scrub(false, animate);
		boolean completed = scrubSession.takeDeferredCompletion();
		boolean wasTracking = trackingNow;
		if (seekBar != null) seekBar.removeCallbacks(scrubPreviewRunnable);
		scrubPreviewScheduled = false;
		trackingNow = false;
		scrubSession.cancel();
		if (completed && initialized && player != null && !pictureInPictureTransferred
				&& !player.isSeekPending() && player.getDuration() > 0L
				&& player.getPosition() >= player.getDuration()) {
			handlePlaybackCompletion(player);
		}
		if (wasTracking && seekBar != null && initialized && player != null && !pictureInPictureTransferred) {
			seekBar.removeCallbacks(progressRunnable);
			seekBar.post(progressRunnable);
		}
		if (wasTracking) recordControlsInteraction();
	}

	private void applyScrubPosition(long position) {
		if (finishedPlayback && position < player.getDuration()) {
			finishedPlayback = false;
			restoreVideoViewAfterFinishedPlayback();
			updatePlayState();
		}
		scrubSession.clearDeferredCompletion();
		startupFrameIdentity = null;
		player.setPosition(position);
	}

	private void scheduleScrubPreview(SeekBar view) {
		if (!scrubPreviewScheduled) {
			scrubPreviewScheduled = true;
			view.post(scrubPreviewRunnable);
		}
	}

	private final Runnable scrubPreviewRunnable = new Runnable() {
		@Override public void run() {
			scrubPreviewScheduled = false;
			if (!initialized || !trackingNow || player == null || pictureInPictureTransferred) return;
			long position = scrubSession.takePreview(SystemClock.uptimeMillis(), player.isSeekPending());
			if (position >= 0L) applyScrubPosition(position);
			// Polling is confined to the active gesture; never restart/cancel a busy native preview.
			scrubPreviewScheduled = true;
			seekBar.postDelayed(this, VideoScrubSession.PREVIEW_INTERVAL_MS);
		}
	};

	private final SeekBar.OnSeekBarChangeListener seekBarListener = new SeekBar.OnSeekBarChangeListener() {
		@Override
		public void onStopTrackingTouch(SeekBar view) {
			if (view != seekBar || !trackingNow) return;
			boolean completed = scrubSession.takeDeferredCompletion();
			long position = scrubSession.finish();
			trackingNow = false;
			if (widePanel != null) widePanel.scrub(false, true);
			recordControlsInteraction();
			view.removeCallbacks(progressRunnable);
			view.removeCallbacks(scrubPreviewRunnable);
			scrubPreviewScheduled = false;
			VideoDiagnostics.recordUi("controls scrub_end changed=" + (position >= 0L));
			if (!initialized || player == null || pictureInPictureTransferred) return;
			if (position >= 0L) {
				view.setProgress((int) position);
				applyScrubPosition(position);
				if (completed && player.getDuration() > 0L && position >= player.getDuration()) {
					handlePlaybackCompletion(player);
				}
				VideoPositionMemory.save(player, finishedPlayback);
				view.postDelayed(progressRunnable, 250);
			} else {
				if (completed) handlePlaybackCompletion(player);
				progressRunnable.run();
			}
		}

		@Override
		public void onStartTrackingTouch(SeekBar view) {
			if (view != seekBar || !initialized || player == null || pictureInPictureTransferred) return;
			trackingNow = true;
			updateControlsAutoHide();
			view.removeCallbacks(progressRunnable);
			view.removeCallbacks(scrubPreviewRunnable);
			scrubPreviewScheduled = false;
			scrubSession.start();
			if (widePanel != null) widePanel.scrub(true, true);
			VideoDiagnostics.recordUi("controls scrub_start");
		}

		@Override
		public void onProgressChanged(SeekBar view, int progress, boolean fromUser) {
			if (!fromUser || view != seekBar || !initialized || player == null
					|| pictureInPictureTransferred) return;
			recordControlsInteraction();
			timeTextView.setText(formatVideoTime(progress));
			if (trackingNow) {
				if (widePanel != null) widePanel.progress();
				scrubSession.update(progress);
				scheduleScrubPreview(view);
			} else {
				// Keyboard and accessibility actions do not necessarily bracket changes with a drag.
				applyScrubPosition(progress);
				VideoPositionMemory.save(player, finishedPlayback);
			}
		}
	};

	private void updatePlayState() {
		updatePlayState(true);
	}

	private void updatePlayState(boolean animateIcon) {
		if (player != null) {
			boolean playing = player.isPlaying();
			int icon = finishedPlayback ? R.drawable.ic_refresh
					: playing ? R.drawable.ic_pause : R.drawable.ic_play_arrow;
			int description = finishedPlayback ? R.string.play_again : playing ? R.string.pause : R.string.play;
			setControlIcon(playPauseButton, icon, animateIcon);
			playPauseButton.setContentDescription(instance.galleryInstance.context.getString(description));
			if (centerPlayPauseButton != null) {
				setControlIcon(centerPlayPauseButton, icon, animateIcon);
				centerPlayPauseButton.setContentDescription(instance.galleryInstance.context.getString(description));
				centerPlayPauseButton.setEnabled(playPauseButton.isEnabled());
			}
			instance.galleryInstance.callback.setScreenOnFixed(!finishedPlayback && playing);
		}
		updateControlsAutoHide();
	}

	public void viewMetadata() {
		if (initialized) {
			Map<String, String> metadata = player.getMetadata();
			showMetadata(instance.galleryInstance.callback.getChildFragmentManager(), metadata);
		}
	}

	private static void showMetadata(FragmentManager fragmentManager, Map<String, String> metadata) {
		new InstanceDialog(fragmentManager, null, provider -> {
			Context context = GalleryInstance.getCallback(provider).getWindow().getContext();
			AlertDialog dialog = MotionDialogBuilder.standard(context)
					.setTitle(R.string.metadata)
					.setPositiveButton(android.R.string.ok, null)
					.create();
			SummaryLayout layout = SummaryLayout.standard(dialog);
			String videoFormat = metadata.get("video_format");
			String width = metadata.get("width");
			String height = metadata.get("height");
			String frameRate = metadata.get("frame_rate");
			String pixelFormat = metadata.get("pixel_format");
			String surfaceFormat = metadata.get("surface_format");
			String frameConversion = metadata.get("frame_conversion");
			String playerFfmpeg = metadata.get("player_ffmpeg");
			String playerLibavformat = metadata.get("player_libavformat");
			String playerBuild = metadata.get("player_build");
			String speedProcessing = metadata.get("speed_processing");
			String deviceAbis = metadata.get("device_abis");
			String audioFormat = metadata.get("audio_format");
			String channels = metadata.get("channels");
			String sampleRate = metadata.get("sample_rate");
			String encoder = metadata.get("encoder");
			String title = metadata.get("title");
			if (playerFfmpeg != null) {
				layout.add("FFmpeg", playerFfmpeg);
			}
			if (playerLibavformat != null) {
				layout.add("libavformat", playerLibavformat);
			}
			if (playerBuild != null) {
				layout.add("Build", playerBuild);
			}
			if (speedProcessing != null) {
				layout.add("Speed processing", speedProcessing);
			}
			if (deviceAbis != null) {
				layout.add("Device ABIs", deviceAbis);
			}
			layout.addDivider();
			if (videoFormat != null) {
				layout.add("Video", videoFormat);
			}
			if (width != null && height != null) {
				layout.add("Resolution", width + '×' + height);
			}
			if (frameRate != null) {
				layout.add("Frame rate", StringUtils.stripTrailingZeros(frameRate) + " FPS");
			}
			if (pixelFormat != null) {
				layout.add("Pixels", pixelFormat);
			}
			if (surfaceFormat != null) {
				layout.add("Surface", surfaceFormat);
			}
			if (frameConversion != null) {
				layout.add("Frame conversion", frameConversion);
			}
			layout.addDivider();
			if (audioFormat != null) {
				layout.add("Audio", audioFormat);
			}
			if (channels != null) {
				layout.add("Channels", channels);
			}
			if (sampleRate != null) {
				layout.add("Sample rate", sampleRate + " Hz");
			}
			layout.addDivider();
			if (encoder != null) {
				layout.add("Encoder", encoder);
			}
			if (!StringUtils.isEmptyOrWhitespace(title)) {
				layout.add("Title", title);
			}
			return dialog;
		});
	}

	private boolean controlsVisible = false;
	boolean hasSaveControl() {
		PagerInstance.ViewHolder holder = instance.currentHolder;
		return modernControls && initialized && !pictureInPictureTransferred && saveButton != null && saveButton.getParent() != null
				&& holder != null && holder.galleryItem != null
				&& holder.loadState == PagerInstance.LoadState.COMPLETE
				&& holder.galleryItem.isOpenableVideo(Chan.get(instance.galleryInstance.chanName));
	}

	private void updateSaveButton() {
		if (saveButton != null) saveButton.setEnabled(hasSaveControl() && seekBar != null && seekBar.isEnabled());
	}

	private final VideoControlsBinding controlsBinding = new VideoControlsBinding();
	private boolean bindingMediaControls;
	private boolean retainPlaybackButtonAppearance;

	void selectVideoControlsPage(boolean playableVideo) {
		if (!pictureInPictureTransferred) {
			controlsBinding.select(playableVideo, initialized, modernControls && Preferences.usesVideoPanelControls());
		}
	}

	private void updateMediaControlReadiness(boolean ready) {
		setPlaybackControlsReady(ready, !ready && controlsBinding.retainsControls());
		for (View control : new View[] {seekBar,
				fullscreenButton, playbackSpeedButton, tikTokModeButton}) {
			if (control != null) control.setEnabled(ready);
		}
		if (!ready) {
			if (muteButton != null) muteButton.setEnabled(false);
			if (pictureInPictureButton != null) pictureInPictureButton.setEnabled(false);
		} else {
			updateMuteButton(); updatePictureInPictureButton();
		}
		updateSaveButton();
	}

	private void setPlaybackControlsReady(boolean ready, boolean retainAppearance) {
		retainPlaybackButtonAppearance = modernControls && retainAppearance;
		for (ImageButton control : new ImageButton[] {playPauseButton, centerPlayPauseButton}) {
			if (control != null) {
				// Paint continuity is separate from readiness. The actual button remains disabled while loading/swiping.
				if (retainPlaybackButtonAppearance) ElementMotion.finishIcon(control);
				if (modernControls) PlayerControlsStyle.playbackReadiness(control, retainPlaybackButtonAppearance);
				control.setEnabled(ready);
			}
		}
	}

	// One timer for the whole modern overlay, not separate timers for its buttons.
	// Playback progress updates must not reset the inactivity deadline.
	private boolean canAutoHideControls() {
		return !predictiveBackActive && modernControls && preloadResumed && controlsWindowHasFocus && initialized
				&& player != null && player.isPlaying() && !finishedPlayback
				&& !pictureInPictureTransferred && controlsVisible
				&& instance.galleryInstance.callback.isSystemUiVisible()
				&& !instance.galleryInstance.callback.isGalleryMode()
				&& !controlsTouchInProgress && !trackingNow && !volumeGestureInProgress
				&& playbackSpeedPopupMenu == null && modernPlaybackSpeedMenu == null;
	}

	private void cancelControlsAutoHide() {
		controlsView.removeCallbacks(hideControlsRunnable);
		controlsHideDeadline = 0L;
	}

	private void updateControlsAutoHide() {
		controlsView.removeCallbacks(hideControlsRunnable);
		if (!canAutoHideControls()) {
			controlsHideDeadline = 0L;
			return;
		}
		long now = SystemClock.uptimeMillis();
		if (controlsHideDeadline == 0L) controlsHideDeadline = now + CONTROLS_HIDE_DELAY_MS;
		controlsView.postDelayed(hideControlsRunnable, Math.max(0L, controlsHideDeadline - now));
	}

	private void recordControlsInteraction() {
		if (!modernControls) return;
		controlsHideDeadline = SystemClock.uptimeMillis() + CONTROLS_HIDE_DELAY_MS;
		updateControlsAutoHide();
	}

	private void onControlsTouchEvent(MotionEvent event, boolean beforeDispatch) {
		if (!modernControls) return;
		int action = event.getActionMasked();
		if (beforeDispatch && action == MotionEvent.ACTION_DOWN) {
			controlsTouchInProgress = true;
			updateControlsAutoHide();
		} else if (!beforeDispatch && (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)) {
			controlsTouchInProgress = false;
			recordControlsInteraction();
		}
	}

	void onWindowFocusChanged(boolean hasFocus) {
		if (controlsWindowHasFocus != hasFocus) {
			controlsWindowHasFocus = hasFocus;
			if (!hasFocus) {
				resetPanelGesture();
				endPlaybackSpeedHold();
				finishControlsMotion();
			}
			// After a dialog closes, allow a full interval to use the controls again.
			cancelControlsAutoHide();
			updateControlsAutoHide();
		}
	}

	private void hideControlsAfterInactivity() {
		if (!canAutoHideControls()) {
			cancelControlsAutoHide();
			return;
		}
		if (SystemClock.uptimeMillis() < controlsHideDeadline) {
			updateControlsAutoHide();
			return;
		}
		cancelControlsAutoHide();
		instance.galleryInstance.callback.modifySystemUiVisibility(GalleryInstance.Flags.LOCKED_USER, false);
	}

	private void setControlIcon(android.widget.ImageView view, int resource) {
		setControlIcon(view, resource, true);
	}

	private void setControlIcon(android.widget.ImageView view, int resource, boolean animate) {
		boolean motion = modernControls && animate && !bindingMediaControls && !controlsBinding.retainsControls()
				&& preloadResumed && controlsWindowHasFocus && !pictureInPictureTransferred;
		ElementMotion.icon(view, resource, motion);
	}

	private void finishControlsMotion() {
		ElementMotion.finishTree(controlsView); ElementMotion.finish(centerPlayPauseButton);
	}

	public void invalidateControlsVisibility() {
		invalidateControlsVisibility(true);
	}

	private void invalidateControlsVisibility(boolean animate) {
		boolean visible = controlsBinding.visible(initialized, pictureInPictureTransferred,
				instance.galleryInstance.callback.isSystemUiVisible());
		if (centerPlayPauseButton != null) centerPlayPauseButton.setClickable(visible && initialized);
		if (layoutConfiguration >= 0 && controlsVisible != visible) {
			controlsView.animate().setListener(null).cancel();
			if (centerPlayPauseButton != null) {
				centerPlayPauseButton.animate().setListener(null).cancel();
				// The modern owner captures/restores accessibility itself. Updating it
				// before cancelling an old hide would seed the new show with a hidden state.
				if (!modernControls) {
					centerPlayPauseButton.setImportantForAccessibility(visible
							? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
				}
			}
			// A hidden central button must never intercept the gallery's tap/zoom gestures.
			if (!animate) {
				finishControlsMotion();
				for (View control : new View[] {controlsView, centerPlayPauseButton}) {
					if (control != null) {
						control.setVisibility(visible ? View.VISIBLE : View.GONE);
						if (!ElementMotion.busy(control)) {
							control.setAlpha(1f); control.setTranslationY(0f); control.setScaleX(1f); control.setScaleY(1f);
						}
						control.setImportantForAccessibility(visible ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
								: View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
					}
				}
			} else if (modernControls) {
				View expectedControls = controlsView;
				ElementMotion.visibility(controlsView, visible, 16f, false, () -> expectedControls == controlsView
						&& preloadResumed && controlsWindowHasFocus && !pictureInPictureTransferred);
				if (centerPlayPauseButton != null) {
					View expectedButton = centerPlayPauseButton;
					ElementMotion.visibility(centerPlayPauseButton, visible, 0f, true, () -> expectedButton == centerPlayPauseButton
							&& preloadResumed && controlsWindowHasFocus && !pictureInPictureTransferred);
				}
			} else {
				ElementMotion.finish(controlsView); ElementMotion.finish(centerPlayPauseButton);
				if (visible) {
					if (centerPlayPauseButton != null) {
						centerPlayPauseButton.setVisibility(View.VISIBLE);
						centerPlayPauseButton.setAlpha(0f);
						centerPlayPauseButton.animate().alpha(1f).setDuration(180).setListener(null).start();
					}
					controlsView.setVisibility(View.VISIBLE);
					controlsView.animate().alpha(1f).translationY(0f).setDuration(modernControls ? 220 : 250).setListener(null)
							.setInterpolator(AnimationUtils.DECELERATE_INTERPOLATOR).start();
				} else {
					if (centerPlayPauseButton != null) centerPlayPauseButton.animate().alpha(0f).setDuration(160)
							.setListener(new AnimationUtils.VisibilityListener(centerPlayPauseButton, View.GONE)).start();
					controlsView.animate().alpha(0f).translationY(
							modernControls ? PlayerControlsStyle.dp(ResourceUtils.obtainDensity(controlsView.getContext()), 12)
									: controlsView.getHeight() - configurationView.getHeight())
							.setDuration(modernControls ? 160 : 350)
							.setListener(new AnimationUtils.VisibilityListener(controlsView, View.GONE))
							.setInterpolator(AnimationUtils.ACCELERATE_DECELERATE_INTERPOLATOR).start();
				}
			}
			controlsVisible = visible;
		}
		updateControlsAutoHide();
	}

	private final VideoPlayer.Listener playerListener = new VideoPlayer.Listener() {
		@Override
		public void onError(VideoPlayer player) {
			if (player != VideoUnit.this.player || pictureInPictureTransferred) return;
			CrashReports.record(CrashReports.Event.VIDEO_ERROR);
			PagerInstance.ViewHolder holder = instance.currentHolder;
			if (holder != null) {
				instance.callback.showError(holder, new ErrorItem(ErrorItem.Type.UNKNOWN).toString());
			}
		}

		@Override
		public void onComplete(VideoPlayer player) {
			if (player != VideoUnit.this.player || !initialized || pictureInPictureTransferred) return;
			// Previewing EOF must not restart the loop or change play/pause under the user's finger.
			if (trackingNow) {
				scrubSession.deferCompletion();
				return;
			}
			handlePlaybackCompletion(player);
		}

		@Override
		public void onBusyStateChange(VideoPlayer player, boolean busy) {
			if (initialized) {
				PagerInstance.ViewHolder holder = instance.currentHolder;
				if (busy) {
					holder.progressBar.setIndeterminate(true);
				}
				holder.progressBar.setVisible(busy, false);
				if (!busy) {
					// The shared progress bar normally remains visible for at least 500 ms.
					// A seek is already debounced before it reaches this callback, so keeping
					// the indicator after the first frame is rendered only adds a false stall.
					holder.progressBar.cancelVisibilityTransient();
				}
			}
		}

		@Override
		public void onDurationChange(VideoPlayer player, long duration) {
			if (initialized && player == VideoUnit.this.player) {
				VideoPositionMemory.restoreOnce(player, sourceFile);
				updateDuration(duration);
			}
		}

		@Override
		public void onDimensionChange(VideoPlayer player) {
			if (!pictureInPictureTransferred && backgroundDrawable != null && player == VideoUnit.this.player) {
				backgroundDrawable.recycle();
				Point dimensions = player.getDimensions();
				backgroundDrawable.width = dimensions.x;
				backgroundDrawable.height = dimensions.y;
				PagerInstance.ViewHolder holder = instance.currentHolder;
				holder.photoView.resetScale();
				if (Preferences.isVideoZoomGesturesEnabled() && !tikTokModeCallback.isEnabled()) {
					View videoView = player.getVideoView(instance.galleryInstance.context);
					videoView.post(() -> captureAndApplyVideoTransform(holder, videoView));
				}
			}
		}
	};

	private void handlePlaybackCompletion(VideoPlayer completedPlayer) {
		if (completedPlayer != player || !initialized || pictureInPictureTransferred) return;
		VideoPositionMemory.save(completedPlayer, true);
		switch (Preferences.getVideoCompletionMode()) {
			case NOTHING: {
				markPlaybackFinished();
				break;
			}
			case LOOP: {
				completedPlayer.setPosition(0L);
				break;
			}
			default: {
				throw new IllegalStateException();
			}
		}
	}

	private void markPlaybackFinished() {
		finishedPlayback = true;
		wasPlaying = false;
		setPlaying(false, true);
		updatePlayState();
	}

	private void preserveFinishedPlaybackFrame() {
		View videoView = getOwnedVideoView(instance.currentHolder);
		if (backgroundDrawable == null || videoView == null) {
			return;
		}
		if (videoView.getVisibility() != View.VISIBLE) {
			return;
		}
		Bitmap frame = player.getCurrentFrame();
		if (frame == null) {
			return;
		}
		Point dimensions = player.getDimensions();
		if (dimensions != null && dimensions.x > 0 && dimensions.y > 0
				&& (frame.getWidth() > dimensions.x || frame.getHeight() > dimensions.y)) {
			Bitmap scaledFrame = Bitmap.createScaledBitmap(frame, dimensions.x, dimensions.y, true);
			if (scaledFrame != frame) {
				frame.recycle();
				frame = scaledFrame;
			}
		}
		backgroundDrawable.setFrame(frame);
		videoView.setVisibility(View.GONE);
	}

	private void restoreVideoViewAfterFinishedPlayback() {
		View videoView = getOwnedVideoView(instance.currentHolder);
		if (backgroundDrawable != null && videoView != null) {
			backgroundDrawable.recycle();
			videoView.setVisibility(View.VISIBLE);
		}
	}

	public void showHideVideoView(boolean show) {
		View videoView = getOwnedVideoView(instance.currentHolder);
		if (videoView != null) {
			if (show) {
				backgroundDrawable.recycle();
				videoView.setVisibility(View.VISIBLE);
			} else {
				backgroundDrawable.setFrame(player.getCurrentFrame());
				videoView.setVisibility(View.GONE);
			}
		}
	}

	public void handleSwipingContent(boolean swiping, boolean hideSurface) {
		if (swiping) cancelScrubbing();
		if (getOwnedVideoView(instance.currentHolder) != null) {
			setPlaybackControlsReady(!swiping, swiping);
			seekBar.setEnabled(!swiping);
			updateSaveButton();
			fullscreenButton.setEnabled(!swiping);
			if (swiping) {
				wasPlaying = player.isPlaying();
				setPlaying(false, true);
				if (hideSurface) {
					showHideVideoView(false);
				}
			} else {
				setPlaying(wasPlaying, true);
				if (hideSurface) {
					showHideVideoView(true);
				}
				// The decoder's temporary pause/resume is not a user play/pause toggle.
				updatePlayState(false);
			}
		} else if (player != null) {
			wasPlaying = !swiping;
			hideSurfaceOnInit = hideSurface && swiping;
		}
	}

	private final VideoDownloadSession.Listener downloadListener = new VideoDownloadSession.Listener() {
		@Override
		public void onInitialized(VideoDownloadSession session) {
			if (downloadSession != session || player == null || pictureInPictureTransferred) return;
			initializePlayer();
			updateDownloadState();
			instance.galleryInstance.callback.invalidateOptionsMenu();
		}

		@Override
		public void onDownloadChanged(VideoDownloadSession session) {
			if (downloadSession == session) updateDownloadState();
		}

		@Override
		public void onDownloadError(VideoDownloadSession session, ErrorItem error) {
			if (downloadSession != session || pictureInPictureTransferred) return;
			PagerInstance.ViewHolder holder = instance.currentHolder;
			if (holder != null) {
				holder.progressBar.setVisible(false, false);
				instance.callback.showError(holder, error.toString());
			}
		}
	};

	private void updateDownloadState() {
		PagerInstance.ViewHolder holder = instance.currentHolder;
		if (player == null || pictureInPictureTransferred || holder == null) return;
		VideoDownloadSession session = downloadSession;
		if (session != null && session.getError() != null) {
			downloadListener.onDownloadError(session, session.getError());
			return;
		}
		boolean complete = session == null || session.isComplete();
		long total = session != null ? session.getTotal() : sourceFile != null ? sourceFile.length() : 0L;
		if (total > 0L && holder.mediaSummary.updateSize(total)) {
			instance.galleryInstance.callback.updateTitle();
		}
		if (initialized) {
			int max = seekBar.getMax();
			seekBar.setSecondaryProgress(complete ? max : total > 0L
					? (int) (max * (double) session.getProgress() / total) : 0);
			PagerInstance.LoadState state = complete ? PagerInstance.LoadState.COMPLETE
					: PagerInstance.LoadState.PREVIEW_OR_LOADING;
			boolean changed = holder.loadState != state;
			holder.loadState = state;
			updateSaveButton();
			updatePictureInPictureButton();
			if (changed) instance.galleryInstance.callback.invalidateOptionsMenu();
			if (complete) startVideoPreload();
		}
	}

	private static class BackgroundDrawable extends BaseDrawable {
		public int width;
		public int height;

		private Bitmap frame;
		private boolean draw = false;

		public void setFrame(Bitmap frame) {
			recycleInternal();
			this.frame = frame;
			draw = true;
			invalidateSelf();
		}

		public void recycle() {
			recycleInternal();
			if (draw) {
				draw = false;
				invalidateSelf();
			}
		}

		private void recycleInternal() {
			if (frame != null) {
				frame.recycle();
				frame = null;
			}
		}

		private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

		@Override
		public void draw(@NonNull Canvas canvas) {
			if (draw) {
				Rect bounds = getBounds();
				paint.setColor(Color.BLACK);
				canvas.drawRect(bounds, paint);
				if (frame != null) {
					canvas.drawBitmap(frame, null, bounds, paint);
				}
			}
		}

		@Override
		public int getOpacity() {
			return PixelFormat.TRANSPARENT;
		}

		@Override
		public int getIntrinsicWidth() {
			return width;
		}

		@Override
		public int getIntrinsicHeight() {
			return height;
		}
	}
}
