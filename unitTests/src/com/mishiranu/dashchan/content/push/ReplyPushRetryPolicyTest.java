package com.mishiranu.dashchan.content.push;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class ReplyPushRetryPolicyTest {
	@Test public void enabledDelaysReachOneDay() {
		long[] expected = {60, 300, 900, 3600, 21600, 86400, 86400};
		for (int failure = 0; failure < expected.length; failure++) {
			assertEquals(expected[failure], ReplyPushRetryPolicy.delaySeconds(false, failure, 0));
		}
	}

	@Test public void cleanupDelaysAreIndependent() {
		long[] expected = {900, 3600, 21600, 86400, 86400};
		for (int failure = 0; failure < expected.length; failure++) {
			assertEquals(expected[failure], ReplyPushRetryPolicy.delaySeconds(true, failure, 0));
		}
	}

	@Test public void continuousFailureDoesNotPollEveryMinute() {
		long elapsed = 0;
		int starts = 0;
		for (int failure = 0; elapsed <= 2053; failure++) {
			starts++;
			elapsed += ReplyPushRetryPolicy.delaySeconds(false, failure, 0);
		}
		assertEquals(4, starts);
		assertEquals(1, countStartsForDisabled(285));
	}

	private static int countStartsForDisabled(long seconds) {
		long elapsed = 0;
		int starts = 0;
		for (int failure = 0; elapsed <= seconds; failure++) {
			starts++;
			elapsed += ReplyPushRetryPolicy.delaySeconds(true, failure, 0);
		}
		return starts;
	}

	@Test public void retryAfterAndRemainingTimeNeverShortenTheDeadline() {
		assertEquals(7200L, ReplyPushRetryPolicy.delaySeconds(false, 0, 7200));
		assertEquals(120, ReplyPushRetryPolicy.parseRetryAfter("120", 0L));
		assertEquals(60, ReplyPushRetryPolicy.parseRetryAfter("Thu, 1 Jan 1970 00:01:00 GMT", 0L));
		assertEquals(0, ReplyPushRetryPolicy.parseRetryAfter("bad", 0L));
		assertEquals(Integer.MAX_VALUE, ReplyPushRetryPolicy.parseRetryAfter("9999999999999999999999", 0L));
		assertEquals(30L, ReplyPushRetryPolicy.remainingSeconds(31000L, 1000L, 61000L));
		assertEquals(60L, ReplyPushRetryPolicy.remainingSeconds(0L, 1000L, 61000L));
		assertEquals(0L, ReplyPushRetryPolicy.remainingSeconds(62000L, 1000L, 61000L));
	}

	@Test public void warningRequiresTheCurrentFailureGeneration() {
		ReplyPushStatus failure = new ReplyPushStatus(0, 1000, false, 3, "installation_put", 503, 5, 3, false, false);
		assertTrue(failure.isOutage(5));
		assertFalse(failure.isOutage(4));
		assertFalse(ReplyPushStatus.EMPTY.isOutage(5));
	}
}
