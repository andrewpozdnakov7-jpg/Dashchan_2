package com.mishiranu.dashchan.ui.posting;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Handler;
import android.util.LruCache;
import android.widget.ImageView;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.model.FileHolder;
import com.mishiranu.dashchan.util.Hasher;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** UI-owned viewport requests. Workers get one job each, so offscreen work cannot build up in their queues. */
final class AttachmentGalleryThumbnails implements AutoCloseable {
	record Source(Uri uri, int size, long modified, long revision, long length, boolean video) {
		static Source media(AttachmentGalleryMedia.Item item, int size) {
			return new Source(item.uri(), size, item.modified(), item.revision(), item.sizeBytes(), item.video());
		}

		static Source local(File file, int size) {
			return new Source(Uri.fromFile(file), size, file.lastModified(), 0, file.length(), false);
		}

		String diskKey() {
			if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme()) || length < 0 || modified <= 0 && revision <= 0) {
				return null;
			}
			String identity = uri + "\n" + modified + "\n" + revision + "\n" + length + "\n" + size + "\n" + video;
			return "attachment-v1-" + StringUtils.formatHex(Hasher.getInstanceSha256()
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

		Job(Source source, Bitmap bitmap) {
			this.source = source;
			this.bitmap = bitmap;
			diskKey = bitmap == null ? source.diskKey() : null;
			stage = bitmap != null ? Stage.DONE : diskKey != null ? Stage.DISK : Stage.DECODE;
		}
	}

	private final LruCache<Source, Bitmap> memory = new LruCache<>(8 * 1024 * 1024) {
		@Override protected int sizeOf(Source source, Bitmap bitmap) { return bitmap.getAllocationByteCount(); }
	};
	private final Context context;
	private final Handler main;
	private final ExecutorService quick = Executors.newSingleThreadExecutor();
	private final ExecutorService videos = Executors.newSingleThreadExecutor();
	private final LinkedHashMap<ImageView, Target> covers = new LinkedHashMap<>();
	private LinkedHashMap<Source, Job> jobs = new LinkedHashMap<>();
	private List<Target> visible = List.of();
	private List<Source> nearby = List.of();
	private Job quickJob, videoJob;
	private boolean moving, closed;

	AttachmentGalleryThumbnails(Context context, Handler main) {
		this.context = context.getApplicationContext();
		this.main = main;
	}

	void bind(ImageView image, Source source) {
		image.setTag(source);
		if (source != null) {
			Job job = jobs.get(source);
			Bitmap bitmap = job != null ? job.bitmap : memory.get(source);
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
		reconcile();
	}

	void clearMemory() {
		memory.evictAll();
		for (Job job : jobs.values()) cancel(job);
		jobs.clear();
	}

	private void reconcile() {
		if (closed) return;
		LinkedHashMap<Source, Job> next = new LinkedHashMap<>();
		for (Target target : covers.values()) include(next, target.source);
		for (Target target : visible) include(next, target.source);
		if (!moving) for (Source source : nearby) include(next, source);
		for (Job job : jobs.values()) {
			if (!next.containsKey(job.source)) cancel(job);
		}
		jobs = next;
		for (Target target : covers.values()) show(target);
		for (Target target : visible) show(target);
		pump();
	}

	private void include(LinkedHashMap<Source, Job> next, Source source) {
		if (next.containsKey(source)) return;
		Job current = jobs.get(source);
		next.put(source, current != null ? current : new Job(source, memory.get(source)));
	}

	private void pump() {
		if (closed) return;
		ArrayList<Job> foreground = new ArrayList<>();
		for (Job job : jobs.values()) {
			if (job.stage != Stage.DONE && isForeground(job.source)) foreground.add(job);
		}
		Iterable<Job> eligible = foreground.isEmpty() ? jobs.values() : foreground;
		if (quickJob == null) {
			Job disk = find(eligible, Stage.DISK, false);
			Job job = disk != null ? disk : !moving ? find(eligible, Stage.DECODE, false) : null;
			if (job != null) start(job, false);
		}
		if (videoJob == null && !moving) {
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
		if (videoLane) videoJob = job;
		else quickJob = job;
		(videoLane ? videos : quick).execute(() -> {
			Bitmap bitmap = null;
			try {
				signal.throwIfCanceled();
				Source source = job.source;
				if (stage == Stage.DISK) {
					bitmap = CacheManager.getInstance().loadThumbnailExternal(job.diskKey, source.size);
				} else if (ContentResolver.SCHEME_FILE.equals(source.uri.getScheme())) {
					String path = source.uri.getPath();
					if (path != null) bitmap = FileHolder.obtain(new File(path)).readImageBitmap(source.size, true, false);
				} else {
					bitmap = AttachmentGalleryFragment.readContentThumbnail(context, source.uri, source.size, signal);
				}
				if (stage == Stage.DECODE && bitmap != null && job.diskKey != null && !signal.isCanceled()) {
					CacheManager.getInstance().storeThumbnailExternal(job.diskKey, bitmap);
				}
			} catch (IOException | RuntimeException | OutOfMemoryError ignored) {
				// An unavailable file keeps its placeholder. Other tiles continue.
			} finally {
				Bitmap result = bitmap;
				main.post(() -> complete(job, stage, signal, result, videoLane));
			}
		});
	}

	private void complete(Job job, Stage stage, CancellationSignal signal, Bitmap bitmap, boolean videoLane) {
		if (videoLane) videoJob = null;
		else quickJob = null;
		job.signal = null;
		if (closed) return;
		if (!signal.isCanceled() && jobs.get(job.source) == job) {
			job.bitmap = bitmap;
			job.stage = bitmap == null && stage == Stage.DISK ? Stage.DECODE : Stage.DONE;
			if (bitmap != null) {
				memory.put(job.source, bitmap);
				for (Target target : covers.values()) if (job.source.equals(target.source)) show(target);
				for (Target target : visible) if (job.source.equals(target.source)) show(target);
			}
		}
		pump();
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
		clearMemory();
		covers.clear();
		visible = List.of();
		nearby = List.of();
		quick.shutdownNow();
		videos.shutdownNow();
	}
}
