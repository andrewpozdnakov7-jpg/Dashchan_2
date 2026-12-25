package com.mishiranu.dashchan.content.security;

import static org.junit.Assert.*;
import java.io.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** No Android, Keystore or user data. The storage doubles expose commit ordering and failure injection. */
public final class VaultMigrationIoTest {
	@Rule public final TemporaryFolder cache = new TemporaryFolder();
	private interface Checked { void run() throws IOException; }
	private static void reject(Checked operation) {
		try { operation.run(); fail("Expected an I/O failure"); }
		catch (IOException expected) {}
	}
	private static final class Draft implements ArchiveWrite.Backend {
		byte[] visible = {4, 5};
		final ByteArrayOutputStream staged = new ByteArrayOutputStream();
		boolean discarded;
		@Override public InputStream staged() { return new ByteArrayInputStream(staged.toByteArray()); }
		@Override public void publish(byte[] digest, BooleanSupplier permitted) throws IOException {
			if (!permitted.getAsBoolean()) throw new InterruptedIOException();
			visible = staged.toByteArray();
		}
		@Override public void discard() { discarded = true; }
		ArchiveWrite begin() throws IOException { return new ArchiveWrite(this, staged, null); }
	}
	@Test public void sourceFailureAfterValidPrefixDoesNotPublishOnClose() {
		Draft draft = new Draft();
		reject(() -> {
			try (ArchiveWrite write = draft.begin()) {
				try (InputStream input = new InputStream() {
					int index;
					@Override public int read() throws IOException {
						if (++index == 3) throw new IOException("provider disconnected");
						return index;
					}
				}; OutputStream out = write.output()) {
					for (int b; (b = input.read()) >= 0;) out.write(b);
				}
				write.commit(() -> true);
			}
		});
		assertTrue(draft.discarded);
		assertArrayEquals(new byte[]{1, 2}, draft.staged.toByteArray());
		assertArrayEquals(new byte[]{4, 5}, draft.visible);
	}
	@Test public void cancellationAndBadValidationKeepLastSnapshot() throws Exception {
		Draft draft = new Draft();
		try (ArchiveWrite write = draft.begin()) {
			try (OutputStream out = write.output()) { out.write(99); }
			reject(() -> write.commit(() -> false));
		}
		assertArrayEquals(new byte[]{4, 5}, draft.visible);
		Draft invalid = new Draft();
		reject(() -> {
			try (ArchiveWrite write = invalid.begin()) {
				try (OutputStream out = write.output()) { out.write(42); }
				try (InputStream in = write.staged()) {
					if (in.read() != 43) throw new IOException("bad manifest");
				}
				write.commit(() -> true);
			}
		});
		assertArrayEquals(new byte[]{4, 5}, invalid.visible);
	}
	@Test public void onlyExplicitCommitPublishes() throws Exception {
		Draft draft = new Draft();
		try (ArchiveWrite write = draft.begin()) {
			try (OutputStream out = write.output()) { out.write(6); }
			assertArrayEquals(new byte[]{4, 5}, draft.visible);
			write.commit(() -> true);
			reject(() -> write.commit(() -> true));
		}
		assertArrayEquals(new byte[]{6}, draft.visible);
		assertFalse(draft.discarded);
	}
	@Test public void lockDuringReadOrSkipRejectsResultAndDoesNotTouchCallerBuffer() throws Exception {
		AtomicBoolean live = new AtomicBoolean(true);
		try (InputStream guarded = new SessionInputStream(new ByteArrayInputStream(new byte[]{1, 2, 3, 4}) {
			@Override public int read(byte[] b, int off, int len) {
				int count = super.read(b, off, len);
				live.set(false);
				return count;
			}
			@Override public int read() { live.set(false); return super.read(); }
			@Override public long skip(long n) { live.set(false); return super.skip(n); }
		}, () -> { if (!live.get()) throw new IOException("locked"); }, () -> {})) {
			byte[] caller = {9, 9, 9};
			reject(() -> guarded.read(caller, 1, 1));
			assertArrayEquals(new byte[]{9, 9, 9}, caller);
			live.set(true);
			reject(guarded::read);
			live.set(true);
			reject(() -> guarded.skip(1));
		}
	}
	private static final class Store implements CacheMigration.Storage {
		boolean failSync;
		int copies;
		@Override public byte[] fingerprint(File source) throws IOException { return Files.readAllBytes(source.toPath()); }
		@Override public byte[] copy(File source, File temp) throws IOException {
			copies++;
			byte[] value = fingerprint(source);
			Files.write(temp.toPath(), value);
			return value;
		}
		@Override public void verifyFinal(File file, byte[] expected) throws IOException {
			if (failSync || !MessageDigest.isEqual(expected, fingerprint(file))) throw new IOException("invalid final copy");
		}
	}
	@Test public void resumeAfterRenameMustVerifyPublishedFileBeforeRetiringSource() throws Exception {
		File source = cache.newFile("original");
		File target = new File(cache.getRoot(), "final");
		byte[] original = {1, 2, 3};
		Files.write(source.toPath(), original);
		Store store = new Store();
		store.failSync = true;
		reject(() -> CacheMigration.move(source, target, cache.getRoot(), store, () -> true));
		assertTrue(target.isFile());
		assertTrue(source.isFile());
		store.failSync = false;
		Files.write(target.toPath(), new byte[]{9, 2, 3});
		assertTrue(target.setLastModified(source.lastModified() + 2000));
		reject(() -> CacheMigration.move(source, target, cache.getRoot(), store, () -> true));
		assertArrayEquals(original, Files.readAllBytes(source.toPath()));
		Files.write(target.toPath(), original);
		assertTrue(target.setLastModified(source.lastModified()));
		CacheMigration.move(source, target, cache.getRoot(), store, () -> true);
		assertEquals(1, store.copies);
		assertFalse(source.exists());
		assertTrue(Arrays.equals(original, Files.readAllBytes(target.toPath())));
	}
}
