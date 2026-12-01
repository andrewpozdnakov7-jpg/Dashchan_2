package com.mishiranu.dashchan.ui.posting;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import com.mishiranu.dashchan.util.InterfaceMotion;
import java.lang.ref.WeakReference;

/** One transient drawing layer in the sheet window. No image enters a Bundle and the system never receives a file URI. */
final class AttachmentGalleryFlight {
	private final ViewGroup decor;
	private final RectF start = new RectF(), finish = new RectF(), frame = new RectF(), pixels = new RectF();
	private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
	private WeakReference<ImageView> source = new WeakReference<>(null);
	private Object binding;
	private Bitmap bitmap;
	private View layer;
	private ValueAnimator animator;
	private float progress;
	private String key;
	private int originalW, originalH;
	private boolean leaving;
	AttachmentGalleryFlight(ViewGroup decor) { this.decor = decor; }
	boolean active() { return layer != null; }
	boolean leaving() { return leaving && animator != null; }
	String key() { return key; }
	private static boolean motion() { return InterfaceMotion.isEnabled() && InterfaceMotion.duration(200) > 0 && ValueAnimator.areAnimatorsEnabled(); }
	private boolean rect(ImageView image) {
		if (image == null || !image.isAttachedToWindow() || image.getWidth() < 1 || image.getHeight() < 1) return false;
		Rect visible = new Rect();
		if (!image.getLocalVisibleRect(visible) || visible.width() < image.getWidth() - 2 || visible.height() < image.getHeight() - 2) return false;
		int[] xy = new int[2], parent = new int[2];
		image.getLocationOnScreen(xy); decor.getLocationOnScreen(parent);
		start.set(xy[0] - parent[0], xy[1] - parent[1], xy[0] - parent[0] + image.getWidth(), xy[1] - parent[1] + image.getHeight());
		return start.left >= 0 && start.top >= 0 && start.right <= decor.getWidth() && start.bottom <= decor.getHeight();
	}
	private void mask(ImageView image) {
		source = new WeakReference<>(image);
		binding = image.getTag(com.mishiranu.dashchan.R.id.attachment_gallery_binding);
		image.setAlpha(0f);
	}
	private void unmask() {
		ImageView image = source.get();
		if (image != null && binding != null && binding.equals(image.getTag(com.mishiranu.dashchan.R.id.attachment_gallery_binding))) image.setAlpha(1f);
		source.clear(); binding = null;
	}
	void bind(ImageView image, String newKey) {
		if (source.get() == image) unmask();
		image.setTag(com.mishiranu.dashchan.R.id.attachment_gallery_binding, newKey);
		if (active() && newKey.equals(key)) { unmask(); mask(image); }
		else image.setAlpha(1f);
	}
	void open(String key, ImageView image, int w, int h, Runnable launch) {
		clear();
		if (!motion() || !rect(image) || !(image.getDrawable() instanceof BitmapDrawable d)) { launch.run(); return; }
		bitmap = d.getBitmap();
		if (bitmap == null || bitmap.isRecycled()) { bitmap = null; launch.run(); return; }
		float aspect = w > 0 && h > 0 ? w / (float) h : bitmap.getWidth() / (float) bitmap.getHeight();
		originalW = decor.getWidth(); originalH = decor.getHeight();
		float edgeW = originalW, edgeH = Math.min(originalH, edgeW / aspect);
		edgeW = edgeH * aspect;
		finish.set((originalW-edgeW)/2f, (originalH-edgeH)/2f, (originalW+edgeW)/2f, (originalH+edgeH)/2f);
		this.key = key; mask(image); leaving = true; progress = 0f;
		layer = new View(decor.getContext()) {
			@Override protected void onDraw(Canvas c) {
				if (bitmap == null || bitmap.isRecycled()) return;
				float t = progress;
				c.drawColor(Color.argb(Math.round(255 * t), 16, 19, 24));
				frame.set(start.left + t*(finish.left-start.left), start.top + t*(finish.top-start.top),
						start.right + t*(finish.right-start.right), start.bottom + t*(finish.bottom-start.bottom));
				if (frame.isEmpty()) return;
				float scale = Math.max(frame.width()/bitmap.getWidth(), frame.height()/bitmap.getHeight());
				float x = bitmap.getWidth()*scale/2f, y = bitmap.getHeight()*scale/2f;
				pixels.set(frame.centerX()-x, frame.centerY()-y, frame.centerX()+x, frame.centerY()+y);
				int save = c.save(); c.clipRect(frame); c.drawBitmap(bitmap, null, pixels, paint); c.restoreToCount(save);
			}
		};
		layer.setClickable(true); layer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		decor.addView(layer, new ViewGroup.LayoutParams(-1, -1));
		animate(1f, () -> { leaving = false; launch.run(); });
	}
	void back(ImageView tile) {
		if (!active()) return;
		unmask();
		if (!motion() || decor.getWidth() != originalW || decor.getHeight() != originalH || !rect(tile)) { clear(); return; }
		if (tile.getDrawable() instanceof BitmapDrawable d && d.getBitmap() != null && !d.getBitmap().isRecycled()) bitmap = d.getBitmap();
		mask(tile); leaving = false;
		animate(0f, this::clear);
	}
	private void animate(float end, Runnable done) {
		if (animator != null) { animator.removeAllListeners(); animator.cancel(); }
		ValueAnimator a = ValueAnimator.ofFloat(progress, end); animator = a;
		a.setDuration(InterfaceMotion.duration(end == 1f ? 210 : 170));
		a.setInterpolator(new android.view.animation.PathInterpolator(.2f, 0f, 0f, 1f));
		a.addUpdateListener(x -> { progress = (float)x.getAnimatedValue(); if (layer != null) layer.invalidate(); });
		a.addListener(new AnimatorListenerAdapter() {
			@Override public void onAnimationEnd(Animator x) { if (animator == a) { animator = null; done.run(); } }
		});
		a.start();
	}
	void clear() {
		if (animator != null) { animator.removeAllListeners(); animator.cancel(); animator = null; }
		unmask();
		if (layer != null) decor.removeView(layer);
		layer = null; bitmap = null; key = null; leaving = false;
	}
}
