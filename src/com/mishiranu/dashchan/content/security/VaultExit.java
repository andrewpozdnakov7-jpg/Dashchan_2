package com.mishiranu.dashchan.content.security;

import android.content.Context;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import chan.util.DataFile;
import com.mishiranu.dashchan.content.database.CommonDatabase;
import com.mishiranu.dashchan.content.database.PagesDatabase;
import com.mishiranu.dashchan.content.database.HistoryDatabase;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.DataRetention;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.DataRetention.VaultTransferPolicy;
import com.mishiranu.dashchan.content.storage.MyPostsStorage;
import com.mishiranu.dashchan.ui.PageSessionStore;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Once published, recovery owns the transfer before normal application stores can open. */
final class VaultExit {
	static final String PENDING = "vault_exit_ready";
	static final String CLEANUP = "vault_exit_cleanup";
	private static final String INVENTORY_HASH = "vault_exit_inventory";
	private static final String APPLYING = "vault_exit_applying";
	private static final String SEALED = "vault_exit_sealed";
	private static final String FINALIZING = "vault_exit_finalizing";
	static final String ARCHIVES = "vault-restored-archives";
	static final String ARCHIVE_SETS = "Restored";
	private static final String WORK = "vault-exit-v1";
	private static final int MAX_ENTRIES = 100_000;
	private static final int INVENTORY_WITH_POLICY = -3;

	private VaultExit() {}

	private static File work(Context context) { return new File(context.getNoBackupFilesDir(), WORK); }

	static boolean pending(Context context) throws IOException {
		return SecurityStore.update(context, state -> state.has(PENDING) || state.has(CLEANUP));
	}

	static boolean canCancel(Context context) throws IOException {
		return SecurityStore.update(context, state -> state.has(PENDING) && !state.optBoolean(APPLYING));
	}

	static void cancel(Context context) throws IOException {
		File gate = new File(SecurityStore.directory(context), "vault-exit.lock");
		try (RandomAccessFile file = new RandomAccessFile(gate, "rw"); FileLock lock = file.getChannel().lock()) {
			if (!canCancel(context)) throw new IOException("Transfer publishing already started");
			PrivacyResetFiles.delete(work(context));
			SecurityStore.update(context, state -> {
				if (state.optBoolean(APPLYING)) throw new IOException("Transfer publishing already started");
				state.remove(PENDING);
				state.remove(INVENTORY_HASH);
				state.remove(SEALED);
				return null;
			});
		}
	}

	static void discardAbandoned(Context context) throws IOException {
		File root = work(context);
		if (root.exists() && !pending(context)) PrivacyResetFiles.delete(root);
	}

	private static File directory(File folder) throws IOException {
		if (Files.isSymbolicLink(folder.toPath())
				|| !folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory()) {
			throw new IOException("Cannot create transfer directory");
		}
		return folder;
	}

	static File child(File folder, String name) throws IOException {
		if (!DataFile.isValidSegment(name) || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.indexOf(0) >= 0) {
			throw new IOException("Invalid transfer name");
		}
		File file = new File(folder, name);
		if (Files.isSymbolicLink(file.toPath())) throw new IOException("Invalid transfer file");
		return file;
	}

	static boolean groupId(String name) {
		try { return UUID.fromString(name).toString().equals(name); }
		catch (IllegalArgumentException e) { return false; }
	}

	private static void check(BooleanSupplier permitted) throws IOException {
		if (Thread.currentThread().isInterrupted() || !permitted.getAsBoolean()) throw new InterruptedIOException();
	}

	/** Returned only after read-back verification. Original media is never deleted here. */
	private static void copy(InputStream input, File target, long modified, BooleanSupplier permitted,
			VaultProgress progress)
			throws IOException {
		MessageDigest digest = VaultStreams.sha256();
		directory(target.getParentFile());
		byte[] buffer = new byte[32 * 1024];
		try (FileOutputStream output = new FileOutputStream(target)) {
			for (int n; (n = input.read(buffer)) != -1;) {
				check(permitted);
				digest.update(buffer, 0, n);
				output.write(buffer, 0, n);
				if (progress != null) progress.read(n);
			}
		} finally { Arrays.fill(buffer, (byte) 0); }
		if (modified > 0 && !target.setLastModified(modified)) {
			throw new IOException("Cannot retain transfer timestamp");
		}
		VaultStreams.sync(target);
		verify(target, digest.digest());
	}

	private static void verify(File file, byte[] digest) throws IOException {
		if (!file.isFile() || Files.isSymbolicLink(file.toPath())) throw new IOException("Transfer file missing");
		try (InputStream input = new FileInputStream(file)) {
			if (!MessageDigest.isEqual(digest, VaultStreams.digest(input))) {
				throw new IOException("Transfer verification failed");
			}
		}
	}

	private static List<DataFile> children(DataFile source) throws IOException {
		List<DataFile> children = source.getChildren();
		if (children == null) throw new IOException("Cannot enumerate archives");
		return children;
	}

	private record SealedEntry(String name, long modified, byte[] digest, byte[] clearDigest) {}

	private static String sealPurpose(int position) { return "vault-exit-v2/" + position; }

	private static void stageCopy(Context context, File sealed, List<SealedEntry> entries, String name,
			long modified, VaultStreams.AtomicWriter writer, BooleanSupplier permitted) throws IOException {
		check(permitted);
		if (entries.size() >= MAX_ENTRIES) throw new IOException("Too many transfer files");
		if (!name.equals("history.db")) target(context, name);
		int position = entries.size();
		File target = child(sealed, Integer.toString(position));
		MessageDigest clearDigest = VaultStreams.sha256();
		try (java.io.OutputStream output = new java.security.DigestOutputStream(
				VaultStreams.write(target, sealPurpose(position)), clearDigest)) {
			writer.write(output);
		}
		byte[] fingerprint = clearDigest.digest();
		VaultStreams.verifyFinal(target, sealPurpose(position), fingerprint);
		try (InputStream input = new FileInputStream(target)) {
			entries.add(new SealedEntry(name, modified, VaultStreams.digest(input), fingerprint));
		}
	}

