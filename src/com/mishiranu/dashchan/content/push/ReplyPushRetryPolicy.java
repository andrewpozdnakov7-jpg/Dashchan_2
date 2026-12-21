package com.mishiranu.dashchan.content.push;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

final class ReplyPushRetryPolicy {
	private static final int[] SYNC_DELAYS_SECONDS = {60, 300, 900, 3600, 21600, 86400};
	private static final int[] DELETE_DELAYS_SECONDS = {900, 3600, 21600, 86400};

	private ReplyPushRetryPolicy() {}

	static long delaySeconds(boolean cleanup, int failures, int retryAfterSeconds) {
		int[] delays = cleanup ? DELETE_DELAYS_SECONDS : SYNC_DELAYS_SECONDS;
		int index = Math.min(Math.max(0, failures), delays.length - 1);
		return Math.max(delays[index], retryAfterSeconds);
	}

	static long remainingSeconds(long now, long scheduledAt, long dueAt) {
		if (dueAt <= 0L) return 0L;
		// A backwards wall-clock change must not extend a retry beyond its original delay.
		long remaining = dueAt - Math.max(now, scheduledAt);
		return remaining > 0L ? (remaining - 1L) / 1000L + 1L : 0L;
	}

	static int parseRetryAfter(String value, long now) {
		if (value == null) return 0;
		try {
			long seconds = Long.parseLong(value.trim());
			return seconds > 0L ? (int) Math.min(Integer.MAX_VALUE, seconds) : 0;
		} catch (NumberFormatException ignored) {
			String trimmed = value.trim();
			if (trimmed.matches("[0-9]+")) return Integer.MAX_VALUE;
			try {
				long deadline = ZonedDateTime.parse(value.trim(), DateTimeFormatter.RFC_1123_DATE_TIME)
						.toInstant().toEpochMilli();
				long remaining = remainingSeconds(now, now, deadline);
				return (int) Math.min(Integer.MAX_VALUE, remaining);
			} catch (DateTimeParseException | ArithmeticException e) {
				return 0;
			}
		}
	}
}
