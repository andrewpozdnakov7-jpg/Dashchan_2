package com.mishiranu.dashchan.content.security;

import android.content.Context;
import android.net.Uri;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import com.mishiranu.dashchan.util.ht.Base58;
import com.mishiranu.dashchan.util.ht.HiddenThreadImage;
import com.mishiranu.dashchan.util.ht.HtCrypto;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONArray;
import org.json.JSONObject;

public final class HiddenThreadSecrets {
	private static final String ALIAS = "hidden-thread-local-v1";
	private static final int IV_BYTES = 12;
	private static final int MAX_FILE_BYTES = 32768;
	private static final int MAX_PASSWORDS = 8;
	private static final String PASSWORDS = "passwords";
	public static final int MAX_SECRET_LENGTH = 256;

	public record PasswordImportSummary(int added, int alreadySaved, int overLimit) {}

	public record Credentials(List<HiddenThreadImage.Attempt> passwords, List<HiddenThreadImage.KeyPair> keys)
			implements AutoCloseable {
		@Override public void close() {
			for (HiddenThreadImage.KeyPair key : keys) Arrays.fill(key.privateKeyD, (byte) 0);
		}
	}

	private HiddenThreadSecrets() {}

	private static AtomicFile file(Context context) {
		return new AtomicFile(new File(context.getNoBackupFilesDir(), "hidden-thread-secrets"));
	}

	private static KeyStore keyStore() throws Exception {
		KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
		keyStore.load(null);
		return keyStore;
	}

	private static SecretKey key(boolean create) throws Exception {
		SecretKey existing = (SecretKey) keyStore().getKey(ALIAS, null);
		if (existing != null || !create) return existing;
		KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
		generator.init(new KeyGenParameterSpec.Builder(ALIAS,
				KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
				.setBlockModes(KeyProperties.BLOCK_MODE_GCM)
				.setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
		return generator.generateKey();
	}

	private static JSONObject read(Context context) throws Exception {
		requireUnlocked(context);
		AtomicFile file = file(context);
		File baseFile = file.getBaseFile();
		if (!baseFile.exists() && !new File(baseFile.getPath() + ".bak").exists()) {
			return new JSONObject();
		}
		byte[] encrypted = SecurityStateCodec.read(file, MAX_FILE_BYTES);
		if (encrypted.length <= IV_BYTES || encrypted.length > MAX_FILE_BYTES) {
			throw new IOException("Invalid secret file");
		}
		Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
		cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, encrypted, 0, IV_BYTES));
		byte[] decoded = cipher.doFinal(encrypted, IV_BYTES, encrypted.length - IV_BYTES);
		try {
			return new JSONObject(new String(decoded, StandardCharsets.UTF_8));
		} finally {
			Arrays.fill(decoded, (byte) 0);
		}
	}

	private static void requireUnlocked(Context context) throws IOException {
		if (SecurityStore.locked(context)) throw new IOException("App locked");
	}

	private static void write(Context context, JSONObject data) throws Exception {
		requireUnlocked(context);
		Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
		cipher.init(Cipher.ENCRYPT_MODE, key(true));
		byte[] plain = data.toString().getBytes(StandardCharsets.UTF_8);
		byte[] encrypted;
		try {
			encrypted = cipher.doFinal(plain);
		} finally {
			Arrays.fill(plain, (byte) 0);
		}
		byte[] iv = cipher.getIV();
		if (iv.length != IV_BYTES || encrypted.length + iv.length > MAX_FILE_BYTES) {
			throw new IOException("Invalid secret file size");
		}
		AtomicFile file = file(context);
		FileOutputStream stream = file.startWrite();
		try {
			stream.write(iv);
			stream.write(encrypted);
			file.finishWrite(stream);
		} catch (IOException e) {
			file.failWrite(stream);
			throw e;
		}
	}

	public static synchronized Credentials load(Context context) throws Exception {
		JSONObject data = read(context);
		List<HiddenThreadImage.Attempt> passwords = new ArrayList<>();
		List<HiddenThreadImage.KeyPair> keys = new ArrayList<>();
		for (String password : getPasswords(data)) {
			passwords.add(new HiddenThreadImage.Attempt("saved", password));
		}
		JSONArray values = data.optJSONArray("keys");
		try {
			for (int i = 0; values != null && i < Math.min(values.length(), 4); i++) {
				byte[] privateKey = Base58.decodeFixed(values.getString(i), 32);
				if (privateKey == null) throw new IOException("Invalid private key");
				keys.add(new HiddenThreadImage.KeyPair("", privateKey, null, null));
			}
			return new Credentials(passwords, keys);
		} catch (Exception e) {
			new Credentials(passwords, keys).close();
			throw e;
		}
	}

	public static synchronized void rememberPassword(Context context, String password) throws Exception {
		if (!password.isEmpty()) save(context, PASSWORDS, password, MAX_PASSWORDS);
	}

	public static final class PasswordImport {
		private final LinkedHashSet<String> candidates;

		private PasswordImport(LinkedHashSet<String> candidates) {
			this.candidates = candidates;
		}