	private static void stageStream(Context context, File sealed, List<SealedEntry> entries,
			String name, long modified, InputStream input, BooleanSupplier permitted, VaultProgress progress)
			throws IOException {
		stageCopy(context, sealed, entries, name, modified, output -> {
			byte[] buffer = new byte[32 * 1024];
			try {
				for (int n; (n = input.read(buffer)) != -1;) {
					check(permitted);
					output.write(buffer, 0, n);
					progress.read(n);
				}
			} finally { Arrays.fill(buffer, (byte) 0); }
		}, permitted);
		progress.file();
	}

	private static void stageArchive(Context context, DataFile source, File sealed, List<SealedEntry> entries,
			String path, BooleanSupplier permitted, int depth, VaultProgress progress) throws IOException {
		if (depth > 32) throw new IOException("Archive nesting too deep");
		check(permitted);
		if (source.isDirectory()) {
			for (DataFile item : children(source)) {
				stageArchive(context, item, sealed, entries, path + "/" + item.getName(), permitted, depth + 1, progress);
			}
		} else {
			try (InputStream input = source.openInputStream()) {
				stageStream(context, sealed, entries, path, source.getLastModified(), input, permitted, progress);
			}
		}
	}

	static final class MediaStageFailure extends IOException {
		MediaStageFailure(IOException cause) { super("Cannot prepare the optional media cache", cause); }
	}

	// Leave room for the first publish, a retry and the growing inventory.
	// Use a conservative allocation margin for the two staged streams and filesystem blocks.
	static boolean canStageMedia(long available, long required, long inventory, long file) {
		if (required < 0 || inventory < 0 || file < 0 || available < required) return false;
		long remaining = available - required;
		if (inventory > remaining || file > remaining - inventory) return false;
		long bytes = inventory + file;
		return remaining - bytes >= bytes / 128 + 64 * 1024L;
	}

	private static final class MediaBudget {
		final long required;
		long inventory = 1024; // Format, policy and entry count.
		boolean copied;

		MediaBudget(Context context, File sealed, List<SealedEntry> entries, BooleanSupplier permitted) throws IOException {
			long immutable = 0, pages = 0, history = 0;
			for (int i = 0; i < entries.size(); i++) {
				check(permitted);
				String name = entries.get(i).name();
				accountForName(name);
				if (disposable(name)) continue;
				long size = Files.size(child(sealed, Integer.toString(i)).toPath());
				if (name.equals("pages.db")) pages = size;
				else if (name.equals("history.db")) history = size;
				else immutable = Math.addExact(immutable, size);
			}
			required = sealedSpaceRequired(immutable, pages, history, context.getDatabasePath("common.db").length(), false);
		}

		private void accountForName(String name) {
			// writeUTF length and modified UTF-8 bytes, timestamp, two 32-byte digests.
			inventory = Math.addExact(inventory, 2 + 3L * name.length() + 8 + 64);
		}

		void beforeCopy(File sealed, String name, long size) throws IOException {
			accountForName(name);
			long available = sealed.getUsableSpace();
			if (!copied && available < required) throw new SpaceRequired(required - available);
			if (!canStageMedia(available, required, inventory, size)) {
				throw new IOException("Media staging would consume the recovery reserve");
			}
			copied = true;
		}

		void checkRemaining(File sealed) throws IOException {
			if (copied && !canStageMedia(sealed.getUsableSpace(), required, inventory, 0)) {
				throw new IOException("Media staging exhausted the recovery reserve");
			}
		}
	}

	private static void stageCache(Context context, File sealed, List<SealedEntry> entries, String category,
			VaultTransferPolicy policy, MediaBudget budget, BooleanSupplier permitted, VaultProgress progress)
			throws IOException {
		check(permitted);
		File source = new File(ProfileVault.directory(), category);
		File[] oldFiles = source.exists() ? source.listFiles() : new File[0];
		if (oldFiles == null || Files.isSymbolicLink(source.toPath())) throw new IOException("Cannot list media");
		java.util.LinkedHashMap<String, File> files = new java.util.LinkedHashMap<>();
		for (File file : oldFiles) files.put(file.getName(), file);
		for (File file : VaultCacheFiles.forExit(category)) files.put(file.getName(), file);
		for (File file : files.values()) {
			String name = file.getName();
			check(permitted);
			if (VaultCacheFiles.packed(file) && name.startsWith(".")
					|| name.endsWith(".part") || name.endsWith(".incomplete") || name.endsWith(".tmp")
					|| new File(source, name + ".incomplete").exists()) continue;
			if (!file.isFile() || Files.isSymbolicLink(file.toPath())) throw new IOException("Invalid media file");
			String path = "cache/" + category + "/" + name;
			long modified = file.lastModified();
			if (!allowsCachedCopy(policy, path, modified)) continue;
			if (budget != null) budget.beforeCopy(sealed, path, file.length());
			try (InputStream input = VaultCacheFiles.packed(file)
					? VaultStreams.read(file) : VaultStreams.readUnpacked(file)) {
				stageStream(context, sealed, entries, path, modified, input, permitted, progress);
			}
		}
	}

	static void stage(Context context, VaultKeys.Session lease, boolean includeMediaCache, BooleanSupplier permitted,
			VaultProgress progress)
			throws IOException {
		VaultDiagnostics trace = new VaultDiagnostics(context, "exit_prepare");
		trace.start("prepare_workspace");
		try {
			stageCopies(context, lease, includeMediaCache, permitted, progress, trace);
		} catch (IOException | RuntimeException e) {
			trace.failed(e);
			throw e;
		}
	}

