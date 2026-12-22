package com.mishiranu.dashchan.content.service;

import android.content.Intent;
import android.os.SystemClock;
import androidx.activity.ComponentActivity;
import androidx.annotation.NonNull;
import androidx.lifecycle.ViewModelProvider;
import chan.content.Chan;
import chan.content.ChanConfiguration;
import chan.content.ChanManager;
import chan.content.ChanPerformer;
import chan.content.RedirectException;
import chan.util.CommonUtils;
import chan.util.StringUtils;
import com.mishiranu.dashchan.chan.pikabu.PikabuChanPerformer;
import com.mishiranu.dashchan.content.NetworkObserver;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.WatcherNotifications;
import com.mishiranu.dashchan.content.ReplyNotificationTargets;
import com.mishiranu.dashchan.content.async.ExecutorTask;
import com.mishiranu.dashchan.content.async.ReadPostsTask;
import com.mishiranu.dashchan.content.database.ChanDatabase;
import com.mishiranu.dashchan.content.database.PagesDatabase;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.content.model.PendingUserPost;
import com.mishiranu.dashchan.content.push.ReplyPushManager;
import com.mishiranu.dashchan.content.storage.FavoritesStorage;
import com.mishiranu.dashchan.content.storage.MyPostsStorage;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.NetworkDiagnostics;
import com.mishiranu.dashchan.util.NetworkActivityDiagnostics;
import com.mishiranu.dashchan.util.SharedPreferences;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

public class WatcherService extends BaseService {
	private static final int BACKGROUND_REFRESH_INTERVAL = 10 * 60 * 1000;

	public static class Counter {
		public enum State {ENABLED, UNAVAILABLE, DISABLED}

		public static final Counter INITIAL = new Counter(State.DISABLED, false, 0, false, false);

		public final State state;
		public final boolean running;
		public final int newCount;
		public final boolean deleted;
		public final boolean error;

		public Counter(State state, boolean running, int newCount, boolean deleted, boolean error) {
			this.state = state;
			this.running = running;
			this.newCount = newCount;
			this.deleted = deleted;
			this.error = error;
		}
	}

	public interface Client {
		interface Callback {
			boolean isWatcherClientForeground();
			void onWatcherUpdate(String chanName, String boardName, String threadNumber, Counter counter);
			default void onWatcherSiteStateChanged() {}
		}

		Callback getCallback();
		void setCallback(Callback callback);
		void updateConfiguration(String chanName);
		void notifyForeground();
		void refreshAll(String chanName);
		void refreshThread(String chanName, String boardName, String threadNumber);
		boolean isWatcherSupported(Chan chan);
		Counter getCounter(String chanName, String boardName, String threadNumber);
		Session newSession(String chanName, String boardName, String threadNumber, Session.Callback callback);
	}

	public interface Session {
		interface Callback {
			interface ConsumeReplies {
				void consume();
			}

			void onReadPostsSuccess(PagesDatabase.Cache.State cacheState, ConsumeReplies consumeReplies);
			void onReadPostsRedirect(RedirectException.Target target);
			void onReadPostsFail(ErrorItem errorItem);
		}

		boolean refresh(boolean reload, int checkInterval, NetworkDiagnostics.PostTrace postTrace);
		void recover(ChanPerformer.ReadPostsResult recovered);
		void notifyExtracted();
		void notifyEraseStarted();
		boolean hasTask();
		void destroy();
	}

	private interface InternalSession extends Session.Callback {
		boolean isUpdateBlocked();
		void notifyRefreshStarted();
	}

	private static class ThreadKey {
		public final String chanName;
		public final String boardName;
		public final String threadNumber;

		public ThreadKey(String chanName, String boardName, String threadNumber) {
			this.chanName = chanName;
			this.boardName = boardName;
			this.threadNumber = threadNumber;
		}

		@Override
		public boolean equals(Object o) {
			if (o == this) {
				return true;
			}
			if (o instanceof ThreadKey) {
				ThreadKey threadKey = (ThreadKey) o;
				return chanName.equals(threadKey.chanName) &&
						CommonUtils.equals(boardName, threadKey.boardName) &&
						threadNumber.equals(threadKey.threadNumber);
			}
			return false;
		}

		@Override
		public int hashCode() {
			int prime = 31;
			int result = 1;
			result = prime * result + chanName.hashCode();
			result = prime * result + (boardName != null ? boardName.hashCode() : 0);
			result = prime * result + threadNumber.hashCode();
			return result;
		}
	}

	private static class Binder extends android.os.Binder {
		public final WatcherService service;

		public Binder(WatcherService service) {
			this.service = service;
		}
	}

	@Override
	public Binder onBind(Intent intent) {
		return new Binder(this);
	}

	public static Client getClient(ComponentActivity activity) {
		return new ViewModelProvider(activity).get(WatcherService.ViewModel.class);
	}

	public static class ViewModel extends ServiceViewModel<Binder> implements Client {
		private final HashSet<ViewModelSession> sessions = new HashSet<>();

		private Callback callback;
		private String chanName;

		public ViewModel() {
			super(WatcherService.class);
		}

		private WatcherService getService() {
			Binder binder = getBinder();
			return binder != null ? binder.service : null;
		}

		@Override
		public void onConnected(Binder binder) {
			binder.service.registerClient(this, chanName);
			for (ViewModelSession session : sessions) {
				session.handleRegister(binder.service, false);
			}
			if (callback != null && !binder.service.watcherItems.isEmpty()) {
				for (ThreadKey threadKey : binder.service.workWatcherKeys) {
					Counter counter = binder.service.getCounter(threadKey);
					callback.onWatcherUpdate(threadKey.chanName, threadKey.boardName, threadKey.threadNumber, counter);
				}
			}
		}

		@Override
		public void onDisconnected(Binder binder) {
			for (ViewModelSession session : sessions) {
				session.handleUnregister(binder.service);
			}
			binder.service.unregisterClient(this);
		}

		@Override
		public Callback getCallback() {
			return callback;
		}

		@Override
		public void setCallback(Callback callback) {
			this.callback = callback;
		}

		@Override
		public void updateConfiguration(String chanName) {
			this.chanName = chanName;
			WatcherService service = getService();
			if (service != null) {
				service.registerClient(this, chanName);
			}
		}

		@Override
		public void notifyForeground() {
			BackgroundWatcherWorker.cancelForForeground();
			WatcherService service = getService();
			if (service != null) {
				if (Preferences.isAdaptiveWatcherEnabled()) service.refreshAll(null, false, false);
				else service.startNextFinished(true);
			}
		}

		@Override
		public void refreshAll(String chanName) {
			WatcherService service = getService();
			if (service != null) {
				service.refreshAll(chanName, true, true);
			}
		}

		@Override
		public void refreshThread(String chanName, String boardName, String threadNumber) {
			WatcherService service = getService();
			if (service != null) {
				service.refreshThread(new ThreadKey(chanName, boardName, threadNumber));
			}
		}

		@Override
		public boolean isWatcherSupported(Chan chan) {
			return WatcherService.isWatcherSupported(chan);
		}

		@Override
		public Counter getCounter(String chanName, String boardName, String threadNumber) {
			WatcherService service = getService();
			if (service != null) {
				ThreadKey threadKey = new ThreadKey(chanName, boardName, threadNumber);
				return service.getCounter(threadKey);
			} else {
				return Counter.INITIAL;
			}
		}

		@Override
		public Session newSession(String chanName, String boardName, String threadNumber, Session.Callback callback) {
			ThreadKey threadKey = new ThreadKey(chanName, boardName, threadNumber);
			ViewModelSession session = new ViewModelSession(this, threadKey, callback);
			sessions.add(session);
			WatcherService service = getService();
			if (service != null) {
				session.handleRegister(service, true);
			}
			return session;
		}

