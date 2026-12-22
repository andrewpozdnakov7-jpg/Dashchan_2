package com.mishiranu.dashchan.content.service;

/** Persistent pause decisions. Times are wall-clock milliseconds. */
public final class WatcherSitePolicy {
	public enum Reason {NETWORK, CHALLENGE, RATE_LIMIT, FORBIDDEN}

	private WatcherSitePolicy() {}

	public static final class Pause {
		public final Reason reason;
		public final long since, until;
		public final int failures;

		public Pause(Reason reason, long since, long until, int failures) {
			this.reason = reason;
			this.since = since;
			this.until = until;
			this.failures = failures;
		}

		public long allowedAt(long now, long networkStableAt) {
			if (reason == Reason.CHALLENGE) return Long.MAX_VALUE;
			if (reason == Reason.NETWORK && networkStableAt > since) return networkStableAt;
			return until;
		}

		public boolean clearsOnSuccess(long now) {
			return reason != Reason.RATE_LIMIT || now >= until;
		}
	}

	public static Reason classify(int status, boolean challenge, boolean networkFailure) {
		if (challenge) return Reason.CHALLENGE;
		if (status == 403) return Reason.FORBIDDEN;
		if (status == 429) return Reason.RATE_LIMIT;
		if (status >= 500 && status <= 504) return Reason.NETWORK;
		if (status == 404 || status == 410) return null;
		return networkFailure ? Reason.NETWORK : null;
	}

	public static boolean mayRetry(int failedAttempt, int status, boolean timeout, boolean challenge) {
		return failedAttempt < 2 && !challenge && (status >= 500 && status <= 504 || timeout && status < 400);
	}

	public static Pause failure(Pause previous, Reason reason, long now, long retryAfter) {
		if (previous != null && previous.reason == Reason.CHALLENGE && reason != Reason.CHALLENGE) return previous;
		if (previous != null && previous.reason == Reason.RATE_LIMIT && previous.until > now
				&& reason != Reason.CHALLENGE && reason != Reason.RATE_LIMIT) return previous;
		int failures = previous != null && previous.reason == reason ? Math.min(5, previous.failures + 1) : 1;
		if (reason == Reason.CHALLENGE) return new Pause(reason, now, Long.MAX_VALUE, failures);
		long delay = switch (failures) {
			case 1 -> WatcherSchedule.MINUTE;
			case 2 -> 5 * WatcherSchedule.MINUTE;
			case 3 -> 15 * WatcherSchedule.MINUTE;
			case 4 -> 30 * WatcherSchedule.MINUTE;
			default -> 60 * WatcherSchedule.MINUTE;
		};
		long until = now + delay;
		if (reason == Reason.RATE_LIMIT) {
			until = retryAfter > 0L ? Math.max(now + WatcherSchedule.MINUTE, retryAfter) : now + 5 * WatcherSchedule.MINUTE;
			if (previous != null && previous.reason == Reason.RATE_LIMIT) until = Math.max(until, previous.until);
		}
		return new Pause(reason, now, until, failures);
	}
}
