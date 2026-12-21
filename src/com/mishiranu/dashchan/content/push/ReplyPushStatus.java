package com.mishiranu.dashchan.content.push;

/** Snapshot of the client-side server reply-check state, with no installation identifiers. */
public record ReplyPushStatus(long lastSuccess, long nextAttemptAt, boolean cleanupPending,
		int failures, String failureStep, int httpStatus, long failureGeneration, int serverFailures,
		boolean warningOffered, boolean terminal) {
	public static final ReplyPushStatus EMPTY = new ReplyPushStatus(0L, 0L, false,
			0, null, 0, 0L, 0, false, false);

	public boolean isOutage(long generation) {
		return failureGeneration == generation && serverFailures >= 3 && !cleanupPending && !terminal;
	}
}