		private void destroySession(ViewModelSession session) {
			if (sessions.remove(session)) {
				WatcherService service = getService();
				if (service != null) {
					session.handleUnregister(service);
				}
			}
		}
	}

	private static class ViewModelSession implements Session, InternalSession {
		private enum Running {NONE, REFRESH, RELOAD}

		private final ViewModel viewModel;
		private final ThreadKey threadKey;
		private final Session.Callback callback;

		private Running running = Running.NONE;
		private boolean notifyExtracted;
		private boolean notifyEraseStarted;
		private boolean erasing;

		public ViewModelSession(ViewModel viewModel, ThreadKey threadKey, Session.Callback callback) {
			this.viewModel = viewModel;
			this.threadKey = threadKey;
			this.callback = callback;
		}

		private ChanPerformer.ReadPostsResult pendingRecovery;
		private NetworkDiagnostics.PostTrace pendingPostTrace;
		private boolean pendingAutomatic;

		@Override
		public void recover(ChanPerformer.ReadPostsResult recovered) {
			running = Running.REFRESH;
			pendingPostTrace = null;
			pendingAutomatic = false;
			WatcherService service = viewModel.getService();
			if (service != null) {
				service.refreshForeground(threadKey, false, recovered);
			} else {
				pendingRecovery = recovered;
			}
		}

		@Override
		public boolean refresh(boolean reload, int checkInterval, NetworkDiagnostics.PostTrace postTrace) {
			boolean automatic = checkInterval > 0 && !reload && postTrace == null;
			if (automatic && (!isForumCheckAllowed(threadKey)
					|| NetworkObserver.getInstance().isNetworkAccessBlocked())) return false;
			if (automatic && Preferences.isAdaptiveWatcherEnabled()
					&& WatcherSiteAvailability.allowedAt(threadKey.chanName, threadKey.boardName,
							System.currentTimeMillis()) > System.currentTimeMillis()) return false;
			WatcherService service = viewModel.getService();
			if (service != null) {
				boolean shouldStart = checkInterval <= 0 || reload;
				boolean hasTask = service.hasTask(threadKey);
				WatcherItem active = service.watcherItems.get(threadKey);
				boolean promote = active != null && active.task != null && active.task.task.mayUsePikabuPartial();
				if (promote) shouldStart = true;
				if (!shouldStart && !hasTask) {
					WatcherItem watcherItem = service.watcherItems.get(threadKey);
					shouldStart = watcherItem != null && watcherItem
							.checkInterval(SystemClock.elapsedRealtime(), checkInterval);
				}
				if (shouldStart) {
					running = reload ? Running.RELOAD : Running.REFRESH;
					if (!hasTask || reload || promote) {
						service.refreshForeground(threadKey, reload, null, postTrace, automatic);
					} else if (postTrace != null) {
						postTrace.event("thread_refresh_joined_existing");
					}
					return true;
				} else {
					return false;
				}
			} else {
				running = reload ? Running.RELOAD : Running.REFRESH;
				pendingPostTrace = postTrace;
				pendingAutomatic = automatic;
				return true;
			}
		}

		@Override
		public void notifyExtracted() {
			erasing = false;
			WatcherService service = viewModel.getService();
			if (service != null) {
				service.notifyExtracted(threadKey);
			} else {
				notifyExtracted = true;
			}
		}

		@Override
		public void notifyEraseStarted() {
			erasing = true;
			WatcherService service = viewModel.getService();
			if (service != null) {
				service.cancelBlockedUpdate(threadKey);
			} else {
				notifyEraseStarted = true;
			}
		}

		@Override
		public boolean hasTask() {
			WatcherService service = viewModel.getService();
			if (service != null) {
				return service.hasTask(threadKey);
			} else {
				return running != Running.NONE;
			}
		}

		@Override
		public void destroy() {
			pendingRecovery = null;
			pendingPostTrace = null;
			viewModel.destroySession(this);
		}

		@Override
		public boolean isUpdateBlocked() {
			return erasing;
		}

		@Override
		public void notifyRefreshStarted() {
			if (running == Running.NONE) {
				running = Running.REFRESH;
			}
		}

		@Override
		public void onReadPostsSuccess(PagesDatabase.Cache.State cacheState, ConsumeReplies consumeReplies) {
			running = Running.NONE;
			callback.onReadPostsSuccess(cacheState, consumeReplies);
		}

		@Override
		public void onReadPostsRedirect(RedirectException.Target target) {
			running = Running.NONE;
			callback.onReadPostsRedirect(target);
		}

		@Override
		public void onReadPostsFail(ErrorItem errorItem) {
			running = Running.NONE;
			callback.onReadPostsFail(errorItem);
		}

		public void handleRegister(WatcherService service, boolean immediate) {
			service.registerSession(this, threadKey);
			NetworkDiagnostics.PostTrace postTrace = pendingPostTrace;
			boolean automatic = pendingAutomatic;
			pendingPostTrace = null;
			pendingAutomatic = false;
			if (pendingRecovery != null) {
				ChanPerformer.ReadPostsResult recovered = pendingRecovery;
				pendingRecovery = null;
				service.refreshForeground(threadKey, false, recovered);
			} else if (immediate) {
				running = Running.NONE;
				notifyExtracted = false;
				notifyEraseStarted = false;
			} else {
				if (running != Running.NONE) {
					boolean reload = running == Running.RELOAD;
					if (!service.hasTask(threadKey) || reload || service.isPartialObservationRunning(threadKey)) {
						service.refreshForeground(threadKey, reload, null, postTrace, automatic);
					} else if (postTrace != null) {
						postTrace.event("thread_refresh_joined_existing");
					}
				}
				if (notifyExtracted) {
					notifyExtracted = false;
					service.notifyExtracted(threadKey);
				}
				if (notifyEraseStarted) {
					notifyEraseStarted = false;
					service.cancelBlockedUpdate(threadKey);
				}
			}
		}

		public void handleUnregister(WatcherService service) {
			if (running != Running.NONE) {
				running = Running.NONE;
				callback.onReadPostsFail(new ErrorItem(ErrorItem.Type.UNKNOWN));
			}
			service.unregisterSession(this, threadKey);
		}
	}

	private static boolean isWatcherSupported(Chan chan) {
		return chan.name != null && !chan.configuration.getOption(ChanConfiguration.OPTION_LOCAL_MODE);
	}

	/** A disabled forum may still have explicitly saved threads. */
	public static boolean isForumCheckAllowed(String chanName, String boardName, String threadNumber) {
		if (Preferences.isChanEnabled(chanName)) return true;
		// FavoritesStorage belongs to the main thread.
		if (ConcurrentUtils.isMain()) {
			return FavoritesStorage.getInstance().hasFavorite(chanName, boardName, threadNumber);
		}
		return ConcurrentUtils.mainGet(() ->
				FavoritesStorage.getInstance().hasFavorite(chanName, boardName, threadNumber));
	}

	private static boolean isForumCheckAllowed(ThreadKey key) {
		return isForumCheckAllowed(key.chanName, key.boardName, key.threadNumber);
	}

	private static class ConcurrentIterable<T> implements Iterable<T> {
		private static final Iterator<?> EMPTY = new Iterator<Object>() {
			@Override
			public boolean hasNext() {
				return false;
			}

			@Override
			public Object next() {
				throw new IndexOutOfBoundsException();
			}
		};

		public interface Provider<T> {
			Collection<T> getValues();
		}

		private final Provider<T> provider;
		private final ArrayList<T> workList = new ArrayList<>();
		private Collection<T> valuesOnce;

		public ConcurrentIterable(Provider<T> provider) {
			this.provider = provider;
		}

