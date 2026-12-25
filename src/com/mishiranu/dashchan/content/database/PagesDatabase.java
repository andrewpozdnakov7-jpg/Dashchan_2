package com.mishiranu.dashchan.content.database;

import com.mishiranu.dashchan.util.AuditDiagnostics;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.util.LongSparseArray;
import android.util.Pair;
import androidx.annotation.NonNull;
import chan.http.HttpValidator;
import chan.text.JsonSerial;
import chan.text.ParseException;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.HidePerformer;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.DataRetention;
import com.mishiranu.dashchan.content.model.Post;
import com.mishiranu.dashchan.content.model.PostItem;
import com.mishiranu.dashchan.content.model.PostNumber;
import com.mishiranu.dashchan.content.security.VaultDiagnostics;
import com.mishiranu.dashchan.content.storage.FavoritesStorage;
import com.mishiranu.dashchan.content.storage.MyPostsStorage;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.FlagUtils;
import com.mishiranu.dashchan.util.Hasher;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectStreamClass;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public class PagesDatabase {
	private final com.mishiranu.dashchan.util.WeakObservable<Runnable> contextInvalidation =
			new com.mishiranu.dashchan.util.WeakObservable<>();
	private final java.util.concurrent.atomic.AtomicLong contextEpoch = new java.util.concurrent.atomic.AtomicLong();
	public long getContextEpoch() { return contextEpoch.get(); }
	public void registerContextInvalidation(Runnable listener) { contextInvalidation.register(listener); }
	public void unregisterContextInvalidation(Runnable listener) { contextInvalidation.unregister(listener); }
	private void invalidateContextSnapshots() {
		contextEpoch.incrementAndGet();
		ConcurrentUtils.HANDLER.post(() -> { for (Runnable listener : contextInvalidation) listener.run(); });
	}
	private interface Schema {
		interface Meta {
			String TABLE_NAME = "meta";

			interface Columns {
				String CHAN_NAME = "chan_name";
				String BOARD_NAME = "board_name";
				String THREAD_NUMBER = "thread_number";
				String TIME = "time";
				String SAVED_TIME = "saved_time";
				String FLAGS = "flags";
				String DATA = "data";
			}

			interface Flags {
				int DELETED = 0x00000001;
				int ERROR = 0x00000002;
			}
		}

		interface Posts {
			String TABLE_NAME = "posts";
			int MAX_COUNT = 250000;
			float MAX_COUNT_FACTOR = 0.75f;

			interface Columns {
				String CHAN_NAME = "chan_name";
				String BOARD_NAME = "board_name";
				String THREAD_NUMBER = "thread_number";
				String POST_NUMBER_MAJOR = "post_number_major";
				String POST_NUMBER_MINOR = "post_number_minor";
				String FLAGS = "flags";
				String DATA = "data";
				String HASH = "hash";
			}

			interface Flags {
				int DELETED = 0x00000001;
				int MARK_NEW = 0x00000002;
				int MARK_DELETED = 0x00000004;
				int MARK_EDITED = 0x00000008;
				int MARK_REPLY = 0x00000010;
			}
		}
	}

	public static class Meta {
		public final HttpValidator validator;
		public final Uri archivedThreadUri;
		public final int uniquePosters;
		public final boolean deleted;
		public final boolean error;
		public final long pikabuFullTime;
		public final String pikabuContext;
		public final int pikabuPostCount;

		public Meta(HttpValidator validator, Uri archivedThreadUri, int uniquePosters,
				boolean deleted, boolean error) {
			this(validator, archivedThreadUri, uniquePosters, deleted, error, 0L, null, 0);
		}

		public Meta(HttpValidator validator, Uri archivedThreadUri, int uniquePosters, boolean deleted, boolean error,
				long pikabuFullTime, String pikabuContext, int pikabuPostCount) {
			this.validator = validator;
			this.archivedThreadUri = archivedThreadUri;
			this.uniquePosters = uniquePosters;
			this.deleted = deleted;
			this.error = error;
			this.pikabuFullTime = pikabuFullTime;
			this.pikabuContext = pikabuContext;
			this.pikabuPostCount = pikabuPostCount;
		}

		public void serialize(JsonSerial.Writer writer) throws IOException {
			writer.startObject();
			if (validator != null) {
				writer.name("validator");
				validator.serialize(writer);
			}
			if (archivedThreadUri != null) {
				writer.name("archivedThreadUri");
				writer.value(archivedThreadUri.toString());
			}
			if (uniquePosters > 0) {
				writer.name("uniquePosters");
				writer.value(uniquePosters);
			}
			if (pikabuFullTime > 0L && pikabuContext != null && pikabuPostCount > 0) {
				writer.name("pikabuFullTime"); writer.value(pikabuFullTime);
				writer.name("pikabuContext"); writer.value(pikabuContext);
				writer.name("pikabuPostCount"); writer.value(pikabuPostCount);
			}
			writer.endObject();
		}

		public static Meta deserialize(JsonSerial.Reader reader,
				boolean deleted, boolean error) throws IOException, ParseException {
			HttpValidator validator = null;
			Uri archivedThreadUri = null;
			int uniquePosters = 0;
			long pikabuFullTime = 0L;
			String pikabuContext = null;
			int pikabuPostCount = 0;
			reader.startObject();
			while (!reader.endStruct()) {
				switch (reader.nextName()) {
					case "validator": {
						validator = HttpValidator.deserialize(reader);
						break;
					}
					case "archivedThreadUri": {
						archivedThreadUri = Uri.parse(reader.nextString());
						break;
					}
					case "uniquePosters": {
						uniquePosters = reader.nextInt();
						break;
					}
					case "pikabuFullTime": pikabuFullTime = reader.nextLong(); break;
					case "pikabuContext": pikabuContext = reader.nextString(); break;
					case "pikabuPostCount": pikabuPostCount = reader.nextInt(); break;
					default: {
						reader.skip();
						break;
					}
				}
			}
			return new Meta(validator, archivedThreadUri, uniquePosters, deleted, error, pikabuFullTime, pikabuContext, pikabuPostCount);
		}
	}

	public static class WatcherState {
		public final int newCount;
		public final boolean deleted;
		public final boolean error;
		public final long time;

		public WatcherState(int newCount, boolean deleted, boolean error, long time) {
			this.newCount = newCount;
			this.deleted = deleted;
			this.error = error;
			this.time = time;
		}
	}

	public static class ThreadKey {
		public final @NonNull String chanName;
		public final @NonNull String boardName;
		public final @NonNull String threadNumber;

		public ThreadKey(@NonNull String chanName, String boardName, @NonNull String threadNumber) {
			Objects.requireNonNull(chanName);
			Objects.requireNonNull(threadNumber);
			this.chanName = chanName;
			this.boardName = StringUtils.emptyIfNull(boardName);
			this.threadNumber = threadNumber;
		}

		private Expression.Filter.Builder filterMeta() {
			return Expression.filter()
					.equals(Schema.Meta.Columns.CHAN_NAME, chanName)
					.equals(Schema.Meta.Columns.BOARD_NAME, boardName)
					.equals(Schema.Meta.Columns.THREAD_NUMBER, threadNumber);
		}

		private Expression.Filter.Builder filterPosts() {
			return Expression.filter()
					.equals(Schema.Posts.Columns.CHAN_NAME, chanName)
					.equals(Schema.Posts.Columns.BOARD_NAME, boardName)
					.equals(Schema.Posts.Columns.THREAD_NUMBER, threadNumber);
		}

		@Override
		public boolean equals(Object o) {
			if (o == this) {
				return true;
			}
			if (o instanceof ThreadKey) {
				ThreadKey threadKey = (ThreadKey) o;
				return chanName.equals(threadKey.chanName) &&
						boardName.equals(threadKey.boardName) &&
						threadNumber.equals(threadKey.threadNumber);
			}
			return false;
		}

		@Override
		public int hashCode() {
			int prime = 31;
			int result = 1;
			result = prime * result + chanName.hashCode();
			result = prime * result + boardName.hashCode();
			result = prime * result + threadNumber.hashCode();
			return result;
		}
	}

	private static class Serialized {
		public final Post post;
		public final byte[] data;
		public final byte[] hash;
		public int flags;

		private Serialized(Post post, byte[] data, byte[] hash, boolean newThread) {
			this.post = post;
			this.data = data;
			this.hash = hash;
			flags = newThread ? 0 : Schema.Posts.Flags.MARK_NEW;
		}
	}

	private static class DiffItem {
		public final byte[] hash;
		public final boolean deleted;

		private DiffItem(byte[] hash, boolean deleted) {
			this.hash = hash;
			this.deleted = deleted;
		}
	}

	private static class Extracted {
		public final byte[] data;
		public final PostNumber postNumber;
		public final boolean deleted;

		private Extracted(byte[] data, PostNumber postNumber, boolean deleted) {
			this.data = data;
			this.postNumber = postNumber;
			this.deleted = deleted;
		}
	}

	public static class Cache {
		public static class State {
			private final UUID id;
			private boolean newThread;
			public final com.mishiranu.dashchan.content.ArhivachDiffDiagnostics.Operation archiveComparison;

			private State(UUID id, boolean newThread) {
				this(id, newThread, null);
			}
			private State(UUID id, boolean newThread,
					com.mishiranu.dashchan.content.ArhivachDiffDiagnostics.Operation archiveComparison) {
				this.id = id;
				this.newThread = newThread;
				this.archiveComparison = archiveComparison;
			}

			private boolean isNewThreadOnce() {
				if (newThread) {
					synchronized (this) {
						if (newThread) {
							newThread = false;
							return true;
						}
					}
				}
				return false;
			}

			@Override
			public boolean equals(Object o) {
				if (o == this) {
					return true;
				}
				if (o instanceof State) {
					return ((State) o).id.equals(id);
				}
				return false;
			}

			@Override
			public int hashCode() {
				return id.hashCode();
			}
		}

		private final Map<PostNumber, DiffItem> diffItems;
		public final PostNumber originalPostNumber;
		public final State state;

		private Cache(Map<PostNumber, DiffItem> diffItems, PostNumber originalPostNumber, State state) {
			this.diffItems = diffItems;
			this.originalPostNumber = originalPostNumber;
			this.state = state;
		}

		public boolean isEmpty() {
			return diffItems.isEmpty();
		}

		public boolean isChanged(Cache oldCache) {
			// Compare references
			return oldCache == null || oldCache.diffItems != diffItems;
		}

		public boolean isNewThreadOnce() {
			return state.isNewThreadOnce();
		}
	}

	public static final class PostWindow {
		public final int totalCount;
		public final int startPosition;
		public final int startOrdinalIndex;
		public final PostNumber originalPostNumber;
		public final List<Post> posts;
		public final long estimatedMemoryBytes;

		private PostWindow(int totalCount, int startPosition, int startOrdinalIndex,
				PostNumber originalPostNumber,
				List<Post> posts, long estimatedMemoryBytes) {
			this.totalCount = totalCount;
			this.startPosition = startPosition;
			this.startOrdinalIndex = startOrdinalIndex;
			this.originalPostNumber = originalPostNumber;
			this.posts = posts;
			this.estimatedMemoryBytes = estimatedMemoryBytes;
		}
	}

	public static class InsertResult {
		public static class Reply {
			public final PostNumber postNumber;
			public final String comment;
			public final long timestamp;

			public Reply(PostNumber postNumber, String comment, long timestamp) {
				this.postNumber = postNumber;
				this.comment = comment;
				this.timestamp = timestamp;
			}
		}

		public final Cache.State cacheState;
		public final List<Reply> replies;
		public final int newCount;
		public final int newPosts;

		public InsertResult(Cache.State cacheState, List<Reply> replies, int newCount, int newPosts) {
			this.cacheState = cacheState;
			this.replies = replies;
			this.newCount = newCount;
			this.newPosts = newPosts;
		}
	}

	public static class Diff {
		public final Cache cache;
		public final Collection<Post> changed;
		public final Collection<PostNumber> removed;

		public final Set<PostNumber> newPosts;
		public final Set<PostNumber> deletedPosts;
		public final Set<PostNumber> editedPosts;
		public final Set<PostNumber> replyPosts;

		public Diff(Cache cache, Collection<Post> changed, Collection<PostNumber> removed,
				Set<PostNumber> newPosts, Set<PostNumber> deletedPosts,
				Set<PostNumber> editedPosts, Set<PostNumber> replyPosts) {
			this.cache = cache;
			this.changed = changed;
			this.removed = removed;
			this.newPosts = newPosts;
			this.deletedPosts = deletedPosts;
			this.editedPosts = editedPosts;
			this.replyPosts = replyPosts;
		}
	}

	public enum Cleanup {NONE, ERASE, OLD, DELETED}

	private enum MigrationRequest {GET_META, COLLECT_DIFF_POSTS}

	private static final class Holder {
		static final PagesDatabase INSTANCE = new PagesDatabase();
	}

	public static PagesDatabase getInstance() {
		return Holder.INSTANCE;
	}

	private final Helper helper = new Helper();
	private final SQLiteDatabase database = AuditDiagnostics.get("Audit/Database/Pages/open", helper::getWritableDatabase);

	private PagesDatabase() {
		File directory = getLegacyCacheDirectory();
		if (directory != null) {
			File forceMigrate = new File(directory, "migrate");
			if (forceMigrate.exists()) {
				forceMigrate.delete();
				String[] files = directory.list();
				for (String name : files) {
					if (name.startsWith("posts_")) {
						name = name.substring(6);
						int index1 = name.indexOf('_');
						int index2 = name.lastIndexOf('_');
						if (index2 > index1 && index1 >= 0) {
							String chanName = name.substring(0, index1);
							String boardName = name.substring(index1 + 1, index2);
							if ("null".equals(boardName)) {
								boardName = null;
							}
							String threadNumber = name.substring(index2 + 1);
							migratePosts(new ThreadKey(chanName, boardName, threadNumber), null);
						}
					}
				}
			}
		}

		if (MainApplication.getInstance().isMainProcess()) {
			HashSet<ThreadKey> excludeThreads = new HashSet<>();
			for (FavoritesStorage.FavoriteItem favoriteItem : FavoritesStorage.getInstance().getThreads(null)) {
				excludeThreads.add(new ThreadKey(favoriteItem.chanName,
						StringUtils.emptyIfNull(favoriteItem.boardName), favoriteItem.threadNumber));
			}
			addTrackedThreads(excludeThreads);
			new Thread(() -> cleanup(excludeThreads, false)).start();
		}
	}

	private static class Helper extends SQLiteOpenHelper {
		private static final String DATABASE_NAME = "pages.db";
		private static final int DATABASE_VERSION = 2;

		private Helper() {
			super(MainApplication.getInstance(), DATABASE_NAME, null, DATABASE_VERSION);
			setWriteAheadLoggingEnabled(true);
		}

		@Override
		public void onConfigure(SQLiteDatabase db) {
			db.setForeignKeyConstraintsEnabled(true);
		}

		@Override
		public void onCreate(SQLiteDatabase db) {
			try (AuditDiagnostics.Scope scope = AuditDiagnostics.begin("Audit/Database/Pages/create")) {
				db.execSQL("CREATE TABLE " + Schema.Meta.TABLE_NAME + " (" +
						Schema.Meta.Columns.CHAN_NAME + " TEXT NOT NULL, " +
						Schema.Meta.Columns.BOARD_NAME + " TEXT NOT NULL, " +
						Schema.Meta.Columns.THREAD_NUMBER + " TEXT NOT NULL, " +
						Schema.Meta.Columns.TIME + " INTEGER NOT NULL, " +
						Schema.Meta.Columns.SAVED_TIME + " INTEGER NOT NULL DEFAULT 0, " +
						Schema.Meta.Columns.FLAGS + " INTEGER NOT NULL DEFAULT 0, " +
						Schema.Meta.Columns.DATA + " BLOB NOT NULL, " +
						"PRIMARY KEY (" + Schema.Meta.Columns.CHAN_NAME + ", " +
						Schema.Meta.Columns.BOARD_NAME + ", " +
						Schema.Meta.Columns.THREAD_NUMBER + "))");
				db.execSQL("CREATE INDEX " + Schema.Meta.TABLE_NAME + "_order " +
						"ON " + Schema.Meta.TABLE_NAME + " (" +
						Schema.Meta.Columns.TIME + ")");
				db.execSQL("CREATE TABLE " + Schema.Posts.TABLE_NAME + " (" +
						Schema.Posts.Columns.CHAN_NAME + " TEXT NOT NULL, " +
						Schema.Posts.Columns.BOARD_NAME + " TEXT NOT NULL, " +
						Schema.Posts.Columns.THREAD_NUMBER + " TEXT NOT NULL, " +
						Schema.Posts.Columns.POST_NUMBER_MAJOR + " INTEGER NOT NULL, " +
						Schema.Posts.Columns.POST_NUMBER_MINOR + " INTEGER NOT NULL, " +
						Schema.Posts.Columns.FLAGS + " INTEGER NOT NULL DEFAULT 0, " +
						Schema.Posts.Columns.DATA + " BLOB NOT NULL, " +
						Schema.Posts.Columns.HASH + " BLOB NOT NULL, " +
						"PRIMARY KEY (" + Schema.Posts.Columns.CHAN_NAME + ", " +
						Schema.Posts.Columns.BOARD_NAME + ", " +
						Schema.Posts.Columns.THREAD_NUMBER + ", " +
						Schema.Posts.Columns.POST_NUMBER_MAJOR + ", " +
						Schema.Posts.Columns.POST_NUMBER_MINOR + "), " +
						"FOREIGN KEY (" + Schema.Posts.Columns.CHAN_NAME + ", " +
						Schema.Posts.Columns.BOARD_NAME + ", " +
						Schema.Posts.Columns.THREAD_NUMBER + ") " +
						"REFERENCES " + Schema.Meta.TABLE_NAME + " (" +
						Schema.Meta.Columns.CHAN_NAME + ", " +
						Schema.Meta.Columns.BOARD_NAME + ", " +
						Schema.Meta.Columns.THREAD_NUMBER + ") " +
						"ON DELETE CASCADE ON UPDATE CASCADE)");
				scope.result("ok");
			}
		}

		@Override
		public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
			if (oldVersion < 2) {
				db.execSQL("ALTER TABLE " + Schema.Meta.TABLE_NAME + " ADD COLUMN "
						+ Schema.Meta.Columns.SAVED_TIME + " INTEGER NOT NULL DEFAULT 0");
				// The former access time is the best available timestamp for legacy entries.
				db.execSQL("UPDATE " + Schema.Meta.TABLE_NAME + " SET "
						+ Schema.Meta.Columns.SAVED_TIME + " = " + Schema.Meta.Columns.TIME);
			}
		}

		@Override
		public void onOpen(SQLiteDatabase db) {}
	}

	private void cleanup(Set<ThreadKey> excludeThreads, boolean force) {
		if (com.mishiranu.dashchan.content.security.ProfileVault.transferring()) return;
		HashSet<ThreadKey> removeThreads = null;
		boolean shouldRemove = false;
		try (Cursor cursor = database.rawQuery("SELECT " +
				"m." + Schema.Meta.Columns.CHAN_NAME + ", " +
				"m." + Schema.Meta.Columns.BOARD_NAME + ", " +
				"m." + Schema.Meta.Columns.THREAD_NUMBER + ", " +
				"COUNT(p." + Schema.Meta.Columns.CHAN_NAME + ") " +
				"FROM " + Schema.Meta.TABLE_NAME + " AS m " +
				"JOIN " + Schema.Posts.TABLE_NAME + " AS p " +
				"ON m." + Schema.Meta.Columns.CHAN_NAME + " = p." + Schema.Posts.Columns.CHAN_NAME + " AND " +
				"m." + Schema.Meta.Columns.BOARD_NAME + " = p." + Schema.Posts.Columns.BOARD_NAME + " AND " +
				"m." + Schema.Meta.Columns.THREAD_NUMBER + " = p." + Schema.Posts.Columns.THREAD_NUMBER + " " +
				"GROUP BY p." + Schema.Meta.Columns.CHAN_NAME + ", " +
				"p." + Schema.Meta.Columns.BOARD_NAME + ", " +
				"p." + Schema.Meta.Columns.THREAD_NUMBER + " " +
				"ORDER BY m." + Schema.Meta.Columns.TIME + " DESC", null)) {
			int postCount = 0;
			while (cursor.moveToNext()) {
				String chanName = cursor.getString(0);
				String boardName = cursor.getString(1);
				String threadNumber = cursor.getString(2);
				ThreadKey threadKey = new ThreadKey(chanName, boardName, threadNumber);
				if (!excludeThreads.contains(threadKey)) {
					postCount += cursor.getInt(3);
					if (postCount > Schema.Posts.MAX_COUNT * Schema.Posts.MAX_COUNT_FACTOR || force) {
						if (removeThreads == null) {
							removeThreads = new HashSet<>();
						}
						removeThreads.add(threadKey);
					}
					if (postCount > Schema.Posts.MAX_COUNT || force) {
						shouldRemove = true;
					}
				}
			}
		}
		if (removeThreads != null && !removeThreads.isEmpty() && shouldRemove) {
			invalidateContextSnapshots();
			database.beginTransaction();
			try {
				for (ThreadKey threadKey : removeThreads) {
					Expression.Filter filter = threadKey.filterMeta().build();
					database.delete(Schema.Meta.TABLE_NAME, filter.value, filter.args);
				}
				database.setTransactionSuccessful();
			} finally {
				database.endTransaction();
			}
			checkpoint();
		}
	}

	private static void addTrackedThreads(Set<ThreadKey> excludeThreads) {
		// Reply tracking needs its comparison baseline even when the thread is closed and not a favorite.
		for (MyPostsStorage.ThreadKey key : MyPostsStorage.getInstance().getActiveThreadKeys()) {
			excludeThreads.add(new ThreadKey(key.chanName, StringUtils.emptyIfNull(key.boardName), key.threadNumber));
		}
	}

	public void erase(Collection<ThreadKey> keepThreads) {
		HashSet<ThreadKey> mainExcludeThreads = ConcurrentUtils.mainGet(() -> {
			HashSet<ThreadKey> excludeThreads = new HashSet<>();
			for (FavoritesStorage.FavoriteItem favoriteItem : FavoritesStorage.getInstance().getThreads(null)) {
				excludeThreads.add(new ThreadKey(favoriteItem.chanName,
						StringUtils.emptyIfNull(favoriteItem.boardName), favoriteItem.threadNumber));
			}
			addTrackedThreads(excludeThreads);
			return excludeThreads;
		});
		if (keepThreads != null) {
			mainExcludeThreads.addAll(keepThreads);
		}
		cleanup(mainExcludeThreads, true);
	}

	private final java.util.WeakHashMap<Object, ThreadKey> retentionViews = new java.util.WeakHashMap<>();

	public boolean beginThreadView(Object owner, ThreadKey key, boolean retainedSession) {
		boolean expired = !retainedSession && expireThreadBeforeRead(key);
		synchronized (retentionViews) { retentionViews.put(owner, key); }
		return expired;
	}

	public void endThreadView(Object owner) {
		synchronized (retentionViews) { retentionViews.remove(owner); }
		DataRetention.threadCacheChanged();
	}

	private boolean hasRetentionView(ThreadKey key) {
		synchronized (retentionViews) { return retentionViews.containsValue(key); }
	}

	private static boolean isTrackedOrFavorite(ThreadKey key) {
		if (DataRetention.isRetentionFavorite(key)) return true;
		for (MyPostsStorage.ThreadKey tracked : MyPostsStorage.getInstance().getActiveThreadKeys()) {
			if (key.equals(new ThreadKey(tracked.chanName, tracked.boardName, tracked.threadNumber))) return true;
		}
		return false;
	}

	/** Check the saved timestamp before creating a new viewer or reading a closed cached thread. */
	private boolean expireThreadBeforeRead(ThreadKey key) {
		DataRetention.Mode mode = DataRetention.get(DataRetention.Category.THREADS);
		if (!mode.hasExpiration() || hasRetentionView(key)) return false;
		if (isTrackedOrFavorite(key) || hasRetentionView(key)) return false;
		Expression.Filter filter = key.filterMeta().build();
		long saved;
		try (Cursor cursor = database.query(Schema.Meta.TABLE_NAME, new String[] {Schema.Meta.Columns.SAVED_TIME},
				filter.value, filter.args, null, null, null)) {
			if (!cursor.moveToFirst()) return false;
			saved = cursor.getLong(0);
		}
		if (!mode.isExpired(saved, System.currentTimeMillis())) return false;
		String[] args = java.util.Arrays.copyOf(filter.args, filter.args.length + 1);
		args[args.length - 1] = Long.toString(saved);
		if (hasRetentionView(key) || isTrackedOrFavorite(key) || DataRetention.get(DataRetention.Category.THREADS) != mode) return false;
		if (database.delete(Schema.Meta.TABLE_NAME, filter.value + " AND " + Schema.Meta.Columns.SAVED_TIME + " = ?", args) == 0) {
			return false; // A concurrent save replaced the expired generation.
		}
		synchronized (cacheStates) { cacheStates.remove(key); }
		com.mishiranu.dashchan.content.PostsWindowCache.getInstance().invalidate(key);
		invalidateContextSnapshots();
		return true;
	}

	/** Expire closed, untracked cached threads by last save. A watched thread needs its reply baseline. */
	public long expireCachedThreads(Set<ThreadKey> openThreads) {
		DataRetention.Mode mode = DataRetention.get(DataRetention.Category.THREADS);
		if (!mode.hasExpiration()) return Long.MAX_VALUE;
		HashSet<ThreadKey> protectedThreads = ConcurrentUtils.mainGet(() -> {
			HashSet<ThreadKey> result = new HashSet<>(openThreads);
			for (FavoritesStorage.FavoriteItem item : FavoritesStorage.getInstance().getThreads(null)) {
				result.add(new ThreadKey(item.chanName, item.boardName, item.threadNumber));
			}
			addTrackedThreads(result);
			return result;
		});
		long now = System.currentTimeMillis();
		long deadline = Long.MAX_VALUE;
		ArrayList<ThreadKey> expired = new ArrayList<>();
		ArrayList<Long> expiredTimes = new ArrayList<>();
		try (Cursor cursor = database.query(Schema.Meta.TABLE_NAME, new String[] {
				Schema.Meta.Columns.CHAN_NAME, Schema.Meta.Columns.BOARD_NAME,
				Schema.Meta.Columns.THREAD_NUMBER, Schema.Meta.Columns.SAVED_TIME}, null, null, null, null, null)) {
			while (cursor.moveToNext()) {
				ThreadKey key = new ThreadKey(cursor.getString(0), cursor.getString(1), cursor.getString(2));
				if (protectedThreads.contains(key) || hasRetentionView(key)) continue;
				long time = cursor.getLong(3);
				if (mode.isExpired(time, now)) {
					expired.add(key);
					expiredTimes.add(time);
				} else deadline = Math.min(deadline, time + mode.lifetimeMillis);
			}
		}
		if (!expired.isEmpty() && DataRetention.get(DataRetention.Category.THREADS) == mode) {
			ArrayList<ThreadKey> removed = new ArrayList<>();
			database.beginTransaction();
			try {
				for (int i = 0; i < expired.size(); i++) {
					if (hasRetentionView(expired.get(i)) || DataRetention.isRetentionFavorite(expired.get(i))) continue;
					Expression.Filter filter = expired.get(i).filterMeta().build();
					String[] args = java.util.Arrays.copyOf(filter.args, filter.args.length + 1);
					args[args.length - 1] = Long.toString(expiredTimes.get(i));
					// A thread refreshed since the scan must keep its new cache.
					if (database.delete(Schema.Meta.TABLE_NAME, filter.value + " AND "
							+ Schema.Meta.Columns.SAVED_TIME + " = ?", args) > 0) removed.add(expired.get(i));
				}
				database.setTransactionSuccessful();
			} finally { database.endTransaction(); }
			if (!removed.isEmpty()) {
				synchronized (cacheStates) {
					for (ThreadKey key : removed) cacheStates.remove(key);
				}
				for (ThreadKey key : removed) com.mishiranu.dashchan.content.PostsWindowCache.getInstance().invalidate(key);
				invalidateContextSnapshots();
				checkpoint();
			}
		}
		return deadline;
	}

	public void eraseAll() {
		invalidateContextSnapshots();
		database.delete(Schema.Meta.TABLE_NAME, null, null);
		checkpoint();
	}

	private void checkpoint() {
		try (Cursor cursor = database.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)) {
			cursor.moveToFirst();
		}
	}

	public long getSize() {
		File file = MainApplication.getInstance().getDatabasePath(helper.getDatabaseName());
		return file.length() + new File(file.getParentFile(), file.getName() + "-wal").length();
	}

	public Meta getMeta(@NonNull ThreadKey threadKey, boolean temporary) {
		Objects.requireNonNull(threadKey);
		if (expireThreadBeforeRead(threadKey)) return null;
		String[] projection = {Schema.Meta.Columns.FLAGS, Schema.Meta.Columns.DATA};
		Expression.Filter filter = threadKey.filterMeta().build();
		Meta meta = null;
		try (Cursor cursor = database.query(Schema.Meta.TABLE_NAME,
				projection, filter.value, filter.args, null, null, null)) {
			if (cursor.moveToFirst()) {
				int flags = cursor.getInt(0);
				boolean deleted = FlagUtils.get(flags, Schema.Meta.Flags.DELETED);
				boolean error = FlagUtils.get(flags, Schema.Meta.Flags.ERROR);
				try (JsonSerial.Reader reader = JsonSerial.reader(ProtectedPosts.read(threadKey, null, cursor.getBlob(1)))) {
					meta = Meta.deserialize(reader, deleted, error);
				} catch (IOException | ParseException e) {
					e.printStackTrace();
					return null;
				}
			}
		}
		if (meta != null) {
			if (!temporary) {
				ContentValues values = new ContentValues();
				long touched = System.currentTimeMillis();
				values.put(Schema.Meta.Columns.TIME, touched);
				database.update(Schema.Meta.TABLE_NAME, values, filter.value, filter.args);
			}
			return meta;
		} else if (migratePosts(threadKey, MigrationRequest.GET_META)) {
			return getMeta(threadKey, temporary);
		} else {
			return null;
		}
	}

	public void setMetaFlags(@NonNull ThreadKey threadKey, boolean deleted, boolean error) {
		Objects.requireNonNull(threadKey);
		Expression.Filter filter = threadKey.filterMeta().build();
		int clearFlags = Schema.Meta.Flags.DELETED | Schema.Meta.Flags.ERROR;
		int setFlags = (deleted ? Schema.Meta.Flags.DELETED : 0) | (error ? Schema.Meta.Flags.ERROR : 0);
		database.execSQL("UPDATE " + Schema.Meta.TABLE_NAME + " " +
				"SET " + Schema.Meta.Columns.FLAGS + " = " +
				Schema.Meta.Columns.FLAGS + " & " + ~clearFlags + " | " + setFlags + " " +
				"WHERE " + filter.value, filter.args);
	}

	private static String orderByPostNumber(boolean desc) {
		String order = (desc ? "DESC" : "ASC");
		return Schema.Posts.Columns.POST_NUMBER_MAJOR + " " + order + ", " +
				Schema.Posts.Columns.POST_NUMBER_MINOR + " " + order;
	}

	/** Apply the saved-generation deadline in the same SQL snapshot as the post lookup. */
	private Expression.Filter.Builder filterReadablePosts(ThreadKey key, Set<ThreadKey> trackedThreads) {
		Expression.Filter.Builder filter = key.filterPosts();
		DataRetention.Mode mode = DataRetention.get(DataRetention.Category.THREADS);
		if (mode.hasExpiration() && !hasRetentionView(key) && !DataRetention.isRetentionFavorite(key)
				&& !(trackedThreads != null ? trackedThreads.contains(key) : isTrackedOrFavorite(key))) {
			long now = System.currentTimeMillis();
			filter.raw("EXISTS (SELECT 1 FROM " + Schema.Meta.TABLE_NAME + " AS retained WHERE "
					+ "retained." + Schema.Meta.Columns.CHAN_NAME + " = " + Schema.Posts.TABLE_NAME + "." + Schema.Posts.Columns.CHAN_NAME
					+ " AND retained." + Schema.Meta.Columns.BOARD_NAME + " = " + Schema.Posts.TABLE_NAME + "." + Schema.Posts.Columns.BOARD_NAME
					+ " AND retained." + Schema.Meta.Columns.THREAD_NUMBER + " = " + Schema.Posts.TABLE_NAME + "." + Schema.Posts.Columns.THREAD_NUMBER
					+ " AND retained." + Schema.Meta.Columns.SAVED_TIME + " > " + Math.max(0L, mode.cutoff(now))
					+ " AND retained." + Schema.Meta.Columns.SAVED_TIME + " <= " + now + ")");
		}
		return filter;
	}

	public PostNumber getLastExistingPostNumber(@NonNull ThreadKey threadKey) {
		return getLastPostNumber(threadKey, false);
	}

	public int getExistingPostCount(@NonNull ThreadKey threadKey) {
		Expression.Filter filter = filterReadablePosts(threadKey, null)
				.raw("NOT (" + Schema.Posts.Columns.FLAGS + " & " + Schema.Posts.Flags.DELETED + ")").build();
		try (Cursor cursor = database.query(Schema.Posts.TABLE_NAME, new String[] {"COUNT(*)"},
				filter.value, filter.args, null, null, null)) {
			return cursor.moveToFirst() ? cursor.getInt(0) : 0;
		}
	}

	public PostNumber getLastKnownPostNumber(@NonNull ThreadKey threadKey) {
		// Include deleted posts: restoring the cache must not announce them as newly received replies.
		return getLastPostNumber(threadKey, true);
	}

	private PostNumber getLastPostNumber(@NonNull ThreadKey threadKey, boolean includeDeleted) {
		Objects.requireNonNull(threadKey);
		String[] projection = {Schema.Posts.Columns.POST_NUMBER_MAJOR, Schema.Posts.Columns.POST_NUMBER_MINOR};
		Expression.Filter filter = filterReadablePosts(threadKey, null)
				.raw(includeDeleted ? "1" : "NOT (" + Schema.Posts.Columns.FLAGS + " & " + Schema.Posts.Flags.DELETED + ")")
				.build();
		try (Cursor cursor = database.query(Schema.Posts.TABLE_NAME, projection, filter.value,
				filter.args, null, null, orderByPostNumber(true), "1")) {
			return cursor.moveToFirst() ? new PostNumber(cursor.getInt(0), cursor.getInt(1)) : null;
		}
	}

	public Post getOriginalPost(@NonNull ThreadKey threadKey) {
		return getOriginalPost(threadKey, null);
	}

	/** Reuse one tracking snapshot for a list of archive titles. */
	public Map<ThreadKey, Post> getOriginalPosts(Collection<ThreadKey> keys) {
		Map<ThreadKey, Post> result = new HashMap<>();
		Set<ThreadKey> tracked = new HashSet<>();
		if (DataRetention.get(DataRetention.Category.THREADS).hasExpiration()) addTrackedThreads(tracked);
		for (ThreadKey key : keys) {
			Post post = getOriginalPost(key, tracked);
			if (post != null) result.put(key, post);
		}
		return result;
	}

	private Post getOriginalPost(@NonNull ThreadKey threadKey, Set<ThreadKey> trackedThreads) {
		Objects.requireNonNull(threadKey);
		String[] projection = {Schema.Posts.Columns.POST_NUMBER_MAJOR,
				Schema.Posts.Columns.POST_NUMBER_MINOR, Schema.Posts.Columns.DATA};
		Expression.Filter filter = filterReadablePosts(threadKey, trackedThreads).build();
		try (Cursor cursor = database.query(Schema.Posts.TABLE_NAME, projection,
				filter.value, filter.args, null, null, orderByPostNumber(false), "1")) {
			if (cursor.moveToFirst()) {
				PostNumber postNumber = new PostNumber(cursor.getInt(0), cursor.getInt(1));
				try (JsonSerial.Reader reader = JsonSerial.reader(ProtectedPosts.read(threadKey, postNumber, cursor.getBlob(2)))) {
					return Post.deserialize(postNumber, false, reader);
				} catch (IOException e) {
					return null;
				} catch (ParseException e) {
					// Ignore
				}
			}
		}
		return null;
	}

	public Post getLastExistingPost(@NonNull ThreadKey threadKey) {
		Objects.requireNonNull(threadKey);
		String[] projection = {Schema.Posts.Columns.POST_NUMBER_MAJOR,
				Schema.Posts.Columns.POST_NUMBER_MINOR, Schema.Posts.Columns.DATA};
		Expression.Filter filter = filterReadablePosts(threadKey, null)
				.raw("NOT (" + Schema.Posts.Columns.FLAGS + " & " + Schema.Posts.Flags.DELETED + ")")
				.build();
		try (Cursor cursor = database.query(Schema.Posts.TABLE_NAME, projection,
				filter.value, filter.args, null, null, orderByPostNumber(true), "1")) {
			if (cursor.moveToFirst()) {
				PostNumber postNumber = new PostNumber(cursor.getInt(0), cursor.getInt(1));
				try (JsonSerial.Reader reader = JsonSerial.reader(ProtectedPosts.read(threadKey, postNumber, cursor.getBlob(2)))) {
					return Post.deserialize(postNumber, false, reader);
				} catch (IOException e) {
					return null;
				} catch (ParseException e) {
					// Ignore malformed cached data and keep the thread on the frequent schedule.
				}
			}
		}
		return null;
	}

	public record ContextPage(List<Post> posts, PostNumber last, int scanned, int bytes, boolean skipped) {}

	/** Read-only, keyset-paged context lookup. Oversized blobs never enter the CursorWindow. */
	public ContextPage readContextPage(ThreadKey key, PostNumber after, PostNumber exact, CancellationSignal signal) {
		return readContextPage(key, after, exact, Collections.emptySet(), signal);
	}

	public ContextPage readContextPage(ThreadKey key, PostNumber after, PostNumber exact,
			Set<PostNumber> loaded, CancellationSignal signal) {
		String major = Schema.Posts.Columns.POST_NUMBER_MAJOR, minor = Schema.Posts.Columns.POST_NUMBER_MINOR;
		Expression.Filter filter = filterReadablePosts(key, null).build();
		String where = filter.value;
		ArrayList<String> args = new ArrayList<>(java.util.Arrays.asList(filter.args));
		if (exact != null) {
			where += " AND " + major + "=? AND " + minor + "=?";
			args.add(Integer.toString(exact.major)); args.add(Integer.toString(exact.minor));
		} else if (after != null) {
			where += " AND (" + major + ">? OR (" + major + "=? AND " + minor + ">?))";
			args.add(Integer.toString(after.major)); args.add(Integer.toString(after.major)); args.add(Integer.toString(after.minor));
		}
		String data = Schema.Posts.Columns.DATA;
		String[] projection = {major, minor, Schema.Posts.Columns.FLAGS,
				"CASE WHEN length(" + data + ") <= 262144 THEN " + data + " ELSE NULL END"};
		ArrayList<Post> posts = new ArrayList<>();
		PostNumber last = after;
		int scanned = 0, bytes = 0;
		boolean skipped = false;
		try (Cursor cursor = database.query(false, Schema.Posts.TABLE_NAME, projection, where,
				args.toArray(new String[0]), null, null, orderByPostNumber(false), exact != null ? "1" : "128", signal)) {
			// Bound materialized data independently of row count. A single row is already capped above.
			while (bytes < 1024 * 1024 && cursor.moveToNext()) {
				signal.throwIfCanceled();
				last = new PostNumber(cursor.getInt(0), cursor.getInt(1)); scanned++;
				if (loaded.contains(last)) continue;
				if (cursor.isNull(3)) { skipped = true; continue; }
				byte[] blob = cursor.getBlob(3); bytes += blob.length;
				try (JsonSerial.Reader reader = JsonSerial.reader(ProtectedPosts.read(key, last, blob))) {
					posts.add(Post.deserialize(last, FlagUtils.get(cursor.getInt(2), Schema.Posts.Flags.DELETED), reader));
				} catch (IOException | ParseException e) { skipped = true; }
			}
		}
		return new ContextPage(Collections.unmodifiableList(posts), last, scanned, bytes, skipped);
	}

	/** Proven complete Pikabu baseline, with only live row identities and hashes. */
	public static final class PikabuCacheSnapshot {
		public final long fullTime;
		public final String context;
		private final Map<PostNumber, byte[]> rows;

		private PikabuCacheSnapshot(long fullTime, String context, Map<PostNumber, byte[]> rows) {
			this.fullTime = fullTime;
			this.context = context;
			this.rows = rows;
		}

		public Set<String> liveIds() {
			HashSet<String> ids = new HashSet<>();
			for (PostNumber number : rows.keySet()) ids.add(number.toString());
			return ids;
		}

		private boolean same(PikabuCacheSnapshot other) {
			if (other == null || fullTime != other.fullTime || !Objects.equals(context, other.context)
					|| rows.size() != other.rows.size()) return false;
			for (Map.Entry<PostNumber, byte[]> entry : rows.entrySet()) {
				if (!Arrays.equals(entry.getValue(), other.rows.get(entry.getKey()))) return false;
			}
			return true;
		}
	}

	public static final class PikabuCacheChangedException extends IOException {}

	public PikabuCacheSnapshot getPikabuCacheSnapshot(ThreadKey key) {
		if (expireThreadBeforeRead(key)) return null;
		database.beginTransactionNonExclusive();
		try {
			PikabuCacheSnapshot snapshot = getPikabuCacheSnapshotLocked(key);
			database.setTransactionSuccessful();
			return snapshot;
		} finally { database.endTransaction(); }
	}

	private PikabuCacheSnapshot getPikabuCacheSnapshotLocked(ThreadKey key) {
		Meta meta;
		Expression.Filter metaFilter = key.filterMeta().build();
		try (Cursor cursor = database.query(Schema.Meta.TABLE_NAME,
				new String[] {Schema.Meta.Columns.FLAGS, Schema.Meta.Columns.DATA},
				metaFilter.value, metaFilter.args, null, null, null)) {
			if (!cursor.moveToFirst()) return null;
			int flags = cursor.getInt(0);
			try (JsonSerial.Reader reader = JsonSerial.reader(ProtectedPosts.read(key, null, cursor.getBlob(1)))) {
				meta = Meta.deserialize(reader, FlagUtils.get(flags, Schema.Meta.Flags.DELETED),
						FlagUtils.get(flags, Schema.Meta.Flags.ERROR));
			} catch (IOException | ParseException e) { return null; }
		}
		if (meta.deleted || meta.pikabuFullTime <= 0L || meta.pikabuContext == null
				|| meta.pikabuPostCount <= 0) return null;
		Expression.Filter filter = key.filterPosts()
				.raw("NOT (" + Schema.Posts.Columns.FLAGS + " & " + Schema.Posts.Flags.DELETED + ")").build();
		HashMap<PostNumber, byte[]> rows = new HashMap<>();
		try (Cursor cursor = database.query(Schema.Posts.TABLE_NAME, new String[] {
				Schema.Posts.Columns.POST_NUMBER_MAJOR, Schema.Posts.Columns.POST_NUMBER_MINOR,
				Schema.Posts.Columns.HASH, "length(" + Schema.Posts.Columns.DATA + ")"},
				filter.value, filter.args, null, null, null)) {
			if (cursor.getCount() != meta.pikabuPostCount) return null;
			while (cursor.moveToNext()) {
				byte[] hash = cursor.getBlob(2);
				if (hash == null || hash.length != 32 || cursor.getInt(3) <= 0) return null;
				rows.put(new PostNumber(cursor.getInt(0), cursor.getInt(1)), hash);
			}
		}
		PostNumber op = PostNumber.parseNullable(key.threadNumber);
		return op != null && rows.containsKey(op) && rows.size() == meta.pikabuPostCount
				? new PikabuCacheSnapshot(meta.pikabuFullTime, meta.pikabuContext, rows) : null;
	}

	public List<PostNumber> getPostNumbers(@NonNull ThreadKey threadKey) {
		Objects.requireNonNull(threadKey);
		expireThreadBeforeRead(threadKey);
		String[] projection = {Schema.Posts.Columns.POST_NUMBER_MAJOR, Schema.Posts.Columns.POST_NUMBER_MINOR};
		Expression.Filter filter = threadKey.filterPosts().build();
		ArrayList<PostNumber> postNumbers;
		try (Cursor cursor = database.query(Schema.Posts.TABLE_NAME, projection,
				filter.value, filter.args, null, null, orderByPostNumber(false))) {
			postNumbers = new ArrayList<>(cursor.getCount());
			while (cursor.moveToNext()) {
				postNumbers.add(new PostNumber(cursor.getInt(0), cursor.getInt(1)));
			}
		}
		return postNumbers;
	}

	public PostWindow getPostWindow(@NonNull ThreadKey threadKey, PostNumber anchorPostNumber,
			int requestedPosition, int windowSize, CancellationSignal signal)
			throws ParseException, OperationCanceledException {
		Objects.requireNonNull(threadKey);
		expireThreadBeforeRead(threadKey);
		if (windowSize <= 0) {
			throw new IllegalArgumentException("Window size must be positive");
		}
		String where = Schema.Posts.Columns.CHAN_NAME + " = ? AND " +
				Schema.Posts.Columns.BOARD_NAME + " = ? AND " +
				Schema.Posts.Columns.THREAD_NUMBER + " = ?";
		String[] threadArgs = {threadKey.chanName, threadKey.boardName, threadKey.threadNumber};
		int totalCount = 0;
		try (Cursor cursor = database.query(false, Schema.Posts.TABLE_NAME,
				new String[] {"COUNT(*)"}, where, threadArgs, null, null, null, null, signal)) {
			if (cursor.moveToFirst()) {
				totalCount = cursor.getInt(0);
			}
		}
		if (totalCount == 0) {
			return new PostWindow(0, 0, 0, null, Collections.emptyList(), 0L);
		}

		int anchorPosition = requestedPosition;
		if (anchorPosition < 0 && anchorPostNumber != null) {
			String anchorWhere = where + " AND (" + Schema.Posts.Columns.POST_NUMBER_MAJOR + " < ? OR (" +
					Schema.Posts.Columns.POST_NUMBER_MAJOR + " = ? AND " +
					Schema.Posts.Columns.POST_NUMBER_MINOR + " < ?))";
			String[] anchorArgs = {threadKey.chanName, threadKey.boardName, threadKey.threadNumber,
					Integer.toString(anchorPostNumber.major), Integer.toString(anchorPostNumber.major),
					Integer.toString(anchorPostNumber.minor)};
			try (Cursor cursor = database.query(false, Schema.Posts.TABLE_NAME,
					new String[] {"COUNT(*)"}, anchorWhere, anchorArgs,
					null, null, null, null, signal)) {
				if (cursor.moveToFirst()) {
					anchorPosition = cursor.getInt(0);
				}
			}
		}
		if (anchorPosition < 0) {
			anchorPosition = 0;
		}
		anchorPosition = Math.max(0, Math.min(anchorPosition, totalCount - 1));
		int startPosition = Math.max(0, anchorPosition - windowSize / 2);
		startPosition = Math.min(startPosition, Math.max(0, totalCount - windowSize));

		PostNumber originalPostNumber = null;
		try (Cursor cursor = database.query(false, Schema.Posts.TABLE_NAME,
				new String[] {Schema.Posts.Columns.POST_NUMBER_MAJOR, Schema.Posts.Columns.POST_NUMBER_MINOR},
				where, threadArgs, null, null, orderByPostNumber(false), "1", signal)) {
			if (cursor.moveToFirst()) {
				originalPostNumber = new PostNumber(cursor.getInt(0), cursor.getInt(1));
			}
		}

		String[] projection = {Schema.Posts.Columns.POST_NUMBER_MAJOR,
				Schema.Posts.Columns.POST_NUMBER_MINOR, Schema.Posts.Columns.FLAGS, Schema.Posts.Columns.DATA};
		ArrayList<Post> posts = new ArrayList<>(Math.min(windowSize, totalCount));
		long estimatedMemoryBytes = 0L;
		String limit = windowSize + " OFFSET " + startPosition;
		try (Cursor cursor = database.query(false, Schema.Posts.TABLE_NAME, projection,
				where, threadArgs, null, null, orderByPostNumber(false), limit, signal)) {
			while (cursor.moveToNext()) {
				PostNumber postNumber = new PostNumber(cursor.getInt(0), cursor.getInt(1));
				boolean deleted = FlagUtils.get(cursor.getInt(2), Schema.Posts.Flags.DELETED);
				byte[] data = ProtectedPosts.readWindow(threadKey, postNumber, cursor.getBlob(3));
				try (JsonSerial.Reader reader = JsonSerial.reader(data)) {
					posts.add(Post.deserialize(postNumber, deleted, reader));
				} catch (IOException e) {
					throw new RuntimeException(e);
				}
				// Parsed strings, spans and collection nodes generally occupy several times the serialized blob.
				estimatedMemoryBytes += Math.max(1024L, data.length * 4L + 512L);
			}
		}
		int startOrdinalIndex = 0;
		if (!posts.isEmpty()) {
			PostNumber first = posts.get(0).number;
			String ordinalWhere = where + " AND (" + Schema.Posts.Columns.FLAGS + " & " +
					Schema.Posts.Flags.DELETED + ") = 0 AND (" + Schema.Posts.Columns.POST_NUMBER_MAJOR +
					" < ? OR (" + Schema.Posts.Columns.POST_NUMBER_MAJOR + " = ? AND " +
					Schema.Posts.Columns.POST_NUMBER_MINOR + " < ?))";
			String[] ordinalArgs = {threadKey.chanName, threadKey.boardName, threadKey.threadNumber,
					Integer.toString(first.major), Integer.toString(first.major), Integer.toString(first.minor)};
			try (Cursor cursor = database.query(false, Schema.Posts.TABLE_NAME,
					new String[] {"COUNT(*)"}, ordinalWhere, ordinalArgs,
					null, null, null, null, signal)) {
				if (cursor.moveToFirst()) {
					startOrdinalIndex = cursor.getInt(0);
				}
			}
		}
		return new PostWindow(totalCount, startPosition, startOrdinalIndex, originalPostNumber,
				Collections.unmodifiableList(posts), estimatedMemoryBytes);
	}

	public WatcherState getWatcherState(@NonNull ThreadKey threadKey) {
		Objects.requireNonNull(threadKey);
		int newCount;
		long time = 0;
		int flags = Schema.Meta.Flags.DELETED;
		Expression.Filter newPostsFilter = threadKey.filterPosts()
				.raw(Schema.Posts.Columns.FLAGS + " & " + Schema.Posts.Flags.MARK_NEW)
				.build();
		try (Cursor cursor = database.rawQuery("SELECT COUNT(*) " +
				"FROM " + Schema.Posts.TABLE_NAME + " " +
				"WHERE " + newPostsFilter.value, newPostsFilter.args)) {
			newCount = cursor.moveToFirst() ? cursor.getInt(0) : 0;
		}
		Expression.Filter metaFilter = threadKey.filterMeta().build();
		String[] metaProjection = {Schema.Meta.Columns.TIME, Schema.Meta.Columns.FLAGS};
		try (Cursor cursor = database.query(Schema.Meta.TABLE_NAME, metaProjection,
				metaFilter.value, metaFilter.args, null, null, null)) {
			if (cursor.moveToFirst()) {
				time = cursor.getLong(0);
				flags = cursor.getInt(1);
			}
		}
		return new WatcherState(newCount, FlagUtils.get(flags, Schema.Meta.Flags.DELETED),
				FlagUtils.get(flags, Schema.Meta.Flags.ERROR), time);
	}

	private final HashMap<ThreadKey, Cache.State> cacheStates = new HashMap<>();

	public Cache.State getCacheState(ThreadKey threadKey) {
		Objects.requireNonNull(threadKey);
		synchronized (cacheStates) {
			Cache.State state = cacheStates.get(threadKey);
			if (state == null) {
				state = new Cache.State(UUID.randomUUID(), false);
				cacheStates.put(threadKey, state);
			}
			return state;
		}
	}

	private void updateFlags(ThreadKey threadKey, Expression.LongIterator iterator, String transform) {
		// Use filter to properly handle reused rowid
		Expression.Filter filter = threadKey.filterPosts().build();
		Expression.updateById(database, iterator, Schema.Posts.TABLE_NAME, "rowid",
				Schema.Posts.Columns.FLAGS + " = " + Schema.Posts.Columns.FLAGS + " " + transform, filter);
	}

	public void protectCache(VaultDiagnostics trace) throws IOException {
		ProtectedPosts.migrate(database, trace);
		invalidateContextSnapshots();
	}

	private static final String EXIT_RETAINED = "vault_exit_retained";

	public void snapshotForVaultExit(File destination, DataRetention.Mode mode) throws IOException {
		if (destination.exists()) throw new IOException("Thread database destination already exists");
		HashSet<ThreadKey> retained = ConcurrentUtils.mainGet(() -> {
			HashSet<ThreadKey> result = new HashSet<>(DataRetention.openThreadKeys());
			synchronized (retentionViews) { result.addAll(retentionViews.values()); }
			for (FavoritesStorage.FavoriteItem item : FavoritesStorage.getInstance().getThreads(null)) {
				result.add(new ThreadKey(item.chanName, item.boardName, item.threadNumber));
			}
			addTrackedThreads(result);
			return result;
		});
		try {
			database.execSQL("VACUUM INTO ?", new Object[]{destination.getAbsolutePath()});
			try (SQLiteDatabase copy = openExitCopy(destination)) {
				copy.beginTransaction();
				try {
					writeExitRetained(copy, retained);
					pruneExitCopy(copy, mode);
					copy.setTransactionSuccessful();
				} finally { copy.endTransaction(); }
			}
		} catch (RuntimeException e) {
			throw new IOException("Cannot copy the protected thread database", e);
		}
	}

	private static SQLiteDatabase openExitCopy(File file) {
		SQLiteDatabase.OpenParams params = new SQLiteDatabase.OpenParams.Builder()
				.setJournalMode(SQLiteDatabase.JOURNAL_MODE_DELETE).build();
		return SQLiteDatabase.openDatabase(file, params);
	}

	private static void writeExitRetained(SQLiteDatabase copy, Set<ThreadKey> retained) {
		copy.execSQL("CREATE TABLE " + EXIT_RETAINED + " (chan_name TEXT, board_name TEXT, thread_number TEXT, "
				+ "PRIMARY KEY (chan_name, board_name, thread_number)) WITHOUT ROWID");
		for (ThreadKey key : retained) {
			copy.execSQL("INSERT INTO " + EXIT_RETAINED + " VALUES (?, ?, ?)",
					new Object[]{key.chanName, key.boardName, key.threadNumber});
		}
	}

	public static void pruneLegacyVaultExit(File destination, DataRetention.Mode mode, Set<ThreadKey> retained)
			throws IOException {
		try (SQLiteDatabase copy = openExitCopy(destination)) {
			android.database.DatabaseUtils.longForQuery(copy, "PRAGMA secure_delete=ON", null);
			copy.beginTransaction();
			try {
				writeExitRetained(copy, retained);
				pruneExitCopy(copy, mode);
				copy.execSQL("DROP TABLE " + EXIT_RETAINED);
				copy.setTransactionSuccessful();
			} finally { copy.endTransaction(); }
		} catch (RuntimeException e) { throw new IOException("Cannot filter the legacy thread database", e); }
	}

	private static void pruneExitCopy(SQLiteDatabase copy, DataRetention.Mode mode) {
		if (!mode.hasExpiration()) return;
		long now = System.currentTimeMillis();
		copy.execSQL("DELETE FROM meta WHERE (saved_time <= ? OR saved_time > ?) AND NOT EXISTS ("
				+ "SELECT 1 FROM " + EXIT_RETAINED + " AS retained WHERE retained.chan_name = meta.chan_name"
				+ " AND retained.board_name = meta.board_name AND retained.thread_number = meta.thread_number)",
				new Object[]{Math.max(0L, mode.cutoff(now)), now});
		// VACUUM INTO preserves the schema. Enforce the cascade even in a transaction
		// where Android cannot enable foreign keys on the standalone connection.
		copy.execSQL("DELETE FROM posts WHERE NOT EXISTS (SELECT 1 FROM meta WHERE meta.chan_name = posts.chan_name"
				+ " AND meta.board_name = posts.board_name AND meta.thread_number = posts.thread_number)");
	}

	public static void validateVaultExitSnapshot(File source, DataRetention.Mode mode) throws IOException {
		try (SQLiteDatabase copy = openExitCopy(source)) {
			// This is a private snapshot with still-encrypted records. Apply the same
			// filter as the real transfer so expired rows cannot block recovery.
			copy.beginTransaction();
			try {
				pruneExitCopy(copy, mode);
				ProtectedPosts.validateTransfer(copy);
			} finally { copy.endTransaction(); }
		} catch (RuntimeException e) { throw new IOException("Cannot verify protected thread snapshot", e); }
	}

	public static void materializeVaultExit(File destination, DataRetention.Mode mode) throws IOException {
		try (SQLiteDatabase copy = openExitCopy(destination)) {
			copy.beginTransaction();
			try {
				pruneExitCopy(copy, mode);
				copy.execSQL("DROP TABLE " + EXIT_RETAINED);
				copy.setTransactionSuccessful();
			} finally { copy.endTransaction(); }
			ProtectedPosts.unprotectCopy(copy);
		} catch (RuntimeException e) { throw new IOException("Cannot restore the protected thread database", e); }
	}

	private void upsertMeta(ThreadKey threadKey, long time, Meta meta) throws IOException {
		if (!database.inTransaction()) {
			throw new IllegalStateException();
		}
		Expression.Filter filter = threadKey.filterMeta().build();
		ContentValues values = new ContentValues();
		values.put(Schema.Meta.Columns.TIME, time);
		values.put(Schema.Meta.Columns.SAVED_TIME, time > 0L ? time : System.currentTimeMillis());
		int flags = (meta.deleted ? Schema.Meta.Flags.DELETED : 0) | (meta.error ? Schema.Meta.Flags.ERROR : 0);
		values.put(Schema.Meta.Columns.FLAGS, flags);
		try (JsonSerial.Writer writer = JsonSerial.writer()) {
			meta.serialize(writer);
			values.put(Schema.Meta.Columns.DATA, ProtectedPosts.write(threadKey, null, writer.build()));
		}
		if (database.update(Schema.Meta.TABLE_NAME, values, filter.value, filter.args) <= 0) {
			values.put(Schema.Meta.Columns.CHAN_NAME, threadKey.chanName);
			values.put(Schema.Meta.Columns.BOARD_NAME, threadKey.boardName);
			values.put(Schema.Meta.Columns.THREAD_NUMBER, threadKey.threadNumber);
			database.insert(Schema.Meta.TABLE_NAME, null, values);
		}
	}

	private final Expression.KeyLock<ThreadKey> insertLocks = new Expression.KeyLock<>();

	public InsertResult insertNewPosts(@NonNull ThreadKey threadKey, @NonNull List<Post> posts, @NonNull Meta meta,
			boolean temporary, boolean newThread, boolean partial, PostNumber lastKnownPostNumber) throws IOException {
		return insertNewPosts(threadKey, posts, meta, temporary, newThread, partial, lastKnownPostNumber, false);
	}

	public InsertResult insertNewPosts(@NonNull ThreadKey threadKey, @NonNull List<Post> posts, @NonNull Meta meta,
			boolean temporary, boolean newThread, boolean partial, PostNumber lastKnownPostNumber,
			boolean preserveExisting) throws IOException {
		return insertNewPosts(threadKey, posts, meta, temporary, newThread, partial, lastKnownPostNumber, preserveExisting, false);
	}

	public InsertResult insertNewPosts(ThreadKey threadKey, List<Post> posts, Meta meta, boolean temporary,
			boolean newThread, boolean partial, PostNumber lastKnownPostNumber, boolean preserveExisting,
			boolean collectStatistics) throws IOException {
		return insertNewPosts(threadKey, posts, meta, temporary, newThread, partial, lastKnownPostNumber,
				preserveExisting, collectStatistics, null);
	}

	public InsertResult insertNewPosts(ThreadKey threadKey, List<Post> posts, Meta meta, boolean temporary,
			boolean newThread, boolean partial, PostNumber lastKnownPostNumber, boolean preserveExisting,
			boolean collectStatistics, PikabuCacheSnapshot pikabuSnapshot) throws IOException {
		Objects.requireNonNull(threadKey);
		Objects.requireNonNull(posts);
		Objects.requireNonNull(meta);
		byte[][] dataArray = new byte[posts.size()][];
		for (int i = 0; i < posts.size(); i++) {
			try (JsonSerial.Writer writer = JsonSerial.writer()) {
				posts.get(i).serialize(writer);
				dataArray[i] = writer.build();
			}
		}
		HashMap<PostNumber, Serialized> serializedMap = new HashMap<>(dataArray.length);
		Hasher hasher = Hasher.getInstanceSha256();
		for (int i = 0; i < dataArray.length; i++) {
			Post post = posts.get(i);
			byte[] data = dataArray[i];
			byte[] hash = hasher.calculate(data);
			serializedMap.put(post.number, new Serialized(post, data, hash, newThread));
		}
		Set<PostNumber> userPosts = CommonDatabase.getInstance().getPosts()
				.getFlags(threadKey.chanName, threadKey.boardName, threadKey.threadNumber).userPosts;
		return insertLocks.lock(threadKey, () -> {
			// Comparison and insertion must see one snapshot; cache cleanup cannot run between them.
			InsertResult result;
			database.beginTransaction();
			try {
				if (com.mishiranu.dashchan.content.security.ProfileVault.pagesBlocked()) throw new IOException("Protected page migration");
				if (pikabuSnapshot != null && (!partial || !pikabuSnapshot.same(getPikabuCacheSnapshotLocked(threadKey)))) {
					throw new PikabuCacheChangedException();
				}
				result = insertNewPostsLocked(threadKey, meta, temporary, newThread, partial,
						serializedMap, userPosts, lastKnownPostNumber, preserveExisting, collectStatistics, pikabuSnapshot != null);
				database.setTransactionSuccessful();
			} finally {
				database.endTransaction();
			}
			synchronized (cacheStates) {
				cacheStates.put(threadKey, result.cacheState);
			}
			com.mishiranu.dashchan.content.ArhivachDiffDiagnostics.log(result.cacheState.archiveComparison, "stage=commit");
			return result;
		});
	}

	private InsertResult insertNewPostsLocked(ThreadKey threadKey,
			Meta meta, boolean temporary, boolean newThread, boolean partial,
			HashMap<PostNumber, Serialized> serializedMap, Set<PostNumber> userPosts,
			PostNumber lastKnownPostNumber, boolean preserveExisting, boolean collectStatistics,
			boolean confirmedNewIds) throws IOException {
		var archiveOperation = com.mishiranu.dashchan.content.ArhivachDiffDiagnostics.begin(threadKey.chanName);
		var archiveDiff = archiveOperation != null ? new com.mishiranu.dashchan.content.ArhivachDiffDiagnostics.Comparison(
				archiveOperation, serializedMap.size()) : null;
		LongSparseArray<Void> deleted = null;
		LongSparseArray<Void> restored = null;
		int newCount = 0;
		int newPosts = 0;
		LongSparseArray<PostNumber> recoveredNumbers = new LongSparseArray<>();
		LongSparseArray<byte[]> recoveredMedia = preserveExisting && "soyjak".equals(threadKey.chanName)
				? new LongSparseArray<>() : null;
		String[] projection = {"rowid", Schema.Posts.Columns.POST_NUMBER_MAJOR,
				Schema.Posts.Columns.POST_NUMBER_MINOR, Schema.Posts.Columns.FLAGS, Schema.Posts.Columns.HASH};
		int dataColumn = projection.length;
		if (recoveredMedia != null) {
			projection = Arrays.copyOf(projection, dataColumn + 1);
			projection[dataColumn] = Schema.Posts.Columns.DATA;
		}
		Expression.Filter filter = threadKey.filterPosts().build();
		try (Cursor cursor = database.query(Schema.Posts.TABLE_NAME,
				projection, filter.value, filter.args, null, null, null)) {
			if (!newThread) {
				// Cleanup (or a partial refill after cleanup) must not turn known history into new posts.
				// Existing rows below still restore their original flags, including unread replies.
				boolean missingBaseline = cursor.getCount() == 0 && lastKnownPostNumber == null;
				for (Serialized serialized : serializedMap.values()) {
					if (missingBaseline || !confirmedNewIds && lastKnownPostNumber != null
							&& serialized.post.number.compareTo(lastKnownPostNumber) <= 0) {
						serialized.flags = 0;
					}
				}
			}
			if (collectStatistics) {
				for (Serialized candidate : serializedMap.values()) {
					if (FlagUtils.get(candidate.flags, Schema.Posts.Flags.MARK_NEW)) newPosts++;
				}
			}
			while (cursor.moveToNext()) {
				long id = cursor.getLong(0);
				PostNumber postNumber = new PostNumber(cursor.getInt(1), cursor.getInt(2));
				int flags = cursor.getInt(3);
				byte[] hash = cursor.getBlob(4);
				if (collectStatistics) {
					Serialized candidate = serializedMap.get(postNumber);
					if (candidate != null && FlagUtils.get(candidate.flags, Schema.Posts.Flags.MARK_NEW)) newPosts--;
				}
				Serialized serialized;
				if (preserveExisting) {
					Serialized incoming = serializedMap.remove(postNumber);
					if (archiveDiff != null && incoming != null) archiveDiff.matched++;
					if (recoveredMedia != null && incoming != null && !FlagUtils.get(flags, Schema.Posts.Flags.DELETED)) {
						byte[] merged = mergeRecoveredSoyjakMedia(ProtectedPosts.read(threadKey, postNumber, cursor.getBlob(dataColumn)), incoming.post);
						if (merged != null) { recoveredMedia.put(id, merged); recoveredNumbers.put(id, postNumber); }
					}
					serialized = null;
				} else {
					serialized = serializedMap.get(postNumber);
				}
				if (serialized != null) {
					boolean previouslyEdited = FlagUtils.get(flags, Schema.Posts.Flags.MARK_EDITED);
					if (archiveDiff != null) {
						archiveDiff.matched++;
						if (previouslyEdited) archiveDiff.alreadyMarked++;
					}
					if (Arrays.equals(serialized.hash, hash)) {
						if (archiveDiff != null) archiveDiff.identical++;
						serializedMap.remove(postNumber);
						serialized = null;
						if (FlagUtils.get(flags, Schema.Posts.Flags.DELETED)) {
							if (archiveDiff != null) {
								archiveDiff.restored++;
								if (!previouslyEdited) archiveDiff.marked++;
							}
							if (restored == null) {
								restored = new LongSparseArray<>();
							}
							restored.put(id, null);
						}
					} else {
						if (archiveDiff != null && FlagUtils.get(flags, Schema.Posts.Flags.DELETED)) archiveDiff.restored++;
						flags = FlagUtils.set(flags, Schema.Posts.Flags.DELETED |
								Schema.Posts.Flags.MARK_DELETED, false);
						boolean contentChanged = true;
						Post diagnosticOldPost = null;
						byte[] oldData = ProtectedPosts.read(threadKey, postNumber, getPostData(id));
						if (oldData != null) {
							try (JsonSerial.Reader reader = JsonSerial.reader(oldData)) {
								Post oldPost = Post.deserialize(postNumber, false, reader);
								contentChanged = !serialized.post.isContentEqual(oldPost, threadKey.chanName);
								if (archiveDiff != null) diagnosticOldPost = oldPost;
							} catch (IOException | ParseException e) {
								if (archiveDiff != null) archiveDiff.corruptOld++;
								// Preserve the previous behavior if an old cached post cannot be decoded.
							}
						} else if (archiveDiff != null) archiveDiff.missingOld++;
						if (archiveDiff != null) {
							if (contentChanged) {
								archiveDiff.contentChanged(serialized.post, diagnosticOldPost);
								if (!previouslyEdited) archiveDiff.marked++;
							} else archiveDiff.serializationOnly++;
						}
						if (contentChanged) {
							flags = FlagUtils.set(flags, Schema.Posts.Flags.MARK_EDITED, true);
						}
						serialized.flags = flags;
					}
				} else if (!partial && !preserveExisting && !FlagUtils.get(flags, Schema.Posts.Flags.DELETED)) {
					if (archiveDiff != null) archiveDiff.removed++;
					if (deleted == null) {
						deleted = new LongSparseArray<>();
					}
					deleted.put(id, null);
				}
				if (serialized == null && FlagUtils.get(flags, Schema.Posts.Flags.MARK_NEW)) {
					newCount++;
				}
			}
		}
		for (Serialized serialized : serializedMap.values()) {
			if (FlagUtils.get(serialized.flags, Schema.Posts.Flags.MARK_NEW)) {
				newCount++;
			}
		}

		if (recoveredMedia != null) {
			ContentValues values = new ContentValues(2);
			Hasher hasher = Hasher.getInstanceSha256();
			for (int i = 0; i < recoveredMedia.size(); i++) {
				byte[] data = recoveredMedia.valueAt(i);
				values.put(Schema.Posts.Columns.DATA, ProtectedPosts.write(threadKey, recoveredNumbers.get(recoveredMedia.keyAt(i)), data));
				values.put(Schema.Posts.Columns.HASH, hasher.calculate(data));
				database.update(Schema.Posts.TABLE_NAME, values, "rowid = ?",
						new String[] {Long.toString(recoveredMedia.keyAt(i))});
			}
		}

		ArrayList<InsertResult.Reply> replies = new ArrayList<>();
		long savedAt = System.currentTimeMillis();
		long touched = temporary ? 0 : savedAt;
		int updated = 0;
		if (preserveExisting) {
			ContentValues values = new ContentValues();
			values.put(Schema.Meta.Columns.TIME, touched);
			values.put(Schema.Meta.Columns.SAVED_TIME, savedAt);
			Expression.Filter metaFilter = threadKey.filterMeta().build();
			updated = database.update(Schema.Meta.TABLE_NAME, values, metaFilter.value, metaFilter.args);
		}
		if (updated == 0) upsertMeta(threadKey, touched, meta);
		DataRetention.threadCacheTouched(savedAt);
		if (deleted != null) {
			updateFlags(threadKey, Expression.LongIterator.create(deleted), "| " +
					(Schema.Posts.Flags.DELETED | Schema.Posts.Flags.MARK_DELETED));
		}
		if (restored != null) {
			updateFlags(threadKey, Expression.LongIterator.create(restored), "& " +
					~(Schema.Posts.Flags.DELETED | Schema.Posts.Flags.MARK_DELETED) + " | " +
					Schema.Posts.Flags.MARK_EDITED);
		}
		if (!serializedMap.isEmpty()) {
			Iterator<Serialized> iterator = serializedMap.values().iterator();
			HashSet<PostNumber> referencesTo = userPosts.isEmpty() ? null : new HashSet<>();
			Expression.batchInsert(serializedMap.size(), 10, 8,
					values -> database.compileStatement("INSERT OR REPLACE " +
							"INTO " + Schema.Posts.TABLE_NAME + " (" +
							Schema.Posts.Columns.CHAN_NAME + ", " +
							Schema.Posts.Columns.BOARD_NAME + ", " +
							Schema.Posts.Columns.THREAD_NUMBER + ", " +
							Schema.Posts.Columns.POST_NUMBER_MAJOR + ", " +
							Schema.Posts.Columns.POST_NUMBER_MINOR + ", " +
							Schema.Posts.Columns.FLAGS + ", " +
							Schema.Posts.Columns.DATA + ", " +
							Schema.Posts.Columns.HASH + ") " +
							"VALUES " + values),
					(statement, start) -> {
						Serialized serialized = iterator.next();
						int flags = serialized.flags;
						if (referencesTo != null && FlagUtils.get(flags, Schema.Posts.Flags.MARK_NEW)) {
							referencesTo.clear();
							PostItem.collectReferences(referencesTo, serialized.post.comment);
							for (PostNumber reference : referencesTo) {
								if (userPosts.contains(reference)) {
									flags |= Schema.Posts.Flags.MARK_REPLY;
									replies.add(new InsertResult.Reply(serialized.post.number,
											serialized.post.comment, serialized.post.timestamp));
									break;
								}
							}
						}
						statement.bindString(start + 1, threadKey.chanName);
						statement.bindString(start + 2, threadKey.boardName);
						statement.bindString(start + 3, threadKey.threadNumber);
						statement.bindLong(start + 4, serialized.post.number.major);
						statement.bindLong(start + 5, serialized.post.number.minor);
						statement.bindLong(start + 6, flags);
						statement.bindBlob(start + 7, ProtectedPosts.bind(threadKey, serialized.post.number, serialized.data));
						statement.bindBlob(start + 8, serialized.hash);
					});
		}

		if (archiveDiff != null) archiveDiff.finish(preserveExisting);
		Cache.State state = new Cache.State(UUID.randomUUID(), newThread, archiveOperation);
		return new InsertResult(state, replies, newCount, newPosts);
	}

	private static byte[] mergeRecoveredSoyjakMedia(byte[] oldData, Post incoming) throws IOException {
		if (oldData == null) return null;
		Post cached;
		try (JsonSerial.Reader reader = JsonSerial.reader(oldData)) {
			cached = Post.deserialize(incoming.number, false, reader);
		} catch (IOException | ParseException e) {
			// A foreground recovery preserves existing rows it cannot decode.
			return null;
		}
		Post merged = cached.mergeRecoveredSoyjakMedia(incoming);
		if (merged == cached) return null;
		try (JsonSerial.Writer writer = JsonSerial.writer()) {
			merged.serialize(writer);
			return writer.build();
		}
	}

	private byte[] getPostData(long rowId) {
		String[] projection = {Schema.Posts.Columns.DATA};
		try (Cursor cursor = database.query(Schema.Posts.TABLE_NAME, projection,
				"rowid = ?", new String[] {Long.toString(rowId)}, null, null, null, "1")) {
			return cursor.moveToFirst() ? cursor.getBlob(0) : null;
		}
	}

	private final Expression.KeyLock<ThreadKey> collectLocks = new Expression.KeyLock<>();

	public Diff collectDiffPosts(@NonNull ThreadKey threadKey, Cache cache, @NonNull Cleanup cleanup,
			CancellationSignal signal) throws ParseException, OperationCanceledException {
		Objects.requireNonNull(threadKey);
		Objects.requireNonNull(cleanup);
		Cache previous = expireThreadBeforeRead(threadKey) ? null : cache;
		Diff diff = collectLocks.lock(threadKey, () -> collectDiffPostsLocked(threadKey, previous, cleanup, signal));
		if (cache == null && diff.cache.isEmpty() && migratePosts(threadKey, MigrationRequest.COLLECT_DIFF_POSTS)) {
			return collectDiffPosts(threadKey, cache, cleanup, signal);
		}
		return diff;
	}

	private Diff collectDiffPostsLocked(ThreadKey threadKey, Cache cache, Cleanup cleanup,
			CancellationSignal signal) throws ParseException, OperationCanceledException {
		switch (cleanup) {
			case NONE: {
				break;
			}
			case ERASE: {
				Expression.Filter filter = threadKey.filterMeta().build();
				database.delete(Schema.Meta.TABLE_NAME, filter.value, filter.args);
				invalidateContextSnapshots();
				break;
			}
			case OLD: {
				if (cache != null && !cache.diffItems.isEmpty() && cache.originalPostNumber != null) {
					PostNumber firstExistingPostNumber = null;
					for (Map.Entry<PostNumber, DiffItem> entry : cache.diffItems.entrySet()) {
						if (!entry.getValue().deleted) {
							PostNumber postNumber = entry.getKey();
							if (!postNumber.equals(cache.originalPostNumber) && (firstExistingPostNumber == null ||
									postNumber.compareTo(firstExistingPostNumber) < 0)) {
								firstExistingPostNumber = postNumber;
							}
						}
					}
					if (firstExistingPostNumber != null) {
						Expression.Filter filter = threadKey.filterPosts()
								.append(Expression.filterOr()
										.raw(Schema.Posts.Columns.POST_NUMBER_MAJOR + " < " +
												firstExistingPostNumber.major)
										.append(Expression.filter()
												.raw(Schema.Posts.Columns.POST_NUMBER_MAJOR + " = " +
														firstExistingPostNumber.major)
												.raw(Schema.Posts.Columns.POST_NUMBER_MINOR + " < " +
														firstExistingPostNumber.minor)))
								.raw(Schema.Posts.Columns.FLAGS + " & " + Schema.Posts.Flags.DELETED)
								.build();
						database.delete(Schema.Posts.TABLE_NAME, filter.value, filter.args);
						invalidateContextSnapshots();
					}
				}
				break;
			}
			case DELETED: {
				Expression.Filter filter = threadKey.filterPosts()
						.raw(Schema.Posts.Columns.FLAGS + " & " + Schema.Posts.Flags.DELETED)
						.build();
				database.delete(Schema.Posts.TABLE_NAME, filter.value, filter.args);
				invalidateContextSnapshots();
				break;
			}
			default: {
				throw new IllegalArgumentException();
			}
		}

		List<Extracted> extractedList = null;
		Map<PostNumber, DiffItem> newItems = null;
		PostNumber originalPostNumber = cache != null ? cache.originalPostNumber : null;
		Map<PostNumber, DiffItem> oldItems = cache != null ? cache.diffItems : Collections.emptyMap();
		ArrayList<PostNumber> existing = null;
		Map<PostNumber, Long> newPosts = null;
		Map<PostNumber, Long> deletedPosts = null;
		Map<PostNumber, Long> editedPosts = null;
		Map<PostNumber, Long> replyPosts = null;
		Cache.State state = getCacheState(threadKey);

		String[] projection = {"rowid", Schema.Posts.Columns.POST_NUMBER_MAJOR,
				Schema.Posts.Columns.POST_NUMBER_MINOR, Schema.Posts.Columns.FLAGS,
				Schema.Posts.Columns.DATA, Schema.Posts.Columns.HASH};
		Expression.Filter filter = threadKey.filterPosts().build();
		try (Cursor cursor = database.query(false, Schema.Posts.TABLE_NAME, projection,
				filter.value, filter.args, null, null, null, null, signal)) {
			while (cursor.moveToNext()) {
				long id = cursor.getLong(0);
				PostNumber postNumber = new PostNumber(cursor.getInt(1), cursor.getInt(2));
				if (existing == null) {
					existing = new ArrayList<>(cursor.getCount());
				}
				existing.add(postNumber);
				int flags = cursor.getInt(3);
				if (FlagUtils.get(flags, Schema.Posts.Flags.MARK_NEW)) {
					if (newPosts == null) {
						newPosts = new HashMap<>();
					}
					newPosts.put(postNumber, id);
				}
				if (FlagUtils.get(flags, Schema.Posts.Flags.MARK_DELETED)) {
					if (deletedPosts == null) {
						deletedPosts = new HashMap<>();
					}
					deletedPosts.put(postNumber, id);
				}
				if (FlagUtils.get(flags, Schema.Posts.Flags.MARK_EDITED)) {
					if (editedPosts == null) {
						editedPosts = new HashMap<>();
					}
					editedPosts.put(postNumber, id);
				}
				if (FlagUtils.get(flags, Schema.Posts.Flags.MARK_REPLY)) {
					if (replyPosts == null) {
						replyPosts = new HashMap<>();
					}
					replyPosts.put(postNumber, id);
				}
				boolean deleted = FlagUtils.get(flags, Schema.Posts.Flags.DELETED);
				byte[] hash = cursor.getBlob(5);
				DiffItem oldItem = oldItems.get(postNumber);
				if (oldItem == null || oldItem.deleted != deleted || !Arrays.equals(oldItem.hash, hash)) {
					if (originalPostNumber == null || postNumber.compareTo(originalPostNumber) < 0) {
						originalPostNumber = postNumber;
					}
					if (extractedList == null) {
						extractedList = new ArrayList<>();
					}
					if (newItems == null) {
						newItems = new HashMap<>(oldItems);
					}
					extractedList.add(new Extracted(ProtectedPosts.readWindow(threadKey, postNumber, cursor.getBlob(4)), postNumber, deleted));
					newItems.put(postNumber, new DiffItem(hash, deleted));
				}
			}
		}

		List<Post> changed = null;
		if (extractedList != null) {
			changed = new ArrayList<>(extractedList.size());
			for (Extracted extracted : extractedList) {
				Post post;
				try (JsonSerial.Reader reader = JsonSerial.reader(extracted.data)) {
					post = Post.deserialize(extracted.postNumber, extracted.deleted, reader);
				} catch (IOException e) {
					throw new RuntimeException(e);
				}
				changed.add(post);
			}
		}
		Collection<PostNumber> removed = Collections.emptyList();
		if (existing != null) {
			int cacheSize = (newItems != null ? newItems : oldItems).size();
			if (cacheSize > existing.size()) {
				Collections.sort(existing);
				removed = new ArrayList<>(cacheSize - existing.size());
				if (newItems == null) {
					newItems = new HashMap<>(oldItems);
				}
				Iterator<PostNumber> iterator = newItems.keySet().iterator();
				while (iterator.hasNext()) {
					PostNumber postNumber = iterator.next();
					if (Collections.binarySearch(existing, postNumber) < 0) {
						iterator.remove();
						removed.add(postNumber);
					}
				}
			}
		} else if (!oldItems.isEmpty()) {
			newItems = Collections.emptyMap();
			removed = oldItems.keySet();
		}

		if (newPosts != null && !newPosts.isEmpty() || deletedPosts != null && !deletedPosts.isEmpty() ||
				editedPosts != null && !editedPosts.isEmpty() || replyPosts != null && !replyPosts.isEmpty()) {
			database.beginTransaction();
			try {
				if (newPosts != null && !newPosts.isEmpty()) {
					updateFlags(threadKey, Expression.LongIterator.create(newPosts.values().iterator()),
							"& " + ~Schema.Posts.Flags.MARK_NEW);
				}
				if (deletedPosts != null && !deletedPosts.isEmpty()) {
					updateFlags(threadKey, Expression.LongIterator.create(deletedPosts.values().iterator()),
							"& " + ~Schema.Posts.Flags.MARK_DELETED);
				}
				if (editedPosts != null && !editedPosts.isEmpty()) {
					updateFlags(threadKey, Expression.LongIterator.create(editedPosts.values().iterator()),
							"& " + ~Schema.Posts.Flags.MARK_EDITED);
				}
				if (replyPosts != null && !replyPosts.isEmpty()) {
					updateFlags(threadKey, Expression.LongIterator.create(replyPosts.values().iterator()),
							"& " + ~Schema.Posts.Flags.MARK_REPLY);
				}
				database.setTransactionSuccessful();
			} finally {
				database.endTransaction();
			}
		}

		Cache newCache = new Cache(newItems != null ? newItems : oldItems, originalPostNumber, state);
		return new Diff(newCache, changed != null ? changed : Collections.emptyList(), removed,
				newPosts != null ? newPosts.keySet() : Collections.emptySet(),
				deletedPosts != null ? deletedPosts.keySet() : Collections.emptySet(),
				editedPosts != null ? editedPosts.keySet() : Collections.emptySet(),
				replyPosts != null ? replyPosts.keySet() : Collections.emptySet());
	}

	@SuppressWarnings("unused")
	private static final class Legacy {
		public static final class HttpValidator implements Serializable {
			public String eTag;
			public String lastModified;
		}

		public static final class Posts implements Serializable {
			public Post[] mPosts;
			public HttpValidator mHttpValidator;
			public String mArchivedThreadUriString;
			public int mUniquePosters;
			public int mPostsCount;
			public int mFilesCount;
			public int mPostsWithFilesCount;
			public String[][] mLocalAutohide;
			public boolean mAutoRefreshEnabled;
			public int mAutoRefreshInterval;
		}

		public static final class Post implements Serializable {
			public interface Flags {
				int SAGE = 0x00000001;
				int STICKY = 0x00000002;
				int CLOSED = 0x00000004;
				int ARCHIVED = 0x00000008;
				int CYCLICAL = 0x00000010;
				int POSTER_WARNED = 0x00000020;
				int POSTER_BANNED = 0x00000040;
				int ORIGINAL_POSTER = 0x00000080;
				int DEFAULT_NAME = 0x00000100;
				int BUMP_LIMIT_REACHED = 0x00000200;
			}

			public interface InternalFlags {
				int HIDDEN = 0x00010000;
				int SHOWN = 0x00020000;
				int DELETED = 0x00040000;
				int USER_POST = 0x00080000;
			}

			public int mFlags;
			public String mThreadNumber;
			public String mParentPostNumber;
			public String mPostNumber;
			public long mTimestamp;
			public String mSubject;
			public String mComment;
			public String mEditedComment;
			public String mCommentMarkup;
			public String mName;
			public String mIdentifier;
			public String mTripcode;
			public String mCapcode;
			public String mEmail;
			public Object[] mAttachments;
			public Icon[] mIcons;
		}

		public static final class FileAttachment implements Serializable {
			public String mFileUriString;
			public String mThumbnailUriString;
			public String mOriginalName;
			public int mSize;
			public int mWidth;
			public int mHeight;
			public boolean mSpoiler;
		}

		public static final class EmbeddedAttachment implements Serializable {
			public enum ContentType {AUDIO, VIDEO}

			public String mFileUriString;
			public String mThumbnailUriString;
			public String mEmbeddedType;
			public ContentType mContentType;
			public boolean mCanDownload;
			public String mForcedName;
			public String mTitle;
		}

		public static final class Icon implements Serializable {
			public String mUriString;
			public String mTitle;
		}
	}

	private static class LegacyObjectInputStream extends ObjectInputStream {
		public LegacyObjectInputStream(InputStream in) throws IOException {
			super(in);
		}

		private static final Map<String, Class<?>> TRANSFORM;

		static {
			TRANSFORM = new HashMap<>();
			TRANSFORM.put("chan.http.HttpValidator", Legacy.HttpValidator.class);
			TRANSFORM.put("chan.content.model.Posts", Legacy.Posts.class);
			TRANSFORM.put("chan.content.model.Post", Legacy.Post.class);
			TRANSFORM.put("[Lchan.content.model.Post;", Legacy.Post[].class);
			TRANSFORM.put("chan.content.model.Attachment", Object.class);
			TRANSFORM.put("[Lchan.content.model.Attachment;", Object[].class);
			TRANSFORM.put("chan.content.model.FileAttachment", Legacy.FileAttachment.class);
			TRANSFORM.put("[Lchan.content.model.FileAttachment;", Legacy.FileAttachment[].class);
			TRANSFORM.put("chan.content.model.EmbeddedAttachment", Legacy.EmbeddedAttachment.class);
			TRANSFORM.put("[Lchan.content.model.EmbeddedAttachment;", Legacy.EmbeddedAttachment[].class);
			TRANSFORM.put("chan.content.model.EmbeddedAttachment$ContentType",
					Legacy.EmbeddedAttachment.ContentType.class);
			TRANSFORM.put("chan.content.model.Icon", Legacy.Icon.class);
			TRANSFORM.put("[Lchan.content.model.Icon;", Legacy.Icon[].class);
		}

		@Override
		protected ObjectStreamClass readClassDescriptor() throws ClassNotFoundException, IOException {
			ObjectStreamClass objectStreamClass = super.readClassDescriptor();
			if (objectStreamClass != null) {
				Class<?> newClass = TRANSFORM.get(objectStreamClass.getName());
				if (newClass != null) {
					objectStreamClass = ObjectStreamClass.lookup(newClass);
				}
			}
			return objectStreamClass;
		}
	}

	private File getLegacyCacheDirectory() {
		File directory;
		if (com.mishiranu.dashchan.content.security.ProfileVault.enabled()) {
			directory = new File(com.mishiranu.dashchan.content.security.ProfileVault.directory(), "legacy-pages");
		} else {
			File external = MainApplication.getInstance().getExternalCacheDir();
			directory = external != null ? new File(external, "pages") : null;
			File recovered = new File(MainApplication.getInstance().getCacheDir(), "pages");
			if (recovered.isDirectory()) directory = recovered;
		}
		return directory != null && directory.isDirectory() ? directory : null;
	}

	private final Expression.KeyLock<ThreadKey> migrateLocks = new Expression.KeyLock<>();
	private final HashMap<ThreadKey, Set<MigrationRequest>> migrated = new HashMap<>();

	private boolean migratePosts(@NonNull ThreadKey threadKey, MigrationRequest request) {
		if (com.mishiranu.dashchan.content.security.ProfileVault.enabled()
				&& com.mishiranu.dashchan.content.security.ProfileVault.migrating()) return false;
		if (!com.mishiranu.dashchan.content.security.ProfileVault.canReadPages()) return false;
		Objects.requireNonNull(threadKey);
		synchronized (migrated) {
			Set<MigrationRequest> requests = migrated.get(threadKey);
			if (requests != null && requests.isEmpty()) {
				return false;
			}
		}
		return migrateLocks.lock(threadKey, () -> {
			synchronized (migrated) {
				Set<MigrationRequest> requests = migrated.get(threadKey);
				if (requests != null) {
					if (request != null && requests.contains(request)) {
						if (requests.size() == 1) {
							migrated.put(threadKey, Collections.emptySet());
						} else {
							HashSet<MigrationRequest> newRequests = new HashSet<>(requests);
							newRequests.remove(request);
							migrated.put(threadKey, Collections.unmodifiableSet(newRequests));
						}
						return true;
					} else {
						return false;
					}
				}
			}
			boolean success;
			try { success = migratePostsLocked(threadKey); }
			catch (com.mishiranu.dashchan.content.security.ProfileVault.PageUnavailableException e) { return false; }
			if (!success && com.mishiranu.dashchan.content.security.ProfileVault.enabled()) return false;
			synchronized (migrated) {
				if (success && request != null) {
					HashSet<MigrationRequest> newRequests = new HashSet<>(Arrays.asList(MigrationRequest.values()));
					newRequests.remove(request);
					migrated.put(threadKey, Collections.unmodifiableSet(newRequests));
				} else {
					migrated.put(threadKey, Collections.emptySet());
				}
			}
			return success;
		});
	}

	private File getPostsFile(File directory, String chanName, String boardName, String threadNumber) {
		String fileName = "posts_" + chanName + "_" + boardName + "_" + threadNumber;
		File postsFile = new File(directory, fileName);
		File tempFile = new File(directory, "temp_" + fileName);
		if (tempFile.exists()) {
			if (com.mishiranu.dashchan.content.security.VaultStreams.protectedFile(tempFile)) return tempFile;
			if ((!postsFile.exists() || !postsFile.delete()) && !tempFile.renameTo(postsFile)) {
				return null;
			}
		}
		return postsFile.exists() ? postsFile : null;
	}

	private boolean migratePostsLocked(ThreadKey threadKey) {
		File directory = getLegacyCacheDirectory();
		if (directory == null) {
			return false;
		}
		File postsFile = getPostsFile(directory, threadKey.chanName, threadKey.boardName, threadKey.threadNumber);
		if (postsFile == null) {
			postsFile = getPostsFile(directory, threadKey.chanName,
					StringUtils.nullIfEmpty(threadKey.boardName), threadKey.threadNumber);
		}
		if (postsFile == null) {
			return false;
		}

		Legacy.Posts legacyPosts;
		long time = postsFile.lastModified();
		try (LegacyObjectInputStream input = new LegacyObjectInputStream(com.mishiranu.dashchan.content.security.VaultStreams.read(postsFile))) {
			legacyPosts = (Legacy.Posts) input.readObject();
		} catch (Exception e) {
			e.printStackTrace();
			return false;
		}
		if (legacyPosts == null || legacyPosts.mPosts == null || legacyPosts.mPosts.length == 0) {
			return false;
		}

		HttpValidator validator = legacyPosts.mHttpValidator != null ? new HttpValidator
				(legacyPosts.mHttpValidator.eTag, legacyPosts.mHttpValidator.lastModified) : null;
		Uri archivedThreadUri = legacyPosts.mArchivedThreadUriString != null
				? Uri.parse(legacyPosts.mArchivedThreadUriString) : null;
		Meta meta = new Meta(validator, archivedThreadUri, legacyPosts.mUniquePosters, false, false);
		ArrayList<Post> posts = new ArrayList<>(legacyPosts.mPosts.length);
		HashMap<PostNumber, Pair<PostItem.HideState, Boolean>> flags = new HashMap<>();
		for (Legacy.Post legacyPost : legacyPosts.mPosts) {
			Post.Builder builder = new Post.Builder();
			try {
				builder.number = PostNumber.parseOrThrow(legacyPost.mPostNumber);
			} catch (Exception e) {
				if (posts.isEmpty()) {
					return false;
				}
				continue;
			}
			builder.setSage(FlagUtils.get(legacyPost.mFlags, Legacy.Post.Flags.SAGE));
			builder.setSticky(FlagUtils.get(legacyPost.mFlags, Legacy.Post.Flags.STICKY));
			builder.setClosed(FlagUtils.get(legacyPost.mFlags, Legacy.Post.Flags.CLOSED));
			builder.setArchived(FlagUtils.get(legacyPost.mFlags, Legacy.Post.Flags.ARCHIVED));
			builder.setCyclical(FlagUtils.get(legacyPost.mFlags, Legacy.Post.Flags.CYCLICAL));
			builder.setPosterWarned(FlagUtils.get(legacyPost.mFlags, Legacy.Post.Flags.POSTER_WARNED));
			builder.setPosterBanned(FlagUtils.get(legacyPost.mFlags, Legacy.Post.Flags.POSTER_BANNED));
			builder.setOriginalPoster(FlagUtils.get(legacyPost.mFlags, Legacy.Post.Flags.ORIGINAL_POSTER));
			builder.setDefaultName(FlagUtils.get(legacyPost.mFlags, Legacy.Post.Flags.DEFAULT_NAME));
			builder.setBumpLimitReached(FlagUtils.get(legacyPost.mFlags, Legacy.Post.Flags.BUMP_LIMIT_REACHED));
			boolean hidden = FlagUtils.get(legacyPost.mFlags, Legacy.Post.InternalFlags.HIDDEN);
			boolean shown = FlagUtils.get(legacyPost.mFlags, Legacy.Post.InternalFlags.SHOWN);
			boolean deleted = FlagUtils.get(legacyPost.mFlags, Legacy.Post.InternalFlags.DELETED);
			boolean userPost = FlagUtils.get(legacyPost.mFlags, Legacy.Post.InternalFlags.USER_POST);
			if (hidden || shown || userPost) {
				PostItem.HideState hideState = hidden ? PostItem.HideState.HIDDEN
						: shown ? PostItem.HideState.SHOWN : PostItem.HideState.UNDEFINED;
				flags.put(builder.number, new Pair<>(hideState, userPost));
			}
			builder.timestamp = legacyPost.mTimestamp;
			builder.subject = legacyPost.mSubject;
			builder.comment = legacyPost.mComment;
			builder.commentMarkup = legacyPost.mCommentMarkup;
			builder.name = legacyPost.mName;
			builder.identifier = legacyPost.mIdentifier;
			builder.tripcode = legacyPost.mTripcode;
			builder.capcode = legacyPost.mCapcode;
			builder.email = legacyPost.mEmail;
			if (legacyPost.mAttachments != null && legacyPost.mAttachments.length > 0) {
				builder.attachments = new ArrayList<>(legacyPost.mAttachments.length);
				for (Object legacyAttachment : legacyPost.mAttachments) {
					if (legacyAttachment instanceof Legacy.FileAttachment) {
						Legacy.FileAttachment legacyFile = (Legacy.FileAttachment) legacyAttachment;
						Uri fileUri = StringUtils.isEmpty(legacyFile.mFileUriString) ? null
								: Uri.parse(legacyFile.mFileUriString);
						Uri thumbnailUri = StringUtils.isEmpty(legacyFile.mThumbnailUriString) ? null
								: Uri.parse(legacyFile.mThumbnailUriString);
						Post.Attachment.File file = Post.Attachment.File.createExternal(fileUri, thumbnailUri,
								legacyFile.mOriginalName, legacyFile.mSize,
								legacyFile.mWidth, legacyFile.mHeight, legacyFile.mSpoiler);
						if (file != null) {
							builder.attachments.add(file);
						}
					} else if (legacyAttachment instanceof Legacy.EmbeddedAttachment) {
						Legacy.EmbeddedAttachment legacyEmbedded = (Legacy.EmbeddedAttachment) legacyAttachment;
						Uri fileUri = StringUtils.isEmpty(legacyEmbedded.mFileUriString) ? null
								: Uri.parse(legacyEmbedded.mFileUriString);
						Uri thumbnailUri = StringUtils.isEmpty(legacyEmbedded.mThumbnailUriString) ? null
								: Uri.parse(legacyEmbedded.mThumbnailUriString);
						Post.Attachment.Embedded.ContentType contentType;
						switch (legacyEmbedded.mContentType) {
							case AUDIO: {
								contentType = Post.Attachment.Embedded.ContentType.AUDIO;
								break;
							}
							case VIDEO: {
								contentType = Post.Attachment.Embedded.ContentType.VIDEO;
								break;
							}
							default: {
								contentType = null;
								break;
							}
						}
						Post.Attachment.Embedded embedded = Post.Attachment.Embedded.createExternal(false,
								fileUri, thumbnailUri, legacyEmbedded.mEmbeddedType, contentType,
								legacyEmbedded.mCanDownload, legacyEmbedded.mForcedName);
						if (embedded != null) {
							builder.attachments.add(embedded);
						}
					}
				}
			}
			if (legacyPost.mIcons != null && legacyPost.mIcons.length > 0) {
				builder.icons = new ArrayList<>(legacyPost.mIcons.length);
				for (Legacy.Icon legacyIcon : legacyPost.mIcons) {
					if (legacyIcon != null) {
						Uri uri = StringUtils.isEmpty(legacyIcon.mUriString) ? null
								: Uri.parse(legacyIcon.mUriString);
						Post.Icon icon = Post.Icon.createExternal(uri, legacyIcon.mTitle);
						if (icon != null) {
							builder.icons.add(icon);
						}
					}
				}
			}
			posts.add(builder.build(deleted));
		}

		byte[][] data = new byte[posts.size()][];
		for (int i = 0; i < posts.size(); i++) {
			try (JsonSerial.Writer writer = JsonSerial.writer()) {
				posts.get(i).serialize(writer);
				data[i] = writer.build();
			} catch (IOException e) {
				e.printStackTrace();
				return false;
			}
		}
		if (legacyPosts.mLocalAutohide != null) {
			HidePerformer hidePerformer = new HidePerformer(null);
			hidePerformer.decodeLocalFiltersLegacy(legacyPosts.mLocalAutohide);
			if (hidePerformer.hasLocalFilters()) {
				byte[] extra = null;
				try (JsonSerial.Writer writer = JsonSerial.writer()) {
					writer.startObject();
					writer.name("filters");
					hidePerformer.encodeLocalFilters(writer);
					writer.endObject();
					extra = writer.build();
				} catch (IOException e) {
					// Ignore exception
				}
				if (extra != null) {
					CommonDatabase.getInstance().getThreads().setStateExtra(false,
							threadKey.chanName, threadKey.boardName, threadKey.threadNumber, false, null, true, extra);
				}
			}
		}
		if (!flags.isEmpty()) {
			CommonDatabase.getInstance().getPosts().setFlagsMigration(threadKey.chanName,
					threadKey.boardName, threadKey.threadNumber, flags, time);
		}
		database.beginTransaction();
		try {
			try {
				upsertMeta(threadKey, time, meta);
			} catch (IOException e) {
				e.printStackTrace();
				return false;
			}
			int[] index = {0};
			Hasher hasher = Hasher.getInstanceSha256();
			Expression.batchInsert(posts.size(), 10, 8,
					values -> database.compileStatement("INSERT OR REPLACE " +
							"INTO " + Schema.Posts.TABLE_NAME + " (" +
							Schema.Posts.Columns.CHAN_NAME + ", " +
							Schema.Posts.Columns.BOARD_NAME + ", " +
							Schema.Posts.Columns.THREAD_NUMBER + ", " +
							Schema.Posts.Columns.POST_NUMBER_MAJOR + ", " +
							Schema.Posts.Columns.POST_NUMBER_MINOR + ", " +
							Schema.Posts.Columns.FLAGS + ", " +
							Schema.Posts.Columns.DATA + ", " +
							Schema.Posts.Columns.HASH + ") " +
							"VALUES " + values),
					(statement, start) -> {
						int i = index[0];
						Post post = posts.get(i);
						statement.bindString(start + 1, threadKey.chanName);
						statement.bindString(start + 2, threadKey.boardName);
						statement.bindString(start + 3, threadKey.threadNumber);
						statement.bindLong(start + 4, post.number.major);
						statement.bindLong(start + 5, post.number.minor);
						statement.bindLong(start + 6, post.deleted ? Schema.Posts.Flags.DELETED : 0);
						statement.bindBlob(start + 7, ProtectedPosts.bind(threadKey, post.number, data[i]));
						statement.bindBlob(start + 8, hasher.calculate(data[i]));
						index[0]++;
					});
			database.setTransactionSuccessful();
		} finally {
			database.endTransaction();
		}
		if (postsFile.getName().startsWith("temp_posts_")) {
			File previous = new File(directory, postsFile.getName().substring("temp_".length()));
			if (previous.exists() && !previous.delete()) return true;
		}
		postsFile.delete();
		return true;
	}
}
