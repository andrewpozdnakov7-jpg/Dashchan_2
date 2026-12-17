package com.mishiranu.dashchan.ui.posting;

import android.os.Looper;
import android.os.SystemClock;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnails.Source;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/** Measures visible media tiles from their first committed frame to their first frame with a bitmap. */
final class AttachmentGalleryThumbnailPresentation {
	record Tile(Source source, int position, boolean ready) {}
	private record Exposure(Source source, int position, long firstFrame, boolean shown) {
		long visibleMillis(long end) {
			return TimeUnit.NANOSECONDS.toMillis(Math.max(0, end - firstFrame));
		}
	}

	private final long capture;
	private final int segment;
	private final String album, folder;
	private Map<ImageView, Tile> scheduled = Map.of();
	private Map<ImageView, Exposure> visible = Map.of();
	private ViewTreeObserver observer;
	private Runnable pending;
	private long sequence, committed;
	private boolean closed;

	AttachmentGalleryThumbnailPresentation(long capture, String album, String folder, int total) {
		this.capture = capture;
		this.album = album;
		this.folder = folder;
		segment = PostingFormDiagnostics.startGalleryPresentation(capture, total);
	}

	boolean matches(long capture, String album, String folder) {
		return this.capture == capture && Objects.equals(this.album, album) && Objects.equals(this.folder, folder);
	}

	void onPreDraw(ViewTreeObserver observer, Map<ImageView, Tile> next) {
		if (!observer.isAlive() || scheduled.equals(next)) return;
		if (pending != null && this.observer.isAlive()) this.observer.unregisterFrameCommitCallback(pending);
		this.observer = observer;
		scheduled = next;
		long frame = ++sequence;
		pending = () -> {
			long now = SystemClock.elapsedRealtimeNanos();
			if (Looper.myLooper() == Looper.getMainLooper()) commit(frame, now, next);
			else ConcurrentUtils.HANDLER.post(() -> commit(frame, now, next));
		};
		observer.registerFrameCommitCallback(pending);
	}

	private void commit(long frame, long now, Map<ImageView, Tile> tiles) {
		if (closed || frame <= committed) return;
		committed = frame;
		if (frame == sequence) pending = null;

		for (var entry : visible.entrySet()) {
			Exposure exposure = entry.getValue();
			Tile tile = tiles.get(entry.getKey());
			if (!exposure.shown && (tile == null || !exposure.source.equals(tile.source))) {
				left(exposure, now, false);
			}
		}
		Map<ImageView, Exposure> next = new LinkedHashMap<>();
		for (var entry : tiles.entrySet()) {
			Tile tile = entry.getValue();
			Exposure exposure = visible.get(entry.getKey());
			if (exposure == null || !exposure.source.equals(tile.source)) {
				exposure = new Exposure(tile.source, tile.position, now, false);
				record(tile.source, Stats.Event.ENTERED, 0);
			}
			if (!exposure.shown && tile.ready) {
				long millis = exposure.visibleMillis(now);
				record(tile.source, exposure.firstFrame == now ? Stats.Event.READY_AT_ENTRY : Stats.Event.SHOWN, millis);
				exposure = new Exposure(tile.source, exposure.position, exposure.firstFrame, true);
			}
			next.put(entry.getKey(), exposure);
		}
		visible = next;
	}

	void close() {
		closed = true;
		if (pending != null && observer.isAlive()) observer.unregisterFrameCommitCallback(pending);
		long now = SystemClock.elapsedRealtimeNanos();
		for (Exposure exposure : visible.values()) {
			if (!exposure.shown) left(exposure, now, true);
		}
		pending = null;
		scheduled = Map.of();
		visible = Map.of();
	}

	private void record(Source source, Stats.Event event, long millis) {
		PostingFormDiagnostics.recordGalleryPresentation(capture, segment, source.video(), event, millis);
	}

	private void left(Exposure exposure, long now, boolean segmentEnded) {
		PostingFormDiagnostics.recordGalleryPresentationExit(capture, segment, exposure.source.video(),
				exposure.position, exposure.visibleMillis(now), segmentEnded);
	}

	static final class Stats {
		enum Event { ENTERED, READY_AT_ENTRY, SHOWN, LEFT_VIEWPORT, LEFT_SEGMENT }

		private final TreeMap<Long, Long> waits = new TreeMap<>();
		private final TreeMap<Long, Long> viewportExits = new TreeMap<>();
		private long entered, readyAtEntry, shown, leftViewport, leftSegment, totalMs, totalExitMs;

		void record(Event event, long millis) {
			switch (event) {
				case ENTERED -> entered++;
				case LEFT_VIEWPORT -> {
					viewportExits.merge(millis, 1L, Long::sum);
					totalExitMs += millis;
					leftViewport++;
				}
				case LEFT_SEGMENT -> leftSegment++;
				case READY_AT_ENTRY, SHOWN -> {
					if (event == Event.READY_AT_ENTRY) readyAtEntry++;
					waits.merge(millis, 1L, Long::sum);
					totalMs += millis;
					shown++;
				}
			}
		}

		String summary() {
			long left = leftViewport + leftSegment;
			String label = " entered=" + entered + " shown=" + shown + " ready_at_entry=" + readyAtEntry
					+ " left_before_preview=" + left + " left_at_segment_end=" + leftSegment
					+ " still_waiting=" + (entered - shown - left);
			if (leftViewport > 0) {
				label += " left_viewport_count=" + leftViewport + " left_viewport_min_ms=" + viewportExits.firstKey()
						+ " left_viewport_mean_ms=" + mean(totalExitMs, leftViewport)
						+ " left_viewport_median_ms=" + median(viewportExits, 0, leftViewport)
						+ " left_viewport_p95_ms=" + rank(viewportExits, (leftViewport * 95 + 99) / 100 - 1)
						+ " left_viewport_max_ms=" + viewportExits.lastKey();
			}
			if (shown == 0) return label;
			return label + " mean_ms=" + mean(totalMs, shown) + " median_ms=" + median(waits, 0, shown)
					+ " p95_ms=" + rank(waits, (shown * 95 + 99) / 100 - 1)
					+ " p99_ms=" + rank(waits, (shown * 99 + 99) / 100 - 1) + " max_ms=" + waits.lastKey()
					+ slowest(1) + slowest(5);
		}

		private String slowest(int percent) {
			long slowestCount = (shown * percent + 99) / 100;
			long remaining = slowestCount, tailSum = 0;
			for (var entry : waits.descendingMap().entrySet()) {
				long count = Math.min(remaining, entry.getValue());
				tailSum += count * entry.getKey();
				remaining -= count;
				if (remaining == 0) break;
			}
			long tailStart = shown - slowestCount;
			String label = " slowest_" + percent + "pct_";
			return label + "count=" + slowestCount + label + "min_ms=" + rank(waits, tailStart)
					+ label + "mean_ms=" + mean(tailSum, slowestCount)
					+ label + "median_ms=" + median(waits, tailStart, slowestCount);
		}

		private static double mean(long sum, long count) {
			return Math.round(sum * 100.0 / count) / 100.0;
		}

		private static double median(TreeMap<Long, Long> samples, long start, long count) {
			long lower = rank(samples, start + (count - 1) / 2);
			long upper = rank(samples, start + count / 2);
			return (lower + (double) upper) / 2;
		}

		private static long rank(TreeMap<Long, Long> samples, long index) {
			for (var entry : samples.entrySet()) {
				index -= entry.getValue();
				if (index < 0) return entry.getKey();
			}
			throw new IllegalArgumentException("Invalid thumbnail timing rank");
		}
	}
}