		@NonNull
		@Override
		public Iterator<T> iterator() {
			Collection<T> values;
			if (valuesOnce != null) {
				values = valuesOnce;
				valuesOnce = null;
			} else if (provider != null) {
				values = provider.getValues();
			} else {
				values = null;
			}
			if (values == null || values.isEmpty()) {
				@SuppressWarnings("unchecked")
				Iterator<T> result = (Iterator<T>) EMPTY;
				return result;
			} else {
				workList.clear();
				workList.addAll(values);
				Iterator<T> iterator = workList.iterator();
				return new Iterator<T>() {
					@Override
					public boolean hasNext() {
						boolean hasNext = iterator.hasNext();
						if (!hasNext) {
							workList.clear();
						}
						return hasNext;
					}

					@Override
					public T next() {
						return iterator.next();
					}
				};
			}
		}
	}

	private static class ResolveItemsTask extends ExecutorTask<Void, List<ResolveItemsTask.Item>> {
		public interface Callback {
			void onResolveItemsResult(List<Item> items);
		}

		public static class Item {
			public final ThreadKey threadKey;
			public final int newCount;
			public final boolean deleted;
			public final boolean error;
			public final long lastUpdate;

			public Item(ThreadKey threadKey, int newCount, boolean deleted, boolean error, long lastUpdate) {
				this.threadKey = threadKey;
				this.newCount = newCount;
				this.deleted = deleted;
				this.error = error;
				this.lastUpdate = lastUpdate;
			}
		}

		private final Callback callback;
		private final Set<ThreadKey> threads;

		public ResolveItemsTask(Callback callback, Set<ThreadKey> threads) {
			this.callback = callback;
			this.threads = threads;
		}

		@Override
		protected List<ResolveItemsTask.Item> run() {
			ArrayList<ResolveItemsTask.Item> items = new ArrayList<>(threads.size());
			for (ThreadKey threadKey : threads) {
				PagesDatabase.WatcherState watcherState = PagesDatabase.getInstance()
						.getWatcherState(new PagesDatabase.ThreadKey(threadKey.chanName,
								threadKey.boardName, threadKey.threadNumber));
				if (Preferences.isAdaptiveWatcherEnabled()) {
					WatcherSiteAvailability.ensureLoaded();
					WatcherScheduleStore.getInstance().load(new PagesDatabase.ThreadKey(threadKey.chanName,
							threadKey.boardName, threadKey.threadNumber));
				}
				long now = SystemClock.elapsedRealtime();
				long lastUpdate = Math.min(now, watcherState.time - System.currentTimeMillis() + now);
				items.add(new Item(threadKey, watcherState.newCount,
						watcherState.deleted, watcherState.error, lastUpdate));
			}
			return items;
		}

		@Override
		protected void onComplete(List<Item> result) {
			callback.onResolveItemsResult(result);
		}
	}

	private static class WatcherTask {
		public final ReadPostsTask task;
		public final Worker worker;
		public final boolean automatic;

		public WatcherTask(ReadPostsTask task, Worker worker, boolean automatic) {
			this.task = task;
			this.worker = worker;
			this.automatic = automatic;
			worker.acquire();
		}

		public void cancel() {
			task.cancel();
			worker.release();
		}
	}

	public enum WatcherState {IDLE, ENQUEUED, UNAVAILABLE}

	private static final Session.Callback.ConsumeReplies CONSUME_REPLIES_EMPTY = () -> {};

	private class WatcherItem implements Comparable<WatcherItem>, ReadPostsTask.Callback {
		public final ThreadKey threadKey;

		public boolean resolved;
		public int newCount;
		public boolean deleted;
		public boolean error;
		public long lastUpdate;
		private boolean manualQueued;
		private boolean firstTrackedCheck;
		private boolean networkDeferred;

		private PagesDatabase.ThreadKey databaseKey() {
			return new PagesDatabase.ThreadKey(threadKey.chanName, threadKey.boardName, threadKey.threadNumber);
		}

		public WatcherTask task;
		public WatcherState state = WatcherState.IDLE;

		public WatcherItem(ThreadKey threadKey) {
			this.threadKey = threadKey;
		}

		public void cancel() {
			if (task != null) {
				task.cancel();
				task = null;
			}
		}

		private void createAndExecuteTask(Worker worker, boolean reload, boolean notifyBeforeStart,
				ChanPerformer.ReadPostsResult recovered, NetworkDiagnostics.Origin origin,
				NetworkDiagnostics.PostTrace postTrace, boolean automatic) {
			cancel();
			networkDeferred = false;
			Set<PendingUserPost> pendingUserPosts = PostingService.getPendingUserPosts(threadKey.chanName,
					threadKey.boardName, threadKey.threadNumber);
			ReadPostsTask task = new ReadPostsTask(this, Chan.get(threadKey.chanName),
					threadKey.boardName, threadKey.threadNumber, reload, recovered == null ? pendingUserPosts : null,
					recovered, origin, postTrace, automatic, automatic && !sessionsMap.containsKey(threadKey));
			task.execute(worker.executor);
			if (notifyBeforeStart) {
				for (InternalSession session : getSessionConcurrentIterable(threadKey)) {
					session.notifyRefreshStarted();
				}
			}
			this.task = new WatcherTask(task, worker, automatic);
			notifyWatcherUpdate(this);
		}

		public boolean checkInterval(long now, int interval) {
			return lastUpdate + interval - 1000 <= now;
		}

		@Override
		public int compareTo(WatcherItem o) {
			return Long.compare(lastUpdate, o.lastUpdate);
		}

		@Override
		public void onPendingUserPostsConsumed(Set<PendingUserPost> pendingUserPosts) {
			if (pendingUserPosts != null && !pendingUserPosts.isEmpty()) {
				PostingService.consumePendingUserPosts(threadKey.chanName, threadKey.boardName,
						threadKey.threadNumber, pendingUserPosts);
			}
		}

		@Override
		public void onReadPostsSuccess(PagesDatabase.Cache.State cacheState,
				List<PagesDatabase.InsertResult.Reply> replies, Integer newCount) {
			if (isTracked(threadKey)) {
				replies = ReplyPushManager.filterPushNotifiedReplies(threadKey.chanName,
						threadKey.boardName, threadKey.threadNumber, replies);
			}
			if (newCount != null) {
				resolved = true;
				this.newCount = newCount;
			}
			deleted = false;
			error = false;
			onTaskFinished();
			boolean[] notify = replies.isEmpty() ? null : new boolean[] {true};
			Session.Callback.ConsumeReplies consumeReplies = null;
			if (notify == null) {
				consumeReplies = CONSUME_REPLIES_EMPTY;
			}
			for (InternalSession session : getSessionConcurrentIterable(threadKey)) {
				if (consumeReplies == null) {
					consumeReplies = () -> notify[0] = false;
				}
				session.onReadPostsSuccess(cacheState, consumeReplies);
			}
			if (notify != null && notify[0] && !replies.isEmpty()) {
				Set<Preferences.NotificationFeature> notificationFeatures = Preferences.getWatcherNotifications();
				boolean notificationsEnabled = (isFavoriteEnabled(threadKey)
						&& notificationFeatures.contains(Preferences.NotificationFeature.ENABLED))
						|| (isTracked(threadKey) && Preferences.isTrackedRepliesNotificationsEnabled());
				notificationsEnabled &= !Preferences.isReplyPushQuietHoursActive();
				if (notificationsEnabled) {
					FavoritesStorage.FavoriteItem favoriteItem = FavoritesStorage.getInstance()
							.getFavorite(threadKey.chanName, threadKey.boardName, threadKey.threadNumber);
					String title = favoriteItem != null ? StringUtils.emptyIfNull(favoriteItem.title) : "";
					if (title.trim().isEmpty()) {
						Chan chan = Chan.get(threadKey.chanName);
						title = chan.configuration.getTitle() + " / " +
								threadKey.boardName + " / " + threadKey.threadNumber;
					}
					boolean trackedNotification = isTracked(threadKey)
							&& Preferences.isTrackedRepliesNotificationsEnabled();
					boolean important = trackedNotification
							|| notificationFeatures.contains(Preferences.NotificationFeature.IMPORTANT);
					boolean sound = trackedNotification
							|| notificationFeatures.contains(Preferences.NotificationFeature.SOUND);
					boolean vibration = trackedNotification
							|| notificationFeatures.contains(Preferences.NotificationFeature.VIBRATION);
					WatcherNotifications.notifyReplies(WatcherService.this,
							notificationColor, important, sound, vibration,
							ReplyNotificationTargets.of(isFavoriteEnabled(threadKey), isTracked(threadKey)), title,
							threadKey.chanName, threadKey.boardName, threadKey.threadNumber, replies);
				}
			}
		}

