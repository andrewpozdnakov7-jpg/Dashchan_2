package com.mishiranu.dashchan.ui.posting;

import android.os.CancellationSignal;
import android.os.Handler;
import android.os.SystemClock;
import com.mishiranu.dashchan.content.ThumbnailDecoder;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnails.ScrollMode;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnails.Stage;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.json.JSONObject;

/** Thumbnail timing collected only during an app diagnostics recording. */
final class AttachmentGalleryThumbnailDiagnostics {
	enum Result { READY_AT_STOP, DISK, PHOTO, VIDEO, FAILED }

	enum VideoStage { WORKER_QUEUE, CHECK_CANCELLATION, PROVIDER, MIME_LOOKUP, RETRIEVER_CREATE,
		OPEN_VIDEO, EXTRACT_FIRST_FRAME, RELEASE_RETRIEVER, OPEN_FFMPEG_SOURCE, EXTRACT_FFMPEG_FIRST_FRAME,
		IMAGE_FALLBACK, UI_QUEUE }

	record VideoFile(String name, int albumPosition) {}

	static String fileDetails(VideoFile file) {
		String name = file.name != null ? file.name : "";
		int lastSeparator = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
		name = name.substring(lastSeparator + 1);
		// Quote names as single-line JSON strings so they can't add diagnostic fields or lines.
		name = name.replace('\u2028', ' ').replace('\u2029', ' ');
		return " album_position=" + file.albumPosition + " file_name=" + JSONObject.quote(name);
	}

	enum Priority {
		HIGH, MEDIUM, LOW
	}

	static void cacheEvent(String details) {
		if (PostingFormDiagnostics.isRecording()) {
			PostingFormDiagnostics.recordAttachmentGallery(PostingFormDiagnostics.captureId(), details);
		}
	}

	static final class PriorityStats {
		enum Source { RAM, DISK, ORIGINAL, DISK_MISS, PREFETCH_USED, AHEAD_USED, CANCELED, UNAVAILABLE, WRITE, WRITE_FAILED }

		private final long[] counts = new long[Source.values().length];
		private final long[] millis = new long[counts.length];

		void record(Source source, long timeMs) {
			counts[source.ordinal()]++;
			millis[source.ordinal()] += timeMs;
		}

		String summary(Priority priority) {
			StringBuilder details = new StringBuilder("thumbnail_priority event=summary priority=").append(priority);
			for (Source source : Source.values()) {
				int index = source.ordinal();
				String name = source.name().toLowerCase(java.util.Locale.ROOT);
				details.append(' ').append(name).append('=').append(counts[index]);
				details.append(' ').append(name).append("_ms=").append(millis[index]);
			}
			return details.toString();
		}
	}

	static final class CacheDeliveryStats {
		private final TreeMap<Long, Long> waits = new TreeMap<>();
		private long count, totalMs, asyncCount, atLeast5Ms, atLeast20Ms;

		void reset() {
			waits.clear();
			count = totalMs = asyncCount = atLeast5Ms = atLeast20Ms = 0;
		}

		void record(long waitMs, boolean async) {
			waits.merge(waitMs, 1L, Long::sum);
			count++;
			totalMs += waitMs;
			if (async) asyncCount++;
			if (waitMs >= MainThreadWait.DISPATCH_LOG_MS) atLeast5Ms++;
			if (waitMs >= MainThreadWait.FIRST_SAMPLE_MS) atLeast20Ms++;
		}

		String summary() {
			String label = "thumbnail_main_summary schema=1 stage=DISK applied=true count=" + count
					+ " async_count=" + asyncCount + " wait_ge_5_ms=" + atLeast5Ms + " wait_ge_20_ms=" + atLeast20Ms;
			if (count == 0) return label;
			long lowerIndex = (count - 1) / 2, upperIndex = count / 2, seen = 0, lower = 0;
			for (var entry : waits.entrySet()) {
				long end = seen + entry.getValue();
				if (seen <= lowerIndex && lowerIndex < end) lower = entry.getKey();
				if (upperIndex < end) {
					double medianMs = (lower + (double) entry.getKey()) / 2;
					double meanMs = Math.round(totalMs * 100.0 / count) / 100.0;
					return label + " wait_mean_ms=" + meanMs + " wait_median_ms=" + medianMs
							+ " wait_max_ms=" + waits.lastKey();
				}
				seen = end;
			}
			return label;
		}
	}

