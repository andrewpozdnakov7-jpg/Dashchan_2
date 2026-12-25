package com.mishiranu.dashchan.content.storage;

import chan.text.JsonSerial;
import chan.text.ParseException;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.database.CommonDatabase;
import com.mishiranu.dashchan.content.model.Post;
import com.mishiranu.dashchan.content.model.PostItem;
import com.mishiranu.dashchan.content.model.PostNumber;
import com.mishiranu.dashchan.text.HtmlParser;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.Logger;
import com.mishiranu.dashchan.util.WeakObservable;
import com.mishiranu.dashchan.content.security.ProfileVault;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

public class MyPostsStorage extends StorageManager.Storage<List<MyPostsStorage.TrackedPost>> {
	private static final int MAX_STORED_POSTS = 1000;
	private static final String KEY_DATA = "data";
	private static final String KEY_CHAN_NAME = "chanName";
	private static final String KEY_BOARD_NAME = "boardName";
	private static final String KEY_THREAD_NUMBER = "threadNumber";
	private static final String KEY_POST_NUMBER = "postNumber";
	private static final String KEY_COMMENT = "comment";
	private static final String KEY_PROTECTED_COMMENT = "protectedComment";
	private static final String KEY_TIME = "time";
	private static final String KEY_LAST_CHECKED = "lastChecked";
	private static final String KEY_THREAD_DELETED = "threadDeleted";
	private static final String KEY_TRACKING_ACTIVE = "trackingActive";
	private static final String KEY_HIDDEN_FROM_MY_POSTS = "hiddenFromMyPosts";
	private static final String KEY_REPLIES = "replies";
	private static final String KEY_REPLIES_CLEARED_THROUGH = "repliesClearedThrough";
	private static final String KEY_UNREAD = "unread";
	private static final String KEY_PUSH_PENDING = "pushPending";
	private static final String KEY_STATISTICS_ELIGIBLE = "statisticsEligible";

	// Legacy exit recovery parses a snapshot in :security, without main-process preferences.
	private static final class Holder {
		static final MyPostsStorage INSTANCE = new MyPostsStorage();
	}

	public static MyPostsStorage getInstance() {
		return Holder.INSTANCE;
	}

	public static final class ThreadKey {
		public final String chanName;
		public final String boardName;
		public final String threadNumber;

		public ThreadKey(String chanName, String boardName, String threadNumber) {
			this.chanName = chanName;
			this.boardName = StringUtils.emptyIfNull(boardName);
			this.threadNumber = threadNumber;
		}

		@Override
		public boolean equals(Object o) {
			if (o == this) {
				return true;
			}
			if (o instanceof ThreadKey) {
				ThreadKey key = (ThreadKey) o;
				return chanName.equals(key.chanName) && boardName.equals(key.boardName)
						&& threadNumber.equals(key.threadNumber);
			}
			return false;
		}

		@Override
		public int hashCode() {
			int result = chanName.hashCode();
			result = 31 * result + boardName.hashCode();
			return 31 * result + threadNumber.hashCode();
		}
	}

	public static final class Reply {
		public final PostNumber postNumber;
		public String comment;
		private String protectedComment;
		public final long time;
		public boolean unread;
		private boolean pushPending;
		private boolean statisticsEligible;

		private Reply(PostNumber postNumber, String comment, long time, boolean unread) {
			this.postNumber = postNumber;
			this.comment = comment;
			this.time = time;
			this.unread = unread;
		}

		private Reply(Reply reply) {
			this(reply.postNumber, reply.comment, reply.time, reply.unread);
			protectedComment = reply.protectedComment;
			pushPending = reply.pushPending;
			statisticsEligible = reply.statisticsEligible;
		}
	}

	public static final class TrackedPost {
		public final String chanName;
		public final String boardName;
		public final String threadNumber;
		public final PostNumber postNumber;
		public String comment;
		private String protectedComment;
		public final long time;
		public long lastChecked;
		public boolean threadDeleted;
		public boolean trackingActive = true;
		private boolean hiddenFromMyPosts;
		public PostNumber repliesClearedThrough;
		public final ArrayList<Reply> replies = new ArrayList<>();

		private TrackedPost(String chanName, String boardName, String threadNumber, PostNumber postNumber,
				String comment, long time) {
			this.chanName = chanName;
			this.boardName = StringUtils.emptyIfNull(boardName);
			this.threadNumber = threadNumber;
			this.postNumber = postNumber;
			this.comment = comment;
			this.time = time;
		}

		private TrackedPost(TrackedPost trackedPost) {
			this(trackedPost, true);
		}

		private TrackedPost(TrackedPost trackedPost, boolean includeReplies) {
			this(trackedPost.chanName, trackedPost.boardName, trackedPost.threadNumber,
					trackedPost.postNumber, trackedPost.comment, trackedPost.time);
			protectedComment = trackedPost.protectedComment;
			lastChecked = trackedPost.lastChecked;
			threadDeleted = trackedPost.threadDeleted;
			trackingActive = trackedPost.trackingActive;
			hiddenFromMyPosts = trackedPost.hiddenFromMyPosts;
			repliesClearedThrough = trackedPost.repliesClearedThrough;
			if (includeReplies) {
				for (Reply reply : trackedPost.replies) {
					replies.add(new Reply(reply));
				}
			}
		}

		public ThreadKey getThreadKey() {
			return new ThreadKey(chanName, boardName, threadNumber);
		}

