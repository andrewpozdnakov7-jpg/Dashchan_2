package com.mishiranu.dashchan.ui.posting;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowMetrics;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import androidx.core.view.OneShotPreDrawListener;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.security.AppSecurity;
import com.mishiranu.dashchan.ui.posting.photo.EditorPalette;
import com.mishiranu.dashchan.ui.posting.photo.PhotoEditorContract;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.util.ViewUtils;
import java.lang.ref.WeakReference;
import java.util.function.Supplier;

/** A gallery photo's transition is drawn in the editor window, using its measured image bounds. */
final class AttachmentEditorMotion {
	private static final long LOADING_TIMEOUT_MS = 320;
	private static final long LOADING_INDICATOR_MS = 350;
	private static final int OPEN_DURATION_MS = 260, BACKDROP_END_MS = 240, TOOLS_START_MS = 145;
	private static final PathInterpolator PHOTO_TRAVEL = new PathInterpolator(.30f, 0f, .16f, 1f);

	private record Anchor(String request, String key, WeakReference<ImageView> view, Rect screenBounds,
			Rect windowBounds, int displayId, int fill) {
		ImageView tile() {
			ImageView tile = view.get();
			return tile != null && tile.isAttachedToWindow()
					&& key.equals(tile.getTag(R.id.attachment_gallery_binding)) ? tile : null;
		}
	}

	// Both activities are in this process. Only the target of the current launch can take its anchor.
	private static Anchor pending;

	static boolean prepare(Activity host, Intent intent, ImageView tile, int fill) {
		if (!motionEnabled() || tile == null || tile.getDisplay() == null || !visibleTile(tile, new Rect())
				|| AppSecurity.isProtected(host) || AppSecurity.shouldSecureWindow(host)) return false;
		String request = intent.getStringExtra(PhotoEditorContract.REQUEST);
		String key = intent.getStringExtra(PhotoEditorContract.ID);
		if (request == null || key == null || !key.equals(tile.getTag(R.id.attachment_gallery_binding))) return false;
		int[] location = new int[2];
		tile.getLocationOnScreen(location);
		Rect bounds = new Rect(location[0], location[1], location[0] + tile.getWidth(), location[1] + tile.getHeight());
		WindowMetrics metrics = host.getWindowManager().getCurrentWindowMetrics();
		Rect window = metrics.getBounds();
		var insets = metrics.getWindowInsets().getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
		Rect safe = new Rect(window.left + insets.left, window.top + insets.top,
				window.right - insets.right, window.bottom - insets.bottom);
		if (!safe.contains(bounds)) return false;
		pending = new Anchor(request, key, new WeakReference<>(tile), bounds, new Rect(window),
				tile.getDisplay().getDisplayId(), fill | 0xff000000);
		return true;
	}

	static void forget(Intent intent) {
		if (pending != null && pending.request.equals(intent.getStringExtra(PhotoEditorContract.REQUEST))) pending = null;
	}

