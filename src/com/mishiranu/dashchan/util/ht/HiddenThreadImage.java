// Ported from ezzzzzzzzh/saechka 0.1.17, based on anon25519/HiddenThread. See docs/HIDDEN_THREAD_LICENSES.md.
package com.mishiranu.dashchan.util.ht;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * PNG container layer: embeds a built payload into the pixels of a container image and extracts
 * payloads back, following HiddenThread loadPostFromImage: header probe of 32 or 97 bytes with
 * the matching shuffle length, decrypt-then-magic recognition, empty password tried last.
 */
public final class HiddenThreadImage {
	public static final int MAX_PIXELS = 12_000_000;
	private static final int MAX_PAYLOAD_BYTES = 64 * 1024;

	public static long pixelBudget() {
		return Math.min(MAX_PIXELS, Runtime.getRuntime().maxMemory() / 40L);
	}

	public static final class Attempt {
		public final String label;	// alias or null for the empty password
		public final String password;

		public Attempt(String label, String password) {
			this.label = label;
			this.password = password;
		}
	}

	public static final class KeyPair {
		public final String alias;
		public final byte[] privateKeyD;	// raw 32 bytes
		public final String privateKeyBase58;
		public final String publicKeyBase58;

		public KeyPair(String alias, byte[] privateKeyD, String privateKeyBase58, String publicKeyBase58) {
			this.alias = alias;
			this.privateKeyD = privateKeyD;
			this.privateKeyBase58 = privateKeyBase58;
			this.publicKeyBase58 = publicKeyBase58;
		}
	}

	private HiddenThreadImage() {}

	/** Encodes {@code payload} into a copy of the image; {@code adjustResolution} enlarges the canvas when needed. */
	public static Bitmap embed(Bitmap container, byte[] payload, boolean adjustResolution) throws Exception {
		Bitmap original = container;
		int width = container.getWidth();
		int height = container.getHeight();
		if ((long) width * height > pixelBudget() || payload.length > MAX_PAYLOAD_BYTES) {
			throw new IllegalArgumentException("Image or payload exceeds size limit");
		}
		if (adjustResolution && Stegano.carrierCount(width * height) < payload.length) {
			// Grow the canvas like calcContainerSize: target fill ratio 20 %, cap at 60 %.
			double ratio = (double) width / height;
			int pixelCount = Math.max(width * height, (int) Math.ceil(payload.length / 0.2 / 3));
			int newWidth = (int) Math.ceil(Math.sqrt(pixelCount * ratio));
			int newHeight = (int) Math.ceil(newWidth / ratio);
			if ((long) newWidth * newHeight > pixelBudget() || Stegano.carrierCount(newWidth * newHeight) < payload.length)
				throw new IllegalStateException("Container image too small");
			Bitmap scaled = Bitmap.createBitmap(newWidth, newHeight, Bitmap.Config.ARGB_8888);
			Canvas canvas = new Canvas(scaled);
			canvas.drawColor(android.graphics.Color.BLACK);
			android.graphics.Matrix matrix = new android.graphics.Matrix();
			matrix.setScale((float) newWidth / width, (float) newHeight / height);
			canvas.drawBitmap(container, matrix, new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
			container = scaled;
			width = newWidth;
			height = newHeight;
		} else if (Stegano.carrierCount(width * height) < payload.length) {
			throw new IllegalStateException("Container image too small");
		}

		Bitmap bitmap = container == original
				? container.copy(Bitmap.Config.ARGB_8888, true) : container;
		int[] pixels = new int[width * height];
		bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
		for (int i = 0; i < pixels.length; i++)
			pixels[i] |= 0xFF000000;	// force alpha 255 like the original client
		Stegano.hide(pixels, payload);
		bitmap.setPixels(pixels, 0, width, 0, 0, width, height);
		return bitmap;
	}

	public static File writePng(Bitmap bitmap, File file) throws Exception {
		try (FileOutputStream output = new FileOutputStream(file)) {
			if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
				throw new java.io.IOException("PNG compress failed");
		}
		return file;
	}

	public static Bitmap decodeExact(File file) throws Exception {
		BitmapFactory.Options options = new BitmapFactory.Options();
		options.inJustDecodeBounds = true;
		try (java.io.InputStream input = com.mishiranu.dashchan.content.security.VaultStreams.read(file)) {
			BitmapFactory.decodeStream(input, null, options);
		}
		if (options.outWidth <= 0 || options.outHeight <= 0
				|| (long) options.outWidth * options.outHeight > pixelBudget()) {
			throw new java.io.IOException("Image cannot be decoded within the pixel limit");
		}
		options.inJustDecodeBounds = false;
		options.inPreferredConfig = Bitmap.Config.ARGB_8888;
		options.inPreferredColorSpace = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB);
		Bitmap bitmap;
		try (java.io.InputStream input = com.mishiranu.dashchan.content.security.VaultStreams.read(file)) {
			bitmap = BitmapFactory.decodeStream(input, null, options);
		}
		if (bitmap == null)
			throw new IllegalStateException("Cannot decode image");
		if ((long) bitmap.getWidth() * bitmap.getHeight() > pixelBudget()) {
			bitmap.recycle();
			throw new java.io.IOException("Image cannot be decoded within the pixel limit");
		}
		return bitmap;
	}