	static final class MainThreadWait {
		private static final long DISPATCH_LOG_MS = 5;
		private static final long FIRST_SAMPLE_MS = 20;
		private static final long SECOND_SAMPLE_MS = 50;
		private static final int MAX_STACK_FRAMES = 8;
		private static final AtomicLong NEXT_ID = new AtomicLong();
		private static final ScheduledThreadPoolExecutor SAMPLER = createSampler();

		private final long capture, id = NEXT_ID.incrementAndGet(), queuedAt = SystemClock.elapsedRealtime();
		private final Thread mainThread;
		private final String work;
		private final VideoFile file;
		private final boolean diskRead, asyncDelivery;
		private volatile boolean dispatched;
		private ScheduledFuture<?> pending;

		MainThreadWait(long capture, Handler main, Stage stage, boolean video, VideoRequest request,
				VideoFile file, long workMs, boolean asyncDelivery, Priority priority) {
			this.capture = capture;
			mainThread = main.getLooper().getThread();
			this.file = request == null ? file : null;
			this.diskRead = stage == Stage.DISK;
			this.asyncDelivery = asyncDelivery;
			work = "thumbnail_main schema=1 apply=" + id + (request != null ? " request=" + request.id : "")
					+ " stage=" + stage + " kind=" + (video ? "video" : "photo") + " work_ms=" + workMs
					+ " delivery=" + (asyncDelivery ? "async" : "sync") + " priority=" + priority
					+ " source=" + (diskRead ? "disk" : "original");
		}

		private static ScheduledThreadPoolExecutor createSampler() {
			var executor = new ScheduledThreadPoolExecutor(1, task -> new Thread(task, "GalleryMainThreadDiagnostics"));
			executor.setRemoveOnCancelPolicy(true);
			executor.setKeepAliveTime(5, TimeUnit.SECONDS);
			executor.allowCoreThreadTimeOut(true);
			return executor;
		}

		void watch() {
			schedule(FIRST_SAMPLE_MS);
		}

		private synchronized void schedule(long sampleAtMs) {
			if (dispatched) return;
			long delay = Math.max(0, sampleAtMs - (SystemClock.elapsedRealtime() - queuedAt));
			pending = SAMPLER.schedule(() -> sample(sampleAtMs), delay, TimeUnit.MILLISECONDS);
		}

		private void sample(long sampleAtMs) {
			if (dispatched || !PostingFormDiagnostics.isRecording(capture)) return;
			long elapsed = SystemClock.elapsedRealtime() - queuedAt;
			StackTraceElement[] frames = mainThread.getStackTrace();
			if (dispatched) return;
			StringBuilder stack = new StringBuilder();
			for (int i = 0; i < Math.min(frames.length, MAX_STACK_FRAMES); i++) {
				if (i > 0) stack.append('|');
				stack.append(frames[i].getClassName()).append('#').append(frames[i].getMethodName());
			}
			log("event=sample target_ms=" + sampleAtMs + " elapsed_ms=" + elapsed
					+ " stack=" + (stack.length() > 0 ? stack : "unavailable"));
			if (sampleAtMs == FIRST_SAMPLE_MS && elapsed < SECOND_SAMPLE_MS) schedule(SECOND_SAMPLE_MS);
		}

		void dispatch(long now, boolean bitmapReady, boolean applied) {
			synchronized (this) {
				dispatched = true;
				if (pending != null) pending.cancel(false);
			}
			long waitMs = now - queuedAt;
			if (diskRead && applied) PostingFormDiagnostics.recordGalleryCacheDelivery(capture, waitMs, asyncDelivery);
			if (waitMs >= DISPATCH_LOG_MS) {
				log("event=dispatch wait_ms=" + waitMs + " bitmap=" + bitmapReady + " applied=" + applied
						+ (file != null && bitmapReady ? fileDetails(file) : ""));
			}
		}

		private void log(String details) {
			PostingFormDiagnostics.recordAttachmentGallery(capture, work + " " + details);
		}
	}

	static final class VideoQueueWait {
		enum Zone { VISIBLE, HOT, AHEAD, NEARBY }
		enum Blocker { HIDDEN, OUTSIDE_PREFETCH, PREFETCH_DURING_SCROLL, VISIBLE_FIRST,
			SCRUBBING, VIDEO_BUSY, PHOTO_BUSY, SCROLL_INTERVAL, NEXT_PUMP }

