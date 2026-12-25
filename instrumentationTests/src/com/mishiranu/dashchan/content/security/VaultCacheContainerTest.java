package com.mishiranu.dashchan.content.security;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.ContextWrapper;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.util.Arrays;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class VaultCacheContainerTest {
	private static byte[] fileDigest(File file) throws java.io.IOException {
		try (java.io.InputStream input = new java.io.FileInputStream(file)) {
			return VaultStreams.digest(input);
		}
	}

	@Test public void exitReaderNeverInitializesOrRepairsAnExistingContainer() throws Exception {
		Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
		File root = Files.createTempDirectory(base.getCacheDir().toPath(), "vault-exit-reader-").toFile();
		Context sandbox = new ContextWrapper(base) {
			@Override public File getNoBackupFilesDir() { return root; }
		};
		char[] pin = "827491".toCharArray();
		JSONObject record = null;
		File file = new File(root, "container");
		long capacity = 16L * 1024 * 1024 + 3L * 32 * 1024;
		try {
			record = VaultKeys.create(sandbox, pin);
			try (VaultKeys.Session session = VaultKeys.fromPin(sandbox, record, pin)) {
				assertThrows(java.io.IOException.class, () -> VaultCacheContainer.openForExit(file, session, session::check));
				assertFalse(file.exists());
				try (java.io.RandomAccessFile raw = new java.io.RandomAccessFile(file, "rw")) {
					raw.setLength(capacity);
				}
				byte[] empty = fileDigest(file);
				assertThrows(java.io.IOException.class, () -> VaultCacheContainer.openForExit(file, session, session::check));
				assertArrayEquals(empty, fileDigest(file));

				try (VaultCacheContainer cache = new VaultCacheContainer(file, capacity, session, session::check)) {
					try (OutputStream out = cache.output("media/current")) { out.write(42); }
					try (OutputStream out = cache.output("media/partial.part")) { out.write(19); }
				}
				byte[] before = fileDigest(file);
				try (VaultCacheContainer snapshot = VaultCacheContainer.openForExit(file, session, session::check)) {
					assertArrayEquals(new String[]{"current"}, snapshot.names("media/"));
					assertThrows(java.io.IOException.class, () -> snapshot.output("media/new"));
					try (SeekableByteChannel reader = snapshot.input("media/current")) {
						ByteBuffer b = ByteBuffer.allocate(1);
						assertEquals(1, reader.read(b));
						assertEquals(42, b.get(0));
					}
				}
				assertArrayEquals(before, fileDigest(file));
			}
		} finally {
			PinCredential.clear(pin);
			if (record != null) VaultKeys.destroy(sandbox, record);
			PrivacyResetFiles.delete(root);
		}
	}

	@Test public void interruptedWritePreservesPublishedEntryAndPhysicalSize() throws Exception {
		Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
		File root = Files.createTempDirectory(base.getCacheDir().toPath(), "vault-container-test-").toFile();
		Context sandbox = new ContextWrapper(base) {
			@Override public File getNoBackupFilesDir() { return root; }
		};
		File file = new File(root, "container");
		long capacity = 24 * 1024 * 1024 + 19;
		char[] pin = "827491".toCharArray();
		JSONObject record = null;
		try {
			record = VaultKeys.create(sandbox, pin);
			byte[] clear = new byte[128 * 1024 + 31];
			new java.security.SecureRandom().nextBytes(clear);
			byte[] aad = VaultKeys.bytes("media/video");
			try (VaultKeys.Session session = VaultKeys.fromPin(sandbox, record, pin)) {
				try (VaultCacheContainer container = new VaultCacheContainer(file, capacity, session, session::check)) {
					try (OutputStream out = session.stream().newEncryptingStream(container.output("media/video.part"), aad)) {
						out.write(clear);
					}
					assertTrue(container.move("media/video.part", "media/video"));
					// Simulate process death before finishing another write to the same entry.
					OutputStream interrupted = container.output("media/video.part");
					interrupted.write(new byte[64 * 1024]);
					interrupted.flush();
				}
				assertEquals(capacity, file.length());
				try (VaultCacheContainer container = new VaultCacheContainer(file, capacity, session, session::check)) {
					assertArrayEquals(new String[]{"video"}, container.names("media/"));
					try (SeekableByteChannel in = session.stream().newSeekableDecryptingChannel(
							container.input("media/video"), aad)) {
						assertEquals(1, in.read(ByteBuffer.allocate(1)));
						in.position(32 * 1024 - 9);
						ByteBuffer output = ByteBuffer.allocate(65 * 1024);
						while (output.hasRemaining()) assertTrue(in.read(output) > 0);
						assertArrayEquals(Arrays.copyOfRange(clear, 32 * 1024 - 9,
								32 * 1024 - 9 + output.capacity()), output.array());
					}
					container.removeAll(java.util.List.of("media/video"));
					assertArrayEquals(new String[0], container.names("media/"));
				}
				assertEquals(capacity, file.length());
				assertEquals(1, root.listFiles(candidate -> candidate.getName().startsWith("container")).length);
			}
		} finally {
			PinCredential.clear(pin);
			if (record != null) VaultKeys.destroy(sandbox, record);
			PrivacyResetFiles.delete(root);
		}
	}
	@Test public void oversizedAndCancelledWritesPreserveOtherMedia() throws Exception {
		Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
		File root = Files.createTempDirectory(base.getCacheDir().toPath(), "vault-container-test-").toFile();
		Context sandbox = new ContextWrapper(base) {
			@Override public File getNoBackupFilesDir() { return root; }
		};
		char[] pin = "827491".toCharArray();
		JSONObject record = null;
		int block = 32 * 1024;
		try {
			record = VaultKeys.create(sandbox, pin);
			try (VaultKeys.Session session = VaultKeys.fromPin(sandbox, record, pin);
					VaultCacheContainer container = new VaultCacheContainer(new File(root, "container"),
							16L * 1024 * 1024 + 3L * block, session, session::check)) {
				byte[] existing = new byte[2 * block];
				Arrays.fill(existing, (byte) 3);
				try (OutputStream out = container.output("media/current", existing.length, false)) {
					out.write(existing);
				}
				assertThrows(VaultCacheFiles.CapacityException.class,
						() -> container.output("media/too-large.part", 3L * block + 1, false));
				try (SeekableByteChannel reader = container.input("media/current");
						OutputStream out = container.output("media/unknown.part", -1, false)) {
					assertThrows(VaultCacheFiles.CapacityException.class, () -> out.write(new byte[2 * block]));
					assertThrows(java.io.IOException.class, out::close);
					Thread.currentThread().interrupt();
					try {
						assertThrows(InterruptedIOException.class, () -> reader.read(ByteBuffer.allocate(1)));
					} finally { Thread.interrupted(); }
					ByteBuffer actual = ByteBuffer.allocate(existing.length);
					assertEquals(existing.length, reader.read(actual));
					assertArrayEquals(existing, actual.array());
				}
				assertArrayEquals(new String[]{"current"}, container.names("media/"));
			}
		} finally {
			PinCredential.clear(pin);
			if (record != null) VaultKeys.destroy(sandbox, record);
			PrivacyResetFiles.delete(root);
		}
	}
	@Test public void retryCanReuseOwnedPartialBlocksWithoutEvictingAnotherVideo() throws Exception {
		Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
		File root = Files.createTempDirectory(base.getCacheDir().toPath(), "vault-container-test-").toFile();
		Context sandbox = new ContextWrapper(base) {
			@Override public File getNoBackupFilesDir() { return root; }
		};
		char[] pin = "827491".toCharArray();
		JSONObject record = null;
		int block = 32 * 1024;
		try {
			record = VaultKeys.create(sandbox, pin);
			try (VaultKeys.Session session = VaultKeys.fromPin(sandbox, record, pin);
					VaultCacheContainer container = new VaultCacheContainer(new File(root, "container"),
							16L * 1024 * 1024 + 5L * block, session, session::check)) {
				try (OutputStream out = container.output("media/other", block, false)) {
					out.write(17);
				}
				try (SeekableByteChannel reader = container.input("media/other")) {
					try (OutputStream out = container.output("media/retry.part", 4L * block, false)) {
						out.write(new byte[2 * block]);
					}
					assertThrows(VaultCacheFiles.CapacityException.class,
							() -> container.output("media/retry.part", 4L * block, false));
					assertTrue(container.remove("media/retry.part"));
					try (OutputStream out = container.output("media/retry.part", 4L * block, false)) {
						out.write(new byte[4 * block]);
					}
					assertEquals(4L * block, container.stat("media/retry.part", false));
					ByteBuffer actual = ByteBuffer.allocate(1);
					assertEquals(1, reader.read(actual));
					assertEquals(17, actual.get(0));
				}
			}
		} finally {
			PinCredential.clear(pin);
			if (record != null) VaultKeys.destroy(sandbox, record);
			PrivacyResetFiles.delete(root);
		}
	}
}
