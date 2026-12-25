package com.mishiranu.dashchan.content.security;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.util.AtomicFile;
import chan.util.DataFile;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.LocalArchiveManager;
import com.mishiranu.dashchan.content.Preferences;
import java.io.*;
import java.util.*;

/** Strict, read-only SAF inventory. Do not reuse the interactive file picker's
 * "no result" fallback, or change the configured tree when a provider is offline. */
final class VaultImport {
	private VaultImport() {}
	private record Entry(String id, String name, boolean directory, long size, long modified) {}
	private static final String[] COLUMNS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
			Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED};
	static final class Report {
		final VaultProgress progress = new VaultProgress(VaultProgress.Phase.protecting(ProfileVault.stage()));
		final ArrayList<String> items = new ArrayList<>();
		int copied, verified, skipped;
		int state = R.string.vault_import_wait;
		String current;
		byte[] proposedInventory;
		void copied(String name, boolean existing) {
			if (existing) verified++; else copied++;
			items.add((existing ? "= " : "+ ") + display(name));
			current = null;
		}
		void skip(String name) { skipped++; items.add("− " + display(name)); }
		private static String display(String value) {
			return value.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ");
		}
		String page(Context context, int start) {
			StringBuilder result = new StringBuilder(context.getString(state));
			result.append("\n\n").append(context.getString(R.string.vault_counts, copied, verified, skipped));
			if (current != null) result.append("\n! ").append(display(current));
			for (int i = start; i < Math.min(start + 16, items.size()); i++) result.append('\n').append(items.get(i));
			return result.toString();
		}
	}
	private static Uri selected(Context context) {
		String configured = Preferences.PREFERENCES.getString(Preferences.KEY_DOWNLOAD_URI_TREE, null);
		if (configured != null && !configured.isEmpty()) return Uri.parse(configured);
		return Preferences.getDownloadUriTree(context);
	}
	static String identity(Context context) throws IOException { return identity(selected(context)); }
	private static String identity(Uri uri) throws IOException {
		return uri == null ? "none" : SecurityStore.encode(VaultStreams.sha256().digest(VaultKeys.bytes(uri.toString())));
	}
	static void checkCursor(Cursor cursor) throws IOException {
		if (cursor == null) throw new IOException("Missing provider result");
		Bundle extras = cursor.getExtras();
		// Providers can return an error message. Only an explicit false flag clears a present error extra.
		if (extras != null && (extras.getBoolean(DocumentsContract.EXTRA_LOADING)
				|| extras.containsKey(DocumentsContract.EXTRA_ERROR) && extras.getBoolean(DocumentsContract.EXTRA_ERROR, true)))
			throw new IOException("Provider results incomplete");
	}
	private static List<Entry> children(Context context, Uri tree, String parent) throws IOException {
		Uri query = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
		ArrayList<Entry> entries = new ArrayList<>();
		HashSet<String> seen = new HashSet<>();
		try (Cursor cursor = context.getContentResolver().query(query, COLUMNS, null, null, null)) {
			checkCursor(cursor);
			int expected = cursor.getCount();
			while (cursor.moveToNext()) {
				String id = cursor.getString(0), name = cursor.getString(1), type = cursor.getString(2);
				if (id == null || id.isEmpty() || type == null || !DataFile.isValidSegment(name)
						|| name.contains("/") || name.contains("\\") || name.indexOf(0) >= 0 || !seen.add(name))
					throw new IOException("Ambiguous provider entry");
				entries.add(new Entry(id, name, Document.MIME_TYPE_DIR.equals(type),
						cursor.isNull(3) ? -1 : cursor.getLong(3), cursor.isNull(4) ? -1 : cursor.getLong(4)));
			}
			checkCursor(cursor);
			if (entries.size() != expected) throw new IOException("Incomplete provider inventory");
		}
		return entries;
	}
	private static Entry archive(Context context, Uri tree) throws IOException {
		Entry found = null;
		for (Entry row : children(context, tree, DocumentsContract.getTreeDocumentId(tree))) {
			if (!LocalArchiveManager.DIRECTORY_ARCHIVE.equalsIgnoreCase(row.name)) continue;
			if (found != null || !row.directory) throw new IOException("Ambiguous archive directory");
			found = row;
		}
		return found;
	}
	private static boolean manifest(String name) {
		return name.toLowerCase(Locale.ROOT).matches(".+\\.(zip|json|html|htm)");
	}
	private static void inventory(Context context, Uri tree, Entry folder, String path, int depth,
			Map<String, Entry> files, Set<String> visited, Report report) throws IOException {
		if (depth > 4 || !visited.add(folder.id)) throw new IOException("Cyclic or deep archive tree");
		List<Entry> list = children(context, tree, folder.id);
		HashSet<String> families = new HashSet<>();
		if (depth == 0) for (Entry file : list) if (!file.directory && manifest(file.name)) {
			String base = file.name.substring(0, file.name.lastIndexOf('.'));
			families.add(base);
			families.add(base.replaceFirst("_[0-9]+$", ""));
		}
		for (Entry entry : list) {
			String relative = path + entry.name;
			if (depth == 0 && !(entry.directory ? families.contains(entry.name) : manifest(entry.name))) {
				if (report != null) report.skip(relative);
			} else if (entry.directory) {
				inventory(context, tree, entry, relative + "/", depth + 1, files, visited, report);
			} else if (files.put(relative, entry) != null) throw new IOException("Duplicate path");
		}
	}

	private static final int INVENTORY_LIMIT = 16 * 1024 * 1024;
	private record Inventory(String tree, String folder, Map<String, Entry> files) {}

	private static byte[] encodeInventory(Inventory inventory) throws IOException {
		var bytes = new java.io.ByteArrayOutputStream();
		try (var out = new java.io.DataOutputStream(bytes)) {
			out.writeInt(2);
			out.writeUTF(inventory.tree);
			out.writeUTF(inventory.folder);
			out.writeInt(inventory.files.size());
			for (var pair : inventory.files.entrySet()) {
				Entry entry = pair.getValue();
				out.writeUTF(pair.getKey());
				out.writeUTF(entry.id);
				out.writeLong(entry.size);
				out.writeLong(entry.modified);
			}
		}
		if (bytes.size() > INVENTORY_LIMIT - 1024) throw new IOException("Archive inventory too large");
		return bytes.toByteArray();
	}

	private static Inventory decodeInventory(byte[] data) throws IOException {
		try (var input = new java.io.DataInputStream(new java.io.ByteArrayInputStream(data))) {
			if (input.readInt() != 2) throw new IOException("Unknown archive inventory version");
			String tree = input.readUTF();
			String folder = input.readUTF();
			int count = input.readInt();
			if (count < 0 || count > data.length / 20) throw new IOException("Invalid archive inventory count");
			Map<String, Entry> files = new TreeMap<>();
			for (int i = 0; i < count; i++) {
				String path = input.readUTF();
				String name = path.substring(path.lastIndexOf('/') + 1);
				if (files.put(path, new Entry(input.readUTF(), name, false, input.readLong(), input.readLong())) != null) {
					throw new IOException("Duplicate inventory path");
				}
			}
			if (input.read() != -1) throw new IOException("Unexpected inventory data");
			return new Inventory(tree, folder, files);
		}
	}

	private static byte[] legacyFingerprint(Inventory inventory) throws IOException {
		var digest = VaultStreams.sha256();
		var fields = java.nio.ByteBuffer.allocate(Long.BYTES);
		for (String value : new String[]{inventory.tree, inventory.folder}) {
			byte[] bytes = VaultKeys.bytes(value);
			digest.update(fields.putLong(0, bytes.length).array());
			digest.update(bytes);
		}
		for (var row : inventory.files.entrySet()) {
			Entry entry = row.getValue();
			for (String value : new String[]{row.getKey(), entry.id}) {
				byte[] bytes = VaultKeys.bytes(value);
				digest.update(fields.putLong(0, bytes.length).array());
				digest.update(bytes);
			}
			digest.update(fields.putLong(0, entry.size).array());
			digest.update(fields.putLong(0, entry.modified).array());
		}
		return digest.digest();
	}

	private static boolean verifyInventory(Context context, VaultKeys.Session lease, Inventory current,
			Set<String> alreadyCopied, Report report, byte[] confirmedProposal) throws IOException {
		String purpose = "archive-import-inventory/" + lease.id;
		File base = new File(context.getNoBackupFilesDir(), "vault-import-inventory-v1");
		AtomicFile record = new AtomicFile(base);
		byte[] proposed = encodeInventory(current);
		byte[] proposalToken = VaultStreams.sha256().digest(proposed);
		byte[] saved = base.exists() || new File(base.getPath() + ".bak").exists()
				? ProfileVault.decodeProtected(purpose, SecurityStateCodec.read(record, INVENTORY_LIMIT)) : null;
		Inventory previous = saved != null && saved.length != 32 ? decodeInventory(saved) : null;
		if (previous != null && previous.equals(current)) return true;
		boolean sameLegacy = saved != null && saved.length == 32
				&& java.security.MessageDigest.isEqual(saved, legacyFingerprint(current));
		boolean changed = previous != null || saved != null && !sameLegacy
				|| !current.files.keySet().containsAll(alreadyCopied);
		if (changed && (confirmedProposal == null || !java.security.MessageDigest.isEqual(confirmedProposal, proposalToken))) {
			report.state = previous != null ? R.string.vault_inventory_changed : R.string.vault_inventory_legacy_changed;
			report.proposedInventory = proposalToken;
			if (previous != null) {
				for (String path : previous.files.keySet()) {
					if (!current.files.containsKey(path)) report.items.add("- " + Report.display(path));
				}
				for (var pair : current.files.entrySet()) {
					Entry old = previous.files.get(pair.getKey());
					if (old == null) report.items.add("+ " + Report.display(pair.getKey()));
					else if (!old.equals(pair.getValue())) report.items.add("~ " + Report.display(pair.getKey()));
				}
			} else {
				for (String path : new java.util.TreeSet<>(alreadyCopied)) {
					if (!current.files.containsKey(path)) report.items.add("- " + Report.display(path));
				}
			}
			return false;
		}
		byte[] sealed = ProfileVault.encodeProtected(purpose, proposed);
		FileOutputStream output = record.startWrite();
		try {
			output.write(sealed);
			record.finishWrite(output);
		} catch (IOException | RuntimeException e) { record.failWrite(output); throw e; }
		VaultStreams.sync(base.getParentFile());
		if (!java.util.Arrays.equals(sealed, SecurityStateCodec.read(record, INVENTORY_LIMIT))) {
			throw new IOException("Archive inventory write failed");
		}
		return true;
	}

	static boolean run(Context context, String expected, Report report, VaultKeys.Session lease, byte[] confirmedProposal)
			throws IOException {
		report.state = R.string.vault_tree_error;
		for (String extra : Preferences.getLocalArchiveUriTrees()) {
			String name = Uri.parse(extra).getLastPathSegment();
			report.skip("SAF · " + (name == null ? "…" : name));
		}
		Uri tree = selected(context);
		if (!identity(tree).equals(expected)) throw new IOException("Archive source changed");
		VaultArchive root = VaultArchive.importDirectory(lease);
		Map<String, Entry> files = new TreeMap<>();
		Entry folder = tree == null ? null : archive(context, tree);
		if (folder != null) inventory(context, tree, folder, "", 0, files, new HashSet<>(), report);
		Set<String> previous = new HashSet<>();
		root.collectImported(previous, "", 0);
		Inventory snapshot = new Inventory(expected, folder != null ? folder.id : "", files);
		if (!verifyInventory(context, lease, snapshot, previous, report, confirmedProposal)) return false;
		if (folder == null) {
			if (tree != null && archive(context, tree) != null || !identity(context).equals(expected)) {
				throw new IOException("Archive tree changed");
			}
			report.state = tree == null ? R.string.vault_tree_none : R.string.vault_tree_missing;
			return true;
		}
		long total = 0;
		for (Entry row : files.values()) total = VaultProgress.addSize(total, row.size);
		report.progress.totals(files.size(), total);
		for (Map.Entry<String, Entry> file : files.entrySet()) {
			if (Thread.currentThread().isInterrupted() || ProfileVault.require() != lease) throw new InterruptedIOException();
			Entry row = file.getValue();
			report.current = file.getKey();
			Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, row.id);
			boolean existing;
			try (InputStream input = context.getContentResolver().openInputStream(uri)) {
				if (input == null) throw new IOException("Cannot read archive file");
				existing = root.importFile(file.getKey(), input, row.size, row.modified, report.progress);
			}
			report.copied(file.getKey(), existing);
			report.progress.file();
		}
		report.progress.begin(VaultProgress.Phase.ARCHIVE_CHECK);
		Map<String, Entry> second = new TreeMap<>();
		Entry after = archive(context, tree);
		if (after == null || !after.id.equals(folder.id) || !identity(context).equals(expected))
			throw new IOException("Archive tree changed");
		inventory(context, tree, after, "", 0, second, new HashSet<>(), null);
		if (!files.equals(second)) throw new IOException("Inventory changed during import");
		report.state = files.isEmpty() ? R.string.vault_tree_empty : R.string.vault_tree_finished;
		return true;
	}
}
