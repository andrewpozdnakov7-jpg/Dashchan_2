package com.mishiranu.dashchan.content.database;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.CursorWrapper;
import android.database.DatabaseUtils;
import android.database.MatrixCursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.database.sqlite.SQLiteStatement;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.os.Trace;
import androidx.annotation.NonNull;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.DataRetention;
import com.mishiranu.dashchan.content.RetentionExpiry;
import com.mishiranu.dashchan.content.security.ProfileVault;
import com.mishiranu.dashchan.content.security.ProfileVault.HistoryAccess;
import com.mishiranu.dashchan.content.database.VaultHistory.Visit;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.WeakObservable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

public class HistoryDatabase implements CommonDatabase.Instance {
	private interface Schema {
		interface History {
			String TABLE_NAME = "history";

			interface Columns {
				String CHAN_NAME = "chan_name";
				String BOARD_NAME = "board_name";
				String THREAD_NUMBER = "thread_number";
				String TIME = "time";
				String TITLE = "title";
			}
		}
	}

	public static class HistoryCursor extends CursorWrapper {
		public final boolean hasItems;
		public final boolean filtered;
		public final List<Board> boards;

		private final int chanNameIndex;
		private final int boardNameIndex;
		private final int threadNumberIndex;
		private final int timeIndex;
		private final int titleIndex;

		private HistoryCursor(Cursor cursor, List<Board> boards, boolean filtered) {
			super(cursor);
			this.boards = Collections.unmodifiableList(boards);
			this.hasItems = !boards.isEmpty();
			this.filtered = filtered;
			chanNameIndex = cursor.getColumnIndex(Schema.History.Columns.CHAN_NAME);
			boardNameIndex = cursor.getColumnIndex(Schema.History.Columns.BOARD_NAME);
			threadNumberIndex = cursor.getColumnIndex(Schema.History.Columns.THREAD_NUMBER);
			timeIndex = cursor.getColumnIndex(Schema.History.Columns.TIME);
			titleIndex = cursor.getColumnIndex(Schema.History.Columns.TITLE);
		}
	}

	/** A section belongs to a specific site, even in merged history. */
	public static final class Board {
		public final String chanName;
		public final String boardName;

		public Board(String chanName, String boardName) {
			this.chanName = Objects.requireNonNull(chanName);
			this.boardName = StringUtils.emptyIfNull(boardName);
		}

		@Override
		public boolean equals(Object object) {
			if (!(object instanceof Board)) return false;
			Board board = (Board) object;
			return chanName.equals(board.chanName) && boardName.equals(board.boardName);
		}

		@Override
		public int hashCode() {
			return Objects.hash(chanName, boardName);
		}
	}

	public static class HistoryItem {
		public String chanName;
		public String boardName;
		public String threadNumber;
		public long time;
		public String title;

		public HistoryItem update(HistoryCursor cursor) {
			chanName = cursor.getString(cursor.chanNameIndex);
			boardName = cursor.getString(cursor.boardNameIndex);
			threadNumber = cursor.getString(cursor.threadNumberIndex);
			time = cursor.getLong(cursor.timeIndex);
			title = cursor.getString(cursor.titleIndex);
			return this;
		}

		public HistoryItem copy() {
			HistoryItem historyItem = new HistoryItem();
			historyItem.chanName = chanName;
			historyItem.boardName = boardName;
			historyItem.threadNumber = threadNumber;
			historyItem.time = time;
			historyItem.title = title;
			return historyItem;
		}
	}

	private final CommonDatabase database;
	private final Object historyLock = new Object();
	private final RetentionExpiry expiry = new RetentionExpiry(this::expireAsync);

	HistoryDatabase(CommonDatabase database) {
		this.database = database;
	}

	@Override
	public void create(SQLiteDatabase database) { createTable(database); }

	private static void createTable(SQLiteDatabase database) {
		database.execSQL("CREATE TABLE " + Schema.History.TABLE_NAME + " (" +
				Schema.History.Columns.CHAN_NAME + " TEXT NOT NULL, " +
				Schema.History.Columns.BOARD_NAME + " TEXT NOT NULL, " +
				Schema.History.Columns.THREAD_NUMBER + " TEXT NOT NULL, " +
				Schema.History.Columns.TIME + " INTEGER NOT NULL, " +
				Schema.History.Columns.TITLE + " TEXT, " +
				"PRIMARY KEY (" + Schema.History.Columns.CHAN_NAME + ", " +
				Schema.History.Columns.BOARD_NAME + ", " +
				Schema.History.Columns.THREAD_NUMBER + "))");
		database.execSQL("CREATE INDEX " + Schema.History.TABLE_NAME + "_order " +
				"ON " + Schema.History.TABLE_NAME + " (" +
				Schema.History.Columns.CHAN_NAME + ", " +
				Schema.History.Columns.TIME + ")");
	}

