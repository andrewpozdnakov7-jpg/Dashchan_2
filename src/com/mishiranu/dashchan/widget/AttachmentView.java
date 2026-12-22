package com.mishiranu.dashchan.widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import com.mishiranu.dashchan.content.GroupedAttachmentPreview;
import com.mishiranu.dashchan.content.ThumbnailSizing;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.ContextThemeWrapper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.Interpolator;
import chan.util.CommonUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.graphics.RoundedCornersDrawable;
import com.mishiranu.dashchan.graphics.TransparentTileDrawable;
import com.mishiranu.dashchan.util.AnimationUtils;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.util.InputGestureDiagnostics;
import com.mishiranu.dashchan.util.OpaqueColors;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;

public class AttachmentView extends View {
	private final Rect source = new Rect();
	private final RectF destination = new RectF();
	private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

	private TransparentTileDrawable tileDrawable;
	private Drawable errorOverlayDrawable;
	private Drawable hiddenImageIcon;
	private CharSequence hiddenImageDescription;
	private boolean hiddenImageGroup;

	private int backgroundColor;
	private boolean cropEnabled = false;
	private boolean fitSquare = false;
	private boolean sfwMode = false;
	private boolean drawTouching = false;
	private RoundedCornersDrawable cornersDrawable;
	private int cornersBackgroundColor;
	private boolean postVideoStyle;
	private final Drawable videoMiniBadge;
	private final float videoBadgeInset, videoBadgeWidth, videoBadgeHeight;

	private long lastClickTime;
	private final MediaTouchHold touchHold = new MediaTouchHold();
	private InputGestureDiagnostics.Trace touchTrace;

	private final float[] workColorMatrix;
	private final ColorMatrix colorMatrix1;
	private final ColorMatrix colorMatrix2;

	public AttachmentView(Context context, AttributeSet attrs) {
		super(new ContextThemeWrapper(context, R.style.Theme_Gallery), attrs);

		ViewUtils.setSelectableItemBackground(this);
		// Use old context to obtain background color.
		backgroundColor = ResourceUtils.getColor(context, R.attr.colorAttachmentBackground);
		workColorMatrix = new float[] {1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0};
		colorMatrix1 = new ColorMatrix(workColorMatrix);
		colorMatrix2 = new ColorMatrix(workColorMatrix);
		float density = ResourceUtils.obtainDensity(context);
		videoBadgeInset = 2f * density;
		videoBadgeWidth = 16f * density;
		videoBadgeHeight = 14f * density;
		videoMiniBadge = context.getDrawable(R.drawable.slooop_video_mini_badge).mutate();
	}

	public void setCropEnabled(boolean enabled) {
		cropEnabled = enabled;
	}

	public void setFitSquare(boolean fitSquare) {
		this.fitSquare = fitSquare;
	}

	public void setSfwMode(boolean sfwMode) {
		this.sfwMode = sfwMode;
	}

	/** Opt in only post thumbnails; gallery/catalog and grouped attachment overlays keep their style. */
	public void setPostVideoStyle(boolean enabled) {
		if (postVideoStyle != enabled) {
			postVideoStyle = enabled;
			finishVideoThumbnailTransition();
			if (!enabled) VideoThumbnailPreview.unbind(this);
			recreateCorners();
			invalidate();
		}
	}

	public boolean isPostVideoStyle() { return postVideoStyle; }

	public enum Overlay {NONE, MULTIPLE, AUDIO, VIDEO, FILE, WARNING, PENDING_APPROVAL, ARHIVACH_HIDDEN}

	private String key;
	private String mediaResource;
	private long imageBindingGeneration;
	public long getImageBindingGeneration() { return imageBindingGeneration; }
	public String getMediaResource() { return mediaResource; }
	/** Logical media identity is independent of the thumbnail/cache key. */
	public void setMediaResource(String resource) {
		if (!CommonUtils.equals(mediaResource, resource)) {
			VideoThumbnailPreview.unbind(this);
			mediaResource = resource;
			imageBindingGeneration++;
			if (groupedPreview != null) {
				if (groupedOriginal) { bitmap = null; invalidate(); }
				resetGroupedPreview();
			}
			touchHold.disqualify();
		}
	}
	public boolean isCropEnabled() { return cropEnabled; }
	private Bitmap bitmap;
	private GroupedAttachmentPreview groupedPreview;
	private boolean groupedOriginal, groupedEligible;
	private int groupedWidth, groupedHeight;
	private Runnable deferredThumbnail;

