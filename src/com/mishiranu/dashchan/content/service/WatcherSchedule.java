package com.mishiranu.dashchan.content.service;

import java.util.concurrent.TimeUnit;

/** Time policy shared by the foreground watcher and the scheduled background worker. */
public final class WatcherSchedule {
	public static final long MINUTE = TimeUnit.MINUTES.toMillis(1);
	public static final long HOUR = TimeUnit.HOURS.toMillis(1);
	public static final long DAY = TimeUnit.DAYS.toMillis(1);

	private WatcherSchedule() {}

	public static long interval(long now, long lastPost, long lastOwnPost, boolean foreground,
			boolean favorite, boolean openThread, long explicitFavoriteInterval) {
		long age = lastPost > 0L && lastPost <= now ? now - lastPost : 0L;
		long interval;
		if (age < 3 * HOUR) {
			boolean staleOwnPost = lastOwnPost > 0L && now - lastOwnPost > DAY;
			interval = foreground ? staleOwnPost && !favorite && !openThread ? 10 * MINUTE : MINUTE : 15 * MINUTE;
		} else if (age < DAY) {
			interval = foreground ? 10 * MINUTE : 15 * MINUTE;
		} else if (age < 7 * DAY) {
			interval = HOUR;
		} else if (age < 30 * DAY) {
			interval = 6 * HOUR;
		} else if (age < 90 * DAY) {
			interval = DAY;
		} else {
			interval = 7 * DAY;
		}
		if (foreground && favorite && explicitFavoriteInterval > 0L) {
			interval = explicitFavoriteInterval;
		}
		return interval;
	}

	public static final class State {
		public final long lastPost, lastAttempt, lastSuccess, initialReference;

		public State(long lastPost, long lastAttempt, long lastSuccess, long initialReference) {
			this.lastPost = lastPost;
			this.lastAttempt = lastAttempt;
			this.lastSuccess = lastSuccess;
			this.initialReference = initialReference;
		}

		public State attempt(long now) {
			return new State(lastPost, now, lastSuccess, initialReference);
		}

		public State success(long now, long lastPost) {
			return new State(lastPost, lastAttempt, now, initialReference);
		}

		public long dueAt(long now, long interval, boolean foreground) {
			long reference = lastSuccess > 0L ? lastSuccess : initialReference;
			// Wall-clock correction must not leave a thread waiting indefinitely.
			if (reference > now) reference = now - interval;
			long due = reference + interval;
			if (lastAttempt > lastSuccess && lastAttempt >= initialReference && lastAttempt > 0L) {
				// A failed/cancelled attempt never becomes a success. Retry no sooner than
				// the short failure interval, even if the ordinary schedule is already overdue.
				long retry = lastAttempt > now ? now : lastAttempt + (foreground ? MINUTE : 15 * MINUTE);
				due = retry;
			}
			return due;
		}
	}
}