	@Override
	public void upgrade(SQLiteDatabase database, CommonDatabase.Migration migration) {
		switch (migration) {
			case FROM_8_TO_9: {
				// Change "history" table structure
				database.execSQL("ALTER TABLE history RENAME TO history_old");
				database.execSQL("CREATE TABLE history (chan_name TEXT NOT NULL, board_name TEXT NOT NULL, " +
						"thread_number TEXT NOT NULL, time INTEGER NOT NULL, title TEXT, " +
						"PRIMARY KEY (chan_name, board_name, thread_number))");
				database.execSQL("INSERT INTO history " +
						"SELECT chan_name, COALESCE(board_name, ''), thread_number, COALESCE(created, 0), title " +
						"FROM history_old WHERE chan_name IS NOT NULL AND thread_number IS NOT NULL " +
						"GROUP BY chan_name, COALESCE(board_name, ''), thread_number");
				database.execSQL("CREATE INDEX history_order ON history (chan_name, time)");
				database.execSQL("DROP TABLE history_old");
				break;
			}
			default: {
				throw new UnsupportedOperationException();
			}
		}
	}

	private final WeakObservable<Runnable> observable = new WeakObservable<>();

	public void registerObserver(Runnable runnable) {
		observable.register(runnable);
	}

	public void unregisterObserver(Runnable runnable) {
		observable.unregister(runnable);
	}

	private final Runnable onChanged = () -> {
		for (Runnable runnable : observable) {
			runnable.run();
		}
	};

	private void removeExpired(SQLiteDatabase database) {
		DataRetention.Mode mode = DataRetention.get(DataRetention.Category.HISTORY);
		if (!mode.hasExpiration()) return;
		long now = System.currentTimeMillis();
		String time = Schema.History.Columns.TIME;
		int deleted = database.delete(Schema.History.TABLE_NAME, time + "<=? OR " + time + ">?",
				new String[] {Long.toString(mode.cutoff(now)), Long.toString(now)});
		if (deleted > 0) ConcurrentUtils.HANDLER.post(onChanged);
		long oldest = DatabaseUtils.longForQuery(database, "SELECT COALESCE(MIN(" + time + "),0) FROM "
				+ Schema.History.TABLE_NAME, null);
		if (oldest > 0L) expiry.schedule(oldest + mode.lifetimeMillis);
	}

	public void expireAsync() {
		if (DataRetention.get(DataRetention.Category.HISTORY).hasExpiration()) {
			database.enqueue(database -> {
				synchronized (historyLock) {
					if (ProfileVault.enabled()) {
						try {
							HistoryAccess access = ProfileVault.historyAccess();
							try (SQLiteDatabase protectedDatabase = VaultHistory.open()) {
								protectedSnapshot(protectedDatabase, access, false, null);
							}
						} catch (IOException | SQLiteException ignored) {
							// Expired visits are checked again the next time protected history is read.
						}
					} else removeExpired(database);
				}
				return null;
			});
		} else expiry.cancel();
	}

	public void onVaultUnlocked() {
		expireAsync();
		ConcurrentUtils.HANDLER.post(onChanged);
	}

	public void retentionChanged() {
		expiry.cancel();
		expireAsync();
	}

	public void addHistoryAsync(@NonNull String chanName, String boardName,
			@NonNull String threadNumber, String title) {
		Objects.requireNonNull(chanName);
		Objects.requireNonNull(threadNumber);
		if (Preferences.isRememberHistory()) {
			database.enqueue(database -> {
				synchronized (historyLock) {
					if (!Preferences.isRememberHistory()) return null;
					String board = StringUtils.emptyIfNull(boardName);
					long now = System.currentTimeMillis();
					if (ProfileVault.enabled()) {
						if (!writeProtected(chanName, board, threadNumber, title, now, false)) return null;
					} else {
						ContentValues values = new ContentValues();
						values.put(Schema.History.Columns.CHAN_NAME, chanName);
						values.put(Schema.History.Columns.BOARD_NAME, board);
						values.put(Schema.History.Columns.THREAD_NUMBER, threadNumber);
						values.put(Schema.History.Columns.TIME, now);
						values.put(Schema.History.Columns.TITLE, title);
						database.replace(Schema.History.TABLE_NAME, null, values);
						removeExpired(database);
					}
				}
				ConcurrentUtils.HANDLER.post(onChanged);
				return null;
			});
		}
	}

