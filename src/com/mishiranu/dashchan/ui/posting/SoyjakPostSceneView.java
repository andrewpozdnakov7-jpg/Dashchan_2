package com.mishiranu.dashchan.ui.posting;

import android.app.Activity;
import android.content.Context;
import android.graphics.ImageDecoder;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.mishiranu.dashchan.util.AnimationUtils;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.io.File;

/**
 * One Soyjak posting scene: the artwork and its short status. The host supplies only the
 * scene and the state; decoding, animation, visibility and accessibility stay here.
 */
final class SoyjakPostSceneView extends LinearLayout {
	private static final long SENT_OVERLAY_MS = 1250L;
	private static final float IMAGE_WIDTH_DP = 152f;
	private static final float IMAGE_HEIGHT_DP = 97f;
	private static final float IMAGE_GAP_DP = 12f;

	private final ImageView imageView;
	private final ProgressBar progressView;
	private final TextView statusView;
	private SoyjakPostArtwork scene = SoyjakPostArtwork.PLANE;
	private SoyjakPostArtwork.State state = SoyjakPostArtwork.State.SENDING;
	private boolean stateSet;
	private boolean announced;
	private int generation;
	private boolean attached;
	private boolean finalStarted;
	private Drawable drawable;

	SoyjakPostSceneView(Context context) {
		super(context);
		setOrientation(VERTICAL);
		setGravity(Gravity.CENTER_HORIZONTAL);
		setClipToPadding(false);
		int width = dp(context, IMAGE_WIDTH_DP);
		int height = dp(context, IMAGE_HEIGHT_DP);
		imageView = new ImageView(context);
		imageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
		imageView.setAdjustViewBounds(false);
		imageView.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
		addView(imageView, new LayoutParams(width, height));
		imageView.setVisibility(GONE);
		progressView = new ProgressBar(context);
		progressView.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
		InterfaceAppearance.standardDialogLoading(progressView);
		int progressSize = dp(context, 32f);
		addView(progressView, new LayoutParams(progressSize, progressSize));
		statusView = new TextView(context);
		statusView.setGravity(Gravity.CENTER);
		statusView.setMaxLines(Integer.MAX_VALUE);
		LayoutParams statusParams = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT);
		statusParams.topMargin = dp(context, IMAGE_GAP_DP);
		addView(statusView, statusParams);
		InterfaceAppearance.standardProgressText(statusView, false);
		setScene(scene, state);
	}

	void setScene(SoyjakPostArtwork scene, SoyjakPostArtwork.State state) {
		this.scene = scene != null ? scene : SoyjakPostArtwork.fromKey(null);
		setState(state);
	}

	void setState(SoyjakPostArtwork.State state) {
		SoyjakPostArtwork.State next = state != null ? state : SoyjakPostArtwork.State.SENDING;
		boolean changed = !stateSet || this.state != next;
		this.state = next;
		if (this.state == SoyjakPostArtwork.State.SENDING) {
			finalStarted = false;
		}
		generation++;
		stopDrawable();
		drawable = null;
		imageView.setImageDrawable(null);
		imageView.setVisibility(GONE);
		progressView.setVisibility(next == SoyjakPostArtwork.State.SENDING ? VISIBLE : GONE);
		if (changed) {
			stateSet = true;
			announced = false;
			statusView.setText(this.state.labelRes);
			maybeAnnounce();
		}
		render();
	}

	void setStatusColor(int color) {
		statusView.setTextColor(color);
	}

	void pause() {
		generation++;
		stopDrawable();
	}

	void resume() {
		if (attached && isShown()) {
			maybeAnnounce();
			render();
		}
	}

	void release() {
		generation++;
		attached = false;
		stopDrawable();
		imageView.setImageDrawable(null);
		drawable = null;
	}

	@Override
	protected void onAttachedToWindow() {
		super.onAttachedToWindow();
		attached = true;
		maybeAnnounce();
		render();
	}

	@Override
	protected void onDetachedFromWindow() {
		generation++;
		attached = false;
		stopDrawable();
		imageView.setImageDrawable(null);
		drawable = null;
		super.onDetachedFromWindow();
	}

	@Override
	protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
		super.onVisibilityChanged(changedView, visibility);
		if (visibility != VISIBLE || !isShown()) {
			pause();
		} else if (attached) {
			resume();
		}
	}

	@Override
	protected void onWindowVisibilityChanged(int visibility) {
		super.onWindowVisibilityChanged(visibility);
		if (visibility != VISIBLE) {
			pause();
		} else if (attached) {
			resume();
		}
	}

	private void render() {
		if (!attached || !isShown()) return;
		if (drawable instanceof AnimatedImageDrawable && ((AnimatedImageDrawable) drawable).isRunning()) return;
		final SoyjakPostArtwork.State requested = state;
		Context context = getContext().getApplicationContext();
		File still = SoyjakPostScenes.findFrame(context, scene.filename(requested, true));
		if (still == null) {
			progressView.setVisibility(requested == SoyjakPostArtwork.State.SENDING ? VISIBLE : GONE);
			imageView.setVisibility(GONE);
			return;
		}
		boolean animate = animationsEnabled() && (requested == SoyjakPostArtwork.State.SENDING || !finalStarted);
		File motion = animate ? SoyjakPostScenes.findFrame(context, scene.filename(requested, false)) : null;
		int token = ++generation;
		ConcurrentUtils.PARALLEL_EXECUTOR.execute(() -> {
			Drawable stillFrame = decode(still);
			ConcurrentUtils.HANDLER.post(() -> {
				if (token == generation && attached && isShown() && stillFrame != null) {
					showArtwork(stillFrame);
				}
			});
			Drawable animatedFrame = decode(motion);
			if (!(animatedFrame instanceof AnimatedImageDrawable)) return;
			AnimatedImageDrawable animated = (AnimatedImageDrawable) animatedFrame;
			animated.setRepeatCount(requested == SoyjakPostArtwork.State.SENDING
					? AnimatedImageDrawable.REPEAT_INFINITE : 0);
			ConcurrentUtils.HANDLER.post(() -> {
				if (token != generation || !attached || !isShown()) return;
				showArtwork(animated);
				animated.start();
				if (requested != SoyjakPostArtwork.State.SENDING) finalStarted = true;
			});
		});
	}

	private static Drawable decode(File file) {
		if (file == null) return null;
		try {
			return ImageDecoder.decodeDrawable(ImageDecoder.createSource(file));
		} catch (Exception ignored) {
			return null;
		}
	}

	private void showArtwork(Drawable artwork) {
		stopDrawable();
		drawable = artwork;
		imageView.setImageDrawable(artwork);
		imageView.setVisibility(VISIBLE);
		progressView.setVisibility(GONE);
	}

	@SuppressWarnings("deprecation")
	private void maybeAnnounce() {
		if (!announced && attached && isShown()) {
			announced = true;
			statusView.announceForAccessibility(statusView.getText());
		}
	}

	private void stopDrawable() {
		if (drawable instanceof AnimatedImageDrawable) {
			((AnimatedImageDrawable) drawable).stop();
		}
	}

	private static boolean animationsEnabled() {
		return InterfaceMotion.isEnabled() && AnimationUtils.areAnimatorsEnabled();
	}

	/** Compact success card over the Activity content. Returns null when no visible host exists. */
	@Nullable
	static View showSentOverlay(Activity activity, SoyjakPostArtwork scene) {
		if (activity == null || activity.isFinishing() || activity.isDestroyed()
				|| SoyjakPostScenes.findFrame(activity, scene.filename(SoyjakPostArtwork.State.SENT, true)) == null) {
			return null;
		}
		ViewGroup content = activity.findViewById(android.R.id.content);
		if (content == null || !content.isShown() || content.getWindowToken() == null) return null;
		FrameLayout overlay = new FrameLayout(activity);
		overlay.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));
		overlay.setClickable(false);
		overlay.setFocusable(false);
		overlay.setClipChildren(false);
		LinearLayout card = new LinearLayout(activity);
		card.setOrientation(VERTICAL);
		card.setGravity(Gravity.CENTER_HORIZONTAL);
		int padding = dp(activity, 16f);
		card.setPadding(padding, padding, padding, padding);
		card.setClickable(false);
		card.setFocusable(false);
		card.setElevation(dp(activity, 6f));
		GradientDrawable background = new GradientDrawable();
		background.setColor(ThemeEngine.getTheme(activity).card);
		background.setCornerRadius(dp(activity, 16f));
		card.setBackground(background);
		SoyjakPostSceneView sceneView = new SoyjakPostSceneView(activity);
		sceneView.setScene(scene, SoyjakPostArtwork.State.SENT);
		card.addView(sceneView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT));
		int screenWidth = activity.getResources().getDisplayMetrics().widthPixels;
		int cardWidth = Math.min(dp(activity, 220f), screenWidth - dp(activity, 32f));
		FrameLayout.LayoutParams cardParams = new FrameLayout.LayoutParams(cardWidth,
				ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
		cardParams.bottomMargin = dp(activity, 24f);
		overlay.addView(card, cardParams);
		content.addView(overlay);
		Runnable remove = () -> {
			if (overlay.getParent() instanceof ViewGroup) {
				((ViewGroup) overlay.getParent()).removeView(overlay);
			}
		};
		overlay.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
			@Override
			public void onViewAttachedToWindow(View view) {}

			@Override
			public void onViewDetachedFromWindow(View view) {
				overlay.removeCallbacks(remove);
			}
		});
		overlay.postDelayed(remove, SENT_OVERLAY_MS);
		return overlay;
	}

	private static int dp(Context context, float value) {
		return Math.round(value * context.getResources().getDisplayMetrics().density);
	}
}
