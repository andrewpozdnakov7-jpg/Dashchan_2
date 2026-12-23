package com.mishiranu.dashchan.ui.posting;

import android.animation.ValueAnimator;
import android.view.View;
import android.view.Window;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;
import android.window.OnBackInvokedDispatcher;
import androidx.annotation.RequiresApi;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryFragment.BackRoute;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.widget.BackMotionSpec;
import com.mishiranu.dashchan.widget.PredictiveBackMotion;
import com.mishiranu.dashchan.widget.PredictiveTransition;
import java.util.Objects;
import java.util.function.Supplier;

/** Previews the existing Back route while leaving the folder and selection in place. */
@RequiresApi(34)
final class AttachmentGallerySheetBack implements OnBackAnimationCallback {
	private final BottomSheetDialog dialog;
	private final View sheet, viewport, attachAction;
	private final Supplier<BackRoute> currentRoute;
	private final Runnable back;
	private final java.util.function.Consumer<Boolean> rootMotion;
	private PredictiveTransition transition;
	private BackRoute route;
	private int swipeEdge;
	private boolean gestureStarted, detached;

	private AttachmentGallerySheetBack(BottomSheetDialog dialog, View sheet, View viewport, View attachAction,
			Supplier<BackRoute> currentRoute, Runnable back, java.util.function.Consumer<Boolean> rootMotion) {
		this.rootMotion = rootMotion;
		this.dialog = dialog;
		this.sheet = sheet;
		this.viewport = viewport;
		this.attachAction = attachAction;
		this.currentRoute = currentRoute;
		this.back = back;
	}

	static AttachmentGallerySheetBack register(BottomSheetDialog dialog, View sheet, View viewport, View attachAction,
			Supplier<BackRoute> currentRoute, Runnable back, java.util.function.Consumer<Boolean> rootMotion) {
		var dispatcher = dialog.getOnBackInvokedDispatcher();
		var callback = new AttachmentGallerySheetBack(dialog, sheet, viewport, attachAction, currentRoute, back, rootMotion);
		dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback);
		return callback;
	}

	void unregister() {
		dialog.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(this);
		detached = true;
		finish();
	}

	@Override public void onBackStarted(BackEvent event) {
		if (transition != null && transition.isCommitting()) return;
		gestureStarted = true;
		BackRoute nextRoute = currentRoute.get();
		int nextEdge = event.getSwipeEdge();
		if (transition != null && nextEdge == swipeEdge && Objects.equals(route, nextRoute)
				&& transition.resumeCancelledGesture()) return;
		finish();
		route = nextRoute;
		swipeEdge = nextEdge;
		Window window = dialog.getWindow();
		BottomSheetBehavior<?> behavior = dialog.getBehavior();
		int state = behavior.getState();
		if (route == null || window == null || !sheet.isLaidOut() || !viewport.isLaidOut()
				|| !ValueAnimator.areAnimatorsEnabled() || !InterfaceMotion.isPredictiveBackEnabled()
				|| PredictiveBackMotion.isImeVisible(sheet)
				|| state != BottomSheetBehavior.STATE_EXPANDED && state != BottomSheetBehavior.STATE_COLLAPSED
						&& state != BottomSheetBehavior.STATE_HALF_EXPANDED) return;

		boolean root = route.folder() == null;
		boolean draggable = behavior.isDraggable();
		behavior.setDraggable(false);
		float y = sheet.getTranslationY();
		float actionY = attachAction != null ? attachAction.getTranslationY() : 0f;
		android.graphics.drawable.ColorDrawable scrim = new android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK);
		scrim.setBounds(0, 0, viewport.getWidth(), viewport.getHeight());
		scrim.setAlpha(0);
		if (!root) viewport.getOverlay().add(scrim);
		float dim = window.getAttributes().dimAmount;
		int height = sheet.getParent() instanceof View host
				? Math.max(sheet.getHeight(), host.getHeight() - sheet.getTop()) : sheet.getHeight();
		record("start root=" + root);
		BackRoute expected = route;
		if (root) rootMotion.accept(true);
		transition = new PredictiveTransition(sheet, new PredictiveTransition.Presentation() {
			@Override public boolean valid() { return dialog.isShowing() && expected.equals(currentRoute.get()); }
			@Override public void apply(float fraction) {
				if (root) {
					sheet.setTranslationY(y + height * fraction);
					if (attachAction != null) attachAction.setTranslationY(actionY + height * fraction);
					window.setDimAmount(dim * (1f - fraction));
				} else scrim.setAlpha(Math.round(BackMotionSpec.SCREEN_SCRIM_ALPHA * fraction));
			}
			@Override public void restore() {
				if (root) {
					sheet.setTranslationY(y);
					if (attachAction != null) attachAction.setTranslationY(actionY);
					window.setDimAmount(dim);
					rootMotion.accept(false);
				} else viewport.getOverlay().remove(scrim);
				behavior.setDraggable(draggable);
			}
		});
	}

	@Override public void onBackProgressed(BackEvent event) {
		if (transition != null) transition.progress(event.getProgress() * .85f);
	}

	@Override public void onBackCancelled() {
		gestureStarted = false;
		record("cancel");
		if (transition != null) transition.cancel();
	}

	@Override public void onBackInvoked() {
		if (!dialog.isShowing() || transition != null && transition.isCommitting()) return;
		BackRoute expected = currentRoute.get();
		record("invoke root=" + (expected != null && expected.folder() == null));
		if (gestureStarted && !Objects.equals(route, expected)) {
			gestureStarted = false;
			finish();
			return;
		}
		gestureStarted = false;
		if (PredictiveBackMotion.isImeVisible(sheet)) {
			finish();
			PredictiveBackMotion.hideIme(sheet);
			return;
		}
		if (transition != null && transition.isTracking() && transition.commit(() -> {
			if (detached || !dialog.isShowing() || !Objects.equals(expected, currentRoute.get())) return;
			if (expected != null && expected.folder() == null) {
				dialog.setDismissWithAnimation(false);
				Window window = dialog.getWindow();
				if (window != null) window.setWindowAnimations(0);
			}
			back.run();
		})) return;
		finish();
		back.run();
	}

	void geometryChanged() {
		// Drop an obsolete visual pose; an accepted Back still completes through its existing owner.
		finish();
	}

	private static void record(String event) {
		if (com.mishiranu.dashchan.media.VideoDiagnostics.isExtendedRecording())
			com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("back_attachment_folder " + event);
	}

	private void finish() {
		PredictiveTransition old = transition;
		transition = null;
		if (old != null) old.finish();
	}
}
