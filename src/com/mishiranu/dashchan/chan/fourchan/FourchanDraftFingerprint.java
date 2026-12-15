package com.mishiranu.dashchan.chan.fourchan;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Locale;

/**
 * Content fingerprint of a posting draft. The web posting dialog echoes the fingerprint of
 * the snapshot it sent; only a draft whose current content still matches it may be removed
 * after a confirmed post, so a newer revision or another operation keeps its draft.
 */
public final class FourchanDraftFingerprint {
	private FourchanDraftFingerprint() {}

	public static String compute(List<String> fields) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			if (fields != null) {
				for (String field : fields) {
					byte[] bytes = (field != null ? field : "").getBytes(StandardCharsets.UTF_8);
					digest.update((bytes.length + ":").getBytes(StandardCharsets.US_ASCII));
					digest.update(bytes);
				}
			}
			byte[] result = digest.digest();
			StringBuilder builder = new StringBuilder(result.length * 2);
			for (byte value : result) {
				builder.append(String.format(Locale.ROOT, "%02x", value & 0xff));
			}
			return builder.toString();
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
