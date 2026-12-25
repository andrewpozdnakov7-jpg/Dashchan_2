package com.mishiranu.dashchan.content.translation;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.util.LruCache;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.content.DataRetention;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.RetentionExpiry;
import com.mishiranu.dashchan.content.security.ProfileVault;
import com.mishiranu.dashchan.content.security.PrivacyResetFiles;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executor;

/** Worker-confined, disposable cache. Not part of backups or the browser's private mode. */
final class TranslationCache {
	private static final long MAX_BYTES = 64L * 1024 * 1024;
	private static final long MAX_AGE = 90L * 24 * 60 * 60 * 1000;
	private static final int MAX_ENTRY_BYTES = 512 * 1024;
	private static final int MAX_MEMORY_BYTES = 8 * 1024 * 1024;
	private SQLiteDatabase database;
	private DataRetention.Mode previousMode;
	private final RetentionExpiry expiry;

	TranslationCache(Executor executor) {
		expiry = new RetentionExpiry(() -> executor.execute(this::refreshRetention));
	}

	private record MemoryEntry(Result result, int bytes) {}
	private final LruCache<String, MemoryEntry> memory = new LruCache<>(MAX_MEMORY_BYTES) {
		@Override
		protected int sizeOf(String key, MemoryEntry entry) { return entry.bytes(); }
	};

	static final class Result {
		final String subject;
		final String html;
		Result(String subject, String html) {
			this.subject = subject;
			this.html = html;
		}
	}

	private static final String DB_NAME = "translation-cache-v1.db";

	void clearDiskForVault() throws IOException {
		expiry.cancel();
		memory.evictAll();
		if (database != null) {
			database.close();
			database = null;
		}
		PrivacyResetFiles.clearChildren(MainApplication.getInstance().getNoBackupFilesDir(),
				name -> !name.equals(DB_NAME) && !name.startsWith(DB_NAME + "-"));
	}

	private SQLiteDatabase database() {
		if (ProfileVault.enabled()) throw new IllegalStateException("Vault uses memory-only translations");
		if (database == null) {
			SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(new File(
					MainApplication.getInstance().getNoBackupFilesDir(), "translation-cache-v1.db"), null);
			try {
				db.execSQL("CREATE TABLE IF NOT EXISTS translations (key TEXT PRIMARY KEY, subject TEXT NOT NULL, " +
						"html TEXT NOT NULL, bytes INTEGER NOT NULL, used INTEGER NOT NULL, created INTEGER NOT NULL)");
				db.execSQL("CREATE INDEX IF NOT EXISTS translations_used ON translations(used)");
				database = db;
			} finally {
				if (database != db) db.close();
			}
		}
		return database;
	}

	private DataRetention.Mode mode() {
		DataRetention.Mode mode = DataRetention.get(DataRetention.Category.TRANSLATIONS);
		if (ProfileVault.enabled() && mode.usesDisk()) mode = DataRetention.Mode.MEMORY_ONLY;
		if (mode != previousMode) {
			expiry.cancel();
			memory.evictAll();
			if (!mode.usesDisk() && database != null) {
				database.close();
				database = null;
			}
			previousMode = mode;
		}
		return mode;
	}

	private void removeExpired(SQLiteDatabase db, DataRetention.Mode mode, long now) {
		if (mode.hasExpiration()) {
			db.delete("translations", "created<=? OR created>?",
					new String[] {Long.toString(mode.cutoff(now)), Long.toString(now)});
			long oldest = DatabaseUtils.longForQuery(db, "SELECT COALESCE(MIN(created),0) FROM translations", null);
			if (oldest > 0L) expiry.schedule(oldest + mode.lifetimeMillis);
		}
	}

	void refreshRetention() {
		try {
			DataRetention.Mode mode = mode();
			if (mode.hasExpiration() && (database != null || new File(MainApplication.getInstance().getNoBackupFilesDir(),
					"translation-cache-v1.db").isFile())) {
				removeExpired(database(), mode, System.currentTimeMillis());
			}
		} catch (RuntimeException e) {
			TranslationDiagnostics.error("cache", "expiry_failed", "type", e.getClass().getSimpleName());
		}
	}

	String key(String scope, TranslationEngine engine, TranslationModel.Direction direction, String subject, String html) {
		String packageName = engine == TranslationEngine.GOOGLE ? "io.dashchan2.addon.googletranslate"
				: engine == TranslationEngine.GEMINI_NANO ? "com.google.android.aicore" : null;
		long packageVersion = 0;
		if (packageName != null) {
			try {
				packageVersion = MainApplication.getInstance().getPackageManager()
						.getPackageInfo(packageName, 0).getLongVersionCode();
			} catch (android.content.pm.PackageManager.NameNotFoundException | SecurityException ignored) {}
		}
		return TranslationCacheKey.create("html-v1", scope, engine.getCacheKey(direction),
				Integer.toString(BuildConfig.VERSION_CODE), Long.toString(packageVersion), subject, html);
	}

