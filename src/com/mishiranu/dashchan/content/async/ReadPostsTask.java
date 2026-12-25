package com.mishiranu.dashchan.content.async;

import android.net.Uri;
import android.os.CancellationSignal;
import android.util.Log;
import chan.content.Chan;
import chan.content.ChanConfiguration;
import chan.content.ChanPerformer;
import chan.content.ExtensionException;
import chan.content.InvalidResponseException;
import chan.content.RedirectException;
import chan.content.ThreadRedirectException;
import chan.content.model.SinglePost;
import chan.http.HttpException;
import chan.http.HttpHolder;
import chan.http.HttpValidator;
import chan.util.CommonUtils;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.NetworkObserver;
import com.mishiranu.dashchan.chan.pikabu.PikabuReadData;
import com.mishiranu.dashchan.chan.pikabu.PikabuChanPerformer;
import com.mishiranu.dashchan.content.OwnPostRegistration;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.database.CommonDatabase;
import com.mishiranu.dashchan.content.database.PagesDatabase;
import com.mishiranu.dashchan.content.database.PendingRepliesDatabase;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.content.model.PendingReply;
import com.mishiranu.dashchan.content.model.PendingUserPost;
import com.mishiranu.dashchan.content.model.Post;
import com.mishiranu.dashchan.content.model.PostNumber;
import com.mishiranu.dashchan.content.push.ReplyPushManager;
import com.mishiranu.dashchan.content.storage.MyPostsStorage;
import com.mishiranu.dashchan.content.service.WatcherScheduleStore;
import com.mishiranu.dashchan.content.service.WatcherSiteAvailability;
import com.mishiranu.dashchan.content.service.WatcherService;
import com.mishiranu.dashchan.util.NetworkActivityDiagnostics;
import com.mishiranu.dashchan.util.NetworkActivityCheck;
import com.mishiranu.dashchan.content.storage.SoyjakPendingMediaStorage;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.Logger;
import com.mishiranu.dashchan.util.NetworkDiagnostics;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

public class ReadPostsTask extends HttpHolderTask<Void, ReadPostsTask.Result> {
	private final Callback callback;
	private final Chan chan;
	private final String boardName;
	private final String threadNumber;
	private final boolean loadFullThread;
	private final HashSet<PendingUserPost> pendingUserPosts;

	public interface Callback {
		void onPendingUserPostsConsumed(Set<PendingUserPost> pendingUserPosts);
		void onReadPostsSuccess(PagesDatabase.Cache.State cacheState,
				List<PagesDatabase.InsertResult.Reply> replies, Integer newCount);
		void onReadPostsRedirect(RedirectException.Target target);
		void onReadPostsFail(ErrorItem errorItem);
		default void onReadPostsSkipped() { onReadPostsFail(new ErrorItem(ErrorItem.Type.UNKNOWN)); }
		default void onReadPostsSkipped(boolean networkBlocked) { onReadPostsSkipped(); }
	}

	public interface Result {
		class Skipped implements Result {}
		class Success implements Result {
			public final PagesDatabase.Cache.State cacheState;
			public final Set<PendingUserPost> removedPendingUserPosts;
			public final List<PagesDatabase.InsertResult.Reply> replies;
			public final Integer newCount;
			public final int newPosts;
			public final boolean confirmedRead;

			public Success(PagesDatabase.Cache.State cacheState, Set<PendingUserPost> removedPendingUserPosts,
					List<PagesDatabase.InsertResult.Reply> replies, Integer newCount) {
				this(cacheState, removedPendingUserPosts, replies, newCount, 0);
			}

			public Success(PagesDatabase.Cache.State cacheState, Set<PendingUserPost> removedPendingUserPosts,
					List<PagesDatabase.InsertResult.Reply> replies, Integer newCount, int newPosts) {
				this(cacheState, removedPendingUserPosts, replies, newCount, newPosts, true);
			}

			public Success(PagesDatabase.Cache.State cacheState, Set<PendingUserPost> removedPendingUserPosts,
					List<PagesDatabase.InsertResult.Reply> replies, Integer newCount, int newPosts, boolean confirmedRead) {
				this.cacheState = cacheState;
				this.removedPendingUserPosts = removedPendingUserPosts;
				this.replies = replies;
				this.newCount = newCount;
				this.newPosts = newPosts;
				this.confirmedRead = confirmedRead;
			}
		}

		class Redirect implements Result {
			public final RedirectException.Target target;

