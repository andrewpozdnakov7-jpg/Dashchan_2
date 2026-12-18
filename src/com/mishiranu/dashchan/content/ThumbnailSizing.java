package com.mishiranu.dashchan.content;

/** Thumbnail-only limits; never used for decoding or saving original attachments. */
public final class ThumbnailSizing {
	public static final int MAX_EDGE = 2048;
	public static final long MAX_PIXELS = 1024L * 1024;
	private static final long MAX_DECODED_PIXELS = MAX_PIXELS * 4;

	private ThumbnailSizing() {}

	public static int[] dimensions(int width, int height, int targetShortSide) {
		if (width <= 0 || height <= 0 || targetShortSide <= 0) return null;
		double scale = Math.min(1d, (double) targetShortSide / Math.min(width, height));
		scale = Math.min(scale, (double) MAX_EDGE / Math.max(width, height));
		scale = Math.min(scale, Math.sqrt((double) MAX_PIXELS / ((long) width * height)));
		return new int[] {Math.max(1, (int) (width * scale)), Math.max(1, (int) (height * scale))};
	}

	/** Resolution needed by a tile, using the same fit/cover scale as AttachmentView. */
	public static int targetForTile(int tileWidth, int tileHeight, int width, int height, boolean crop) {
		if (tileWidth <= 0 || tileHeight <= 0) return 0;
		if (width <= 0 || height <= 0) return Math.min(MAX_EDGE, Math.max(tileWidth, tileHeight));
		double sx = (double) tileWidth / width, sy = (double) tileHeight / height;
		return Math.max(1, Math.min(MAX_EDGE, (int) Math.ceil(Math.min(width, height)
				* (crop ? Math.max(sx, sy) : Math.min(sx, sy)))));
	}

	public static boolean improvesTile(int oldWidth, int oldHeight, int width, int height,
			int tileWidth, int tileHeight, boolean crop) {
		if (width <= 0 || height <= 0) return false;
		if (oldWidth <= 0 || oldHeight <= 0) return true;
		if (tileWidth <= 0 || tileHeight <= 0) return (long) width * height > (long) oldWidth * oldHeight;
		double oldX = (double) oldWidth / tileWidth, oldY = (double) oldHeight / tileHeight;
		double x = (double) width / tileWidth, y = (double) height / tileHeight;
		return (crop ? Math.min(x, y) : Math.max(x, y)) > (crop ? Math.min(oldX, oldY) : Math.max(oldX, oldY));
	}

	public static int sampleSize(int width, int height, int targetShortSide) {
		int[] target = dimensions(width, height, targetShortSide);
		if (target == null) return 0;
		int sample = 1;
		while (sample <= (1 << 29) && width / (sample * 2) >= target[0] &&
				height / (sample * 2) >= target[1]) {
			sample *= 2;
		}
		// Extreme aspect ratios can have a one-pixel short side. Still bound decoded allocation.
		while (sample <= (1 << 29) && (ceilDivide(width, sample) > MAX_EDGE * 2L ||
				ceilDivide(height, sample) > MAX_EDGE * 2L ||
				ceilDivide(width, sample) * ceilDivide(height, sample) > MAX_DECODED_PIXELS)) {
			sample *= 2;
		}
		return sample;
	}

	private static long ceilDivide(int value, int divisor) {
		return ((long) value + divisor - 1) / divisor;
	}
}
