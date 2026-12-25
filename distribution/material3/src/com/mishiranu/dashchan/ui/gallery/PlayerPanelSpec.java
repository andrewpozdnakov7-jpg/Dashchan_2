package com.mishiranu.dashchan.ui.gallery;

import java.util.Locale;

/** Pure decisions shared by the live player and its settings samples. All dimensions use the same units. */
final class PlayerPanelSpec {
	private PlayerPanelSpec() {}

	static final float FADED_ALPHA = 0.20f;
	static final long HOUR = 3600000L;

	static String clock(long millis, long duration) {
		long seconds = Math.max(0L, millis) / 1000;
		return duration >= HOUR || millis >= HOUR
				? String.format(Locale.US, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
				: String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60);
	}

	static boolean inline(boolean wideViewport, int width, int inlineTrack) {
		return wideViewport && width > 0 && inlineTrack >= Math.ceil(width * 0.60);
	}

	static int tipLeft(int thumbCenter, int tipWidth, int width) {
		return Math.max(0, Math.min(thumbCenter - tipWidth / 2, width - tipWidth));
	}
}
