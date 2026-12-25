package com.mishiranu.dashchan.content.security;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.function.BooleanSupplier;

/** A prior rename can survive a crash before unlink. The target that survives
 * must pass a full authenticated read before the plaintext is retired. */
final class CacheMigration {
	interface Storage {
		byte[] copy(File source, File staging) throws IOException;
		byte[] fingerprint(File source) throws IOException;
		void verifyFinal(File target, byte[] expected) throws IOException;
	}
	static void move(File source, File target, File scratch, Storage storage, BooleanSupplier permitted) throws IOException {
		long modified = source.lastModified(), length = source.length();
		if (!source.isFile() || Files.isSymbolicLink(source.toPath()) || Files.isSymbolicLink(target.toPath())
				|| !permitted.getAsBoolean()) throw new IOException("Cache entry not available");
		byte[] expected;
		if (target.exists() && target.lastModified() >= modified) {
			expected = storage.fingerprint(source);
		} else {
			File temporary = File.createTempFile("migrate-", ".tmp", scratch);
			try {
				expected = storage.copy(source, temporary);
				if (!temporary.setLastModified(modified) || !permitted.getAsBoolean()
						|| Thread.currentThread().isInterrupted()) throw new IOException("Cache copy interrupted");
				Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
						StandardCopyOption.REPLACE_EXISTING);
			} finally { temporary.delete(); }
		}
		storage.verifyFinal(target, expected);
		if (length != source.length() || modified != source.lastModified() || !permitted.getAsBoolean()
				|| Thread.currentThread().isInterrupted()) throw new IOException("Cache source changed");
		if (!source.delete() && source.exists()) throw new IOException("Old cache remains");
	}
	private CacheMigration() {}
}