			public Redirect(RedirectException.Target target) {
				this.target = target;
			}
		}

		class Fail implements Result {
			public final ErrorItem errorItem;

			public Fail(ErrorItem errorItem) {
				this.errorItem = errorItem;
			}
		}
	}

	private static class UpdateMeta {
		public final boolean deleted;
		public final boolean error;

		private UpdateMeta(boolean deleted, boolean error) {
			this.deleted = deleted;
			this.error = error;
		}

		public boolean isChanged(PagesDatabase.Meta meta) {
			return meta != null && (meta.deleted != deleted || meta.error != error);
		}
	}

	private final ChanPerformer.ReadPostsResult recovered;
	private final NetworkDiagnostics.Origin requestOrigin;
	private final NetworkDiagnostics.PostTrace postTrace;
	private final boolean automatic, observation;
	private final long queuedAt = System.currentTimeMillis();
	private PagesDatabase.ThreadKey scheduleLease;
	private boolean automaticSiteLease;
	private HttpException observedHttpFailure;
	private NetworkActivityCheck networkCheck;
	private Result checkResult;
	private String checkMode = "unknown";
	private int trackedNewReplies;

	public ReadPostsTask(Callback callback, Chan chan, String boardName, String threadNumber,
			boolean loadFullThread, Collection<PendingUserPost> pendingUserPosts) {
		this(callback, chan, boardName, threadNumber, loadFullThread, pendingUserPosts, null);
	}

	public ReadPostsTask(Callback callback, Chan chan, String boardName, String threadNumber,
			boolean loadFullThread, Collection<PendingUserPost> pendingUserPosts, ChanPerformer.ReadPostsResult recovered) {
		this(callback, chan, boardName, threadNumber, loadFullThread, pendingUserPosts, recovered,
				NetworkDiagnostics.Origin.UNSPECIFIED, null);
	}

	public ReadPostsTask(Callback callback, Chan chan, String boardName, String threadNumber,
			boolean loadFullThread, Collection<PendingUserPost> pendingUserPosts, ChanPerformer.ReadPostsResult recovered,
			NetworkDiagnostics.Origin requestOrigin, NetworkDiagnostics.PostTrace postTrace) {
		this(callback, chan, boardName, threadNumber, loadFullThread, pendingUserPosts, recovered,
				requestOrigin, postTrace, false);
	}

	public ReadPostsTask(Callback callback, Chan chan, String boardName, String threadNumber,
			boolean loadFullThread, Collection<PendingUserPost> pendingUserPosts, ChanPerformer.ReadPostsResult recovered,
			NetworkDiagnostics.Origin requestOrigin, NetworkDiagnostics.PostTrace postTrace, boolean automatic) {
		this(callback, chan, boardName, threadNumber, loadFullThread, pendingUserPosts, recovered,
				requestOrigin, postTrace, automatic, false);
	}

	public ReadPostsTask(Callback callback, Chan chan, String boardName, String threadNumber,
			boolean loadFullThread, Collection<PendingUserPost> pendingUserPosts, ChanPerformer.ReadPostsResult recovered,
			NetworkDiagnostics.Origin requestOrigin, NetworkDiagnostics.PostTrace postTrace, boolean automatic, boolean observation) {
		super(chan);
		this.callback = callback;
		this.chan = chan;
		this.boardName = boardName;
		this.threadNumber = threadNumber;
		this.loadFullThread = loadFullThread;
		this.recovered = recovered;
		this.requestOrigin = requestOrigin;
		this.postTrace = postTrace;
		this.automatic = automatic;
		this.observation = automatic && observation;
		this.pendingUserPosts = pendingUserPosts != null ? new HashSet<>(pendingUserPosts) : null;
	}

	public boolean mayUsePikabuPartial() {
		return observation && Preferences.isAdaptiveWatcherEnabled() && chan.performer instanceof PikabuChanPerformer
				&& recovered == null && !loadFullThread && postTrace == null
				&& (pendingUserPosts == null || pendingUserPosts.isEmpty());
	}

	private MyPostsStorage.ThreadKey getTrackedThreadKey() {
		return new MyPostsStorage.ThreadKey(chan.name, boardName, threadNumber);
	}

	private void updateTrackedThread(List<Post> posts) {
		if (Preferences.isTrackMyPostsEnabled()) {
			MyPostsStorage storage = MyPostsStorage.getInstance();
			MyPostsStorage.ThreadKey key = getTrackedThreadKey();
			if (storage.hasThread(key)) {
				trackedNewReplies += storage.updateThread(key, posts, networkCheck != null);
			}
		}
	}

