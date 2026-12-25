package com.mishiranu.dashchan.content.security;

import android.os.Looper;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.DataRetention;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.Preferences;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Bridges cache handles to the regular Vault stream and descriptor entry points. */
public final class VaultCacheFiles {
	public static final String PREFERENCE = "experimental_vault_cache_containers";
	private static final String MEDIA = ".packed-media";
	private static final String THUMBNAILS = ".packed-thumbnails";
	private static final Slot SHARED = new Slot("media-cache.v1", false);
	private static final Slot ATTACHMENTS = new Slot("attachment-cache.v1", true);
	private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

	private VaultCacheFiles() {}

	private static final class Config {
		static final boolean ENABLED = Preferences.PREFERENCES.getBoolean(PREFERENCE, false);
	}

	public static boolean selected() {
		return ProfileVault.enabled() && !ProfileVault.migrating() && Config.ENABLED;
	}

	public static boolean packed(File file) {
		return file instanceof CacheFile || file instanceof Directory;
	}

	public static void discardPreload(File temporary) {
		if (temporary instanceof CacheFile file && file.getName().startsWith(".")) {
			WORK.execute(file::delete);
		}
	}

	public static void touch(File file) {
		if (file instanceof CacheFile cached) {
			try { cached.slot.open().touch(cached.key); } catch (IOException ignored) {}
		}
	}

	public static void removeAll(java.util.List<File> files) throws IOException {
		ArrayList<String> shared = new ArrayList<>(), attachments = new ArrayList<>();
		for (File file : files) {
			CacheFile cached = (CacheFile) file;
			(cached.slot == SHARED ? shared : attachments).add(cached.key);
		}
		if (!shared.isEmpty()) SHARED.open().removeAll(shared);
		if (!attachments.isEmpty()) ATTACHMENTS.open().removeAll(attachments);
	}

	public static File directory(boolean media) {
		return new Directory(media);
	}

	public static File child(File parent, String name) {
		if (parent == null) return null;
		if (parent instanceof Directory directory) return new CacheFile(directory, name);
		return new File(parent, name);
	}

	public static File wrap(File file) {
		if (file == null || packed(file)) return file;
		File parent = file.getParentFile();
		if (parent != null && isVirtualParent(parent) && validName(file.getName()) && selected()) {
			return child(directory(MEDIA.equals(parent.getName())), file.getName());
		}
		return file;
	}

	private static boolean validName(String name) {
		return !name.isEmpty() && !name.contains("/") && !name.contains("\\") && !name.equals(".") && !name.equals("..");
	}

	private static boolean isVirtualParent(File file) {
		return file != null && (MEDIA.equals(file.getName()) || THUMBNAILS.equals(file.getName()))
				&& ProfileVault.directory().equals(file.getParentFile());
	}

	public static File sibling(File file, String name) {
		File parent = wrap(file).getParentFile();
		return parent instanceof Directory ? child(parent, name) : new File(parent, name);
	}

	public static File temporary(File target) throws IOException {
		File parent = target.getParentFile();
		if (target instanceof CacheFile cached) {
			String name = "." + (cached.slot == ATTACHMENTS ? CacheManager.ATTACHMENT_THUMBNAIL_PREFIX : "")
					+ UUID.randomUUID();
			return child(parent, name);
		}
		return File.createTempFile("media-preload-", ".part", parent);
	}

	public static void move(File from, File to) throws IOException {
		if (from instanceof CacheFile || to instanceof CacheFile) {
			if (!from.renameTo(to)) throw new IOException("Cannot publish cache entry");
		} else {
			Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
					java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		}
	}

	static OutputStream output(File file) throws IOException {
		CacheFile cached = (CacheFile) wrap(file);
		DataRetention.Category category = cached.directory.media ? DataRetention.Category.MEDIA
				: cached.slot == ATTACHMENTS ? DataRetention.Category.ATTACHMENT_THUMBNAILS
				: DataRetention.Category.MEDIA_THUMBNAILS;
		if (!DataRetention.get(category).usesDisk()) throw new IOException("Disk cache disabled");
		return cached.key.startsWith("media/")
				? cached.slot.open().output(cached.key, -1, false) : cached.slot.open().output(cached.key);
	}

