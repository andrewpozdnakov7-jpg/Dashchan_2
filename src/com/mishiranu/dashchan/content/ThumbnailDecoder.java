package com.mishiranu.dashchan.content;

import com.mishiranu.dashchan.content.security.VaultStreams;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.SystemClock;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.content.model.FileHolder;
import com.mishiranu.dashchan.util.GraphicsUtils;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;

/** Reads/decode limits apply only to previews. Streams are read once, including archive/network streams. */
public final class ThumbnailDecoder {
	public static final int MAX_INPUT_BYTES = 32 * 1024 * 1024;

	private ThumbnailDecoder() {}

	/** Optional per-read timings, populated on the worker that reads the cached thumbnail. */
	public static final class ReadTiming {
		long fileBytes, lookupNanos, boundsNanos, decodeNanos, resizeNanos, touchNanos;

		public long fileBytes() { return fileBytes; }
		public long lookupNanos() { return lookupNanos; }
		public long boundsNanos() { return boundsNanos; }
		public long decodeNanos() { return decodeNanos; }
		public long resizeNanos() { return resizeNanos; }
		public long touchNanos() { return touchNanos; }
	}

	public static int targetSize(Resources resources) {
		// Preserve the existing 72dp short-side preview quality.
		return Math.max(1, Math.min(1024, (int) (72f * ResourceUtils.obtainDensity(resources))));
	}

	public static final class LimitedOutput extends ByteArrayOutputStream {
		private void check(int length) {
			if (length < 0 || length > MAX_INPUT_BYTES - count) {
				throw new IllegalArgumentException("Thumbnail input exceeds size limit");
			}
			if (Thread.currentThread().isInterrupted()) {
				throw new IllegalStateException("Thumbnail loading interrupted");
			}
		}

		@Override
		public synchronized void write(int value) {
			check(1);
			super.write(value);
		}

		@Override
		public synchronized void write(byte[] bytes, int offset, int length) {
			check(length);
			super.write(bytes, offset, length);
		}

		public Bitmap decode(int targetSize) {
			return ThumbnailDecoder.decode(buf, count, targetSize);
		}
	}

	public static Bitmap decode(InputStream input, int targetSize) throws IOException {
		LimitedOutput output = new LimitedOutput();
		byte[] buffer = new byte[16 * 1024];
		int count;
		while ((count = input.read(buffer)) >= 0) {
			if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
			if (count == 0) {
				int value = input.read();
				if (value < 0) break;
				if (output.size() == MAX_INPUT_BYTES) throw new IOException("Thumbnail input exceeds size limit");
				output.write(value);
				continue;
			}
			if (count > MAX_INPUT_BYTES - output.size()) throw new IOException("Thumbnail input exceeds size limit");
			output.write(buffer, 0, count);
		}
		return output.decode(targetSize);
	}

	public static Bitmap decode(byte[] bytes, int length, int targetSize) {
		if (length <= 0 || length > MAX_INPUT_BYTES || length > bytes.length) return null;
		BitmapFactory.Options options = new BitmapFactory.Options();
		options.inJustDecodeBounds = true;
		BitmapFactory.decodeByteArray(bytes, 0, length, options);
		if (com.mishiranu.dashchan.media.VideoDiagnostics.isRecording()
				&& targetSize > targetSize(MainApplication.getInstance().getResources())) {
			com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("thumbnail_loader input_width=" + options.outWidth
					+ " input_height=" + options.outHeight + " target_px=" + targetSize);
		}
		if (!prepare(options, targetSize)) return null;
		return resize(BitmapFactory.decodeByteArray(bytes, 0, length, options), targetSize);
	}

	public static Bitmap decode(File file, int targetSize) {
		return decode(file, targetSize, null);
	}

	static Bitmap decode(File file, int targetSize, ReadTiming timing) {
		if (VaultStreams.protectedFile(file)) {
			try (InputStream input = VaultStreams.read(file)) { return decode(input, targetSize); }
			catch (IOException e) { return null; }
		}
		long length = file.length();
		if (length <= 0 || length > MAX_INPUT_BYTES) return null;
		if (timing != null) timing.fileBytes = length;
		BitmapFactory.Options options = new BitmapFactory.Options();
		options.inJustDecodeBounds = true;
		String path = file.getPath();
		long started = timing != null ? SystemClock.elapsedRealtimeNanos() : 0;
		BitmapFactory.decodeFile(path, options);
		if (timing != null) timing.boundsNanos = SystemClock.elapsedRealtimeNanos() - started;
		if (!prepare(options, targetSize)) return null;
		started = timing != null ? SystemClock.elapsedRealtimeNanos() : 0;
		Bitmap bitmap = BitmapFactory.decodeFile(path, options);
		if (timing != null) {
			long now = SystemClock.elapsedRealtimeNanos();
			timing.decodeNanos = now - started;
			started = now;
		}
		Bitmap result = resize(bitmap, targetSize);
		if (timing != null) timing.resizeNanos = SystemClock.elapsedRealtimeNanos() - started;
		return result;
	}