	private static void stageCopies(Context context, VaultKeys.Session lease, boolean includeMediaCache,
			BooleanSupplier permitted, VaultProgress progress, VaultDiagnostics trace) throws IOException {
		if (pending(context)) throw new IOException("Transfer is already ready");
		VaultTransferPolicy policy = DataRetention.captureVaultTransferPolicy();
		discardAbandoned(context);
		File work = directory(work(context));
		File sealed = directory(child(work, "sealed"));
		List<SealedEntry> entries = new ArrayList<>();
		trace.finish("ok", "include_media_cache=" + includeMediaCache + " free_bytes=" + work.getUsableSpace());
		try {
			trace.start("snapshot_threads");
			check(permitted);
			// These SQLite snapshots still contain Vault-encrypted records. No clear
			// history, posts, archives or media are written before authorization is persisted.
			File snapshot = child(work, "protected-snapshot");
			PagesDatabase.getInstance().snapshotForVaultExit(snapshot, policy.threads());
			try (InputStream input = new FileInputStream(snapshot)) {
				stageStream(context, sealed, entries, "pages.db", 0, input, permitted, progress);
			}
			removeEmptyRollbackJournal(snapshot.toPath().resolveSibling(snapshot.getName() + "-journal"));
			Files.delete(snapshot.toPath());
			trace.finish("ok", "");
			trace.start("snapshot_history");
			CommonDatabase.getInstance().getHistory().snapshotForVaultExit(snapshot);
			try (InputStream input = new FileInputStream(snapshot)) {
				stageStream(context, sealed, entries, "history.db", 0, input, permitted, progress);
			}
			removeEmptyRollbackJournal(snapshot.toPath().resolveSibling(snapshot.getName() + "-journal"));
			Files.delete(snapshot.toPath());
			trace.finish("ok", "");
			trace.start("copy_tracked_posts_and_tabs");
			stageCopy(context, sealed, entries, "my-posts.json", 0,
					MyPostsStorage.getInstance()::writeUnprotectedCopy, permitted);
			PageSessionStore.copyUnprotectedState(context, (name, clear) ->
					stageCopy(context, sealed, entries, "tabs/" + name, 0, out -> out.write(clear), permitted));
			trace.finish("ok", "prepared_files=" + entries.size());
			trace.start("copy_archives_and_legacy_pages");
			progress.begin(VaultProgress.Phase.EXPORT);
			for (DataFile archive : children(VaultArchive.root())) {
				if (ARCHIVE_SETS.equals(archive.getName())) {
					for (DataFile set : children(archive)) {
						if (!set.isDirectory() || !groupId(set.getName())) throw new IOException("Invalid archive group");
						stageArchive(context, set, sealed, entries, "archives/" + set.getName(), permitted, 0, progress);
					}
				} else if (archive.isDirectory()) {
					stageArchive(context, archive, sealed, entries, "archives/" + UUID.randomUUID(), permitted, 0, progress);
				} else {
					throw new IOException("Unexpected file at archive root");
				}
			}
			progress.begin(VaultProgress.Phase.CACHE);
			stageCache(context, sealed, entries, "legacy-pages", policy, null, permitted, progress);
			trace.finish("ok", "prepared_files=" + entries.size());
			if (includeMediaCache) {
				trace.start("copy_media_and_thumbnails");
				MediaBudget budget = new MediaBudget(context, sealed, entries, permitted);
				try {
					stageCache(context, sealed, entries, "media", policy, budget, permitted, progress);
					stageCache(context, sealed, entries, "thumbnails", policy, budget, permitted, progress);
					budget.checkRemaining(sealed);
				} catch (InterruptedIOException | SpaceRequired e) {
					throw e;
				} catch (IOException e) {
					check(permitted);
					ProfileVault.require();
					throw new MediaStageFailure(e);
				} finally {
					VaultCacheFiles.closeExitReaders();
				}
				trace.finish("ok", "prepared_files=" + entries.size());
			}
			trace.start("save_inventory");
			File inventory = child(work, "sealed-inventory");
			try (DataOutputStream output = new DataOutputStream(VaultStreams.write(inventory, "vault-exit-v2/inventory"))) {
				output.writeInt(INVENTORY_WITH_POLICY);
				policy.write(output);
				output.writeInt(entries.size());
				for (SealedEntry entry : entries) {
					output.writeUTF(entry.name());
					output.writeLong(entry.modified());
					output.write(entry.digest());
					output.write(entry.clearDigest());
				}
			}
			VaultStreams.sync(inventory);
			VaultStreams.sync(work);
			VaultStreams.sync(work.getParentFile());
			byte[] inventoryHash;
			try (InputStream input = new FileInputStream(inventory)) { inventoryHash = VaultStreams.digest(input); }
			check(permitted);
			SecurityStore.authorizedUpdate(context, permitted, state -> {
				if (state.optBoolean("reset_pending") || state.has(PENDING)
						|| !lease.id.equals(state.getJSONObject(VaultKeys.FIELD).getString("id"))) {
					throw new IOException("Profile changed during transfer");
				}
				state.put(PENDING, lease.id).put(INVENTORY_HASH, SecurityStore.encode(inventoryHash)).put(SEALED, true);
				return null;
			});
			trace.finish("ok", "prepared_files=" + entries.size() + " recovery_pending=true");
		} catch (IOException | RuntimeException e) {
			// A commit can reach disk before its verification fails. Never discard such a snapshot.
			try { discardAbandoned(context); } catch (IOException cleanup) { e.addSuppressed(cleanup); }
			throw e;
		}
	}

	private record Entry(String name, byte[] digest) {}

