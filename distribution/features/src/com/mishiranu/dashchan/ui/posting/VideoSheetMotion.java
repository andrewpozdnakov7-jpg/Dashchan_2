package com.mishiranu.dashchan.ui.posting;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.os.Build;
import android.view.View;
import android.view.Window;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.widget.PredictiveBackMotion;

/**
 * Only this dialog owns the edge-Back translation. BottomSheetBehavior continues to own
 * the top offset for a physical drag. Neither path commits an attachment change.
 */
final class VideoSheetMotion extends BottomSheetBehavior.BottomSheetCallback {
	private static final int CLOSE_MS = 200;
	private final BottomSheetDialog dialog;
	private final Window window;
	private final View sheet;
	private final BottomSheetBehavior<?> behavior;
	private float baseDim;
	private float progress;
	private float initialProgress;
	private boolean attached, tracking, closing;
	private boolean dragLocked, wasDraggable;
	private ValueAnimator animator;
	private Runnable unregister;

	VideoSheetMotion(BottomSheetDialog dialog) {
		this.dialog = dialog;
		window = dialog.getWindow();
		sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
		behavior = dialog.getBehavior();
		// Native drags already arrive at HIDDEN. Programmatic exits use a single animator below.
		dialog.setDismissWithAnimation(false);
		if (window != null && !enabled()) window.setWindowAnimations(0);
	}

	private static boolean enabled() {
		return InterfaceMotion.isEnabled() && InterfaceMotion.duration(CLOSE_MS) > 0;
	}

	void attach() {
		if (attached || window == null || sheet == null) return;
		attached = true;
		closing = false;
		baseDim = window.getAttributes().dimAmount;
		behavior.addBottomSheetCallback(this);
		if (Build.VERSION.SDK_INT >= 33) unregister = Api33.register(this);
	}

	void detach() {
		if (!attached) return;
		attached = false;
		if (unregister != null) { unregister.run(); unregister = null; }
		behavior.removeBottomSheetCallback(this);
		stopAnimation();
		unlockDragForBack();
		tracking = false;
		progress = 0f;
		sheet.setTranslationY(0f);
		// The window is being removed by its owner. Never deliver a pending UI action here.
	}

	boolean closing() { return closing; }

	private boolean idleSheet() {
		int state = behavior.getState();
		return state == BottomSheetBehavior.STATE_EXPANDED || state == BottomSheetBehavior.STATE_COLLAPSED;
	}

	private boolean ready() {
		return attached && dialog.isShowing() && sheet.isAttachedToWindow() && sheet.getHeight() > 0;
	}

	private void begin() {
		if (closing || !ready() || !idleSheet() || !enabled() || !InterfaceMotion.isPredictiveBackEnabled()
				|| PredictiveBackMotion.isImeVisible(sheet)) return;
		stopAnimation();
		lockDragForBack();
		initialProgress = progress;
		tracking = true;
	}

	static float preview(float from, float input) {
		// Keep the sheet partly visible until Android confirms the navigation.
		return from + (1f - from) * .85f * Math.max(0f, Math.min(1f, input));
	}

	private void update(float input) {
		if (tracking && ready() && !closing) move(preview(initialProgress, input));
	}

	private void restore() {
		if (!tracking || closing) return;
		tracking = false;
		animate(0f, InterfaceMotion.RECOVERY_DURATION, this::unlockDragForBack);
	}

	private void invoked() {
		if (!attached || !dialog.isShowing() || closing) return;
		if (PredictiveBackMotion.isImeVisible(sheet)) {
			restore();
			PredictiveBackMotion.hideIme(sheet);
		} else dialog.cancel();
	}

