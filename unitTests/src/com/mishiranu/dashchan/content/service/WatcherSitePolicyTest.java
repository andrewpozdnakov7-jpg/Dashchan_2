package com.mishiranu.dashchan.content.service;

import static com.mishiranu.dashchan.content.service.WatcherSchedule.MINUTE;
import static com.mishiranu.dashchan.content.service.WatcherSitePolicy.*;
import static org.junit.Assert.*;
import org.junit.Test;

public class WatcherSitePolicyTest {
	private static final long NOW = 1000000000L;

	@Test public void networkBackoffAndSingleEarlyProbeAfterNetworkChange() {
		Pause pause = null;
		long time = NOW;
		for (long minutes : new long[] {1, 5, 15, 30, 60, 60}) {
			pause = failure(pause, Reason.NETWORK, time, 0);
			assertEquals(time + minutes * MINUTE, pause.allowedAt(time, 0));
			time = pause.until;
		}
		long stable = pause.since + 5000;
		assertEquals(stable, pause.allowedAt(pause.since, stable));
		Pause retried = failure(pause, Reason.NETWORK, stable + 100, 0);
		assertEquals(retried.until, retried.allowedAt(stable + 100, stable));
		assertTrue(retried.clearsOnSuccess(time));
	}

	@Test public void challengeSurvivesNetworkChangeAndLaterFailure() {
		Pause paused = failure(null, Reason.CHALLENGE, NOW, 0);
		assertEquals(Long.MAX_VALUE, paused.allowedAt(NOW + MINUTE, NOW + MINUTE + 5000));
		assertSame(paused, failure(paused, Reason.NETWORK, NOW + MINUTE, 0));
		assertTrue(paused.clearsOnSuccess(NOW + MINUTE));
	}

	@Test public void rateLimitIsNeverShortenedByNetworkChangeOrOtherFailure() {
		long until = NOW + 20 * MINUTE;
		Pause pause = failure(null, Reason.RATE_LIMIT, NOW, until);
		assertEquals(until, pause.allowedAt(NOW + 100, NOW + 5000));
		assertSame(pause, failure(pause, Reason.NETWORK, NOW + 100, 0));
		assertFalse(pause.clearsOnSuccess(until - 1));
		assertTrue(pause.clearsOnSuccess(until));
	}

	@Test public void responseClassificationAndRetryBudget() {
		assertEquals(Reason.CHALLENGE, classify(403, true, false));
		assertEquals(Reason.FORBIDDEN, classify(403, false, false));
		assertEquals(Reason.RATE_LIMIT, classify(429, false, false));
		assertEquals(Reason.NETWORK, classify(503, false, false));
		assertEquals(Reason.NETWORK, classify(0, false, true));
		assertNull(classify(404, false, false));
		assertNull(classify(410, false, true));
		assertFalse(mayRetry(1, 0, false, false)); // DNS or connection failure
		assertTrue(mayRetry(1, 0, true, false)); // timeout
		assertTrue(mayRetry(1, 503, false, false));
		assertFalse(mayRetry(2, 503, false, false));
		assertFalse(mayRetry(1, 503, false, true));
		assertFalse(mayRetry(1, 429, false, false));
	}
}
