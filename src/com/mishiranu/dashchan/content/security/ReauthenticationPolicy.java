package com.mishiranu.dashchan.content.security;

/** Reauthentication intervals measured with a monotonic clock. */
public final class ReauthenticationPolicy {
	public static final String KEY = "reauthentication_minutes";
	private static final int[] MINUTES = {0, 3, 5, 10, 30, 60, 120, 300};
	private ReauthenticationPolicy() {}
	public static int[] choices() { return MINUTES.clone(); }
	public static int normalize(int minutes) {
		for (int choice : MINUTES) if (choice == minutes) return minutes;
		return 0;
	}
	public static int indexOf(int minutes) {
		for (int i = 0; i < MINUTES.length; i++) if (MINUTES[i] == minutes) return i;
		return 0;
	}
	static final class Grant {
		private final long authenticatedAt, duration;
		Grant(long authenticatedAt, int minutes) {
			this.authenticatedAt = authenticatedAt;
			duration = normalize(minutes) * 60_000L;
		}
		boolean valid(long now) {
			return duration > 0 && authenticatedAt >= 0 && now >= authenticatedAt && now - authenticatedAt < duration;
		}
	}

	static boolean canRestore(long authenticatedAt, int minutes, int savedBoot, int currentBoot, long now) {
		return savedBoot >= 0 && currentBoot == savedBoot && new Grant(authenticatedAt, minutes).valid(now);
	}

	/** Recover the last activity timestamp from a live Vault lease without extending the lease. */
	static long vaultBackgroundReceiptTime(long previousAt, int minutes, long backgroundAt, long deadline) {
		long duration = normalize(minutes) * 60_000L;
		if (previousAt < 0 || duration == 0 || deadline < duration || deadline <= backgroundAt
				|| deadline == Long.MAX_VALUE) return -1L;
		long lastActivity = deadline - duration;
		return lastActivity >= previousAt && lastActivity <= backgroundAt ? lastActivity : -1L;
	}

	/** Only for a verified receipt AND an authoritative transition out of an unlocked session. */
	static boolean canStartBackgroundInterval(long previousAt, int minutes, int savedBoot, int currentBoot, long now) {
		return normalize(minutes) > 0 && savedBoot >= 0 && currentBoot == savedBoot
				&& previousAt >= 0 && now >= previousAt;
	}
}