	public void updateTitleAsync(@NonNull String chanName, String boardName,
			@NonNull String threadNumber, String title) {
		Objects.requireNonNull(chanName);
		Objects.requireNonNull(threadNumber);
		if (!StringUtils.isEmpty(title) && Preferences.isRememberHistory()) {
			database.enqueue(database -> {
				synchronized (historyLock) {
					if (!Preferences.isRememberHistory()) return null;
					String board = StringUtils.emptyIfNull(boardName);
					if (ProfileVault.enabled()) {
						if (!writeProtected(chanName, board, threadNumber, title, System.currentTimeMillis(), true)) {
							return null;
						}
					} else {
						removeExpired(database);
						Expression.Filter filter = threadFilter(chanName, board, threadNumber);
						ContentValues values = new ContentValues();
						values.put(Schema.History.Columns.TITLE, title);
						database.update(Schema.History.TABLE_NAME, values, filter.value, filter.args);
					}
				}
				ConcurrentUtils.HANDLER.post(onChanged);
				return null;
			});
		}
	}

	public String getTitle(@NonNull String chanName, String boardName, @NonNull String threadNumber) {
		Objects.requireNonNull(chanName);
		Objects.requireNonNull(threadNumber);
		synchronized (historyLock) {
			String board = StringUtils.emptyIfNull(boardName);
			if (ProfileVault.enabled()) {
				try {
					HistoryAccess access = ProfileVault.historyAccess();
					try (SQLiteDatabase protectedDatabase = VaultHistory.open()) {
						Visit visit = VaultHistory.find(protectedDatabase, access,
								VaultHistory.token(access, chanName, board, threadNumber));
						access.check();
						return visit != null && !VaultHistory.expired(visit, historyMode(), System.currentTimeMillis())
								? visit.title() : null;
					}
				} catch (IOException | SQLiteException e) {
					return null; // Archive titles already have a fallback when a history title is unavailable.
				}
			}
			return database.execute(database -> {
				removeExpired(database);
				String[] projection = {Schema.History.Columns.TITLE};
				Expression.Filter filter = threadFilter(chanName, board, threadNumber);
				try (Cursor cursor = database.query(false, Schema.History.TABLE_NAME,
						projection, filter.value, filter.args, null, null, null, "1")) {
					return !ProfileVault.enabled() && cursor.moveToFirst() ? cursor.getString(0) : null;
				}
			});
		}
	}

	public HistoryCursor getHistory(String chanName, String searchQuery,
			CancellationSignal signal) throws OperationCanceledException {
		return getHistory(chanName, searchQuery, Collections.emptyList(), signal);
	}

	public HistoryCursor getHistory(String chanName, String searchQuery, Collection<Board> selectedBoards,
			CancellationSignal signal) throws OperationCanceledException {
		synchronized (historyLock) {
			if (ProfileVault.enabled()) {
				try {
					HistoryAccess access = ProfileVault.historyAccess();
					try (SQLiteDatabase protectedDatabase = VaultHistory.open()) {
						VaultHistory.Snapshot snapshot = protectedSnapshot(protectedDatabase, access, true, signal);
						HistoryCursor cursor = protectedCursor(snapshot.visits(), chanName, searchQuery, selectedBoards, signal);
						try {
							access.check();
							return cursor;
						} catch (IOException e) {
							cursor.close();
							throw e;
						}
					}
				} catch (IOException e) {
					throw new ProfileVault.PageUnavailableException(e);
				}
			}
			return getLegacyHistory(chanName, searchQuery, selectedBoards, signal);
		}
	}