	void close(Runnable finish) {
		if (closing) return;
		closing = true;
		tracking = false;
		stopAnimation();
		if (window != null) window.setWindowAnimations(0);
		if (!ready() || !enabled() || !idleSheet()) {
			// Includes native STATE_HIDDEN, or destruction before the first layout.
			unlockDragForBack();
			finish.run();
			return;
		}
		int duration = Math.max(60, Math.round(CLOSE_MS * (1f - progress)));
		lockDragForBack();
		animate(1f, duration, () -> {
			unlockDragForBack();
			finish.run();
		});
	}

	private void lockDragForBack() {
		if (dragLocked) return;
		wasDraggable = behavior.isDraggable();
		dragLocked = true;
		behavior.setDraggable(false);
	}

	private void unlockDragForBack() {
		if (!dragLocked) return;
		dragLocked = false;
		behavior.setDraggable(wasDraggable);
	}

	private void animate(float target, int duration, Runnable end) {
		stopAnimation();
		if (progress == target || !enabled() || !ready()) {
			if (attached) move(target);
			if (end != null) end.run();
			return;
		}
		animator = ValueAnimator.ofFloat(progress, target);
		animator.setInterpolator(InterfaceMotion.STANDARD);
		animator.setDuration(duration);
		animator.addUpdateListener(value -> move((float) value.getAnimatedValue()));
		animator.addListener(new AnimatorListenerAdapter() {
			@Override public void onAnimationEnd(Animator animation) {
				if (animation != animator) return;
				animator = null;
				if (end != null && attached) end.run();
			}
		});
		animator.start();
	}

	private void stopAnimation() {
		if (animator == null) return;
		ValueAnimator running = animator;
		animator = null;
		running.removeAllListeners();
		running.removeAllUpdateListeners();
		running.cancel();
	}

	private void move(float amount) {
		progress = amount;
		float distance = sheet.getHeight();
		if (sheet.getParent() instanceof View parent) {
			distance = Math.max(distance, parent.getHeight() - sheet.getTop());
		}
		sheet.setTranslationY(distance * progress);
		dim(progress);
	}

	private void dim(float amount) {
		if (!attached) return;
		float dim = baseDim * (1f - Math.max(0f, Math.min(1f, amount)));
		if (window.getAttributes().dimAmount != dim) window.setDimAmount(dim);
	}

	@Override public void onSlide(@NonNull View child, float offset) {
		if (tracking || closing || animator != null || !attached) return;
		// Use the measured position, including when expanded and collapsed offsets coincide.
		if (child.getHeight() > 0 && child.getParent() instanceof View parent) {
			dim(1f - (parent.getHeight() - child.getTop()) / (float) child.getHeight());
		}
	}

	@Override public void onStateChanged(@NonNull View child, int state) {
		if (closing || !attached) return;
		if (state == BottomSheetBehavior.STATE_DRAGGING && (tracking || animator != null)) {
			tracking = false;
			stopAnimation();
			move(0f);
			unlockDragForBack();
		}
		if (state == BottomSheetBehavior.STATE_EXPANDED && !tracking && animator == null) dim(0f);
	}

	@RequiresApi(33)
	private static final class Api33 {
		static Runnable register(VideoSheetMotion owner) {
			var dispatcher = owner.dialog.getOnBackInvokedDispatcher();
			android.window.OnBackInvokedCallback callback = Build.VERSION.SDK_INT >= 34
					? Api34.callback(owner) : owner::invoked;
			// Dialog-local only. Supersede Material's scale animation; the format picker has its own window.
			dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback);
			return () -> dispatcher.unregisterOnBackInvokedCallback(callback);
		}
	}

	@RequiresApi(34)
	private static final class Api34 {
		static android.window.OnBackInvokedCallback callback(VideoSheetMotion owner) {
			return new android.window.OnBackAnimationCallback() {
				@Override public void onBackStarted(android.window.BackEvent event) { owner.begin(); }
				@Override public void onBackProgressed(android.window.BackEvent event) { owner.update(event.getProgress()); }
				@Override public void onBackCancelled() { owner.restore(); }
				@Override public void onBackInvoked() { owner.invoked(); }
			};
		}
	}
}