		@Override
		public void onReadPostsRedirect(RedirectException.Target target) {
			deleted = true;
			error = false;
			onTaskFinished();
			for (InternalSession session : getSessionConcurrentIterable(threadKey)) {
				session.onReadPostsRedirect(target);
			}
		}

		@Override
		public void onReadPostsFail(ErrorItem errorItem) {
			boolean notExists = errorItem.type == ErrorItem.Type.THREAD_NOT_EXISTS;
			deleted = notExists;
			error = !notExists;
			onTaskFinished();
			for (InternalSession session : getSessionConcurrentIterable(threadKey)) {
				session.onReadPostsFail(errorItem);
			}
		}

		@Override
		public void onReadPostsSkipped(boolean networkBlocked) {
			onTaskFinished(false, networkBlocked);
			for (InternalSession session : getSessionConcurrentIterable(threadKey)) {
				session.onReadPostsSuccess(PagesDatabase.getInstance().getCacheState(databaseKey()), CONSUME_REPLIES_EMPTY);
			}
			if (networkBlocked && !Preferences.isAdaptiveWatcherEnabled()
					&& !NetworkObserver.getInstance().isNetworkAccessBlocked()) {
				refreshAll(null, false, false);
			}
		}

		private void onTaskFinished() { onTaskFinished(true, false); }

		private void onTaskFinished(boolean attempted, boolean networkBlocked) {
			task.worker.release();
			task = null;
			if (!networkBlocked) lastUpdate = SystemClock.elapsedRealtime();
			networkDeferred = networkBlocked;
			manualQueued = false;
			if (attempted) firstTrackedCheck = false;
			state = networkBlocked && NetworkObserver.getInstance().isNetworkAccessBlocked()
					? WatcherState.UNAVAILABLE : WatcherState.IDLE;
			enqueuedWatcherItems.remove(this);
			if (deleted) {
				FavoritesStorage.getInstance().setWatcherEnabled(threadKey.chanName,
						threadKey.boardName, threadKey.threadNumber, false);
			}
			startNext();
			notifyWatcherUpdate(this);
		}
	}

	private final HashMap<Client, String> clients = new HashMap<>();
	private final HashMap<ThreadKey, HashSet<InternalSession>> sessionsMap = new HashMap<>();
	private final HashMap<ThreadKey, WatcherItem> watcherItems = new HashMap<>();
	private final ArrayList<WatcherItem> enqueuedWatcherItems = new ArrayList<>();
	private final HashSet<ThreadKey> trackedThreadKeys = new HashSet<>();
	private java.util.Map<MyPostsStorage.ThreadKey, Long> lastOwnPosts = Collections.emptyMap();

	private final Iterable<ThreadKey> workWatcherKeys = new ConcurrentIterable<>(watcherItems::keySet);
	private final Iterable<Client> workClients = new ConcurrentIterable<>(clients::keySet);
	private final ConcurrentIterable<InternalSession> workSessions = new ConcurrentIterable<>(null);
	private final HashSet<String> workPriorityChanNames = new HashSet<>();

	private int notificationColor;
	private ResolveItemsTask resolveItemsTask;
	private long lastRefreshAll;
	private boolean lastNetworkAccessBlocked;

	@Override
	public void onCreate() {
		super.onCreate();

		WatcherNotifications.configure(this);
		updateNotificationColor();
		addOnDestroyListener(ChanDatabase.getInstance().requireCookies());
		Preferences.PREFERENCES.register(preferencesListener);
		NetworkObserver observer = NetworkObserver.getInstance();
		lastNetworkAccessBlocked = observer.isNetworkAccessBlocked();
		observer.addListener(networkAccessListener);
		if (Preferences.isAdaptiveWatcherEnabled()) WatcherSiteAvailability.addListener(adaptiveSiteListener);
		FavoritesStorage.getInstance().getObservable().register(favoritesObserver);
		MyPostsStorage.getInstance().getObservable().register(myPostsObserver);
		for (FavoritesStorage.FavoriteItem favoriteItem : FavoritesStorage.getInstance().getThreads(null)) {
			ThreadKey threadKey = new ThreadKey(favoriteItem.chanName,
					favoriteItem.boardName, favoriteItem.threadNumber);
			addWatcherItem(threadKey, false);
		}
		syncTrackedThreads(false);
		resolveWatcherItems();
		refreshAll(null, false, !Preferences.isAdaptiveWatcherEnabled());
	}

	@Override
	public void onDestroy() {
		super.onDestroy();

		for (WatcherItem watcherItem : watcherItems.values()) {
			if (watcherItem.task != null) {
				watcherItem.cancel();
				for (InternalSession session : getSessionConcurrentIterable(watcherItem.threadKey)) {
					session.onReadPostsFail(new ErrorItem(ErrorItem.Type.UNKNOWN));
				}
			}
		}
		if (resolveItemsTask != null) {
			resolveItemsTask.cancel();
			resolveItemsTask = null;
		}
		Preferences.PREFERENCES.unregister(preferencesListener);
		NetworkObserver.getInstance().removeListener(networkAccessListener);
		WatcherSiteAvailability.removeListener(adaptiveSiteListener);
		FavoritesStorage.getInstance().getObservable().unregister(favoritesObserver);
		MyPostsStorage.getInstance().getObservable().unregister(myPostsObserver);
		ConcurrentUtils.HANDLER.removeCallbacks(refreshAllRunnable);
	}

	private final FavoritesStorage.Observer favoritesObserver = (favoriteItem, action) -> {
		if (favoriteItem.threadNumber == null) {
			return;
		}
		ThreadKey threadKey = new ThreadKey(favoriteItem.chanName, favoriteItem.boardName, favoriteItem.threadNumber);
		switch (action) {
			case ADD: {
				WatcherItem watcherItem = addWatcherItem(threadKey, true);
				notifyWatcherUpdate(watcherItem);
				startNext();
				break;
			}
			case REMOVE: {
				WatcherItem item = watcherItems.get(threadKey);
				if (item != null && !isForumCheckAllowed(threadKey)) suspendForumCheck(item);
				removeOrCancelWatcherItemIfNotNeeded(threadKey);
				break;
			}
			case WATCHER_ENABLE: {
				WatcherItem watcherItem = watcherItems.get(threadKey);
				if (Preferences.isAdaptiveWatcherEnabled()) {
					if (watcherItem != null) {
						watcherItem.firstTrackedCheck = watcherItem.task == null;
						refreshAll(null, false, false);
					}
					break;
				}
				if (watcherItem.state != WatcherState.ENQUEUED) {
					watcherItem.state = WatcherState.ENQUEUED;
					enqueuedWatcherItems.add(watcherItem);
					Collections.sort(enqueuedWatcherItems);
				}
				if (watcherItem != null) {
					notifyWatcherUpdate(watcherItem);
				}
				startNext();
				break;
			}
			case WATCHER_DISABLE: {
				WatcherItem watcherItem = removeOrCancelWatcherItemIfNotNeeded(threadKey);
				if (watcherItem != null) {
					notifyWatcherUpdate(watcherItem);
				}
				break;
			}
		}
	};

