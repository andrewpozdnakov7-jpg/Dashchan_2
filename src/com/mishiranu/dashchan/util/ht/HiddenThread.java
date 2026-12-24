// Ported from ezzzzzzzzh/saechka 0.1.17, based on anon25519/HiddenThread. See docs/HIDDEN_THREAD_LICENSES.md.
package com.mishiranu.dashchan.util.ht;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * HiddenThread 0.5.11 post format: ZIP body ("_post.txt" + attachments) wrapped into a 16-byte
 * header, optionally signed (type 1) and AES-256-CBC encrypted, then embedded into PNG pixels.
 */
public final class HiddenThread {
	public static final int NORMAL_POST_TYPE = 0;
	public static final int SIGNED_POST_TYPE = 1;

	public static final class Header {
		public final String magic;
		public final int version;
		public final long blocksCount;
		public final long timestamp;
		public final int type;

		Header(String magic, int version, long blocksCount, long timestamp, int type) {
			this.magic = magic;
			this.version = version;
			this.blocksCount = blocksCount;
			this.timestamp = timestamp;
			this.type = type;
		}
	}

	public static final class Post {
		public String message = "";
		public final Map<String, byte[]> files = new LinkedHashMap<>();
		public long timestamp;
		public boolean signed;
		public String publicKey;	// base58, when signed
		public boolean verified;
		public boolean isPrivate;	// decrypted with an ECDH secret
		public String passwordUsed;	// non-null when a non-empty password applied
	}

	private HiddenThread() {}

	// ── Building ──

	public static byte[] buildPayload(String message, Map<String, byte[]> files, String password,
			byte[] privateKeyD, String otherPublicKeyBase58) throws Exception {
		return buildPayload(message, files, password, privateKeyD, otherPublicKeyBase58, null);
	}

	/** {@code timestampSeconds} overrides the creation time for reproducible fixtures; null = now. */
	public static byte[] buildPayload(String message, Map<String, byte[]> files, String password,
			byte[] privateKeyD, String otherPublicKeyBase58, Long timestampSeconds) throws Exception {
		byte[] archive = packArchive(message, files);
		byte[] postData;
		if (privateKeyD != null) {
			int totalLength = HtCrypto.PUBLIC_KEY_SIZE + HtCrypto.SIGNATURE_SIZE + archive.length;
			byte[] header = createHeader(SIGNED_POST_TYPE, totalLength, timestampSeconds);
			byte[] publicKeyBytes = HtCrypto.publicKeyFromPrivateKey(privateKeyD);
			postData = new byte[HtCrypto.BLOCK_SIZE + totalLength];
			System.arraycopy(header, 0, postData, 0, HtCrypto.BLOCK_SIZE);
			System.arraycopy(publicKeyBytes, 0, postData, HtCrypto.BLOCK_SIZE,
					HtCrypto.PUBLIC_KEY_SIZE);
			// Signature field stays zero-filled while signing, then gets patched in.
			System.arraycopy(archive, 0, postData,
					HtCrypto.BLOCK_SIZE + HtCrypto.PUBLIC_KEY_SIZE + HtCrypto.SIGNATURE_SIZE,
					archive.length);
			byte[] signature = HtCrypto.sign(privateKeyD, postData);
			System.arraycopy(signature, 0, postData,
					HtCrypto.BLOCK_SIZE + HtCrypto.PUBLIC_KEY_SIZE, HtCrypto.SIGNATURE_SIZE);
		} else {
			byte[] header = createHeader(NORMAL_POST_TYPE, archive.length, timestampSeconds);
			postData = new byte[header.length + archive.length];
			System.arraycopy(header, 0, postData, 0, header.length);
			System.arraycopy(archive, 0, postData, header.length, archive.length);
		}

		byte[] encrypted;
		byte[] result;
		if (otherPublicKeyBase58 != null && !otherPublicKeyBase58.isEmpty()) {
			java.security.KeyPair pair = HtCrypto.generateKeyPair();
			String secret = deriveSecretWithEphemeral((java.security.interfaces.ECPrivateKey)
					pair.getPrivate(), otherPublicKeyBase58);
			encrypted = HtCrypto.encrypt(secret, postData);
			byte[] ephemeralPublic = HtCrypto.exportPublicKey(
					(java.security.interfaces.ECPublicKey) pair.getPublic());
			result = new byte[ephemeralPublic.length + encrypted.length];
			System.arraycopy(ephemeralPublic, 0, result, 0, ephemeralPublic.length);
			System.arraycopy(encrypted, 0, result, ephemeralPublic.length, encrypted.length);
		} else {
			result = HtCrypto.encrypt(password != null ? password : "", postData);
		}
		return result;
	}