		private record State(Zone zone, ScrollMode scroll, Blocker blocker, long video, VideoStage stage, long wakeAt) {}
		private record Span(long offset, long duration, State state) {}

		private static final int MAX_SPANS = 16;
		private static final Blocker[] BLOCKERS = Blocker.values();
		final long capture, readyAt = SystemClock.elapsedRealtime();
		private final ArrayDeque<Span> spans = new ArrayDeque<>();
		private final long[] blockerMs = new long[BLOCKERS.length];
		private long stateAt = readyAt, visibleMs, unobservedMs;
		private int droppedSpans;
		private State current;
		private VideoFile file;

		VideoQueueWait(long capture) {
			this.capture = capture;
		}

		void observe(long now, Zone zone, ScrollMode scroll, Blocker blocker, VideoRequest active, long wakeAt,
				VideoFile file) {
			if (file != null) this.file = file;
			long video = active != null ? active.id : 0;
			VideoStage stage = active != null ? active.timing.stage : null;
			if (current != null && current.zone == zone && current.scroll == scroll && current.blocker == blocker
					&& current.video == video && current.stage == stage && current.wakeAt == wakeAt) return;
			closeSpan(now);
			current = new State(zone, scroll, blocker, video, stage, wakeAt);
			stateAt = now;
		}

		private void closeSpan(long now) {
			long duration = now - stateAt;
			if (duration <= 0) return;
			if (current == null) {
				unobservedMs += duration;
				return;
			}
			blockerMs[current.blocker.ordinal()] += duration;
			if (current.zone == Zone.VISIBLE && current.blocker != Blocker.HIDDEN) visibleMs += duration;
			if (spans.size() == MAX_SPANS) {
				spans.removeFirst();
				droppedSpans++;
			}
			spans.addLast(new Span(stateAt - readyAt, duration, current));
		}

		void finish(String outcome, VideoRequest request) {
			if (!PostingFormDiagnostics.isRecording(capture)) return;
			long now = request != null ? request.submitted : SystemClock.elapsedRealtime();
			closeSpan(now);
			long waitMs = now - readyAt;
			if (visibleMs < 100 && waitMs < 1000) return;
			StringBuilder details = new StringBuilder("thumbnail_video_queue schema=1 outcome=").append(outcome);
			if (request != null) details.append(" request=").append(request.id);
			details.append(" wait_ms=").append(waitMs).append(" visible_ms=").append(visibleMs)
					.append(" unobserved_ms=").append(unobservedMs).append(" dropped_spans=").append(droppedSpans);
			VideoFile reportedFile = request != null && request.file != null ? request.file : file;
			if (reportedFile != null) details.append(fileDetails(reportedFile));
			details.append(" by_blocker_ms=");
			for (Blocker blocker : BLOCKERS) {
				long duration = blockerMs[blocker.ordinal()];
				if (duration > 0) details.append('[').append(blocker).append(':').append(duration).append(']');
			}
			details.append(" timeline=");
			for (Span span : spans) {
				State state = span.state;
				details.append('[').append(span.offset).append('+').append(span.duration).append("ms:")
						.append(state.zone).append('/').append(state.scroll).append('/').append(state.blocker);
				if (state.video != 0) details.append(":request=").append(state.video).append('@').append(state.stage);
				if (state.wakeAt > 0) details.append(":wake_uptime_ms=").append(state.wakeAt);
				details.append(']');
			}
			PostingFormDiagnostics.recordAttachmentGallery(capture, details.toString());
		}
	}

	static final class VideoRequest {
		private record Timing(VideoStage stage, long started) {}

		private static final AtomicLong NEXT_ID = new AtomicLong();
		private static final long FILE_DIAGNOSTICS_DELAY_MS = 1000;
		private final long capture, id = NEXT_ID.incrementAndGet(), submitted = SystemClock.elapsedRealtime();
		private final CancellationSignal signal;
		private final Handler main;
		private final VideoFile file;
		private final Runnable slowFile = () -> identifyFile("slow");
		private volatile Timing timing = new Timing(VideoStage.WORKER_QUEUE, submitted);
		private boolean failed;
		private boolean fileIdentified;

