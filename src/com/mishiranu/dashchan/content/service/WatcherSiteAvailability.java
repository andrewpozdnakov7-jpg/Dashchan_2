package com.mishiranu.dashchan.content.service;

import chan.content.ChanManager;
import chan.http.HttpException;
import com.mishiranu.dashchan.content.NetworkObserver;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.database.PagesDatabase;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.NetworkActivityDiagnostics;
import com.mishiranu.dashchan.util.SharedPreferences;
import java.net.UnknownHostException;
import java.util.HashSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.Consumer;

/** Shared, persisted site backoff with a single outstanding automatic read per site. */
public final class WatcherSiteAvailability {
	private static final ConcurrentHashMap<String, WatcherSitePolicy.Pause> pauses = new ConcurrentHashMap<>();
	private static final HashSet<String> automaticSites = new HashSet<>();
	private static final Object leaseLock = new Object();
	private static final Object stateLock = new Object();
	private static final CopyOnWriteArraySet<Consumer<Boolean>> listeners = new CopyOnWriteArraySet<>();
	private static volatile boolean ready;
	private static volatile long networkStableAt;
	private static String lastNetwork;
	private static boolean lastAccessBlocked;
	private static boolean observing;

	private WatcherSiteAvailability() {}

	private static final Runnable networkListener = WatcherSiteAvailability::networkChanged;
	private static final SharedPreferences.Listener preferenceListener = key -> {
		if (Preferences.KEY_ADAPTIVE_WATCHER.equals(key)) updateEnabled();
	};

	public static void install() {
		Preferences.PREFERENCES.register(preferenceListener);
		updateEnabled();
	}

	private static void updateEnabled() {
		boolean enabled = Preferences.isAdaptiveWatcherEnabled();
		if (enabled && !observing) {
			observing = true;
			lastNetwork = null;
			networkStableAt = 0L;
			NetworkObserver.getInstance().addListener(networkListener);
			networkChanged();
			ConcurrentUtils.PARALLEL_EXECUTOR.execute(WatcherSiteAvailability::ensureLoaded);
			notifyChanged(true);
		} else if (!enabled && observing) {
			observing = false;
			NetworkObserver.getInstance().removeListener(networkListener);
			lastNetwork = null;
			networkStableAt = 0L;
			synchronized (leaseLock) { leaseLock.notifyAll(); }
			notifyChanged(true);
		}
	}

	public static void ensureLoaded() {
		if (ready) return;
		synchronized (stateLock) {
			if (ready) return;
			pauses.putAll(WatcherScheduleStore.getInstance().loadPauses());
			ready = true;
		}
		notifyChanged(true);
	}

	private static void networkChanged() {
		if (!Preferences.isAdaptiveWatcherEnabled()) return;
		NetworkObserver observer = NetworkObserver.getInstance();
		NetworkObserver.Snapshot state = observer.getSnapshot();
		String signature = observer.getNetworkGeneration() + ":" + state.available + ":" + state.internet
				+ ":" + state.wifi + ":" + state.cellular + ":" + state.vpn;
		boolean blocked = observer.isNetworkAccessBlocked();
		boolean networkChanged = !signature.equals(lastNetwork);
		if (!networkChanged && blocked == lastAccessBlocked) return;
		boolean changed = networkChanged && lastNetwork != null;
		lastNetwork = signature;
		lastAccessBlocked = blocked;
		if (changed) {
			networkStableAt = state.available && state.internet ? System.currentTimeMillis() + 5000L : 0L;
			NetworkActivityDiagnostics.event("event=watcher_network_changed stable_at=" + networkStableAt, true);
		}
		synchronized (leaseLock) { leaseLock.notifyAll(); }
		notifyChanged(false);
	}

	public static boolean networkAllowed() {
		return !NetworkObserver.getInstance().isNetworkAccessBlocked() && networkTransportAllowed();
	}

	static boolean networkTransportAllowed() {
		NetworkObserver observer = NetworkObserver.getInstance();
		NetworkObserver.Snapshot state = observer.getSnapshot();
		return state.available && state.internet && (!Preferences.isWatcherWifiOnly() || state.wifi);
	}

	private static String siteKey(String chan) { return "S:" + chan; }
	private static String boardKey(String chan, String board) { return "B:" + chan + "\n" + (board != null ? board : ""); }

	public static long allowedAt(String chan, String board, long now) {
		if (!Preferences.isAdaptiveWatcherEnabled()) return now;
		if (!ready || !networkAllowed()) return Long.MAX_VALUE;
		WatcherSitePolicy.Pause site = pauses.get(siteKey(chan));
		WatcherSitePolicy.Pause section = pauses.get(boardKey(chan, board));
		long siteTime = site != null ? site.allowedAt(now, networkStableAt) : now;
		long boardTime = section != null ? section.allowedAt(now, 0L) : now;
		return Math.max(siteTime, boardTime);
	}

	public static long adjustDueAt(String chan, String board, long now, long threadDue, WatcherSchedule.State state) {
		WatcherSitePolicy.Pause site = pauses.get(siteKey(chan));
		if (site != null && site.reason == WatcherSitePolicy.Reason.NETWORK && networkStableAt > site.since
				&& state.lastAttempt > state.lastSuccess && state.lastAttempt <= site.since) {
			threadDue = Math.min(threadDue, networkStableAt);
		}
		return Math.max(threadDue, allowedAt(chan, board, now));
	}

