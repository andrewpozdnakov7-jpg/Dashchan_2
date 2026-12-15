package com.mishiranu.dashchan.chan.fourchan;

import org.junit.Test;
import static org.junit.Assert.*;

public class FourchanCaptchaTimingTest {
	@Test public void expiryKeepsSafetyMarginBeforeTtl() {
		assertEquals(1000L + 118000L, FourchanCaptchaTiming.expiresAt(1000L, 120));
		assertEquals(1000L + 1000L, FourchanCaptchaTiming.expiresAt(1000L, 1));
		assertEquals(0L, FourchanCaptchaTiming.expiresAt(1000L, -1));
		assertEquals(0L, FourchanCaptchaTiming.expiresAt(1000L, 0));
	}

	@Test public void nextRequestUsesCooldown() {
		assertEquals(1000L + 30000L, FourchanCaptchaTiming.nextRequestAt(1000L, 30));
		assertEquals(0L, FourchanCaptchaTiming.nextRequestAt(1000L, 0));
		assertEquals(0L, FourchanCaptchaTiming.nextRequestAt(1000L, -5));
	}

	@Test public void reloadWaitsForCooldownWithMargin() {
		assertEquals(11000L, FourchanCaptchaTiming.reloadDelay(1000L, 11000L));
		assertEquals(1000L, FourchanCaptchaTiming.reloadDelay(5000L, 1000L));
		assertEquals(1000L, FourchanCaptchaTiming.reloadDelay(5000L, 0L));
	}

	@Test public void retryDelayHasAtLeastOneSecondMargin() {
		assertEquals(31000L, FourchanCaptchaTiming.retryDelay(30));
		assertEquals(2000L, FourchanCaptchaTiming.retryDelay(1));
		assertEquals(2000L, FourchanCaptchaTiming.retryDelay(0));
	}
}