	/** A completed original is decoded at the tile's resolution, with the same bounded preview allocation. */
	static Bitmap decodeStaticOriginal(File file, int tileWidth, int tileHeight, boolean crop) throws IOException {
		if (file.length() <= 0 || file.length() > MAX_INPUT_BYTES) return null;
		FileHolder holder = FileHolder.obtain(file);
		switch (holder.getImageType()) {
			case IMAGE_JPEG: case IMAGE_BMP: case IMAGE_TIFF: break;
			case IMAGE_HEIF: case IMAGE_AVIF: {
				// ImageDecoder recognizes sequences and applies container orientation itself.
				return android.graphics.ImageDecoder.decodeBitmap(VaultStreams.image(file),
						(decoder, info, source) -> {
							if (info.isAnimated()) throw new IllegalArgumentException("Animated media");
							int w = info.getSize().getWidth(), h = info.getSize().getHeight();
							int[] size = ThumbnailSizing.dimensions(w, h, ThumbnailSizing.targetForTile(tileWidth, tileHeight, w, h, crop));
							if (size == null) throw new IllegalArgumentException("Invalid bounds");
							decoder.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
							decoder.setTargetSize(size[0], size[1]);
						});
			}
			case IMAGE_PNG: {
				var data = holder.getPngData();
				if (data == null || !data.complete || data.animated) return null;
				break;
			}
			case IMAGE_WEBP: {
				// VP8X's animation flag distinguishes extended still images from animations.
				try (InputStream input = holder.openInputStream()) {
					byte[] header = new byte[21];
					int read = 0;
					while (read < header.length) {
						int count = input.read(header, read, header.length - read);
						if (count <= 0) break;
						read += count;
					}
					if (read < 21 || header[12] == 'V' && header[13] == 'P' && header[14] == '8'
							&& header[15] == 'X' && (header[20] & 2) != 0) return null;
				}
				break;
			}
			default: return null;
		}
		int width = holder.getImageWidth(), height = holder.getImageHeight();
		int target = ThumbnailSizing.targetForTile(tileWidth, tileHeight, width, height, crop);
		Bitmap bitmap = decode(file, target);
		if (bitmap == null && holder.getImageType() == FileHolder.ImageType.IMAGE_TIFF) {
			int[] size = ThumbnailSizing.dimensions(width, height, target);
			if (size != null) bitmap = holder.readImageBitmap(Math.max(size[0], size[1]), false, false);
		}
		if (bitmap != null) {
			bitmap = GraphicsUtils.applyRotation(bitmap, holder.getImageRotation());
			Float gamma = holder.getImageGammaCorrectionForSkia();
			if (gamma != null) bitmap = GraphicsUtils.applyGammaCorrection(bitmap, gamma);
			if (bitmap != null && com.mishiranu.dashchan.media.VideoDiagnostics.isRecording())
				com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("thumbnail_loader group_original input_width=" + width
						+ " input_height=" + height + " target_px=" + target + " bitmap_width=" + bitmap.getWidth()
						+ " bitmap_height=" + bitmap.getHeight() + " tile_width=" + tileWidth + " tile_height=" + tileHeight);
		}
		return bitmap;
	}

	private static boolean prepare(BitmapFactory.Options options, int targetSize) {
		if (Thread.currentThread().isInterrupted()) return false;
		options.inSampleSize = ThumbnailSizing.sampleSize(options.outWidth, options.outHeight, targetSize);
		options.inJustDecodeBounds = false;
		options.inScaled = false;
		options.inPreferredConfig = Bitmap.Config.ARGB_8888;
		return options.inSampleSize > 0;
	}

	private static Bitmap resize(Bitmap bitmap, int targetSize) {
		if (bitmap == null) return null;
		if (Thread.currentThread().isInterrupted()) {
			bitmap.recycle();
			return null;
		}
		int[] size = ThumbnailSizing.dimensions(bitmap.getWidth(), bitmap.getHeight(), targetSize);
		Bitmap result = bitmap;
		try {
			if (size[0] != bitmap.getWidth() || size[1] != bitmap.getHeight()) {
				result = Bitmap.createScaledBitmap(bitmap, size[0], size[1], true);
			}
			return result;
		} catch (RuntimeException | OutOfMemoryError e) {
			bitmap.recycle();
			throw e;
		} finally {
			if (result != bitmap) bitmap.recycle();
		}
	}
}
