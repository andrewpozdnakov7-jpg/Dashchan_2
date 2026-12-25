package com.mishiranu.dashchan.content.security;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.ContextWrapper;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.Arrays;
import java.util.UUID;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Test-only random aliases. Never unlock, reset or migrate the installation under test. */
@RunWith(AndroidJUnit4.class)
public final class VaultKeysTest {
	private interface Operation { void run() throws Exception; }
	private static void rejected(Operation action) throws Exception {
		try { action.run(); fail("Expected authenticated operation to fail"); }
		catch (IOException | java.security.GeneralSecurityException expected) {}
	}
	@Test public void encryptedSeekRewrapAndKeyRemoval() throws Exception {
		Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
		File sandbox = new File(base.getCacheDir(), "vault-test-" + UUID.randomUUID());
		assertTrue(sandbox.mkdir());
		Context test = new ContextWrapper(base) {
			@Override public File getNoBackupFilesDir() { return sandbox; }
		};
		assertTrue(SecurityStore.pinAlias(test).contains(".test."));
		File media = new File(sandbox, "video");
		char[] pin = "827491".toCharArray(), password = "test only фраза 2026".toCharArray();
		byte[] secret = PinCredential.salt();
		JSONObject record = null;
		try {
			JSONObject original = VaultKeys.create(test, pin);
			record = original;
			byte[] clear = new byte[128 * 1024 + 17];
			new java.security.SecureRandom().nextBytes(clear);
			byte[] aad = VaultKeys.bytes("media/one");
			rejected(() -> { try (VaultKeys.Session ignored = VaultKeys.fromPin(test, original, "928377".toCharArray())) {} });
			JSONObject replacement = new JSONObject(original.toString());
			byte[] envelope;
			VaultKeys.Session first = VaultKeys.fromPin(test, original, pin);
			try (VaultKeys.Session active = first) {
				envelope = VaultKeys.seal(active.records(), clear, aad);
				assertFalse(Arrays.equals(clear, envelope));
				try (OutputStream out = active.stream().newEncryptingStream(new FileOutputStream(media), aad)) {
					out.write(clear);
				}
				byte[] salt = PinCredential.salt(), key = PinCredential.derive(password, salt);
				try {
					replacement.put("salt", SecurityStore.encode(salt)).put("pin", active.newSlot(test, "pin", key))
							.put("bio", active.newSlot(test, "bio", secret));
				} finally { Arrays.fill(key, (byte) 0); }
			}
			rejected(first::check);
			rejected(() -> { try (VaultKeys.Session ignored = VaultKeys.fromPin(test, replacement, pin)) {} });
			try (VaultKeys.Session active = VaultKeys.fromPin(test, replacement, password);
					FileInputStream raw = new FileInputStream(media);
					SeekableByteChannel in = active.stream().newSeekableDecryptingChannel(raw.getChannel(), aad)) {
				assertEquals(1, in.read(ByteBuffer.allocate(1)));
				assertEquals(clear.length, in.size());
				in.position(4093);
				ByteBuffer part = ByteBuffer.allocate(11831);
				while (part.hasRemaining()) assertTrue(in.read(part) > 0);
				assertArrayEquals(Arrays.copyOfRange(clear, 4093, 4093 + part.capacity()), part.array());
				assertArrayEquals(clear, VaultKeys.open(active.records(), envelope, aad));
				rejected(() -> VaultKeys.open(active.records(), envelope, VaultKeys.bytes("media/two")));
				envelope[envelope.length - 1] ^= 1;
				rejected(() -> VaultKeys.open(active.records(), envelope, aad));
			}
			try (VaultKeys.Session active = VaultKeys.fromSlot(test, replacement, "bio", secret)) {
				try (RandomAccessFile file = new RandomAccessFile(media, "rw")) { file.setLength(file.length() - 3); }
				rejected(() -> {
					try (InputStream in = active.stream().newDecryptingStream(new FileInputStream(media), aad)) {
						byte[] buffer = new byte[32768];
						while (in.read(buffer) != -1) {}
					}
				});
			}
			VaultKeys.destroy(test, replacement);
			VaultKeys.destroy(test, replacement);
			rejected(() -> { try (VaultKeys.Session ignored = VaultKeys.fromSlot(test, replacement, "bio", secret)) {} });
			rejected(() -> { try (VaultKeys.Session ignored = VaultKeys.fromPin(test, original, pin)) {} });
			rejected(() -> { try (VaultKeys.Session ignored = VaultKeys.fromPin(test, replacement, password)) {} });
		} finally {
			PinCredential.clear(pin);
			PinCredential.clear(password);
			Arrays.fill(secret, (byte) 0);
			if (record != null) VaultKeys.destroy(test, record);
			media.delete();
			sandbox.delete();
		}
	}
}