		public int getUnreadCount() {
			int count = 0;
			for (Reply reply : replies) {
				if (reply.unread) {
					count++;
				}
			}
			return count;
		}

		public Reply getLatestReply() {
			return replies.isEmpty() ? null : replies.get(replies.size() - 1);
		}
	}

	public static final class ReplyItem {
		public final String chanName;
		public final String boardName;
		public final String threadNumber;
		public final PostNumber trackedPostNumber;
		public final PostNumber postNumber;
		public final String comment;
		public final long time;
		public final boolean unread;
		public final boolean threadDeleted;

		private ReplyItem(TrackedPost trackedPost, Reply reply) {
			chanName = trackedPost.chanName;
			boardName = trackedPost.boardName;
			threadNumber = trackedPost.threadNumber;
			trackedPostNumber = trackedPost.postNumber;
			postNumber = reply.postNumber;
			comment = visibleComment(trackedPost, reply);
			time = reply.time;
			unread = reply.unread;
			threadDeleted = trackedPost.threadDeleted;
		}
	}

	public enum AddReplyResult {ADDED, ALREADY_EXISTS, NOT_TRACKED}

	private final HashMap<String, TrackedPost> postsMap = new HashMap<>();
	private final ArrayList<TrackedPost> posts = new ArrayList<>();
	private final WeakObservable<Runnable> observable = new WeakObservable<>();
	private long revision;
	private volatile boolean historyLoaded, verifyingMigration;

	private MyPostsStorage() {
		super("my-posts", 1000, 5000);
		if (Preferences.isReplyHistoryDeletePending()) {
			// A previous process may have stopped before the queued file/marker cleanup finished.
			clearAllHistory(success -> {});
		} else {
			try {
				readSavedOrThrow();
				historyLoaded = true;
			} catch (IOException e) {
				android.util.Log.w("MyPostsStorage", "history_read_failed");
			}
			StatisticsStorage statistics = StatisticsStorage.getInstance();
			// Legacy/own replies seed deduplication first. New-version replies can recover a
			// delayed statistics write after process death, without recounting persisted entries.
			for (int pass = 0; pass < 2; pass++) {
				boolean count = pass != 0;
				for (TrackedPost post : posts) {
					ArrayList<PostNumber> known = new ArrayList<>();
					for (Reply reply : post.replies) if (reply.statisticsEligible == count) known.add(reply.postNumber);
					statistics.recordReplies(post.chanName, post.boardName, post.threadNumber, known, count);
				}
			}
			statistics.await(true); // Queue the legacy baseline before any new my-posts snapshot.
			if (pruneInactivePosts()) {
				serialize();
			}
		}
	}

	private static String makeKey(String chanName, String boardName, String threadNumber,
			PostNumber postNumber) {
		return chanName + "/" + StringUtils.emptyIfNull(boardName) + "/" + threadNumber + "/" + postNumber;
	}

	public WeakObservable<Runnable> getObservable() {
		return observable;
	}

	private void notifyChanged() {
		revision++;
		ConcurrentUtils.HANDLER.post(() -> {
			for (Runnable runnable : observable) {
				runnable.run();
			}
		});
	}

	private void sort() {
		Collections.sort(posts, Comparator.comparingLong((TrackedPost post) -> post.time).reversed());
	}

	// Soft retention limit: active tracking and unread replies always take precedence.
	// Call under the storage monitor, outside any iteration over posts.
	private boolean pruneInactivePosts() {
		boolean changed = false;
		for (int i = posts.size() - 1; i >= 0 && posts.size() > MAX_STORED_POSTS; i--) {
			TrackedPost post = posts.get(i);
			if (!post.trackingActive && post.getUnreadCount() == 0) {
				posts.remove(i);
				postsMap.remove(makeKey(post.chanName, post.boardName, post.threadNumber, post.postNumber));
				changed = true;
			}
		}
		return changed;
	}

	@Override
	public synchronized List<TrackedPost> onClone() {
		ArrayList<TrackedPost> result = new ArrayList<>(posts.size());
		for (TrackedPost post : posts) {
			result.add(new TrackedPost(post));
		}
		return result;
	}

	@Override
	public synchronized void onRead(InputStream input) throws IOException {
		ArrayList<TrackedPost> loaded = readHistory(input);
		posts.clear();
		posts.addAll(loaded);
		postsMap.clear();
		for (TrackedPost post : loaded) {
			postsMap.put(makeKey(post.chanName, post.boardName, post.threadNumber, post.postNumber), post);
		}
		sort();
	}