	public static final class CapacityException extends IOException {
		CapacityException() { super("Protected cache capacity"); }
	}

	public static void discardPackedMediaPartial(File file) throws IOException {
		if (!(file instanceof CacheFile cached) || !cached.directory.media || !file.getName().endsWith(".part")) {
			throw new IOException("Not an owned packed media partial");
		}
		cached.slot.open().remove(cached.key);
	}

	static OutputStream mediaOutput(File file, long expectedClearBytes) throws IOException {
		CacheFile cached = (CacheFile) wrap(file);
		long maximumCiphertext = -1;
		if (expectedClearBytes >= 0) {
			// Conservative allowance for Tink's configured 4 KiB segments and stream header.
			if (expectedClearBytes > cached.slot.size()) throw new CapacityException();
			maximumCiphertext = expectedClearBytes + (expectedClearBytes / 4080 + 2) * 16 + 64;
		}
		// Unknown-size streams may fill free space, but cannot evict other videos
		// incrementally and then discover that the current download is too large.
		return cached.slot.open().output(cached.key, maximumCiphertext, false);
	}

	static SeekableByteChannel input(File file) throws IOException {
		CacheFile cached = (CacheFile) wrap(file);
		return cached.slot.open().input(cached.key);
	}

	static void onUnlock() {
		if (MainApplication.getInstance().isMainProcess() && ProfileVault.enabled() && !ProfileVault.migrating()) {
			WORK.execute(() -> {
				com.mishiranu.dashchan.media.VideoDiagnostics.recordUi(
						"vault_cache mode=" + (selected() ? "container" : "files"));
				if (selected()) {
					boolean sharedReady = SHARED.prepare();
					boolean attachmentsReady = ATTACHMENTS.prepare();
					if (sharedReady && attachmentsReady) discardLegacy();
					CacheManager.getInstance().rescanVaultCaches();
				} else {
					SHARED.removeUnused();
					ATTACHMENTS.removeUnused();
				}
			});
		}
	}

	private static void discardLegacy() {
		try {
			VaultKeys.Session lease = ProfileVault.require();
			if (!selected() || ProfileVault.transferring()) return;
			for (String category : new String[] {"media", "thumbnails"}) {
				if (ProfileVault.require() != lease) return;
				PrivacyResetFiles.delete(new File(ProfileVault.directory(), category));
			}
		} catch (IOException ignored) {}
	}

	static File[] forExit(String category) throws IOException {
		if (!selected() || !"media".equals(category) && !"thumbnails".equals(category)) return new File[0];
		Directory dir = new Directory("media".equals(category));
		String prefix = dir.media ? "media/" : "thumb/";
		ArrayList<File> files = new ArrayList<>();
		if (SHARED.hasExitSource()) {
			for (String name : SHARED.open().names(prefix)) files.add(child(dir, name));
		}
		if (!dir.media && ATTACHMENTS.hasExitSource()) {
			for (String name : ATTACHMENTS.open().names(prefix)) files.add(child(dir, name));
		}
		return files.toArray(new File[0]);
	}

	static void closeExitReaders() {
		SHARED.closeExitReader();
		ATTACHMENTS.closeExitReader();
	}

	static void revoke() {
		if (MainApplication.getInstance() == null || !MainApplication.getInstance().isMainProcess()) return;
		if (SHARED.value == null && ATTACHMENTS.value == null) return;
		WORK.execute(() -> {
			SHARED.closeExpired();
			ATTACHMENTS.closeExpired();
		});
	}

	private static final class Slot {
		final String filename;
		final boolean attachments;
		final AtomicBoolean queued = new AtomicBoolean();
		volatile VaultCacheContainer value;
		private VaultCacheContainer exitReader;
		private long retryAt;