	static void removeEmptyRollbackJournal(Path journal) throws IOException {
		BasicFileAttributes attributes;
		try {
			attributes = Files.readAttributes(journal, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		} catch (NoSuchFileException e) {
			return;
		}
		if (!attributes.isRegularFile() || attributes.size() != 0L) {
			throw new IOException("Unexpected staged SQLite journal: " + journal.getFileName());
		}
		Files.delete(journal);
	}

	private static File resolve(File root, String path) throws IOException {
		for (String name : path.split("/", -1)) root = child(root, name);
		return root;
	}

	private static File target(Context context, String name) throws IOException {
		return switch (name) {
			case "pages.db" -> context.getDatabasePath("pages.db");
			case "my-posts.json" -> resolve(context.getFilesDir(), "storage/my-posts.json");
			case "tabs/pages-session" -> child(context.getFilesDir(), "pages-session");
			case "tabs/pages-instance-state" -> child(context.getFilesDir(), "pages-instance-state");
			case "tabs/saved-pages" -> child(context.getCacheDir(), "saved-pages");
			default -> {
				String[] parts = name.split("/", 3);
				if (parts.length == 3 && parts[0].equals("archives") && groupId(parts[1])) {
					yield resolve(child(context.getFilesDir(), ARCHIVES), parts[1] + "/" + parts[2]);
				}
				if (parts.length == 3 && parts[0].equals("cache")
						&& List.of("media", "thumbnails", "legacy-pages").contains(parts[1])) {
					String category = parts[1].equals("legacy-pages") ? "pages" : parts[1];
					yield child(child(context.getCacheDir(), category), parts[2]);
				}
				throw new IOException("Unknown transfer destination");
			}
		};
	}

	private static boolean disposable(String name) {
		return name.equals("tabs/saved-pages") || name.startsWith("cache/");
	}

	static boolean isMediaCache(String name) {
		return name.startsWith("cache/media/") || name.startsWith("cache/thumbnails/");
	}

	static boolean canRestoreCache(long available, long reserve, long size) {
		return reserve >= 0 && size >= 0 && available >= reserve && available - reserve >= size
				&& available - reserve - size >= 64 * 1024L;
	}

	private static boolean allowsCachedCopy(VaultTransferPolicy policy, String name, long modified) {
		DataRetention.Category category;
		if (name.startsWith("cache/media/")) category = DataRetention.Category.MEDIA;
		else if (name.startsWith("cache/thumbnails/")) {
			category = name.substring("cache/thumbnails/".length()).startsWith(CacheManager.ATTACHMENT_THUMBNAIL_PREFIX)
					? DataRetention.Category.ATTACHMENT_THUMBNAILS : DataRetention.Category.MEDIA_THUMBNAILS;
		} else if (name.startsWith("cache/legacy-pages/")) {
			return !policy.threads().hasExpiration();
		} else return true;
		return policy.allowsCache(category, modified, System.currentTimeMillis());
	}

	private static void move(File from, File to) throws IOException {
		if (Files.isSymbolicLink(from.toPath()) || Files.isSymbolicLink(to.toPath())) {
			throw new IOException("Invalid transfer path");
		}
		directory(to.getParentFile());
		Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE);
		VaultStreams.sync(to.getParentFile());
		VaultStreams.sync(from.getParentFile());
	}

	/** If a previous attempt already installed the file, verify that exact copy before continuing. */
	static void installCopy(File from, File to, File old, byte[] digest) throws IOException {
		if (from.isFile()) {
			verify(from, digest);
			if (to.exists() && !old.exists()) move(to, old);
			move(from, to);
		}
		verify(to, digest);
	}

	private static void install(Context context, File root, Entry entry, VaultTransferPolicy policy) throws IOException {
		File from = resolve(child(root, "copies"), entry.name());
		if (entry.name().equals("history.db")) {
			verify(from, entry.digest());
			installHistory(context, from, policy.history());
			return;
		}
		File to = target(context, entry.name());
		if (disposable(entry.name())) {
			if (!from.exists() && !to.exists()) return;
			File present = from.exists() ? from : to;
			verify(present, entry.digest());
			if (!allowsCachedCopy(policy, entry.name(), present.lastModified())) {
				if (!from.exists() && to.exists()) {
					verify(to, entry.digest());
					Files.delete(to.toPath());
				}
				return;
			}
			// Retain the staged position until completion. The installed copy can be evicted anytime.
			if (entry.name().equals("tabs/saved-pages") && from.exists()) {
				File retained = child(root, "saved-pages-install");
				Files.copy(from.toPath(), retained.toPath(), StandardCopyOption.REPLACE_EXISTING,
						StandardCopyOption.COPY_ATTRIBUTES);
				VaultStreams.sync(retained);
				from = retained;
			}
		}
		installFile(root, entry, from, to);
	}

	private static void installFile(File root, Entry entry, File from, File to) throws IOException {
		if (from.isFile()) {
			verify(from, entry.digest());
			File old = resolve(child(root, "previous"), entry.name());
			String[] sidecars = switch (entry.name()) {
				case "pages.db" -> new String[]{"-wal", "-shm", "-journal"};
				case "my-posts.json" -> new String[]{".backup.json", ".restore.json"};
				case "tabs/pages-session", "tabs/pages-instance-state", "tabs/saved-pages" -> new String[]{".bak", ".new"};
				default -> new String[0];
			};
			for (String suffix : sidecars) {
				File sidecar = new File(to.getPath() + suffix);
				if (entry.name().equals("my-posts.json")) {
					sidecar = new File(to.getParentFile(), "my-posts" + suffix);
				}
				if (sidecar.exists()) {
					File previous = new File(old.getPath() + suffix);
					if (!previous.exists()) move(sidecar, previous);
					else Files.delete(sidecar.toPath());
				}
			}
		}
		installCopy(from, to, resolve(child(root, "previous"), entry.name()), entry.digest());
	}