	private HistoryCursor getLegacyHistory(String chanName, String searchQuery, Collection<Board> selectedBoards,
			CancellationSignal signal) {
		// Options come from the entire site scope, independently of text/section filters.
		List<Board> boards = database.execute(database -> {
			removeExpired(database);
			String[] projection = {Schema.History.Columns.CHAN_NAME, Schema.History.Columns.BOARD_NAME};
			Expression.Filter.Builder filterBuilder = Expression.filter();
			if (chanName != null) {
				filterBuilder.equals(Schema.History.Columns.CHAN_NAME, chanName);
			}
			Expression.Filter filter = filterBuilder.build();
			ArrayList<Board> result = new ArrayList<>();
			try (Cursor cursor = database.query(true, Schema.History.TABLE_NAME,
					projection, filter.value, filter.args, null, null,
					Schema.History.Columns.CHAN_NAME + ", " + Schema.History.Columns.BOARD_NAME, null, signal)) {
				while (cursor.moveToNext()) {
					signal.throwIfCanceled();
					result.add(new Board(cursor.getString(0), cursor.getString(1)));
				}
			}
			return result;
		});
		String[] projection = {"rowid", "*"};
		Expression.Filter filter = buildHistoryFilter(chanName, searchQuery, selectedBoards);
		boolean filtered = !StringUtils.isEmpty(searchQuery) || !selectedBoards.isEmpty();
		Cursor cursor = database.query(database -> database.query(false, Schema.History.TABLE_NAME, projection,
				filter.value, filter.args, null, null, Schema.History.Columns.TIME + " DESC", null, signal));
		try {
			// Materialize on the worker, not during RecyclerView layout on the main thread.
			Trace.beginSection("History/materializeCursor");
			try {
				cursor.getCount();
				signal.throwIfCanceled();
			} finally {
				Trace.endSection();
			}
			return new HistoryCursor(cursor, boards, filtered);
		} catch (RuntimeException e) {
			cursor.close();
			throw e;
		}
	}

	static Expression.Filter buildHistoryFilter(String chanName, String searchQuery, Collection<Board> boards) {
		Expression.Filter.Builder filterBuilder = Expression.filter();
		if (chanName != null) {
			filterBuilder.equals(Schema.History.Columns.CHAN_NAME, chanName);
		}
		if (!StringUtils.isEmpty(searchQuery)) {
			filterBuilder.like(Schema.History.Columns.TITLE, "%" + searchQuery + "%");
		}
		if (!boards.isEmpty()) {
			Map<String, ArrayList<String>> grouped = new LinkedHashMap<>();
			for (Board board : boards) {
				ArrayList<String> names = grouped.get(board.chanName);
				if (names == null) {
					names = new ArrayList<>();
					grouped.put(board.chanName, names);
				}
				names.add(board.boardName);
			}
			Expression.Filter.Builder sections = Expression.filterOr();
			for (Map.Entry<String, ArrayList<String>> entry : grouped.entrySet()) {
				// Escape SQL literals, rather than consuming one bind per section. Large histories can
				// exceed SQLite's bind limit; group by site to avoid a deep OR expression as well.
				StringBuilder clause = new StringBuilder(Schema.History.Columns.CHAN_NAME).append(" = ")
						.append(DatabaseUtils.sqlEscapeString(entry.getKey())).append(" AND ")
						.append(Schema.History.Columns.BOARD_NAME).append(" IN (");
				for (String name : entry.getValue()) {
					if (clause.charAt(clause.length() - 1) != '(') clause.append(", ");
					clause.append(DatabaseUtils.sqlEscapeString(name));
				}
				sections.raw("(" + clause.append(')') + ")");
			}
			filterBuilder.append(sections);
		}
		return filterBuilder.build();
	}

	private static Expression.Filter threadFilter(String site, String board, String thread) {
		return Expression.filter().equals(Schema.History.Columns.CHAN_NAME, site)
				.equals(Schema.History.Columns.BOARD_NAME, board)
				.equals(Schema.History.Columns.THREAD_NUMBER, thread).build();
	}

	private static DataRetention.Mode historyMode() {
		return DataRetention.get(DataRetention.Category.HISTORY);
	}

	private boolean writeProtected(String site, String board, String thread, String title, long time,
			boolean updateTitle) {
		try {
			HistoryAccess access = ProfileVault.historyAccess();
			String token = VaultHistory.token(access, site, board, thread);
			try (SQLiteDatabase protectedDatabase = VaultHistory.open()) {
				DataRetention.Mode mode = historyMode();
				if (updateTitle) {
					Visit previous = VaultHistory.find(protectedDatabase, access, token);
					if (previous == null || VaultHistory.expired(previous, mode, time)) return false;
					time = previous.time();
				}
				protectedDatabase.beginTransaction();
				try {
					VaultHistory.write(protectedDatabase, access, token, new Visit(0, site, board, thread, time, title));
					access.check();
					protectedDatabase.setTransactionSuccessful();
				} finally {
					protectedDatabase.endTransaction();
				}
				if (mode.hasExpiration()) expiry.schedule(time + mode.lifetimeMillis);
				return true;
			}
		} catch (IOException | SQLiteException e) {
			android.util.Log.w("HistoryDatabase", "Protected history write unavailable: " + e.getClass().getSimpleName());
			return false;
		}
	}

