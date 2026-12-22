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
import android.util.LruCache;
import android.widget.ImageView;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.CachedMedia;
import com.mishiranu.dashchan.content.ThumbnailDecoder;
import com.mishiranu.dashchan.content.model.FileHolder;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.MainThreadWait;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.Priority;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.PriorityStats;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.VideoFile;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.VideoQueueWait;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.VideoQueueWait.Blocker;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.VideoQueueWait.Zone;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.VideoRequest;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.VideoStage;
import com.mishiranu.dashchan.util.Hasher;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** UI-owned viewport requests. Workers get one job each, so offscreen work cannot build up in their queues. */
final class AttachmentGalleryThumbnails implements AutoCloseable {
	private static final int QUICK_WORKERS = 2;
	private static final long MOVING_PHOTO_AND_PREFETCH_INTERVAL_MS = 50;
	private static final ThreadPoolExecutor CACHE_WRITER = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
			new ArrayBlockingQueue<>(12), task -> new Thread(() -> {
				Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
				task.run();
			}, "AttachmentThumbnailCache"));

	record Source(Uri uri, int size, long modified, long revision, long length, boolean video, Uri cachedThumbnail) {
		static Source media(AttachmentGalleryMedia.Item item, int size) {
			return new Source(item.uri(), size, item.modified(), item.revision(), item.sizeBytes(), item.video(), item.cachedThumbnail());
		}

		static Source local(File file, int size) {
			return new Source(Uri.fromFile(file), size, file.lastModified(), 0, file.length(), false, null);
		}

		boolean hasPersistentIdentity() {
			return (ContentResolver.SCHEME_CONTENT.equals(uri.getScheme()) || cachedThumbnail != null)
					&& length >= 0 && (modified > 0 || revision > 0);
		}

		String diskKey() {
			if (!hasPersistentIdentity()) return null;
			String identity = uri + "\n" + modified + "\n" + revision + "\n" + length + "\n" + size + "\n" + video;
			return CacheManager.ATTACHMENT_THUMBNAIL_PREFIX + StringUtils.formatHex(Hasher.getInstanceSha256()
					.calculate(identity.getBytes(StandardCharsets.UTF_8)));
		}
	}
	static Bitmap readSourceThumbnail(Context context, Source source, CancellationSignal signal,
			VideoRequest videoRequest) throws IOException {
		return readSourceThumbnail(context, source, signal, videoRequest, null);
	}

	static Bitmap readSourceThumbnail(Context context, Source source, CancellationSignal signal,
			VideoRequest videoRequest, java.util.function.LongConsumer savedAt) throws IOException {
		signal.throwIfCanceled();
		if (source.cachedThumbnail != null) {
			if (CachedMedia.attachmentFile(source.uri) == null) return null;
			CacheManager cache = CacheManager.getInstance();
			String shared = CachedMedia.sharedThumbnailKey(source.cachedThumbnail);
			Bitmap bitmap = shared != null ? cache.loadThumbnailExternal(shared, source.size, null, savedAt) : null;
			if (bitmap == null) {
				String key = cache.getCachedFileKey(source.cachedThumbnail);
				if (key != null) bitmap = cache.loadThumbnailExternal(key, source.size, null, savedAt);
			}
			if (bitmap != null) return bitmap;
		} else if (ContentResolver.SCHEME_FILE.equals(source.uri.getScheme())) {
			String path = source.uri.getPath();
			return path != null ? FileHolder.obtain(new File(path)).readImageBitmap(source.size, true, false) : null;
		}
		return AttachmentGalleryFragment.readContentThumbnail(context, source.uri, source.size, source.video, signal, videoRequest);
	}

	record Target(ImageView image, Source source, VideoFile videoFile) {
		Target(ImageView image, Source source) {
			this(image, source, null);
		}
	}

	enum Stage { DISK, DECODE, DONE }

	enum ScrollMode { IDLE, DRAGGING, FLINGING, SCRUBBING }

	private static final class Job {
		final Source source;
		final String diskKey;
		Stage stage;
		Bitmap bitmap;
		long savedAt;
		CancellationSignal signal;
		boolean foreground;
		boolean prepared;
		boolean prefetched;
		boolean prefetchedAhead;
		VideoQueueWait videoWait;
		long visibleDecodeSince = -1;

		Job(Source source, Bitmap bitmap, long savedAt, boolean failedVideo) {
			this.source = source;
			this.bitmap = bitmap;
			this.savedAt = savedAt;
			prepared = bitmap != null;
			String key = bitmap == null && !failedVideo ? source.diskKey() : null;
			diskKey = key != null && CacheManager.getInstance().canStoreThumbnailExternal(key) ? key : null;
			stage = bitmap != null || failedVideo ? Stage.DONE : diskKey != null ? Stage.DISK : Stage.DECODE;
			if (stage == Stage.DECODE) markVideoReady();
		}

		void markVideoReady() {
			if (source.video && PostingFormDiagnostics.isRecording()) {
				videoWait = new VideoQueueWait(PostingFormDiagnostics.captureId());
			}
		}

		void finishVideoWait(String outcome, VideoRequest request) {
			if (videoWait == null) return;
			videoWait.finish(outcome, request);
			videoWait = null;
		}
	}

	private final AttachmentGalleryThumbnailCache memory;
	private final AttachmentGalleryFolderCache folderCache;
	private final Object memorySession = new Object();
	private final long cacheGeneration;
	private final Context context;
	private final Handler main;
	private final Handler cacheResultHandler;
	private final Runnable resumeMovingDecode = this::onMovingDecodeWake;
	private final ExecutorService quick = Executors.newFixedThreadPool(QUICK_WORKERS);
	private final ExecutorService videos = Executors.newSingleThreadExecutor();
	// A failed file should not trigger another decode each time its tile re-enters the viewport.
	private final LruCache<Source, Boolean> failedVideoThumbnails = new LruCache<>(64);
	private final LinkedHashMap<ImageView, Target> covers = new LinkedHashMap<>();
	private final Map<ImageView, Source> boundTiles = new LinkedHashMap<>();
	private LinkedHashMap<Source, Job> jobs = new LinkedHashMap<>();
	private List<Target> visible = List.of();
	private List<Source> nearby = List.of();
	private Set<Source> hotPrefetch = Set.of();
	private List<Source> aheadPrefetch = List.of();
	private Map<Source, VideoFile> videoFiles = Map.of();
	private int quickJobs, diskReads;
	private boolean photoInFlight, videoInFlight, mediumQuickInFlight, resumed;
	private VideoRequest activeVideoRequest;
	private Job aheadDecodeInFlight;
	private AttachmentGalleryThumbnailDiagnostics diagnostics;
	private ScrollMode scrollMode = ScrollMode.IDLE;
	private long nextMovingDecode;
	private long movingDecodeWakeAt, movingDecodeWakeCapture;
	private boolean closed;
	private final long openedAt, openingCapture;
	private Set<Source> firstScreen;
	private boolean firstThumbnail, firstScreenFinished;

	AttachmentGalleryThumbnails(Context context, Handler main, long openedAt) {
		this.context = context.getApplicationContext();
		this.main = main;
		cacheResultHandler = Handler.createAsync(main.getLooper());
		cacheGeneration = CacheManager.getInstance().getAttachmentThumbnailCacheGeneration();
		memory = AttachmentGalleryThumbnailCache.get(this.context);
		memory.galleryOpened();
		folderCache = new AttachmentGalleryFolderCache(this.context, main, this::onFolderThumbnailSaved);
		this.openedAt = openedAt;
		openingCapture = openedAt > 0 && PostingFormDiagnostics.isRecording() ? PostingFormDiagnostics.captureId() : 0;
	}

	void bind(ImageView image, Source source) {
		image.setTag(source);
		if (source != null) {
			Job job = jobs.get(source);
			Bitmap bitmap = job != null && job.bitmap != null && !AttachmentGalleryThumbnailCache.isExpired(job.savedAt)
					? job.bitmap : memory.get(source, memorySession);
			if (bitmap != null) show(image, bitmap);
		}
	}

	void bindTile(ImageView image, Source source) {
		if (source != null) boundTiles.put(image, source);
		else unbindTile(image);
		bind(image, source);
	}

	void unbindTile(ImageView image) {
		boundTiles.remove(image);
	}

	void showCover(ImageView image, Source source, VideoFile videoFile) {
		if (closed) return;
		bind(image, source);
		covers.put(image, new Target(image, source, videoFile));
		reconcile();
	}

	void removeCover(ImageView image) {
		image.setTag(null);
		if (covers.remove(image) != null) reconcile();
	}

	void setResumed(boolean resumed) {
		this.resumed = resumed;
		if (resumed) pump();
		else {
			folderCache.setAllowed(false, "hidden");
			for (Job job : jobs.values()) job.visibleDecodeSince = -1;
			recordVideoQueueWait(List.of(), 0);
		}
	}

	void setAlbum(List<AttachmentGalleryMedia.Item> items, int size) {
		folderCache.update(items, size);
	}

	void rememberHotSet(String album, String folder, List<Source> sources) {
		memory.rememberHotSet(album, folder, sources);
	}

	private void onFolderThumbnailSaved(Source source) {
		Job job = jobs.get(source);
		if (job != null && !job.foreground && job.stage == Stage.DECODE && job.signal == null) {
			job.finishVideoWait("folder_cache_ready", null);
			job.stage = Stage.DISK;
			pump();
		}
	}

	void updateGrid(List<Target> visible, List<Source> nearby, Set<Source> hotPrefetch,
			List<Source> aheadPrefetch, ScrollMode scrollMode, Map<Source, VideoFile> videoFiles) {
		boolean same = this.scrollMode == scrollMode && this.visible.equals(visible)
				&& this.nearby.equals(nearby) && this.hotPrefetch.equals(hotPrefetch)
				&& this.aheadPrefetch.equals(aheadPrefetch);
		this.visible = visible;
		this.nearby = nearby;
		this.hotPrefetch = hotPrefetch;
		this.aheadPrefetch = aheadPrefetch;
		if (this.scrollMode != scrollMode && (scrollMode == ScrollMode.IDLE || scrollMode == ScrollMode.SCRUBBING)) {
			main.removeCallbacks(resumeMovingDecode);
			movingDecodeWakeAt = movingDecodeWakeCapture = 0;
			nextMovingDecode = 0;
		}
		this.scrollMode = scrollMode;
		this.videoFiles = videoFiles;
		updateDiagnostics();
		if (!same || diagnostics != null || jobs.isEmpty() && !visible.isEmpty()) reconcile();
		else pump();
	}

	private void updateDiagnostics() {
		boolean moving = scrollMode != ScrollMode.IDLE;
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
		failedVideoThumbnails.evictAll();
		cancelJobs();
	}

	private void cancelJobs() {
		for (Job job : jobs.values()) cancel(job);
		jobs.clear();
	}

	private void reconcile() {
		if (closed) return;
		LinkedHashMap<Source, Job> next = new LinkedHashMap<>();
		for (Target target : covers.values()) include(next, target.source, true);
		for (Target target : visible) include(next, target.source, true);
		for (Source source : nearby) include(next, source, false);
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
		recordOpening();
		pump();
	}

	private void include(LinkedHashMap<Source, Job> next, Source source, boolean foreground) {
		if (next.containsKey(source)) return;
		Job current = jobs.get(source);
		if (current != null && current.bitmap != null && AttachmentGalleryThumbnailCache.isExpired(current.savedAt)) {
			cancel(current);
			current = null;
		}
		boolean entering = current == null || foreground && !current.foreground;
		Bitmap ready = entering ? memory.get(source, memorySession) : null;
		long capture = entering && PostingFormDiagnostics.isRecording() ? PostingFormDiagnostics.captureId() : 0;
		if (ready != null) {
			PostingFormDiagnostics.recordGalleryPriority(capture, foreground ? Priority.HIGH : Priority.MEDIUM,
					PriorityStats.Source.RAM, 0);
			if (foreground && current != null && current.prefetched) {
				PostingFormDiagnostics.recordGalleryPriority(capture, Priority.MEDIUM, PriorityStats.Source.PREFETCH_USED, 0);
				if (current.prefetchedAhead) {
					PostingFormDiagnostics.recordGalleryPriority(capture, Priority.MEDIUM, PriorityStats.Source.AHEAD_USED, 0);
				}
				current.prefetched = false;
			}
		}
		if (current == null || foreground && current.prepared && current.bitmap == null && ready == null) {
			boolean failedVideo = source.video && failedVideoThumbnails.get(source) != null;
			current = new Job(source, ready, memory.savedAt(source, memorySession), failedVideo);
		}
		if (foreground && ready != null) {
			current.bitmap = ready;
			current.savedAt = memory.savedAt(source, memorySession);
		}
		if (!foreground) current.bitmap = null;
		current.foreground = foreground;
		next.put(source, current);
	}

	private void recordOpening() {
		if (firstScreenFinished || !PostingFormDiagnostics.isRecording(openingCapture)) return;
		if (firstScreen == null) {
			if (visible.isEmpty()) return;
			firstScreen = new LinkedHashSet<>();
			for (Target target : visible) firstScreen.add(target.source);
		}
		int ready = 0, pending = 0;
		for (Source source : firstScreen) {
			Job job = jobs.get(source);
			if (job == null || !job.foreground) {
				firstScreenFinished = true;
				PostingFormDiagnostics.recordAttachmentGallery(openingCapture, "thumbnail_open event=viewport_changed");
				return;
			}
			if (job.bitmap != null) ready++;
			if (job.stage != Stage.DONE) pending++;
		}
		long elapsed = SystemClock.elapsedRealtime() - openedAt;
		if (ready > 0 && !firstThumbnail) {
			firstThumbnail = true;
			PostingFormDiagnostics.recordAttachmentGallery(openingCapture, "thumbnail_open event=first elapsed_ms=" + elapsed);
		}
		if (pending == 0) {
			firstScreenFinished = true;
			PostingFormDiagnostics.recordAttachmentGallery(openingCapture, "thumbnail_open event=screen elapsed_ms="
					+ elapsed + " ready=" + ready + " total=" + firstScreen.size() + memory.diagnosticState()
					+ CacheManager.getInstance().getAttachmentThumbnailDiskStats());
		}
	}

	private void pump() {
		if (closed || !resumed) return;
		boolean moving = scrollMode != ScrollMode.IDLE;
		long now = SystemClock.uptimeMillis();
		ArrayList<Job> foreground = new ArrayList<>();
		ArrayList<Job> hot = new ArrayList<>();
		for (Job job : jobs.values()) {
			if (job.source.video) {
				if (job.foreground && job.stage == Stage.DECODE && job.signal == null && job.bitmap == null) {
					if (job.visibleDecodeSince < 0) job.visibleDecodeSince = now;
				} else job.visibleDecodeSince = -1;
			}
			if (job.stage == Stage.DONE) continue;
			if (job.foreground) foreground.add(job);
			else if (hotPrefetch.contains(job.source)) hot.add(job);
		}
		while (quickJobs < QUICK_WORKERS) {
			Job job = find(foreground, Stage.DISK, false);
			if (job == null && !moving && !photoInFlight) job = find(foreground, Stage.DECODE, false);
			if (job == null && !mediumQuickInFlight && scrollMode != ScrollMode.SCRUBBING) {
				job = findAhead(Stage.DISK);
				if (job == null) job = find(jobs.values(), Stage.DISK, false);
				if (job == null && !moving && foreground.isEmpty() && !photoInFlight) job = find(hot, Stage.DECODE, false);
			}
			if (job == null) break;
			start(job, false);
		}
		boolean animating = scrollMode == ScrollMode.DRAGGING || scrollMode == ScrollMode.FLINGING;
		if (!videoInFlight && (animating || !moving)) {
			Job job = moving ? findOldestVisibleVideo(foreground) : find(foreground, Stage.DECODE, true);
			if (job == null && !moving && foreground.isEmpty()) job = find(hot, Stage.DECODE, true);
			if (job != null) start(job, true);
		}
		long pacingUntil = 0;
		if (animating) {
			Job candidate = null;
			if (!photoInFlight && quickJobs < QUICK_WORKERS) {
				candidate = find(foreground, Stage.DECODE, false);
			}
			if (candidate == null && aheadDecodeInFlight == null && !hasWaitingVisible(foreground)) {
				candidate = findAhead(Stage.DECODE);
			}
			now = SystemClock.uptimeMillis();
			if (candidate != null) {
				if (now < nextMovingDecode) {
					if (!main.hasCallbacks(resumeMovingDecode) && main.postAtTime(resumeMovingDecode, nextMovingDecode)) {
						movingDecodeWakeAt = nextMovingDecode;
						movingDecodeWakeCapture = PostingFormDiagnostics.isRecording()
								? PostingFormDiagnostics.captureId() : 0;
					}
					pacingUntil = movingDecodeWakeAt;
				} else {
					nextMovingDecode = now + MOVING_PHOTO_AND_PREFETCH_INTERVAL_MS;
					start(candidate, candidate.source.video);
				}
			}
		}
		recordVideoQueueWait(foreground, pacingUntil);
		boolean idle = !moving && !visible.isEmpty() && foreground.isEmpty() && hot.isEmpty() && !videoInFlight;
		folderCache.setAllowed(idle, moving ? "scroll" : resumed ? "viewport_busy" : "hidden");
	}

	private static Job findOldestVisibleVideo(List<Job> foreground) {
		Job oldest = null;
		for (Job job : foreground) {
			long since = job.visibleDecodeSince;
			if (since >= 0 && (oldest == null || since < oldest.visibleDecodeSince)) {
				oldest = job;
			}
		}
		return oldest;
	}

	private static boolean hasWaitingVisible(List<Job> foreground) {
		for (Job job : foreground) {
			if (job.signal == null && job.bitmap == null && job.stage != Stage.DONE) return true;
		}
		return false;
	}

	private Job findAhead(Stage stage) {
		for (Source source : aheadPrefetch) {
			Job job = jobs.get(source);
			if (job != null && !job.foreground && job.stage == stage && job.signal == null
					&& (stage == Stage.DISK || (source.video ? !videoInFlight : !photoInFlight && quickJobs < QUICK_WORKERS))) {
				return job;
			}
		}
		return null;
	}

	private void onMovingDecodeWake() {
		long due = movingDecodeWakeAt;
		long capture = movingDecodeWakeCapture;
		movingDecodeWakeAt = movingDecodeWakeCapture = 0;
		if (capture != 0) {
			long late = SystemClock.uptimeMillis() - due;
			if (late >= 5) PostingFormDiagnostics.recordAttachmentGallery(capture,
					"thumbnail_video_queue_wake scope=photo_or_prefetch due_uptime_ms=" + due
							+ " late_ms=" + late + " scroll=" + scrollMode);
		}
		pump();
	}

	private void recordVideoQueueWait(List<Job> foreground, long pacingUntil) {
		if (closed || !PostingFormDiagnostics.isRecording()) return;
		long capture = PostingFormDiagnostics.captureId();
		long now = SystemClock.elapsedRealtime();
		boolean visibleWaiting = hasWaitingVisible(foreground);
		for (Job job : jobs.values()) {
			if (!job.source.video || job.stage != Stage.DECODE || job.signal != null) continue;
			if (job.videoWait == null || job.videoWait.capture != capture) job.videoWait = new VideoQueueWait(capture);
			Zone zone = job.foreground ? Zone.VISIBLE : hotPrefetch.contains(job.source) ? Zone.HOT
					: aheadPrefetch.contains(job.source) ? Zone.AHEAD : Zone.NEARBY;
			Blocker blocker = videoBlocker(zone, !foreground.isEmpty(), visibleWaiting, pacingUntil);
			job.videoWait.observe(Math.max(now, job.videoWait.readyAt), zone, scrollMode, blocker,
					blocker == Blocker.VIDEO_BUSY ? activeVideoRequest : null,
					blocker == Blocker.SCROLL_INTERVAL ? pacingUntil : 0, findVideoFile(job.source));
		}
	}

	private Blocker videoBlocker(Zone zone, boolean foregroundPending, boolean visibleWaiting, long pacingUntil) {
		if (!resumed) return Blocker.HIDDEN;
		if (zone == Zone.NEARBY) return Blocker.OUTSIDE_PREFETCH;
		if (scrollMode == ScrollMode.SCRUBBING) return Blocker.SCRUBBING;
		if (zone == Zone.HOT && scrollMode != ScrollMode.IDLE) return Blocker.PREFETCH_DURING_SCROLL;
		if (zone == Zone.HOT && foregroundPending || zone == Zone.AHEAD && visibleWaiting) return Blocker.VISIBLE_FIRST;
		if (videoInFlight) return Blocker.VIDEO_BUSY;
		if (zone == Zone.AHEAD && photoInFlight && aheadDecodeInFlight != null) return Blocker.PHOTO_BUSY;
		if (zone == Zone.AHEAD && pacingUntil > 0) return Blocker.SCROLL_INTERVAL;
		return Blocker.NEXT_PUMP;
	}

	private static Job find(Iterable<Job> jobs, Stage stage, boolean video) {
		for (Job job : jobs) {
			if (job.signal == null && job.stage == stage && (stage == Stage.DISK || job.source.video == video)) return job;
		}
		return null;
	}

	private VideoFile findVideoFile(Source source) {
		VideoFile file = videoFiles.get(source);
		if (file != null) return file;
		for (Target target : covers.values()) {
			if (source.equals(target.source)) return target.videoFile;
		}
		return null;
	}

	private void start(Job job, boolean videoLane) {
		Stage stage = job.stage;
		Priority priority = job.foreground ? Priority.HIGH : Priority.MEDIUM;
		boolean ahead = !job.foreground && aheadPrefetch.contains(job.source);
		if (ahead && stage == Stage.DECODE) aheadDecodeInFlight = job;
		CancellationSignal signal = new CancellationSignal();
		job.signal = signal;
		long capture = PostingFormDiagnostics.isRecording() ? PostingFormDiagnostics.captureId() : 0;
		VideoFile file = capture != 0 ? findVideoFile(job.source) : null;
		long readyAt = job.videoWait != null && job.videoWait.capture == capture ? job.videoWait.readyAt : -1;
		VideoRequest videoRequest = videoLane && capture != 0
				? new VideoRequest(capture, signal, readyAt, main, file, scrollMode) : null;
		if (videoLane) {
			job.finishVideoWait("started", videoRequest);
			videoInFlight = true;
			activeVideoRequest = videoRequest;
		} else {
			quickJobs++;
			if (priority == Priority.MEDIUM) mediumQuickInFlight = true;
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
			long[] savedAt = {System.currentTimeMillis()};
			try {
				if (videoRequest != null) videoRequest.stage(VideoStage.CHECK_CANCELLATION);
				signal.throwIfCanceled();
				Source source = job.source;
				if (stage == Stage.DISK) {
					bitmap = CacheManager.getInstance().loadThumbnailExternal(job.diskKey, source.size, timing, time -> savedAt[0] = time);
				} else bitmap = readSourceThumbnail(context, source, signal, videoRequest, time -> savedAt[0] = time);
			} catch (IOException | RuntimeException | OutOfMemoryError e) {
				// An unavailable file keeps its placeholder. Other tiles continue.
				if (videoRequest != null) videoRequest.recordFailure(e);
			} finally {
				Bitmap result = bitmap;
				long workMs = SystemClock.elapsedRealtime() - started;
				if (videoRequest != null) videoRequest.stage(VideoStage.UI_QUEUE);
				// Let ready cache hits reach the UI even if a pending traversal skips its frame.
				boolean asyncDelivery = stage == Stage.DISK && result != null && !signal.isCanceled();
				Handler resultHandler = asyncDelivery ? cacheResultHandler : main;
				MainThreadWait mainThreadWait = capture != 0 && PostingFormDiagnostics.isRecording(capture)
						? new MainThreadWait(capture, resultHandler, stage, job.source.video, videoRequest, file, workMs,
								asyncDelivery, priority) : null;
				boolean posted = resultHandler.post(() -> complete(job, stage, signal, result, savedAt[0], videoLane, workMs,
						timing, videoRequest, mainThreadWait, priority, capture, file, ahead));
				if (posted && mainThreadWait != null) mainThreadWait.watch();
			}
		});
	}

	private void complete(Job job, Stage stage, CancellationSignal signal, Bitmap bitmap, long savedAt, boolean videoLane, long workMs,
			ThumbnailDecoder.ReadTiming timing, VideoRequest videoRequest, MainThreadWait mainThreadWait,
			Priority priority, long capture, VideoFile file, boolean ahead) {
		long now = mainThreadWait != null || videoRequest != null ? SystemClock.elapsedRealtime() : 0;
		if (bitmap != null && AttachmentGalleryThumbnailCache.isExpired(savedAt)) {
			bitmap.recycle();
			bitmap = null;
		}
		boolean apply = !closed && !signal.isCanceled() && jobs.get(job.source) == job;
		if (mainThreadWait != null) mainThreadWait.dispatch(now, bitmap != null, bitmap != null && apply);
		if (videoRequest != null) videoRequest.delivered(now, bitmap != null, bitmap != null && apply);
		if (aheadDecodeInFlight == job) aheadDecodeInFlight = null;
		if (videoLane) {
			videoInFlight = false;
			activeVideoRequest = null;
		} else {
			quickJobs--;
			if (priority == Priority.MEDIUM) mediumQuickInFlight = false;
			if (stage == Stage.DISK) diskReads--;
			else photoInFlight = false;
		}
		job.signal = null;
		var result = !apply ? PriorityStats.Source.CANCELED
				: stage == Stage.DISK ? bitmap != null ? PriorityStats.Source.DISK : PriorityStats.Source.DISK_MISS
				: bitmap != null ? PriorityStats.Source.ORIGINAL : PriorityStats.Source.UNAVAILABLE;
		PostingFormDiagnostics.recordGalleryPriority(capture, priority, result, workMs);
		if (capture != 0 && file != null && (workMs >= 20 || result == PriorityStats.Source.UNAVAILABLE)) {
			PostingFormDiagnostics.recordAttachmentGallery(capture, "thumbnail_priority event=file priority=" + priority
					+ " stage=" + stage + " result=" + result + " work_ms=" + workMs
					+ AttachmentGalleryThumbnailDiagnostics.fileDetails(file));
		}
		if (closed) return;
		if (apply) {
			var trace = diagnostics != null && diagnostics.isPending(job.source) ? diagnostics : null;
			job.bitmap = bitmap;
			job.savedAt = savedAt;
			job.stage = bitmap == null && stage == Stage.DISK ? Stage.DECODE : Stage.DONE;
			if (job.stage == Stage.DECODE) job.markVideoReady();
			boolean cacheCurrent = cacheGeneration == CacheManager.getInstance().getAttachmentThumbnailCacheGeneration();
			if (bitmap != null) {
				job.prepared = true;
				job.prefetched = !job.foreground;
				job.prefetchedAhead = ahead && !job.foreground;
				if (cacheCurrent) memory.put(job.source, memorySession, bitmap, savedAt);
				for (Target target : covers.values()) if (job.source.equals(target.source)) show(target);
				for (Target target : visible) {
					if (job.source.equals(target.source) && !boundTiles.containsKey(target.image)) show(target);
				}
				// RecyclerView may bind the next row while it is still outside the sheet's visible area.
				for (var entry : boundTiles.entrySet()) {
					ImageView image = entry.getKey();
					if (job.source.equals(entry.getValue()) && job.source.equals(image.getTag())) show(image, bitmap);
				}
			} else if (videoLane) {
				failedVideoThumbnails.put(job.source, true);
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
				queueCacheWrite(job.diskKey, bitmap, cacheGeneration, savedAt, main, trace, capture, priority);
			}
			if (!job.foreground) job.bitmap = null;
			if (trace != null) trace.finishIfReady();
		}
		recordOpening();
		pump();
	}

	private static void queueCacheWrite(String key, Bitmap bitmap, long generation, long savedAt, Handler main,
			AttachmentGalleryThumbnailDiagnostics trace, long capture, Priority priority) {
		CacheManager cache = CacheManager.getInstance();
		if (!cache.canStoreThumbnailExternal(key)) return;
		long queuedAt = trace != null ? SystemClock.elapsedRealtime() : 0;
		if (trace != null) trace.writeQueued();
		try {
			CACHE_WRITER.execute(() -> {
				long started = capture != 0 || trace != null ? SystemClock.elapsedRealtime() : 0;
				boolean saved;
				try {
					saved = cache.storeThumbnailExternal(key, bitmap, generation, savedAt);
				} catch (RuntimeException | OutOfMemoryError ignored) {
					saved = false;
				}
				if (capture != 0) {
					PostingFormDiagnostics.recordGalleryPriority(capture, priority,
							saved ? PriorityStats.Source.WRITE : PriorityStats.Source.WRITE_FAILED,
							SystemClock.elapsedRealtime() - started);
				}
				if (trace != null) {
					boolean success = saved;
					long workMs = SystemClock.elapsedRealtime() - started;
					main.post(() -> trace.writeCompleted(success, started - queuedAt, workMs));
				}
			});
		} catch (RejectedExecutionException e) {
			// A full cache queue should never slow down the visible grid.
			PostingFormDiagnostics.recordGalleryPriority(capture, priority, PriorityStats.Source.WRITE_FAILED, 0);
			if (trace != null) trace.writeDropped();
		}
	}

	private void show(Target target) {
		Job job = jobs.get(target.source);
		if (job != null && job.bitmap != null && !AttachmentGalleryThumbnailCache.isExpired(job.savedAt)
				&& target.source.equals(target.image.getTag())) {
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
		job.finishVideoWait("canceled", null);
		if (job.signal != null) job.signal.cancel();
	}

	@Override public void close() {
		if (closed) return;
		closed = true;
		folderCache.stop("closed");
		AttachmentGalleryThumbnailDiagnostics.cacheEvent("thumbnail_cache event=close" + memory.diagnosticState()
				+ CacheManager.getInstance().getAttachmentThumbnailDiskStats());
		main.removeCallbacks(resumeMovingDecode);
		finishDiagnostics("closed");
		cancelJobs();
		memory.closeSession(memorySession);
		memory.galleryClosed();
		covers.clear();
		boundTiles.clear();
		visible = List.of();
		nearby = List.of();
		aheadPrefetch = List.of();
		videoFiles = Map.of();
		quick.shutdownNow();
		videos.shutdownNow();
	}
}