		Slot(String filename, boolean attachments) { this.filename = filename; this.attachments = attachments; }

		boolean writesAllowed() {
			return attachments ? DataRetention.get(DataRetention.Category.ATTACHMENT_THUMBNAILS).usesDisk()
					: DataRetention.get(DataRetention.Category.MEDIA).usesDisk()
							|| DataRetention.get(DataRetention.Category.MEDIA_THUMBNAILS).usesDisk();
		}

		boolean allowed() {
			return writesAllowed() || attachments && file().isFile()
					&& DataRetention.mayHaveOldCache(DataRetention.Category.ATTACHMENT_THUMBNAILS);
		}

		File file() { return new File(ProfileVault.directory(), filename); }

		long size() {
			if (!writesAllowed() && file().isFile()) return file().length();
			return (attachments ? Preferences.getAttachmentThumbnailsCacheSize() : Preferences.getCacheSize()) * 1_000_000L;
		}

		VaultCacheContainer open() throws IOException {
			VaultKeys.Session lease = ProfileVault.require();
			if (!selected() || !allowed()) throw new IOException("Disk cache disabled");
			// require() admits only the exit owner during staging. Never use create() on this path.
			if (ProfileVault.transferring()) return openForExit(lease);
			VaultCacheContainer existing = value;
			if (existing != null && existing.openFor(lease, size())) return existing;
			if (Looper.myLooper() == Looper.getMainLooper()) {
				if (queued.compareAndSet(false, true)) WORK.execute(() -> {
					try { prepare(); } finally { queued.set(false); }
				});
				throw new IOException("Preparing protected cache");
			}
			return create(lease);
		}

		boolean hasExitSource() throws IOException {
			if (!allowed()) return false;
			File source = file();
			if (Files.notExists(source.toPath(), LinkOption.NOFOLLOW_LINKS)) return false;
			if (Files.isSymbolicLink(source.getParentFile().toPath())
					|| !Files.isRegularFile(source.toPath(), LinkOption.NOFOLLOW_LINKS)) {
				throw new IOException("Cache source unavailable for transfer");
			}
			return true;
		}

		private synchronized VaultCacheContainer openForExit(VaultKeys.Session lease) throws IOException {
			if (ProfileVault.require() != lease) throw new IOException("Transfer session changed");
			if (exitReader != null) return exitReader;
			File source = file();
			if (value != null && value.openFor(lease, source.length())) return value;
			if (value != null) discardHandle();
			exitReader = VaultCacheContainer.openForExit(source, lease, () -> {
				if (ProfileVault.require() != lease) throw new IOException("Transfer session changed");
			});
			return exitReader;
		}

		synchronized void closeExitReader() {
			if (exitReader == null) return;
			try { exitReader.close(); } catch (IOException ignored) {}
			exitReader = null;
		}

		private synchronized VaultCacheContainer create(VaultKeys.Session lease) throws IOException {
			if (ProfileVault.require() != lease || !selected() || !allowed()) throw new IOException("Cache unavailable");
			long size = size();
			if (value != null && value.openFor(lease, size)) return value;
			long now = android.os.SystemClock.elapsedRealtime();
			if (now < retryAt) throw new IOException("Cache initialization pending retry");
			if (value != null) {
				value.close();
				value = null;
			}
			try {
				File root = ProfileVault.directory();
				if ((!root.isDirectory() && !root.mkdirs() && !root.isDirectory()) || Files.isSymbolicLink(root.toPath())) {
					throw new IOException("Invalid cache directory");
				}
				long started = android.os.SystemClock.elapsedRealtime();
				value = new VaultCacheContainer(file(), size, lease);
				com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("vault_cache ready kind="
						+ (attachments ? "attachment_thumbnails" : "media") + " capacity_bytes=" + size
						+ " elapsed_ms=" + (android.os.SystemClock.elapsedRealtime() - started));
				return value;
			} catch (IOException failure) {
				retryAt = now + 5_000;
				com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("vault_cache unavailable kind="
						+ (attachments ? "attachment_thumbnails" : "media") + " reason=" + failure.getClass().getSimpleName());
				throw failure;
			}
		}

