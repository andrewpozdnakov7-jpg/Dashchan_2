package com.mishiranu.dashchan.text.style;

import android.graphics.Color;
import android.text.TextPaint;
import androidx.core.graphics.ColorUtils;
import com.mishiranu.dashchan.graphics.ColorScheme;

public final class TranscriptionSpan extends ItalicSpan implements ColorScheme.Span {
	private static final int DARK_BLUE = 0xff17467e;
	private static final int LIGHT_BLUE = 0xffa9cfff;

	private int foregroundColor = DARK_BLUE;

	@Override
	public void applyColorScheme(ColorScheme colorScheme) {
		if (colorScheme != null) {
			int background = colorScheme.windowBackgroundColor | Color.BLACK;
			foregroundColor = ColorUtils.calculateContrast(DARK_BLUE, background)
					>= ColorUtils.calculateContrast(LIGHT_BLUE, background) ? DARK_BLUE : LIGHT_BLUE;
		}
	}

	@Override
	public void updateDrawState(TextPaint paint) {
		super.updateDrawState(paint);
		if (paint.getColor() != Color.TRANSPARENT) paint.setColor(foregroundColor);
	}
}