	private boolean reconcilePendingReplies(PagesDatabase.ThreadKey key, List<Post> readPosts,
			PostNumber originalPostNumber, boolean includeCache) {
		if (isCancelled() || (!Preferences.isTrackMyPostsEnabled() && !Preferences.isShowMyPosts())) return false;
		try {
			List<PendingReply> receipts = PendingRepliesDatabase.list(key);
			if (receipts.isEmpty()) return false;
			List<Post> candidates = includeCache ? mergeCachedPendingReplyCandidates(key, receipts, readPosts) : readPosts;
			if (candidates == null || candidates.isEmpty() || isCancelled()) return false;
			if (!Preferences.isTrackMyPostsEnabled() && !Preferences.isShowMyPosts()) return false;
			PostNumber op = originalPostNumber != null ? originalPostNumber : PostNumber.parseNullable(threadNumber);
			List<Post> matched = PendingRepliesDatabase.resolve(key, receipts, candidates, op);
			if (matched.isEmpty() || !Preferences.isTrackMyPostsEnabled()) return false;
			for (Post post : matched) {
				MyPostsStorage.getInstance().add(chan.name, boardName, threadNumber, post.number,
						post.comment, post.timestamp);
				ReplyPushManager.onPostTracked(MainApplication.getInstance(), chan.name, boardName, threadNumber,
						post.number);
			}
			updateTrackedThread(candidates);
			return true;
		} catch (RuntimeException e) {
			Logger.write(Logger.Type.ERROR, "PendingReply", "resolve_failed", e.getClass().getSimpleName());
			return false;
		}
	}

	private List<Post> mergeCachedPendingReplyCandidates(PagesDatabase.ThreadKey key, List<PendingReply> receipts,
			List<Post> readPosts) {
		PagesDatabase pages = PagesDatabase.getInstance();
		PostNumber cachedThrough = pages.getLastKnownPostNumber(key);
		if (cachedThrough == null) return readPosts;
		PostNumber after = PendingReply.cacheAfter(receipts, cachedThrough);
		if (cachedThrough.equals(after)) return readPosts;
		TreeMap<PostNumber, Post> candidates = new TreeMap<>();
		for (Post post : readPosts) candidates.put(post.number, post);
		CancellationSignal signal = new CancellationSignal();
		// Reuse the cache reader's per-row and per-page limits. Do not match from an incomplete tail.
		for (int i = 0; i < 4 && !isCancelled(); i++) {
			PagesDatabase.ContextPage page = pages.readContextPage(key, after, null, candidates.navigableKeySet(), signal);
			if (page.skipped() || page.last() == null || page.last().equals(after)) return null;
			for (Post post : page.posts()) {
				if (!post.deleted) candidates.put(post.number, post);
			}
			if (page.last().compareTo(cachedThrough) >= 0) return new ArrayList<>(candidates.values());
			after = page.last();
		}
		return null;
	}

	private void markTrackedThreadDeleted() {
		if (Preferences.isTrackMyPostsEnabled()) {
			MyPostsStorage storage = MyPostsStorage.getInstance();
			MyPostsStorage.ThreadKey key = getTrackedThreadKey();
			if (storage.hasThread(key)) {
				storage.setThreadDeleted(key, true);
			}
		}
	}

	@Override
	protected Result run(HttpHolder holder) {
		String reason = recovered != null ? "recovered" : postTrace != null ? "after_post"
				: automatic ? observation ? "automatic" : "screen_timer"
				: requestOrigin == NetworkDiagnostics.Origin.THREAD_SCREEN ? "screen_manual" : "manual";
		networkCheck = NetworkActivityCheck.start(chan, boardName, threadNumber, requestOrigin, reason,
				loadFullThread, Preferences.isAdaptiveWatcherEnabled());
		holder.setNetworkActivityCheck(networkCheck);
		try {
			checkResult = runScheduled(holder);
		} catch (com.mishiranu.dashchan.content.security.ProfileVault.PageUnavailableException e) {
			checkResult = protectedProfileSkipped();
		}
		return checkResult;
	}

	private boolean isAutomaticForumExcluded() {
		if (!automatic || WatcherService.isForumCheckAllowed(chan.name, boardName, threadNumber)) return false;
		checkMode = "forum_disabled";
		if (networkCheck != null) networkCheck.event("watcher_read_deferred reason=forum_disabled", false);
		return true;
	}

