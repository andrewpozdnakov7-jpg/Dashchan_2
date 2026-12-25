// Ported from ezzzzzzzzh/saechka 0.1.17, based on anon25519/HiddenThread. See docs/HIDDEN_THREAD_LICENSES.md.
package com.mishiranu.dashchan.util.ht;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.InvalidKeySpecException;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.SecretKey;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Crypto layer compatible with HiddenThread crypto.js: PBKDF2-HMAC-SHA256 (1000 iterations,
 * salt = IV) with AES-256-CBC (PKCS#7 handled manually via NoPadding), ECDSA P-256/SHA-256 with
 * raw r||s signatures, ECDH P-256 where the shared secret is the X coordinate turned into a
 * base58 "password".
 */
public final class HtCrypto {
	public static final int BLOCK_SIZE = 16;
	public static final int IV_SIZE = 16;
	public static final int PUBLIC_KEY_SIZE = 65;
	public static final int SIGNATURE_SIZE = 64;

	private static final SecureRandom RANDOM = new SecureRandom();
	private static ECParameterSpec curveSpec;

	private HtCrypto() {}

	private static synchronized ECParameterSpec getCurveSpec() throws Exception {
		if (curveSpec == null) {
			AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
			parameters.init(new ECGenParameterSpec("secp256r1"));
			curveSpec = parameters.getParameterSpec(ECParameterSpec.class);
		}
		return curveSpec;
	}

	public static byte[] randomBytes(int length) {
		byte[] bytes = new byte[length];
		RANDOM.nextBytes(bytes);
		return bytes;
	}

	// ── PBKDF2 + AES-CBC ──

	private static SecretKey deriveKey(String password, byte[] salt) throws Exception {
		return new SecretKeySpec(pbkdf2(password, salt, 1000, 256), "AES");
	}

	/**
	 * PBKDF2-HMAC-SHA256 computed directly on javax.crypto.Mac. The platform SecretKeyFactory on
	 * Android rejects an empty password ("password empty"), while WebCrypto derives a key from an
	 * empty password without objection, so a passwordless public post could never be built on
	 * device. The password is hashed as its UTF-8 bytes, matching TextEncoder, which keeps the
	 * derivation byte-identical to the web implementation for both empty and non-ASCII passwords.
	 */
	static byte[] pbkdf2(String password, byte[] salt, int iterations, int keyBits) throws Exception {
		byte[] key = password != null ? password.getBytes(StandardCharsets.UTF_8) : new byte[0];
		int hashLength = 32;
		int blocks = (keyBits + hashLength * 8 - 1) / (hashLength * 8);
		byte[] out = new byte[blocks * hashLength];
		byte[] input = new byte[salt.length + 4];
		System.arraycopy(salt, 0, input, 0, salt.length);
		byte[] u = new byte[hashLength];
		byte[] t = new byte[hashLength];
		for (int block = 1; block <= blocks; block++) {
			input[salt.length] = (byte) (block >>> 24);
			input[salt.length + 1] = (byte) (block >>> 16);
			input[salt.length + 2] = (byte) (block >>> 8);
			input[salt.length + 3] = (byte) block;
			System.arraycopy(hmacSha256(key, input, 0, input.length), 0, u, 0, hashLength);
			System.arraycopy(u, 0, t, 0, hashLength);
			for (int i = 1; i < iterations; i++) {
				System.arraycopy(hmacSha256(key, u, 0, u.length), 0, u, 0, hashLength);
				for (int j = 0; j < hashLength; j++)
					t[j] ^= u[j];
			}
			System.arraycopy(t, 0, out, (block - 1) * hashLength, hashLength);
		}
		return out.length == keyBits / 8 ? out : java.util.Arrays.copyOf(out, keyBits / 8);
	}

	/**
	 * RFC 2104 HMAC-SHA256 over MessageDigest: java.security rejects empty SecretKeySpec keys on
	 * Android (BC "password empty" path) and on JDK 21 ("Empty key"), yet WebCrypto derives keys
	 * from empty passwords fine. Hand-rolled HMAC keeps the derivation provider-independent.
	 */
	static byte[] hmacSha256(byte[] key, byte[] data, int offset, int length) throws Exception {
		MessageDigest digest = MessageDigest.getInstance("SHA-256");
		byte[] block = new byte[64];
		if (key.length > 64) {
			key = digest.digest(key);
			digest.reset();
		}
		System.arraycopy(key, 0, block, 0, key.length);
		byte[] ipad = new byte[64];
		byte[] opad = new byte[64];
		for (int i = 0; i < 64; i++) {
			ipad[i] = (byte) (block[i] ^ 0x36);
			opad[i] = (byte) (block[i] ^ 0x5c);
		}
		digest.update(ipad);
		digest.update(data, offset, length);
		byte[] inner = digest.digest();
		digest.update(opad);
		digest.update(inner);
		return digest.digest();
	}

	/** Returns IV(16) || AES-256-CBC(PKCS#7 padded data), key derived with salt = IV. */
	public static byte[] encrypt(String password, byte[] data) throws Exception {
		byte[] iv = randomBytes(IV_SIZE);
		Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
		cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, iv), new IvParameterSpec(iv));
		byte[] padded = padPkcs7(data);
		byte[] encrypted = cipher.doFinal(padded);
		byte[] result = new byte[iv.length + encrypted.length];
		System.arraycopy(iv, 0, result, 0, iv.length);
		System.arraycopy(encrypted, 0, result, iv.length, encrypted.length);
		return result;
	}

	/** Decrypts IV(16) || ciphertext; noPadding, caller strips PKCS#7 with {@link #unpadPkcs7}. */
	public static byte[] decrypt(String password, byte[] data, int offset, int length) throws Exception {
		byte[] iv = new byte[IV_SIZE];
		System.arraycopy(data, offset, iv, 0, IV_SIZE);
		Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
		cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, iv), new IvParameterSpec(iv));
		return cipher.doFinal(data, offset + IV_SIZE, length - IV_SIZE);
	}

	/**
	 * Emulates the WebCrypto first-block check: decrypts one block with NoPadding and validates
	 * that the "PKCS#7" removal leaves the 15 header bytes starting with the 'ht' magic.
	 * Returns the 16-byte plaintext block or null when the password does not fit.
	 */
	public static byte[] decryptFirstBlockCheckMagic(String password, byte[] data, int offset) {
		try {
			byte[] block = decrypt(password, data, offset, IV_SIZE + BLOCK_SIZE);
			int pad = block[BLOCK_SIZE - 1] & 0xFF;
			// WebCrypto strips PKCS#7: only a block whose last byte decodes as 1..16 padding of
			// matching trailing bytes yields 15 bytes; magic must survive at [0..1].
			// WebCrypto strips PKCS#7 and throws on a malformed pattern; mirror that so wrong
			// passwords fail here exactly where the original client fails.
			if (pad < 1 || pad > BLOCK_SIZE)
				return null;
			for (int i = 0; i < pad; i++)
				if ((block[BLOCK_SIZE - 1 - i] & 0xFF) != pad)
					return null;
			if (block[0] != 'h' || block[1] != 't')
				return null;
			return block;
		} catch (Exception e) {
			return null;
		}
	}

	public static byte[] unpadPkcs7(byte[] data) {
		if (data.length == 0 || data.length % BLOCK_SIZE != 0)
			return data;
		int pad = data[data.length - 1] & 0xFF;
		if (pad < 1 || pad > 16 || pad > data.length)
			return data;
		for (int i = 0; i < pad; i++)
			if ((data[data.length - 1 - i] & 0xFF) != pad)
				return data;
		byte[] result = new byte[data.length - pad];
		System.arraycopy(data, 0, result, 0, result.length);
		return result;
	}

	private static byte[] padPkcs7(byte[] data) {
		int pad = BLOCK_SIZE - data.length % BLOCK_SIZE;
		byte[] result = new byte[data.length + pad];
		System.arraycopy(data, 0, result, 0, data.length);
		java.util.Arrays.fill(result, data.length, result.length, (byte) pad);
		return result;
	}

	// ── EC keys ──

	public static ECPrivateKey importPrivateKey(byte[] d) throws Exception {
		return (ECPrivateKey) KeyFactory.getInstance("EC")
				.generatePrivate(new ECPrivateKeySpec(new BigInteger(1, d), getCurveSpec()));
	}

	public static ECPublicKey importPublicKey(byte[] uncompressed) throws Exception {
		if (uncompressed == null || uncompressed.length != PUBLIC_KEY_SIZE || uncompressed[0] != 0x04)
			return null;
		byte[] x = new byte[32];
		byte[] y = new byte[32];
		System.arraycopy(uncompressed, 1, x, 0, 32);
		System.arraycopy(uncompressed, 33, y, 0, 32);
		return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(
				new ECPublicKeySpec(new ECPoint(new BigInteger(1, x), new BigInteger(1, y)),
						getCurveSpec()));
	}

	public static byte[] exportPublicKey(ECPublicKey key) {
		byte[] x = toFixed32(key.getW().getAffineX());
		byte[] y = toFixed32(key.getW().getAffineY());
		byte[] result = new byte[PUBLIC_KEY_SIZE];
		result[0] = 0x04;
		System.arraycopy(x, 0, result, 1, 32);
		System.arraycopy(y, 0, result, 33, 32);
		return result;
	}

	/**
	 * Derives the uncompressed public point from the private scalar: X comes from a provider
	 * ECDH against the generator (shared secret of d·G is the public X), Y is recovered from
	 * the curve equation (p ≡ 3 mod 4, so a single modPow), parity resolved by an ECDSA
	 * self-check. No hand-rolled point arithmetic.
	 */
	public static byte[] publicKeyFromPrivateKey(byte[] d) throws Exception {
		byte[] generator = new byte[PUBLIC_KEY_SIZE];
		generator[0] = 0x04;
		System.arraycopy(toFixed32(new BigInteger("6B17D1F2E12C4247F8BCE6E563A440F277037D812DEB33A0F4A13945D898C296", 16)), 0, generator, 1, 32);
		System.arraycopy(toFixed32(new BigInteger("4FE342E2FE1A7F9B8EE7EB4A7C0F9E162BCE33576B315ECECBB6406837BF51F5", 16)), 0, generator, 33, 32);
		byte[] x = sharedSecretX(d, generator);

		BigInteger p = new BigInteger("FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF", 16);
		BigInteger b = new BigInteger("5AC635D8AA3A93E7B3EBBD55769886BC651D06B0CC53B0F63BCE3C3E27D2604B", 16);
		BigInteger xi = new BigInteger(1, x);
		BigInteger rhs = xi.modPow(BigInteger.valueOf(3), p).subtract(xi.multiply(BigInteger.valueOf(3))).add(b).mod(p);
		BigInteger y = rhs.modPow(p.add(BigInteger.ONE).shiftRight(2), p);
		if (!y.modPow(BigInteger.valueOf(2), p).equals(rhs))
			throw new IllegalStateException("Private scalar produced an off-curve point");

		byte[] probe = new byte[] { 'h', 't', 'p', 'r', 'o', 'b', 'e' };
		byte[] signature = sign(d, probe);
		BigInteger negative = p.subtract(y);
		for (BigInteger candidate : new BigInteger[] { y, negative }) {
			if (candidate.signum() < 0)
				continue;
			byte[] candidateKey = new byte[PUBLIC_KEY_SIZE];
			candidateKey[0] = 0x04;
			System.arraycopy(x, 0, candidateKey, 1, 32);
			System.arraycopy(toFixed32(candidate), 0, candidateKey, 33, 32);
			if (verify(candidateKey, signature, probe))
				return candidateKey;
		}
		throw new IllegalStateException("Cannot resolve public key parity");
	}

	public static KeyPair generateKeyPair() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
		generator.initialize(new ECGenParameterSpec("secp256r1"));
		return generator.generateKeyPair();
	}

	// ── ECDSA (raw r||s) ──

	public static byte[] sign(byte[] privateKeyD, byte[] data) throws Exception {
		Signature signature = Signature.getInstance("SHA256withECDSA");
		signature.initSign(importPrivateKey(privateKeyD));
		signature.update(data);
		return derToRaw(signature.sign());
	}

	public static boolean verify(byte[] publicKey, byte[] rawSignature, byte[] data) {
		try {
			ECPublicKey key = importPublicKey(publicKey);
			if (key == null || rawSignature.length != SIGNATURE_SIZE)
				return false;
			Signature signature = Signature.getInstance("SHA256withECDSA");
			signature.initVerify(key);
			signature.update(data);
			return signature.verify(rawToDer(rawSignature));
		} catch (Exception e) {
			return false;
		}
	}

	// ── ECDH ──

	/** Shared secret password: base58 of the 32-byte X coordinate, per HiddenThread deriveSecretKey. */
	public static String deriveSecretKey(byte[] privateKeyD, String otherPublicKeyBase58) throws Exception {
		byte[] publicKeyBytes = Base58.decodeFixed(otherPublicKeyBase58, PUBLIC_KEY_SIZE);
		byte[] secret = sharedSecretX(privateKeyD, publicKeyBytes);
		if (secret == null)
			throw new IllegalArgumentException("Invalid public key");
		return Base58.encode(secret);
	}

	/**
	 * ECDH shared secret = X coordinate of the multiplied point, 32 bytes big-endian, no KDF —
	 * the exact WebCrypto deriveBits value. Explicit math keeps behaviour provider-independent.
	 */
	public static byte[] sharedSecretX(byte[] privateKeyD, byte[] uncompressedPublic) throws Exception {
		ECPublicKey publicKey = importPublicKey(uncompressedPublic);
		if (publicKey == null)
			return null;
		// Provider ECDH returns the raw shared X coordinate (field-size big-endian on every
		// Android/Conscrypt provider; normalize defensively anyway).
		KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
		agreement.init(importPrivateKey(privateKeyD));
		agreement.doPhase(publicKey, true);
		byte[] secret = agreement.generateSecret();
		return secret.length == 32 ? secret : toFixed32(new BigInteger(1, secret));
	}

	// ── Helpers ──

	public static byte[] sha256(byte[] data) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(data);
		} catch (NoSuchAlgorithmException e) {
			throw new RuntimeException(e);
		}
	}

	static byte[] toFixed32(BigInteger value) {
		byte[] bytes = value.toByteArray();
		if (bytes.length == 32)
			return bytes;
		byte[] result = new byte[32];
		if (bytes.length > 32)
			System.arraycopy(bytes, bytes.length - 32, result, 0, 32);
		else
			System.arraycopy(bytes, 0, result, 32 - bytes.length, bytes.length);
		return result;
	}

	static byte[] derToRaw(byte[] der) {
		// SEQUENCE { INTEGER r, INTEGER s } → fixed 32+32 big-endian.
		int offset = 2;
		if ((der[1] & 0xFF) > 0x7F)
			offset = 3;
		int rLen = der[offset + 1] & 0xFF;
		byte[] r = new BigInteger(java.util.Arrays.copyOfRange(der, offset + 2, offset + 2 + rLen)).toByteArray();
		int sOffset = offset + 2 + rLen;
		int sLen = der[sOffset + 1] & 0xFF;
		byte[] s = new BigInteger(java.util.Arrays.copyOfRange(der, sOffset + 2, sOffset + 2 + sLen)).toByteArray();
		byte[] result = new byte[SIGNATURE_SIZE];
		copyRightAligned(r, result, 0);
		copyRightAligned(s, result, 32);
		return result;
	}

	static byte[] rawToDer(byte[] raw) {
		byte[] r = encodeInteger(java.util.Arrays.copyOfRange(raw, 0, 32));
		byte[] s = encodeInteger(java.util.Arrays.copyOfRange(raw, 32, 64));
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.write(0x30);
		out.write(r.length + s.length);
		out.write(r, 0, r.length);
		out.write(s, 0, s.length);
		return out.toByteArray();
	}

	private static byte[] encodeInteger(byte[] value) {
		int start = 0;
		while (start < value.length - 1 && value[start] == 0)
			start++;
		boolean pad = (value[start] & 0x80) != 0;
		int length = value.length - start + (pad ? 1 : 0);
		byte[] result = new byte[2 + length];
		result[0] = 0x02;
		result[1] = (byte) length;
		if (pad)
			result[2] = 0;
		System.arraycopy(value, start, result, pad ? 3 : 2, value.length - start);
		return result;
	}

	private static void copyRightAligned(byte[] source, byte[] target, int targetOffset) {
		int start = 0;
		while (start < source.length - 1 && source[start] == 0)
			start++;
		int length = Math.min(32, source.length - start);
		System.arraycopy(source, source.length - length, target, targetOffset + 32 - length, length);
	}
}
