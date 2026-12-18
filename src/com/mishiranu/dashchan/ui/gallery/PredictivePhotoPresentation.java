package com.mishiranu.dashchan.ui.gallery;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.graphics.BaseDrawable;
import com.mishiranu.dashchan.widget.AttachmentView;
import com.mishiranu.dashchan.widget.PhotoView;
import com.mishiranu.dashchan.widget.PredictiveTransition;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** Live-media renderer shared by both flavors; never changes a player or its zoom matrix. */
final class PredictivePhotoPresentation implements PredictiveTransition.Presentation, PhotoView.GalleryVideoReplacementOwner {
	// https://developer.android.com/design/ui/mobile/guides/patterns/predictive-back#full-screen-surfaces
	private static final android.view.animation.PathInterpolator SURFACE_EASING =
			new android.view.animation.PathInterpolator(.1f, .1f, 0f, 1f);
	private Runnable finishSession;
	private Runnable restoredCallback;
	void setFinishSession(Runnable finishSession) { this.finishSession = finishSession; }
	void setRestoredCallback(Runnable callback) { restoredCallback = callback; }
	@Override public void run() { if (finishSession != null) finishSession.run(); else restore(); }
	static class Target extends PhotoTransitionGeometry.Target {
		Target(AttachmentView target, PhotoView photo) { super(target, photo); }
		Target(View target, PhotoView photo, boolean crop, Predicate<View> bindingValid) {
			this(target, photo, crop, bindingValid, false);
		}
		Target(View target, PhotoView photo, boolean crop, Predicate<View> bindingValid, boolean allowClipping) {
			super(target, photo, crop, bindingValid, allowClipping);
		}
		Target(View target, PhotoView photo, boolean crop, Predicate<View> bindingValid, boolean allowClipping,
				int bottomInset) {
			super(target, photo, crop, bindingValid, allowClipping, bottomInset);
		}
	}
	private final ViewGroup root;
	private final PhotoView photo;
	private final View chrome;
	private final Target target;
	private final Bitmap grid;
	private final boolean gridLeased;
	private boolean restored;
	private final View gridLayerHost;
	private final BooleanSupplier ownerValid;
	private RectF image;
	private RectF visibleImage;
	private final RectF frame = new RectF();
	private final RectF visibleFrame = new RectF();
	private final RectF surfaceClip = new RectF();
	private boolean returnToGrid;
	private RectF replacementFrame, replacementVisibleFrame;
	private final RectF targetVisibleFrame = new RectF();
	private final RectF replacementTarget = new RectF();
	private float replacementFraction;
	private final Object item;
	private final Drawable background;
	private final int backgroundAlpha, accessibility, width, height;
	private long photoGeneration;
	private final int photoWidth, photoHeight;
	private final float photoAlpha, chromeAlpha;
	private final GalleryMotionController.Reveal reveal;
	private float mediaOpacity = 1f;
	private GalleryMotionController.PresentationFrame surface;
	private GalleryMotionController.PresentationFrame[] controls;
	private int surfaceWidth, surfaceHeight, surfaceLeft, surfaceTop;
	private BooleanSupplier surfaceCurrent;
	private final RectF surfaceImage = new RectF(), surfaceFrame = new RectF();
	private float fraction;
	private float commitProgress;
	private final BaseDrawable gridLayer = new BaseDrawable() {
		final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
		@Override public void draw(Canvas canvas) {
			if (grid != null && !grid.isRecycled()) {
				paint.setAlpha(Math.round(255 * (target != null ? fraction : GalleryFallbackMotion.incomingAlpha(commitProgress))));
				int saved = canvas.save();
				try {
					canvas.clipRect(getBounds());
					if (target == null) {
						float scale = GalleryFallbackMotion.incomingScale(commitProgress);
						canvas.scale(scale, scale, getBounds().exactCenterX(), getBounds().exactCenterY());
					}
					canvas.drawBitmap(grid, null, getBounds(), paint);
				} finally { canvas.restoreToCount(saved); }
			}
		}
	};
	PredictivePhotoPresentation(ViewGroup root, PhotoView photo, View chrome, Target target,
			Bitmap grid, Rect gridBounds, BooleanSupplier ownerValid) {
		this(root, photo, chrome, target, grid, gridBounds, ownerValid, null, new View[0]);
	}
	PredictivePhotoPresentation(ViewGroup root, PhotoView photo, View chrome, Target target,
			Bitmap grid, Rect gridBounds, BooleanSupplier ownerValid, View videoSurface, View[] videoControls) {
		this(root, photo, chrome, target, grid, gridBounds, ownerValid, videoSurface, videoControls, null);
	}
	PredictivePhotoPresentation(ViewGroup root, PhotoView photo, View chrome, Target target,
			Bitmap grid, Rect gridBounds, BooleanSupplier ownerValid, View videoSurface, View[] mediaControls, Object item) {
		this.root = root; this.photo = photo; this.chrome = chrome; this.target = target;
		this.item = item;
		this.grid = grid; this.ownerValid = ownerValid;
		gridLeased = com.mishiranu.dashchan.widget.BackPreviewBudget.retain(grid);
		image = photo.getGalleryImageBounds(); background = root.getBackground();
		if (image == null && !photo.hasImage()) image = new RectF(0, 0, photo.getWidth(), photo.getHeight());
		visibleImage = getClippedImage();
		photoGeneration = photo.getGalleryImageGeneration();
		photoWidth = photo.getWidth(); photoHeight = photo.getHeight();
		backgroundAlpha = background != null ? background.getAlpha() : 255;
		reveal = GalleryMotionController.getActiveReveal(photo);
		photoAlpha = reveal != null ? reveal.alpha : photo.getAlpha();
		chromeAlpha = chrome != null ? chrome.getAlpha() : 1f;
		width = root.getWidth(); height = root.getHeight(); accessibility = root.getImportantForAccessibility();
		surface = videoSurface != null ? new GalleryMotionController.PresentationFrame(videoSurface) : null;
		surfaceWidth = videoSurface != null ? videoSurface.getWidth() : 0;
		surfaceHeight = videoSurface != null ? videoSurface.getHeight() : 0;
		surfaceLeft = videoSurface != null ? videoSurface.getLeft() : 0;
		surfaceTop = videoSurface != null ? videoSurface.getTop() : 0;
		java.util.ArrayList<GalleryMotionController.PresentationFrame> frames = new java.util.ArrayList<>();
		for (View control : mediaControls) {
			if (control != null && control != chrome && control != root && control != photo && control != videoSurface
					&& frames.stream().noneMatch(f -> f.view == control)) {
				frames.add(new GalleryMotionController.PresentationFrame(control));
			}
		}
		controls = frames.toArray(new GalleryMotionController.PresentationFrame[0]);
		if (surface != null) surface.own(this);
		for (GalleryMotionController.PresentationFrame control : controls) control.own(this);
		root.setTag(R.id.gallery_motion_owner, this); photo.setTag(R.id.gallery_motion_owner, this);
		if (reveal != null) reveal.handoff(this, this::updatePhotoAlpha);
		// No temporary interactive View is added; keep the live hierarchy's accessibility focus.
		// PhotoView draws its framework overlay before its image. A targeted grid must be
		// below that image; a root overlay would paint over the shrinking photograph.
		gridLayerHost = grid != null && target != null ? photo : root;
		if (grid != null) {
			Rect bounds = new Rect(gridBounds);
			if (gridLayerHost == photo) {
				int[] from = new int[2], to = new int[2];
				root.getLocationOnScreen(from); photo.getLocationOnScreen(to);
				bounds.offset(from[0] - to[0], from[1] - to[1]);
			}
			gridLayer.setBounds(bounds); gridLayerHost.getOverlay().add(gridLayer);
		}
	}
	void setReturnToGrid(boolean returnToGrid) { this.returnToGrid = returnToGrid; }

