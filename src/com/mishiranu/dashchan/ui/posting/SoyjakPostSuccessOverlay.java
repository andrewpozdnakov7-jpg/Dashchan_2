package com.mishiranu.dashchan.ui.posting;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Animatable2;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.ui.ContentFragment;
import com.mishiranu.dashchan.ui.navigator.Page;
import com.mishiranu.dashchan.ui.navigator.PageFragment;
import com.mishiranu.dashchan.util.AnimationUtils;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.io.File;

/** Carries the visible posting card across the dialog-to-thread navigation. */
final class SoyjakPostSuccessOverlay extends FrameLayout implements DefaultLifecycleObserver {
	private static final int MOVE_MS = 300;
	private static final int EXIT_MS = 180;
	private static final float DIALOG_DIM = 0.4f;
	// Recovery only, if a decoder or drawable fails to report completion.
	private static final int COMPLETION_WATCHDOG_MS = 5000;

	private final FrameLayout host;
	private final FragmentActivity owner;
	private final String boardName;
	private final String threadNumber;
	private final int hostWidth;
	private final int hostHeight;
	private final Runnable completion;
	private final RectF target;
	private final RectF start;
	private final View scrim;
	private final LinearLayout card;
	private final ImageView artwork;
	private final TextView label;
	private final int cardWidth;
	private final int cardHeight;
	private final boolean movesFromDialog;
	private final Runnable watchdog = this::finish;
	private final View.OnLayoutChangeListener hostLayoutListener = this::onHostLayout;
	private final FragmentManager.FragmentLifecycleCallbacks navigationListener =
			new FragmentManager.FragmentLifecycleCallbacks() {
		@Override
		public void onFragmentResumed(@NonNull FragmentManager manager, @NonNull Fragment fragment) {
			if (!(fragment instanceof ContentFragment) || fragment instanceof PostingFragment) return;
			if (fragment instanceof PageFragment pageFragment) {
				Page page = pageFragment.getPage();
				if (page != null && page.is(Page.Content.POSTS, "soyjak", boardName, threadNumber)) return;
			}
			finish();
		}
	};
	private final Animatable2.AnimationCallback clipCallback = new Animatable2.AnimationCallback() {
		@Override
		public void onAnimationEnd(Drawable drawable) {
			if (drawable == clip && !finished) fadeOut();
		}
	};

	private ValueAnimator animator;
	private AnimatedImageDrawable clip;
	private Drawable stillImage;
	private boolean decoded;
	private boolean atDestination;
	private boolean exiting;
	private boolean finished;

	static boolean show(Activity activity, View sourceCard, SoyjakPostSceneView sourceScene,
			SoyjakPostArtwork scene, String boardName, String threadNumber, Runnable completion) {
		if (!(activity instanceof FragmentActivity owner) || activity.isFinishing() || activity.isDestroyed()
				|| !owner.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)
				|| !InterfaceMotion.isEnabled() || !AnimationUtils.areAnimatorsEnabled()) return false;
		View content = activity.findViewById(android.R.id.content);
		if (!(content instanceof FrameLayout host) || !host.isAttachedToWindow() || !host.isShown()
				|| host.getWidth() == 0 || host.getHeight() == 0) return false;
		File still = SoyjakPostScenes.findFrame(activity, scene.filename(SoyjakPostArtwork.State.SENT, true));
		File animation = SoyjakPostScenes.findFrame(activity, scene.filename(SoyjakPostArtwork.State.SENT, false));
		if (still == null || animation == null) return false;

		for (int i = host.getChildCount() - 1; i >= 0; i--) {
			if (host.getChildAt(i) instanceof SoyjakPostSuccessOverlay previous) previous.finish();
		}
		Rect available = availableBounds(activity, host);
		if (available.width() < dp(host, 120) || available.height() < dp(host, 110)) return false;
		RectF from = visibleBounds(sourceCard, host);
		Bitmap frame = from != null && sourceScene != null ? sourceScene.copyVisibleArtwork() : null;
		if (frame == null) from = null;

		SoyjakPostSuccessOverlay layer = new SoyjakPostSuccessOverlay(host, owner, available, from, frame,
				boardName, threadNumber, completion);
		host.addView(layer, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
		host.addOnLayoutChangeListener(layer.hostLayoutListener);
		owner.getLifecycle().addObserver(layer);
		if (threadNumber != null) {
			owner.getSupportFragmentManager().registerFragmentLifecycleCallbacks(layer.navigationListener, false);
		}
		if (layer.movesFromDialog) layer.postOnAnimation(layer::move);
		layer.postDelayed(layer.watchdog, COMPLETION_WATCHDOG_MS);
		layer.prepareClip(still, animation);
		return true;
	}

