package com.mishiranu.dashchan.content.security;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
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
		final ArrayList<String> items = new ArrayList<>();
		int copied, verified, skipped;
		int state = R.string.vault_import_wait;
		String current;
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
		if (extras != null && (extras.getBoolean(DocumentsContract.EXTRA_LOADING)
				|| extras.containsKey(DocumentsContract.EXTRA_ERROR) && !Boolean.FALSE.equals(extras.get(DocumentsContract.EXTRA_ERROR))))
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
	static void run(Context context, String expected, Report report, VaultKeys.Session lease) throws IOException {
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
		if (!files.keySet().containsAll(previous)) throw new IOException("Previous import source is incomplete");
		if (folder == null) {
			report.state = tree == null ? R.string.vault_tree_none : R.string.vault_tree_missing;
			return;
		}
		for (Map.Entry<String, Entry> file : files.entrySet()) {
			if (Thread.currentThread().isInterrupted() || ProfileVault.require() != lease) throw new InterruptedIOException();
			Entry row = file.getValue();
			report.current = file.getKey();
			Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, row.id);
			boolean existing;
			try (InputStream input = context.getContentResolver().openInputStream(uri)) {
				if (input == null) throw new IOException("Cannot read archive file");
				existing = root.importFile(file.getKey(), input, row.size, row.modified);
			}
			report.copied(file.getKey(), existing);
		}
		Map<String, Entry> second = new TreeMap<>();
		Entry after = archive(context, tree);
		if (after == null || !after.id.equals(folder.id) || !identity(context).equals(expected))
			throw new IOException("Archive tree changed");
		inventory(context, tree, after, "", 0, second, new HashSet<>(), null);
		if (!files.equals(second)) throw new IOException("Inventory changed during import");
		report.state = files.isEmpty() ? R.string.vault_tree_empty : R.string.vault_tree_finished;
	}
}