	public void enableGroupedPreview() {
		if (groupedPreview == null) groupedPreview = new GroupedAttachmentPreview(this);
	}

	public void setGroupedPreviewSource(Uri original, int width, int height) {
		if (groupedPreview == null) return;
		groupedEligible = original != null;
		groupedWidth = width; groupedHeight = height;
		groupedPreview.bind(original);
	}

	public boolean isGroupedPreviewEnabled() { return groupedPreview != null; }
	public boolean hasGroupedPreview() { return groupedPreview != null && groupedEligible; }
	public boolean canImproveGroupedPreview() { return hasGroupedPreview() && !sfwMode && mediaResource != null; }
	public int groupedThumbnailSize() {
		return ThumbnailSizing.targetForTile(getWidth(), getHeight(), groupedWidth, groupedHeight, cropEnabled);
	}
	public void deferThumbnailUntilLayout(Runnable callback) { deferredThumbnail = callback; }
	public void cancelDeferredThumbnail() { deferredThumbnail = null; }
	public void refreshGroupedPreview() { if (groupedPreview != null) groupedPreview.refresh(); }

	public void applyGroupedOriginal(String resource, long binding, Bitmap candidate) {
		if (!canImproveGroupedPreview() || !resource.equals(mediaResource) || binding != imageBindingGeneration
				|| candidate == null || candidate.isRecycled()) return;
		if (bitmap != null && !bitmap.isRecycled() && !sharper(candidate)
				&& (bitmap.getWidth() != candidate.getWidth() || bitmap.getHeight() != candidate.getHeight())) return;
		bitmap = candidate;
		groupedOriginal = true;
		error = false;
		imageApplyTime = 0L;
		if (com.mishiranu.dashchan.media.VideoDiagnostics.isRecording()) {
			com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("thumbnail_loader grouped_final source=original tile_width="
					+ getWidth() + " tile_height=" + getHeight() + " bitmap_width=" + bitmap.getWidth() + " bitmap_height=" + bitmap.getHeight());
		}
		invalidate();
	}

	private boolean sharper(Bitmap candidate) {
		return bitmap == null || bitmap.isRecycled() || ThumbnailSizing.improvesTile(bitmap.getWidth(), bitmap.getHeight(),
				candidate.getWidth(), candidate.getHeight(), getWidth(), getHeight(), cropEnabled);
	}

	private void resetGroupedPreview() {
		groupedOriginal = groupedEligible = false;
		deferredThumbnail = null;
		if (groupedPreview != null) groupedPreview.reset();
	}
	private Bitmap videoThumbnailPreview;
	private Bitmap previousVideoThumbnail;
	private boolean videoThumbnailTransition;
	private long videoThumbnailTransitionStart;
	private static final int VIDEO_THUMBNAIL_FADE_DURATION = 180;
	private final Runnable finishVideoThumbnailTransition = this::finishVideoThumbnailTransition;

	void setVideoThumbnailPreview(Bitmap preview) {
		setVideoThumbnailPreview(preview, false);
	}

	void setVideoThumbnailPreview(Bitmap preview, boolean animate) {
		if (videoThumbnailPreview == preview) {
			// Cached rebinds settle immediately, even if this row was already fading to that frame.
			if (!animate && videoThumbnailTransition) finishVideoThumbnailTransition();
			return;
		}
		finishVideoThumbnailTransition();
		if (preview != null && animate && postVideoStyle && overlay == Overlay.VIDEO
				&& isAttachedToWindow() && isShown() && InterfaceMotion.isEnabled()
				&& InterfaceMotion.duration(VIDEO_THUMBNAIL_FADE_DURATION) > 0) {
			// The cache releases its old ownership immediately after publish. Lease only managed pixels.
			if (videoThumbnailPreview != null && BackPreviewBudget.retain(videoThumbnailPreview)) {
				previousVideoThumbnail = videoThumbnailPreview;
				videoThumbnailTransition = true;
			} else if (videoThumbnailPreview == null && bitmap != null && !bitmap.isRecycled()) {
				// The site image remains owned by ImageLoader and this binding; never release it here.
				videoThumbnailTransition = true;
			}
			if (videoThumbnailTransition) {
				videoThumbnailTransitionStart = SystemClock.uptimeMillis();
				postDelayed(finishVideoThumbnailTransition, VIDEO_THUMBNAIL_FADE_DURATION);
			}
		}
		videoThumbnailPreview = preview;
		invalidate();
	}