		VideoRequest(long capture, CancellationSignal signal, long readyAt, Handler main, VideoFile file,
				ScrollMode scrollMode) {
			this.capture = capture;
			this.signal = signal;
			this.main = main;
			this.file = file;
			log("event=queued ready_wait_ms=" + (readyAt >= 0 ? submitted - readyAt : -1)
					+ " during_drag=" + (scrollMode == ScrollMode.DRAGGING) + " scroll_mode=" + scrollMode);
			if (file != null) main.postDelayed(slowFile, FILE_DIAGNOSTICS_DELAY_MS);
		}

		void stage(VideoStage stage) {
			Timing previous = timing;
			long now = SystemClock.elapsedRealtime();
			timing = new Timing(stage, now);
			log("event=stage stage=" + stage + " prev=" + previous.stage + " prev_ms=" + (now - previous.started));
		}

		void delivered(long now, boolean bitmapReady, boolean applied) {
			long uiWaitMs = now - timing.started;
			if (file != null) {
				main.removeCallbacks(slowFile);
				if (now - submitted >= FILE_DIAGNOSTICS_DELAY_MS) identifyFile("slow");
				else if (!bitmapReady && !signal.isCanceled()) identifyFile("failed");
				else if (applied && uiWaitMs >= MainThreadWait.FIRST_SAMPLE_MS) identifyFile("main_wait");
			}
			log("event=finished ui_wait_ms=" + uiWaitMs + " total_ms=" + (now - submitted)
					+ " bitmap=" + bitmapReady + " applied=" + applied + " canceled=" + signal.isCanceled());
		}

		private void identifyFile(String reason) {
			if (fileIdentified) return;
			fileIdentified = true;
			Timing current = timing;
			log("event=file reason=" + reason + " stage=" + current.stage + fileDetails(file));
		}

		void recordFailure(String reason) {
			Timing current = timing;
			long stageMs = SystemClock.elapsedRealtime() - current.started;
			log("event=error stage=" + current.stage + " stage_ms=" + stageMs + " reason=" + reason);
		}

		void recordFailure(Throwable error) {
			if (failed) return;
			failed = true;
			recordFailure(signal.isCanceled() ? "canceled" : error instanceof IOException ? "io"
					: error instanceof OutOfMemoryError ? "out_of_memory" : "runtime");
		}

		String activeStatus() {
			Timing current = timing;
			return " active_video=" + id + " video_stage=" + current.stage + " video_stage_ms="
					+ (SystemClock.elapsedRealtime() - current.started) + " video_canceled=" + signal.isCanceled();
		}

		private void log(String details) {
			PostingFormDiagnostics.recordAttachmentGallery(capture, "video_thumbnail schema=1 request=" + id + " " + details);
		}
	}

	private final Handler main;
	private final long capture, started = SystemClock.elapsedRealtime();
	private final List<AttachmentGalleryThumbnails.Source> visible;
	private final Supplier<String> videoStatus;
	private final Set<AttachmentGalleryThumbnails.Source> remaining = new HashSet<>();
	private final Runnable timeout = () -> finish("timeout");
	private final int requests, memoryLimitBytes;
	private int readyAtStop, disk, photos, videos, failed, diskMisses;
	private int diskReadsPeak, diskReadsProfiled;
	private int queuedWrites, written, failedWrites, droppedWrites;
	private long first = -1, last = -1, diskMs, photoMs, videoMs, writeQueueMs, writeMs;
	private long diskHitBytes, diskLookupNanos, diskBoundsNanos, diskDecodeNanos, diskResizeNanos, diskTouchNanos;
	private boolean finished;

	AttachmentGalleryThumbnailDiagnostics(Handler main, long capture, List<AttachmentGalleryThumbnails.Target> visible,
			int memoryLimitBytes, Supplier<String> videoStatus) {
		this.main = main;
		this.capture = capture;
		this.memoryLimitBytes = memoryLimitBytes;
		this.videoStatus = videoStatus;
		this.visible = new ArrayList<>(visible.size());
		for (var target : visible) {
			this.visible.add(target.source());
			remaining.add(target.source());
		}
		requests = remaining.size();
		main.postDelayed(timeout, 3000);
	}

	boolean matches(long capture, List<AttachmentGalleryThumbnails.Target> visible) {
		if (this.capture != capture || this.visible.size() != visible.size()) return false;
		for (int i = 0; i < visible.size(); i++) {
			if (!this.visible.get(i).equals(visible.get(i).source())) return false;
		}
		return true;
	}

