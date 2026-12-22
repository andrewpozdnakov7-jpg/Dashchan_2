package chan.http;

import android.os.SystemClock;
import com.mishiranu.dashchan.util.NetworkDiagnostics;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/** Counts body bytes received from the HTTP transport, before content decoding. */
final class ResponseBodyDiagnostics extends FilterInputStream {
	private final NetworkDiagnostics trace;
	private final long expectedBytes, openedAt = SystemClock.elapsedRealtime();
	private long bytes, calls, totalReadMs, maxReadMs, firstByteAt = -1L, lastByteAt = -1L;
	private boolean eof, reported;

	ResponseBodyDiagnostics(InputStream input, NetworkDiagnostics trace, long expectedBytes) {
		super(input);
		this.trace = trace;
		this.expectedBytes = expectedBytes;
	}

	long bytes() { return bytes; }

	private long timing(long started) {
		long elapsed = SystemClock.elapsedRealtime() - started;
		calls++;
		totalReadMs += elapsed;
		maxReadMs = Math.max(maxReadMs, elapsed);
		return elapsed;
	}

	private void received(long count, long started) {
		long elapsed = timing(started);
		if (count < 0L) {
			eof = true;
		} else if (count > 0L) {
			long now = SystemClock.elapsedRealtime();
			if (firstByteAt < 0L) {
				firstByteAt = now;
				trace.activityEvent("transport_body_first_bytes first_byte_ms=" + (now - openedAt)
						+ " bytes=" + count, false);
			}
			lastByteAt = now;
			bytes += count;
		}
		if (elapsed >= 250L) {
			trace.activityEvent("transport_body_slow_read read_ms=" + elapsed + " result_bytes=" + count
					+ " encoded_bytes=" + bytes + " read_calls=" + calls, false);
		}
	}

	private void failed(long started, IOException error) {
		long elapsed = timing(started);
		trace.activityFailure("transport_body_read_failed " + metrics()
				+ " failed_read_ms=" + elapsed, error);
	}

	private String metrics() {
		long now = SystemClock.elapsedRealtime();
		return "encoded_bytes=" + bytes + " encoded_expected_bytes=" + expectedBytes
				+ " read_calls=" + calls + " read_total_ms=" + totalReadMs + " read_max_ms=" + maxReadMs
				+ " first_byte_ms=" + (firstByteAt >= 0L ? firstByteAt - openedAt : -1L)
				+ " since_last_byte_ms=" + (lastByteAt >= 0L ? now - lastByteAt : now - openedAt)
				+ " body_elapsed_ms=" + (now - openedAt) + " transport_eof=" + eof;
	}

	@Override public int read() throws IOException {
		long started = SystemClock.elapsedRealtime();
		try {
			int result = in.read();
			received(result < 0 ? -1L : 1L, started);
			return result;
		} catch (IOException e) {
			failed(started, e);
			throw e;
		}
	}

	@Override public int read(byte[] buffer, int offset, int length) throws IOException {
		long started = SystemClock.elapsedRealtime();
		try {
			int result = in.read(buffer, offset, length);
			received(result, started);
			return result;
		} catch (IOException e) {
			failed(started, e);
			throw e;
		}
	}

	@Override public long skip(long count) throws IOException {
		long started = SystemClock.elapsedRealtime();
		try {
			long result = in.skip(count);
			received(result, started);
			return result;
		} catch (IOException e) {
			failed(started, e);
			throw e;
		}
	}

	@Override public void close() throws IOException {
		long started = SystemClock.elapsedRealtime();
		try {
			super.close();
		} finally {
			if (!reported) {
				reported = true;
				trace.activityEvent("transport_body_end " + metrics()
						+ " close_ms=" + (SystemClock.elapsedRealtime() - started), false);
			}
		}
	}
}