	private static void installHistory(Context context, File source, DataRetention.Mode mode) throws IOException {
		long now = System.currentTimeMillis();
		String filter = mode.hasExpiration() ? " WHERE time > ? AND time <= ?" : "";
		String[] args = mode.hasExpiration() ? new String[]{Long.toString(Math.max(0L, mode.cutoff(now))),
				Long.toString(now)} : null;
		File target = context.getDatabasePath("common.db");
		try (SQLiteDatabase database = SQLiteDatabase.openDatabase(target.getPath(), null, SQLiteDatabase.OPEN_READWRITE)) {
			database.disableWriteAheadLogging();
			database.execSQL("PRAGMA synchronous=FULL");
			if (mode.hasExpiration()) DatabaseUtils.longForQuery(database, "PRAGMA secure_delete=ON", null);
			database.execSQL("ATTACH DATABASE ? AS transferred", new Object[]{source.getPath()});
			database.beginTransaction();
			try {
				database.execSQL("DELETE FROM history");
				String rows = "SELECT * FROM transferred.history" + filter;
				if (args != null) database.execSQL("INSERT INTO history " + rows, args);
				else database.execSQL("INSERT INTO history " + rows);
				if (DatabaseUtils.queryNumEntries(database, "history")
						!= DatabaseUtils.longForQuery(database, "SELECT COUNT(*) FROM (" + rows + ")", args)) {
					throw new IOException("Restored history could not be verified");
				}
				if (DatabaseUtils.longForQuery(database, "SELECT COUNT(*) FROM " +
						"(SELECT * FROM history EXCEPT " + rows + ")", args) != 0) {
					throw new IOException("Restored history does not match");
				}
				database.setTransactionSuccessful();
			} finally {
				database.endTransaction();
				database.execSQL("DETACH DATABASE transferred");
			}
		}
		VaultStreams.sync(target);
		VaultStreams.sync(target.getParentFile());
	}

	private static void discardExpiredDestination(VaultTransferPolicy policy, String name, File destination) throws IOException {
		if (destination != null && destination.isFile()
				&& !allowsCachedCopy(policy, name, destination.lastModified())) {
			Files.deleteIfExists(destination.toPath());
		}
	}

	static boolean needsCredential(Context context) throws IOException {
		return SecurityStore.update(context,
				state -> state.has(PENDING) && state.optBoolean(SEALED) && !state.optBoolean(FINALIZING));
	}

	static void clearInterruptedPlainCopy(Context context) throws IOException {
		File gate = new File(SecurityStore.directory(context), "vault-exit.lock");
		try (RandomAccessFile file = new RandomAccessFile(gate, "rw"); FileLock lock = file.getChannel().lock()) {
			if (needsCredential(context)) PrivacyResetFiles.delete(child(work(context), "publishing"));
		}
	}

	private static boolean transferAuthorized() {
		try { return ProfileVault.require() != null; }
		catch (IOException e) { return false; }
	}

	private static boolean installedFileMatches(File target, SealedEntry entry) throws IOException {
		// These two databases must reapply retention at the current time on every attempt.
		if (entry.clearDigest() == null || entry.name().equals("pages.db") || entry.name().equals("history.db")
				|| !target.isFile() || entry.modified() > 0 && target.lastModified() != entry.modified()) return false;
		try (InputStream input = new FileInputStream(target)) {
			return MessageDigest.isEqual(entry.clearDigest(), VaultStreams.digest(input));
		}
	}

	private static File unpackSealed(File source, int index, SealedEntry entry, File destination,
			VaultProgress progress) throws IOException {
		try (InputStream input = VaultStreams.read(source, sealPurpose(index))) {
			copy(input, destination, entry.modified(), VaultExit::transferAuthorized, progress);
		}
		return destination;
	}

	private static void validateHistoryDestination(Context context) throws IOException {
		File current = context.getDatabasePath("common.db");
		try (SQLiteDatabase database = SQLiteDatabase.openDatabase(current.getPath(), null, SQLiteDatabase.OPEN_READONLY);
				android.database.Cursor cursor = database.rawQuery(
						"SELECT chan_name, board_name, thread_number, time, title FROM history LIMIT 0", null)) {
			cursor.moveToFirst();
		} catch (RuntimeException e) { throw new IOException("History destination unavailable", e); }
	}

	private static void validateSealedDatabases(File sealed, File workspace, List<SealedEntry> entries,
			VaultTransferPolicy policy) throws IOException {
		for (int i = 0; i < entries.size(); i++) {
			SealedEntry entry = entries.get(i);
			String name = entry.name();
			if (!name.equals("pages.db") && !name.equals("history.db")) continue;
			try {
				File copy = unpackSealed(child(sealed, Integer.toString(i)), i, entry, child(directory(workspace), name), null);
				// The outer wrapper is removed here. Posts and visits are still protected records.
				if (name.equals("pages.db")) PagesDatabase.validateVaultExitSnapshot(copy, policy.threads());
				else HistoryDatabase.validateVaultExitSnapshot(copy, policy.history());
			} finally { PrivacyResetFiles.delete(workspace); }
		}
	}

	private static void beginPublishing(Context context, String profile) throws IOException {
		SecurityStore.authorizedUpdate(context, VaultExit::transferAuthorized, state -> {
			if (state.optBoolean("reset_pending") || !profile.equals(state.optString(PENDING))) {
				throw new IOException("Transfer changed");
			}
			state.put(APPLYING, true);
			return null;
		});
	}

	/** Older inventories predate the embedded policy. Main-process writers are
	 * stopped before recovery, so use the same fresh on-disk read as profile reset. */
	private static VaultTransferPolicy readLegacyPolicy(Context context) throws IOException {
		File file = new File(new File(context.getDataDir(), "shared_prefs"), "preferences.xml");
		return DataRetention.vaultTransferPolicy(PresentationPreferencesFile.read(new android.util.AtomicFile(file),
				key -> key.startsWith("data_retention_") || Preferences.KEY_REMEMBER_HISTORY.equals(key)));
	}

