package com.mishiranu.dashchan.content.database;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import com.mishiranu.dashchan.content.model.PostNumber;
import com.mishiranu.dashchan.content.security.ProfileVault;
import java.io.IOException;
import java.util.Arrays;

/** Per-record protection. Do not feed encrypted records into the post-diff hasher.
 * Column identities stay visible to SQLite, including the composite primary key. */
final class ProtectedPosts {
	private ProtectedPosts() {}
	private static String purpose(PagesDatabase.ThreadKey key, PostNumber post) {
		return "pages/" + key.chanName.length() + ":" + key.chanName + key.boardName.length() + ":" + key.boardName
				+ key.threadNumber.length() + ":" + key.threadNumber + (post == null ? "/meta" : "/" + post.major + "." + post.minor);
	}
	static byte[] read(PagesDatabase.ThreadKey key, PostNumber number, byte[] input) throws IOException {
		if (!ProfileVault.enabled() || input == null) return input;
		if (ProfileVault.pagesBlocked()) throw new IOException("Protected posts are migrating");
		return ProfileVault.decode(purpose(key, number), input);
	}
	static byte[] readWindow(PagesDatabase.ThreadKey key, PostNumber number, byte[] input) {
		try { return read(key, number, input); }
		catch (IOException e) { throw new ProfileVault.PageUnavailableException(e); }
	}
	static byte[] write(PagesDatabase.ThreadKey key, PostNumber number, byte[] input) throws IOException {
		if (!ProfileVault.enabled()) return input;
		if (ProfileVault.pagesBlocked()) throw new IOException("Protected posts are migrating");
		return ProfileVault.encode(purpose(key, number), input);
	}
	static byte[] bind(PagesDatabase.ThreadKey key, PostNumber number, byte[] input) {
		try { return write(key, number, input); }
		catch (IOException e) { throw new ProfileVault.PageUnavailableException(e); }
	}
	static void migrate(SQLiteDatabase db) throws IOException {
		if (!ProfileVault.enabled() || !ProfileVault.migrating()) throw new IOException("No migration in progress");
		String profile = ProfileVault.migrationId();
		db.beginTransaction();
		try {
			db.execSQL("CREATE TABLE IF NOT EXISTS vault_records_v1 (id INTEGER PRIMARY KEY, profile TEXT NOT NULL)");
			boolean committed;
			try (Cursor marker = db.rawQuery("SELECT profile FROM vault_records_v1 WHERE id=1", null)) {
				committed = marker.moveToFirst();
				if (committed && !profile.equals(marker.getString(0))) throw new IOException("Wrong page profile");
			}
			if (!committed) {
				transform(db, true, true);
				transform(db, false, true);
				db.execSQL("INSERT INTO vault_records_v1 (id, profile) VALUES (1, ?)", new Object[]{profile});
			}
			if (!profile.equals(ProfileVault.migrationId())) throw new IOException("Profile changed");
			db.setTransactionSuccessful();
		} finally { db.endTransaction(); }
		// Also authenticate persisted data on retries that find a previous commit.
		verifyRows(db, true);
		verifyRows(db, false);
		// Copy-on-write in SQLite may leave old pages behind. Rebuild and truncate WAL.
		db.execSQL("VACUUM");
		try (Cursor cursor = db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)) {
			if (!cursor.moveToFirst() || cursor.getInt(0) != 0) throw new IOException("Page checkpoint busy");
		}
	}
	private static void verifyRows(SQLiteDatabase db, boolean meta) throws IOException {
		String sql = meta ? "SELECT chan_name, board_name, thread_number, data FROM meta"
				: "SELECT chan_name, board_name, thread_number, data, post_number_major, post_number_minor FROM posts";
		try (Cursor rows = db.rawQuery(sql, null)) {
			while (rows.moveToNext()) {
				if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
				PagesDatabase.ThreadKey key = new PagesDatabase.ThreadKey(rows.getString(0), rows.getString(1), rows.getString(2));
				PostNumber n = meta ? null : new PostNumber(rows.getInt(4), rows.getInt(5));
				Arrays.fill(ProfileVault.decodeProtected(purpose(key, n), rows.getBlob(3)), (byte) 0);
			}
		}
	}
	static void validateTransfer(SQLiteDatabase copy) throws IOException {
		checkIntegrity(copy);
		verifyRows(copy, true);
		verifyRows(copy, false);
	}

	/** Only called on a private copy made by PagesDatabase, never on the active database. */
	static void unprotectCopy(SQLiteDatabase copy) throws IOException {
		copy.beginTransaction();
		try {
			transform(copy, true, false);
			transform(copy, false, false);
			copy.execSQL("DROP TABLE IF EXISTS vault_records_v1");
			copy.setTransactionSuccessful();
		} finally {
			copy.endTransaction();
		}
		checkIntegrity(copy);
	}

	private static void checkIntegrity(SQLiteDatabase copy) throws IOException {
		try (Cursor result = copy.rawQuery("PRAGMA quick_check", null)) {
			if (!result.moveToFirst() || !"ok".equals(result.getString(0))) {
				throw new IOException("Cannot verify copied thread database");
			}
		}
	}

	private static void transform(SQLiteDatabase db, boolean meta, boolean protect) throws IOException {
		String table = meta ? "meta" : "posts";
		String projection = "rowid, chan_name, board_name, thread_number, data"
				+ (meta ? "" : ", post_number_major, post_number_minor");
		long after = Long.MIN_VALUE;
		while (true) {
			int count = 0;
			try (Cursor cursor = db.rawQuery("SELECT " + projection + " FROM " + table
					+ " WHERE rowid > ? ORDER BY rowid LIMIT 128", new String[]{Long.toString(after)})) {
				while (cursor.moveToNext()) {
					if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
					after = cursor.getLong(0);
					PagesDatabase.ThreadKey key = new PagesDatabase.ThreadKey(cursor.getString(1), cursor.getString(2), cursor.getString(3));
					PostNumber n = meta ? null : new PostNumber(cursor.getInt(5), cursor.getInt(6));
					String aad = purpose(key, n);
					byte[] input = cursor.getBlob(4);
					byte[] output = protect ? ProfileVault.encodeProtected(aad, input)
							: ProfileVault.decodeProtected(aad, input);
					try {
						if (protect) {
							byte[] decoded = ProfileVault.decodeProtected(aad, output);
							try {
								if (!Arrays.equals(decoded, input)) throw new IOException("Page check failed");
							} finally { Arrays.fill(decoded, (byte) 0); }
						}
						ContentValues values = new ContentValues(1);
						values.put("data", output);
						if (db.update(table, values, "rowid=?", new String[]{Long.toString(after)}) != 1) {
							throw new IOException("Page migration interrupted");
						}
					} finally {
						Arrays.fill(input, (byte) 0);
						Arrays.fill(output, (byte) 0);
					}
					count++;
				}
			}
			if (count < 128) return;
		}
	}
}