		public PasswordImportSummary preview(Context context) throws Exception {
			return merge(context, false);
		}

		public PasswordImportSummary apply(Context context) throws Exception {
			return merge(context, true);
		}

		private PasswordImportSummary merge(Context context, boolean save) throws Exception {
			synchronized (HiddenThreadSecrets.class) {
				JSONObject data = read(context);
				LinkedHashSet<String> passwords = getPasswords(data);
				int added = 0, alreadySaved = 0, overLimit = 0;
				for (String password : candidates) {
					if (passwords.contains(password)) alreadySaved++;
					else if (passwords.size() >= MAX_PASSWORDS) overLimit++;
					else {
						passwords.add(password);
						added++;
					}
				}
				if (save && added > 0) {
					data.put(PASSWORDS, new JSONArray(passwords));
					write(context, data);
				}
				return new PasswordImportSummary(added, alreadySaved, overLimit);
			}
		}
	}

	public static PasswordImport readPasswordFile(Context context, Uri uri) throws Exception {
		requireUnlocked(context);
		try (var input = context.getContentResolver().openInputStream(uri)) {
			if (input == null) throw new FileNotFoundException();
			byte[] bytes = new byte[MAX_FILE_BYTES + 1];
			try {
				int length = 0;
				while (length < bytes.length) {
					int count = input.read(bytes, length, bytes.length - length);
					if (count < 0) break;
					if (count == 0) throw new IOException("Password file stalled");
					length += count;
				}
				if (length > MAX_FILE_BYTES) throw new IOException("Password file too large");
				String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, length)).toString();
				if (text.startsWith("\uFEFF")) text = text.substring(1);
				var passwords = new LinkedHashSet<String>();
				for (String line : text.split("\\r\\n|\\n|\\r")) {
					if (line.isEmpty()) continue;
					if (line.length() > MAX_SECRET_LENGTH || line.indexOf(0) >= 0) {
						throw new IOException("Invalid password in text file");
					}
					passwords.add(line);
				}
				requireUnlocked(context);
				return new PasswordImport(passwords);
			} finally {
				Arrays.fill(bytes, (byte) 0);
			}
		}
	}

	public static synchronized int exportPasswordFile(Context context, Uri uri) throws Exception {
		LinkedHashSet<String> passwords = getPasswords(read(context));
		for (String password : passwords) {
			if (password.contains("\n") || password.contains("\r") || password.indexOf(0) >= 0) {
				throw new IOException("Password cannot be stored on one line");
			}
		}
		if (passwords.isEmpty()) return 0;
		byte[] bytes = ("\uFEFF" + String.join("\n", passwords) + "\n").getBytes(StandardCharsets.UTF_8);
		try {
			requireUnlocked(context);
			try (var output = context.getContentResolver().openOutputStream(uri, "wt")) {
				if (output == null) throw new FileNotFoundException();
				output.write(bytes);
			}
			return passwords.size();
		} finally {
			Arrays.fill(bytes, (byte) 0);
		}
	}

	private static LinkedHashSet<String> getPasswords(JSONObject data) throws Exception {
		var passwords = new LinkedHashSet<String>();
		JSONArray values = data.optJSONArray(PASSWORDS);
		for (int i = 0; values != null && i < Math.min(values.length(), MAX_PASSWORDS); i++) {
			passwords.add(values.getString(i));
		}
		return passwords;
	}

	public static synchronized String importPrivateKey(Context context, String encoded) throws Exception {
		byte[] privateKey = Base58.decodeFixed(encoded, 32);
		if (privateKey == null) throw new IllegalArgumentException("Invalid private key");
		try {
			String publicKey = Base58.encode(HtCrypto.publicKeyFromPrivateKey(privateKey));
			save(context, "keys", Base58.encode(privateKey), 4);
			return publicKey;
		} finally {
			Arrays.fill(privateKey, (byte) 0);
		}
	}

	private static void save(Context context, String name, String value, int limit) throws Exception {
		if (value.length() > MAX_SECRET_LENGTH) throw new IllegalArgumentException("Secret too long");
		JSONObject data = read(context);
		JSONArray previous = data.optJSONArray(name);
		JSONArray next = new JSONArray().put(value);
		for (int i = 0; previous != null && i < previous.length() && next.length() < limit; i++) {
			String entry = previous.getString(i);
			if (!value.equals(entry)) next.put(entry);
		}
		data.put(name, next);
		write(context, data);
	}

	public static synchronized void clear(Context context) throws Exception {
		KeyStore store = keyStore();
		if (store.containsAlias(ALIAS)) store.deleteEntry(ALIAS);
		if (store.containsAlias(ALIAS)) throw new IOException("HiddenThread key removal incomplete");
		AtomicFile file = file(context);
		file.delete();
		File base = file.getBaseFile();
		if (base.exists() || new File(base.getPath() + ".bak").exists() || new File(base.getPath() + ".new").exists())
			throw new IOException("HiddenThread secret file removal incomplete");
	}
}
