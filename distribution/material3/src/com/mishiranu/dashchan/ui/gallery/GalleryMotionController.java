package com.mishiranu.dashchan.ui.gallery;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import androidx.core.view.OneShotPreDrawListener;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.widget.AttachmentView;
import com.mishiranu.dashchan.widget.PhotoView;
import com.mishiranu.dashchan.widget.SnapshotDrawing;
import java.lang.ref.WeakReference;
import java.util.function.Predicate;

/** Media presentation only. Owns transient rendering, never item selection, zoom state or a player. */
public final class GalleryMotionController {
	private final View root;
	private WeakReference<View> source;
	private Predicate<View> sourceBinding;
	private boolean sourceCrop;
	private boolean sourceAllowClipping;
	private int sourceBottomInset;
	private Object sourceItem;
	private Scene scene;
	private View[] mediaChrome = new View[0];

	public GalleryMotionController(View root) {
		this.root = root;
		root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
			@Override public void onViewAttachedToWindow(View view) {}
			@Override public void onViewDetachedFromWindow(View view) { finish(); }
		});
		root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
			if (scene != null && (scene.exit || scene.animator != null) && or > ol && ob > ot &&
					(r - l != or - ol || b - t != ob - ot)) finish();
		});
	}

	public void setSource(View view) {
		if (view instanceof AttachmentView attachment) {
			boolean crop = attachment.isCropEnabled();
			setSource(attachment, crop, PhotoTransitionGeometry.Target.attachmentBinding(
					attachment.getImageBindingGeneration(), crop), false, 0);
		} else {
			setSource(null, false, null, false, 0);
		}
	}
	void setAttachmentSource(View view, String key, boolean crop, int bottomInset) {
		setSource(view, crop, target -> key.equals(target.getTag(R.id.attachment_gallery_binding)), true, bottomInset);
	}
	private void setSource(View view, boolean crop, Predicate<View> binding, boolean allowClipping, int bottomInset) {
		source = view != null ? new WeakReference<>(view) : null;
		sourceCrop = crop;
		sourceBinding = binding;
		sourceAllowClipping = allowClipping;
		sourceBottomInset = bottomInset;
		sourceItem = null;
	}
	public void setMediaChrome(View[] views) { mediaChrome = views != null ? views.clone() : new View[0]; }

	public void enter(PhotoView photo, Object item, View chrome, boolean restoring) {
		enter(photo, item, chrome, restoring, null);
	}
	public void enter(PhotoView photo, Object item, View chrome, boolean restoring, View surface) {
		finish();
		sourceItem = item;
		if (restoring || !enabled() || photo == null) return;
		start(photo, chrome, false, null, item, surface);
	}

	/** A caller must consume Back once true is returned. Repeated Back cannot dismiss twice. */
	public boolean close(PhotoView photo, Object item, View chrome, Runnable dismiss) {
		return close(photo, item, chrome, dismiss, null);
	}
	public boolean close(PhotoView photo, Object item, View chrome, Runnable dismiss, View surface) {
		if (scene != null && scene.exit) return true;
		finish();
		if (!enabled() || photo == null || !photo.hasImage() || !root.isAttachedToWindow()) return false;
		start(photo, chrome, true, dismiss, item, surface);
		return true;
	}
	public boolean closeFromSwipe(PhotoView photo, Object item, View chrome, Runnable dismiss) {
		if (scene != null && scene.exit) return true;
		finish();
		if (!enabled() || photo == null || !photo.hasImage() || !root.isAttachedToWindow() || photo.isZoomed() || photo.isScaling()) return false;
		start(photo, chrome, true, dismiss, item, null, true);
		return true;
	}

	private boolean enabled() { return InterfaceMotion.isEnabled() && ValueAnimator.areAnimatorsEnabled(); }
	private void start(PhotoView photo, View chrome, boolean exit, Runnable dismiss, Object item, View surface) {
		start(photo, chrome, exit, dismiss, item, surface, false);
	}
	private void start(PhotoView photo, View chrome, boolean exit, Runnable dismiss, Object item, View surface, boolean fromSwipe) {
		photo.finishGalleryPresentation();
		photo.clearInitialScaleAnimationData();
		install(new Scene(photo, chrome, exit, dismiss, item, surface, fromSwipe));
	}
	void install(Scene next) { finish(); scene = next; next.prepare(); }

	private PhotoTransitionGeometry.Target target(PhotoView photo, Object item) {
		View view = source != null ? source.get() : null;
		if (view == null || item != sourceItem || !sourceBinding.test(view) ||
				!view.isAttachedToWindow() || !view.isShown() || view.getWidth() == 0 || view.getHeight() == 0) return null;
		PhotoTransitionGeometry.Target target = new PhotoTransitionGeometry.Target(view, photo, sourceCrop,
				sourceBinding, sourceAllowClipping, sourceBottomInset);
		return target.valid(photo) ? target : null;
	}

	public void finish() { if (scene != null) scene.run(); }
	public boolean isClosing() { return scene != null && scene.exit; }
	boolean canHandoffOpening(PhotoView photo, Object item) {
		return scene != null && !scene.released && !scene.exit && scene.photo == photo && scene.item == item
				&& root.isAttachedToWindow() && photo.isAttachedToWindow() && photo.getWidth() > 0 && photo.getHeight() > 0
				&& root.getTag(R.id.gallery_motion_owner) == scene && photo.getTag(R.id.gallery_motion_owner) == scene
				&& (scene.thumbnailTarget == null || scene.thumbnailTarget.valid(photo));
	}
	static final class OpeningFrame {
		final float fraction;
		final RectF visible;
		OpeningFrame(float fraction, RectF visible) { this.fraction = fraction; this.visible = visible; }
	}
	OpeningFrame takeOpening(PhotoView photo, Object item) {
		if (!canHandoffOpening(photo, item)) return null;
		Scene opening = scene;
		RectF visible = opening.thumbnail != null && !opening.renderedFrame.isEmpty()
				? new RectF(opening.renderedFrame) : null;
		if (visible != null && !opening.crop && opening.image != null) {
			float scale = Math.min(visible.width() / opening.image.width(), visible.height() / opening.image.height());
			float x = visible.centerX(), y = visible.centerY();
			float halfWidth = opening.image.width() * scale / 2f, halfHeight = opening.image.height() * scale / 2f;
			visible.set(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight);
		}
		OpeningFrame frame = new OpeningFrame(1f - opening.progress, visible);
		// Release listeners and restore baselines synchronously; the next owner applies
		// this pose before the UI thread can draw. An exit/dismissal is never transferred.
		opening.run();
		return frame;
	}
	public static void finishHost(View host) {
		Object owner = host.getTag(R.id.gallery_motion_owner);
		if (owner instanceof Runnable) ((Runnable) owner).run();
	}
	public static boolean blocks(View host) { return host.getTag(R.id.gallery_motion_owner) != null; }

	/** Paired grid/photo mode changes use the same wall-clock phases and settle to logical visibility. */
	public static boolean mode(View view, boolean enter, int duration, boolean scaleContent) {
		Object old = view.getTag(R.id.gallery_motion_owner);
		if (old instanceof Mode) ((Mode) old).run();
		if (!InterfaceMotion.isEnabled()) return false;
		view.animate().setListener(null).cancel();
		view.setAlpha(1f); view.setScaleX(1f); view.setScaleY(1f);
		Mode mode = new Mode(view, enter, scaleContent);
		mode.start(duration);
		return true;
	}
	private static final class Mode implements Runnable {
		final View view;
		final boolean enter;
		final boolean scaleContent;
		final float alpha, scaleX, scaleY;
		final int accessibility;
		ValueAnimator animator;
		boolean released;
		Mode(View view, boolean enter, boolean scaleContent) {
			this.view = view; this.enter = enter; this.scaleContent = scaleContent;
			alpha = view.getAlpha(); scaleX = view.getScaleX(); scaleY = view.getScaleY();
			accessibility = view.getImportantForAccessibility();
		}
		void start(int duration) {
			view.setTag(R.id.gallery_motion_owner, this); view.setVisibility(View.VISIBLE);
			view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
			if (duration <= 0 || !ValueAnimator.areAnimatorsEnabled()) { run(); return; }
			apply(0f);
			animator = ValueAnimator.ofFloat(0f, 1f); animator.setDuration(duration); animator.setInterpolator(input -> input);
			animator.addUpdateListener(value -> {
				if (!InterfaceMotion.isEnabled() || !view.isAttachedToWindow() || view.getTag(R.id.gallery_motion_owner) != this) { run(); return; }
				apply((float) value.getAnimatedValue());
			});
			animator.addListener(new AnimatorListenerAdapter() { @Override public void onAnimationEnd(Animator animation) { run(); } });
			animator.start();
		}
		void apply(float clock) {
			float eased = InterfaceMotion.STANDARD.getInterpolation(clock);
			view.setAlpha(alpha * (enter ? GalleryMotionSpec.incomingAlpha(clock) : GalleryMotionSpec.outgoingAlpha(clock)));
			float scale = scaleContent ? (enter ? .96f + .04f * eased : 1f - .02f * eased) : 1f;
			view.setScaleX(scaleX * scale); view.setScaleY(scaleY * scale);
		}
		@Override public void run() {
			if (released) return; released = true;
			if (animator != null) { animator.cancel(); animator = null; }
			if (view.getTag(R.id.gallery_motion_owner) == this) {
				view.setTag(R.id.gallery_motion_owner, null); view.setAlpha(alpha); view.setScaleX(scaleX); view.setScaleY(scaleY);
				view.setVisibility(enter ? View.VISIBLE : View.GONE);
				view.setImportantForAccessibility(accessibility);
			}
		}
	}

	final class Scene implements PhotoView.GalleryVideoReplacementOwner {
		final PhotoView photo;
		PresentationFrame surface;
		PresentationFrame[] controls;
		java.util.function.BooleanSupplier surfaceCurrent;
		final View chrome;
		final Object item;
		final boolean exit;
		final Runnable dismiss;
		final Drawable background;
		final float alpha, chromeAlpha;
		final int backgroundAlpha, accessibility, chromeAccessibility;
		final Runnable watchdog = this;
		RectF image, thumbnail;
		PhotoTransitionGeometry.Target thumbnailTarget;
		final RectF renderedFrame = new RectF();
		RectF rebaseFrame;
		float progress, rebaseAt;
		final boolean fromSwipe;
		final RectF swipeFrame;
		final float swipeAlpha;
		boolean crop;
		boolean released;
		OneShotPreDrawListener preDraw;
		ValueAnimator animator;
		final View.OnLayoutChangeListener photoLayout = (v, l, t, r, b, ol, ot, or, ob) -> {
			if (isPreparingImage()) requestStart();
		};

		Scene(PhotoView photo, View chrome, boolean exit, Runnable dismiss, Object item) {
			this(photo, chrome, exit, dismiss, item, null);
		}
		Scene(PhotoView photo, View chrome, boolean exit, Runnable dismiss, Object item, View surface) {
			this(photo, chrome, exit, dismiss, item, surface, false);
		}
		Scene(PhotoView photo, View chrome, boolean exit, Runnable dismiss, Object item, View surface, boolean fromSwipe) {
			this.photo = photo; this.chrome = chrome; this.exit = exit; this.dismiss = dismiss; this.item = item;
			this.fromSwipe = fromSwipe;
			swipeFrame = fromSwipe ? photo.getGallerySwipeBounds() : null;
			swipeAlpha = fromSwipe ? photo.getGallerySwipeAlpha() : 1f;
			this.surface = surface != null ? new PresentationFrame(surface) : null;
			java.util.ArrayList<PresentationFrame> controls = new java.util.ArrayList<>();
			for (View view : mediaChrome) {
				if (view != null && view != surface && view != photo && view != chrome && view != root
						&& controls.stream().noneMatch(frame -> frame.view == view)) controls.add(new PresentationFrame(view));
			}
			this.controls = controls.toArray(new PresentationFrame[0]);
			alpha = photo.getAlpha(); chromeAlpha = chrome != null ? chrome.getAlpha() : 1f;
			background = root.getBackground(); backgroundAlpha = background != null ? background.getAlpha() : 255;
			accessibility = root.getImportantForAccessibility();
			chromeAccessibility = chrome != null ? chrome.getImportantForAccessibility() : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO;
		}
		void prepare() {
			photo.addOnLayoutChangeListener(photoLayout);
			root.setTag(R.id.gallery_motion_owner, this); photo.setTag(R.id.gallery_motion_owner, this);
			if (surface != null) surface.own(this);
			for (PresentationFrame control : controls) control.own(this);
			root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
			if (chrome != null) {
				chrome.setTag(R.id.gallery_motion_owner, this);
				chrome.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
			}
			if (!exit) {
				photo.setAlpha(0f);
				if (surface != null) surface.fade(this, 0f);
				for (PresentationFrame control : controls) control.fade(this, 0f);
				if (background != null) background.setAlpha(0);
				if (chrome != null) chrome.setAlpha(0f);
			}
			root.postDelayed(watchdog, 600);
			requestStart();
		}
		private void requestStart() {
			if (released || preDraw != null || animator != null) return;
			preDraw = OneShotPreDrawListener.add(root, () -> {
				preDraw = null;
				if (released) return;
				if (!enabled() || !root.isAttachedToWindow()) { run(); return; }
				if (photo.getWidth() == 0 || photo.getHeight() == 0) return;
				image = photo.getGalleryImageBounds();
				// An original/thumbnail arriving before the bounded watchdog can still start the entrance.
				if (!exit && image == null) return;
				root.removeCallbacks(watchdog);
				thumbnailTarget = photo.isGalleryImageAtRest() || fromSwipe ? target(photo, item) : null;
				thumbnail = thumbnailTarget != null ? thumbnailTarget.frame : null;
				crop = thumbnailTarget != null && thumbnailTarget.crop;
				if (image == null) thumbnail = null;
				apply(0f);
				animator = ValueAnimator.ofFloat(0f, 1f);
				animator.setDuration(exit ? GalleryMotionSpec.EXIT : GalleryMotionSpec.ENTER);
				animator.setInterpolator(InterfaceMotion.STANDARD);
				animator.addUpdateListener(value -> {
					if (!enabled() || photo.getTag(R.id.gallery_motion_owner) != this ||
							root.getTag(R.id.gallery_motion_owner) != this || !photo.isAttachedToWindow()) { run(); return; }
					if (thumbnailTarget != null && !thumbnailTarget.valid(photo)) { run(); return; }
					apply((float) value.getAnimatedValue());
				});
				animator.addListener(new AnimatorListenerAdapter() {
					@Override public void onAnimationEnd(Animator animation) { run(); }
				});
				animator.start();
			});
			root.invalidate();
		}
		void apply(float progress) {
			if (surfaceCurrent != null && !surfaceCurrent.getAsBoolean()) { run(); return; }
			this.progress = progress;
			float amount = exit ? 1f - progress : progress;
			for (PresentationFrame control : controls) control.fade(this, amount);
			if (background != null && root.getBackground() == background) background.setAlpha(Math.round(backgroundAlpha * amount));
			if (chrome != null && chrome.getTag(R.id.gallery_motion_owner) == this) chrome.setAlpha(chromeAlpha * amount);
			if (thumbnail != null) {
				photo.setAlpha(alpha * (fromSwipe ? PhotoTransitionGeometry.lerp(swipeAlpha, 1f, progress) : 1f));
				if (exit) PhotoTransitionGeometry.interpolate(renderedFrame, fromSwipe && swipeFrame != null ? swipeFrame : image, thumbnail, progress);
				else PhotoTransitionGeometry.interpolate(renderedFrame, rebaseFrame != null ? rebaseFrame : thumbnail, image,
						rebaseFrame != null ? Math.max(0f, Math.min(1f, (progress - rebaseAt) / (1f - rebaseAt))) : progress);
				float thumbnailFraction = exit ? progress : 1f - progress;
				photo.setGalleryFrame(this, renderedFrame, crop && thumbnailFraction > 0f,
						thumbnailTarget != null ? thumbnailTarget.clipFrame(renderedFrame, thumbnailFraction) : null);
				if (surface != null) {
					RectF surfaceImage = new RectF(image), surfaceClip = new RectF(renderedFrame);
					float dx = photo.getLeft() - surface.view.getLeft(), dy = photo.getTop() - surface.view.getTop();
					surfaceImage.offset(dx, dy); surfaceClip.offset(dx, dy);
					surface.frame(this, surfaceImage, surfaceClip, crop);
					surface.fade(this, 1f);
				}
			} else {
				photo.setAlpha(alpha * amount * (fromSwipe ? swipeAlpha : 1f));
				if (fromSwipe && swipeFrame != null) photo.setGalleryFrame(this, swipeFrame, false);
				if (surface != null) surface.fade(this, amount);
			}
		}
		@Override public boolean canReplaceImage(Object replacementItem) {
			return !released && !exit && item == replacementItem && scene == this
					&& (surface == null || surface.view.getTag(R.id.gallery_motion_owner) == this)
					&& progress < 1f && photo.getTag(R.id.gallery_motion_owner) == this && root.getTag(R.id.gallery_motion_owner) == this;
		}
		@Override public float getPhotoAlphaForHandoff() { return alpha; }
		@Override public void attachVideoSurface(View view, View[] mediaControls, java.util.function.BooleanSupplier current) {
			if (released) return;
			if (!canReplaceImage(item) || view == null || surface != null && surface.view != view
					|| view.getTag(R.id.gallery_motion_owner) != null && view.getTag(R.id.gallery_motion_owner) != this) { run(); return; }
			java.util.ArrayList<PresentationFrame> frames = new java.util.ArrayList<>(java.util.Arrays.asList(controls));
			for (View control : mediaControls) {
				if (control != null && control != chrome && control != root && control != photo && control != view
						&& frames.stream().noneMatch(frame -> frame.view == control)) {
					if (control.getTag(R.id.gallery_motion_owner) != null) { run(); return; }
					frames.add(new PresentationFrame(control));
				}
			}
			// The pager already owns an empty surface container before its TextureView arrives.
			// Keep its original baseline, and join newly created player controls to the same clock.
			if (surface == null) surface = new PresentationFrame(view);
			surfaceCurrent = current;
			controls = frames.toArray(new PresentationFrame[0]);
			surface.own(this);
			for (PresentationFrame control : controls) control.own(this);
			if (animator != null) apply(progress); else surface.fade(this, 0f);
			if (animator == null) for (PresentationFrame control : controls) control.fade(this, 0f);
		}
		@Override public boolean isPreparingImage() { return !released && !exit && animator == null; }
		@Override public void onImageReplaced() {
			if (released || exit) return;
			if (animator == null) { requestStart(); return; }
			RectF nextImage = photo.getGalleryImageBounds();
			if (nextImage == null) { run(); return; }
			if (thumbnail != null && !renderedFrame.isEmpty()) { rebaseFrame = new RectF(renderedFrame); rebaseAt = progress; }
			image = nextImage;
			apply(progress);
		}
		@Override public void run() {
			if (released) return;
			released = true;
			surfaceCurrent = null;
			if (scene == this) scene = null;
			root.removeCallbacks(watchdog);
			photo.removeOnLayoutChangeListener(photoLayout);
			if (preDraw != null) { preDraw.removeListener(); preDraw = null; }
			if (animator != null) { animator.cancel(); animator = null; }
			photo.clearGalleryFrame(this);
			if (surface != null) surface.release(this);
			for (PresentationFrame control : controls) control.release(this);
			if (photo.getTag(R.id.gallery_motion_owner) == this) { photo.setTag(R.id.gallery_motion_owner, null); photo.setAlpha(alpha); }
			if (chrome != null && chrome.getTag(R.id.gallery_motion_owner) == this) {
				chrome.setTag(R.id.gallery_motion_owner, null); chrome.setAlpha(chromeAlpha);
				chrome.setImportantForAccessibility(chromeAccessibility);
			}
			if (root.getTag(R.id.gallery_motion_owner) == this) {
				root.setTag(R.id.gallery_motion_owner, null); root.setImportantForAccessibility(accessibility);
				if (background != null && root.getBackground() == background) background.setAlpha(backgroundAlpha);
			}
			if (dismiss != null) dismiss.run();
		}
	}

	/** Transform a container, not its TextureView/decoder or the user's gesture matrix. */
	static final class PresentationFrame {
		final View view;
		final float alpha, x, y, scaleX, scaleY, pivotX, pivotY;
		final Rect clip;
		PresentationFrame(View view) {
			this.view = view;
			alpha = view.getAlpha(); x = view.getTranslationX(); y = view.getTranslationY();
			scaleX = view.getScaleX(); scaleY = view.getScaleY(); pivotX = view.getPivotX(); pivotY = view.getPivotY();
			clip = view.getClipBounds();
		}
		void own(Object owner) { view.setTag(R.id.gallery_motion_owner, owner); }
		void fade(Object owner, float amount) {
			if (view.getTag(R.id.gallery_motion_owner) == owner) view.setAlpha(alpha * amount);
		}
		void frame(Object owner, RectF image, RectF target, boolean crop) {
			frame(owner, image, target, crop, null);
		}
		void frame(Object owner, RectF image, RectF target, boolean crop, RectF visibleFrame) {
			if (view.getTag(R.id.gallery_motion_owner) != owner || image.width() <= 0f || image.height() <= 0f) return;
			float sx = target.width() / image.width(), sy = target.height() / image.height();
			float scale = crop ? Math.max(sx, sy) : Math.min(sx, sy);
			if (scale <= 0f) return;
			view.setPivotX(0f); view.setPivotY(0f);
			float tx = target.centerX() - image.centerX() * scale, ty = target.centerY() - image.centerY() * scale;
			view.setScaleX(scale); view.setScaleY(scale);
			view.setTranslationX(tx); view.setTranslationY(ty);
			RectF visible = visibleFrame != null ? visibleFrame : target;
			Rect bounds = new Rect((int) Math.floor((visible.left - tx) / scale),
					(int) Math.floor((visible.top - ty) / scale), (int) Math.ceil((visible.right - tx) / scale),
					(int) Math.ceil((visible.bottom - ty) / scale));
			if (clip != null && !bounds.intersect(clip)) bounds.setEmpty();
			view.setClipBounds(bounds);
		}
		void release(Object owner) {
			if (view.getTag(R.id.gallery_motion_owner) != owner) return;
			view.setTag(R.id.gallery_motion_owner, null); view.setAlpha(alpha);
			view.setPivotX(pivotX); view.setPivotY(pivotY); view.setScaleX(scaleX); view.setScaleY(scaleY);
			view.setTranslationX(x); view.setTranslationY(y); view.setClipBounds(clip);
		}
	}

	/** A small preview only, never a copy of a decoded full-size image. */
	public static Preview capturePreview(PhotoView photo) {
		if (!InterfaceMotion.isEnabled() || !ValueAnimator.areAnimatorsEnabled() || !photo.hasImage() ||
				photo.getTag(R.id.gallery_motion_owner) != null || photo.isZoomed() || photo.getWidth() <= 0 || photo.getHeight() <= 0) return null;
		Bitmap bitmap = null;
		try {
			float scale = Math.min(1f, (float) Math.sqrt(300000d / ((double) photo.getWidth() * photo.getHeight())));
			int width = Math.max(1, (int) (photo.getWidth() * scale)), height = Math.max(1, (int) (photo.getHeight() * scale));
			if ((long) width * height > 300000) {
				if (width >= height) width = Math.max(1, 300000 / height); else height = Math.max(1, 300000 / width);
			}
			bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
			Canvas canvas = new Canvas(bitmap); canvas.scale((float) width / photo.getWidth(), (float) height / photo.getHeight());
			SnapshotDrawing.draw(photo, canvas);
			return new Preview(bitmap);
		} catch (RuntimeException | OutOfMemoryError e) { if (bitmap != null) bitmap.recycle(); return null; }
	}
	public static final class Preview {
		final Bitmap bitmap;
		Preview(Bitmap bitmap) { this.bitmap = bitmap; }
		public void discard() { if (!bitmap.isRecycled()) bitmap.recycle(); }
	}
	public static void revealPhoto(PhotoView photo, Preview preview, boolean hadImage) {
		photo.finishGalleryPresentation();
		if (!InterfaceMotion.isEnabled() || !ValueAnimator.areAnimatorsEnabled() || !photo.isAttachedToWindow() ||
				(preview == null && hadImage)) { if (preview != null) preview.discard(); return; }
		Reveal reveal = new Reveal(photo, preview); reveal.start();
	}
	static Reveal getActiveReveal(PhotoView photo) {
		Object owner = photo != null ? photo.getTag(R.id.gallery_motion_owner) : null;
		return owner instanceof Reveal ? (Reveal) owner : null;
	}
	static final class Reveal extends Drawable implements Runnable {
		final PhotoView photo;
		final Preview preview;
		final float alpha;
		final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
		private Object owner = this;
		private Runnable updateHandoffAlpha;
		private float scale = 1f, offsetX, offsetY;
		private final RectF frameClip = new RectF();
		ValueAnimator animator;
		float progress;
		boolean released;
		Reveal(PhotoView photo, Preview preview) { this.photo = photo; this.preview = preview; alpha = photo.getAlpha(); }
		void start() {
			photo.setTag(R.id.gallery_motion_owner, this);
			if (preview != null) { setBounds(0, 0, photo.getWidth(), photo.getHeight()); photo.setGalleryPreview(this, this); }
			else photo.setAlpha(0f);
			animator = ValueAnimator.ofFloat(0f, 1f); animator.setDuration(GalleryMotionSpec.REVEAL); animator.setInterpolator(InterfaceMotion.STANDARD);
			animator.addUpdateListener(value -> {
				if (!InterfaceMotion.isEnabled() || photo.getTag(R.id.gallery_motion_owner) != owner) { run(); return; }
				progress = (float) value.getAnimatedValue();
				if (preview != null) invalidateSelf();
				else if (updateHandoffAlpha != null) updateHandoffAlpha.run();
				else photo.setAlpha(alpha * progress);
			});
			animator.addListener(new AnimatorListenerAdapter() { @Override public void onAnimationEnd(Animator animation) { run(); } });
			animator.start();
		}
		void handoff(Object nextOwner, Runnable updateAlpha) {
			// The remaining reveal keeps its original clock. Only Back controls geometry now.
			owner = nextOwner;
			if (preview != null) photo.setGalleryPreview(owner, this);
			else updateHandoffAlpha = updateAlpha;
		}
		float alphaFactor() { return preview == null && !released ? progress : 1f; }
		void setFrame(RectF image, RectF frame, boolean crop) {
			if (released || preview == null) return;
			float x = frame.width() / image.width(), y = frame.height() / image.height();
			scale = crop ? Math.max(x, y) : Math.min(x, y);
			offsetX = frame.centerX() - image.centerX() * scale;
			offsetY = frame.centerY() - image.centerY() * scale;
			if (crop) frameClip.set(frame); else frameClip.setEmpty();
		}
		@Override public void draw(Canvas canvas) {
			if (preview != null && !preview.bitmap.isRecycled()) {
				paint.setAlpha(Math.round(255f * (1f - progress)));
				if (owner == this) {
					canvas.drawBitmap(preview.bitmap, null, getBounds(), paint);
					return;
				}
				int saved = canvas.save();
				try {
					if (!frameClip.isEmpty()) canvas.clipRect(frameClip);
					canvas.translate(offsetX, offsetY);
					canvas.scale(scale, scale);
					canvas.drawBitmap(preview.bitmap, null, getBounds(), paint);
				} finally { canvas.restoreToCount(saved); }
			}
		}
		@Override public void run() {
			if (released) return; released = true;
			if (animator != null) { animator.cancel(); animator = null; }
			photo.clearGalleryPreview(owner);
			if (photo.getTag(R.id.gallery_motion_owner) == this) { photo.setTag(R.id.gallery_motion_owner, null); photo.setAlpha(alpha); }
			if (preview != null) preview.discard();
			Runnable update = updateHandoffAlpha; updateHandoffAlpha = null;
			if (update != null) update.run();
		}
		@Override public void setAlpha(int alpha) {}
		@Override public void setColorFilter(ColorFilter filter) {}
		@SuppressWarnings("deprecation") @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
	}
}