	private static ArrayList<TrackedPost> readHistory(InputStream input) throws IOException {
		ArrayList<TrackedPost> loaded = new ArrayList<>();
		HashSet<String> keys = new HashSet<>();
		boolean hasData = false;
		try {
			JsonSerial.Reader reader = JsonSerial.reader(input);
			reader.startObject();
			while (!reader.endStruct()) {
				if (!KEY_DATA.equals(reader.nextName())) {
					reader.skip();
					continue;
				}
				if (hasData) throw new IOException("Duplicate reply history");
				hasData = true;
				reader.startArray();
				while (!reader.endStruct()) {
					String chanName = null;
					String boardName = null;
					String threadNumber = null;
					PostNumber postNumber = null;
					String comment = null;
					String protectedComment = null;
					long time = 0L;
					long lastChecked = 0L;
					boolean threadDeleted = false;
					boolean trackingActive = true;
					boolean hiddenFromMyPosts = false;
					PostNumber repliesClearedThrough = null;
					ArrayList<Reply> replies = new ArrayList<>();
					reader.startObject();
					while (!reader.endStruct()) {
						switch (reader.nextName()) {
							case KEY_CHAN_NAME:
								chanName = reader.nextString();
								break;
							case KEY_BOARD_NAME:
								boardName = reader.nextString();
								break;
							case KEY_THREAD_NUMBER:
								threadNumber = reader.nextString();
								break;
							case KEY_POST_NUMBER:
								postNumber = PostNumber.parseNullable(reader.nextString());
								break;
							case KEY_COMMENT:
								comment = reader.nextString();
								break;
							case KEY_PROTECTED_COMMENT:
								protectedComment = reader.nextString();
								break;
							case KEY_TIME:
								time = reader.nextLong();
								break;
							case KEY_LAST_CHECKED:
								lastChecked = reader.nextLong();
								break;
							case KEY_THREAD_DELETED:
								threadDeleted = reader.nextBoolean();
								break;
							case KEY_TRACKING_ACTIVE:
								trackingActive = reader.nextBoolean();
								break;
							case KEY_HIDDEN_FROM_MY_POSTS:
								hiddenFromMyPosts = reader.nextBoolean();
								break;
							case KEY_REPLIES_CLEARED_THROUGH:
								repliesClearedThrough = PostNumber.parseNullable(reader.nextString());
								break;
							case KEY_REPLIES:
								reader.startArray();
								while (!reader.endStruct()) {
									PostNumber replyNumber = null;
									String replyComment = null;
									String protectedReplyComment = null;
									long replyTime = 0L;
									boolean unread = false;
									boolean pushPending = false;
									boolean statisticsEligible = false;
									reader.startObject();
									while (!reader.endStruct()) {
										switch (reader.nextName()) {
											case KEY_POST_NUMBER:
												replyNumber = PostNumber.parseNullable(reader.nextString());
												break;
											case KEY_COMMENT:
												replyComment = reader.nextString();
												break;
											case KEY_PROTECTED_COMMENT:
												protectedReplyComment = reader.nextString();
												break;
											case KEY_TIME:
												replyTime = reader.nextLong();
												break;
											case KEY_UNREAD:
												unread = reader.nextBoolean();
												break;
											case KEY_PUSH_PENDING:
												pushPending = reader.nextBoolean();
												break;
											case KEY_STATISTICS_ELIGIBLE:
												statisticsEligible = reader.nextBoolean();
												break;
											default:
												reader.skip();
												break;
										}
									}
									if (replyNumber != null) {
										Reply reply = new Reply(replyNumber, replyComment, replyTime, unread);
										reply.protectedComment = protectedReplyComment;
										reply.pushPending = pushPending;
										reply.statisticsEligible = statisticsEligible;
										replies.add(reply);
									}
								}
								break;
							default:
								reader.skip();
								break;
						}
					}
					if (!StringUtils.isEmpty(chanName) && !StringUtils.isEmpty(threadNumber)
							&& postNumber != null) {
						TrackedPost post = new TrackedPost(chanName, boardName, threadNumber,
								postNumber, comment, time);
						post.protectedComment = protectedComment;
						post.lastChecked = lastChecked;
						post.threadDeleted = threadDeleted;
						post.trackingActive = trackingActive;
						post.hiddenFromMyPosts = hiddenFromMyPosts;
						post.repliesClearedThrough = repliesClearedThrough;
						post.replies.addAll(replies);
						if (!keys.add(makeKey(chanName, boardName, threadNumber, postNumber))) {
							throw new IOException("Duplicate tracked post");
						}
						loaded.add(post);
					} else throw new IOException("Invalid tracked post");
				}
			}
			if (!hasData) throw new IOException("Missing reply history");
			return loaded;
		} catch (ParseException e) {
			throw new IOException(e);
		}
	}

	@Override
	public void onWrite(List<TrackedPost> posts, OutputStream output) throws IOException {
		if (!historyLoaded) throw new IOException("Reply history could not be read");
		writeHistory(posts, output, false);
	}

	public synchronized void writeUnprotectedCopy(OutputStream output) throws IOException {
		if (!historyLoaded) throw new IOException("Reply history could not be read");
		writeHistory(posts, output, true);
	}

	private static void writeHistory(List<TrackedPost> posts, OutputStream output, boolean unprotect) throws IOException {
		JsonSerial.Writer writer = JsonSerial.writer(output);
		writer.startObject();
		writer.name(KEY_DATA);
		writer.startArray();
		for (TrackedPost post : posts) {
			writer.startObject();
			writer.name(KEY_CHAN_NAME);
			writer.value(post.chanName);
			if (!StringUtils.isEmpty(post.boardName)) {
				writer.name(KEY_BOARD_NAME);
				writer.value(post.boardName);
			}
			writer.name(KEY_THREAD_NUMBER);
			writer.value(post.threadNumber);
			writer.name(KEY_POST_NUMBER);
			writer.value(post.postNumber.toString());
			writeComment(writer, post, null, unprotect);
			writer.name(KEY_TIME);
			writer.value(post.time);
			writer.name(KEY_LAST_CHECKED);
			writer.value(post.lastChecked);
			writer.name(KEY_THREAD_DELETED);
			writer.value(post.threadDeleted);
			writer.name(KEY_TRACKING_ACTIVE);
			writer.value(post.trackingActive);
			writer.name(KEY_HIDDEN_FROM_MY_POSTS);
			writer.value(post.hiddenFromMyPosts);
			if (post.repliesClearedThrough != null) {
				writer.name(KEY_REPLIES_CLEARED_THROUGH);
				writer.value(post.repliesClearedThrough.toString());
			}
			writer.name(KEY_REPLIES);
			writer.startArray();
			for (Reply reply : post.replies) {
				writer.startObject();
				writer.name(KEY_POST_NUMBER);
				writer.value(reply.postNumber.toString());
				writeComment(writer, post, reply, unprotect);
				writer.name(KEY_TIME);
				writer.value(reply.time);
				writer.name(KEY_UNREAD);
				writer.value(reply.unread);
				if (reply.statisticsEligible) {
					writer.name(KEY_STATISTICS_ELIGIBLE); writer.value(true);
				}
				if (reply.pushPending) {
					writer.name(KEY_PUSH_PENDING);
					writer.value(true);
				}
				writer.endObject();
			}
			writer.endArray();
			writer.endObject();
		}
		writer.endArray();
		writer.endObject();
		writer.flush();
	}