	private static String deriveSecretWithEphemeral(java.security.interfaces.ECPrivateKey privateKey,
			String otherPublicKeyBase58) throws Exception {
		byte[] secret = HtCrypto.sharedSecretX(HtCrypto.toFixed32(privateKey.getS()),
				Base58.decodeFixed(otherPublicKeyBase58, HtCrypto.PUBLIC_KEY_SIZE));
		if (secret == null)
			throw new IllegalArgumentException("Invalid recipient public key");
		return Base58.encode(secret);
	}

	static byte[] createHeader(int type, int totalLength) {
		return createHeader(type, totalLength, null);
	}

	static byte[] createHeader(int type, int totalLength, Long timestampSeconds) {
		byte[] header = new byte[HtCrypto.BLOCK_SIZE];
		header[0] = 'h';
		header[1] = 't';
		header[2] = 0x01;	// version LE16 = 1
		long blocksCount = (HtCrypto.BLOCK_SIZE + totalLength + 1 + 15) / 16;
		header[4] = (byte) (blocksCount & 0xFF);
		header[5] = (byte) ((blocksCount >> 8) & 0xFF);
		header[6] = (byte) ((blocksCount >> 16) & 0xFF);
		header[7] = (byte) ((blocksCount >> 24) & 0xFF);
		long time = timestampSeconds != null ? timestampSeconds : (System.currentTimeMillis() + 999) / 1000;
		header[8] = (byte) (time & 0xFF);
		header[9] = (byte) ((time >> 8) & 0xFF);
		header[10] = (byte) ((time >> 16) & 0xFF);
		header[11] = (byte) ((time >> 24) & 0xFF);
		header[12] = (byte) type;
		header[15] = 0x01;	// PKCS#7 padding trick of the original client
		return header;
	}

	static byte[] packArchive(String message, Map<String, byte[]> files) throws IOException {
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
			zip.setLevel(6);
			zip.putNextEntry(new ZipEntry("_post.txt"));
			zip.write(message.getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
			if (files != null) {
				for (Map.Entry<String, byte[]> entry : files.entrySet()) {
					zip.putNextEntry(new ZipEntry(entry.getKey()));
					zip.write(entry.getValue());
					zip.closeEntry();
				}
			}
		}
		return output.toByteArray();
	}

	// ── Reading ──

	public static Header parseHeader(byte[] block) {
		String magic = new String(block, 0, 2, StandardCharsets.US_ASCII);
		int version = (block[2] & 0xFF) | ((block[3] & 0xFF) << 8);
		long blocksCount = (block[4] & 0xFFL) | ((block[5] & 0xFFL) << 8) |
				((block[6] & 0xFFL) << 16) | ((block[7] & 0xFFL) << 24);
		long timestamp = (block[8] & 0xFFL) | ((block[9] & 0xFFL) << 8) |
				((block[10] & 0xFFL) << 16) | ((block[11] & 0xFFL) << 24);
		int type = block[12] & 0xFF;
		return new Header(magic, version, blocksCount, timestamp, type);
	}

	/**
	 * Tries to decrypt an extracted payload with the given password.
	 * Returns null when this is not a hidden post for that password.
	 */
	public static Post decryptPayload(byte[] payload, int dataOffset, String password) {
		try {
			byte[] firstBlock = HtCrypto.decryptFirstBlockCheckMagic(password, payload, dataOffset);
			if (firstBlock == null)
				return null;
			Header header = parseHeader(firstBlock);
			long blocksCount = header.blocksCount;
			if (blocksCount < 1 || blocksCount > 0xFFFFF)
				return null;
			long hiddenDataLength = HtCrypto.IV_SIZE + blocksCount * HtCrypto.BLOCK_SIZE;
			if (dataOffset + hiddenDataLength > payload.length)
				return null;
			byte[] decrypted = HtCrypto.decrypt(password, payload, dataOffset, (int) hiddenDataLength);
			decrypted = HtCrypto.unpadPkcs7(decrypted);
			return parsePostData(header, decrypted, password);
		} catch (Exception e) {
			return null;
		}
	}

