package com.mishiranu.dashchan.media;

import com.mishiranu.dashchan.content.security.VaultStreams;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Rect;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import com.mishiranu.dashchan.content.model.FileHolder;
import java.io.File;
import java.io.IOException;

/** A decoded animation whose drawable and frame capture stay with the UI owner. */
public final class AnimatedPhoto implements AutoCloseable {
	private static final class StillImage extends RuntimeException {
		StillImage() { super(null, null, false, false); }
	}

	private final Drawable drawable;
	private final AnimatedPngDecoder png;

	private AnimatedPhoto(Drawable drawable, AnimatedPngDecoder png) {
		this.drawable = drawable;
		this.png = png;
	}

	public static boolean isAnimated(File file, FileHolder holder) throws IOException {
		if (holder.getImageType() == FileHolder.ImageType.IMAGE_PNG) {
			PngData data = holder.getPngData();
			return data != null && data.animated;
		}
		if (holder.getImageType() != FileHolder.ImageType.IMAGE_WEBP) return false;
		boolean[] animated = {false};
		try {
			ImageDecoder.decodeDrawable(ImageDecoder.createSource(file), (decoder, info, source) -> {
				animated[0] = info.isAnimated();
				throw new StillImage();
			});
		} catch (StillImage ignored) {}
		return animated[0];
	}

	public static AnimatedPhoto open(File file, FileHolder holder, int maxSide) throws IOException {
		switch (holder.getImageType()) {
			case IMAGE_PNG: {
				PngData data = holder.getPngData();
				if (data == null || !data.complete || !data.animated) return null;
				AnimatedPngDecoder png = new AnimatedPngDecoder(holder);
				return new AnimatedPhoto(png.getDrawable(), png);
			}
			case IMAGE_WEBP:
			case IMAGE_GIF: {
				try {
					Drawable drawable = ImageDecoder.decodeDrawable(VaultStreams.image(file), (decoder, info, source) -> {
						if (!info.isAnimated()) throw new StillImage();
						if (maxSide > 0) decoder.setTargetSampleSize(FileHolder.calculateInSampleSize(maxSide,
								info.getSize().getWidth(), info.getSize().getHeight()));
					});
					return drawable instanceof AnimatedImageDrawable ? new AnimatedPhoto(drawable, null) : null;
				} catch (StillImage ignored) {
					return null;
				}
			}
			default: return null;
		}
	}

	public Drawable drawable() { return drawable; }

	public void start() {
		if (drawable instanceof AnimatedImageDrawable animated) animated.start();
	}

	public void stop() {
		if (drawable instanceof AnimatedImageDrawable animated) animated.stop();
	}

	public Bitmap captureFrame() {
		if (png != null) return png.copyCurrentFrame();
		stop();
		Bitmap frame = Bitmap.createBitmap(drawable.getIntrinsicWidth(), drawable.getIntrinsicHeight(), Bitmap.Config.ARGB_8888);
		Rect bounds = drawable.copyBounds();
		try {
			drawable.setBounds(0, 0, frame.getWidth(), frame.getHeight());
			drawable.draw(new Canvas(frame));
			return frame;
		} catch (RuntimeException | Error e) {
			frame.recycle();
			throw e;
		} finally {
			drawable.setBounds(bounds);
		}
	}

	@Override public void close() {
		stop();
		drawable.setCallback(null);
		if (png != null) png.recycle();
	}
}
