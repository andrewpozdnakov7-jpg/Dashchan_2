package com.mishiranu.dashchan.ui.posting;

import android.os.CancellationSignal;
import android.os.Handler;
import android.os.SystemClock;
import com.mishiranu.dashchan.content.ThumbnailDecoder;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/** One aggregate per stationary viewport, collected only during an app diagnostics recording. */
final class AttachmentGalleryThumbnailDiagnostics {
	enum Result { READY_AT_STOP, DISK, PHOTO, VIDEO, FAILED }

	enum VideoStage { WORKER_QUEUE, CHECK_CANCELLATION, PROVIDER, MIME_LOOKUP, RETRIEVER_CREATE,
		OPEN_VIDEO, EXTRACT_FRAME, RELEASE_RETRIEVER, IMAGE_FALLBACK, UI_QUEUE }

	static final class VideoRequest {
		private record Timing(VideoStage stage, long started) {}

		private static final AtomicLong NEXT_ID = new AtomicLong();
		private final long capture, id = NEXT_ID.incrementAndGet(), submitted = SystemClock.elapsedRealtime();
		private final CancellationSignal signal;
		private volatile Timing timing = new Timing(VideoStage.WORKER_QUEUE, submitted);
		private boolean failed;

		VideoRequest(long capture, CancellationSignal signal, long readyAt) {
			this.capture = capture;
			this.signal = signal;
			log("event=queued ready_wait_ms=" + (readyAt >= 0 ? submitted - readyAt : -1));
		}

		void stage(VideoStage stage) {
			Timing previous = timing;
			long now = SystemClock.elapsedRealtime();
			timing = new Timing(stage, now);
			log("event=stage stage=" + stage + " prev=" + previous.stage + " prev_ms=" + (now - previous.started));
		}

		void delivered(boolean bitmapReady, boolean applied) {
			long now = SystemClock.elapsedRealtime();
			log("event=finished ui_wait_ms=" + (now - timing.started) + " total_ms=" + (now - submitted)
					+ " bitmap=" + bitmapReady + " applied=" + applied + " canceled=" + signal.isCanceled());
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
