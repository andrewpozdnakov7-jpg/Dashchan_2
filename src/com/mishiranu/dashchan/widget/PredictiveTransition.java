package com.mishiranu.dashchan.widget;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.view.View;

/** Fraction-driven local presentation. The caller alone owns the logical Back action. */
public final class PredictiveTransition {
	public interface Presentation {
		boolean valid();
		void apply(float fraction);
		/** Separate completion clock: a late release still gets the whole fade-through. */
		default void applyCommit(float fraction, float progress) { apply(fraction); }
		default android.animation.TimeInterpolator getCommitInterpolator() { return BackMotionSpec.EASING; }
		void restore();
	}
	private final View host;
	private final Presentation presentation;
	private float gestureStartFraction;
	private ValueAnimator animator;
	private boolean tracking = true, released, committing;
	private float fraction;
	private Runnable accepted;
	private final View.OnAttachStateChangeListener attachment = new View.OnAttachStateChangeListener() {
		@Override public void onViewAttachedToWindow(View view) {}
		@Override public void onViewDetachedFromWindow(View view) { finish(); }
	};
	private final View.OnLayoutChangeListener layout = (v, l, t, r, b, ol, ot, or, ob) -> {
		if (r - l != or - ol || b - t != ob - ot) finish();
	};
	public PredictiveTransition(View host, Presentation presentation) {
		this(host, presentation, 0f);
	}
	/** Adopt an already rendered opening pose; cancellation still recovers to fully open (0). */
	public PredictiveTransition(View host, Presentation presentation, float initialFraction) {
		this.host = host; this.presentation = presentation;
		gestureStartFraction = BackMotionSpec.fraction(initialFraction);
		fraction = gestureStartFraction;
		host.addOnAttachStateChangeListener(attachment); host.addOnLayoutChangeListener(layout);
		presentation.apply(fraction);
	}
	public boolean isBusy() { return !released; }
	public boolean isCommitting() { return committing && !released; }
	public boolean isTracking() { return tracking && !released; }
	public float getFraction() { return fraction; }
	public void progress(float value) {
		if (!isTracking()) return;
		if (!presentation.valid()) { finish(); return; }
		apply(gestureStartFraction + (1f - gestureStartFraction) * BackMotionSpec.fraction(value));
	}
	private void apply(float value) { fraction = value; presentation.apply(value); }
	public void cancel() {
		if (!isTracking()) return;
		tracking = false; animate(0f, BackMotionSpec.RECOVER_MS);
	}
	/** Reuse the current pose only while this same presentation is recovering from cancellation. */
	public boolean resumeCancelledGesture() {
		if (released || tracking || committing || animator == null || !presentation.valid()) return false;
		stopAnimator();
		gestureStartFraction = fraction;
		tracking = true;
		return true;
	}
	public boolean commit(Runnable action) {
		if (!isTracking() || !presentation.valid()) { finish(); return false; }
		tracking = false; committing = true; accepted = action;
		animate(1f, BackMotionSpec.COMPLETE_MS); return true;
	}
	private void animate(float end, long duration) {
		if (!host.isAttachedToWindow() || !ValueAnimator.areAnimatorsEnabled()) {
			if (committing) { fraction = end; presentation.applyCommit(end, 1f); } else apply(end);
			finish(); return;
		}
		float start = fraction;
		ValueAnimator next = ValueAnimator.ofFloat(0f, 1f); animator = next;
		next.setDuration(duration); next.setInterpolator(committing ? presentation.getCommitInterpolator() : BackMotionSpec.EASING);
		next.addUpdateListener(value -> {
			if (!presentation.valid()) { finish(); return; }
			float clock = (float) value.getAnimatedValue();
			float frame = start + (end - start) * clock;
			if (committing) { fraction = frame; presentation.applyCommit(frame, clock); } else apply(frame);
		});
		next.addListener(new AnimatorListenerAdapter() {
			@Override public void onAnimationEnd(Animator animation) { if (animator == animation) finish(); }
		});
		next.start();
	}
	public void finish() {
		if (released) return;
		released = true; tracking = false;
		Runnable action = accepted; accepted = null;
		stopAnimator();
		host.removeOnAttachStateChangeListener(attachment); host.removeOnLayoutChangeListener(layout);
		presentation.restore();
		// Teardown after acceptance completes once; before acceptance it only restores.
		if (action != null) action.run();
	}
	private void stopAnimator() {
		ValueAnimator old = animator; animator = null;
		if (old != null) { old.removeAllListeners(); old.removeAllUpdateListeners(); old.cancel(); }
	}
}
