package com.mishiranu.dashchan.widget;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Dialog;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import androidx.annotation.RequiresApi;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.util.ResourceUtils;

/** One live dismissible surface. Never changes its logical open/closed state during progress. */
public final class PredictiveBackMotion {
	private View view;
	private ValueAnimator animator;
	private boolean tracking, committing;
	private Runnable committedAction;
	private float x, scaleX, scaleY, direction, distance, shrink, progress, gestureStartProgress;
	private final Runnable invalidate;
	private final View.OnAttachStateChangeListener attachment = new View.OnAttachStateChangeListener() {
		@Override public void onViewAttachedToWindow(View view) {}
		@Override public void onViewDetachedFromWindow(View view) { finish(); }
	};
	private final View.OnLayoutChangeListener layout = (v, l, t, r, b, ol, ot, or, ob) -> {
		if (r - l != or - ol || b - t != ob - ot) finish();
	};

	public PredictiveBackMotion() { this(() -> {}); }
	public PredictiveBackMotion(Runnable invalidate) { this.invalidate = invalidate; }
	public boolean isTracking() { return tracking; }
	public boolean isBusy() { return view != null; }
	public boolean isCommitting() { return committing; }
	public float getProgress() { return progress; }

	/** Keeps asynchronous dialog owners informed without replacing their cancel listeners. */
	public interface DialogDismissalListener {
		default void onStarted() {}
		default void onCancelled() {}
		default void onCommitted() {}
	}

	public static void installDialogDismissal(Dialog dialog) {
		installDialogDismissal(dialog, new DialogDismissalListener() {});
	}

	public static void installDialogDismissal(Dialog dialog, DialogDismissalListener listener) {
		Window window = dialog.getWindow();
		if (window != null && Build.VERSION.SDK_INT >= 34) Api34.install(dialog, window, listener);
	}

	@RequiresApi(34)
	private static final class Api34 {
		static void install(Dialog dialog, Window window, DialogDismissalListener listener) {
			View decor = window.getDecorView();
			if (Boolean.TRUE.equals(decor.getTag(R.id.predictive_dialog_dismissal))) return;
			decor.setTag(R.id.predictive_dialog_dismissal, Boolean.TRUE);
			android.window.OnBackInvokedDispatcher dispatcher = dialog.getOnBackInvokedDispatcher();
			class Callback implements android.window.OnBackAnimationCallback, View.OnAttachStateChangeListener {
				private final PredictiveBackMotion motion = new PredictiveBackMotion(this::motionChanged);
				private final Runnable navigationChanged = this::updateRegistration;
				private boolean registered, attached, gesture, imeOwned, committed, rollingBack;
				private com.mishiranu.dashchan.util.SystemNavigationMode.Observer navigationObserver;

				private void motionChanged() {
					if (rollingBack && !motion.isBusy()) {
						rollingBack = false;
						listener.onCancelled();
					}
				}
				private void updateRegistration() {
					boolean enabled = attached && InterfaceMotion.isPredictiveBackEnabled();
					if (enabled == registered) return;
					registered = enabled;
					if (enabled) dispatcher.registerOnBackInvokedCallback(
							android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this);
					else {
						dispatcher.unregisterOnBackInvokedCallback(this);
						if (gesture) { gesture = false; rollingBack = true; }
						imeOwned = false;
						motion.finish();
					}
				}

				@Override public void onBackStarted(android.window.BackEvent event) {
					if (committed) return;
					imeOwned = isImeVisible(decor);
					if (!imeOwned) {
						rollingBack = false;
						gesture = true;
						listener.onStarted();
						float direction = event.getSwipeEdge() == android.window.BackEvent.EDGE_LEFT ? 1f : -1f;
						float distance = Math.min(decor.getWidth() * BackMotionSpec.DIALOG_TRAVEL,
								ResourceUtils.obtainDensity(decor) * BackMotionSpec.DIALOG_MAX_TRAVEL_DP);
						if (!motion.resumeCancelledGesture(decor, direction))
							motion.start(decor, direction, distance, BackMotionSpec.DIALOG_SHRINK);
					}
				}
				@Override public void onBackProgressed(android.window.BackEvent event) { motion.progress(event.getProgress()); }
				@Override public void onBackCancelled() {
					imeOwned = false;
					if (gesture) { gesture = false; rollingBack = true; }
					motion.cancel();
					motionChanged();
				}
				@Override public void onBackInvoked() {
					if (!dialog.isShowing() || committed) return;
					boolean keyboard = imeOwned || isImeVisible(decor);
					imeOwned = false;
					if (keyboard) {
						if (gesture) { gesture = false; rollingBack = true; }
						motion.finish();
						if (isImeVisible(decor)) hideIme(decor);
						return;
					}
					gesture = rollingBack = false;
					committed = true;
					listener.onCommitted();
					if (!motion.commit(() -> {
						window.setWindowAnimations(0);
						dialog.cancel();
					})) dialog.cancel();
				}
				@Override public void onViewAttachedToWindow(View view) {
					if (attached) return;
					attached = true;
					committed = false;
					com.mishiranu.dashchan.util.SystemNavigationMode.addListener(navigationChanged);
					navigationObserver = new com.mishiranu.dashchan.util.SystemNavigationMode.Observer(decor, navigationChanged);
					navigationObserver.refresh();
					updateRegistration();
				}
				@Override public void onViewDetachedFromWindow(View view) {
					attached = false;
					com.mishiranu.dashchan.util.SystemNavigationMode.removeListener(navigationChanged);
					if (navigationObserver != null) { navigationObserver.close(); navigationObserver = null; }
					updateRegistration();
					motion.finish();
				}
			}
			Callback callback = new Callback();
			decor.addOnAttachStateChangeListener(callback);
			if (decor.isAttachedToWindow()) callback.onViewAttachedToWindow(decor);
		}
	}