	private static void finishSealed(Context context, File root, String profile, byte[] inventoryHash,
			VaultProgress progress, VaultDiagnostics trace) throws IOException {
		trace.start("read_inventory");
		if (!profile.equals(ProfileVault.require().id)) throw new IOException("Unexpected recovery key");
		File manifest = child(root, "sealed-inventory");
		verify(manifest, inventoryHash);
		List<SealedEntry> entries = new ArrayList<>();
		java.util.HashSet<String> names = new java.util.HashSet<>();
		VaultTransferPolicy policy;
		try (DataInputStream input = new DataInputStream(VaultStreams.read(manifest, "vault-exit-v2/inventory"))) {
			int header = input.readInt();
			boolean versioned = header == INVENTORY_WITH_POLICY;
			policy = versioned ? VaultTransferPolicy.read(input) : readLegacyPolicy(context);
			int count = versioned ? input.readInt() : header;
			if (count <= 0 || count > MAX_ENTRIES) throw new IOException("Invalid transfer inventory");
			for (int i = 0; i < count; i++) {
				String name = input.readUTF();
				if (!names.add(name)) throw new IOException("Duplicate transfer entry");
				if (!name.equals("history.db")) target(context, name);
				long modified = input.readLong();
				byte[] digest = new byte[32];
				input.readFully(digest);
				byte[] clearDigest = versioned ? new byte[32] : null;
				if (clearDigest != null) input.readFully(clearDigest);
				entries.add(new SealedEntry(name, modified, digest, clearDigest));
			}
			if (input.read() != -1 || !names.containsAll(List.of("pages.db", "history.db", "my-posts.json"))) {
				throw new IOException("Incomplete transfer inventory");
			}
		}

		trace.finish("ok", "inventory_entries=" + entries.size());
		trace.start("verify_copies_and_space");
		File sealed = child(root, "sealed");
		File publishing = child(root, "publishing");
		PrivacyResetFiles.delete(publishing);
		boolean applying = SecurityStore.update(context, state -> state.optBoolean(APPLYING));
		long immutableBytes = 0;
		long pagesBytes = 0;
		long historyBytes = 0;
		ArrayList<Integer> required = new ArrayList<>();
		ArrayList<Integer> optional = new ArrayList<>();
		progress.totals(entries.size(), -1);
		for (int i = 0; i < entries.size(); i++) {
			SealedEntry entry = entries.get(i);
			String name = entry.name();
			if (disposable(name)) {
				optional.add(i);
				continue;
			}
			required.add(i);
			File source = child(sealed, Integer.toString(i));
			verifyTransferEntry(source, entry.name(), entry.digest());
			progress.file();
			if (name.equals("history.db")) historyBytes = source.length();
			else if (name.equals("pages.db")) pagesBytes = source.length();
			else if (!installedFileMatches(target(context, name), entry)) {
				immutableBytes = Math.addExact(immutableBytes, source.length());
			}
		}
		File common = context.getDatabasePath("common.db");
		requireSpace(root, sealedSpaceRequired(immutableBytes, pagesBytes, historyBytes, common.length(), applying));
		// Check eligible media before the first publish, but do not read a cache
		// entry we already know cannot be restored. All selected files are verified.
		long retryReserve = sealedSpaceRequired(0, pagesBytes, historyBytes, common.length(), true);
		for (int i : optional) {
			check(VaultExit::transferAuthorized);
			SealedEntry entry = entries.get(i);
			String name = entry.name();
			if (allowsCachedCopy(policy, name, entry.modified())) {
				File source = child(sealed, Integer.toString(i));
				if (isMediaCache(name) && !canRestoreCache(root.getUsableSpace(), retryReserve, source.length())) {
					progress.file(); // Processed inventory item, not an installed copy.
					continue;
				}
				verifyTransferEntry(source, name, entry.digest());
			}
			required.add(i);
			progress.file();
		}
		if (!applying) {
			progress.begin(VaultProgress.Phase.DATABASE_CHECK);
			validateHistoryDestination(context);
			validateSealedDatabases(sealed, publishing, entries, policy);
		}

		trace.finish("ok", "required_entries=" + (entries.size() - optional.size())
				+ " optional_entries=" + optional.size() + " resume_publishing=" + applying);
		trace.start("publish_profile");
		progress.begin(VaultProgress.Phase.INSTALL);
		for (int processed = 0; processed < required.size(); processed++) {
			// Each completed decision counts, including retained or skipped cache items.
			progress.entries(processed, required.size());
			int i = required.get(processed);
			check(VaultExit::transferAuthorized);
			SealedEntry entry = entries.get(i);
			String name = entry.name();
			File to = name.equals("history.db") ? null : target(context, name);
			if (!allowsCachedCopy(policy, name, entry.modified())) {
				// The target may be a copy from an earlier interrupted attempt.
				if (applying) discardExpiredDestination(policy, name, to);
				continue;
			}
			File source = child(sealed, Integer.toString(i));
			if (disposable(name) && (Files.notExists(source.toPath(), LinkOption.NOFOLLOW_LINKS)
					|| !canRestoreCache(root.getUsableSpace(), sealedSpaceRequired(0, pagesBytes, historyBytes,
							common.length(), true), source.length()))) continue;
			// A matching destination is a durable per-file checkpoint. The authenticated
			// inventory remains the source of truth even if the process stops after a rename.
			if (applying && to != null && installedFileMatches(to, entry)) {
				VaultStreams.sync(to);
				VaultStreams.sync(to.getParentFile());
				continue;
			}
			try {
				File ready = unpackSealed(source, i, entry, child(directory(publishing), "ready"), progress);
				if (name.equals("history.db")) {
					File history = child(publishing, "history");
					HistoryDatabase.materializeVaultExit(ready, history, policy.history());
					check(VaultExit::transferAuthorized);
					if (!applying) { beginPublishing(context, profile); applying = true; }
					installHistory(context, history, policy.history());
				} else {
					if (name.equals("pages.db")) PagesDatabase.materializeVaultExit(ready, policy.threads());
					if (!allowsCachedCopy(policy, name, entry.modified())) {
						if (applying) discardExpiredDestination(policy, name, to);
						continue;
					}
					VaultStreams.sync(ready);
					byte[] digest;
					try (InputStream input = new FileInputStream(ready)) { digest = VaultStreams.digest(input); }
					check(VaultExit::transferAuthorized);
					if (!applying) { beginPublishing(context, profile); applying = true; }
					installFile(root, new Entry(name, digest), ready, to);
				}
			} finally { PrivacyResetFiles.delete(publishing); }
		}
		progress.entries(required.size(), required.size());
		SecurityStore.authorizedUpdate(context, VaultExit::transferAuthorized, state -> {
			if (!profile.equals(state.optString(PENDING))) throw new IOException("Transfer changed");
			state.put(FINALIZING, true);
			return null;
		});
	}