	private static Post parsePostData(Header header, byte[] decrypted, String password) {
		try {
			Post post = new Post();
			post.timestamp = header.timestamp;
			post.passwordUsed = password != null && !password.isEmpty() ? password : null;
			int zipOffset;
			if (header.type == SIGNED_POST_TYPE) {
				if (decrypted.length < HtCrypto.BLOCK_SIZE + HtCrypto.PUBLIC_KEY_SIZE +
						HtCrypto.SIGNATURE_SIZE)
					return null;
				byte[] publicKeyBytes = new byte[HtCrypto.PUBLIC_KEY_SIZE];
				System.arraycopy(decrypted, HtCrypto.BLOCK_SIZE, publicKeyBytes, 0,
						HtCrypto.PUBLIC_KEY_SIZE);
				byte[] signature = new byte[HtCrypto.SIGNATURE_SIZE];
				System.arraycopy(decrypted, HtCrypto.BLOCK_SIZE + HtCrypto.PUBLIC_KEY_SIZE,
						signature, 0, HtCrypto.SIGNATURE_SIZE);
				// The signed buffer has the signature field zeroed out.
				java.util.Arrays.fill(decrypted, HtCrypto.BLOCK_SIZE + HtCrypto.PUBLIC_KEY_SIZE,
						HtCrypto.BLOCK_SIZE + HtCrypto.PUBLIC_KEY_SIZE + HtCrypto.SIGNATURE_SIZE,
						(byte) 0);
				post.signed = true;
				post.publicKey = Base58.encode(publicKeyBytes);
				post.verified = HtCrypto.verify(publicKeyBytes, signature, decrypted);
				zipOffset = HtCrypto.BLOCK_SIZE + HtCrypto.PUBLIC_KEY_SIZE + HtCrypto.SIGNATURE_SIZE;
			} else {
				zipOffset = HtCrypto.BLOCK_SIZE;
			}
			return readArchive(decrypted, zipOffset, post) ? post : null;
		} catch (Exception e) {
			return null;
		}
	}

	private static boolean readArchive(byte[] data, int offset, Post post) throws IOException {
		boolean found = false;
		int maxBytes = 4 * 1024 * 1024;
		int entries = 0;
		try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data, offset,
				data.length - offset), StandardCharsets.UTF_8)) {
			ZipEntry entry;
			byte[] buffer = new byte[8192];
			while ((entry = zip.getNextEntry()) != null) {
				if (++entries > 128) throw new IOException("Too many HiddenThread entries");
				ByteArrayOutputStream out = entry.isDirectory() ? null : new ByteArrayOutputStream();
				int read;
				while ((read = zip.read(buffer)) > 0) {
					maxBytes -= read;
					if (maxBytes < 0) throw new IOException("HiddenThread content exceeds size limit");
					if (out != null) out.write(buffer, 0, read);
				}
				if (out == null) continue;
				String name = entry.getName();
				int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
				name = name.substring(slash + 1);
				if (name.isEmpty())
					continue;
				found = true;
				if ("_post.txt".equals(name))
					post.message = new String(out.toByteArray(), StandardCharsets.UTF_8);
				else
					post.files.put(name, out.toByteArray());
			}
		}
		return found;
	}

	/** Media type of an attachment by magic bytes, mirroring HiddenThread.getMimeType. */
	public static String getMimeType(byte[] data) {
		if (data == null || data.length < 12)
			return "";
		if (eq(data, 0, 0x89, 0x50, 0x4E, 0x47)) return "image/png";
		if (eq(data, 0, 0xFF, 0xD8, 0xFF)) return "image/jpeg";
		if (eq(data, 0, 0x52, 0x49, 0x46, 0x46) && eq(data, 8, 0x57, 0x45, 0x42, 0x50)) return "image/webp";
		if (eq(data, 0, 0x49, 0x44, 0x33)) return "audio/mpeg";
		if (eq(data, 0, 0x47, 0x49, 0x46)) return "image/gif";
		if (eq(data, 4, 0x66, 0x74, 0x79, 0x70)) return "video/mp4";
		if (eq(data, 0, 0x1A, 0x45, 0xDF, 0xA3)) return "video/webm";
		return "";
	}

	private static boolean eq(byte[] data, int offset, int... bytes) {
		for (int i = 0; i < bytes.length; i++)
			if ((data[offset + i] & 0xFF) != bytes[i])
				return false;
		return true;
	}
}
