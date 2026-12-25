package com.mishiranu.dashchan.content.security;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import com.google.crypto.tink.InsecureSecretKeyAccess;
import com.google.crypto.tink.KeysetHandle;
import com.google.crypto.tink.RegistryConfiguration;
import com.google.crypto.tink.StreamingAead;
import com.google.crypto.tink.TinkProtoKeysetFormat;
import com.google.crypto.tink.streamingaead.StreamingAeadConfig;
import com.google.crypto.tink.streamingaead.PredefinedStreamingAeadParameters;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;

/** One device wrapping key per protected profile. PIN and biometric slots are both
 * inside this boundary. Only the wrapped slots go into the atomic security record. */
final class VaultKeys {
	static final String FIELD = "vault_v1";
	private static final int NONCE = 12;
	static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }
	static byte[] decode(String s) { return Base64.decode(s, Base64.NO_WRAP); }
	static byte[] seal(SecretKey key, byte[] clear, byte[] aad) throws GeneralSecurityException {
		Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
		c.init(Cipher.ENCRYPT_MODE, key);
		c.updateAAD(aad);
		byte[] iv = c.getIV();
		if (iv.length != NONCE) throw new GeneralSecurityException("Unexpected GCM IV");
		byte[] encrypted = c.doFinal(clear);
		return ByteBuffer.allocate(iv.length + encrypted.length).put(iv).put(encrypted).array();
	}
	static byte[] open(SecretKey key, byte[] record, byte[] aad) throws GeneralSecurityException {
		if (record.length < NONCE + 16) throw new GeneralSecurityException("Incomplete envelope");
		// Read the per-record IV written by seal. Only the provider generates IVs for encryption.
		byte[] iv = new byte[NONCE];
		ByteBuffer.wrap(record).get(iv);
		Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
		c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
		c.updateAAD(aad);
		return c.doFinal(record, NONCE, record.length - NONCE);
	}
	private static KeyStore store() throws Exception {
		KeyStore store = KeyStore.getInstance("AndroidKeyStore");
		store.load(null);
		return store;
	}
	private static String alias(Context context, String id) throws Exception {
		if (!UUID.fromString(id).toString().equals(id)) throw new IOException("Invalid vault ID");
		return SecurityStore.pinAlias(context) + ".vault.v1." + id;
	}
	private static SecretKey device(Context context, String id, boolean create) throws Exception {
		String alias = alias(context, id);
		KeyStore store = store();
		if (create) {
			if (store.containsAlias(alias)) throw new IOException("Vault alias already exists");
			KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
			kg.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
					.setBlockModes(KeyProperties.BLOCK_MODE_GCM).setKeySize(256)
					.setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
			return kg.generateKey();
		}
		SecretKey existing = (SecretKey) store.getKey(alias, null);
		if (existing == null) throw new IOException("Missing profile key");
		return existing;
	}
	static void destroy(Context context, JSONObject record) throws Exception {
		String name = alias(context, record.getString("id"));
		KeyStore ks = store();
		if (ks.containsAlias(name)) ks.deleteEntry(name);
		if (ks.containsAlias(name)) throw new IOException("Profile key removal incomplete");
	}

	private static byte[] aad(String id, String slot) { return bytes("Slooop/v1/" + id + "/" + slot); }
	private static String wrap(String id, String slot, SecretKey device, byte[] secret, byte[] data) throws Exception {
		byte[] inner = seal(new SecretKeySpec(secret, "AES"), data, aad(id, slot));
		return SecurityStore.encode(seal(device, inner, aad(id, "device/" + slot)));
	}
	private static byte[] unwrap(Context context, JSONObject record, String slot, byte[] secret) throws Exception {
		String id = record.getString("id");
		byte[] inner = open(device(context, id, false), decode(record.getString(slot)), aad(id, "device/" + slot));
		return open(new SecretKeySpec(secret, "AES"), inner, aad(id, slot));
	}

	static final class Session implements AutoCloseable {
		final String id;
		private byte[] packed;
		private StreamingAead stream;
		private Session(String id, byte[] input) throws Exception {
			this.id = id;
			if (input.length <= 64 || input.length > 8192) throw new IOException("Bad profile key");
			StreamingAeadConfig.register();
			byte[] proto = Arrays.copyOfRange(input, 64, input.length);
			try {
				var configuration = RegistryConfiguration.get();
				stream = TinkProtoKeysetFormat.parseKeyset(proto, InsecureSecretKeyAccess.get(), configuration)
						.getPrimitive(configuration, StreamingAead.class);
			} finally { Arrays.fill(proto, (byte) 0); }
			packed = input.clone();
		}
		synchronized SecretKey records() throws IOException {
			check();
			return new SecretKeySpec(packed, 0, 32, "AES");
		}
		synchronized SecretKey names() throws IOException {
			check();
			return new SecretKeySpec(packed, 32, 32, "HmacSHA256");
		}
		synchronized StreamingAead stream() throws IOException { check(); return stream; }
		synchronized void check() throws IOException { if (packed == null) throw new IOException("Vault locked"); }
		synchronized String newSlot(Context context, String slot, byte[] key) throws Exception {
			check();
			return wrap(id, slot, device(context, id, false), key, packed);
		}
		@Override public synchronized void close() {
			if (packed != null) Arrays.fill(packed, (byte) 0);
			packed = null;
			stream = null;
		}
	}
	static JSONObject create(Context context, char[] pin) throws Exception {
		StreamingAeadConfig.register();
		String id = UUID.randomUUID().toString();
		byte[] salt = PinCredential.salt();
		byte[] derived = PinCredential.derive(pin, salt);
		byte[] proto = null, packed = null;
		boolean created = false;
		try {
			var configuration = RegistryConfiguration.get();
			KeysetHandle handle = KeysetHandle.generateNew(PredefinedStreamingAeadParameters.AES256_GCM_HKDF_4KB, configuration);
			proto = TinkProtoKeysetFormat.serializeKeyset(handle, InsecureSecretKeyAccess.get(), configuration);
			packed = ByteBuffer.allocate(64 + proto.length).put(PinCredential.salt()).put(PinCredential.salt()).put(proto).array();
			SecretKey device = device(context, id, true);
			created = true;
			return new JSONObject().put("id", id).put("salt", SecurityStore.encode(salt))
					.put("pin", wrap(id, "pin", device, derived, packed)).put("migrating", true);
		} catch (Exception failure) {
			if (created) try { destroy(context, new JSONObject().put("id", id)); } catch (Exception ignored) {}
			throw failure;
		} finally {
			Arrays.fill(derived, (byte) 0);
			if (proto != null) Arrays.fill(proto, (byte) 0);
			if (packed != null) Arrays.fill(packed, (byte) 0);
		}
	}
	static Session fromPin(Context context, JSONObject record, char[] pin) throws Exception {
		byte[] derived = PinCredential.derive(pin, decode(record.getString("salt")));
		try { return fromSlot(context, record, "pin", derived); }
		finally { Arrays.fill(derived, (byte) 0); }
	}
	static Session fromSlot(Context context, JSONObject record, String slot, byte[] key) throws Exception {
		byte[] clear = unwrap(context, record, slot, key);
		try { return new Session(record.getString("id"), clear); }
		finally { Arrays.fill(clear, (byte) 0); }
	}
	private VaultKeys() {}
}