	Result get(String key) {
		try {
			DataRetention.Mode mode = mode();
			if (!mode.usesDisk()) {
				MemoryEntry entry = memory.get(key);
				return entry != null ? entry.result() : null;
			}
			long now = System.currentTimeMillis();
			SQLiteDatabase db = database();
			removeExpired(db, mode, now);
			try (Cursor cursor = db.query("translations", new String[] {"subject", "html", "created"},
					"key=?", new String[] {key}, null, null, null)) {
				if (!cursor.moveToFirst()) return null;
				if (now - cursor.getLong(2) > MAX_AGE) {
					TranslationDiagnostics.log("cache", "expired");
					db.delete("translations", "key=?", new String[] {key});
					return null;
				}
				Result result = new Result(cursor.getString(0), cursor.getString(1));
				ContentValues values = new ContentValues();
				values.put("used", now);
				db.update("translations", values, "key=?", new String[] {key});
				return result;
			}
		} catch (RuntimeException e) {
			TranslationDiagnostics.error("cache", "read_failed", "type", e.getClass().getSimpleName());
			return null; // Cache failure must not prevent translation.
		}
	}

	void put(String key, String subject, String html) {
		if (html == null) return;
		subject = subject != null ? subject : "";
		long bytes = (long) subject.getBytes(StandardCharsets.UTF_8).length + html.getBytes(StandardCharsets.UTF_8).length;
		if (bytes > MAX_ENTRY_BYTES) {
			TranslationDiagnostics.log("cache", "write_skipped", "reason", "entry_too_large", "bytes", bytes);
			return;
		}
		try {
			DataRetention.Mode mode = mode();
			if (!mode.usesDisk()) {
				// Account for both the key and UTF-16 strings retained on the Java heap.
				int memoryBytes = 2 * (key.length() + subject.length() + html.length()) + 160;
				memory.put(key, new MemoryEntry(new Result(subject, html), memoryBytes));
				return;
			}
			SQLiteDatabase db = database();
			long now = System.currentTimeMillis();
			db.beginTransaction();
			try {
				ContentValues values = new ContentValues();
				values.put("key", key);
				values.put("subject", subject);
				values.put("html", html);
				values.put("bytes", bytes);
				values.put("used", now);
				values.put("created", now);
				if (db.insertWithOnConflict("translations", null, values, SQLiteDatabase.CONFLICT_REPLACE) == -1L) {
					throw new IllegalStateException("Translation cache insert failed");
				}
				db.delete("translations", "created<?", new String[] {Long.toString(now - MAX_AGE)});
				removeExpired(db, mode, now);
				db.execSQL("DELETE FROM translations WHERE key IN (SELECT key FROM translations ORDER BY used DESC LIMIT -1 OFFSET 10000)");
				long total = DatabaseUtils.longForQuery(db, "SELECT COALESCE(SUM(bytes),0) FROM translations", null);
				if (total > MAX_BYTES) {
					try (Cursor cursor = db.query("translations", new String[] {"key", "bytes"}, null, null, null, null, "used ASC")) {
						while (total > MAX_BYTES && cursor.moveToNext()) {
							total -= cursor.getLong(1);
							db.delete("translations", "key=?", new String[] {cursor.getString(0)});
						}
					}
				}
				db.setTransactionSuccessful();
			} finally {
				db.endTransaction();
			}
			TranslationDiagnostics.log("cache", "write_ok", "bytes", bytes);
		} catch (RuntimeException e) {
			TranslationDiagnostics.error("cache", "write_failed", "type", e.getClass().getSimpleName());
		}
	}

	boolean clear() {
		if (ProfileVault.enabled()) {
			try {
				clearDiskForVault();
				return true;
			} catch (IOException | RuntimeException e) {
				TranslationDiagnostics.error("cache", "clear_failed", "type", e.getClass().getSimpleName());
				return false;
			}
		}
		expiry.cancel();
		memory.evictAll();
		if (database == null && !new File(MainApplication.getInstance().getNoBackupFilesDir(),
				"translation-cache-v1.db").isFile()) return true;
		try {
			SQLiteDatabase db = database();
			DatabaseUtils.longForQuery(db, "PRAGMA secure_delete=ON", null);
			db.delete("translations", null, null);
			db.execSQL("VACUUM");
			TranslationDiagnostics.log("cache", "cleared");
			return true;
		} catch (RuntimeException e) {
			TranslationDiagnostics.error("cache", "clear_failed", "type", e.getClass().getSimpleName());
			return false;
		}
	}
}
