package com.mishiranu.dashchan.content.service;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.database.PagesDatabase;
import com.mishiranu.dashchan.content.model.Post;
import com.mishiranu.dashchan.util.NetworkActivityDiagnostics;
import java.util.concurrent.ConcurrentHashMap;

/** Independent of the page cache access timestamp. Both watcher entry points share this state. */
public final class WatcherScheduleStore {
	private static final class Holder {
		static final WatcherScheduleStore INSTANCE = new WatcherScheduleStore();
	}

	public static WatcherScheduleStore getInstance() { return Holder.INSTANCE; }

	private final ConcurrentHashMap<PagesDatabase.ThreadKey, WatcherSchedule.State> states = new ConcurrentHashMap<>();
	private final java.util.Set<PagesDatabase.ThreadKey> inFlight = ConcurrentHashMap.newKeySet();
	private final Object leaseLock = new Object();
	private final SQLiteOpenHelper helper = new SQLiteOpenHelper(MainApplication.getInstance(),
			"watcher-schedule.db", null, 1) {
		@Override public void onCreate(SQLiteDatabase db) {
			db.execSQL("CREATE TABLE schedule (chan TEXT NOT NULL, board TEXT NOT NULL, thread TEXT NOT NULL, "
					+ "last_post INTEGER NOT NULL, last_attempt INTEGER NOT NULL, last_success INTEGER NOT NULL, "
					+ "initial_reference INTEGER NOT NULL, PRIMARY KEY (chan, board, thread))");
			createSiteTable(db);
		}
		@Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {}
		@Override public void onOpen(SQLiteDatabase db) { createSiteTable(db); }
		private void createSiteTable(SQLiteDatabase db) {
			db.execSQL("CREATE TABLE IF NOT EXISTS site_pause (scope TEXT PRIMARY KEY NOT NULL, reason TEXT NOT NULL, "
					+ "since INTEGER NOT NULL, until INTEGER NOT NULL, failures INTEGER NOT NULL)");
		}
	};

	public java.util.Map<String, WatcherSitePolicy.Pause> loadPauses() {
		java.util.HashMap<String, WatcherSitePolicy.Pause> result = new java.util.HashMap<>();
		try (Cursor cursor = helper.getReadableDatabase().query("site_pause",
				new String[] {"scope", "reason", "since", "until", "failures"}, null, null, null, null, null)) {
			while (cursor.moveToNext()) {
				try {
					result.put(cursor.getString(0), new WatcherSitePolicy.Pause(
							WatcherSitePolicy.Reason.valueOf(cursor.getString(1)), cursor.getLong(2),
							cursor.getLong(3), cursor.getInt(4)));
				} catch (IllegalArgumentException ignored) {}
			}
		} catch (RuntimeException e) {
			NetworkActivityDiagnostics.event("event=watcher_pause_read_error error=" + e.getClass().getSimpleName(), false);
		}
		return result;
	}

	public void savePause(String key, WatcherSitePolicy.Pause pause) {
		try {
			SQLiteDatabase database = helper.getWritableDatabase();
			if (pause == null) {
				database.delete("site_pause", "scope=?", new String[] {key});
			} else {
				ContentValues values = new ContentValues();
				values.put("scope", key); values.put("reason", pause.reason.name());
				values.put("since", pause.since); values.put("until", pause.until); values.put("failures", pause.failures);
				database.insertWithOnConflict("site_pause", null, values, SQLiteDatabase.CONFLICT_REPLACE);
			}
		} catch (RuntimeException e) {
			NetworkActivityDiagnostics.event("event=watcher_pause_write_error error=" + e.getClass().getSimpleName(), false);
		}
	}

	private WatcherScheduleStore() {}

	private static String[] args(PagesDatabase.ThreadKey key) {
		return new String[] {key.chanName, key.boardName, key.threadNumber};
	}

	/** Cached lookup for the UI scheduler. Initial database reads happen in its resolve task. */
	public WatcherSchedule.State cached(PagesDatabase.ThreadKey key) {
		return states.get(key);
	}

