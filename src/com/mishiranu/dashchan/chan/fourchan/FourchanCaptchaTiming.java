package com.mishiranu.dashchan.chan.fourchan;

/**
 * Pure timing arithmetic for the 4chan CAPTCHA challenge:
 * {@code ttl} is the answer deadline and {@code cd} is the delay before the next request.
 */
public final class FourchanCaptchaTiming {
	private FourchanCaptchaTiming() {}

	/** Deadline on the same clock as the {@code now} argument, or 0 when the server sent no ttl. */
	public static long expiresAt(long now, int ttl) {
		return ttl > 0 ? now + Math.max(1, ttl - 2) * 1000L : 0L;
	}

	/** When a new CAPTCHA may be requested, or 0 when the server sent no cd. */
	public static long nextRequestAt(long now, int cd) {
		return cd > 0 ? now + cd * 1000L : 0L;
	}

	/** Delay before reloading: wait out the server cooldown, then leave a one-second margin. */
	public static long reloadDelay(long now, long nextRequestAt) {
		long delay = nextRequestAt > now ? nextRequestAt - now : 0L;
		return Math.max(1000L, delay + 1000L);
	}

	/** Delay for an explicit retry after {@code seconds}. */
	public static long retryDelay(int seconds) {
		return Math.max(1, seconds) * 1000L + 1000L;
	}
}