	private final Runnable myPostsObserver = () -> syncTrackedThreads(true);

	private void syncTrackedThreads(boolean refreshAdded) {
		if (Preferences.isAdaptiveWatcherEnabled()) lastOwnPosts = MyPostsStorage.getInstance().getLastOwnPostTimes();
		HashSet<ThreadKey> updatedKeys = new HashSet<>();
		if (Preferences.isTrackMyPostsEnabled() && Preferences.isTrackedRepliesLocalCheckEnabled()) {
			for (MyPostsStorage.ThreadKey key : MyPostsStorage.getInstance().getActiveThreadKeys()) {
				updatedKeys.add(new ThreadKey(key.chanName, key.boardName, key.threadNumber));
			}
		}
		if (trackedThreadKeys.equals(updatedKeys)) {
			if (refreshAdded && Preferences.isAdaptiveWatcherEnabled()) startNextFinished(false);
			return;
		}
		HashSet<ThreadKey> previousKeys = new HashSet<>(trackedThreadKeys);
		trackedThreadKeys.clear();
		trackedThreadKeys.addAll(updatedKeys);
		boolean added = false;
		for (ThreadKey threadKey : updatedKeys) {
			if (!previousKeys.remove(threadKey)) {
				WatcherItem item = addWatcherItem(threadKey, false);
				if (refreshAdded && Preferences.isAdaptiveWatcherEnabled() && item.task == null) {
					item.firstTrackedCheck = true;
				}
				added = true;
			}
		}
		for (ThreadKey threadKey : previousKeys) {
			removeOrCancelWatcherItemIfNotNeeded(threadKey);
		}
		if (added) {
			resolveWatcherItems();
			if (refreshAdded) {
				refreshAll(null, false, !Preferences.isAdaptiveWatcherEnabled());
			}
		}
	}

	private void resolveWatcherItems() {
		if (resolveItemsTask == null) {
			HashSet<ThreadKey> resolveThreads = null;
			for (WatcherItem watcherItem : watcherItems.values()) {
				if (!watcherItem.resolved || Preferences.isAdaptiveWatcherEnabled()
						&& WatcherScheduleStore.getInstance().cached(watcherItem.databaseKey()) == null) {
					if (resolveThreads == null) {
						resolveThreads = new HashSet<>();
					}
					resolveThreads.add(watcherItem.threadKey);
				}
			}
			if (resolveThreads != null && !resolveThreads.isEmpty()) {
				resolveItemsTask = new ResolveItemsTask(this::onResolveWatcherItemResult, resolveThreads);
				resolveItemsTask.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
			}
		}
	}

	private void onResolveWatcherItemResult(List<ResolveItemsTask.Item> items) {
		resolveItemsTask = null;
		for (ResolveItemsTask.Item item : items) {
			WatcherItem watcherItem = watcherItems.get(item.threadKey);
			if (watcherItem != null && !watcherItem.resolved) {
				watcherItem.resolved = true;
				watcherItem.newCount = item.newCount;
				watcherItem.deleted = item.deleted;
				watcherItem.error = item.error;
				watcherItem.lastUpdate = item.lastUpdate;
				notifyWatcherUpdate(watcherItem);
			}
		}
		Collections.sort(enqueuedWatcherItems);
		resolveWatcherItems();
		if (Preferences.isAdaptiveWatcherEnabled()) refreshAll(null, false, false);
		else startNext();
	}

	private void startNext() {
		HashSet<String> priorityChanNames = workPriorityChanNames;
		priorityChanNames.clear();
		priorityChanNames.addAll(clients.values());
		Iterator<WatcherItem> iterator = enqueuedWatcherItems.iterator();
		while (iterator.hasNext()) {
			WatcherItem watcherItem = iterator.next();
			if (watcherItem.resolved) {
				if (Preferences.isAdaptiveWatcherEnabled() && watcherItem.task == null
						&& !watcherItem.manualQueued && !hasForegroundClient()) {
					watcherItem.state = WatcherState.IDLE;
					iterator.remove();
					continue;
				}
				if (watcherItem.state != WatcherState.ENQUEUED) {
					iterator.remove();
				} else if (watcherItem.task == null) {
					Chan chan = Chan.get(watcherItem.threadKey.chanName);
					if (isWatcherSupported(chan) && !isBlocked(watcherItem.threadKey)
							&& isForumCheckAllowed(watcherItem.threadKey)) {
						if (!watcherItem.manualQueued && NetworkObserver.getInstance().isNetworkAccessBlocked()) {
							watcherItem.networkDeferred = true;
							watcherItem.state = WatcherState.UNAVAILABLE;
							iterator.remove();
							notifyWatcherUpdate(watcherItem);
							NetworkActivityDiagnostics.event("event=watcher_read_deferred reason=network_blocked", false);
							continue;
						}
						HashSet<InternalSession> sessions = sessionsMap.get(watcherItem.threadKey);
						Worker worker;
						if (sessions != null && !sessions.isEmpty()) {
							worker = WORKER_FOREGROUND;
						} else if (isWorkEnabled(watcherItem.threadKey)) {
							boolean priority = priorityChanNames.contains(watcherItem.threadKey.chanName);
							worker = priority ? WORKER_PRIORITY : WORKER_BACKGROUND;
						} else {
							watcherItem.state = WatcherState.IDLE;
							iterator.remove();
							worker = null;
						}
						if (worker != null && worker.isAvailable()) {
							if (Preferences.isAdaptiveWatcherEnabled() && !watcherItem.manualQueued) {
								ThreadKey key = watcherItem.threadKey;
								long now = System.currentTimeMillis();
								if (WatcherSiteAvailability.allowedAt(key.chanName, key.boardName, now) > now) {
									watcherItem.state = WatcherState.UNAVAILABLE;
									iterator.remove();
									notifyWatcherUpdate(watcherItem);
									continue;
								}
								if (automaticSiteRunning(key.chanName)) continue;
							}
							NetworkDiagnostics.Origin origin = NetworkDiagnostics.watcherOrigin(
									isFavoriteEnabled(watcherItem.threadKey), isTracked(watcherItem.threadKey));
							if (origin == NetworkDiagnostics.Origin.UNSPECIFIED && worker == WORKER_FOREGROUND) {
								origin = NetworkDiagnostics.Origin.THREAD_SCREEN;
							}
							com.mishiranu.dashchan.util.NetworkActivityDiagnostics.event("event=watcher_dispatch origin=" + origin
									+ " worker=" + (worker == WORKER_FOREGROUND ? "foreground"
									: worker == WORKER_PRIORITY ? "priority" : "background"), true);
							watcherItem.createAndExecuteTask(worker, false, true, null, origin, null, !watcherItem.manualQueued);
						}
					} else {
						watcherItem.state = WatcherState.IDLE;
						iterator.remove();
					}
				}
			}
		}
		startNextFinished(false);
	}

	private void startNextFinished(boolean forceForeground) {
		ConcurrentUtils.HANDLER.removeCallbacks(refreshAllRunnable);
		if (Preferences.isAdaptiveWatcherEnabled()) {
			scheduleAdaptiveRefresh(forceForeground);
			return;
		}
		if (NetworkObserver.getInstance().isNetworkAccessBlocked()) return;
		if (enqueuedWatcherItems.isEmpty()) {
			boolean foreground = forceForeground;
			if (!foreground) {
				for (Client client : workClients) {
					Client.Callback callback = client.getCallback();
					if (!foreground && callback != null && callback.isWatcherClientForeground()) {
						// Consume iterator completely
						foreground = true;
					}
				}
			}
			int interval = getRefreshInterval(foreground);
			if (interval > 0) {
				if (lastRefreshAll == 0) {
					lastRefreshAll = SystemClock.elapsedRealtime();
				}
				long time = Math.max(0, lastRefreshAll + interval - SystemClock.elapsedRealtime());
				ConcurrentUtils.HANDLER.postDelayed(refreshAllRunnable, time);
			}
		}
	}

