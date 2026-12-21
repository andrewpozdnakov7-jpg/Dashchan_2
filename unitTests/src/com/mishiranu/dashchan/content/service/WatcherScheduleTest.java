package com.mishiranu.dashchan.content.service;

import static com.mishiranu.dashchan.content.service.WatcherSchedule.*;
import static org.junit.Assert.*;
import org.junit.Test;

public class WatcherScheduleTest {
	private static final long NOW = 400 * DAY;

	@Test public void bothSidesOfEveryAgeBoundary() {
		long[] limits = {3 * HOUR, DAY, 7 * DAY, 30 * DAY, 90 * DAY};
		long[] foreground = {MINUTE, 10 * MINUTE, HOUR, 6 * HOUR, DAY, 7 * DAY};
		long[] background = {15 * MINUTE, 15 * MINUTE, HOUR, 6 * HOUR, DAY, 7 * DAY};
		for (int i = 0; i < limits.length; i++) {
			assertEquals(foreground[i], interval(NOW, NOW - limits[i] + 1, 0, true, false, false, 0));
			assertEquals(foreground[i + 1], interval(NOW, NOW - limits[i], 0, true, false, false, 0));
			assertEquals(background[i], interval(NOW, NOW - limits[i] + 1, 0, false, false, false, 0));
			assertEquals(background[i + 1], interval(NOW, NOW - limits[i], 0, false, false, false, 0));
		}
	}

	@Test public void ownParticipationAndExplicitFavorites() {
		long post = NOW - 5 * MINUTE;
		assertEquals(MINUTE, interval(NOW, post, NOW - DAY, true, false, false, 0));
		assertEquals(10 * MINUTE, interval(NOW, post, NOW - DAY - 1, true, false, false, 0));
		assertEquals(MINUTE, interval(NOW, post, NOW - DAY - 1, true, true, false, 0));
		assertEquals(MINUTE, interval(NOW, post, NOW - DAY - 1, true, false, true, 0));
		assertEquals(30000L, interval(NOW, NOW - 100 * DAY, 0, true, true, false, 30000L));
		assertEquals(7 * DAY, interval(NOW, NOW - 100 * DAY, 0, false, true, false, 30000L));
		assertEquals(MINUTE, interval(NOW, 0L, 0L, true, false, false, 0));
	}

	@Test public void confirmedSuccessAndFailedAttemptAreDifferent() {
		State migrated = new State(NOW - 100 * DAY, 0, 0, NOW - 5 * MINUTE);
		assertEquals(0L, migrated.lastSuccess);
		assertTrue(migrated.dueAt(NOW, 7 * DAY, true) > NOW);
		State attempted = migrated.attempt(NOW);
		assertEquals(0L, attempted.lastSuccess);
		assertEquals(NOW + MINUTE, attempted.dueAt(NOW, 7 * DAY, true));
		State success = attempted.success(NOW + 100, NOW - 5 * MINUTE);
		assertEquals(NOW + 100, success.lastSuccess);
		assertEquals(NOW + 100 + MINUTE, success.dueAt(NOW + 100, MINUTE, true));
	}

	@Test public void recentlyCheckedTargetsDoNotBecomeDueAtRestart() {
		for (int i = 0; i < 80; i++) {
			State state = new State(NOW - HOUR, NOW - 1000, NOW - 500, NOW - DAY);
			assertTrue(state.dueAt(NOW, MINUTE, true) > NOW);
		}
	}
}