	private VaultHistory.Snapshot protectedSnapshot(SQLiteDatabase protectedDatabase, HistoryAccess access,
			boolean collect, CancellationSignal cancellation) throws IOException {
		DataRetention.Mode mode = historyMode();
		VaultHistory.Snapshot snapshot = VaultHistory.snapshot(protectedDatabase, access, mode, collect, cancellation);
		if (mode.hasExpiration() && snapshot.oldest() != Long.MAX_VALUE) {
			expiry.schedule(snapshot.oldest() + mode.lifetimeMillis);
		}
		if (snapshot.expired()) ConcurrentUtils.HANDLER.post(onChanged);
		return snapshot;
	}

	static HistoryCursor protectedCursor(List<Visit> visits, String site, String query, Collection<Board> selected,
			CancellationSignal cancellation) {
		var available = new TreeSet<>(Comparator.comparing((Board board) -> board.chanName)
				.thenComparing(board -> board.boardName));
		var selection = new HashSet<>(selected);
		var matches = new ArrayList<Visit>();
		boolean searching = !StringUtils.isEmpty(query);
		cancellation.throwIfCanceled();
		// Match this device's history search, including ICU and SQLite wildcard rules.
		// Titles are bound only to a scalar expression in an in-memory connection.
		try (SQLiteDatabase searchDatabase = searching ? SQLiteDatabase.createInMemory(
				new SQLiteDatabase.OpenParams.Builder().build()) : null;
				SQLiteStatement matchTitle = searching ? searchDatabase.compileStatement("SELECT ? LIKE ?") : null) {
			if (matchTitle != null) matchTitle.bindString(2, "%" + query + "%");
			for (Visit visit : visits) {
				cancellation.throwIfCanceled();
				if (site != null && !site.equals(visit.site())) continue;
				Board board = new Board(visit.site(), visit.board());
				available.add(board);
				if (!selection.isEmpty() && !selection.contains(board)) continue;
				if (matchTitle != null) {
					if (visit.title() == null) continue;
					matchTitle.bindString(1, visit.title());
					if (matchTitle.simpleQueryForLong() == 0L) continue;
				}
				matches.add(visit);
			}
		}
		matches.sort(Comparator.comparingLong(Visit::time).reversed().thenComparingLong(Visit::rowId));
		MatrixCursor rows = new MatrixCursor(new String[]{"rowid", Schema.History.Columns.CHAN_NAME,
				Schema.History.Columns.BOARD_NAME, Schema.History.Columns.THREAD_NUMBER,
				Schema.History.Columns.TIME, Schema.History.Columns.TITLE}, matches.size());
		try {
			for (Visit visit : matches) {
				cancellation.throwIfCanceled();
				rows.addRow(new Object[]{visit.rowId(), visit.site(), visit.board(), visit.thread(), visit.time(), visit.title()});
			}
			return new HistoryCursor(rows, new ArrayList<>(available), searching || !selection.isEmpty());
		} catch (RuntimeException e) {
			rows.close();
			throw e;
		}
	}

	public void snapshotForVaultExit(java.io.File destination) throws IOException {
		synchronized (historyLock) {
			ProfileVault.historyAccess().check();
			if (destination.exists()) throw new IOException("History destination already exists");
			try (SQLiteDatabase database = VaultHistory.open()) {
				database.execSQL("VACUUM INTO ?", new Object[]{destination.getAbsolutePath()});
			} catch (SQLiteException e) { throw new IOException("Cannot snapshot protected history", e); }
		}
	}

	public static void validateVaultExitSnapshot(java.io.File source, DataRetention.Mode mode) throws IOException {
		HistoryAccess access = ProfileVault.historyAccess();
		try (SQLiteDatabase database = SQLiteDatabase.openDatabase(
				source.getPath(), null, SQLiteDatabase.OPEN_READONLY)) {
			VaultHistory.validateTransfer(database, access, mode);
		} catch (SQLiteException e) { throw new IOException("Cannot verify protected history snapshot", e); }
	}

