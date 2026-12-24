package com.mishiranu.dashchan.content.security;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/** Plain reads cannot place bytes in a caller's buffer until a second lease check succeeds. */
final class SessionInputStream extends InputStream {
	interface Guard { void check() throws IOException; }
	private final InputStream source;
	private final Guard guard;
	private final Runnable release;
	private byte[] scratch;
	SessionInputStream(InputStream source, Guard guard, Runnable release) {
		this.source = source;
		this.guard = guard;
		this.release = release;
	}
	@Override public int read() throws IOException {
		guard.check();
		int value = source.read();
		guard.check();
		return value;
	}
	@Override public synchronized int read(byte[] b, int off, int len) throws IOException {
		if (off < 0 || len < 0 || len > b.length - off) throw new IndexOutOfBoundsException();
		guard.check();
		if (len == 0) return 0;
		int limit = Math.min(32768, len);
		if (scratch == null || scratch.length < limit) scratch = new byte[limit];
		try {
			int count = source.read(scratch, 0, limit);
			guard.check();
			if (count > 0) System.arraycopy(scratch, 0, b, off, count);
			return count;
		} finally { Arrays.fill(scratch, 0, limit, (byte) 0); }
	}
	@Override public long skip(long n) throws IOException {
		guard.check();
		long skipped = source.skip(n);
		guard.check();
		return skipped;
	}
	@Override public int available() throws IOException {
		guard.check();
		int result = source.available();
		guard.check();
		return result;
	}
	@Override public void close() throws IOException {
		try { source.close(); } finally { release.run(); }
	}
}
