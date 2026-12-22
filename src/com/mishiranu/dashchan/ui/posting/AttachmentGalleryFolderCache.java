package com.mishiranu.dashchan.ui.posting;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.SystemClock;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.DataRetention;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.Priority;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.PriorityStats;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.VideoFile;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnails.Source;
import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

/** Warms only the open album, one file at a time, whenever the visible grid can spare the work. */
final class AttachmentGalleryFolderCache {
	private enum Outcome { CACHED, SAVED, UNAVAILABLE, WRITE_FAILED }

	private final Context context;
	private final Handler main;
	private final Consumer<Source> onSaved;
	private final Runnable next = this::startNext;
	private List<AttachmentGalleryMedia.Item> items = List.of();
	private int size, position, cached, saved, failed;
	private long generation, capture, queueMs, decodeMs, writeMs;
	private CancellationSignal inFlight;
	private boolean allowed;
	private boolean albumStarted;

	AttachmentGalleryFolderCache(Context context, Handler main, Consumer<Source> onSaved) {
		this.context = context;
		this.main = main;
		this.onSaved = onSaved;
	}

	void update(List<AttachmentGalleryMedia.Item> items, int size) {
		if (this.items == items && this.size == size) return;
		stop("album_changed");
		this.items = items;
		this.size = size;
		position = cached = saved = failed = 0;
		queueMs = decodeMs = writeMs = 0;
		albumStarted = false;
	}

	void setAllowed(boolean allowed, String reason) {
		if (this.allowed == allowed) return;
		this.allowed = allowed;
		if (allowed) {
			if (albumStarted && position < items.size()) summary("resume");
			schedule();
		} else {
			main.removeCallbacks(next);
			if (inFlight != null) inFlight.cancel();
			if (albumStarted && position < items.size()) summary(reason);
		}
	}

	void stop(String reason) {
		setAllowed(false, reason);
		generation++;
	}

	private void schedule() {
		if (allowed && DataRetention.get(DataRetention.Category.ATTACHMENT_THUMBNAILS).usesDisk()
				&& inFlight == null && position < items.size() && !main.hasCallbacks(next)) {
			main.postDelayed(next, 12);
		}
	}

	private void startNext() {
		if (!allowed || !DataRetention.get(DataRetention.Category.ATTACHMENT_THUMBNAILS).usesDisk()
				|| inFlight != null || position >= items.size()) return;
		long currentCapture = PostingFormDiagnostics.isRecording() ? PostingFormDiagnostics.captureId() : 0;
		if (!albumStarted || capture != currentCapture) {
			albumStarted = true;
			capture = currentCapture;
			summary("start");
		}
		CancellationSignal signal = new CancellationSignal();
		inFlight = signal;
		long run = generation;
		AttachmentGalleryMedia.Item item = items.get(position);
		int albumPosition = position + 1;
		Source source = Source.media(item, size);
		long queued = SystemClock.elapsedRealtime();
		long cacheGeneration = CacheManager.getInstance().getAttachmentThumbnailCacheGeneration();
		AttachmentGalleryThumbnailCache.BACKGROUND.execute(() -> {
			long started = SystemClock.elapsedRealtime();
			Outcome outcome = Outcome.UNAVAILABLE;
			long decode = 0, write = 0;
			Bitmap bitmap = null;
			long[] savedAt = {System.currentTimeMillis()};
			try {
				signal.throwIfCanceled();
				String key = source.diskKey();
				CacheManager cache = CacheManager.getInstance();
				if (key != null && !cache.canStoreThumbnailExternal(key)) {
					return;
				} else if (key != null && cache.hasAttachmentThumbnail(key)) {
					outcome = Outcome.CACHED;
				} else if (key != null) {
					long decodeStart = SystemClock.elapsedRealtime();
					bitmap = AttachmentGalleryThumbnails.readSourceThumbnail(context, source, signal, null, time -> savedAt[0] = time);
					decode = SystemClock.elapsedRealtime() - decodeStart;
					signal.throwIfCanceled();
					if (bitmap != null) {
						long writeStart = SystemClock.elapsedRealtime();
						outcome = cache.storeThumbnailExternal(key, bitmap, cacheGeneration, savedAt[0])
								? Outcome.SAVED : Outcome.WRITE_FAILED;
						write = SystemClock.elapsedRealtime() - writeStart;
					}
				}
			} catch (IOException | RuntimeException | OutOfMemoryError ignored) {
				// Skip unreadable originals and leave completed PNGs available.
			} finally {
				if (bitmap != null) bitmap.recycle();
				Outcome result = outcome;
				long decodeElapsed = decode, writeElapsed = write;
				main.post(() -> complete(run, signal, result, item, source, albumPosition, started - queued,
						decodeElapsed, writeElapsed, currentCapture));
			}
		});
	}

	private void complete(long run, CancellationSignal signal, Outcome outcome, AttachmentGalleryMedia.Item item,
			Source source, int albumPosition, long queue, long decode, long write, long jobCapture) {
		if (inFlight != signal) return;
		inFlight = null;
		if (generation == run && (!signal.isCanceled() || outcome == Outcome.SAVED || outcome == Outcome.CACHED)) {
			position++;
			queueMs += queue;
			decodeMs += decode;
			writeMs += write;
			switch (outcome) {
				case CACHED -> {
					cached++;
					PostingFormDiagnostics.recordGalleryPriority(jobCapture, Priority.LOW, PriorityStats.Source.DISK, 0);
				}
				case SAVED -> {
					saved++;
					PostingFormDiagnostics.recordGalleryPriority(jobCapture, Priority.LOW, PriorityStats.Source.ORIGINAL, decode);
					PostingFormDiagnostics.recordGalleryPriority(jobCapture, Priority.LOW, PriorityStats.Source.WRITE, write);
				}
				case UNAVAILABLE, WRITE_FAILED -> {
					failed++;
					PostingFormDiagnostics.recordGalleryPriority(jobCapture, Priority.LOW, outcome == Outcome.UNAVAILABLE
							? PriorityStats.Source.UNAVAILABLE : PriorityStats.Source.WRITE_FAILED, decode + write);
				}
			}
			if (jobCapture != 0 && (decode >= 100 || write >= 100 || outcome == Outcome.UNAVAILABLE
					|| outcome == Outcome.WRITE_FAILED)) {
				PostingFormDiagnostics.recordAttachmentGallery(jobCapture, "thumbnail_priority priority=low event=file"
						+ " stage=" + outcome + " queue_ms=" + queue + " decode_ms=" + decode + " write_ms=" + write
						+ AttachmentGalleryThumbnailDiagnostics.fileDetails(new VideoFile(item.name(), albumPosition)));
			}
			if (position == items.size()) summary("complete");
			else if (position % 32 == 0) summary("progress");
			if (outcome == Outcome.SAVED) onSaved.accept(source);
		} else {
			PostingFormDiagnostics.recordGalleryPriority(jobCapture, Priority.LOW, PriorityStats.Source.CANCELED, decode + write);
		}
		schedule();
	}

	private void summary(String event) {
		if (capture == 0) return;
		CacheManager cache = CacheManager.getInstance();
		PostingFormDiagnostics.recordAttachmentGallery(capture, "thumbnail_priority priority=low event=" + event
				+ " total=" + items.size() + " already_cached=" + cached + " png_written=" + saved
				+ " failed=" + failed + " remaining=" + (items.size() - position) + " queue_total_ms=" + queueMs
				+ " decode_total_ms=" + decodeMs + " write_total_ms=" + writeMs
				+ cache.getAttachmentThumbnailDiskStats());
	}
}