	public static void materializeVaultExit(java.io.File source, java.io.File destination,
			DataRetention.Mode mode) throws IOException {
		HistoryAccess access = ProfileVault.historyAccess();
		if (destination.exists()) throw new IOException("History destination already exists");
		SQLiteDatabase.OpenParams params = new SQLiteDatabase.OpenParams.Builder()
				.addOpenFlags(SQLiteDatabase.CREATE_IF_NECESSARY)
				.setJournalMode(SQLiteDatabase.JOURNAL_MODE_DELETE)
				.build();
		try (SQLiteDatabase protectedDatabase = SQLiteDatabase.openDatabase(
				source.getPath(), null, SQLiteDatabase.OPEN_READWRITE);
				SQLiteDatabase copy = SQLiteDatabase.openDatabase(destination, params)) {
			List<Visit> visits = VaultHistory.snapshot(protectedDatabase, access, mode, true, null).visits();
			copy.beginTransaction();
			try {
				createTable(copy);
				int copied = 0;
				for (Visit visit : visits) {
					if ((copied++ & 63) == 0) access.check();
					ContentValues values = new ContentValues(5);
					values.put(Schema.History.Columns.CHAN_NAME, visit.site());
					values.put(Schema.History.Columns.BOARD_NAME, visit.board());
					values.put(Schema.History.Columns.THREAD_NUMBER, visit.thread());
					values.put(Schema.History.Columns.TIME, visit.time());
					values.put(Schema.History.Columns.TITLE, visit.title());
					copy.insertOrThrow(Schema.History.TABLE_NAME, null, values);
				}
				access.check();
				copy.setTransactionSuccessful();
			} finally {
				copy.endTransaction();
			}
			if (DatabaseUtils.queryNumEntries(copy, Schema.History.TABLE_NAME) != visits.size()) {
				throw new IOException("History copy could not be verified");
			}
		} catch (SQLiteException e) {
			throw new IOException("Cannot copy protected history", e);
		}
	}

	public void protectHistory() throws IOException { protectHistory((done, total) -> {}); }

	public void protectHistory(java.util.function.BiConsumer<Integer, Integer> onRows) throws IOException {
		synchronized (historyLock) {
			HistoryAccess access = ProfileVault.historyAccess();
			SQLiteDatabase legacy = database.execute(db -> db);
			// Keep the source until the sealed copy has been verified and committed.
			VaultHistory.transfer(legacy, access, onRows);
			access.check();
			DatabaseUtils.longForQuery(legacy, "PRAGMA secure_delete=ON", null);
			legacy.delete(Schema.History.TABLE_NAME, null, null);
			// Also clean historical free pages on a retry after the DELETE committed.
			legacy.execSQL("VACUUM");
			access.check();
		}
	}

	public void remove(@NonNull String chanName, String boardName, @NonNull String threadNumber) {
		Objects.requireNonNull(chanName);
		Objects.requireNonNull(threadNumber);
		synchronized (historyLock) {
			String board = StringUtils.emptyIfNull(boardName);
			if (ProfileVault.enabled()) {
				try {
					HistoryAccess access = ProfileVault.historyAccess();
					try (SQLiteDatabase protectedDatabase = VaultHistory.open()) {
						String token = VaultHistory.token(access, chanName, board, threadNumber);
						access.check();
						VaultHistory.remove(protectedDatabase, token);
					}
				} catch (IOException | SQLiteException e) {
					return;
				}
			} else {
				Expression.Filter filter = threadFilter(chanName, board, threadNumber);
				database.execute(database -> database.delete(Schema.History.TABLE_NAME, filter.value, filter.args));
			}
		}
		ConcurrentUtils.HANDLER.post(onChanged);
	}

	public boolean clearHistory(String chanName) {
		synchronized (historyLock) {
			if (ProfileVault.enabled()) {
				try {
					HistoryAccess access = ProfileVault.historyAccess();
					try (SQLiteDatabase protectedDatabase = VaultHistory.open()) {
						VaultHistory.clear(protectedDatabase, access, chanName);
					}
				} catch (IOException | SQLiteException e) {
					return false;
				}
			} else {
				Expression.Filter.Builder filterBuilder = Expression.filter();
				if (chanName != null) filterBuilder.equals(Schema.History.Columns.CHAN_NAME, chanName);
				Expression.Filter filter = filterBuilder.build();
				database.execute(database -> database.delete(Schema.History.TABLE_NAME, filter.value, filter.args));
			}
			expiry.cancel();
			expireAsync();
		}
		ConcurrentUtils.HANDLER.post(onChanged);
		return true;
	}
}
