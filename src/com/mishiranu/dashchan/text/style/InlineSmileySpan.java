package com.mishiranu.dashchan.text.style;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.text.style.ReplacementSpan;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** An image occupying one inline position in a comment. Each view gets its own copy. */
public final class InlineSmileySpan extends ReplacementSpan {
	public final String chanName;
	public final Uri uri;
	private final int width;
	private final int height;
	private Drawable drawable;

	public InlineSmileySpan(String chanName, Uri uri, int width, int height, CharSequence description) {
		this.chanName = chanName;
		this.uri = uri;
		this.width = width;
		this.height = height;
		setContentDescription(description != null && description.length() > 0 ? description : "☺");
	}

	public InlineSmileySpan copy() {
		return new InlineSmileySpan(chanName, uri, width, height, getContentDescription());
	}

	public void setDrawable(Drawable drawable) {
		this.drawable = drawable;
	}

	private float scale(Paint paint) {
		return paint.getTextSize() / Math.max(16f, Math.max(width / 4f, height / 3f));
	}

	@Override
	public int getSize(@NonNull Paint paint, CharSequence text, int start, int end, @Nullable Paint.FontMetricsInt fm) {
		float scale = scale(paint);
		if (fm != null) {
			Paint.FontMetricsInt base = paint.getFontMetricsInt();
			fm.descent = base.descent;
			fm.bottom = base.bottom;
			fm.ascent = Math.min(base.ascent, fm.descent - Math.round(height * scale));
			fm.top = Math.min(base.top, fm.ascent);
		}
		return Math.max(1, Math.round(width * scale));
	}

	@Override
	public void draw(@NonNull Canvas canvas, CharSequence text, int start, int end, float x,
			int top, int baseline, int bottom, @NonNull Paint paint) {
		if (paint.getAlpha() == 0) return;
		if (drawable != null) {
			float scale = scale(paint);
			int w = Math.max(1, Math.round(width * scale));
			int h = Math.max(1, Math.round(height * scale));
			int saved = canvas.save();
			canvas.translate(x, baseline + paint.getFontMetricsInt().descent - h);
			canvas.scale((float) w / drawable.getBounds().width(), (float) h / drawable.getBounds().height());
			drawable.draw(canvas);
			canvas.restoreToCount(saved);
		} else {
			canvas.drawText(text, start, end, x, baseline, paint);
		}
	}
}
