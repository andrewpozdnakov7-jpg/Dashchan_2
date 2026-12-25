// Ported from ezzzzzzzzh/saechka 0.1.17, based on anon25519/HiddenThread. See docs/HIDDEN_THREAD_LICENSES.md.
package com.mishiranu.dashchan.util.ht;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Bitcoin-alphabet base58 without checksum, matching HiddenThread Utils.arrayToBase58 /
 * base58ToArray (leading zero bytes encode to '1'; decoding is a big-endian magnitude).
 */
public final class Base58 {
	private static final char[] ALPHABET =
			"123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz".toCharArray();
	private static final int[] INDEXES = new int[128];

	static {
		java.util.Arrays.fill(INDEXES, -1);
		for (int i = 0; i < ALPHABET.length; i++)
			INDEXES[ALPHABET[i]] = i;
	}

	private Base58() {}

	public static String encode(byte[] data) {
		int zeros = 0;
		while (zeros < data.length && data[zeros] == 0)
			zeros++;
		BigInteger value = new BigInteger(1, data);
		StringBuilder builder = new StringBuilder();
		BigInteger base = BigInteger.valueOf(58);
		while (value.signum() > 0) {
			BigInteger[] divRem = value.divideAndRemainder(base);
			builder.append(ALPHABET[divRem[1].intValue()]);
			value = divRem[0];
		}
		for (int i = 0; i < zeros; i++)
			builder.append('1');
		return builder.reverse().toString();
	}

	/** Decodes to a big-endian magnitude; the caller pads to the expected length. Null on bad char. */
	public static byte[] decode(CharSequence string) {
		int zeros = 0;
		while (zeros < string.length() && string.charAt(zeros) == '1')
			zeros++;
		BigInteger value = BigInteger.ZERO;
		BigInteger base = BigInteger.valueOf(58);
		for (int i = zeros; i < string.length(); i++) {
			char c = string.charAt(i);
			int digit = c < 128 ? INDEXES[c] : -1;
			if (digit < 0)
				return null;
			value = value.multiply(base).add(BigInteger.valueOf(digit));
		}
		if (value.signum() == 0)
			return new byte[zeros];
		byte[] magnitude = value.toByteArray();
		int offset = magnitude.length > 1 && magnitude[0] == 0 ? 1 : 0;
		byte[] result = new byte[zeros + magnitude.length - offset];
		System.arraycopy(magnitude, offset, result, zeros, magnitude.length - offset);
		return result;
	}

	/** Decodes and left-pads with zero bytes to the expected length, or null when invalid/longer. */
	public static byte[] decodeFixed(CharSequence string, int length) {
		if (string == null)
			return null;
		byte[] decoded = decode(string);
		if (decoded == null || decoded.length > length)
			return null;
		if (decoded.length == length)
			return decoded;
		byte[] result = new byte[length];
		System.arraycopy(decoded, 0, result, length - decoded.length, decoded.length);
		return result;
	}

	public static String sha256Base58(String message) {
		try {
			return encode(MessageDigest.getInstance("SHA-256")
					.digest(message.getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException e) {
			throw new RuntimeException(e);
		}
	}
}