	/** The IME owns the first Back; never preview removal of the screen underneath it. */
	public static boolean isImeVisible(View view) {
		WindowInsetsCompat insets = view != null ? ViewCompat.getRootWindowInsets(view) : null;
		return insets != null && insets.isVisible(WindowInsetsCompat.Type.ime());
	}

	public static void hideIme(View view) {
		android.view.inputmethod.InputMethodManager manager = (android.view.inputmethod.InputMethodManager)
				view.getContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
		if (manager != null) manager.hideSoftInputFromWindow(view.getWindowToken(), 0);
	}

	public static boolean hasExternalSurface(View view) {
		if (view.getVisibility() != View.VISIBLE) return false;
		if (view instanceof android.view.SurfaceView || view instanceof android.view.TextureView ||
				view instanceof android.webkit.WebView) return true;
		if (view instanceof ViewGroup) {
			ViewGroup group = (ViewGroup) view;
			for (int i = 0; i < group.getChildCount(); i++) if (hasExternalSurface(group.getChildAt(i))) return true;
		}
		return false;
	}

	public boolean start(View view, float direction, float distance, float shrink) {
		if (committing) return false;
		finish();
		if (view == null || view.getWidth() == 0 || view.getHeight() == 0 || hasExternalSurface(view) ||
				!ValueAnimator.areAnimatorsEnabled()) return false;
		this.view = view; this.direction = direction; this.distance = distance; this.shrink = shrink;
		x = view.getTranslationX(); scaleX = view.getScaleX(); scaleY = view.getScaleY();
		view.addOnAttachStateChangeListener(attachment); view.addOnLayoutChangeListener(layout);
		gestureStartProgress = 0f;
		tracking = true; apply(0f);
		return true;
	}

	public boolean resumeCancelledGesture(View expected, float direction) {
		if (view == null || view != expected || this.direction != direction || tracking || committing
				|| animator == null || !view.isAttachedToWindow() || !ValueAnimator.areAnimatorsEnabled()) return false;
		ValueAnimator old = animator; animator = null;
		old.removeAllUpdateListeners(); old.removeAllListeners(); old.cancel();
		gestureStartProgress = progress;
		tracking = true;
		return true;
	}

	public void progress(float value) {
		if (tracking) {
			float fraction = BackMotionSpec.fraction(value);
			apply(gestureStartProgress + (1f - gestureStartProgress) * fraction);
		}
	}

	private void apply(float value) {
		progress = value;
		if (view != null) {
			view.setTranslationX(x + direction * distance * value);
			float scale = 1f - shrink * Math.min(1f, value);
			view.setScaleX(scaleX * scale); view.setScaleY(scaleY * scale);
		}
		invalidate.run();
	}

	public void cancel() {
		if (!tracking) return;
		tracking = false; animate(0f, this::finish);
	}

	public boolean commit(Runnable dismiss) {
		if (!tracking) return false;
		tracking = false;
		committing = true;
		committedAction = dismiss;
		float exit = view.getWidth();
		if (view.getParent() instanceof View) {
			View parent = (View) view.getParent();
			exit = Math.max(exit, direction > 0f ? parent.getWidth() - view.getLeft() : view.getRight());
		}
		float end = distance > 0f ? (exit + Math.abs(x) + 1f) / distance : 1f;
		animate(end, this::finish);
		return true;
	}

	private void animate(float end, Runnable completion) {
		if (view == null || !view.isAttachedToWindow() || !ValueAnimator.areAnimatorsEnabled()) {
			completion.run(); return;
		}
		animator = ValueAnimator.ofFloat(progress, end);
		animator.setDuration(committing ? BackMotionSpec.COMPLETE_MS : BackMotionSpec.RECOVER_MS);
		animator.setInterpolator(BackMotionSpec.EASING);
		animator.addUpdateListener(a -> apply((float) a.getAnimatedValue()));
		animator.addListener(new AnimatorListenerAdapter() {
			@Override public void onAnimationEnd(Animator a) {
				if (animator == a) { animator = null; completion.run(); }
			}
		});
		animator.start();
	}

	public void finish() {
		// Claim before restoring Views: resize/detach/focus loss must complete an accepted
		// Back exactly once, even when cancellation dispatches animator callbacks inline.
		Runnable action = committedAction;
		committedAction = null;
		tracking = committing = false;
		ValueAnimator old = animator; animator = null;
		if (old != null) { old.removeAllUpdateListeners(); old.removeAllListeners(); old.cancel(); }
		if (view != null) {
			view.removeOnAttachStateChangeListener(attachment); view.removeOnLayoutChangeListener(layout);
			view.setTranslationX(x); view.setScaleX(scaleX); view.setScaleY(scaleY);
			// Pivots and alpha were never changed. In particular, do not turn an implicit
			// layout-dependent pivot into an explicit pivot while restoring this surface.
			view = null;
		}
		progress = 0f; invalidate.run();
		if (action != null) action.run();
	}
}