	private RectF getClippedImage() {
		if (!photo.isZoomed() || image == null) return null;
		RectF visible = new RectF(image);
		if (!visible.intersect(0, 0, photo.getWidth(), photo.getHeight()) || visible.equals(image)) return null;
		return visible;
	}
	@Override public boolean canReplaceImage(Object replacementItem) {
		// Keep the exact item's thumbnail, animated drawable or video placeholder in one session.
		return !restored && surface == null && item != null && item == replacementItem && valid();
	}
	void startFromOpening(GalleryMotionController.OpeningFrame opening) {
		if (target == null || opening.visible == null || opening.fraction <= 0f || opening.fraction >= 1f) return;
		replacementFrame = new RectF(opening.visible);
		replacementFraction = opening.fraction;
		replacementTarget.set(target.frame);
		if (!target.crop) fitFrame(replacementTarget, image, target.frame);
	}
	@Override public float getPhotoAlphaForHandoff() { return photoAlpha; }
	@Override public void attachVideoSurface(View view, View[] mediaControls, BooleanSupplier current) {
		if (restored) return;
		if (!valid() || view == null || view.getWidth() <= 0 || view.getHeight() <= 0
				|| surface != null || view.getTag(R.id.gallery_motion_owner) != null) { run(); return; }
		java.util.ArrayList<GalleryMotionController.PresentationFrame> frames = new java.util.ArrayList<>(java.util.Arrays.asList(controls));
		for (View control : mediaControls) {
			if (control != null && control != chrome && control != root && control != photo && control != view
					&& frames.stream().noneMatch(f -> f.view == control)) {
				if (control.getTag(R.id.gallery_motion_owner) != null) { run(); return; }
				frames.add(new GalleryMotionController.PresentationFrame(control));
			}
		}
		surface = new GalleryMotionController.PresentationFrame(view);
		surfaceWidth = view.getWidth(); surfaceHeight = view.getHeight();
		surfaceLeft = view.getLeft(); surfaceTop = view.getTop(); surfaceCurrent = current;
		controls = frames.toArray(new GalleryMotionController.PresentationFrame[0]);
		surface.own(this);
		for (GalleryMotionController.PresentationFrame control : controls) control.own(this);
		apply(fraction);
	}
	@Override public void onImageReplaced() {
		if (restored) return;
		if (reveal != null) reveal.run();
		RectF next = photo.getGalleryImageBounds();
		if (next == null) { run(); return; }
		// Keep the visible rectangle at the current finger position, even when decoded
		// dimensions differ from the thumbnail metadata. Reversal still reaches the new rest bounds.
		RectF visible = fraction > 0f && fraction < 1f && !frame.isEmpty()
				? new RectF(frame) : null;
		if (visible != null && target != null && replacementFrame == null && !target.crop) fitFrame(visible, image, frame);
		replacementFrame = visible;
		replacementVisibleFrame = visible != null && visibleImage != null ? new RectF(visibleFrame) : null;
		replacementFraction = fraction;
		image = next;
		visibleImage = getClippedImage();
		if (replacementVisibleFrame != null && visibleImage == null) visibleImage = new RectF(image);
		if (target != null) {
			replacementTarget.set(target.frame);
			if (!target.crop) fitFrame(replacementTarget, image, target.frame);
		}
		photoGeneration = photo.getGalleryImageGeneration();
		apply(fraction);
	}
	private static void fitFrame(RectF out, RectF image, RectF bounds) {
		float scale = Math.min(bounds.width() / image.width(), bounds.height() / image.height());
		float halfWidth = image.width() * scale / 2f, halfHeight = image.height() * scale / 2f;
		out.set(bounds.centerX() - halfWidth, bounds.centerY() - halfHeight,
				bounds.centerX() + halfWidth, bounds.centerY() + halfHeight);
	}
	@Override public boolean valid() {
		if (surfaceCurrent != null && !surfaceCurrent.getAsBoolean()) return false;
		if (surface != null && (!surface.view.isAttachedToWindow()
				|| surface.view.getTag(R.id.gallery_motion_owner) != this
				|| surface.view.getWidth() != surfaceWidth || surface.view.getHeight() != surfaceHeight
				|| surface.view.getLeft() != surfaceLeft || surface.view.getTop() != surfaceTop)) return false;
		for (GalleryMotionController.PresentationFrame control : controls) {
			if (control.view.getTag(R.id.gallery_motion_owner) != this) return false;
		}
		return ownerValid.getAsBoolean() && root.isAttachedToWindow() && photo.isAttachedToWindow()
				&& root.getWidth() == width && root.getHeight() == height && image != null
				&& photo.getGalleryImageGeneration() == photoGeneration
				&& photo.getWidth() == photoWidth && photo.getHeight() == photoHeight
				&& root.getTag(R.id.gallery_motion_owner) == this && photo.getTag(R.id.gallery_motion_owner) == this
				&& (target == null || target.valid(photo)) && (grid == null || !grid.isRecycled());
	}
	@Override public void apply(float value) {
		fraction = value;
		float opacity = target != null ? 1f - value : GalleryFallbackMotion.outgoingAlpha(commitProgress);
		boolean crop = false;
		if (target != null && image != null) {
			if (replacementFrame != null && value < replacementFraction) {
				PhotoTransitionGeometry.interpolate(frame, image, replacementFrame, value / replacementFraction);
			} else if (replacementFrame != null) {
				PhotoTransitionGeometry.interpolate(frame, replacementFrame, replacementTarget,
						(value - replacementFraction) / (1f - replacementFraction));
			} else PhotoTransitionGeometry.interpolate(frame, image, target.frame, value);
			crop = value > 0f && (target.crop || replacementFrame != null);
		} else if (image != null) {
			// No matching thumbnail: a standard full-screen Back preview, not an arbitrary flight target.
			float progress = SURFACE_EASING.getInterpolation(value);
			float scale = GalleryFallbackMotion.previewScale(progress);
			RectF anchor = visibleImage != null ? visibleImage : image;
			scaleAround(frame, image, anchor, scale);
			if (replacementFrame != null) {
				float replacedAt = SURFACE_EASING.getInterpolation(replacementFraction);
				if (progress < replacedAt) PhotoTransitionGeometry.interpolate(frame, image, replacementFrame, progress / replacedAt);
				else {
					RectF destination = new RectF(image);
					destination.inset(image.width() * .05f, image.height() * .05f);
					PhotoTransitionGeometry.interpolate(frame, replacementFrame, destination,
							(progress - replacedAt) / Math.max(.000001f, 1f - replacedAt));
				}
			}
		}
		RectF clip = target != null ? target.clipFrame(frame, value) : null;
		if (visibleImage != null && image != null) {
			if (target != null) {
				targetVisibleFrame.set(target.frame);
				if (!target.crop) fitFrame(targetVisibleFrame, image, target.frame);
				RectF endClip = target.clipFrame(target.frame, 1f);
				if (endClip != null && !targetVisibleFrame.intersect(endClip)) targetVisibleFrame.set(endClip);
				if (replacementVisibleFrame != null && value < replacementFraction) {
					PhotoTransitionGeometry.interpolate(visibleFrame, visibleImage, replacementVisibleFrame,
							value / replacementFraction);
				} else if (replacementVisibleFrame != null) {
					PhotoTransitionGeometry.interpolate(visibleFrame, replacementVisibleFrame, targetVisibleFrame,
							(value - replacementFraction) / (1f - replacementFraction));
				} else PhotoTransitionGeometry.interpolate(visibleFrame, visibleImage, targetVisibleFrame, value);
			} else {
				float scale = frame.width() / image.width();
				visibleFrame.set(frame.left + (visibleImage.left - image.left) * scale,
						frame.top + (visibleImage.top - image.top) * scale,
						frame.left + (visibleImage.right - image.left) * scale,
						frame.top + (visibleImage.bottom - image.top) * scale);
			}
			clip = visibleFrame;
		}
		if (image != null) {
			photo.setGalleryFrame(this, frame, crop, clip);
			if (reveal != null) reveal.setFrame(image, frame, crop);
		}
		// With no incoming grid pixels, retain the outgoing media until the actual grid is shown.
		mediaOpacity = target != null && image != null || returnToGrid && grid == null ? 1f : opacity;
		updatePhotoAlpha();
		if (surface != null) {
			if (image != null) {
				surfaceImage.set(image); surfaceFrame.set(frame);
				float dx = photo.getLeft() - surfaceLeft, dy = photo.getTop() - surfaceTop;
				surfaceImage.offset(dx, dy); surfaceFrame.offset(dx, dy);
				RectF videoClip = null;
				if (visibleImage != null && clip != null) {
					surfaceClip.set(clip);
					surfaceClip.offset(dx, dy);
					videoClip = surfaceClip;
				}
				// An enlarged texture is clipped by its parent. Map the actually visible area
				// to the shrinking aperture, so the parent does not collapse below the target.
				if (target != null && visibleImage != null && videoClip != null) {
					surfaceImage.set(visibleImage); surfaceImage.offset(dx, dy);
					surfaceFrame.set(videoClip);
				}
				surface.frame(this, surfaceImage, surfaceFrame, crop, videoClip);
				surface.fade(this, mediaOpacity);
			} else surface.fade(this, mediaOpacity);
		}
		for (GalleryMotionController.PresentationFrame control : controls) control.fade(this, opacity);
		if (grid == null && !returnToGrid) {
			float scrim = target != null ? 1f - value : 1f - GalleryFallbackMotion.incomingAlpha(commitProgress);
			if (background != null && root.getBackground() == background) background.setAlpha(Math.round(backgroundAlpha * scrim));
		}
		if (chrome != null && (grid == null || target == null)) chrome.setAlpha(chromeAlpha * opacity);
		gridLayer.invalidateSelf();
	}
	private static void scaleAround(RectF out, RectF image, RectF anchor, float scale) {
		float x = anchor.centerX(), y = anchor.centerY();
		out.set(x + (image.left - x) * scale, y + (image.top - y) * scale,
				x + (image.right - x) * scale, y + (image.bottom - y) * scale);
	}
	private void updatePhotoAlpha() {
		if (!restored && photo.getTag(R.id.gallery_motion_owner) == this) {
			photo.setAlpha(photoAlpha * mediaOpacity * (reveal != null ? reveal.alphaFactor() : 1f));
		}
	}
	@Override public void applyCommit(float fraction, float progress) {
		commitProgress = progress;
		apply(fraction);
	}
	@Override public android.animation.TimeInterpolator getCommitInterpolator() {
		return target == null ? SURFACE_EASING : com.mishiranu.dashchan.widget.BackMotionSpec.EASING;
	}
	static float lerp(float from, float to, float value) { return from + (to - from) * value; }
	@Override public void restore() {
		if (restored) return; restored = true;
		finishSession = null;
		surfaceCurrent = null;
		gridLayerHost.getOverlay().remove(gridLayer); photo.clearGalleryFrame(this);
		if (reveal != null) reveal.run();
		if (surface != null) surface.release(this);
		for (GalleryMotionController.PresentationFrame control : controls) control.release(this);
		if (gridLeased) com.mishiranu.dashchan.widget.BackPreviewBudget.release(grid);
		if (photo.getTag(R.id.gallery_motion_owner) == this) { photo.setTag(R.id.gallery_motion_owner, null); photo.setAlpha(photoAlpha); }
		if (root.getTag(R.id.gallery_motion_owner) == this) {
			root.setTag(R.id.gallery_motion_owner, null); root.setImportantForAccessibility(accessibility);
			if (background != null && root.getBackground() == background) background.setAlpha(backgroundAlpha);
			if (chrome != null) chrome.setAlpha(chromeAlpha);
		}
		Runnable callback = restoredCallback; restoredCallback = null;
		if (callback != null) callback.run();
	}
}