	public static boolean isChallengePaused(String chan) {
		if (!Preferences.isAdaptiveWatcherEnabled() || chan == null) return false;
		WatcherSitePolicy.Pause pause = pauses.get(siteKey(chan));
		return pause != null && pause.reason == WatcherSitePolicy.Reason.CHALLENGE;
	}

	public static boolean isAutomaticInFlight(String chan) {
		synchronized (leaseLock) { return automaticSites.contains(chan); }
	}

	/** Wait only on a reader thread; recheck every queued target before its network request. */
	public static boolean acquireAutomatic(String chan, String board) throws InterruptedException {
		ensureLoaded();
		synchronized (leaseLock) {
			while (Preferences.isAdaptiveWatcherEnabled()) {
				long now = System.currentTimeMillis();
				if (allowedAt(chan, board, now) > now) return false;
				if (automaticSites.add(chan)) return true;
				leaseLock.wait();
			}
			return false;
		}
	}

	public static void releaseAutomatic(String chan) {
		synchronized (leaseLock) {
			automaticSites.remove(chan);
			leaseLock.notifyAll();
		}
		notifyChanged(false);
	}

	public static void targetReleased() { notifyChanged(false); }

	public static void onSuccess(String chan, String board) {
		if (!Preferences.isAdaptiveWatcherEnabled() || chan == null) return;
		ensureLoaded();
		boolean changed, challenge;
		synchronized (stateLock) {
			long now = System.currentTimeMillis();
			WatcherSitePolicy.Pause site = pauses.get(siteKey(chan));
			challenge = site != null && site.reason == WatcherSitePolicy.Reason.CHALLENGE;
			changed = removeOnSuccess(siteKey(chan), now) | removeOnSuccess(boardKey(chan, board), now);
		}
		if (changed) {
			NetworkActivityDiagnostics.event("event=watcher_site_available source=" + source(chan), true);
			notifyChanged(challenge);
		}
	}

	private static boolean removeOnSuccess(String key, long now) {
		WatcherSitePolicy.Pause before = pauses.get(key);
		if (before == null || !before.clearsOnSuccess(now)) return false;
		pauses.remove(key);
		WatcherScheduleStore.getInstance().savePause(key, null);
		return true;
	}

	private static String source(String chan) {
		return ChanManager.getInstance().isBuiltInChan(chan) ? chan : "extension";
	}

	public static void onFailure(PagesDatabase.ThreadKey key, ErrorItem error, HttpException exception,
			int responseCode, boolean challenge, long retryAfter) {
		if (!Preferences.isAdaptiveWatcherEnabled()) return;
		WatcherSitePolicy.Reason reason = classify(error, exception, responseCode, challenge);
		if (reason == null) return;
		ensureLoaded();
		String scope = reason == WatcherSitePolicy.Reason.FORBIDDEN ? boardKey(key.chanName, key.boardName) : siteKey(key.chanName);
		WatcherSitePolicy.Pause previous, next;
		synchronized (stateLock) {
			previous = pauses.get(scope);
			next = WatcherSitePolicy.failure(previous, reason, System.currentTimeMillis(), retryAfter);
			if (next == previous) return;
			pauses.put(scope, next);
			WatcherScheduleStore.getInstance().savePause(scope, next);
		}
		NetworkActivityDiagnostics.event("event=watcher_site_paused source=" + source(key.chanName)
				+ " reason=" + next.reason + " until=" + next.until + " failures=" + next.failures
				+ " status=" + responseCode + " retry_after=" + retryAfter, true);
		notifyChanged(next.reason == WatcherSitePolicy.Reason.CHALLENGE);
	}

	private static WatcherSitePolicy.Reason classify(ErrorItem error, HttpException exception, int status, boolean challenge) {
		ErrorItem.Type type = error != null ? error.type : null;
		boolean confirmedChallenge = challenge || status <= 0 && (type == ErrorItem.Type.FIREWALL_BLOCK
				|| type == ErrorItem.Type.BROWSER_CHALLENGE);
		boolean networkFailure = type == ErrorItem.Type.READ_TIMEOUT || type == ErrorItem.Type.CONNECT_TIMEOUT
				|| type == ErrorItem.Type.CONNECTION_RESET || exception != null && exception.isSocketException();
		Throwable cause = exception;
		for (int depth = 0; cause != null && depth < 8; depth++, cause = cause.getCause()) {
			if (cause instanceof UnknownHostException) networkFailure = true;
		}
		if (type == ErrorItem.Type.THREAD_NOT_EXISTS && !confirmedChallenge) return null;
		return WatcherSitePolicy.classify(status, confirmedChallenge, networkFailure);
	}

	public static void addListener(Consumer<Boolean> listener) { listeners.add(listener); }
	public static void removeListener(Consumer<Boolean> listener) { listeners.remove(listener); }

	private static void notifyChanged(boolean indicator) {
		ConcurrentUtils.HANDLER.post(() -> {
			for (Consumer<Boolean> listener : listeners) listener.accept(indicator);
		});
	}
}