	static AttachmentEditorMotion attach(Activity activity, View root) {
		Anchor source = pending;
		if (source == null || !source.request.equals(activity.getIntent().getStringExtra(PhotoEditorContract.REQUEST)))
			return null;
		pending = null;
		if (!motionEnabled() || source.tile() == null || AppSecurity.isProtected(activity)
				|| AppSecurity.shouldSecureWindow(activity)
				|| !(activity.getWindow().getDecorView() instanceof ViewGroup decor)) return null;
		AttachmentEditorMotion motion = new AttachmentEditorMotion(activity, root, decor, source);
		if (!motion.showLayer()) return null;
		if (Build.VERSION.SDK_INT >= 34) {
			activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, 0, 0);
			activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0);
		}
		motion.waiting = true;
		motion.setProgress(0f);
		if (motion.galleryEntry) root.postDelayed(motion.showBusy, LOADING_INDICATOR_MS);
		else root.postDelayed(motion.loadingTimeout, LOADING_TIMEOUT_MS);
		return motion;
	}

	private static boolean motionEnabled() {
		return InterfaceMotion.isEnabled() && InterfaceMotion.duration(OPEN_DURATION_MS) > 0;
	}

	private static boolean visibleTile(ImageView tile, Rect visible) {
		return tile.isAttachedToWindow() && tile.getWidth() > 0 && tile.getHeight() > 0
				&& tile.getAlpha() == 1f && tile.getScaleType() == ImageView.ScaleType.CENTER_CROP
				&& tile.getDrawable() instanceof BitmapDrawable drawable && drawable.getBitmap() != null
				&& !drawable.getBitmap().isRecycled() && tile.getLocalVisibleRect(visible)
				&& visible.left == 0 && visible.top == 0
				&& visible.right == tile.getWidth() && visible.bottom == tile.getHeight();
	}

	private final Activity activity;
	private final View root;
	private final ViewGroup decor;
	private final Anchor anchor;
	private final boolean galleryEntry;
	private final RectF tileBounds = new RectF(), photoBounds = new RectF();
	private final RectF tileImage = new RectF(), clip = new RectF(), pixels = new RectF();
	private final RectF localPhoto = new RectF(), tileMask = new RectF();
	private final int[] origin = new int[2], position = new int[2];
	private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
	private final Runnable loadingTimeout = this::reset;
	private final Runnable showBusy = this::showLoadingIndicator;
	private View layer;
	private ProgressBar loadingIndicator;
	private View photo;
	private Supplier<Bitmap> photoBitmap;
	private Supplier<RectF> photoFrame;
	private Drawable background;
	private Drawable rootBackground;
	private View[] controls;
	private float[] controlAlphas;
	private Bitmap bitmap;
	private int rootAccessibility;
	private OneShotPreDrawListener ready;
	private ValueAnimator animation;
	private boolean waiting, tracking, closing, translucent, sourceValid = true, tileMasked;
	private int photoLeft, photoTop, photoWidth, photoHeight, decorWidth, decorHeight, rootLeft, rootTop;
	private float progress = 1f, backStartProgress, travel, backdropAlpha;

	private AttachmentEditorMotion(Activity activity, View root, ViewGroup decor, Anchor anchor) {
		this.activity = activity;
		this.root = root;
		this.decor = decor;
		this.anchor = anchor;
		galleryEntry = activity instanceof GalleryPhotoEditorActivity;
		translucent = galleryEntry;
	}

	void showPhoto(View view, Supplier<Bitmap> bitmap, Supplier<RectF> frame) {
		photo = view;
		photoBitmap = bitmap;
		photoFrame = frame;
		if (!waiting) return;
		ready = OneShotPreDrawListener.add(view, () -> {
			ready = null;
			removeLoadingIndicator();
			waiting = false;
			if (setFrames()) animateTo(1f, this::reset);
			else reset();
		});
	}

	boolean handlesBack() {
		return layer != null || canAnimateBack();
	}

	private boolean canAnimateBack() {
		return !waiting && sourceValid && motionEnabled() && anchor.tile() != null && photo != null && photo.isLaidOut();
	}

	void onConfigurationChanged() {
		sourceValid = false;
		reset();
	}

	boolean startBack() {
		if (closing || !canAnimateBack() || AppSecurity.isProtected(activity) || AppSecurity.shouldSecureWindow(activity))
			return false;
		if (layer != null) {
			cancelAnimation();
		} else {
			if (!showLayer() || !setFrames()) {
				reset();
				return false;
			}
			setProgress(1f);
		}
		tracking = true;
		backStartProgress = progress;
		return true;
	}

	void moveBack(float backProgress) {
		if (tracking) setProgress(backStartProgress * (1f - Math.max(0f, Math.min(1f, backProgress))));
	}

	void cancelBack() {
		if (!tracking) return;
		tracking = false;
		animateTo(1f, this::reset);
	}

	boolean close(Runnable finish) {
		if (closing) return true;
		if (!tracking && !startBack()) return false;
		tracking = false;
		closing = true;
		animateTo(0f, finish);
		return true;
	}

	@SuppressWarnings("deprecation")
	void finishActivity() {
		if (Build.VERSION.SDK_INT < 34) activity.overridePendingTransition(0, 0);
		if (waiting || closing) removeLayer(false);
		else reset();
	}

	void reset() {
		removeLayer(true);
	}

	private boolean showLayer() {
		if (layer != null) return true;
		if (!translucent && !activity.setTranslucent(true)) return false;
		translucent = true;
		background = decor.getBackground();
		if (galleryEntry) {
			activity.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
			ViewUtils.setStatusBarColor(activity.getWindow(), Color.TRANSPARENT);
			ViewUtils.setNavigationBarColor(activity.getWindow(), Color.TRANSPARENT);
		} else {
			decor.setBackgroundColor(Color.TRANSPARENT);
		}
		rootAccessibility = root.getImportantForAccessibility();
		root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
		layer = new View(decor.getContext()) {
			@Override protected void onDraw(Canvas canvas) {
				if (waiting || bitmap == null || bitmap.isRecycled() || photoBounds.isEmpty()) return;
				interpolate(clip, tileBounds, photoBounds, travel);
				int saved = canvas.save();
				canvas.clipRect(clip);
				if (galleryEntry) {
					float scale = Math.max(clip.width() / localPhoto.width(), clip.height() / localPhoto.height());
					canvas.translate(clip.centerX(), clip.centerY());
					canvas.scale(scale, scale);
					canvas.translate(-localPhoto.centerX(), -localPhoto.centerY());
					photo.draw(canvas);
				} else {
					interpolate(pixels, tileImage, photoBounds, travel);
					canvas.drawBitmap(bitmap, null, pixels, paint);
				}
				canvas.restoreToCount(saved);
			}
		};
		layer.setClickable(true);
		layer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		decor.addView(layer, new ViewGroup.LayoutParams(-1, -1));
		return true;
	}

	private void showLoadingIndicator() {
		if (!waiting || anchor.tile() == null || !decor.isLaidOut()) return;
		int size = Math.round(28f * root.getResources().getDisplayMetrics().density);
		decor.getLocationOnScreen(position);
		FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.LEFT);
		params.leftMargin = anchor.screenBounds.centerX() - position[0] - size / 2;
		params.topMargin = anchor.screenBounds.centerY() - position[1] - size / 2;
		loadingIndicator = new ProgressBar(activity);
		loadingIndicator.setContentDescription(activity.getString(R.string.image_editor_loading));
		decor.addView(loadingIndicator, params);
	}

	private void removeLoadingIndicator() {
		root.removeCallbacks(loadingTimeout);
		root.removeCallbacks(showBusy);
		if (loadingIndicator != null) {
			decor.removeView(loadingIndicator);
			loadingIndicator = null;
		}
	}

	private boolean setFrames() {
		ImageView tile = anchor.tile();
		if (tile == null || photo == null || !sourceValid || !motionEnabled()
				|| activity.isFinishing() || decor.getDisplay() == null
				|| decor.getDisplay().getDisplayId() != anchor.displayId
				|| !anchor.windowBounds.equals(activity.getWindowManager().getCurrentWindowMetrics().getBounds())
				|| AppSecurity.isProtected(activity) || AppSecurity.shouldSecureWindow(activity)) return false;
		Bitmap image = photoBitmap.get();
		RectF frame = photoFrame.get();
		if (image == null || image.isRecycled() || frame == null || frame.isEmpty()) return false;
		// The dialog can be hidden while the activity is opaque. Verify the tile's binding and
		// geometry against the fully visible tile selected at launch, even before it draws again.
		tile.getLocationOnScreen(position);
		Rect source = anchor.screenBounds;
		if (source.left != position[0] || source.top != position[1]
				|| source.width() != tile.getWidth() || source.height() != tile.getHeight()) return false;
		decor.getLocationOnScreen(origin);
		photo.getLocationOnScreen(position);
		photoLeft = position[0];
		photoTop = position[1];
		photoWidth = photo.getWidth();
		photoHeight = photo.getHeight();
		decorWidth = decor.getWidth();
		decorHeight = decor.getHeight();
		localPhoto.set(frame);
		photoBounds.set(frame);
		photoBounds.offset(position[0] - origin[0], position[1] - origin[1]);
		tileBounds.set(source);
		tileBounds.offset(-origin[0], -origin[1]);
		if (!fitsDecor(tileBounds) || !fitsDecor(photoBounds))
			return false;
		if (galleryEntry) {
			if (!(root instanceof ViewGroup group)) return false;
			root.getLocationOnScreen(position);
			rootLeft = position[0];
			rootTop = position[1];
			tileMask.set(source);
			tileMask.offset(-rootLeft, -rootTop);
			if (tileMask.left < 0 || tileMask.top < 0 || tileMask.right > root.getWidth()
					|| tileMask.bottom > root.getHeight()) return false;
			setUpGalleryFrame(group);
		} else {
			float scale = Math.max(tileBounds.width() / image.getWidth(), tileBounds.height() / image.getHeight());
			float halfWidth = image.getWidth() * scale / 2f, halfHeight = image.getHeight() * scale / 2f;
			tileImage.set(tileBounds.centerX() - halfWidth, tileBounds.centerY() - halfHeight,
					tileBounds.centerX() + halfWidth, tileBounds.centerY() + halfHeight);
			tile.setAlpha(0f);
			tileMasked = true;
			photo.setAlpha(0f);
		}
		bitmap = image;
		return true;
	}

	private boolean fitsDecor(RectF rect) {
		return rect.left >= 0f && rect.top >= 0f && rect.right <= decorWidth && rect.bottom <= decorHeight;
	}

	private boolean geometryStable() {
		if (decor.getWidth() != decorWidth || decor.getHeight() != decorHeight
				|| photo.getWidth() != photoWidth || photo.getHeight() != photoHeight) return false;
		root.getLocationOnScreen(position);
		if (position[0] != rootLeft || position[1] != rootTop) return false;
		photo.getLocationOnScreen(position);
		return position[0] == photoLeft && position[1] == photoTop;
	}

	private void setUpGalleryFrame(ViewGroup group) {
		controls = new View[group.getChildCount()];
		controlAlphas = new float[controls.length];
		for (int i = 0; i < controls.length; i++) {
			View child = group.getChildAt(i);
			if (child != photo.getParent()) {
				controls[i] = child;
				controlAlphas[i] = child.getAlpha();
			}
		}
		rootBackground = root.getBackground();
		photo.setVisibility(View.INVISIBLE);
		root.setBackground(galleryBackdrop);
	}

	private void setProgress(float progress) {
		this.progress = progress;
		travel = galleryEntry ? PHOTO_TRAVEL.getInterpolation(progress) : progress;
		if (galleryEntry && controls != null) {
			float ms = progress * OPEN_DURATION_MS;
			backdropAlpha = smooth(ms / BACKDROP_END_MS);
			float toolsAlpha = backdropAlpha * smooth((ms - TOOLS_START_MS) / (OPEN_DURATION_MS - TOOLS_START_MS));
			for (int i = 0; i < controls.length; i++) {
				if (controls[i] != null) controls[i].setAlpha(controlAlphas[i] * toolsAlpha);
			}
			galleryBackdrop.invalidateSelf();
			root.setAlpha(1f);
		} else {
			root.setAlpha(progress);
		}
		if (layer != null) layer.invalidate();
	}

	private static float smooth(float value) {
		float p = Math.max(0f, Math.min(1f, value));
		return p * p * (3f - 2f * p);
	}

	private final Drawable galleryBackdrop = new Drawable() {
		private final Paint fill = new Paint();

		@Override public void draw(Canvas canvas) {
			// Cover the source in the same window and frame as the moving photo.
			fill.setColor(anchor.fill);
			canvas.drawRect(tileMask, fill);
			fill.setColor(EditorPalette.ROOT);
			fill.setAlpha(Math.round(255f * backdropAlpha));
			canvas.drawRect(getBounds(), fill);
		}
		@Override public void setAlpha(int alpha) {}
		@Override public void setColorFilter(ColorFilter colorFilter) {}
		@SuppressWarnings("deprecation")
		@Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
	};

	private void animateTo(float end, Runnable finished) {
		cancelAnimation();
		int openingDuration = galleryEntry ? OPEN_DURATION_MS : 210;
		int duration = InterfaceMotion.duration(end == 1f ? openingDuration : 170);
		if (duration <= 0 || progress == end) {
			setProgress(end);
			finished.run();
			return;
		}
		ValueAnimator animator = ValueAnimator.ofFloat(progress, end);
		animation = animator;
		animator.setDuration(Math.round(duration * Math.abs(end - progress)));
		animator.setInterpolator(galleryEntry ? new LinearInterpolator() : new PathInterpolator(.2f, 0f, 0f, 1f));
		animator.addUpdateListener(value -> {
			if (galleryEntry && !geometryStable()) {
				sourceValid = false;
				reset();
				if (end == 0f) finished.run();
			} else {
				setProgress((float) value.getAnimatedValue());
			}
		});
		animator.addListener(new AnimatorListenerAdapter() {
			@Override public void onAnimationEnd(Animator value) {
				if (animation != value) return;
				animation = null;
				finished.run();
			}
		});
		animator.start();
	}

	private void cancelAnimation() {
		if (animation == null) return;
		ValueAnimator running = animation;
		animation = null;
		running.cancel();
	}

	private void removeLayer(boolean restoreEditor) {
		removeLoadingIndicator();
		if (ready != null) { ready.removeListener(); ready = null; }
		cancelAnimation();
		waiting = tracking = closing = false;
		if (layer == null) return;
		ImageView tile = anchor.tile();
		if (tileMasked && tile != null) tile.setAlpha(1f);
		tileMasked = false;
		decor.removeView(layer);
		layer = null;
		bitmap = null;
		photoBounds.setEmpty();
		if (controls != null) {
			root.setBackground(rootBackground);
			rootBackground = null;
			for (int i = 0; i < controls.length; i++) {
				if (controls[i] != null) controls[i].setAlpha(controlAlphas[i]);
			}
			controls = null;
			controlAlphas = null;
			photo.setVisibility(View.VISIBLE);
		}
		if (restoreEditor) {
			root.setImportantForAccessibility(rootAccessibility);
			root.setAlpha(1f);
			if (photo != null) photo.setAlpha(1f);
			if (galleryEntry) {
				activity.getWindow().setBackgroundDrawable(background);
				ViewUtils.setStatusBarColor(activity.getWindow(), EditorPalette.ROOT);
				ViewUtils.setNavigationBarColor(activity.getWindow(), EditorPalette.ROOT);
			} else {
				decor.setBackground(background);
			}
			activity.setTranslucent(false);
			translucent = false;
		} else {
			root.setAlpha(0f);
		}
		background = null;
	}

	private static void interpolate(RectF result, RectF from, RectF to, float progress) {
		result.set(from.left + (to.left - from.left) * progress, from.top + (to.top - from.top) * progress,
				from.right + (to.right - from.right) * progress, from.bottom + (to.bottom - from.bottom) * progress);
	}
}
