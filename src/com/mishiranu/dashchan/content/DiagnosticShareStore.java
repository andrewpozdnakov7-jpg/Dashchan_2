package com.mishiranu.dashchan.content;

import com.mishiranu.dashchan.content.security.PrivacyReset;
import com.mishiranu.dashchan.content.security.ProfileGeneration;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.CrashReportPolicy;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.UUID;

/** Completed diagnostic report exports, with the original report's deadline and profile. */
public final class DiagnosticShareStore {
	private static final long SHARE_LIFETIME = 60 * 60_000L;
	private static final RetentionExpiry expiry = new RetentionExpiry(() ->
			ConcurrentUtils.PARALLEL_EXECUTOR.execute(DiagnosticShareStore::prune));

	private DiagnosticShareStore() {}

	private static File directory() { return new File(MainApplication.getInstance().getCacheDir(), "diagnostic-shares"); }

	private static boolean isCrashReport(File source) throws IOException {
		File root = new File(MainApplication.getInstance().getNoBackupFilesDir(), "crash-reports-v1").getCanonicalFile();
		return root.equals(source.getParentFile()) && CrashReportPolicy.reportId(source.getName());
	}

	/** Identify only report files owned by the application, not arbitrary shared text files. */
	public static boolean isReport(File source) {
		if (source == null) return false;
		try {
			File file = source.getCanonicalFile();
			File cache = MainApplication.getInstance().getCacheDir().getCanonicalFile();
			File parent = file.getParentFile();
			String name = file.getName();
			if (isCrashReport(file)) return true;
			if (cache.equals(parent)) {
				return name.equals("app-diagnostics.txt") || name.equals("screen-diagnostics.txt")
						|| name.equals("posting-form-diagnostics.txt")
						|| name.matches("(soyjak|onechan|fourchan)-diagnostics-.*\\.txt");
			}
			return new File(cache, "network-activity").equals(parent) && name.equals("network-activity.txt")
					|| new File(cache, "video-diagnostics").equals(parent)
					&& name.startsWith("video-diagnostics-") && name.endsWith(".txt");
		} catch (IOException | RuntimeException e) { return false; }
	}

	private record Source(File file, long modified, long length, long created, long profile) {}
	private static File metadata(File share) { return new File(share.getParentFile(), share.getName() + ".meta"); }

	private static long deadline(Source source) throws IOException {
		long now = System.currentTimeMillis();
		if (source.created <= 0L || source.created > now || !isReport(source.file)
				|| !DataRetention.isDiagnosticReadable(source.file) || source.file.lastModified() != source.modified
				|| source.file.length() != source.length || PrivacyReset.requiresRecovery(MainApplication.getInstance())
				|| ProfileGeneration.current(MainApplication.getInstance()) != source.profile) return 0L;
		DataRetention.Mode mode = DataRetention.get(DataRetention.Category.DIAGNOSTICS);
		return boundedDeadline(mode, source.modified, source.created,
				isCrashReport(source.file) ? CrashReportPolicy.SHARE_LIFETIME : SHARE_LIFETIME);
	}

	static long boundedDeadline(DataRetention.Mode mode, long originalSavedAt, long copyCreatedAt, long shareLifetime) {
		long result = copyCreatedAt + shareLifetime;
		return mode.hasExpiration() ? Math.min(result, originalSavedAt + mode.lifetimeMillis) : result;
	}

	private static Source readSource(File share) throws IOException {
		try (DataInputStream input = new DataInputStream(new FileInputStream(metadata(share)))) {
			return new Source(new File(input.readUTF()), input.readLong(), input.readLong(), input.readLong(), input.readLong());
		}
	}

	public static synchronized File create(File file) throws IOException {
		if (!isReport(file)) throw new IOException("Unknown diagnostic report");
		File source = file.getCanonicalFile();
		if (isCrashReport(source) && source.length() > CrashReportPolicy.MAX_BYTES) throw new IOException("Report size limit");
		Source info = new Source(source, source.lastModified(), source.length(), System.currentTimeMillis(),
				ProfileGeneration.current(MainApplication.getInstance()));
		if (deadline(info) <= info.created) throw new IOException("Diagnostic report expired");
		File root = directory();
		if (!root.isDirectory() && !root.mkdirs()) throw new IOException("Diagnostic share storage unavailable");
		File share = new File(root, "share-" + UUID.randomUUID().toString().replace("-", "") + ".txt");
		boolean saved = false;
		try {
			if (!ShareFileCopy.copy(source, share)) throw new IOException("Report copy failed");
			try (DataOutputStream output = new DataOutputStream(new FileOutputStream(metadata(share)))) {
				output.writeUTF(source.getPath());
				output.writeLong(info.modified);
				output.writeLong(info.length);
				output.writeLong(info.created);
				output.writeLong(info.profile);
			}
			long deadline = deadline(info);
			if (deadline <= System.currentTimeMillis()) throw new IOException("Diagnostic report expired");
			expiry.schedule(deadline);
			saved = true;
			return share;
		} finally {
			if (!saved) { share.delete(); metadata(share).delete(); }
		}
	}

	public static synchronized File resolve(String name, boolean crashReport) throws IOException {
		if (!CrashReportPolicy.shareName(name)) return null;
		File root = directory().getCanonicalFile(), share = new File(root, name);
		if (!share.getCanonicalFile().equals(share.getAbsoluteFile())
				|| !Files.isRegularFile(share.toPath(), LinkOption.NOFOLLOW_LINKS)) return null;
		Source source = readSource(share);
		return isCrashReport(source.file) == crashReport && deadline(source) > System.currentTimeMillis() ? share : null;
	}

	public static void refresh() { expiry.schedule(System.currentTimeMillis()); }

	private static synchronized void prune() {
		File[] files = directory().listFiles();
		if (files == null) return;
		long next = Long.MAX_VALUE, now = System.currentTimeMillis();
		for (File file : files) {
			String name = file.getName();
			if (CrashReportPolicy.shareName(name)) {
				long deadline;
				try { deadline = deadline(readSource(file)); }
				catch (IOException | RuntimeException e) { deadline = 0L; }
				if (deadline <= now) {
					if (file.exists() && !file.delete()) next = Math.min(next, now + 60_000L);
					else metadata(file).delete();
				} else next = Math.min(next, deadline);
			} else if (name.endsWith(".meta") && CrashReportPolicy.shareName(name.substring(0, name.length() - 5))) {
				File share = new File(file.getParentFile(), name.substring(0, name.length() - 5));
				if (!share.exists()) file.delete();
			}
		}
		expiry.schedule(next);
	}
}