	private void finishVideoThumbnailTransition() {
		removeCallbacks(finishVideoThumbnailTransition);
		videoThumbnailTransition = false;
		BackPreviewBudget.release(previousVideoThumbnail);
		previousVideoThumbnail = null;
		invalidate();
	}

	@Override
	protected void onAttachedToWindow() {
		super.onAttachedToWindow();
		if (groupedPreview != null) groupedPreview.layout();
		startDeferredThumbnail();
	}

	@Override
	protected void onDetachedFromWindow() {
		deferredThumbnail = null;
		if (groupedPreview != null) groupedPreview.cancel();
		touchHold.clear();
		finishVideoThumbnailTransition();
		super.onDetachedFromWindow();
	}
	private boolean error;
	private Overlay overlay;
	private Drawable overlayDrawable;
	private Drawable pendingMediaPlaceholder;
	private boolean keepOverlayOnError;

	public void resetImage(String key) {
		resetImage(key, Overlay.NONE);
	}

	public void resetImage(String key, Overlay overlay) {
		setHiddenImagePreview(null, false);
		boolean invalidate = false;
		if (!CommonUtils.equals(this.key, key)) {
			VideoThumbnailPreview.unbind(this);
			this.key = key;
			imageBindingGeneration++;
			resetGroupedPreview();
			touchHold.disqualify();
			if (bitmap != null || error) {
				bitmap = null;
				error = false;
				invalidate = true;
			}
		}
		if (overlay != this.overlay) {
			if (this.overlay == Overlay.PENDING_APPROVAL) setContentDescription(null);
			int overlayAttrId = 0;
			boolean keepOverlayOnError = false;
			switch (overlay) {
				case MULTIPLE: {
					overlayAttrId = R.attr.iconAttachmentMultiple;
					keepOverlayOnError = true;
					break;
				}
				case AUDIO: {
					overlayAttrId = R.attr.iconAttachmentAudio;
					keepOverlayOnError = true;
					break;
				}
				case VIDEO: {
					overlayAttrId = R.attr.iconAttachmentVideo;
					break;
				}
				case FILE: {
					overlayAttrId = R.attr.iconAttachmentFile;
					keepOverlayOnError = true;
					break;
				}
				case WARNING: {
					overlayAttrId = R.attr.iconAttachmentWarning;
					keepOverlayOnError = true;
					break;
				}
			}
			this.overlay = overlay;
			finishVideoThumbnailTransition();
			recreateCorners();
			overlayDrawable = overlayAttrId != 0 ? ResourceUtils.getDrawable(getContext(), overlayAttrId, 0) : null;
			if (overlay == Overlay.ARHIVACH_HIDDEN) {
				overlayDrawable = ResourceUtils.getDrawable(getContext(), R.drawable.ic_arhivach_hidden).mutate();
				overlayDrawable.setTint(ResourceUtils.getColor(getContext(), android.R.attr.textColorSecondary));
				keepOverlayOnError = true;
			}
			if (overlay == Overlay.PENDING_APPROVAL) {
				overlayDrawable = ResourceUtils.getDrawable(getContext(), R.drawable.ic_soyjak_media_pending);
				setContentDescription(getResources().getText(R.string.soyjak_media_pending_approval));
				keepOverlayOnError = true;
			}
			this.keepOverlayOnError = keepOverlayOnError;
			invalidate = true;
		}
		if (invalidate) {
			invalidate();
		}
	}

	public void handleLoadedImage(String key, Bitmap bitmap, boolean error, boolean instantly) {
		if (CommonUtils.equals(this.key, key) && (this.bitmap == null || hasGroupedPreview() && !groupedOriginal
				&& bitmap != null && !bitmap.isRecycled() && sharper(bitmap))) {
			boolean replacing = this.bitmap != null;
			this.bitmap = bitmap;
			this.error = bitmap == null && error;
			imageApplyTime = instantly || replacing ? 0L : SystemClock.elapsedRealtime();
			if (hiddenImageDescription != null && bitmap != null) setContentDescription(hiddenImageDescription);
			invalidate();
		}
	}

	public boolean hasImage() {
		return videoThumbnailPreview != null || bitmap != null;
	}

	public void setHiddenImagePreview(CharSequence imageDescription, boolean group) {
		if (imageDescription == null && hiddenImageDescription == null) return;
		hiddenImageDescription = imageDescription;
		hiddenImageGroup = group;
		setContentDescription(imageDescription == null || hasImage() && !sfwMode ? imageDescription
				: getResources().getText(group ? R.string.hidden_images_group : R.string.hidden_image_reveal));
		invalidate();
	}

