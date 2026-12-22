package com.mishiranu.dashchan.content;

import com.mishiranu.dashchan.util.ConcurrentUtils;

/** One non-wakeup deadline per store. The callback must dispatch actual I/O to its worker. */
public final class RetentionExpiry {
	private long deadline = Long.MAX_VALUE;
	private final Runnable callback;

	public RetentionExpiry(Runnable expireAsync) {
		callback = () -> {
			synchronized (this) { deadline = Long.MAX_VALUE; }
			expireAsync.run();
		};
	}

	public synchronized void schedule(long time) {
		if (time >= deadline) return;
		deadline = time;
		ConcurrentUtils.HANDLER.removeCallbacks(callback);
		ConcurrentUtils.HANDLER.postDelayed(callback, Math.max(0L, time - System.currentTimeMillis()));
	}

	public synchronized void cancel() {
		deadline = Long.MAX_VALUE;
		ConcurrentUtils.HANDLER.removeCallbacks(callback);
	}
}
