package com.mishiranu.dashchan.ui.gallery;

import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import com.mishiranu.dashchan.widget.AttachmentView;
import com.mishiranu.dashchan.widget.PhotoView;
import java.lang.ref.WeakReference;
import java.util.function.Predicate;

/** Shared photo/thumbnail coordinates for finger-driven Back and timed gallery transitions. */
final class PhotoTransitionGeometry {
	private PhotoTransitionGeometry() {}
	static void interpolate(RectF out, RectF from, RectF to, float value) {
		out.set(lerp(from.left, to.left, value), lerp(from.top, to.top, value),
				lerp(from.right, to.right, value), lerp(from.bottom, to.bottom, value));
	}
	static float lerp(float from, float to, float value) { return from + (to - from) * value; }
	static class Target {
		final WeakReference<View> view;
		final View root;
		final Predicate<View> bindingValid;
		final Rect visible = new Rect(), expected = new Rect();
		final int[] location = new int[2], photoLocation = new int[2];
		final RectF frame;
		final boolean crop;
		private final boolean allowClipping;
		private final int bottomInset;
		private final RectF animatedClip = new RectF();
		final Matrix globalMatrix = new Matrix();
		final float[] matrixValues = new float[9];
		Target(AttachmentView target, PhotoView photo) {
			this(target, photo, target.isCropEnabled(),
					attachmentBinding(target.getImageBindingGeneration(), target.isCropEnabled()));
		}
		Target(View target, PhotoView photo, boolean crop, Predicate<View> bindingValid) {
			this(target, photo, crop, bindingValid, false);
		}
		Target(View target, PhotoView photo, boolean crop, Predicate<View> bindingValid, boolean allowClipping) {
			this(target, photo, crop, bindingValid, allowClipping, 0);
		}
		Target(View target, PhotoView photo, boolean crop, Predicate<View> bindingValid, boolean allowClipping,
				int bottomInset) {
			view = new WeakReference<>(target); root = target.getRootView();
			this.bindingValid = bindingValid;
			this.allowClipping = allowClipping;
			this.bottomInset = bottomInset;
			if (!getVisibleThumbnail(target, expected)) expected.setEmpty();
			target.getLocationOnScreen(location); photo.getLocationOnScreen(photoLocation);
			frame = new RectF(location[0] - photoLocation[0], location[1] - photoLocation[1],
					location[0] - photoLocation[0] + target.getWidth(), location[1] - photoLocation[1] + target.getHeight());
			this.crop = crop;
		}
		private boolean getVisibleThumbnail(View thumbnail, Rect rect) {
			return thumbnail.getLocalVisibleRect(rect) && (bottomInset == 0
					|| rect.intersect(0, 0, thumbnail.getWidth(), thumbnail.getHeight() - bottomInset));
		}
		static Predicate<View> attachmentBinding(long generation, boolean crop) {
			return view -> {
				AttachmentView attachment = (AttachmentView) view;
				return attachment.getImageBindingGeneration() == generation && attachment.isCropEnabled() == crop;
			};
		}
		boolean valid(PhotoView photo) {
			return unavailableReason(photo) == null;
		}
		String unavailableReason(PhotoView photo) {
			globalMatrix.reset(); photo.transformMatrixToGlobal(globalMatrix); globalMatrix.getValues(matrixValues);
			if (Math.abs(matrixValues[Matrix.MSCALE_X] - 1f) > .001f || Math.abs(matrixValues[Matrix.MSCALE_Y] - 1f) > .001f
					|| Math.abs(matrixValues[Matrix.MSKEW_X]) > .001f || Math.abs(matrixValues[Matrix.MSKEW_Y]) > .001f)
				return "media_transformed";
			View target = view.get();
			if (target == null || !target.isAttachedToWindow() || target.getRootView() != root) return "thumbnail_detached";
			if (!bindingValid.test(target)) return "thumbnail_rebound";
			if (!target.isShown() || !getVisibleThumbnail(target, visible)) return "thumbnail_hidden";
			if (!visible.equals(expected)) return "thumbnail_visibility_changed";
			if (!allowClipping && (visible.width() != target.getWidth() || visible.height() != target.getHeight()))
				return "thumbnail_clipped";
			target.getLocationOnScreen(location); photo.getLocationOnScreen(photoLocation);
			if (frame.left != location[0] - photoLocation[0] || frame.top != location[1] - photoLocation[1]
					|| frame.width() != target.getWidth() || frame.height() != target.getHeight()) return "thumbnail_moved";
			return null;
		}
		/** Keep the full cell as the crop reference. Only the part under the sheet edge is clipped. */
		RectF clipFrame(RectF renderedFrame, float fraction) {
			if (!allowClipping || fraction <= 0f || expected.isEmpty()
					|| expected.width() == frame.width() && expected.height() == frame.height()) return null;
			float x = fraction * renderedFrame.width() / frame.width();
			float y = fraction * renderedFrame.height() / frame.height();
			animatedClip.set(renderedFrame.left + expected.left * x, renderedFrame.top + expected.top * y,
					renderedFrame.right - (frame.width() - expected.right) * x,
					renderedFrame.bottom - (frame.height() - expected.bottom) * y);
			return animatedClip;
		}
	}
}
