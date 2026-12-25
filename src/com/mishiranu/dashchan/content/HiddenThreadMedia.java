package com.mishiranu.dashchan.content;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.net.Uri;
import android.util.LruCache;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.model.FileHolder;
import com.mishiranu.dashchan.content.security.HiddenThreadSecrets;
import com.mishiranu.dashchan.content.security.SecurityStore;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.ht.HiddenThread;
import com.mishiranu.dashchan.util.ht.HiddenThreadImage;
import java.io.File;
import com.mishiranu.dashchan.content.security.VaultStreams;
import java.io.InputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public final class HiddenThreadMedia {
	public static final int MAX_FILE_BYTES = 16 * 1024 * 1024;
	public static final int MAX_TEXT_LENGTH = 16_384;
	private static final byte[] PNG_HEADER = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};
	private static final ThreadPoolExecutor EXECUTOR = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
			new ArrayBlockingQueue<>(8), runnable -> new Thread(runnable, "HiddenThread"));
	private static final LruCache<ScanKey, Scan> SCANS = new LruCache<>(48);
	private static final HashMap<ScanKey, List<Consumer<Scan>>> PENDING = new HashMap<>();
	private static long generation;

	public record Result(String text, int fileCount) {}
	public enum Status {FOUND, NOT_FOUND, UNAVAILABLE, BUSY}
	public record Scan(Status status, Result result) {}
	private record ScanKey(File file, long size, long modified, long generation) {}

	private HiddenThreadMedia() {}

	public static boolean pngName(String name) {
		return name != null && name.toLowerCase(Locale.ROOT).endsWith(".png");
	}

	public static File cached(Uri uri) {
		return uri != null ? CacheManager.getInstance().getMediaFile(uri, false) : null;
	}

	public static synchronized long generation() {
		return generation;
	}

	public static synchronized void invalidate() {
		generation++;
		SCANS.evictAll();
		PENDING.clear();
		ConcurrentUtils.HANDLER.post(com.mishiranu.dashchan.ui.HiddenThreadUi::clearPresentation);
	}

	public static boolean run(Runnable task) {
		try {
			EXECUTOR.execute(task);
			return true;
		} catch (RejectedExecutionException e) {
			return false;
		}
	}

	public static boolean available(Context context) {
		return HiddenThreadSettings.enabled() && !SecurityStore.locked(context);
	}

	public static boolean supports(FileHolder file) {
		long pixels = (long) file.getImageWidth() * file.getImageHeight();
		return file.getSize() > 0 && file.getSize() <= MAX_FILE_BYTES && pixels > 0
				&& pixels <= HiddenThreadImage.pixelBudget() && switch (file.getImageType()) {
			case IMAGE_PNG, IMAGE_JPEG, IMAGE_WEBP -> true;
			default -> false;
		};
	}

	private static boolean isPng(File file) throws IOException {
		try (InputStream input = VaultStreams.read(file)) {
			byte[] header = new byte[PNG_HEADER.length];
			new java.io.DataInputStream(input).readFully(header);
			return Arrays.equals(header, PNG_HEADER);
		} catch (java.io.EOFException e) {
			return false;
		}
	}

	private static ScanKey scanKey(File file) {
		return new ScanKey(file, file.length(), file.lastModified(), generation);
	}

	public static void scan(Context context, File file, String password, boolean remember, Consumer<Scan> callback) {
		if (!available(context) || !CacheManager.getInstance().isMediaReadable(file)) {
			callback.accept(new Scan(Status.UNAVAILABLE, null));
			return;
		}
		Context app = context.getApplicationContext();
		ScanKey key;
		synchronized (HiddenThreadMedia.class) {
			key = scanKey(file);
			if (password == null) {
				Scan cached = SCANS.get(key);
				if (cached != null) {
					callback.accept(cached);
					return;
				}
				List<Consumer<Scan>> callbacks = PENDING.get(key);
				if (callbacks != null) {
					if (callbacks.size() < 24) callbacks.add(callback);
					else callback.accept(new Scan(Status.BUSY, null));
					return;
				}
				PENDING.put(key, new ArrayList<>(List.of(callback)));
			}
		}
		boolean submitted = run(() -> {
			Scan scan = scanFile(app, key, password, remember);
			ConcurrentUtils.HANDLER.post(() -> {
				List<Consumer<Scan>> callbacks;
				synchronized (HiddenThreadMedia.class) {
					callbacks = password == null ? PENDING.remove(key) : List.of(callback);
					if (key.generation != generation || !available(app) || callbacks == null) return;
					if (!key.equals(scanKey(file)) || !CacheManager.getInstance().isMediaReadable(file)) return;
					if (scan.status == Status.FOUND
							|| password == null && scan.status == Status.NOT_FOUND) {
						SCANS.put(key, scan);
					}
				}
				for (Consumer<Scan> consumer : callbacks) consumer.accept(scan);
			});
		});
		if (!submitted) {
			synchronized (HiddenThreadMedia.class) {
				if (password == null) PENDING.remove(key);
			}
			callback.accept(new Scan(Status.BUSY, null));
		}
	}

	private static Scan scanFile(Context context, ScanKey key, String password, boolean remember) {
		if (key.generation != generation() || !available(context)) return new Scan(Status.UNAVAILABLE, null);
		long logicalBytes = VaultStreams.size(key.file);
		if (logicalBytes <= 0 || logicalBytes > MAX_FILE_BYTES) return new Scan(Status.UNAVAILABLE, null);
		Bitmap bitmap = null;
		try (HiddenThreadSecrets.Credentials credentials = HiddenThreadSecrets.load(context)) {
			if (!isPng(key.file)) return new Scan(Status.NOT_FOUND, null);
			bitmap = HiddenThreadImage.decodeExact(key.file);
			List<HiddenThreadImage.Attempt> attempts = credentials.passwords();
			if (password != null && !password.isEmpty()) {
				// Try just the supplied password first so only a verified input can be remembered.
				var post = HiddenThreadImage.extract(bitmap,
						List.of(new HiddenThreadImage.Attempt("entered", password)), List.of());
				if (post != null && post.passwordUsed != null) {
					if (remember && key.generation == generation() && available(context)) {
						HiddenThreadSecrets.rememberPassword(context, password);
					}
					return result(post);
				}
				return new Scan(Status.NOT_FOUND, null);
			}
			return result(HiddenThreadImage.extract(bitmap, attempts, credentials.keys()));
		} catch (Exception | OutOfMemoryError e) {
			return new Scan(Status.UNAVAILABLE, null);
		} finally {
			if (bitmap != null) bitmap.recycle();
		}
	}

	private static Scan result(HiddenThread.Post post) {
		if (post == null) return new Scan(Status.NOT_FOUND, null);
		String text = post.message;
		if (text.length() > MAX_TEXT_LENGTH) text = text.substring(0, MAX_TEXT_LENGTH) + "…";
		int fileCount = post.files.size();
		for (byte[] bytes : post.files.values()) Arrays.fill(bytes, (byte) 0);
		return new Scan(Status.FOUND, new Result(text, fileCount));
	}

	public static void encode(File file, FileHolder holder, File output, String message,
			String password, String recipient) throws Exception {
		if (!supports(holder) || StringUtils.isEmptyOrWhitespace(message) || message.length() > MAX_TEXT_LENGTH) {
			throw new IOException("Invalid HiddenThread input");
		}
		// Animated PNG and WebP may contain multiple frames, which represent different images.
		if (com.mishiranu.dashchan.media.AnimatedPhoto.isAnimated(file, holder)) {
			throw new IOException("Animated carrier");
		}
		Bitmap source = HiddenThreadImage.decodeExact(file);
		Bitmap carrier = source;
		Bitmap encoded = null;
		try {
			if (holder.getImageRotation() != 0) {
				Matrix rotate = new Matrix();
				rotate.postRotate(holder.getImageRotation());
				carrier = Bitmap.createBitmap(source, 0, 0, source.getWidth(), source.getHeight(), rotate, true);
			}
			byte[] payload = HiddenThread.buildPayload(message, Map.of(), password, null, recipient);
			try {
				encoded = HiddenThreadImage.embed(carrier, payload, true);
				HiddenThreadImage.writePng(encoded, output);
			} finally {
				Arrays.fill(payload, (byte) 0);
			}
			if (output.length() > MAX_FILE_BYTES) throw new IOException("PNG too large");
		} finally {
			if (encoded != null) encoded.recycle();
			if (carrier != source) carrier.recycle();
			source.recycle();
		}
	}
}