	boolean isPending(AttachmentGalleryThumbnails.Source source) {
		return !finished && remaining.contains(source);
	}

	void recordDisk(boolean hit, long millis, ThumbnailDecoder.ReadTiming timing) {
		diskMs += millis;
		if (!hit) diskMisses++;
		if (timing != null) {
			diskReadsProfiled++;
			if (hit) diskHitBytes += timing.fileBytes();
			diskLookupNanos += timing.lookupNanos();
			diskBoundsNanos += timing.boundsNanos();
			diskDecodeNanos += timing.decodeNanos();
			diskResizeNanos += timing.resizeNanos();
			diskTouchNanos += timing.touchNanos();
		}
	}

	void observeDiskReads(int active) {
		diskReadsPeak = Math.max(diskReadsPeak, active);
	}

	void recordDecode(boolean video, long millis) {
		if (video) videoMs += millis;
		else photoMs += millis;
	}

	void resolved(AttachmentGalleryThumbnails.Source source, Result result) {
		if (!isPending(source)) return;
		remaining.remove(source);
		switch (result) {
			case READY_AT_STOP -> readyAtStop++;
			case DISK -> disk++;
			case PHOTO -> photos++;
			case VIDEO -> videos++;
			case FAILED -> failed++;
		}
		if (result != Result.FAILED) {
			long elapsed = result == Result.READY_AT_STOP ? 0 : SystemClock.elapsedRealtime() - started;
			if (first < 0 || elapsed < first) first = elapsed;
			last = Math.max(last, elapsed);
		}
	}

	void writeQueued() {
		queuedWrites++;
	}

	void writeDropped() {
		queuedWrites--;
		droppedWrites++;
	}

	void writeCompleted(boolean success, long queueMs, long workMs) {
		if (finished) return;
		queuedWrites--;
		if (success) written++;
		else failedWrites++;
		writeQueueMs += queueMs;
		writeMs += workMs;
		finishIfReady();
	}

	void finishIfReady() {
		if (remaining.isEmpty() && queuedWrites == 0) finish("complete");
	}

	void finish(String reason) {
		if (finished) return;
		finished = true;
		main.removeCallbacks(timeout);
		int pendingVideos = 0;
		for (var source : remaining) if (source.video()) pendingVideos++;
		PostingFormDiagnostics.recordAttachmentGallery(capture, "thumbnail_viewport schema=4 end=" + reason
				+ " cache_format=png"
				+ " tiles=" + visible.size() + " requests=" + requests + " pending=" + remaining.size()
				+ " pending_videos=" + pendingVideos + videoStatus.get()
				+ " ram_limit_bytes=" + memoryLimitBytes
				+ " ready_at_stop=" + readyAtStop + " disk_hits=" + disk + " disk_misses=" + diskMisses
				+ " photo_decodes=" + photos + " video_decodes=" + videos + " failed=" + failed
				+ " first_delivered_ms=" + first + " last_delivered_ms=" + last
				+ " disk_read_total_ms=" + diskMs + " disk_reads_peak=" + diskReadsPeak
				+ " disk_reads_profiled=" + diskReadsProfiled
				+ " disk_hit_bytes=" + diskHitBytes
				+ " disk_lookup_total_ms=" + TimeUnit.NANOSECONDS.toMillis(diskLookupNanos)
				+ " disk_bounds_total_ms=" + TimeUnit.NANOSECONDS.toMillis(diskBoundsNanos)
				+ " disk_decode_total_ms=" + TimeUnit.NANOSECONDS.toMillis(diskDecodeNanos)
				+ " disk_resize_total_ms=" + TimeUnit.NANOSECONDS.toMillis(diskResizeNanos)
				+ " disk_touch_total_ms=" + TimeUnit.NANOSECONDS.toMillis(diskTouchNanos)
				+ " photo_decode_total_ms=" + photoMs + " video_decode_total_ms=" + videoMs
				+ " writes=" + written + " write_failed=" + failedWrites + " write_dropped=" + droppedWrites
				+ " write_pending=" + queuedWrites + " write_queue_total_ms=" + writeQueueMs + " write_total_ms=" + writeMs);
		remaining.clear();
	}
}
