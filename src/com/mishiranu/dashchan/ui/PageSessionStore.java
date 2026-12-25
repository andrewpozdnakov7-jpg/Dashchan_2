package com.mishiranu.dashchan.ui;

import android.content.Context;
import android.os.Bundle;
import android.os.Parcel;
import android.util.AtomicFile;
import com.mishiranu.dashchan.content.security.ProfileVault;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.function.Supplier;

/** Existing synchronous page-state storage; no scheduling or navigation policy. */
public final class PageSessionStore {
	private static final byte[] VAULT_HEADER = {83, 76, 80, 71, 1};
	private static final Object FILE_LOCK = new Object();
	static final String EXTRA_PAGES_STATE_VERSION = "pagesStateVersion";
	static final int PAGES_STATE_VERSION = 1;
	private final Supplier<File> filesDirectory;
	private final Supplier<File> savedPagesFile;
	private final ClassLoader classLoader;

	PageSessionStore(Supplier<File> filesDirectory, Supplier<File> savedPagesFile, ClassLoader classLoader) {
		this.filesDirectory = filesDirectory;
		this.savedPagesFile = savedPagesFile;
		this.classLoader = classLoader;
	}

	File getSavedPagesFile() {
		return savedPagesFile.get();
	}

	File getPagesSessionFile() {
		return new File(filesDirectory.get(), "pages-session");
	}

	File getPagesInstanceStateFile() {
		return new File(filesDirectory.get(), "pages-instance-state");
	}

	Bundle readPagesInstanceStateOrFallback(Bundle fallback) {
		Bundle external = readPagesState(getPagesInstanceStateFile(), true, true);
		// The framework Bundle still carries the current page when the external stack is damaged.
		return external != null ? external : fallback;
	}

	Bundle readPagesState(File file, boolean deleteAfterRead, boolean checkVersion) {
		synchronized (FILE_LOCK) { return readLocked(file, deleteAfterRead, checkVersion); }
	}

	private Bundle readLocked(File file, boolean deleteAfterRead, boolean checkVersion) {
		if (file == null || !ProfileVault.canReadPages()) {
			return null;
		}
		Parcel parcel = Parcel.obtain();
		AtomicFile atomicFile = new AtomicFile(file);
		boolean success = false;
		try {
			byte[] data = atomicFile.readFully();
			if (protectedState(data)) {
				data = ProfileVault.decodeProtected(purpose(file), Arrays.copyOfRange(data, VAULT_HEADER.length, data.length));
			}
			parcel.unmarshall(data, 0, data.length);
			parcel.setDataPosition(0);
			Bundle bundle = new Bundle();
			bundle.setClassLoader(classLoader);
			bundle.readFromParcel(parcel);
			if (checkVersion && bundle.getInt(EXTRA_PAGES_STATE_VERSION, 0) != PAGES_STATE_VERSION) {
				return null;
			}
			success = true;
			return bundle;
		} catch (IOException | RuntimeException e) {
			return null;
		} finally {
			parcel.recycle();
			if (success && deleteAfterRead || !success && !ProfileVault.enabled()) {
				atomicFile.delete();
			}
		}
	}

	static void deletePagesState(File file) {
		if (file != null) {
			synchronized (FILE_LOCK) { new AtomicFile(file).delete(); }
		}
	}

	boolean writePagesState(File file, Bundle state) {
		synchronized (FILE_LOCK) { return writeLocked(file, state); }
	}

	private boolean writeLocked(File file, Bundle state) {
		Parcel parcel = Parcel.obtain();
		try {
			state.writeToParcel(parcel, 0);
			byte[] data = parcel.marshall();
			if (ProfileVault.enabled()) data = protect(file, data);
			writeAtomic(file, data);
			return true;
		} catch (IOException | RuntimeException e) {
			return false;
		} finally {
			parcel.recycle();
		}
	}

	private static String purpose(File file) {
		return "page-session/" + file.getName();
	}