	/**
	 * Reads a hidden post from the bitmap trying: private keys (ECDH) first when a 97-byte header
	 * is present, then the supplied passwords with the empty password always last.
	 * Returns null when this is not a hidden post.
	 */
	public static HiddenThread.Post extract(Bitmap source, List<Attempt> passwords, List<KeyPair> keys)
			throws Exception {
		int width = source.getWidth();
		int height = source.getHeight();
		if ((long) width * height > pixelBudget())
			return null;
		Bitmap bitmap = source.getConfig() == Bitmap.Config.ARGB_8888 && !source.isRecycled()
				? source : source.copy(Bitmap.Config.ARGB_8888, false);
		int[] pixels = new int[width * height];
		bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
		return extractFromPixels(pixels, passwords, keys);
	}

	/** Pure-pixel entry point, shared with the desktop cross-check harness. */
	public static HiddenThread.Post extractFromPixels(int[] pixels, List<Attempt> passwords,
			List<KeyPair> keys) throws Exception {
		if ((long) pixels.length > pixelBudget())
			return null;
		if (Stegano.carrierCount(pixels.length) < HtCrypto.IV_SIZE + HtCrypto.BLOCK_SIZE)
			return null;

		byte[] header32;
		byte[] header97 = null;
		if (Stegano.carrierCount(pixels.length) <
				HtCrypto.PUBLIC_KEY_SIZE + HtCrypto.IV_SIZE + HtCrypto.BLOCK_SIZE) {
			header32 = Stegano.extract(pixels, HtCrypto.IV_SIZE + HtCrypto.BLOCK_SIZE);
		} else {
			header97 = Stegano.extract(pixels,
					HtCrypto.PUBLIC_KEY_SIZE + HtCrypto.IV_SIZE + HtCrypto.BLOCK_SIZE);
			header32 = java.util.Arrays.copyOfRange(header97, 0, HtCrypto.IV_SIZE + HtCrypto.BLOCK_SIZE);
		}

		// Public / password layer at offset 0: user passwords in order, empty password last.
		List<Attempt> attempts = passwords != null ? passwords : java.util.Collections.emptyList();
		for (Attempt attempt : attempts) {
			if (attempt.password.isEmpty())
				continue;
			HiddenThread.Post post = decryptFull(pixels, header32, 0, attempt.password);
			if (post != null) {
				post.passwordUsed = attempt.label != null ? attempt.label : attempt.password;
				return post;
			}
		}
		HiddenThread.Post publicPost = decryptFull(pixels, header32, 0, "");
		if (publicPost != null)
			return publicPost;

		// Private layer: the 65-byte ephemeral public key precedes the IV; derive with each key.
		if (header97 != null && keys != null) {
			String ephemeralPublic = Base58.encode(java.util.Arrays.copyOfRange(header97, 0,
					HtCrypto.PUBLIC_KEY_SIZE));
			byte[] shiftedHeader = java.util.Arrays.copyOfRange(header97, HtCrypto.PUBLIC_KEY_SIZE,
					header97.length);
			for (KeyPair key : keys) {
				String secret;
				try {
					secret = HtCrypto.deriveSecretKey(key.privateKeyD, ephemeralPublic);
				} catch (Exception e) {
					continue;
				}
				HiddenThread.Post post = decryptFull(pixels, shiftedHeader,
						HtCrypto.PUBLIC_KEY_SIZE, secret);
				if (post != null) {
					post.isPrivate = true;
					post.passwordUsed = null;
					return post;
				}
			}
		}
		return null;
	}

	private static HiddenThread.Post decryptFull(int[] pixels, byte[] headerCandidate, int dataOffset,
			String password) throws Exception {
		HiddenThread.Header header = firstBlockHeader(password, headerCandidate, 0);
		if (header == null)
			return null;
		long hiddenDataLength = HtCrypto.IV_SIZE + header.blocksCount * HtCrypto.BLOCK_SIZE;
		long needed = dataOffset + hiddenDataLength;
		if (needed > MAX_PAYLOAD_BYTES || needed > Stegano.carrierCount(pixels.length))
			return null;
		byte[] payload = Stegano.extract(pixels, (int) needed);
		HiddenThread.Post post = HiddenThread.decryptPayload(payload, dataOffset, password);
		return post;
	}

	private static HiddenThread.Header firstBlockHeader(String password, byte[] headerCandidate, int offset) {
		byte[] block = HtCrypto.decryptFirstBlockCheckMagic(password, headerCandidate, offset);
		if (block == null)
			return null;
		HiddenThread.Header header = HiddenThread.parseHeader(block);
		if (!"ht".equals(header.magic) || header.blocksCount < 1 || header.blocksCount > 0xFFFFF)
			return null;
		return header;
	}

	/** Quick container-plausibility probe used to enable the UI action without full decoding. */
	public static boolean looksPlausible(String url) {
		return url != null && url.toLowerCase(java.util.Locale.ROOT).endsWith(".png");
	}
}