	private static String commentPurpose(TrackedPost post, Reply reply) {
		return "tracked-text/" + makeKey(post.chanName, post.boardName, post.threadNumber, post.postNumber)
				+ "/" + (reply != null ? reply.postNumber : "post");
	}

	private static String visibleComment(TrackedPost post, Reply reply) {
		String text = reply != null ? reply.comment : post.comment;
		String protectedText = reply != null ? reply.protectedComment : post.protectedComment;
		if (ProfileVault.enabled() && !ProfileVault.canReadPages()) return null;
		if (text != null || protectedText == null) return text;
		if (!ProfileVault.enabled()) return null;
		try {
			return new String(ProfileVault.decode(commentPurpose(post, reply),
					Base64.decode(protectedText, Base64.NO_WRAP)), StandardCharsets.UTF_8);
		} catch (IOException | IllegalArgumentException e) {
			return null;
		}
	}

	private static void writeComment(JsonSerial.Writer writer, TrackedPost post, Reply reply,
			boolean unprotect) throws IOException {
		String text = reply != null ? reply.comment : post.comment;
		String protectedText = reply != null ? reply.protectedComment : post.protectedComment;
		if (unprotect && protectedText != null) {
			byte[] clear = ProfileVault.decodeProtected(commentPurpose(post, reply),
					Base64.decode(protectedText, Base64.NO_WRAP));
			try {
				writer.name(KEY_COMMENT);
				writer.value(new String(clear, StandardCharsets.UTF_8));
			} finally { java.util.Arrays.fill(clear, (byte) 0); }
			return;
		}
		if (!StringUtils.isEmpty(text)) {
			if (unprotect || !ProfileVault.enabled()) {
				writer.name(KEY_COMMENT);
				writer.value(text);
				return;
			}
			throw new IOException("Tracked text needs migration");
		}
		if (protectedText != null) {
			writer.name(KEY_PROTECTED_COMMENT);
			writer.value(protectedText);
		}
	}