	static long sealedSpaceRequired(long immutable, long pages, long history, long common, boolean applying) {
		// The sealed inputs and the original files being moved to previous already
		// occupy disk. Budget the working database plus its rollback journal, or
		// the unpacked history, new history and common.db transaction.
		long pageWorkspace = Math.multiplyExact(pages, 2);
		long historyGrowth = Math.multiplyExact(history, 2);
		long historyWorkspace = Math.addExact(Math.addExact(historyGrowth, history), common);
		long pendingBase = Math.addExact(Math.addExact(immutable, Math.max(pageWorkspace, historyWorkspace)),
				1024 * 1024L);
		if (applying) return pendingBase;
		// Leave room for a second workspace while the first published DBs, and
		// any growth of the common.db journal, are already on disk.
		long keptDatabases = Math.addExact(pageWorkspace, Math.multiplyExact(historyGrowth, 2));
		return Math.addExact(pendingBase, keptDatabases);
	}

	static final class SpaceRequired extends IOException {
		final long additionalBytes;
		SpaceRequired(long additionalBytes) {
			super("Insufficient space to restore Vault");
			this.additionalBytes = additionalBytes;
		}
	}

	private static void requireSpace(File root, long required) throws SpaceRequired {
		long available = root.getUsableSpace();
		if (required > available) throw new SpaceRequired(required - available);
	}

	static void verifyTransferEntry(File file, String name, byte[] digest) throws IOException {
		// Cache entries can disappear independently of the required profile files.
		if (!disposable(name) || !Files.notExists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) verify(file, digest);
	}

	private static File legacySource(Context context, File root, String name) throws IOException {
		File staged = resolve(child(root, "copies"), name);
		return staged.isFile() || name.equals("history.db") ? staged : target(context, name);
	}

	private static java.util.Set<PagesDatabase.ThreadKey> legacyRetainedThreads(Context context, File root,
			java.util.Set<String> names) throws IOException {
		var retained = new java.util.HashSet<PagesDatabase.ThreadKey>();
		File storage = child(context.getFilesDir(), "storage");
		File preferencesBackup = child(storage, "favorites.backup.json");
		File favorites = preferencesBackup.isFile() ? preferencesBackup : child(storage, "favorites.json");
		if (!Files.notExists(favorites.toPath(), LinkOption.NOFOLLOW_LINKS)) {
			try {
				var items = new org.json.JSONObject(new String(Files.readAllBytes(favorites.toPath()),
						java.nio.charset.StandardCharsets.UTF_8)).getJSONArray("data");
				for (int i = 0; i < items.length(); i++) {
					var item = items.getJSONObject(i);
					String chan = item.optString("chanName");
					String thread = item.optString("threadNumber");
					if (!chan.isEmpty() && !thread.isEmpty() && !item.isNull("threadNumber")) {
						String board = item.isNull("boardName") ? "" : item.optString("boardName");
						retained.add(new PagesDatabase.ThreadKey(chan, board, thread));
					}
				}
			} catch (org.json.JSONException e) { throw new IOException("Cannot read retained favorites", e); }
		}
		try (InputStream input = new FileInputStream(legacySource(context, root, "my-posts.json"))) {
			for (var key : MyPostsStorage.readActiveExitThreads(input)) {
				retained.add(new PagesDatabase.ThreadKey(key.chanName, key.boardName, key.threadNumber));
			}
		}
		for (String name : List.of("tabs/pages-session", "tabs/pages-instance-state", "tabs/saved-pages")) {
			if (!names.contains(name)) continue;
			File source = legacySource(context, root, name);
			if (disposable(name) && Files.notExists(source.toPath(), LinkOption.NOFOLLOW_LINKS)) continue;
			PageSessionStore.addLegacyExitThreads(source, retained);
		}
		return retained;
	}

	private static void applyLegacyTransfer(Context context, File root, String profile, List<Entry> entries,
			java.util.Set<String> names, VaultTransferPolicy policy, VaultProgress progress) throws IOException {
		File publishing = child(root, "publishing");
		PrivacyResetFiles.delete(publishing);
		File filteredPages = null;
		byte[] filteredDigest = null;
		try {
			File source = legacySource(context, root, "pages.db");
			File staged = resolve(child(root, "copies"), "pages.db");
			long historyBytes = legacySource(context, root, "history.db").length();
			long pagesBytes = policy.threads().hasExpiration() ? source.length() : 0;
			boolean applying = SecurityStore.update(context, state -> state.optBoolean(APPLYING));
			requireSpace(root, Math.addExact(sealedSpaceRequired(0, pagesBytes, historyBytes,
					context.getDatabasePath("common.db").length(), applying), source.equals(staged) ? 0 : pagesBytes));
			if (policy.threads().hasExpiration()) {
				// A prior attempt may already have moved the raw copy. Retain the
				// inventory-verified original before we install any filtered copy.
				var retained = legacyRetainedThreads(context, root, names);
				filteredPages = child(directory(publishing), "pages.db");
				try (InputStream input = new FileInputStream(source)) {
					copy(input, filteredPages, source.lastModified(), () -> true, null);
				}
				if (!source.equals(staged)) {
					File retainedSource = child(publishing, "original-pages.db");
					try (InputStream input = new FileInputStream(source)) {
						copy(input, retainedSource, source.lastModified(), () -> true, null);
					}
					move(retainedSource, staged);
				}
				PagesDatabase.pruneLegacyVaultExit(filteredPages, policy.threads(), retained);
				VaultStreams.sync(filteredPages);
				try (InputStream input = new FileInputStream(filteredPages)) {
					filteredDigest = VaultStreams.digest(input);
				}
			}
			SecurityStore.update(context, state -> {
				if (!profile.equals(state.optString(PENDING))) throw new IOException("Transfer changed");
				state.put(APPLYING, true);
				return null;
			});
			progress.begin(VaultProgress.Phase.INSTALL);
			progress.totals(entries.size(), -1);
			for (Entry entry : entries) {
				if (filteredPages != null && entry.name().equals("pages.db")) {
					installFile(root, new Entry(entry.name(), filteredDigest), filteredPages, target(context, entry.name()));
				} else install(context, root, entry, policy);
				progress.file();
			}
		} finally { PrivacyResetFiles.delete(publishing); }
	}