	@SuppressLint("ClickableViewAccessibility")
	@Override
	public boolean onTouchEvent(MotionEvent event) {
		int action = event.getActionMasked();
		if (action == MotionEvent.ACTION_DOWN) {
			if (isEnabled() && isClickable() && isLongClickable()) touchHold.start(event);
			else touchHold.clear();
		}
		boolean confirmOnRelease = touchHold.isTracking();
		boolean longPressOnRelease = confirmOnRelease && touchHold.update(event,
				ViewConfiguration.get(getContext()).getScaledTouchSlop());
		if (InputGestureDiagnostics.isRecording()) {
			if (touchTrace == null) touchTrace = new InputGestureDiagnostics.Trace();
			touchTrace.motion(this, "attachment_thumbnail_touch", event, "confirmOnRelease=" + confirmOnRelease
					+ " longPressOnRelease=" + longPressOnRelease + " longClickable=" + isLongClickable()
					+ " holdThresholdMs=" + ViewConfiguration.getLongPressTimeout());
		}
		if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) touchHold.clear();
		if (longPressOnRelease && isEnabled() && isLongClickable() && isAttachedToWindow()) {
			lastClickTime = SystemClock.elapsedRealtime();
			MotionEvent cancel = MotionEvent.obtain(event);
			try {
				cancel.setAction(MotionEvent.ACTION_CANCEL);
				super.onTouchEvent(cancel);
			} finally {
				cancel.recycle();
			}
			performLongClick();
			return true;
		}
		switch (event.getAction()) {
			case MotionEvent.ACTION_DOWN: {
				if (SystemClock.elapsedRealtime() - lastClickTime <= ViewConfiguration.getDoubleTapTimeout()) {
					touchHold.clear();
					event.setAction(MotionEvent.ACTION_CANCEL);
					return false;
				}
				break;
			}
			case MotionEvent.ACTION_UP:
			case MotionEvent.ACTION_CANCEL: {
				lastClickTime = SystemClock.elapsedRealtime();
				break;
			}
		}
		return super.onTouchEvent(event);
	}

	@Override public boolean performLongClick() {
		return !touchHold.isTracking() && super.performLongClick();
	}

	@Override public boolean performLongClick(float x, float y) {
		return !touchHold.isTracking() && super.performLongClick(x, y);
	}

	@Override
	public void setBackgroundColor(int color) {
		backgroundColor = color;
	}

	public void setDrawTouching(boolean drawTouching) {
		this.drawTouching = drawTouching;
	}

	public void applyRoundedCorners(int backgroundColor) {
		cornersBackgroundColor = backgroundColor;
		if (cornersDrawable == null) {
			float density = ResourceUtils.obtainDensity(this);
			int radius = (int) (2f * density + 0.5f);
			cornersDrawable = new RoundedCornersDrawable(radius);
			if (getWidth() > 0) {
				updateCornersBounds(getWidth(), getHeight());
			}
		}
		cornersDrawable.setColor(backgroundColor);
	}

	private void recreateCorners() {
		if (cornersDrawable != null) {
			cornersDrawable = null;
			applyRoundedCorners(cornersBackgroundColor);
		}
	}

	@Override
	protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
		super.onMeasure(widthMeasureSpec, heightMeasureSpec);
		if (fitSquare) {
			int width = getMeasuredWidth();
			setMeasuredDimension(width, width);
		}
	}

	@Override
	protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
		super.onLayout(changed, left, top, right, bottom);
		updateCornersBounds(right - left, bottom - top);
		if (groupedPreview != null) groupedPreview.layout();
		startDeferredThumbnail();
	}

	private void startDeferredThumbnail() {
		if (deferredThumbnail != null && isAttachedToWindow() && getWidth() > 0 && getHeight() > 0) {
			Runnable request = deferredThumbnail;
			deferredThumbnail = null;
			request.run();
		}
	}

	private void updateCornersBounds(int width, int height) {
		if (cornersDrawable != null) {
			cornersDrawable.setBounds(0, 0, width, height);
		}
	}

	private long imageApplyTime = 0L;

	private void setBitmapBounds(Bitmap image, int width, int height) {
		int bw = image.getWidth(), bh = image.getHeight();
		float scale, dx, dy;
		if (bw * height > width * bh ^ !cropEnabled) {
			scale = (float) height / bh;
			dx = (int) ((width - bw * scale) * .5f + .5f);
			dy = 0f;
		} else {
			scale = (float) width / bw;
			dx = 0f;
			dy = (int) ((height - bh * scale) * .5f + .5f);
		}
		source.set(0, 0, bw, bh);
		destination.set(dx, dy, dx + bw * scale, dy + bh * scale);
	}

	@Override
	public void draw(Canvas canvas) {
		Interpolator interpolator = AnimationUtils.DECELERATE_INTERPOLATOR;
		canvas.drawColor(backgroundColor);
		Bitmap selected = videoThumbnailPreview != null ? videoThumbnailPreview : this.bitmap;
		Bitmap bitmap = selected != null && !selected.isRecycled() ? selected : null;
		boolean hasImage = bitmap != null;
		int vw = getWidth(), vh = getHeight();
		if (hiddenImageDescription != null && (!hasImage || sfwMode)) {
			int surface = backgroundColor | 0xff000000;
			canvas.drawColor(surface);
			if (hiddenImageIcon == null) {
				hiddenImageIcon = ResourceUtils.getDrawable(getContext(), R.drawable.ic_pe_hide).mutate();
				ThemeEngine.Theme theme = ThemeEngine.getTheme(getContext());
				hiddenImageIcon.setTint(OpaqueColors.readable(theme.meta, surface, 4.5,
						OpaqueColors.Policy.DRAWER_DIRECT));
			}
			Drawable icon = hiddenImageGroup && overlayDrawable != null ? overlayDrawable : hiddenImageIcon;
			int size = Math.min(Math.min(vw, vh), Math.round(22f * ResourceUtils.obtainDensity(this)));
			int left = (vw - size) / 2, top = (vh - size) / 2;
			icon.setBounds(left, top, left + size, top + size);
			icon.draw(canvas);
			if (drawTouching) super.draw(canvas);
			if (cornersDrawable != null) cornersDrawable.draw(canvas);
			return;
		}
		int dt = videoThumbnailPreview == null && imageApplyTime > 0L
				? (int) (SystemClock.elapsedRealtime() - imageApplyTime) : Integer.MAX_VALUE;
		long imageFadeDuration = hiddenImageDescription != null ? InterfaceMotion.duration(140) : 200;
		float alpha = imageFadeDuration > 0
				? interpolator.getInterpolation(Math.min(dt / (float) imageFadeDuration, 1f)) : 1f;
		boolean invalidate = false;
		float previewAlpha = 1f;
		if (videoThumbnailTransition) {
			float progress = Math.min((SystemClock.uptimeMillis() - videoThumbnailTransitionStart)
					/ (float) VIDEO_THUMBNAIL_FADE_DURATION, 1f);
			if (progress >= 1f) finishVideoThumbnailTransition();
			else {
				Bitmap previous = previousVideoThumbnail != null ? previousVideoThumbnail : this.bitmap;
				if (previous != null && !previous.isRecycled()) {
					setBitmapBounds(previous, vw, vh);
					bitmapPaint.setAlpha(255);
					bitmapPaint.setColorFilter(null);
					canvas.drawBitmap(previous, source, destination, bitmapPaint);
					previewAlpha = interpolator.getInterpolation(progress);
				}
				invalidate = true;
			}
		}
		// Composite the whole new frame, including fit-mode borders, over the previous one.
		// Canvas owns the small temporary render layer; no extra captured Bitmap is allocated.
		int previewLayer = previewAlpha < 1f
				? canvas.saveLayerAlpha(0, 0, vw, vh, Math.round(255 * previewAlpha)) : -1;
		if (previewLayer >= 0) canvas.drawColor(backgroundColor);
		if (hasImage) {
			setBitmapBounds(bitmap, vw, vh);
			if (bitmap.hasAlpha()) {
				int left = Math.max((int) (destination.left + 0.5f), 0);
				int top = Math.max((int) (destination.top + 0.5f), 0);
				int right = Math.min((int) (destination.right + 0.5f), vw);
				int bottom = Math.min((int) (destination.bottom + 0.5f), vh);
				if (tileDrawable == null) {
					tileDrawable = new TransparentTileDrawable(getContext(), false);
				}
				tileDrawable.setBounds(left, top, right, bottom);
				tileDrawable.draw(canvas);
			}
			bitmapPaint.setAlpha((int) (0xff * alpha));
			float contrast = interpolator.getInterpolation(Math.min(dt / 300f, 1f));
			float saturation = hiddenImageDescription != null
					? 1f : interpolator.getInterpolation(Math.min(dt / 400f, 1f));
			if (saturation < 1f) {
				float[] matrix = workColorMatrix;
				float contrastGain = 1f + 2f * (1f -  contrast);
				float contrastExtra = (1f - contrastGain) * 255f;
				matrix[0] = matrix[6] = matrix[12] = contrastGain;
				matrix[4] = matrix[9] = matrix[14] = contrastExtra;
				colorMatrix2.set(matrix);
				colorMatrix1.setSaturation(saturation);
				colorMatrix1.postConcat(colorMatrix2);
				bitmapPaint.setColorFilter(new ColorMatrixColorFilter(colorMatrix1));
			} else {
				bitmapPaint.setColorFilter(null);
			}
			invalidate |= saturation < 1f || alpha < 1f;
			canvas.drawBitmap(bitmap, source, destination, bitmapPaint);
		}
		if (previewLayer >= 0) canvas.restoreToCount(previewLayer);
		if (sfwMode) {
			canvas.drawColor(backgroundColor & 0x00ffffff | 0xe0000000);
		}
		Drawable overlayDrawable = videoThumbnailPreview != null && overlay == Overlay.WARNING ? null : this.overlayDrawable;
		if (videoThumbnailPreview == null && error && !keepOverlayOnError) {
			if (errorOverlayDrawable == null) {
				errorOverlayDrawable = ResourceUtils.getDrawable(getContext(), R.attr.iconAttachmentWarning, 0);
			}
			overlayDrawable = errorOverlayDrawable;
		}
		boolean cleanVideoPreview = postVideoStyle && overlay == Overlay.VIDEO && hasImage
				&& (videoThumbnailPreview != null || !error);
		if (cleanVideoPreview && !sfwMode) {
			// Use the visible image, not fit-mode letterboxing; keep the physical right corner in RTL.
			float left = Math.max(0f, destination.left), top = Math.max(0f, destination.top);
			float right = Math.min(vw, destination.right), bottom = Math.min(vh, destination.bottom);
			if (right - left >= videoBadgeWidth + 2 * videoBadgeInset
					&& bottom - top >= videoBadgeHeight + 2 * videoBadgeInset) {
				int badgeRight = Math.round(right - videoBadgeInset), badgeBottom = Math.round(bottom - videoBadgeInset);
				videoMiniBadge.setBounds(badgeRight - Math.round(videoBadgeWidth), badgeBottom - Math.round(videoBadgeHeight),
						badgeRight, badgeBottom);
				videoMiniBadge.setAlpha(Math.round(255 * alpha));
				videoMiniBadge.draw(canvas);
			}
		}
		if (overlay == Overlay.PENDING_APPROVAL && overlayDrawable != null) {
			if (!hasImage || sfwMode) {
				if (pendingMediaPlaceholder == null) {
					pendingMediaPlaceholder = ResourceUtils.getDrawable(getContext(), R.drawable.soyjak_pending_placeholder);
					if (pendingMediaPlaceholder instanceof BitmapDrawable bitmapDrawable) {
						bitmapDrawable.setFilterBitmap(false);
					}
				}
				int imageSize = Math.min(vw, vh);
				int left = (vw - imageSize) / 2, top = (vh - imageSize) / 2;
				pendingMediaPlaceholder.setBounds(left, top, left + imageSize, top + imageSize);
				pendingMediaPlaceholder.draw(canvas);
			}
			int inset = Math.round(2f * ResourceUtils.obtainDensity(this));
			int size = Math.min(overlayDrawable.getIntrinsicWidth(), Math.min(vw, vh) - 2 * inset);
			if (size > 0) {
				int right = vw - inset;
				overlayDrawable.setBounds(right - size, inset, right, inset + size);
				overlayDrawable.draw(canvas);
			}
		} else if (!cleanVideoPreview && overlayDrawable != null) {
			if (hasImage && !sfwMode) {
				canvas.drawColor((int) (0x66 * alpha) << 24);
			}
			int dw = overlayDrawable.getIntrinsicWidth(), dh = overlayDrawable.getIntrinsicHeight();
			int left = (vw - dw) / 2, top = (vh - dh) / 2, right = left + dw, bottom = top + dh;
			overlayDrawable.setBounds(left, top, right, bottom);
			overlayDrawable.draw(canvas);
		}
		if (drawTouching) {
			super.draw(canvas);
		}
		if (cornersDrawable != null) {
			cornersDrawable.draw(canvas);
		}
		if (invalidate) {
			invalidate();
		}
	}
}
