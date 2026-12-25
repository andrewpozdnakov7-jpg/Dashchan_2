package com.mishiranu.dashchan.content.security;

import android.content.Context;
import android.os.SystemClock;
import android.system.ErrnoException;
import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardOpenOption;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only an explicit app diagnostics capture enables this journal. Vault exit can restart the app. */
public final class VaultDiagnostics {
	private static final long MAX_AGE_MS = 60 * 60 * 1000L;
	private static final long MAX_BYTES = 64 * 1024L;
	private static final Pattern SQLITE_CODE = Pattern.compile("\\(code ([0-9]+)(?: [A-Z][A-Z0-9_]+)?\\)");

	private final File trace;
	private final String operation;
	private String step;
	private long startedAt;

	public VaultDiagnostics(Context context, String operation) {
		this.trace = file(context);
		this.operation = operation;
	}

	private static File file(Context context) {
		return new File(context.getCacheDir(), "vault-diagnostics-capture.txt");
	}

	private static boolean current(File file) {
		try {
			long modified = file.lastModified();
			return modified > 0 && System.currentTimeMillis() - modified < MAX_AGE_MS;
		} catch (SecurityException e) {
			return false;
		}
	}

	public static synchronized void startCapture(Context context) {
		File file = file(context);
		// If exit restarted the main process, the next capture can export the existing trace.
		try {
			if (!current(file) && (!file.exists() || file.delete())) file.createNewFile();
		} catch (IOException | RuntimeException ignored) {}
	}

	public static synchronized File reportPart(Context context) {
		File file = file(context);
		return current(file) && file.length() > 0 ? file : null;
	}

	public static synchronized void finishCapture(Context context) {
		try { file(context).delete(); } catch (SecurityException ignored) {}
	}

	public static synchronized long expireCapture(Context context) {
		File file = file(context);
		long modified = file.lastModified();
		if (modified == 0) return Long.MAX_VALUE;
		long deadline = modified + MAX_AGE_MS;
		if (deadline > System.currentTimeMillis()) return deadline;
		file.delete();
		return Long.MAX_VALUE;
	}

	public void start(String step) {
		this.step = step;
		startedAt = SystemClock.elapsedRealtime();
		record("begin", "");
	}

	public void finish(String result, String details) {
		if (step != null) {
			record(result, details);
			step = null;
		}
	}

	public void failed(Exception error) {
		if (step == null || !current(trace)) return;
		StringBuilder details = new StringBuilder();
		Throwable cause = error;
		for (int depth = 0; cause != null && depth < 4; depth++, cause = cause.getCause()) {
			details.append(depth == 0 ? "error=" : " cause=").append(cause.getClass().getSimpleName());
			String message = cause.getMessage();
			if (message != null) {
				Matcher code = SQLITE_CODE.matcher(message);
				if (code.find()) details.append(" sqlite_code=").append(code.group(1));
				String reason = reason(message);
				if (!reason.isEmpty()) details.append(" reason=").append(reason);
			}
			if (cause instanceof ErrnoException errno) details.append(" errno=").append(errno.errno);
			if (cause instanceof VaultExit.SpaceRequired shortage) {
				details.append(" additional_bytes=").append(shortage.additionalBytes);
			}
			StackTraceElement[] frames = cause.getStackTrace();
			if (frames.length > 0) {
				StackTraceElement first = frames[0];
				details.append(" at=").append(first.getClassName()).append('.').append(first.getMethodName())
						.append(':').append(first.getLineNumber());
			}
		}
		finish(error instanceof InterruptedIOException ? "interrupted" : "failed", details.toString());
	}

	private static String reason(String message) {
		return switch (message) {
			case "No active migration", "No migration session", "Session expired", "Stale migration" -> "migration_session";
			case "No active vault session", "No vault session", "Vault authorization ended", "Protected transfer unavailable" -> "vault_session";
			case "Page checkpoint busy" -> "sqlite_checkpoint_busy";
			case "Wrong page profile", "Profile changed", "Profile changed during transfer",
					"Unexpected transfer profile", "Unexpected recovery key" -> "profile_mismatch";
			case "Page check failed", "Transfer verification failed" -> "verification_failed";
			case "Page migration interrupted", "Vault transfer interrupted" -> "transfer_interrupted";
			case "Cannot protect record", "Cannot read protected record" -> "record_protection";
			case "Unknown transfer destination", "Invalid transfer inventory",
					"Incomplete transfer inventory", "Duplicate transfer entry" -> "inventory_invalid";
			default -> "";
		};
	}

	private void record(String result, String details) {
		if (!current(trace)) return;
		String line = "time_ms=" + System.currentTimeMillis() + " operation=" + operation + " step=" + step
				+ " result=" + result + " elapsed_ms=" + (SystemClock.elapsedRealtime() - startedAt)
				+ (details.isEmpty() ? "" : " " + details) + '\n';
		append(trace, line);
	}

	private static synchronized void append(File file, String line) {
		try (FileChannel channel = FileChannel.open(file.toPath(), StandardOpenOption.WRITE);
				FileLock lock = channel.lock()) {
			byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
			long size = channel.size();
			if (size + bytes.length <= MAX_BYTES) {
				channel.position(size);
				ByteBuffer pending = ByteBuffer.wrap(bytes);
				while (pending.hasRemaining()) channel.write(pending);
			}
		} catch (IOException | RuntimeException ignored) {}
	}
}
