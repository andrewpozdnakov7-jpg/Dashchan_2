package com.mishiranu.dashchan.util;

import static org.junit.Assert.*;
import org.junit.Test;

public class NetworkTrafficDeltaTest {
	@Test public void successfulGrowthAndIdle() {
		assertEquals(42L, NetworkTrafficDelta.calculate(100, 142, true, true, true).delta());
		assertEquals(0L, NetworkTrafficDelta.calculate(100, 100, true, true, false).delta());
		assertEquals("no_growth", NetworkTrafficDelta.calculate(0, 0, true, true, false).status());
	}
	@Test public void unsupportedResetAndWrongBootOrUid() {
		assertEquals("unavailable", NetworkTrafficDelta.calculate(-1, 200, true, true, true).status());
		assertEquals("counter_reset", NetworkTrafficDelta.calculate(200, 1, true, true, true).status());
		assertEquals("boot_changed", NetworkTrafficDelta.calculate(100, 200, false, true, true).status());
		assertEquals("uid_changed", NetworkTrafficDelta.calculate(100, 200, true, false, true).status());
	}
	@Test public void observedHttpWithZeroOrUnchangedCountersIsNotAValidTrafficDelta() {
		assertEquals(-1L, NetworkTrafficDelta.calculate(0, 0, true, true, true).delta());
		assertEquals("zero_with_http_events", NetworkTrafficDelta.calculate(0, 0, true, true, true).status());
		assertEquals("unchanged_with_http_events", NetworkTrafficDelta.calculate(100, 100, true, true, true).status());
	}
}
