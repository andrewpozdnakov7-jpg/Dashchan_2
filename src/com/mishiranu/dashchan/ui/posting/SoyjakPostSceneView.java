package com.mishiranu.dashchan.ui.posting;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.annotation.NonNull;
import com.mishiranu.dashchan.util.AnimationUtils;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import java.io.File;

/**
 * One Soyjak posting scene: the artwork and its short status. The host supplies only the
 * scene and the state; decoding, animation, visibility and accessibility stay here.
 */
final class SoyjakPostSceneView extends LinearLayout {
	private static final float IMAGE_WIDTH_DP = 152f;
	private static final float IMAGE_HEIGHT_DP = 97f;
	private static final float IMAGE_GAP_DP = 8f;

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
		imageView = new ImageView(context);
		imageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
		imageView.setAdjustViewBounds(false);
		imageView.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
		addView(imageView, new LayoutParams(dp(context, IMAGE_WIDTH_DP), dp(context, IMAGE_HEIGHT_DP)));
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
		return SoyjakPostScenes.isSupported() && InterfaceMotion.isEnabled()
				&& AnimationUtils.areAnimatorsEnabled();
	}

	@Override
	protected void onMeasure(int widthSpec, int heightSpec) {
		int width = dp(getContext(), IMAGE_WIDTH_DP);
		if (MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED) {
			width = Math.max(1, Math.min(width, MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight()));
		}
		ViewGroup.LayoutParams params = imageView.getLayoutParams();
		params.width = width;
		params.height = Math.round(width * IMAGE_HEIGHT_DP / IMAGE_WIDTH_DP);
		super.onMeasure(widthSpec, heightSpec);
	}

	Bitmap copyVisibleArtwork() {
		if (!imageView.isShown() || imageView.getDrawable() == null
				|| imageView.getWidth() <= 0 || imageView.getHeight() <= 0) return null;
		Bitmap frame = Bitmap.createBitmap(imageView.getWidth(), imageView.getHeight(), Bitmap.Config.ARGB_8888);
		try {
			imageView.draw(new Canvas(frame));
			return frame;
		} catch (RuntimeException e) {
			frame.recycle();
			return null;
		}
	}

	private static int dp(Context context, float value) {
		return Math.round(value * context.getResources().getDisplayMetrics().density);
	}
}