	private void notifyWatcherUpdate(WatcherItem watcherItem) {
		ThreadKey threadKey = watcherItem.threadKey;
		for (Client client : workClients) {
			Client.Callback callback = client.getCallback();
			if (callback != null) {
				callback.onWatcherUpdate(threadKey.chanName, threadKey.boardName,
						threadKey.threadNumber, getCounter(watcherItem));
			}
		}
	}

	private boolean isBlocked(ThreadKey threadKey) {
		boolean blocked = false;
		for (InternalSession session : getSessionConcurrentIterable(threadKey)) {
			if (!blocked && session.isUpdateBlocked()) {
				// Consume iterator completely
				blocked = true;
			}
		}
		return blocked;
	}

	private boolean isFavoriteEnabled(ThreadKey threadKey) {
		FavoritesStorage.FavoriteItem favoriteItem = FavoritesStorage.getInstance()
				.getFavorite(threadKey.chanName, threadKey.boardName, threadKey.threadNumber);
		return favoriteItem != null && favoriteItem.watcherEnabled;
	}

	private boolean isTracked(ThreadKey threadKey) {
		return Preferences.isTrackMyPostsEnabled() && Preferences.isTrackedRepliesLocalCheckEnabled()
				&& trackedThreadKeys.contains(threadKey);
	}

	private boolean isWorkEnabled(ThreadKey threadKey) {
		return isForumCheckAllowed(threadKey) && (isFavoriteEnabled(threadKey) || isTracked(threadKey));
	}

	private boolean isNeeded(WatcherItem watcherItem, boolean enabledOnly) {
		ThreadKey threadKey = watcherItem.threadKey;
		HashSet<InternalSession> sessions = sessionsMap.get(threadKey);
		if (sessions != null && !sessions.isEmpty()) {
			return true;
		}
		if (isTracked(threadKey)) {
			return true;
		}
		FavoritesStorage.FavoriteItem favoriteItem = FavoritesStorage.getInstance().getFavorite(threadKey.chanName,
				threadKey.boardName, threadKey.threadNumber);
		return favoriteItem != null && (!enabledOnly || favoriteItem.watcherEnabled);
	}

	private WatcherItem removeOrCancelWatcherItemIfNotNeeded(ThreadKey threadKey) {
		WatcherItem watcherItem = watcherItems.get(threadKey);
		if (watcherItem != null && !isNeeded(watcherItem, true)) {
			watcherItem.cancel();
			if (isNeeded(watcherItem, false)) {
				notifyWatcherUpdate(watcherItem);
			} else {
				watcherItems.remove(threadKey);
				enqueuedWatcherItems.remove(watcherItem);
			}
			startNext();
			return null;
		} else {
			return watcherItem;
		}
	}

	private WatcherItem addWatcherItem(ThreadKey threadKey, boolean resolve) {
		WatcherItem watcherItem = watcherItems.get(threadKey);
		if (watcherItem == null) {
			watcherItem = new WatcherItem(threadKey);
			watcherItems.put(threadKey, watcherItem);
			if (resolve) {
				resolveWatcherItems();
			}
		}
		return watcherItem;
	}

	private void registerClient(Client client, String chanName) {
		boolean newClient = !clients.containsKey(client);
		String oldChanName = clients.put(client, chanName);
		if (newClient || !CommonUtils.equals(oldChanName, chanName)) {
			startNext();
		}
	}

	private void unregisterClient(Client client) {
		clients.remove(client);
	}

	private void registerSession(InternalSession session, ThreadKey threadKey) {
		HashSet<InternalSession> sessions = sessionsMap.get(threadKey);
		if (sessions == null) {
			sessions = new HashSet<>(1);
			sessionsMap.put(threadKey, sessions);
		}
		sessions.add(session);
		addWatcherItem(threadKey, true);
	}

	private void unregisterSession(InternalSession session, ThreadKey threadKey) {
		HashSet<InternalSession> sessions = sessionsMap.get(threadKey);
		if (sessions != null) {
			boolean removed = sessions.remove(session);
			if (sessions.isEmpty()) {
				sessionsMap.remove(threadKey);
			}
			if (removed) {
				removeOrCancelWatcherItemIfNotNeeded(threadKey);
			}
		}
	}

	private Iterable<InternalSession> getSessionConcurrentIterable(ThreadKey threadKey) {
		workSessions.valuesOnce = sessionsMap.get(threadKey);
		return workSessions;
	}

	private boolean automaticSiteRunning(String chanName) {
		if (WatcherSiteAvailability.isAutomaticInFlight(chanName)) return true;
		for (WatcherItem item : watcherItems.values()) {
			if (item.task != null && item.task.automatic && chanName.equals(item.threadKey.chanName)) return true;
		}
		return false;
	}

	private boolean hasForegroundClient() {
		for (Client client : clients.keySet()) {
			Client.Callback callback = client.getCallback();
			if (callback != null && callback.isWatcherClientForeground()) return true;
		}
		return false;
	}

	private boolean adaptiveCandidate(WatcherItem item) {
		return item.resolved && item.task == null && item.state != WatcherState.ENQUEUED
				&& isWatcherSupported(Chan.get(item.threadKey.chanName)) && !isBlocked(item.threadKey)
				&& (isTracked(item.threadKey) || isFavoriteEnabled(item.threadKey) && Preferences.getWatcherRefreshInterval() > 0);
	}

	private boolean adaptiveEligible(WatcherItem item) {
		return adaptiveCandidate(item) && isForumCheckAllowed(item.threadKey);
	}

	private long adaptiveDueAt(WatcherItem item, long now) {
		WatcherScheduleStore store = WatcherScheduleStore.getInstance();
		WatcherSchedule.State state = store.cached(item.databaseKey());
		if (state == null) return Long.MAX_VALUE;
		if (store.isInFlight(item.databaseKey()) || automaticSiteRunning(item.threadKey.chanName)) return Long.MAX_VALUE;
		boolean favorite = isFavoriteEnabled(item.threadKey) && Preferences.getWatcherRefreshInterval() > 0;
		long own = lastOwnPosts.getOrDefault(new MyPostsStorage.ThreadKey(item.threadKey.chanName,
				item.threadKey.boardName, item.threadKey.threadNumber), 0L);
		long interval = WatcherSchedule.interval(now, state.lastPost, own, true, favorite,
				sessionsMap.containsKey(item.threadKey), Preferences.getExplicitFavoriteWatcherInterval());
		long threadDue = state.dueAt(now, interval, true);
		if (item.firstTrackedCheck) {
			if (state.lastSuccess <= 0L || now - state.lastSuccess > 1000L) threadDue = now;
			else item.firstTrackedCheck = false;
		}
		return WatcherSiteAvailability.adjustDueAt(item.threadKey.chanName, item.threadKey.boardName, now, threadDue, state);
	}

	private void scheduleAdaptiveRefresh(boolean forceForeground) {
		if (!forceForeground && !hasForegroundClient()) return;
		if (!WatcherSiteAvailability.networkAllowed()) return;
		long now = System.currentTimeMillis();
		long next = Long.MAX_VALUE;
		for (WatcherItem item : watcherItems.values()) {
			if (adaptiveEligible(item)) next = Math.min(next, adaptiveDueAt(item, now));
		}
		if (next != Long.MAX_VALUE) {
			ConcurrentUtils.HANDLER.postDelayed(refreshAllRunnable, Math.max(1000L, next - now));
		}
	}

