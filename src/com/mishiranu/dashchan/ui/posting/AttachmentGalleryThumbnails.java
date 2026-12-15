package com.mishiranu.dashchan.ui.posting;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Process;
import android.os.SystemClock;
import android.widget.ImageView;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.ThumbnailDecoder;
import com.mishiranu.dashchan.content.model.FileHolder;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.VideoRequest;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.VideoStage;
import com.mishiranu.dashchan.util.Hasher;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** UI-owned viewport requests. Workers get one job each, so offscreen work cannot build up in their queues. */
final class AttachmentGalleryThumbnails implements AutoCloseable {
	private static final int QUICK_WORKERS = 2;
	private static final ThreadPoolExecutor CACHE_WRITER = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
			new ArrayBlockingQueue<>(12), task -> new Thread(() -> {
				Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
				task.run();
			}, "AttachmentThumbnailCache"));

	record Source(Uri uri, int size, long modified, long revision, long length, boolean video) {
		static Source media(AttachmentGalleryMedia.Item item, int size) {
			return new Source(item.uri(), size, item.modified(), item.revision(), item.sizeBytes(), item.video());
		}

		static Source local(File file, int size) {
			return new Source(Uri.fromFile(file), size, file.lastModified(), 0, file.length(), false);
		}

		boolean hasPersistentIdentity() {
			return ContentResolver.SCHEME_CONTENT.equals(uri.getScheme()) && length >= 0 && (modified > 0 || revision > 0);
		}

		String diskKey() {
			if (!hasPersistentIdentity()) return null;
			String identity = uri + "\n" + modified + "\n" + revision + "\n" + length + "\n" + size + "\n" + video;
			return CacheManager.ATTACHMENT_THUMBNAIL_PREFIX + StringUtils.formatHex(Hasher.getInstanceSha256()
					.calculate(identity.getBytes(StandardCharsets.UTF_8)));
		}
	}
	record Target(ImageView image, Source source) {}

	private enum Stage { DISK, DECODE, DONE }

	private static final class Job {
		final Source source;
		final String diskKey;
		Stage stage;
		Bitmap bitmap;
		CancellationSignal signal;
		long videoReadyAt = -1;

		Job(Source source, Bitmap bitmap) {
			this.source = source;
			this.bitmap = bitmap;
			diskKey = bitmap == null ? source.diskKey() : null;
			stage = bitmap != null ? Stage.DONE : diskKey != null ? Stage.DISK : Stage.DECODE;
			if (stage == Stage.DECODE) markVideoReady();
		}

		void markVideoReady() {
			if (source.video && PostingFormDiagnostics.isRecording()) videoReadyAt = SystemClock.elapsedRealtime();
		}
	}

	private final AttachmentGalleryThumbnailCache memory;
	private final Object memorySession = new Object();
	private final long cacheGeneration;
	private final Context context;
	private final Handler main;
	private final ExecutorService quick = Executors.newFixedThreadPool(QUICK_WORKERS);
	private final ExecutorService videos = Executors.newSingleThreadExecutor();
	private final LinkedHashMap<ImageView, Target> covers = new LinkedHashMap<>();
	private LinkedHashMap<Source, Job> jobs = new LinkedHashMap<>();
	private List<Target> visible = List.of();
	private List<Source> nearby = List.of();
	private int quickJobs, diskReads;
	private boolean photoInFlight, videoInFlight;
	private VideoRequest activeVideoRequest;
	private AttachmentGalleryThumbnailDiagnostics diagnostics;
	private boolean moving, closed;

	AttachmentGalleryThumbnails(Context context, Handler main) {
		this.context = context.getApplicationContext();
		this.main = main;
		cacheGeneration = CacheManager.getInstance().getAttachmentThumbnailCacheGeneration();
		memory = AttachmentGalleryThumbnailCache.get(this.context);
	}

	void bind(ImageView image, Source source) {
		image.setTag(source);
		if (source != null) {
			Job job = jobs.get(source);
			Bitmap bitmap = job != null ? job.bitmap : memory.get(source, memorySession);
			if (bitmap != null) show(image, bitmap);
		}
	}

	void showCover(ImageView image, Source source) {
		if (closed) return;
		bind(image, source);
		covers.put(image, new Target(image, source));
		reconcile();
	}

	void removeCover(ImageView image) {
		image.setTag(null);
		if (covers.remove(image) != null) reconcile();
	}

	void updateGrid(List<Target> visible, List<Source> nearby, boolean moving) {
		this.visible = visible;
		this.nearby = nearby;
		this.moving = moving;
		updateDiagnostics();
		reconcile();
	}

	private void updateDiagnostics() {
		if (!PostingFormDiagnostics.isRecording() || moving || visible.isEmpty()) {
			finishDiagnostics(moving ? "scroll" : "hidden");
			return;
		}
		long capture = PostingFormDiagnostics.captureId();
		if (diagnostics == null || !diagnostics.matches(capture, visible)) {
			finishDiagnostics("viewport_changed");
			diagnostics = new AttachmentGalleryThumbnailDiagnostics(main, capture, visible, memory.maxBytes(),
					this::videoDiagnosticStatus);
			diagnostics.observeDiskReads(diskReads);
		}
	}

	private String videoDiagnosticStatus() {
		return " video_in_flight=" + videoInFlight + (activeVideoRequest != null ? activeVideoRequest.activeStatus() : "");
	}

	private void finishDiagnostics(String reason) {
		if (diagnostics != null) {
			diagnostics.finish(reason);
			diagnostics = null;
		}
	}

	void clearMediaStoreMemory() {
		memory.clearMediaStore();
		cancelJobs();
	}

	private void cancelJobs() {
		for (Job job : jobs.values()) cancel(job);
		jobs.clear();
	}

	private void reconcile() {
		if (closed) return;
		LinkedHashMap<Source, Job> next = new LinkedHashMap<>();
		for (Target target : covers.values()) include(next, target.source);
		for (Target target : visible) include(next, target.source);
		for (Source source : nearby) include(next, source);
		for (Job job : jobs.values()) {
			if (!next.containsKey(job.source)) cancel(job);
		}
		jobs = next;
		for (Target target : covers.values()) show(target);
		for (Target target : visible) {
			show(target);
			Job job = jobs.get(target.source);
			if (diagnostics != null && job.stage == Stage.DONE) {
				diagnostics.resolved(job.source, job.bitmap != null
						? AttachmentGalleryThumbnailDiagnostics.Result.READY_AT_STOP
						: AttachmentGalleryThumbnailDiagnostics.Result.FAILED);
			}
		}
		if (diagnostics != null) diagnostics.finishIfReady();
		pump();
	}

	private void include(LinkedHashMap<Source, Job> next, Source source) {
		if (next.containsKey(source)) return;
		Job current = jobs.get(source);
		next.put(source, current != null ? current : new Job(source, memory.get(source, memorySession)));
	}

	private void pump() {
		if (closed) return;
		ArrayList<Job> foreground = new ArrayList<>();
		for (Job job : jobs.values()) {
			if (job.stage != Stage.DONE && isForeground(job.source)) foreground.add(job);
		}
		Iterable<Job> eligible = foreground.isEmpty() ? jobs.values() : foreground;
		while (quickJobs < QUICK_WORKERS) {
			Job job = find(eligible, Stage.DISK, false);
			if (job == null && moving) job = find(jobs.values(), Stage.DISK, false);
			if (job == null && !moving && !photoInFlight) job = find(eligible, Stage.DECODE, false);
			if (job == null) break;
			start(job, false);
		}
		if (!videoInFlight && !moving) {
			Job job = find(eligible, Stage.DECODE, true);
			if (job != null) start(job, true);
		}
	}

	private boolean isForeground(Source source) {
		for (Target target : covers.values()) if (source.equals(target.source)) return true;
		for (Target target : visible) if (source.equals(target.source)) return true;
		return false;
	}

	private static Job find(Iterable<Job> jobs, Stage stage, boolean video) {
		for (Job job : jobs) {
			if (job.signal == null && job.stage == stage && (stage == Stage.DISK || job.source.video == video)) return job;
		}
		return null;
	}

	private void start(Job job, boolean videoLane) {
		Stage stage = job.stage;
		CancellationSignal signal = new CancellationSignal();
		job.signal = signal;
		VideoRequest videoRequest = videoLane && PostingFormDiagnostics.isRecording()
				? new VideoRequest(PostingFormDiagnostics.captureId(), signal, job.videoReadyAt) : null;
		if (videoLane) {
			videoInFlight = true;
			activeVideoRequest = videoRequest;
		} else {
			quickJobs++;
			if (stage == Stage.DISK) {
				diskReads++;
				if (diagnostics != null) diagnostics.observeDiskReads(diskReads);
			} else {
				photoInFlight = true;
			}
		}
		(videoLane ? videos : quick).execute(() -> {
			long started = SystemClock.elapsedRealtime();
			var timing = stage == Stage.DISK && PostingFormDiagnostics.isRecording() ? new ThumbnailDecoder.ReadTiming() : null;
			Bitmap bitmap = null;
			try {
				if (videoRequest != null) videoRequest.stage(VideoStage.CHECK_CANCELLATION);
				signal.throwIfCanceled();
				Source source = job.source;
				if (stage == Stage.DISK) {
					bitmap = CacheManager.getInstance().loadThumbnailExternal(job.diskKey, source.size, timing);
				} else if (ContentResolver.SCHEME_FILE.equals(source.uri.getScheme())) {
					String path = source.uri.getPath();
					if (path != null) bitmap = FileHolder.obtain(new File(path)).readImageBitmap(source.size, true, false);
				} else {
					bitmap = AttachmentGalleryFragment.readContentThumbnail(context, source.uri, source.size, signal,
							videoRequest);
				}
			} catch (IOException | RuntimeException | OutOfMemoryError e) {
				// An unavailable file keeps its placeholder. Other tiles continue.
				if (videoRequest != null) videoRequest.recordFailure(e);
			} finally {
				Bitmap result = bitmap;
				long workMs = SystemClock.elapsedRealtime() - started;
				if (videoRequest != null) videoRequest.stage(VideoStage.UI_QUEUE);
				main.post(() -> complete(job, stage, signal, result, videoLane, workMs, timing, videoRequest));
			}
		});
	}

	private void complete(Job job, Stage stage, CancellationSignal signal, Bitmap bitmap, boolean videoLane, long workMs,
			ThumbnailDecoder.ReadTiming timing, VideoRequest videoRequest) {
		boolean apply = !closed && !signal.isCanceled() && jobs.get(job.source) == job;
		if (videoRequest != null) videoRequest.delivered(bitmap != null, bitmap != null && apply);
		if (videoLane) {
			videoInFlight = false;
			activeVideoRequest = null;
		} else {
			quickJobs--;
			if (stage == Stage.DISK) diskReads--;
			else photoInFlight = false;
		}
		job.signal = null;
		if (closed) return;
		if (apply) {
			var trace = diagnostics != null && diagnostics.isPending(job.source) ? diagnostics : null;
			job.bitmap = bitmap;
			job.stage = bitmap == null && stage == Stage.DISK ? Stage.DECODE : Stage.DONE;
			if (job.stage == Stage.DECODE) job.markVideoReady();
			boolean cacheCurrent = cacheGeneration == CacheManager.getInstance().getAttachmentThumbnailCacheGeneration();
			if (bitmap != null) {
				if (cacheCurrent) memory.put(job.source, memorySession, bitmap);
				for (Target target : covers.values()) if (job.source.equals(target.source)) show(target);
				for (Target target : visible) if (job.source.equals(target.source)) show(target);
			}
			if (trace != null) {
				if (stage == Stage.DISK) trace.recordDisk(bitmap != null, workMs, timing);
				else trace.recordDecode(videoLane, workMs);
				if (job.stage == Stage.DONE) {
					trace.resolved(job.source, bitmap == null ? AttachmentGalleryThumbnailDiagnostics.Result.FAILED
							: stage == Stage.DISK ? AttachmentGalleryThumbnailDiagnostics.Result.DISK
							: videoLane ? AttachmentGalleryThumbnailDiagnostics.Result.VIDEO
							: AttachmentGalleryThumbnailDiagnostics.Result.PHOTO);
				}
			}
			if (cacheCurrent && stage == Stage.DECODE && bitmap != null && job.diskKey != null) {
				queueCacheWrite(job.diskKey, bitmap, cacheGeneration, main, trace);
			}
			if (trace != null) trace.finishIfReady();
		}
		pump();
	}

	private static void queueCacheWrite(String key, Bitmap bitmap, long generation, Handler main,
			AttachmentGalleryThumbnailDiagnostics trace) {
		CacheManager cache = CacheManager.getInstance();
		long queuedAt = trace != null ? SystemClock.elapsedRealtime() : 0;
		if (trace != null) trace.writeQueued();
		try {
			CACHE_WRITER.execute(() -> {
				long started = trace != null ? SystemClock.elapsedRealtime() : 0;
				boolean saved;
				try {
					saved = cache.storeThumbnailExternal(key, bitmap, generation);
				} catch (RuntimeException | OutOfMemoryError ignored) {
					saved = false;
				}
				if (trace != null) {
					boolean success = saved;
					long workMs = SystemClock.elapsedRealtime() - started;
					main.post(() -> trace.writeCompleted(success, started - queuedAt, workMs));
				}
			});
		} catch (RejectedExecutionException e) {
			// A full cache queue should never slow down the visible grid.
			if (trace != null) trace.writeDropped();
		}
	}

	private void show(Target target) {
		Job job = jobs.get(target.source);
		if (job != null && job.bitmap != null && target.source.equals(target.image.getTag())) {
			show(target.image, job.bitmap);
		}
	}

	private static void show(ImageView image, Bitmap bitmap) {
		if (image.getDrawable() instanceof BitmapDrawable drawable && drawable.getBitmap() == bitmap) return;
		image.setImageTintList(null);
		image.setScaleType(ImageView.ScaleType.CENTER_CROP);
		image.setImageBitmap(bitmap);
	}

	private static void cancel(Job job) {
		if (job.signal != null) job.signal.cancel();
	}

	@Override public void close() {
		closed = true;
		finishDiagnostics("closed");
		cancelJobs();
		memory.closeSession(memorySession);
		covers.clear();
		visible = List.of();
		nearby = List.of();
		quick.shutdownNow();
		videos.shutdownNow();
	}
}