	public synchronized WatcherSchedule.State load(PagesDatabase.ThreadKey key) {
		WatcherSchedule.State state = states.get(key);
		if (state != null) return state;
		long now = System.currentTimeMillis();
		PagesDatabase pages = PagesDatabase.getInstance();
		Post last = null;
		try { last = pages.getLastExistingPost(key); } catch (RuntimeException ignored) {}
		try (Cursor cursor = helper.getReadableDatabase().query("schedule",
				new String[] {"last_post", "last_attempt", "last_success", "initial_reference"},
				"chan=? AND board=? AND thread=?", args(key), null, null, null)) {
			if (cursor.moveToFirst()) {
				state = new WatcherSchedule.State(last != null ? last.timestamp : cursor.getLong(0),
						cursor.getLong(1), cursor.getLong(2), cursor.getLong(3));
			}
		} catch (RuntimeException e) {
			NetworkActivityDiagnostics.event("event=watcher_schedule_read_error error=" + e.getClass().getSimpleName(), false);
		}
		if (state == null) {
			long legacy = 0L;
			try { legacy = pages.getWatcherState(key).time; } catch (RuntimeException ignored) {}
			// One-time migration anchor. The legacy timestamp may be cache access time,
			// so it must never be treated as a confirmed network success.
			state = new WatcherSchedule.State(last != null ? last.timestamp : 0L, 0L, 0L,
					legacy > 0L && legacy <= now ? legacy : now);
			save(key, state);
		} else {
			states.put(key, state);
		}
		return state;
	}

	private void save(PagesDatabase.ThreadKey key, WatcherSchedule.State state) {
		states.put(key, state);
		try {
			ContentValues values = new ContentValues();
			values.put("chan", key.chanName); values.put("board", key.boardName); values.put("thread", key.threadNumber);
			values.put("last_post", state.lastPost); values.put("last_attempt", state.lastAttempt);
			values.put("last_success", state.lastSuccess); values.put("initial_reference", state.initialReference);
			helper.getWritableDatabase().insertWithOnConflict("schedule", null, values, SQLiteDatabase.CONFLICT_REPLACE);
		} catch (RuntimeException e) {
			NetworkActivityDiagnostics.event("event=watcher_schedule_write_error error=" + e.getClass().getSimpleName(), false);
		}
	}

	public boolean isInFlight(PagesDatabase.ThreadKey key) {
		return inFlight.contains(key);
	}

	/** Automatic reads join an existing target by deferring. Explicit reads may wait on the worker thread. */
	public boolean acquire(PagesDatabase.ThreadKey key, boolean automatic) throws InterruptedException {
		synchronized (leaseLock) {
			while (inFlight.contains(key)) {
				if (automatic) return false;
				leaseLock.wait();
			}
			inFlight.add(key);
			return true;
		}
	}

	public void release(PagesDatabase.ThreadKey key) {
		synchronized (leaseLock) {
			inFlight.remove(key);
			leaseLock.notifyAll();
		}
	}

	public synchronized long attempt(PagesDatabase.ThreadKey key, long now) {
		WatcherSchedule.State state = load(key);
		save(key, state.attempt(now));
		return state.lastAttempt;
	}

	/** A read deferred by Android's network policy must remain due. The target lease is still held. */
	public synchronized void restoreAttempt(PagesDatabase.ThreadKey key, long attemptedAt, long previousAttempt) {
		WatcherSchedule.State state = load(key);
		if (state.lastAttempt == attemptedAt) save(key, state.attempt(previousAttempt));
	}

	public synchronized void success(PagesDatabase.ThreadKey key, long now) {
		WatcherSchedule.State state = load(key);
		save(key, state.success(now, latestPost(key, state.lastPost)));
	}

	public synchronized void observePost(PagesDatabase.ThreadKey key) {
		WatcherSchedule.State state = load(key);
		long last = latestPost(key, state.lastPost);
		if (last != state.lastPost) save(key, new WatcherSchedule.State(last,
				state.lastAttempt, state.lastSuccess, state.initialReference));
	}

	private static long latestPost(PagesDatabase.ThreadKey key, long fallback) {
		try {
			Post last = PagesDatabase.getInstance().getLastExistingPost(key);
			return last != null ? last.timestamp : fallback;
		} catch (RuntimeException e) { return fallback; }
	}
}