	private void refreshAdaptive(String chanName) {
		if (hasForegroundClient()) {
			boolean available = WatcherSiteAvailability.networkAllowed();
			long now = System.currentTimeMillis();
			int due = 0, eligible = 0, paused = 0, disabledForums = 0;
			for (WatcherItem item : watcherItems.values()) {
				if ((chanName == null || chanName.equals(item.threadKey.chanName)) && adaptiveCandidate(item)) {
					if (!isForumCheckAllowed(item.threadKey)) {
						disabledForums++;
						continue;
					}
					eligible++;
					if (!available || WatcherSiteAvailability.allowedAt(item.threadKey.chanName, item.threadKey.boardName, now) > now) {
						paused++;
						if (item.state != WatcherState.UNAVAILABLE) {
							item.state = WatcherState.UNAVAILABLE;
							notifyWatcherUpdate(item);
						}
					} else if (adaptiveDueAt(item, now) <= now) {
						item.state = WatcherState.ENQUEUED;
						item.manualQueued = false;
						enqueuedWatcherItems.add(item);
						notifyWatcherUpdate(item);
						due++;
					} else if (item.state == WatcherState.UNAVAILABLE) {
						item.state = WatcherState.IDLE;
						notifyWatcherUpdate(item);
					}
				}
			}
			NetworkActivityDiagnostics.event("event=watcher_adaptive_dispatch due=" + due + " eligible=" + eligible
					+ " paused=" + paused + " disabled_forum_targets=" + disabledForums
					+ " available=" + available, false);
		}
		Collections.sort(enqueuedWatcherItems);
		startNext();
	}

	private void notifySiteIndicators() {
		for (Client client : workClients) {
			Client.Callback callback = client.getCallback();
			if (callback != null) callback.onWatcherSiteStateChanged();
		}
	}

	private final java.util.function.Consumer<Boolean> adaptiveSiteListener = indicator -> {
		if (indicator) notifySiteIndicators();
		if (Preferences.isAdaptiveWatcherEnabled()) refreshAll(null, false, false);
	};

	private final Runnable networkAccessListener = () -> {
		boolean blocked = NetworkObserver.getInstance().isNetworkAccessBlocked();
		if (blocked == lastNetworkAccessBlocked) return;
		lastNetworkAccessBlocked = blocked;
		if (!Preferences.isAdaptiveWatcherEnabled()) {
			lastRefreshAll = 0L;
			refreshAll(null, false, false);
		}
	};

	private final Runnable refreshAllRunnable = () -> {
		lastRefreshAll = 0;
		refreshAll(null, false, false);
	};

	private void refreshAll(String chanName, boolean forceNetwork, boolean forceNow) {
		if (Preferences.isAdaptiveWatcherEnabled() && !forceNetwork) {
			refreshAdaptive(chanName);
			return;
		}
		long now = SystemClock.elapsedRealtime();
		NetworkObserver observer = NetworkObserver.getInstance();
		boolean networkBlocked = !forceNetwork && observer.isNetworkAccessBlocked();
		boolean unavailable = networkBlocked || !forceNetwork && Preferences.isWatcherWifiOnly() &&
				!observer.hasActiveWifiTransport();
		for (WatcherItem watcherItem : watcherItems.values()) {
			if (chanName == null || chanName.equals(watcherItem.threadKey.chanName)) {
				Chan chan = Chan.get(watcherItem.threadKey.chanName);
				int interval = getRefreshInterval(watcherItem, true);
				if (isWatcherSupported(chan) && !isBlocked(watcherItem.threadKey) &&
						isWorkEnabled(watcherItem.threadKey) && (forceNow || interval > 0)) {
					if (unavailable) {
						if (networkBlocked && watcherItem.task == null && !watcherItem.manualQueued
								&& (forceNow || watcherItem.checkInterval(now, interval))) {
							watcherItem.networkDeferred = true;
						}
						if (watcherItem.state == WatcherState.IDLE) {
							watcherItem.state = WatcherState.UNAVAILABLE;
							notifyWatcherUpdate(watcherItem);
						}
					} else {
						if (forceNetwork && watcherItem.task != null && watcherItem.task.task.mayUsePikabuPartial()) {
							watcherItem.cancel();
							watcherItem.manualQueued = true;
							if (watcherItem.state != WatcherState.ENQUEUED) {
								watcherItem.state = WatcherState.ENQUEUED;
								enqueuedWatcherItems.add(watcherItem);
							}
							notifyWatcherUpdate(watcherItem);
						} else if (forceNetwork && watcherItem.state == WatcherState.ENQUEUED
								&& watcherItem.task == null && Preferences.isAdaptiveWatcherEnabled()
								&& chan.performer instanceof PikabuChanPerformer) {
							watcherItem.manualQueued = true;
						} else if (watcherItem.state != WatcherState.ENQUEUED &&
								(forceNow || watcherItem.networkDeferred || watcherItem.checkInterval(now, interval))) {
							watcherItem.state = WatcherState.ENQUEUED;
							watcherItem.manualQueued = forceNetwork;
							notifyWatcherUpdate(watcherItem);
							enqueuedWatcherItems.add(watcherItem);
						} else if (watcherItem.state == WatcherState.UNAVAILABLE && watcherItem.task == null) {
							watcherItem.state = WatcherState.IDLE;
							notifyWatcherUpdate(watcherItem);
						}
					}
				}
			}
		}
		Collections.sort(enqueuedWatcherItems);
		startNext();
	}

	private void refreshThread(ThreadKey threadKey) {
		WatcherItem item = watcherItems.get(threadKey);
		if (item == null || item.task != null && !item.task.task.mayUsePikabuPartial()
				|| item.state == WatcherState.ENQUEUED && !isPartialObservationRunning(threadKey)
						&& !(item.task == null && Preferences.isAdaptiveWatcherEnabled()
								&& Chan.get(threadKey.chanName).performer instanceof PikabuChanPerformer)
				|| !isFavoriteEnabled(threadKey) || !isWatcherSupported(Chan.get(threadKey.chanName))
				|| isBlocked(threadKey)) {
			return;
		}
		// Explicit refresh can promote a partial observer to a complete read.
		if (item.task != null) item.cancel();
		if (item.state != WatcherState.ENQUEUED) enqueuedWatcherItems.add(item);
		item.state = WatcherState.ENQUEUED;
		item.manualQueued = true;
		notifyWatcherUpdate(item);
		Collections.sort(enqueuedWatcherItems);
		startNext();
	}

	private void refreshForeground(ThreadKey threadKey, boolean reload, ChanPerformer.ReadPostsResult recovered) {
		refreshForeground(threadKey, reload, recovered, null);
	}

	private void refreshForeground(ThreadKey threadKey, boolean reload, ChanPerformer.ReadPostsResult recovered,
			NetworkDiagnostics.PostTrace postTrace) {
		refreshForeground(threadKey, reload, recovered, postTrace, false);
	}

	private void refreshForeground(ThreadKey threadKey, boolean reload, ChanPerformer.ReadPostsResult recovered,
			NetworkDiagnostics.PostTrace postTrace, boolean automatic) {
		WatcherItem watcherItem = watcherItems.get(threadKey);
		if (watcherItem != null) {
			if (automatic && !isForumCheckAllowed(threadKey)) {
				for (InternalSession session : getSessionConcurrentIterable(threadKey)) {
					session.onReadPostsSuccess(PagesDatabase.getInstance().getCacheState(watcherItem.databaseKey()),
							CONSUME_REPLIES_EMPTY);
				}
				return;
			}
			NetworkDiagnostics.Origin origin = postTrace != null
					? NetworkDiagnostics.Origin.AFTER_POST : NetworkDiagnostics.Origin.THREAD_SCREEN;
			com.mishiranu.dashchan.util.NetworkActivityDiagnostics.event("event=watcher_screen_request origin=" + origin
					+ " reload=" + reload + " recovered=" + (recovered != null), true);
			watcherItem.createAndExecuteTask(WORKER_FOREGROUND, reload, false, recovered, origin, postTrace, automatic);
		}
	}

