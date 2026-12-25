package com.mishiranu.dashchan.content.security;

/**
 * One worker, one foreground screen. No UI references, paths, credentials, persisted
 * state or dispatch from inside a storage lock. The UI samples a consistent snapshot.
 */
final class VaultProgress {
	enum Phase {
		THREADS(1), MEDIA(2), ARCHIVES(3), ARCHIVE_CHECK(3), WORK(4), TABS(5), RESTORED(6), HISTORY(6),
		SNAPSHOT(1), EXPORT(2), CACHE(3), CHECK(4), DATABASE_CHECK(4), INSTALL(5), CLEANUP(6);

		final int number;
		Phase(int number) { this.number = number; }

		static Phase protecting(int stage) {
			return switch (stage) {
				case 0 -> THREADS;
				case 1 -> MEDIA;
				case 2 -> ARCHIVES;
				case 3 -> WORK;
				case 4 -> TABS;
				default -> HISTORY;
			};
		}
	}

	record Snapshot(Phase phase, long bytes, long totalBytes, int files, int totalFiles) {
		// Fractions are local to the current phase. A read is not a verified file.
		int percent() {
			if (totalFiles <= 0) return -1;
			if (files >= totalFiles) return 100;
			double percent = totalBytes > 0 ? bytes * 100d / totalBytes : files * 100d / totalFiles;
			return Math.min(99, (int) percent);
		}
	}

	private Phase phase;
	private long bytes, totalBytes;
	private int files, totalFiles;

	VaultProgress(Phase phase) { begin(phase); }

	synchronized void begin(Phase next) {
		phase = next;
		bytes = files = 0;
		totalBytes = totalFiles = -1;
	}

	synchronized void totals(int count, long size) {
		totalFiles = count;
		totalBytes = size;
	}

	static long addSize(long sum, long size) {
		return sum < 0 || size < 0 || Long.MAX_VALUE - sum < size ? -1 : sum + size;
	}

	synchronized void read(long count) {
		if (count <= 0) return;
		bytes = count > Long.MAX_VALUE - bytes ? Long.MAX_VALUE : bytes + count;
	}

	synchronized void file() { files++; }

	synchronized void entries(int done, int total) {
		files = done;
		totalFiles = total;
	}

	synchronized Snapshot snapshot() { return new Snapshot(phase, bytes, totalBytes, files, totalFiles); }
}
