package com.mishiranu.dashchan.util;

/** TrafficStats samples and decoded HTTP payloads have separate accounting. */
public final class NetworkTrafficDelta {
	private NetworkTrafficDelta() {}

	public record Value(long delta, String status) {}

	public static Value calculate(long start, long end, boolean sameBoot, boolean sameUid, boolean httpObserved) {
		if (!sameBoot) return new Value(-1L, "boot_changed");
		if (!sameUid) return new Value(-1L, "uid_changed");
		if (start < 0L || end < 0L) return new Value(-1L, "unavailable");
		if (end < start) return new Value(-1L, "counter_reset");
		if (end == start && httpObserved) return new Value(-1L, end == 0L ? "zero_with_http_events" : "unchanged_with_http_events");
		return new Value(end - start, end == start ? "no_growth" : "ok");
	}
}