	private static String sealComment(TrackedPost post, Reply reply, String text) throws IOException {
		return Base64.encodeToString(ProfileVault.encodeProtected(commentPurpose(post, reply),
				text.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
	}

	private static boolean captureComment(TrackedPost post, Reply reply, String text) {
		if (StringUtils.isEmptyOrWhitespace(text)) return false;
		try {
			if (ProfileVault.enabled()) {
				String sealed = sealComment(post, reply, text);
				if (reply == null) post.protectedComment = sealed;
				else reply.protectedComment = sealed;
			} else {
				if (reply == null) post.comment = text;
				else reply.comment = text;
			}
			return true;
		} catch (IOException e) {
			// Keep the identifier and unread state. The next thread read can supply the text.
			return false;
		}
	}

	@Override
	protected boolean verifiesSavedData() { return verifyingMigration; }

	@Override
	protected void verifySaved(List<TrackedPost> expected, InputStream input) throws IOException {
		if (!verifyingMigration) return;
		List<TrackedPost> saved = readHistory(input);
		try (java.io.ByteArrayOutputStream left = new java.io.ByteArrayOutputStream();
				java.io.ByteArrayOutputStream right = new java.io.ByteArrayOutputStream()) {
			onWrite(expected, left);
			onWrite(saved, right);
			if (!java.util.Arrays.equals(left.toByteArray(), right.toByteArray())) {
				throw new IOException("Reply history verification failed");
			}
		}
		for (TrackedPost post : saved) {
			verifyProtectedComment(post, null, post.protectedComment);
			for (Reply reply : post.replies) verifyProtectedComment(post, reply, reply.protectedComment);
		}
	}

	private static void verifyProtectedComment(TrackedPost post, Reply reply, String value) throws IOException {
		if (value != null) {
			byte[] clear = ProfileVault.decodeProtected(commentPurpose(post, reply), Base64.decode(value, Base64.NO_WRAP));
			java.util.Arrays.fill(clear, (byte) 0);
		}
	}

	public void protectSavedComments() throws IOException {
		synchronized (this) {
			if (!historyLoaded) {
				if (Preferences.isReplyHistoryDeletePending()) throw new IOException("Reply history reset pending");
				readSavedOrThrow();
				historyLoaded = true;
			}
			for (TrackedPost post : posts) {
				if (!StringUtils.isEmpty(post.comment)) {
					post.protectedComment = sealComment(post, null, post.comment);
					post.comment = null;
				}
				for (Reply reply : post.replies) {
					if (!StringUtils.isEmpty(reply.comment)) {
						reply.protectedComment = sealComment(post, reply, reply.comment);
						reply.comment = null;
					}
				}
			}
			verifyingMigration = true;
			serialize();
		}
		try {
			if (!awaitSaved()) throw new IOException("Cannot protect tracked comments");
		} finally { verifyingMigration = false; }
	}

	public synchronized List<TrackedPost> getPosts() {
		List<TrackedPost> copies = onClone();
		for (TrackedPost post : copies) {
			post.comment = visibleComment(post, null);
			for (Reply reply : post.replies) reply.comment = visibleComment(post, reply);
		}
		return copies;
	}

	public synchronized boolean hasPosts() {
		return !posts.isEmpty();
	}

	public synchronized boolean hasVisiblePosts() {
		for (TrackedPost post : posts) {
			if (!post.hiddenFromMyPosts) {
				return true;
			}
		}
		return false;
	}

	public static final class PostPreviewPage {
		public final List<TrackedPost> posts;
		public final boolean hasMore;
		public final long revision;

		private PostPreviewPage(List<TrackedPost> posts, boolean hasMore, long revision) {
			this.posts = posts;
			this.hasMore = hasMore;
			this.revision = revision;
		}
	}

	public synchronized boolean isPostPreviewCurrent(long revision) {
		return this.revision == revision;
	}

	/** One local UI page only: do not copy replies or the already displayed prefix. */
	public synchronized PostPreviewPage getVisiblePostPreviews(int offset, int limit) {
		if (offset < 0 || limit <= 0) {
			throw new IllegalArgumentException();
		}
		ArrayList<TrackedPost> result = new ArrayList<>();
		for (TrackedPost post : posts) {
			if (!post.hiddenFromMyPosts) {
				if (offset > 0) {
					offset--;
					continue;
				}
				if (result.size() == limit) {
					return new PostPreviewPage(result, true, revision);
				}
				TrackedPost preview = new TrackedPost(post, false);
				preview.comment = visibleComment(post, null);
				result.add(preview);
			}
		}
		return new PostPreviewPage(result, false, revision);
	}

	public synchronized void clearMyPostsList() {
		boolean changed = false;
		for (TrackedPost post : posts) {
			if (!post.hiddenFromMyPosts) {
				post.hiddenFromMyPosts = true;
				changed = true;
			}
		}
		// Clearing this view must not change tracking, replies or notification state.
		if (changed) {
			serialize();
			notifyChanged();
		}
	}

	public synchronized List<ReplyItem> getUnreadReplies() {
		return getReplies(true, 0);
	}

	public synchronized List<ReplyItem> getRecentReplies(int limit) {
		return getReplies(false, limit);
	}

	private List<ReplyItem> getReplies(boolean unreadOnly, int limit) {
		HashMap<String, ReplyItem> repliesMap = new HashMap<>();
		for (TrackedPost trackedPost : posts) {
			for (Reply reply : trackedPost.replies) {
				if (unreadOnly && !reply.unread) {
					continue;
				}
				String key = trackedPost.chanName + "/" + trackedPost.boardName + "/"
						+ trackedPost.threadNumber + "/" + reply.postNumber;
				ReplyItem existing = repliesMap.get(key);
				if (existing == null || reply.unread && !existing.unread) {
					repliesMap.put(key, new ReplyItem(trackedPost, reply));
				}
			}
		}
		ArrayList<ReplyItem> result = new ArrayList<>(repliesMap.values());
		Collections.sort(result, (first, second) -> {
			int compare = Long.compare(second.time, first.time);
			return compare != 0 ? compare : second.postNumber.compareTo(first.postNumber);
		});
		if (limit > 0 && result.size() > limit) {
			return new ArrayList<>(result.subList(0, limit));
		}
		return result;
	}

	public synchronized List<ThreadKey> getThreadKeys() {
		return getThreadKeys(true);
	}

	public synchronized java.util.Map<ThreadKey, Long> getLastOwnPostTimes() {
		java.util.HashMap<ThreadKey, Long> times = new java.util.HashMap<>();
		for (TrackedPost post : posts) {
			times.merge(post.getThreadKey(), post.time, Math::max);
		}
		return times;
	}

	public synchronized List<ThreadKey> getActiveThreadKeys() {
		return getThreadKeys(false);
	}

	public static List<ThreadKey> readActiveExitThreads(InputStream input) throws IOException {
		return getThreadKeys(readHistory(input), false);
	}

	private List<ThreadKey> getThreadKeys(boolean includeDeleted) {
		return getThreadKeys(posts, includeDeleted);
	}

	private static List<ThreadKey> getThreadKeys(List<TrackedPost> posts, boolean includeDeleted) {
		LinkedHashSet<ThreadKey> keys = new LinkedHashSet<>();
		for (TrackedPost post : posts) {
			if (post.trackingActive && (includeDeleted || !post.threadDeleted)) {
				keys.add(post.getThreadKey());
			}
		}
		return new ArrayList<>(keys);
	}

	public synchronized boolean hasThread(ThreadKey key) {
		for (TrackedPost post : posts) {
			if (post.trackingActive && post.getThreadKey().equals(key)) {
				return true;
			}
		}
		return false;
	}

	public synchronized int getUnreadCount() {
		HashSet<String> unread = new HashSet<>();
		for (TrackedPost post : posts) {
			for (Reply reply : post.replies) {
				if (reply.unread) {
					unread.add(post.chanName + "/" + post.boardName + "/" + post.threadNumber
							+ "/" + reply.postNumber);
				}
			}
		}
		return unread.size();
	}

	public synchronized void add(String chanName, String boardName, String threadNumber,
			PostNumber postNumber, String comment, long time) {
		Objects.requireNonNull(chanName);
		Objects.requireNonNull(threadNumber);
		Objects.requireNonNull(postNumber);
		String key = makeKey(chanName, boardName, threadNumber, postNumber);
		TrackedPost existing = postsMap.get(key);
		if (existing == null) {
			TrackedPost post = new TrackedPost(chanName, boardName, threadNumber, postNumber,
					null, time > 0L ? time : System.currentTimeMillis());
			captureComment(post, null, comment);
			postsMap.put(key, post);
			posts.add(post);
			sort();
			pruneInactivePosts();
			serialize();
			notifyChanged();
		} else if (existing.protectedComment == null && StringUtils.isEmpty(existing.comment) && captureComment(existing, null, comment)) {
			serialize();
			notifyChanged();
		}
	}

	public synchronized AddReplyResult addReply(String chanName, String boardName, String threadNumber,
			PostNumber trackedPostNumber, PostNumber replyPostNumber, String comment, long time) {
		return addReply(chanName, boardName, threadNumber, trackedPostNumber, replyPostNumber, comment, time, false);
	}

	public synchronized AddReplyResult addReply(String chanName, String boardName, String threadNumber,
			PostNumber trackedPostNumber, PostNumber replyPostNumber, String comment, long time, boolean fromPush) {
		Objects.requireNonNull(chanName);
		Objects.requireNonNull(threadNumber);
		Objects.requireNonNull(trackedPostNumber);
		Objects.requireNonNull(replyPostNumber);
		TrackedPost trackedPost = postsMap.get(makeKey(chanName, boardName, threadNumber, trackedPostNumber));
		if (trackedPost == null || !trackedPost.trackingActive) {
			return AddReplyResult.NOT_TRACKED;
		}
		if (trackedPost.repliesClearedThrough != null
				&& replyPostNumber.compareTo(trackedPost.repliesClearedThrough) <= 0) {
			return AddReplyResult.ALREADY_EXISTS;
		}
		for (Reply reply : trackedPost.replies) {
			if (reply.postNumber.equals(replyPostNumber)) {
				return AddReplyResult.ALREADY_EXISTS;
			}
		}
		boolean unread = !getReplyNumbers(trackedPost.getThreadKey(), false).contains(replyPostNumber);
		Reply newReply = new Reply(replyPostNumber, null,
				time > 0L ? time : System.currentTimeMillis(), unread);
		captureComment(trackedPost, newReply, comment);
		newReply.pushPending = fromPush && unread;
		trackedPost.replies.add(newReply);
		Collections.sort(trackedPost.replies, Comparator.comparing(reply -> reply.postNumber));
		StatisticsStorage statistics = StatisticsStorage.getInstance();
		boolean own = postsMap.containsKey(makeKey(chanName, boardName, threadNumber, replyPostNumber));
		newReply.statisticsEligible = !own;
		statistics.recordReplies(chanName, boardName, threadNumber, Collections.singleton(replyPostNumber), !own);
		statistics.await(true); // Counts and deduplication are queued together, ahead of the reply list.
		serialize();
		notifyChanged();
		return AddReplyResult.ADDED;
	}

	public synchronized Reply getPendingPushReply(String chanName, String boardName, String threadNumber,
			PostNumber trackedPostNumber, PostNumber replyPostNumber) {
		TrackedPost post = postsMap.get(makeKey(chanName, boardName, threadNumber, trackedPostNumber));
		if (post != null && post.trackingActive && (post.repliesClearedThrough == null
				|| replyPostNumber.compareTo(post.repliesClearedThrough) > 0)) {
			for (Reply reply : post.replies) {
				if (reply.postNumber.equals(replyPostNumber) && reply.pushPending && reply.unread) {
					Reply result = new Reply(reply);
					result.comment = visibleComment(post, reply);
					return result;
				}
			}
		}
		return null;
	}

	/** Eligibility is rechecked after network I/O; a read/clear/untrack must not resurrect a reply. */
	public synchronized boolean needsPushReplyText(String chanName, String boardName, String threadNumber,
			PostNumber trackedPostNumber, PostNumber replyPostNumber) {
		TrackedPost post = postsMap.get(makeKey(chanName, boardName, threadNumber, trackedPostNumber));
		if (post == null || !post.trackingActive || post.repliesClearedThrough != null
				&& replyPostNumber.compareTo(post.repliesClearedThrough) <= 0) return false;
		for (Reply reply : post.replies) if (reply.postNumber.equals(replyPostNumber)) {
			return reply.unread && (reply.protectedComment == null && StringUtils.isEmptyOrWhitespace(reply.comment));
		}
		return true;
	}
	public synchronized boolean updatePushReplyText(String chanName, String boardName, String threadNumber,
			PostNumber trackedPostNumber, PostNumber replyPostNumber, String text) {
		if (StringUtils.isEmptyOrWhitespace(text) || !needsPushReplyText(chanName, boardName, threadNumber, trackedPostNumber, replyPostNumber)) return false;
		boolean changed = false;
		for (TrackedPost post : posts) if (post.trackingActive && post.chanName.equals(chanName)
				&& post.boardName.equals(StringUtils.emptyIfNull(boardName)) && post.threadNumber.equals(threadNumber)) {
			for (Reply reply : post.replies) if (reply.postNumber.equals(replyPostNumber)
					&& (reply.protectedComment == null && StringUtils.isEmptyOrWhitespace(reply.comment))) changed |= captureComment(post, reply, text);
		}
		if (changed) { serialize(); notifyChanged(); }
		return changed;
	}

	public synchronized boolean isPushPending(String chanName, String boardName, String threadNumber,
			PostNumber replyPostNumber) {
		for (TrackedPost post : posts) {
			if (post.chanName.equals(chanName) && post.boardName.equals(StringUtils.emptyIfNull(boardName))
					&& post.threadNumber.equals(threadNumber)
					&& getPendingPushReply(chanName, boardName, threadNumber, post.postNumber, replyPostNumber) != null) {
				return true;
			}
		}
		return false;
	}

	public synchronized void completePushReply(String chanName, String boardName, String threadNumber,
			PostNumber trackedPostNumber, PostNumber replyPostNumber) {
		TrackedPost post = postsMap.get(makeKey(chanName, boardName, threadNumber, trackedPostNumber));
		if (post != null) {
			for (Reply reply : post.replies) {
				if (reply.postNumber.equals(replyPostNumber) && reply.pushPending) {
					reply.pushPending = false;
					serialize();
					return;
				}
			}
		}
	}

	public synchronized void remove(String chanName, String boardName, String threadNumber,
			PostNumber postNumber) {
		TrackedPost post = postsMap.remove(makeKey(chanName, boardName, threadNumber, postNumber));
		if (post != null) {
			posts.remove(post);
			serialize();
			notifyChanged();
		}
	}

	public synchronized void deactivateTracking(String chanName, String boardName, String threadNumber,
			PostNumber postNumber) {
		TrackedPost post = postsMap.get(makeKey(chanName, boardName, threadNumber, postNumber));
		if (post != null && post.trackingActive) {
			post.trackingActive = false;
			pruneInactivePosts();
			serialize();
			notifyChanged();
		}
	}

	public synchronized void deactivateAllTracking() {
		boolean changed = false;
		for (TrackedPost post : posts) {
			if (post.trackingActive) {
				post.trackingActive = false;
				changed = true;
			}
		}
		if (changed) {
			pruneInactivePosts();
			serialize();
			notifyChanged();
		}
	}

	public synchronized Set<PostNumber> getUnreadReplyNumbers(String chanName, String boardName, String threadNumber) {
		return getReplyNumbers(new ThreadKey(chanName, boardName, threadNumber), true);
	}

	private Set<PostNumber> getReplyNumbers(ThreadKey key, boolean unread) {
		HashSet<PostNumber> numbers = new HashSet<>();
		for (TrackedPost post : posts) {
			if (post.getThreadKey().equals(key)) {
				for (Reply reply : post.replies) {
					if (reply.unread == unread) numbers.add(reply.postNumber);
				}
			}
		}
		return numbers;
	}

	/** Mark the exact replies presented to the user, including duplicate references to own posts. */
	public synchronized Set<PostNumber> markRepliesRead(String chanName, String boardName, String threadNumber,
			Set<PostNumber> postNumbers) {
		if (postNumbers.isEmpty()) return Collections.emptySet();
		ThreadKey key = new ThreadKey(chanName, boardName, threadNumber);
		HashSet<PostNumber> changed = new HashSet<>();
		for (TrackedPost post : posts) {
			if (post.getThreadKey().equals(key)) {
				for (Reply reply : post.replies) {
					if (reply.unread && postNumbers.contains(reply.postNumber)) {
						reply.unread = false;
						changed.add(reply.postNumber);
					}
				}
			}
		}
		if (!changed.isEmpty()) {
			pruneInactivePosts();
			serialize();
			notifyChanged();
		}
		return changed;
	}

	public synchronized void markAllRead() {
		boolean changed = false;
		for (TrackedPost post : posts) {
			for (Reply reply : post.replies) {
				if (reply.unread) {
					reply.unread = false;
					changed = true;
				}
			}
		}
		if (changed) {
			pruneInactivePosts();
			serialize();
			notifyChanged();
		}
	}

	public synchronized void clearReplyHistory() {
		boolean changed = false;
		for (TrackedPost post : posts) {
			for (Reply reply : post.replies) {
				if (post.repliesClearedThrough == null
						|| reply.postNumber.compareTo(post.repliesClearedThrough) > 0) {
					post.repliesClearedThrough = reply.postNumber;
				}
			}
			if (!post.replies.isEmpty()) {
				post.replies.clear();
				changed = true;
			}
		}
		if (changed) {
			pruneInactivePosts();
			serialize();
			notifyChanged();
		}
	}

	private final ArrayList<Consumer<Boolean>> eraseCallbacks = new ArrayList<>();

	private void finishErase(boolean success) {
		ArrayList<Consumer<Boolean>> callbacks;
		synchronized (this) {
			callbacks = new ArrayList<>(eraseCallbacks);
			eraseCallbacks.clear();
		}
		for (Consumer<Boolean> callback : callbacks) callback.accept(success);
	}

	/** Clears own posts and replies, including the persistent recovery copies. */
	public synchronized void clearAllHistory(Consumer<Boolean> completion) {
		eraseCallbacks.add(completion);
		if (eraseCallbacks.size() > 1) return;
		historyLoaded = false;
		posts.clear();
		postsMap.clear();
		notifyChanged();
		deleteSavedData(filesDeleted -> {
			if (!filesDeleted) {
				finishErase(false);
				return;
			}
			try {
				CommonDatabase.getInstance().getPosts().clearUserPostFlags(success -> {
					if (success) {
						historyLoaded = true;
						Preferences.setReplyHistoryDeletePending(false);
					}
					finishErase(success);
				});
			} catch (RuntimeException e) {
				Logger.write(Logger.Type.ERROR, "MyPostsStorage", "clear_markers_enqueue_failed",
						e.getClass().getSimpleName());
				finishErase(false);
			}
		});
	}

	public synchronized void setThreadDeleted(ThreadKey key, boolean deleted) {
		boolean changed = false;
		for (TrackedPost post : posts) {
			if (post.getThreadKey().equals(key) && post.threadDeleted != deleted) {
				post.threadDeleted = deleted;
				post.lastChecked = System.currentTimeMillis();
				changed = true;
			}
		}
		if (changed) {
			serialize();
			notifyChanged();
		}
	}

	public synchronized void updateThread(ThreadKey key, List<Post> threadPosts) {
		updateThread(key, threadPosts, false);
	}

	public synchronized int updateThread(ThreadKey key, List<Post> threadPosts, boolean collectDiagnostics) {
		ArrayList<TrackedPost> tracked = new ArrayList<>();
		HashMap<PostNumber, TrackedPost> trackedByNumber = new HashMap<>();
		HashMap<TrackedPost, HashMap<PostNumber, Reply>> knownRepliesByTrackedPost = new HashMap<>();
		for (TrackedPost post : posts) {
			if (post.trackingActive && post.getThreadKey().equals(key)) {
				tracked.add(post);
				trackedByNumber.put(post.postNumber, post);
				HashMap<PostNumber, Reply> knownReplies = new HashMap<>();
				for (Reply reply : post.replies) {
					knownReplies.put(reply.postNumber, reply);
				}
				knownRepliesByTrackedPost.put(post, knownReplies);
			}
		}
		if (tracked.isEmpty()) {
			return 0;
		}
		Set<PostNumber> readReplies = null;
		HashSet<PostNumber> newTrackedReplies = collectDiagnostics ? new HashSet<>() : null;
		long now = System.currentTimeMillis();
		boolean changed = false;
		LinkedHashSet<PostNumber> received = new LinkedHashSet<>();
		LinkedHashSet<PostNumber> ownReplies = new LinkedHashSet<>();
		for (TrackedPost trackedPost : tracked) {
			if (trackedPost.threadDeleted) {
				trackedPost.threadDeleted = false;
				changed = true;
			}
			trackedPost.lastChecked = now;
		}
		for (Post post : threadPosts) {
			TrackedPost ownPost = trackedByNumber.get(post.number);
			if (ownPost != null && ownPost.protectedComment == null && StringUtils.isEmpty(ownPost.comment)) {
				String comment = HtmlParser.clear(post.comment);
				changed |= captureComment(ownPost, null, comment);
			}
			Set<PostNumber> references = PostItem.collectReferences(null, post.comment);
			if (references == null) {
				continue;
			}
			String clearedComment = null;
			for (PostNumber reference : references) {
				TrackedPost trackedPost = trackedByNumber.get(reference);
				if (trackedPost == null || post.number.equals(trackedPost.postNumber)) {
					continue;
				}
				if (trackedPost.repliesClearedThrough != null
						&& post.number.compareTo(trackedPost.repliesClearedThrough) <= 0) {
					continue;
				}
				boolean own = postsMap.containsKey(makeKey(key.chanName, key.boardName, key.threadNumber, post.number));
				(own ? ownReplies : received).add(post.number);
				HashMap<PostNumber, Reply> knownReplies = knownRepliesByTrackedPost.get(trackedPost);
				Reply knownReply = knownReplies.get(post.number);
				if (knownReply == null) {
					if (readReplies == null) readReplies = getReplyNumbers(key, false);
					boolean unread = !readReplies.contains(post.number);
					if (newTrackedReplies != null && !own && unread) newTrackedReplies.add(post.number);
					if (clearedComment == null) {
						clearedComment = HtmlParser.clear(post.comment);
					}
					Reply reply = new Reply(post.number, null, post.timestamp, unread);
					captureComment(trackedPost, reply, clearedComment);
					reply.statisticsEligible = !own;
					trackedPost.replies.add(reply);
					knownReplies.put(post.number, reply);
					changed = true;
				} else if (knownReply.protectedComment == null && StringUtils.isEmpty(knownReply.comment)) {
					if (clearedComment == null) {
						clearedComment = HtmlParser.clear(post.comment);
					}
					changed |= captureComment(trackedPost, knownReply, clearedComment);
				}
			}
		}
		for (TrackedPost trackedPost : tracked) {
			Collections.sort(trackedPost.replies,
					Comparator.comparing(reply -> reply.postNumber));
		}
		StatisticsStorage statistics = StatisticsStorage.getInstance();
		statistics.recordReplies(key.chanName, key.boardName, key.threadNumber, ownReplies, false);
		statistics.recordReplies(key.chanName, key.boardName, key.threadNumber, received, true);
		statistics.await(true);
		if (changed) {
			serialize();
			notifyChanged();
		}
		return newTrackedReplies != null ? newTrackedReplies.size() : 0;
	}
}
