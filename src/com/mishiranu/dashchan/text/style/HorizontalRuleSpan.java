package com.mishiranu.dashchan.text.style;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.style.LineBackgroundSpan;

public final class HorizontalRuleSpan implements LineBackgroundSpan {
	@Override
	public void drawBackground(Canvas canvas, Paint paint, int left, int right, int top, int baseline, int bottom,
			CharSequence text, int start, int end, int lineNumber) {
		int alpha = paint.getAlpha();
		float half = Math.max(1f, paint.getTextSize() / 16f) / 2f;
		float y = (top + bottom) / 2f;
		paint.setAlpha(Math.round(alpha * 0.32f));
		canvas.drawRect(left, y - half, right, y + half, paint);
		paint.setAlpha(alpha);
	}
}