	private static void finishLegacy(Context context, File root, String profile, byte[] digest,
			VaultProgress progress) throws IOException {
		VaultTransferPolicy policy = readLegacyPolicy(context);
		File manifest = child(root, "inventory");
		verify(manifest, digest);
		ArrayList<Entry> entries = new ArrayList<>();
		java.util.HashSet<String> names = new java.util.HashSet<>();
		try (DataInputStream input = new DataInputStream(new FileInputStream(manifest))) {
			int count = input.readInt();
			if (count <= 0 || count > MAX_ENTRIES) throw new IOException("Invalid transfer inventory");
			for (int i = 0; i < count; i++) {
				String name = input.readUTF();
				if (!names.add(name)) throw new IOException("Duplicate transfer entry");
				byte[] fileDigest = new byte[32];
				input.readFully(fileDigest);
				entries.add(new Entry(name, fileDigest));
			}
			if (input.read() != -1) throw new IOException("Invalid transfer inventory");
		}
		if (!names.containsAll(List.of("pages.db", "history.db", "my-posts.json"))) {
			throw new IOException("Incomplete transfer inventory");
		}
		progress.totals(entries.size(), -1);
		for (Entry entry : entries) {
			File present = legacySource(context, root, entry.name());
			verifyTransferEntry(present, entry.name(), entry.digest());
			if (entry.name().equals("pages.db") || entry.name().equals("history.db")) {
				try (SQLiteDatabase database = SQLiteDatabase.openDatabase(
						present.getPath(), null, SQLiteDatabase.OPEN_READONLY);
						android.database.Cursor check = database.rawQuery("PRAGMA quick_check", null)) {
					if (!check.moveToFirst() || !"ok".equals(check.getString(0))) {
						throw new IOException("Invalid legacy transfer database");
					}
				} catch (RuntimeException e) { throw new IOException("Cannot verify legacy transfer database", e); }
			}
			progress.file();
		}
		validateHistoryDestination(context);
		applyLegacyTransfer(context, root, profile, entries, names, policy, progress);
	}

	static void finish(Context context, VaultProgress progress) throws IOException {
		VaultDiagnostics trace = new VaultDiagnostics(context, "exit_finish");
		trace.start("read_recovery_state");
		File root = work(context);
		File gate = new File(SecurityStore.directory(context), "vault-exit.lock");
		try (RandomAccessFile file = new RandomAccessFile(gate, "rw"); FileLock lock = file.getChannel().lock()) {
			String profile = SecurityStore.update(context, state -> state.optString(PENDING, null));
			if (profile != null) {
				PrivacyReset.stopOtherProcesses(context);
				boolean sealed = SecurityStore.update(context, state -> state.optBoolean(SEALED));
				boolean finalizing = SecurityStore.update(context, state -> state.optBoolean(FINALIZING));
				trace.finish("ok", "sealed=" + sealed + " resuming_finalization=" + finalizing);
				if (!finalizing) {
					trace.start("read_inventory_hash");
					byte[] digest = SecurityStore.update(context,
							state -> android.util.Base64.decode(state.getString(INVENTORY_HASH), android.util.Base64.NO_WRAP));
					trace.finish("ok", "");
					if (sealed) finishSealed(context, root, profile, digest, progress, trace);
					else {
						trace.start("publish_legacy_profile");
						finishLegacy(context, root, profile, digest, progress);
						SecurityStore.update(context, state -> { state.put(FINALIZING, true); return null; });
					}
					trace.finish("ok", "");
				}
				progress.begin(VaultProgress.Phase.CLEANUP);
				trace.start("finalize_profile");
				SecurityStore.update(context, state -> {
					if (state.optBoolean("reset_pending") || !profile.equals(state.optString(PENDING))
							|| !profile.equals(state.getJSONObject(VaultKeys.FIELD).getString("id"))) {
						throw new IOException("Unexpected transfer profile");
					}
					// Recovery can retry this commit even if key deletion already succeeded.
					VaultKeys.destroy(context, state.getJSONObject(VaultKeys.FIELD));
					state.remove(VaultKeys.FIELD);
					state.remove(PENDING);
					state.remove(INVENTORY_HASH);
					state.remove(APPLYING);
					state.remove(SEALED);
					state.remove(FINALIZING);
					state.put(CLEANUP, true);
					state.put("profile_generation", state.optLong("profile_generation") + 1);
					return null;
				});
				trace.finish("ok", "");
			} else {
				trace.finish("ok", "pending_profile=false");
			}
			trace.start("cleanup");
			if (SecurityStore.update(context, state -> state.optBoolean(CLEANUP))) {
				progress.begin(VaultProgress.Phase.CLEANUP);
				for (File old : List.of(new File(context.getFilesDir(), "vault-archives-v1"),
						new File(context.getCacheDir(), "vault-v1"),
						new File(context.getNoBackupFilesDir(), "vault-import-inventory-v1"),
						new File(context.getNoBackupFilesDir(), "vault-import-inventory-v1.bak"),
						new File(context.getNoBackupFilesDir(), "vault-history-v1.db"),
						new File(context.getNoBackupFilesDir(), "vault-history-v1.db-journal"),
						new File(context.getNoBackupFilesDir(), "vault-history-v1.db-wal"),
						new File(context.getNoBackupFilesDir(), "vault-history-v1.db-shm"), root)) {
					PrivacyResetFiles.delete(old);
				}
				SecurityStore.update(context, state -> { state.remove(CLEANUP); return null; });
			}
			trace.finish("ok", "recovery_complete=true");
		} catch (IOException e) {
			trace.failed(e);
			throw e;
		} catch (RuntimeException e) {
			trace.failed(e);
			throw new IOException("Vault transfer interrupted", e);
		}
	}
}
