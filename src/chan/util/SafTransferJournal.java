package chan.util;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.HashSet;

/** Owns only the exact temporary documents and uniquely named, unpublished copies it created. */
final class SafTransferJournal {
	private SafTransferJournal() {}
	private static final HashSet<String> active = new HashSet<>();
	private static final String RENAME = "rename:";
	private static final String[] CHILD = {DocumentsContract.Document.COLUMN_DOCUMENT_ID,
			DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE};
	private static final String[] NAME = {DocumentsContract.Document.COLUMN_DISPLAY_NAME};

	private static SharedPreferences preferences(Context context) {
		return context.getSharedPreferences(DataFile.TRANSFER_PREFERENCES, Context.MODE_PRIVATE);
	}

	static synchronized void start(Context context, Uri uri, String name) throws IOException {
		String key = uri.toString();
		if (!preferences(context).edit().putString(key, name).commit()) {
			throw new IOException("Cannot register download temporary file");
		}
		active.add(key);
	}

	static boolean isUnpublishedExportName(String name) {
		return name.matches(".* \\(slooop-export-[0-9a-f]{32}\\)\\.zip");
	}

	static synchronized void startRename(Context context, Uri temporary, Uri directory, String name) throws IOException {
		if (!isUnpublishedExportName(name) || !preferences(context).edit()
				.putString(RENAME + temporary, directory + "\n" + name).commit()) {
			throw new IOException("Cannot register archive rename");
		}
	}

	static synchronized void completeRename(Context context, Uri temporary) throws IOException {
		String key = temporary.toString();
		if (!preferences(context).edit().remove(RENAME + key).remove(key).commit()) {
			throw new IOException("Cannot confirm archive rename");
		}
		active.remove(key);
	}

	static synchronized void finishRename(Context context, Uri temporary, boolean removed) {
		String key = temporary.toString();
		if (removed) preferences(context).edit().remove(RENAME + key).remove(key).commit();
		active.remove(key);
	}

	static synchronized void completeExport(Context context, Uri uri) throws IOException {
		String key = uri.toString();
		if (!preferences(context).edit().remove(key).commit()) throw new IOException("Cannot confirm archive export");
		active.remove(key);
	}

	static synchronized void finish(Context context, Uri uri, boolean remove) {
		String key = uri.toString();
		active.remove(key);
		if (remove) preferences(context).edit().remove(key).commit();
	}

	private static synchronized void recoverRename(Context context, String key, String value) {
		SharedPreferences state = preferences(context);
		if (active.contains(key.substring(RENAME.length())) || !value.equals(state.getString(key, null))) return;
		int separator = value.indexOf('\n');
		if (separator <= 0) return;
		Uri directory = Uri.parse(value.substring(0, separator));
		String name = value.substring(separator + 1);
		if (!DocumentsContract.isDocumentUri(context, directory) || !isUnpublishedExportName(name)) return;
		ContentResolver resolver = context.getContentResolver();
		Uri match = null;
		try (Cursor cursor = resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(directory,
				DocumentsContract.getDocumentId(directory)), CHILD, null, null, null)) {
			if (unavailable(cursor)) return;
			while (cursor.moveToNext()) {
				if (name.equals(cursor.getString(1))) {
					if (match != null || DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2))) return;
					match = DocumentsContract.buildDocumentUriUsingTree(directory, cursor.getString(0));
				}
			}
			if (match == null || DocumentsContract.deleteDocument(resolver, match)) {
				state.edit().remove(key).commit();
			}
		} catch (FileNotFoundException | RuntimeException ignored) {
			// Retry when the selected folder and its permissions are available again.
		}
	}

	private static boolean unavailable(Cursor cursor) {
		return cursor == null || cursor.getExtras() != null
				&& (cursor.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING)
				|| cursor.getExtras().containsKey(DocumentsContract.EXTRA_ERROR)
				&& cursor.getExtras().getBoolean(DocumentsContract.EXTRA_ERROR, true));
	}

	static void recover(Context context) {
		Context application = context.getApplicationContext();
		ContentResolver resolver = application.getContentResolver();
		SharedPreferences state = preferences(application);
		for (var entry : state.getAll().entrySet()) {
			if (entry.getKey().startsWith(RENAME) && entry.getValue() instanceof String rename) {
				recoverRename(application, entry.getKey(), rename);
			}
		}
		for (var entry : state.getAll().entrySet()) {
			if (entry.getKey().startsWith(RENAME) || !(entry.getValue() instanceof String name) || !name.startsWith(".slooop-transfer-") && !isUnpublishedExportName(name)) continue;
			String key = entry.getKey();
			Uri uri = Uri.parse(key);
			synchronized (SafTransferJournal.class) {
				if (active.contains(key) || !name.equals(state.getString(key, null))) continue;
				try {
					if (!DocumentsContract.isDocumentUri(application, uri)) continue;
					boolean exists;
					String actual;
					try (Cursor cursor = resolver.query(uri, NAME, null, null, null)) {
						if (unavailable(cursor)) continue;
						exists = cursor.moveToFirst();
						actual = exists ? cursor.getString(0) : null;
					}
					// Only the registered name can be removed. A provider can retain or
					// recycle the document URI after it has published or deleted the file.
					if (!exists || !name.equals(actual) || DocumentsContract.deleteDocument(resolver, uri)) {
						state.edit().remove(key).commit();
					}
				} catch (FileNotFoundException | RuntimeException e) {
					// Keep the entry if permission or a removable provider is temporarily unavailable.
				}
			}
		}
	}
}
