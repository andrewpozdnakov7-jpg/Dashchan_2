package com.mishiranu.dashchan.content.database;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.CancellationSignal;
import com.mishiranu.dashchan.content.DataRetention;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.security.ProfileVault.HistoryAccess;
import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Separate from common.db and its portable backup. SQLite sees only opaque IDs and sealed records. */
final class VaultHistory {
	private static final String TABLE = "visits";

	record Visit(long rowId, String site, String board, String thread, long time, String title) {}
	record Snapshot(List<Visit> visits, long oldest, boolean expired) {}

	static SQLiteDatabase open() {
		File file = new File(MainApplication.getInstance().getNoBackupFilesDir(), "vault-history-v1.db");
		SQLiteDatabase database = SQLiteDatabase.openOrCreateDatabase(file, null);
		try {
			database.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE +
					" (token TEXT PRIMARY KEY NOT NULL, data BLOB NOT NULL)");
			return database;
		} catch (RuntimeException e) {
			database.close();
			throw e;
		}
	}

	static String token(HistoryAccess access, String site, String board, String thread) throws IOException {
		return access.token(site.length() + ":" + site + board.length() + ":" + board + thread);
	}

	private static Visit read(HistoryAccess access, long rowId, String token, byte[] sealed) throws IOException {
		byte[] clear = access.open(token, sealed);
		try {
			JSONArray value = new JSONArray(new String(clear, StandardCharsets.UTF_8));
			if (value.length() != 5) throw new IOException("Invalid history record");
			return new Visit(rowId, value.getString(0), value.getString(1), value.getString(2),
					value.getLong(3), value.isNull(4) ? null : value.getString(4));
		} catch (JSONException e) {
			throw new IOException("Invalid history record", e);
		} finally {
			Arrays.fill(clear, (byte) 0);
		}
	}

	static Visit find(SQLiteDatabase database, HistoryAccess access, String token) throws IOException {
		try (Cursor rows = database.rawQuery("SELECT rowid, data FROM " + TABLE + " WHERE token=?",
				new String[]{token})) {
			return rows.moveToFirst() ? read(access, rows.getLong(0), token, rows.getBlob(1)) : null;
		}
	}

	static void write(SQLiteDatabase database, HistoryAccess access, String token, Visit visit) throws IOException {
		byte[] clear = new JSONArray().put(visit.site).put(visit.board).put(visit.thread).put(visit.time)
				.put(visit.title != null ? visit.title : JSONObject.NULL).toString().getBytes(StandardCharsets.UTF_8);
		byte[] sealed;
		try {
			sealed = access.seal(token, clear);
		} finally {
			Arrays.fill(clear, (byte) 0);
		}
		ContentValues values = new ContentValues(2);
		values.put("data", sealed);
		if (database.update(TABLE, values, "token=?", new String[]{token}) == 0) {
			values.put("token", token);
			database.insertOrThrow(TABLE, null, values);
		}
	}

	static void remove(SQLiteDatabase database, String token) {
		database.delete(TABLE, "token=?", new String[]{token});
	}

	static boolean expired(Visit visit, DataRetention.Mode mode, long now) {
		return mode.hasExpiration() && (visit.time <= mode.cutoff(now) || visit.time > now);
	}

	static void validateTransfer(SQLiteDatabase database, HistoryAccess access, DataRetention.Mode mode) throws IOException {
		try (Cursor check = database.rawQuery("PRAGMA quick_check", null)) {
			if (!check.moveToFirst() || !"ok".equals(check.getString(0))) throw new IOException("Invalid history snapshot");
		}
		try (Cursor rows = database.rawQuery("SELECT rowid, token, data FROM " + TABLE, null)) {
			java.util.HashSet<String> identities = new java.util.HashSet<>();
			long now = System.currentTimeMillis();
			while (rows.moveToNext()) {
				access.check();
				String token = rows.getString(1);
				Visit visit = read(access, rows.getLong(0), token, rows.getBlob(2));
				if (!expired(visit, mode, now) && (!token.equals(token(access, visit.site(), visit.board(), visit.thread()))
						|| !identities.add(token))) throw new IOException("Invalid history identity");
			}
		}
	}

	static Snapshot snapshot(SQLiteDatabase database, HistoryAccess access, DataRetention.Mode mode,
			boolean collect, CancellationSignal cancellation) throws IOException {
		long now = System.currentTimeMillis();
		long oldest = Long.MAX_VALUE;
		ArrayList<Visit> visits = new ArrayList<>();
		ArrayList<String> expired = new ArrayList<>();
		try (Cursor rows = database.rawQuery("SELECT rowid, token, data FROM " + TABLE, null, cancellation)) {
			int index = 0;
			while (rows.moveToNext()) {
				if ((index++ & 63) == 0) access.check();
				if (cancellation != null) cancellation.throwIfCanceled();
				String token = rows.getString(1);
				Visit visit = read(access, rows.getLong(0), token, rows.getBlob(2));
				if (expired(visit, mode, now)) {
					expired.add(token);
				} else {
					oldest = Math.min(oldest, visit.time);
					if (collect) visits.add(visit);
				}
			}
		}
		remove(database, access, expired);
		access.check();
		return new Snapshot(visits, oldest, !expired.isEmpty());
	}

	private static void remove(SQLiteDatabase database, HistoryAccess access, List<String> tokens) throws IOException {
		if (tokens.isEmpty()) return;
		database.beginTransaction();
		try {
			for (String token : tokens) remove(database, token);
			access.check();
			database.setTransactionSuccessful();
		} finally {
			database.endTransaction();
		}
	}

	static void clear(SQLiteDatabase database, HistoryAccess access, String site) throws IOException {
		if (site == null) {
			access.check();
			database.delete(TABLE, null, null);
		} else {
			ArrayList<String> tokens = new ArrayList<>();
			try (Cursor rows = database.rawQuery("SELECT rowid, token, data FROM " + TABLE, null)) {
				int index = 0;
				while (rows.moveToNext()) {
					if ((index++ & 63) == 0) access.check();
					String token = rows.getString(1);
					if (site.equals(read(access, rows.getLong(0), token, rows.getBlob(2)).site)) tokens.add(token);
				}
			}
			remove(database, access, tokens);
		}
	}

	/** Replaying an interrupted migration preserves whichever visit is newer. */
	static void transfer(SQLiteDatabase legacy, HistoryAccess access,
			java.util.function.BiConsumer<Integer, Integer> onRows) throws IOException {
		try (SQLiteDatabase database = open()) {
			database.beginTransaction();
			try (Cursor rows = legacy.rawQuery("SELECT rowid, chan_name, board_name, thread_number, time, title" +
					" FROM history", null)) {
				int index = 0;
				int total = rows.getCount();
				onRows.accept(0, total);
				while (rows.moveToNext()) {
					if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
					if ((index++ & 63) == 0) access.check();
					Visit visit = new Visit(rows.getLong(0), rows.getString(1), rows.getString(2),
							rows.getString(3), rows.getLong(4), rows.getString(5));
					String token = token(access, visit.site, visit.board, visit.thread);
					Visit previous = find(database, access, token);
					if (previous == null || previous.time < visit.time) {
						write(database, access, token, visit);
						Visit verified = find(database, access, token);
						if (verified == null || !new Visit(verified.rowId, visit.site, visit.board,
								visit.thread, visit.time, visit.title).equals(verified)) {
							throw new IOException("History migration verification failed");
						}
					}
					if ((index & 31) == 0 || index == total) onRows.accept(index, total);
				}
				access.check();
				database.setTransactionSuccessful();
			} finally {
				database.endTransaction();
			}
		}
	}

	private VaultHistory() {}
}