	private void notifyExtracted(ThreadKey threadKey) {
		WatcherItem watcherItem = watcherItems.get(threadKey);
		if (watcherItem != null && watcherItem.newCount > 0) {
			watcherItem.newCount = 0;
			notifyWatcherUpdate(watcherItem);
		}
	}

	private void cancelBlockedUpdate(ThreadKey threadKey) {
		WatcherItem watcherItem = watcherItems.get(threadKey);
		if (watcherItem != null && watcherItem.task != null) {
			watcherItem.cancel();
			notifyWatcherUpdate(watcherItem);
		}
	}

	private boolean isPartialObservationRunning(ThreadKey threadKey) {
		WatcherItem item = watcherItems.get(threadKey);
		return item != null && item.task != null && item.task.task.mayUsePikabuPartial();
	}

	private boolean hasTask(ThreadKey threadKey) {
		WatcherItem watcherItem = watcherItems.get(threadKey);
		return watcherItem != null && watcherItem.task != null;
	}

	private Counter getCounter(ThreadKey threadKey) {
		WatcherItem watcherItem = watcherItems.get(threadKey);
		return watcherItem != null ? getCounter(watcherItem) : Counter.INITIAL;
	}

	private Counter getCounter(WatcherItem watcherItem) {
		ThreadKey threadKey = watcherItem.threadKey;
		boolean enabled = isFavoriteEnabled(threadKey);
		Counter.State state = enabled ? watcherItem.state == WatcherState.UNAVAILABLE
				? Counter.State.UNAVAILABLE : Counter.State.ENABLED : Counter.State.DISABLED;
		return new Counter(state, watcherItem.task != null,
				watcherItem.newCount, watcherItem.deleted, watcherItem.error);
	}

	private int getRefreshInterval(WatcherItem watcherItem, boolean foreground) {
		int interval = 0;
		if (isFavoriteEnabled(watcherItem.threadKey)) {
			interval = Preferences.getWatcherRefreshInterval() * 1000;
			if (!foreground && interval > 0) {
				interval = Math.max(interval, BACKGROUND_REFRESH_INTERVAL);
			}
		}
		if (isTracked(watcherItem.threadKey)) {
			int trackedInterval = foreground ? Preferences.getTrackedRepliesRefreshInterval()
					: BACKGROUND_REFRESH_INTERVAL;
			interval = interval > 0 ? Math.min(interval, trackedInterval) : trackedInterval;
		}
		return interval;
	}

	private int getRefreshInterval(boolean foreground) {
		int interval = 0;
		for (WatcherItem watcherItem : watcherItems.values()) {
			int itemInterval = getRefreshInterval(watcherItem, foreground);
			if (itemInterval > 0) {
				interval = interval > 0 ? Math.min(interval, itemInterval) : itemInterval;
			}
		}
		return interval;
	}

	private void suspendForumCheck(WatcherItem item) {
		if (item.task != null && !item.task.automatic) return;
		boolean running = item.task != null;
		boolean queued = item.state == WatcherState.ENQUEUED;
		item.cancel();
		item.state = WatcherState.IDLE;
		item.manualQueued = false;
		enqueuedWatcherItems.remove(item);
		if (running) {
			PagesDatabase.Cache.State cacheState = PagesDatabase.getInstance().getCacheState(item.databaseKey());
			for (InternalSession session : getSessionConcurrentIterable(item.threadKey)) {
				session.onReadPostsSuccess(cacheState, CONSUME_REPLIES_EMPTY);
			}
		}
		if (running || queued) notifyWatcherUpdate(item);
	}

	private void onForumEnabledChanged(String chanName) {
		boolean enabled = Preferences.isChanEnabled(chanName);
		int excluded = 0;
		int saved = 0;
		for (WatcherItem item : new ArrayList<>(watcherItems.values())) {
			if (!chanName.equals(item.threadKey.chanName)) continue;
			if (!isForumCheckAllowed(item.threadKey)) {
				suspendForumCheck(item);
				excluded++;
			} else if (!enabled) {
				saved++;
			}
		}
		String source = ChanManager.getInstance().isBuiltInChan(chanName) ? chanName : "extension";
		NetworkActivityDiagnostics.event("event=watcher_forum_enabled_changed source=" + source + " enabled=" + enabled
				+ " excluded=" + excluded + " saved=" + saved, true);
		refreshAll(chanName, false, false);
	}

	private final SharedPreferences.Listener preferencesListener = key -> {
		String chanName = Preferences.getChanNameByEnabledKey(key);
		if (chanName != null) {
			onForumEnabledChanged(chanName);
		} else if (Preferences.KEY_ADAPTIVE_WATCHER.equals(key)) {
			ConcurrentUtils.HANDLER.removeCallbacks(refreshAllRunnable);
			for (Iterator<WatcherItem> iterator = enqueuedWatcherItems.iterator(); iterator.hasNext();) {
				WatcherItem item = iterator.next();
				if (item.task == null && !item.manualQueued) {
					item.state = WatcherState.IDLE;
					iterator.remove();
				}
			}
			if (Preferences.isAdaptiveWatcherEnabled()) {
				WatcherSiteAvailability.addListener(adaptiveSiteListener);
				lastOwnPosts = MyPostsStorage.getInstance().getLastOwnPostTimes();
				resolveWatcherItems();
				refreshAll(null, false, false);
			} else {
				WatcherSiteAvailability.removeListener(adaptiveSiteListener);
				notifySiteIndicators();
				lastRefreshAll = 0L;
				startNext();
			}
		} else if (Preferences.KEY_WATCHER_WIFI_ONLY.equals(key) && Preferences.isAdaptiveWatcherEnabled()) {
			refreshAll(null, false, false);
		} else if (Preferences.KEY_WATCHER_REFRESH_INTERVAL.equals(key)
				|| Preferences.KEY_TRACKED_REPLIES_REFRESH_INTERVAL.equals(key)) {
			ConcurrentUtils.HANDLER.removeCallbacks(refreshAllRunnable);
			startNext();
		} else if (Preferences.KEY_TRACK_MY_POSTS.equals(key)
				|| Preferences.KEY_TRACKED_REPLIES_LOCAL_CHECK.equals(key)) {
			syncTrackedThreads(true);
		} else if (Preferences.KEY_THEME.equals(key) || Preferences.KEY_AUTOMATIC_DAY_NIGHT_THEME.equals(key)
				|| Preferences.KEY_DAY_THEME.equals(key) || Preferences.KEY_NIGHT_THEME.equals(key)) {
			updateNotificationColor();
		}
	};

	private void updateNotificationColor() {
		ThemeEngine.Theme theme = ThemeEngine.attachAndApply(this);
		notificationColor = theme.accent;
	}

	private static final Worker WORKER_FOREGROUND = new Worker(ConcurrentUtils.PARALLEL_EXECUTOR);
	private static final Worker WORKER_PRIORITY = new Worker("WatcherPriority", 3);
	private static final Worker WORKER_BACKGROUND = new Worker("WatcherBackground", 3);

	private static class Worker {
		private final Executor executor;
		private final int limit;
		private int count;

		private Worker(Executor executor, int limit) {
			this.executor = executor;
			this.limit = limit;
		}

		public Worker(Executor executor) {
			this(executor, 0);
		}

		public Worker(String name, int limit) {
			this(ConcurrentUtils.newThreadPool(limit, limit, 0, name, null), limit);
		}

		public boolean isAvailable() {
			return limit <= 0 || count < limit;
		}

		public void acquire() {
			count++;
		}

		public void release() {
			count--;
		}
	}
}