	private SoyjakPostSuccessOverlay(FrameLayout host, FragmentActivity owner, Rect available, RectF origin,
			Bitmap frame, String boardName, String threadNumber, Runnable completion) {
		super(host.getContext());
		this.host = host;
		this.owner = owner;
		this.boardName = boardName;
		this.threadNumber = threadNumber;
		this.hostWidth = host.getWidth();
		this.hostHeight = host.getHeight();
		this.completion = completion;
		movesFromDialog = origin != null;
		setClickable(false);
		setFocusable(false);
		setClipChildren(false);

		scrim = new View(getContext());
		scrim.setBackgroundColor(Color.BLACK);
		scrim.setAlpha(movesFromDialog ? DIALOG_DIM : 0f);
		scrim.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
		addView(scrim, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

		card = new LinearLayout(getContext());
		card.setOrientation(LinearLayout.VERTICAL);
		card.setGravity(Gravity.CENTER_HORIZONTAL);
		card.setPadding(dp(host, 16), dp(host, 12), dp(host, 16), dp(host, 12));
		card.setElevation(dp(host, 8));
		GradientDrawable background = new GradientDrawable();
		background.setColor(ThemeEngine.getTheme(getContext()).card);
		background.setCornerRadius(dp(host, 16));
		card.setBackground(background);
		card.setPivotX(0f);
		card.setPivotY(0f);

		cardWidth = Math.min(dp(host, 184), available.width() - dp(host, 24));
		int imageWidth = Math.max(1, cardWidth - dp(host, 32));
		artwork = new ImageView(getContext());
		artwork.setScaleType(ImageView.ScaleType.FIT_CENTER);
		artwork.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
		if (frame != null) artwork.setImageBitmap(frame);
		card.addView(artwork, new LinearLayout.LayoutParams(imageWidth, Math.round(imageWidth * 0.64f)));

		label = new TextView(getContext());
		label.setGravity(Gravity.CENTER);
		label.setText(R.string.soyjak_post_status_sent);
		// Status label: accessibility services announce live-region changes themselves.
		label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE);
		InterfaceAppearance.standardProgressText(label, false);
		LinearLayout.LayoutParams caption = new LinearLayout.LayoutParams(
				LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
		caption.topMargin = dp(host, 8);
		card.addView(label, caption);
		card.measure(View.MeasureSpec.makeMeasureSpec(cardWidth, View.MeasureSpec.EXACTLY),
				View.MeasureSpec.makeMeasureSpec(available.height(), View.MeasureSpec.AT_MOST));
		cardHeight = Math.max(1, card.getMeasuredHeight());

		float scale = Math.min(dp(host, 158) / (float) cardWidth,
				(available.height() - dp(host, 32)) / (float) cardHeight);
		scale = Math.min(1f, scale);
		// Avoid scaling down large-font status text.
		if (getResources().getConfiguration().fontScale > 1.15f) scale = Math.min(1f,
				(available.height() - dp(host, 32)) / (float) cardHeight);
		float bottom = available.bottom - dp(host, 20);
		float left = available.exactCenterX() - cardWidth * scale / 2f;
		target = new RectF(left, bottom - cardHeight * scale, left + cardWidth * scale, bottom);
		start = origin != null ? origin : target;
		place(0f);
		if (!movesFromDialog) card.setAlpha(0f);
		addView(card, new LayoutParams(cardWidth, cardHeight, Gravity.TOP | Gravity.LEFT));
	}

	private void move() {
		if (finished) return;
		// Changing the live-region description makes accessibility services announce the
		// status. View.announceForAccessibility is deprecated since Android 16.
		label.setContentDescription(label.getText());
		animate(movesFromDialog ? MOVE_MS : 160, fraction -> {
			place(fraction);
			scrim.setAlpha(movesFromDialog ? DIALOG_DIM * (1f - fraction) : 0f);
			if (!movesFromDialog) card.setAlpha(fraction);
		}, () -> {
			atDestination = true;
			playWhenReady();
		});
	}

	private void place(float fraction) {
		card.setTranslationX(mix(start.left, target.left, fraction));
		card.setTranslationY(mix(start.top, target.top, fraction));
		card.setScaleX(mix(start.width(), target.width(), fraction) / cardWidth);
		card.setScaleY(mix(start.height(), target.height(), fraction) / cardHeight);
	}

	private void prepareClip(File still, File animation) {
		ConcurrentUtils.PARALLEL_EXECUTOR.execute(() -> {
			Drawable stillResult = decode(still);
			Drawable animationResult = decode(animation);
			ConcurrentUtils.HANDLER.post(() -> {
				if (finished) return;
				stillImage = stillResult;
				clip = animationResult instanceof AnimatedImageDrawable drawable ? drawable : null;
				decoded = true;
				if (movesFromDialog) {
					playWhenReady();
				} else if (stillImage != null || clip != null) {
					artwork.setImageDrawable(stillImage != null ? stillImage : clip);
					move();
				} else {
					ClickableToast.show(R.string.soyjak_post_sent);
					finish();
				}
			});
		});
	}

	private void playWhenReady() {
		if (finished || !atDestination || !decoded) return;
		if (clip == null || !AnimationUtils.areAnimatorsEnabled()) {
			if (stillImage != null) artwork.setImageDrawable(stillImage);
			fadeOut();
			return;
		}
		clip.setRepeatCount(0);
		clip.registerAnimationCallback(clipCallback);
		artwork.setImageDrawable(clip);
		clip.start();
	}

	private void fadeOut() {
		if (exiting) return;
		exiting = true;
		animate(EXIT_MS, fraction -> {
			card.setAlpha(1f - fraction);
			card.setTranslationY(target.top + dp(host, 8) * fraction);
		}, this::finish);
	}

	private void animate(int duration, FrameUpdate update, Runnable end) {
		ValueAnimator motion = ValueAnimator.ofFloat(0f, 1f);
		animator = motion;
		motion.setDuration(InterfaceMotion.duration(duration));
		motion.setInterpolator(InterfaceMotion.STANDARD);
		motion.addUpdateListener(value -> update.apply((float) value.getAnimatedValue()));
		motion.addListener(new AnimatorListenerAdapter() {
			@Override
			public void onAnimationEnd(Animator animation) {
				if (animator == motion && !finished) {
					animator = null;
					end.run();
				}
			}
		});
		motion.start();
	}

	private interface FrameUpdate {
		void apply(float fraction);
	}

	@Override
	public void onPause(@NonNull LifecycleOwner owner) {
		finish();
	}

	@Override
	protected void onDetachedFromWindow() {
		super.onDetachedFromWindow();
		finish(false);
	}

	private void onHostLayout(View view, int left, int top, int right, int bottom,
			int oldLeft, int oldTop, int oldRight, int oldBottom) {
		if (view.getWidth() != hostWidth || view.getHeight() != hostHeight) finish();
	}

	private void finish() {
		finish(true);
	}

	private void finish(boolean removeView) {
		if (finished) return;
		finished = true;
		host.removeOnLayoutChangeListener(hostLayoutListener);
		owner.getLifecycle().removeObserver(this);
		if (threadNumber != null) {
			owner.getSupportFragmentManager().unregisterFragmentLifecycleCallbacks(navigationListener);
		}
		removeCallbacks(watchdog);
		if (animator != null) {
			ValueAnimator previous = animator;
			animator = null;
			previous.removeAllListeners();
			previous.cancel();
		}
		if (clip != null) {
			clip.unregisterAnimationCallback(clipCallback);
			clip.stop();
			clip = null;
		}
		artwork.setImageDrawable(null);
		stillImage = null;
		// Also covers external detachment, without re-entering the parent's removeView().
		if (removeView && getParent() instanceof ViewGroup parent) parent.removeView(this);
		completion.run();
	}

	private static Rect availableBounds(Activity activity, View host) {
		Rect result = new Rect(0, 0, host.getWidth(), host.getHeight());
		WindowInsetsCompat windowInsets = ViewCompat.getRootWindowInsets(host);
		if (windowInsets == null) return result;
		Insets safe = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
				| WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
		View decor = activity.getWindow().getDecorView();
		int[] h = new int[2];
		int[] d = new int[2];
		host.getLocationOnScreen(h);
		decor.getLocationOnScreen(d);
		if (!result.intersect(d[0] - h[0] + safe.left, d[1] - h[1] + safe.top,
				d[0] - h[0] + decor.getWidth() - safe.right, d[1] - h[1] + decor.getHeight() - safe.bottom)) {
			result.setEmpty();
		}
		return result;
	}

	private static RectF visibleBounds(View source, View host) {
		if (source == null || !source.isShown() || !source.isAttachedToWindow()) return null;
		Rect local = new Rect();
		if (!source.getLocalVisibleRect(local) || local.width() != source.getWidth()
				|| local.height() != source.getHeight()) return null;
		int[] s = new int[2];
		int[] h = new int[2];
		source.getLocationOnScreen(s);
		host.getLocationOnScreen(h);
		float x = s[0] - h[0], y = s[1] - h[1];
		return new RectF(x, y, x + source.getWidth(), y + source.getHeight());
	}

	private static Drawable decode(File file) {
		try {
			return ImageDecoder.decodeDrawable(ImageDecoder.createSource(file));
		} catch (Exception e) {
			return null;
		}
	}

	private static float mix(float from, float to, float fraction) {
		return from + (to - from) * fraction;
	}

	private static int dp(View view, float value) {
		return Math.round(value * view.getResources().getDisplayMetrics().density);
	}
}