	private static boolean protectedState(byte[] data) {
		if (data.length <= VAULT_HEADER.length) return false;
		for (int i = 0; i < VAULT_HEADER.length; i++) if (data[i] != VAULT_HEADER[i]) return false;
		return true;
	}

	private static byte[] protect(File file, byte[] data) throws IOException {
		byte[] sealed = ProfileVault.encodeProtected(purpose(file), data);
		byte[] result = Arrays.copyOf(VAULT_HEADER, VAULT_HEADER.length + sealed.length);
		System.arraycopy(sealed, 0, result, VAULT_HEADER.length, sealed.length);
		return result;
	}

	private static void writeAtomic(File file, byte[] data) throws IOException {
		AtomicFile atomic = new AtomicFile(file);
		FileOutputStream output = atomic.startWrite();
		try {
			output.write(data);
			atomic.finishWrite(output);
		} catch (IOException | RuntimeException e) {
			atomic.failWrite(output);
			throw e;
		}
		if (protectedState(data) && !Arrays.equals(data, atomic.readFully())) throw new IOException("Page session write failed");
	}

	public static void addLegacyExitThreads(File file,
			java.util.Set<com.mishiranu.dashchan.content.database.PagesDatabase.ThreadKey> threads) throws IOException {
		byte[] data = java.nio.file.Files.readAllBytes(file.toPath());
		Parcel parcel = Parcel.obtain();
		try {
			parcel.unmarshall(data, 0, data.length);
			parcel.setDataPosition(0);
			Bundle bundle = new Bundle();
			bundle.setClassLoader(PageSessionStore.class.getClassLoader());
			bundle.readFromParcel(parcel);
			if (bundle.getInt(EXTRA_PAGES_STATE_VERSION, 0) != PAGES_STATE_VERSION) {
				throw new IOException("Unknown legacy page-session version");
			}
			MainActivity.addLegacyExitThreads(bundle, threads);
		} catch (RuntimeException e) { throw new IOException("Cannot read legacy page session", e); }
		finally {
			Arrays.fill(data, (byte) 0);
			parcel.recycle();
		}
	}

	public interface ExitStateWriter {
		void write(String name, byte[] clear) throws IOException;
	}

	public static void copyUnprotectedState(Context context, ExitStateWriter writer) throws IOException {
		synchronized (FILE_LOCK) {
			for (File file : new File[] {new File(context.getFilesDir(), "pages-session"),
					new File(context.getFilesDir(), "pages-instance-state"), new File(context.getCacheDir(), "saved-pages")}) {
				if (!file.exists() && !new File(file.getPath() + ".bak").exists()) continue;
				byte[] stored = new AtomicFile(file).readFully();
				if (!protectedState(stored)) throw new IOException("Expected protected page state");
				byte[] clear = ProfileVault.decodeProtected(purpose(file),
						Arrays.copyOfRange(stored, VAULT_HEADER.length, stored.length));
				try {
					writer.write(file.getName(), clear);
				} finally { Arrays.fill(clear, (byte) 0); }
			}
		}
	}

	public static void protectSavedState(Context context) throws IOException {
		synchronized (FILE_LOCK) {
			for (File file : new File[] {new File(context.getFilesDir(), "pages-session"),
					new File(context.getFilesDir(), "pages-instance-state"), new File(context.getCacheDir(), "saved-pages")}) {
				ProfileVault.migrationId();
				File backup = new File(file.getPath() + ".bak");
				File pending = new File(file.getPath() + ".new");
				if (file.exists() || backup.exists()) {
					byte[] data = new AtomicFile(file).readFully();
					if (!protectedState(data)) writeAtomic(file, protect(file, data));
					else ProfileVault.decodeProtected(purpose(file), Arrays.copyOfRange(data, VAULT_HEADER.length, data.length));
				}
				if (pending.exists() && !pending.delete() || backup.exists() && !backup.delete()) {
					throw new IOException("Cannot clear old page session");
				}
			}
		}
	}
}
