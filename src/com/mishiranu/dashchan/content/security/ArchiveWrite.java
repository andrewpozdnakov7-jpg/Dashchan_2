package com.mishiranu.dashchan.content.security;

import chan.util.DataFile;
import java.io.*;
import java.util.function.BooleanSupplier;

/** Closing either stream only finishes/discards it. The owner must explicitly
 * commit after the producer, source close and optional format validation succeed. */
public final class ArchiveWrite implements AutoCloseable {
	public static ArchiveWrite beginDocument(DataFile file, boolean allowAlternateName) throws IOException {
		return beginDocument(file, allowAlternateName, null);
	}

	public static ArchiveWrite beginVerifiedExport(DataFile file) throws IOException {
		return beginDocument(file, true, VaultStreams.sha256());
	}

	private static ArchiveWrite beginDocument(DataFile file, boolean allowAlternateName,
			java.security.MessageDigest digest) throws IOException {
		DataFile.StagedDocument document = file.stageDocument(allowAlternateName);
		try {
			return new ArchiveWrite(new Backend() {
				@Override public InputStream staged() throws IOException { return document.openInput(); }
				@Override public void publish(byte[] expected, BooleanSupplier permitted) throws IOException {
					document.publish(expected, permitted);
				}
				@Override public void discard() { document.discard(); }
			}, document.openOutput(), digest);
		} catch (IOException | RuntimeException e) { document.discard(); throw e; }
	}

	interface Backend {
		InputStream staged() throws IOException;
		void publish(byte[] digest, BooleanSupplier permitted) throws IOException;
		void discard();
	}
	private final Backend backend;
	private final OutputStream target;
	private final java.security.MessageDigest digest;
	private boolean sealed, ended, failed, finished;
	private long bytes;
	ArchiveWrite(Backend backend, OutputStream target, java.security.MessageDigest digest) throws IOException {
		if (target == null) throw new IOException("Missing archive stream");
		this.backend = backend;
		this.target = target;
		this.digest = digest;
	}
	private final OutputStream output = new OutputStream() {
		@Override public void write(int value) throws IOException {
			write(new byte[]{(byte) value}, 0, 1);
		}
		@Override public void write(byte[] buffer, int off, int len) throws IOException {
			if (ended || failed) throw new IOException("Closed archive stream");
			try {
				target.write(buffer, off, len);
				if (digest != null) digest.update(buffer, off, len);
				bytes += len;
			} catch (IOException | RuntimeException e) { failed = true; throw e; }
		}
		@Override public void flush() throws IOException {
			try { target.flush(); } catch (IOException | RuntimeException e) { failed = true; throw e; }
		}
		@Override public void close() throws IOException {
			if (ended) return;
			ended = true;
			target.close();
			sealed = true;
		}
	};
	public OutputStream output() { return output; }
	public long bytes() { return bytes; }
	private void requireSealed() throws IOException {
		if (!sealed || failed || finished) throw new IOException("Invalid archive transaction");
	}
	public InputStream staged() throws IOException { requireSealed(); return backend.staged(); }
	public void commit(BooleanSupplier permitted) throws IOException {
		requireSealed();
		if (Thread.currentThread().isInterrupted() || !permitted.getAsBoolean()) throw new InterruptedIOException();
		backend.publish(digest != null ? digest.digest() : null, permitted);
		finished = true;
	}
	@Override public void close() {
		if (finished) return;
		finished = true;
		try { output.close(); } catch (IOException ignored) {}
		finally { backend.discard(); }
	}
}