	private boolean isAutomaticNetworkBlocked() {
		if (!automatic || recovered != null || chan.configuration.getOption(ChanConfiguration.OPTION_LOCAL_MODE)
				|| !NetworkObserver.getInstance().isNetworkAccessBlocked()) return false;
		return markAutomaticNetworkBlocked();
	}

	private boolean markAutomaticNetworkBlocked() {
		checkMode = "network_blocked";
		if (networkCheck != null) networkCheck.event("watcher_read_deferred reason=network_blocked", true);
		return true;
	}

	private Result runScheduled(HttpHolder holder) {
		if (!com.mishiranu.dashchan.content.security.ProfileVault.canReadPages()) return protectedProfileSkipped();
		if (isCancelled() || isAutomaticForumExcluded() || isAutomaticNetworkBlocked()) return new Result.Skipped();
		holder.setAutomaticThreadRead(automatic && recovered == null
				&& !chan.configuration.getOption(ChanConfiguration.OPTION_LOCAL_MODE));
		if (!Preferences.isAdaptiveWatcherEnabled()
				|| chan.configuration.getOption(ChanConfiguration.OPTION_LOCAL_MODE)) return runRead(holder);
		if (recovered != null) {
			Result result = runRead(holder);
			if (result instanceof Result.Success && !isCancelled()) {
				WatcherScheduleStore.getInstance().observePost(new PagesDatabase.ThreadKey(chan.name, boardName, threadNumber));
			}
			return result;
		}
		PagesDatabase.ThreadKey key = new PagesDatabase.ThreadKey(chan.name, boardName, threadNumber);
		WatcherScheduleStore store = WatcherScheduleStore.getInstance();
		try {
			if (!store.acquire(key, automatic)) {
				checkMode = "target_in_flight";
				NetworkActivityDiagnostics.event("event=watcher_read_deferred reason=target_in_flight", false);
				return new Result.Skipped();
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return new Result.Skipped();
		}
		scheduleLease = key;
		if (isCancelled()) return new Result.Skipped();
		long lastSuccess = store.load(key).lastSuccess;
		if (automatic && lastSuccess >= queuedAt && lastSuccess <= System.currentTimeMillis()) {
			checkMode = "already_refreshed";
			NetworkActivityDiagnostics.event("event=watcher_read_deferred reason=already_refreshed", false);
			return new Result.Skipped();
		}
		if (automatic) {
			try {
				if (!WatcherSiteAvailability.acquireAutomatic(chan.name, boardName)) {
					if (isAutomaticNetworkBlocked()) return new Result.Skipped();
					checkMode = "site_paused_or_network_unavailable";
					NetworkActivityDiagnostics.event("event=watcher_read_deferred reason=site_paused_or_network_unavailable", true);
					return new Result.Skipped();
				}
				automaticSiteLease = true;
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return new Result.Skipped();
			}
		}
		if (isCancelled() || isAutomaticForumExcluded() || isAutomaticNetworkBlocked()
				|| automatic && !WatcherSiteAvailability.networkAllowed()) return new Result.Skipped();
		holder.setWatcherRead(automatic);
		long attemptedAt = System.currentTimeMillis();
		long previousAttempt = store.attempt(key, attemptedAt);
		Result result = runRead(holder);
		if (result instanceof Result.Skipped && "network_blocked".equals(checkMode)) {
			store.restoreAttempt(key, attemptedAt, previousAttempt);
		}
		if (!(result instanceof Result.Skipped) && !isCancelled() && !holder.isInterrupted()) {
			int status = observedHttpFailure != null && observedHttpFailure.getResponseCode() > 0
					? observedHttpFailure.getResponseCode() : holder.getWatcherStatus();
			if (result instanceof Result.Success && ((Result.Success) result).confirmedRead && !holder.isWatcherChallenge() && status < 400) {
				store.success(key, System.currentTimeMillis());
				WatcherSiteAvailability.onSuccess(chan.name, boardName);
				NetworkActivityDiagnostics.event("event=watcher_read_success automatic=" + automatic, true);
			} else if (result instanceof Result.Fail || holder.isWatcherChallenge() || status >= 400) {
				ErrorItem error = result instanceof Result.Fail ? ((Result.Fail) result).errorItem : null;
				WatcherSiteAvailability.onFailure(key, error, observedHttpFailure, status,
						holder.isWatcherChallenge(), holder.getWatcherRetryAfter());
			}
		}
		return result;
	}

	@Override
	protected void onHolderReleased() {
		if (networkCheck != null) {
			Result result = checkResult;
			Result.Success success = result instanceof Result.Success ? (Result.Success) result : null;
			String outcome;
			if (isCancelled()) outcome = "cancelled";
			else if (success != null) outcome = recovered != null ? "recovered" : success.confirmedRead ? "success" : "incomplete";
			else outcome = result instanceof Result.Skipped ? "skipped"
					: result instanceof Result.Redirect ? "redirect" : "failed";
			networkCheck.finish(outcome, success != null ? success.newPosts : 0,
					success != null ? success.replies.size() : 0, trackedNewReplies, checkMode);
			networkCheck = null;
		}
		if (scheduleLease != null) {
			WatcherScheduleStore.getInstance().release(scheduleLease);
			scheduleLease = null;
			if (automaticSiteLease) {
				WatcherSiteAvailability.releaseAutomatic(chan.name);
				automaticSiteLease = false;
			} else WatcherSiteAvailability.targetReleased();
		}
	}

	private Result runRead(HttpHolder holder) {
		holder.setNetworkDiagnostics(requestOrigin, postTrace);
		if (postTrace != null) postTrace.event("thread_refresh_started");
		boolean temporary = chan.configuration.getOption(ChanConfiguration.OPTION_LOCAL_MODE);
		PagesDatabase.ThreadKey threadKey = new PagesDatabase.ThreadKey(chan.name, boardName, threadNumber);
		PagesDatabase.Meta meta = PagesDatabase.getInstance().getMeta(threadKey, temporary);
		PostNumber lastKnownPostNumber = PagesDatabase.getInstance().getLastKnownPostNumber(threadKey);
		PostNumber lastExistingPostNumber = PagesDatabase.getInstance().getLastExistingPostNumber(threadKey);
		UpdateMeta updateMeta = null;
		PostNumber originalPostNumber;
		boolean allowPartialThreadLoading;
		if (loadFullThread) {
			originalPostNumber = null;
			allowPartialThreadLoading = false;
		} else {
			Post originalPost = PagesDatabase.getInstance().getOriginalPost(threadKey);
			originalPostNumber = originalPost != null ? originalPost.number : null;
			allowPartialThreadLoading = originalPost == null || !originalPost.isCyclical() ||
					Preferences.getCyclicalRefreshMode() == Preferences.CyclicalRefreshMode.DEFAULT;
		}
		boolean partial = recovered != null || !loadFullThread && allowPartialThreadLoading
				&& Preferences.isPartialThreadLoading(chan);
		boolean resolvePendingReplies = recovered == null && !temporary;
		PostNumber cachedOriginalPostNumber = originalPostNumber;
		HttpValidator useValidator = !loadFullThread && meta != null ? meta.validator : null;
		checkMode = recovered != null ? "recovered" : partial ? "partial_requested" : "full_requested";
		PikabuReadData pikabu = null;
		if (recovered == null && !temporary && Preferences.isAdaptiveWatcherEnabled() && chan.performer instanceof PikabuChanPerformer) {
			boolean allowPartial = mayUsePikabuPartial();
			if (allowPartial) {
				try { allowPartial = PendingRepliesDatabase.list(threadKey).isEmpty(); }
				catch (RuntimeException e) { allowPartial = false; }
			}
			PagesDatabase.PikabuCacheSnapshot baseline = null;
			if (allowPartial) {
				try { baseline = PagesDatabase.getInstance().getPikabuCacheSnapshot(threadKey); }
				catch (RuntimeException e) {
					if (networkCheck != null) networkCheck.event("pikabu_cache_snapshot_unavailable", false);
				}
			}
			pikabu = new PikabuReadData(boardName, threadNumber,
					lastExistingPostNumber != null ? lastExistingPostNumber.toString() : null, false,
					lastExistingPostNumber != null, holder, useValidator, observation, allowPartial, baseline);
		}
		try {
			ChanPerformer.ReadPostsResult result;
			try {
				if (isCancelled() || isAutomaticForumExcluded() || isAutomaticNetworkBlocked()) return new Result.Skipped();
				if (!com.mishiranu.dashchan.content.security.ProfileVault.canReadPages()) return protectedProfileSkipped();
				String lastPostNumber = lastExistingPostNumber != null ? lastExistingPostNumber.toString() : null;
				result = recovered != null ? recovered : chan.performer.safe().onReadPosts(pikabu != null ? pikabu
						: new ChanPerformer.ReadPostsData(chan.name, boardName, threadNumber, lastPostNumber,
								partial, lastPostNumber != null, holder, useValidator));
			} catch (ThreadRedirectException e) {
				if (automatic && (isCancelled() || isAutomaticForumExcluded())) return new Result.Skipped();
				RedirectException.Target target = e.obtainTarget(chan.name, boardName);
				if (target == null) {
					throw HttpException.createNotFoundException();
				}
				updateMeta = new UpdateMeta(true, false);
				markTrackedThreadDeleted();
				return new Result.Redirect(target);
			} catch (RedirectException e) {
				if (automatic && (isCancelled() || isAutomaticForumExcluded())) return new Result.Skipped();
				RedirectException.Target target = e.obtainTarget(chan.name);
				if (target == null) {
					throw HttpException.createNotFoundException();
				}
				if (!chan.name.equals(target.chanName) || target.threadNumber == null) {
					Log.e("ReadPostsTask", "Only local thread redirects allowed");
					updateMeta = new UpdateMeta(false, true);
					return new Result.Fail(new ErrorItem(ErrorItem.Type.INVALID_DATA_FORMAT));
				} else if (CommonUtils.equals(boardName, target.boardName) &&
						threadNumber.equals(target.threadNumber)) {
					throw HttpException.createNotFoundException();
				} else {
					updateMeta = new UpdateMeta(true, false);
					markTrackedThreadDeleted();
					return new Result.Redirect(target);
				}
			}
			if (automatic && (isCancelled() || isAutomaticForumExcluded())) return new Result.Skipped();
			HttpValidator validator = result != null ? result.validator : null;
			if (pikabu == null) {
				if (validator == null) validator = holder.extractValidator();
				if (validator == null) validator = useValidator;
			}
			if (recovered == null && result != null && !result.posts.isEmpty() && result.fullThread) {
				partial = false;
			}
			if (pikabu != null) {
				if (pikabu.mode() == PikabuReadData.Mode.UNSET) throw new InvalidResponseException();
				partial = pikabu.mode() != PikabuReadData.Mode.FULL;
			}
			boolean confirmedRead = pikabu == null || pikabu.mode() != PikabuReadData.Mode.INCOMPLETE;
			boolean verifyBaseline = pikabu != null && pikabu.requiredBaseline() != null;

			List<Post> posts;
			if (result != null && !result.posts.isEmpty()) {
				// Remove repeats and sort
				TreeMap<PostNumber, Post> postsMap = new TreeMap<>();
				for (Post post : result.posts) {
					postsMap.put(post.number, post);
				}
				if (originalPostNumber == null && !postsMap.isEmpty()) {
					originalPostNumber = postsMap.firstKey();
				}
				posts = new ArrayList<>(postsMap.values());
			} else {
				posts = Collections.emptyList();
			}
			if (posts.isEmpty()) {
				if (partial) {
					checkMode = "unchanged_partial";
					if (resolvePendingReplies) {
						reconcilePendingReplies(threadKey, posts, cachedOriginalPostNumber, true);
					}
					updateMeta = new UpdateMeta(false, false);
					return new Result.Success(PagesDatabase.getInstance().getCacheState(threadKey),
							null, Collections.emptyList(), null);
				} else {
					updateMeta = new UpdateMeta(false, true);
					return new Result.Fail(new ErrorItem(ErrorItem.Type.EMPTY_RESPONSE));
				}
			}

			HashSet<PendingUserPost> pendingUserPosts = this.pendingUserPosts;
			HashSet<PendingUserPost> removedPendingUserPosts = null;
			if (pendingUserPosts != null && !pendingUserPosts.isEmpty()) {
				boolean firstPostIsOriginal = posts.get(0).number.equals(originalPostNumber);
				for (PendingUserPost pendingUserPost : pendingUserPosts) {
					PostNumber postNumber = pendingUserPost.findUserPost(posts,
							lastExistingPostNumber, firstPostIsOriginal);
					if (postNumber != null) {
						if (removedPendingUserPosts == null) {
							removedPendingUserPosts = new HashSet<>();
						}
						removedPendingUserPosts.add(pendingUserPost);
						OwnPostRegistration.register(Preferences.isShowMyPosts(), Preferences.isTrackMyPostsEnabled(), () -> {
							CommonDatabase.getInstance().getPosts().registerOwnPost(false, threadKey, postNumber);
						}, () -> {
							Post ownPost = null;
							for (Post post : posts) {
								if (post.number.equals(postNumber)) {
									ownPost = post;
									break;
								}
							}
							MyPostsStorage.getInstance().add(chan.name, boardName, threadNumber, postNumber,
									ownPost != null ? ownPost.comment : null, System.currentTimeMillis());
							ReplyPushManager.onPostTracked(MainApplication.getInstance(), chan.name,
									boardName, threadNumber, postNumber);
						});
					}
				}
			}
			if (recovered == null && !verifyBaseline && confirmedRead) {
				PostNumber op = partial ? cachedOriginalPostNumber : posts.get(0).number;
				if (!resolvePendingReplies || !reconcilePendingReplies(threadKey, posts, op, partial)) {
					updateTrackedThread(posts);
				}
			}

			PagesDatabase.InsertResult insertResult;
			boolean newThread = meta == null;
			try {
				Uri archivedThreadUri = result.archivedThreadUri;
				if (archivedThreadUri == null && meta != null) {
					archivedThreadUri = meta.archivedThreadUri;
				}
				int uniquePosters = result.uniquePosters;
				if (uniquePosters <= 0 && meta != null) {
					uniquePosters = meta.uniquePosters;
				}
				if (recovered == null || meta == null) {
					meta = pikabu != null ? new PagesDatabase.Meta(validator, archivedThreadUri, uniquePosters, false, false,
							pikabu.fullTime(), pikabu.context(), pikabu.postCount())
							: new PagesDatabase.Meta(validator, archivedThreadUri, uniquePosters, false, false);
				}
				if (pikabu != null) {
				if (isCancelled()) return new Result.Skipped();
				if (!java.util.Objects.equals(pikabu.context(), ((PikabuChanPerformer) chan.performer).authorizationContext())) {
					checkMode = "pikabu_context_changed";
					if (networkCheck != null) networkCheck.event("pikabu_apply_rejected reason=context_changed", false);
					return new Result.Fail(new ErrorItem(ErrorItem.Type.INVALID_DATA_FORMAT));
				}
			}
				if (!com.mishiranu.dashchan.content.security.ProfileVault.canReadPages()) return protectedProfileSkipped();
				insertResult = PagesDatabase.getInstance().insertNewPosts(threadKey,
						posts, meta, temporary, newThread, partial, lastKnownPostNumber, recovered != null, networkCheck != null,
						pikabu != null ? pikabu.requiredBaseline() : null);
				checkMode = pikabu != null ? "pikabu_" + pikabu.mode().name().toLowerCase(java.util.Locale.ROOT)
						: recovered != null ? "recovered" : partial ? "partial_applied" : "full_applied";
			} catch (PagesDatabase.PikabuCacheChangedException e) {
				checkMode = "pikabu_cache_changed";
				if (networkCheck != null) networkCheck.event("pikabu_apply_rejected reason=cache_changed", false);
				return new Result.Fail(new ErrorItem(ErrorItem.Type.INVALID_DATA_FORMAT));
			} catch (IOException e) {
				if (!com.mishiranu.dashchan.content.security.ProfileVault.canReadPages()) return protectedProfileSkipped();
				if (recovered == null) updateMeta = new UpdateMeta(false, true);
				return new Result.Fail(new ErrorItem(ErrorItem.Type.NO_ACCESS_TO_MEMORY));
			}
			if (verifyBaseline && !isCancelled()) {
				if (!resolvePendingReplies || !reconcilePendingReplies(threadKey, posts, cachedOriginalPostNumber, true))
					updateTrackedThread(posts);
			}
			if ("soyjak".equals(chan.name)) {
				ConcurrentUtils.HANDLER.post(() -> SoyjakPendingMediaStorage.reconcile(boardName, threadNumber, posts));
			}
			return new Result.Success(insertResult.cacheState, removedPendingUserPosts,
					insertResult.replies, insertResult.newCount, insertResult.newPosts, confirmedRead);
		} catch (HttpException e) {
			if (automatic && (isCancelled() || isAutomaticForumExcluded())) return new Result.Skipped();
			if (e.isRetryableReadException() && (holder.wasAutomaticNetworkDeferred()
					? markAutomaticNetworkBlocked() : isAutomaticNetworkBlocked())) return new Result.Skipped();
			observedHttpFailure = e;
			int responseCode = e.getResponseCode();
			if (responseCode == HttpURLConnection.HTTP_NOT_MODIFIED) {
				if (pikabu != null) return new Result.Fail(new ErrorItem(ErrorItem.Type.INVALID_RESPONSE));
				checkMode = "not_modified";
				if (resolvePendingReplies) {
					reconcilePendingReplies(threadKey, Collections.emptyList(), cachedOriginalPostNumber, true);
				}
				updateMeta = new UpdateMeta(false, false);
				return new Result.Success(PagesDatabase.getInstance().getCacheState(threadKey),
						null, Collections.emptyList(), null);
			}
			if (responseCode == HttpURLConnection.HTTP_NOT_FOUND ||
					responseCode == HttpURLConnection.HTTP_GONE) {
				PagesDatabase.getInstance().setMetaFlags(threadKey, true, false);
				markTrackedThreadDeleted();
				if (chan.configuration.getOption(ChanConfiguration.OPTION_READ_SINGLE_POST)) {
					try {
						// Check the post belongs to another thread
						ChanPerformer.ReadSinglePostResult result = chan.performer.safe().onReadSinglePost
								(new ChanPerformer.ReadSinglePostData(boardName, threadNumber, holder));
						SinglePost post = result != null ? result.post : null;
						if (post != null) {
							String threadNumber = post.threadNumber;
							if (!this.threadNumber.equals(threadNumber)) {
								RedirectException.Target target = RedirectException.toThread(boardName,
										threadNumber, post.post.number).obtainTarget(chan.name);
								updateMeta = new UpdateMeta(true, false);
								return new Result.Redirect(target);
							}
						}
					} catch (ExtensionException | HttpException | InvalidResponseException e2) {
						e2.getErrorItemAndHandle();
					}
				}
				updateMeta = new UpdateMeta(true, false);
				return new Result.Fail(new ErrorItem(ErrorItem.Type.THREAD_NOT_EXISTS));
			} else {
				updateMeta = new UpdateMeta(false, true);
				return new Result.Fail(e.getErrorItemAndHandle());
			}
		} catch (com.mishiranu.dashchan.content.security.ProfileVault.PageUnavailableException e) {
			return protectedProfileSkipped();
		} catch (android.os.OperationCanceledException e) {
			if (!com.mishiranu.dashchan.content.security.ProfileVault.canReadPages()) return protectedProfileSkipped();
			if (isCancelled()) return new Result.Skipped();
			throw e;
		} catch (ExtensionException | InvalidResponseException e) {
			if (automatic && (isCancelled() || isAutomaticForumExcluded())) return new Result.Skipped();
			updateMeta = new UpdateMeta(false, true);
			return new Result.Fail(e.getErrorItemAndHandle());
		} finally {
			if (updateMeta != null && updateMeta.isChanged(meta)
					&& com.mishiranu.dashchan.content.security.ProfileVault.canReadPages()) {
				PagesDatabase.getInstance().setMetaFlags(threadKey, updateMeta.deleted, updateMeta.error);
			}
			chan.configuration.commit();
		}
	}

	private Result protectedProfileSkipped() {
		checkMode = "protected_profile_locked";
		if (networkCheck != null) networkCheck.event("watcher_read_deferred reason=protected_profile_locked", false);
		return new Result.Skipped();
	}

	@Override
	protected void onCancel(Result result) {
		if (result instanceof Result.Success) {
			Result.Success success = (Result.Success) result;
			if (success.removedPendingUserPosts != null) {
				callback.onPendingUserPostsConsumed(success.removedPendingUserPosts);
			}
		}
	}

	@Override
	protected void onComplete(Result result) {
		if (postTrace != null) postTrace.event(result instanceof Result.Fail
				? "thread_refresh_failed" : "thread_refresh_completed");
		if (result instanceof Result.Success) {
			Result.Success success = (Result.Success) result;
			if (success.removedPendingUserPosts != null) {
				callback.onPendingUserPostsConsumed(success.removedPendingUserPosts);
			}
			callback.onReadPostsSuccess(success.cacheState, success.replies, success.newCount);
		} else if (result instanceof Result.Redirect) {
			Result.Redirect redirect = (Result.Redirect) result;
			callback.onReadPostsRedirect(redirect.target);
		} else if (result instanceof Result.Skipped) {
			callback.onReadPostsSkipped("network_blocked".equals(checkMode));
		} else if (result instanceof Result.Fail) {
			Result.Fail fail = (Result.Fail) result;
			callback.onReadPostsFail(fail.errorItem);
		} else {
			throw new IllegalStateException();
		}
	}
}