		boolean prepare() {
			if (!allowed()) { removeUnused(); return true; }
			try {
				open();
				return true;
			} catch (IOException | RuntimeException failure) {
				android.util.Log.w("VaultCache", filename + " unavailable", failure);
				return false;
			}
		}

		synchronized void closeExpired() {
			try {
				if (value != null && !value.openFor(ProfileVault.require(), size())) discardHandle();
			} catch (IOException e) { discardHandle(); }
		}

		private void discardHandle() {
			if (value != null) try { value.close(); } catch (IOException ignored) {}
			value = null;
			retryAt = 0;
		}

		synchronized void removeUnused() {
			if (selected() && allowed()) return;
			discardHandle();
			try { Files.deleteIfExists(file().toPath()); } catch (IOException ignored) {}
		}
	}

	public static void removeDisabledContainers() {
		if (selected()) WORK.execute(() -> {
			SHARED.removeUnused();
			ATTACHMENTS.removeUnused();
		});
	}

	private static final class Directory extends File {
		private final boolean media;
		Directory(boolean media) {
			super(ProfileVault.directory(), media ? MEDIA : THUMBNAILS);
			this.media = media;
		}
		@Override public boolean exists() { return selected(); }
		@Override public boolean isDirectory() { return selected(); }
		@Override public boolean canWrite() { return selected() && ProfileVault.available(); }
		@Override public boolean mkdirs() { return isDirectory(); }
		@Override public File[] listFiles() {
			String prefix = media ? "media/" : "thumb/";
			ArrayList<File> files = new ArrayList<>();
			try {
				if (SHARED.allowed()) for (String name : SHARED.open().names(prefix)) files.add(child(this, name));
				if (!media && ATTACHMENTS.allowed()) for (String name : ATTACHMENTS.open().names(prefix)) files.add(child(this, name));
				return files.toArray(new File[0]);
			} catch (IOException e) { return null; }
		}
	}

	private static final class CacheFile extends File {
		final Directory directory;
		final Slot slot;
		final String key;

		CacheFile(Directory directory, String name) {
			super(directory, name);
			if (!validName(name)) {
				throw new IllegalArgumentException("Invalid cache name");
			}
			this.directory = directory;
			slot = !directory.media && (name.startsWith(CacheManager.ATTACHMENT_THUMBNAIL_PREFIX)
					|| name.startsWith("." + CacheManager.ATTACHMENT_THUMBNAIL_PREFIX)) ? ATTACHMENTS : SHARED;
			key = (directory.media ? "media/" : "thumb/") + name;
		}

		@Override public File getParentFile() { return directory; }
		private long stat(boolean modified) {
			try { return slot.open().stat(key, modified); } catch (IOException e) { return -1; }
		}
		@Override public boolean exists() { return stat(false) >= 0; }
		@Override public boolean isFile() { return exists(); }
		@Override public boolean canRead() { return exists(); }
		@Override public long length() { return Math.max(0, stat(false)); }
		@Override public long lastModified() { return Math.max(0, stat(true)); }
		@Override public boolean delete() {
			try { return slot.open().remove(key); } catch (IOException e) { return false; }
		}
		@Override public boolean createNewFile() throws IOException {
			if (exists()) return false;
			try (OutputStream ignored = slot.open().output(key)) { return true; }
		}
		@Override public boolean renameTo(File destination) {
			if (!(wrap(destination) instanceof CacheFile other) || other.slot != slot) return false;
			try { return slot.open().move(key, other.key); } catch (IOException e) { return false; }
		}
		@Override public boolean setLastModified(long time) {
			try { return slot.open().modified(key, time); } catch (IOException e) { return false; }
		}
	}
}
