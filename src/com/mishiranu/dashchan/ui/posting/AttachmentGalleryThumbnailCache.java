package com.mishiranu.dashchan.ui.posting;

import android.app.ActivityManager;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.provider.MediaStore;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.DataRetention;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnails.Source;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Predicate;
import org.json.JSONArray;
import org.json.JSONException;

/** Process-wide RAM cache for the attachment picker, owned by the UI thread. */
public final class AttachmentGalleryThumbnailCache {
	static final int HOT_LIMIT = 32;
	static final int WINDOW_LIMIT = 64;
	private static final String STARTUP_SNAPSHOT = "attachment_gallery_hot_snapshot";
	private static final int MIB = 1024 * 1024;
	static final ExecutorService BACKGROUND = Executors.newSingleThreadExecutor(task -> new Thread(() -> {
		Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
		task.run();
	}, "AttachmentThumbnailBackground"));
	private record Key(Source source, Object session) {}

	private static AttachmentGalleryThumbnailCache instance;
	private final LinkedHashMap<Key, Bitmap> bitmaps = new LinkedHashMap<>(64, 0.75f, true);
	private final Map<Key, Long> savedTimes = new java.util.HashMap<>();
	private final Set<Source> hot = new HashSet<>();
	private final int budgetBytes;
	private int usedBytes, evicted;
	private volatile int warmGeneration;
	private int openPickers;
	private long diskCacheGeneration;
	private String warmedSnapshot;
	private PostingFragment warmOwner;

	private AttachmentGalleryThumbnailCache(int budgetBytes, long diskCacheGeneration) {
		this.budgetBytes = budgetBytes;
		this.diskCacheGeneration = diskCacheGeneration;
	}

	static AttachmentGalleryThumbnailCache get(Context context) {
		long diskCacheGeneration = CacheManager.getInstance().getAttachmentThumbnailCacheGeneration();
		if (instance == null) {
			var manager = context.getSystemService(ActivityManager.class);
			ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
			if (manager != null) manager.getMemoryInfo(info);
			long advertised = Build.VERSION.SDK_INT >= 34 ? info.advertisedMem : 0;
			int budgetMiB = manager != null && manager.isLowRamDevice() ? 32 : budgetMiB(advertised, info.totalMem);
			instance = new AttachmentGalleryThumbnailCache(budgetMiB * MIB, diskCacheGeneration);
		} else {
			instance.evictStale(diskCacheGeneration);
		}
		return instance;
	}

	static int budgetMiB(long advertised, long accessible) {
		// Prefer the advertised physical capacity. Kernel totals exclude reserved memory.
		long bytes = advertised > 0 ? advertised : accessible;
		if (bytes >= 15_000_000_000L) return 192;
		if (bytes >= 7_000_000_000L) return 160;
		return bytes <= 4_500_000_000L ? 32 : 80;
	}

	public static void onDiskCacheCleared() {
		if (instance != null) {
			instance.evictStale(CacheManager.getInstance().getAttachmentThumbnailCacheGeneration());
		}
	}

	public static boolean clearSavedWarmup() {
		onDiskCacheCleared();
		return Preferences.PREFERENCES.edit().remove(STARTUP_SNAPSHOT).commitChecked();
	}

	private void evictStale(long generation) {
		if (diskCacheGeneration != generation) {
			trim(0);
			cancelWarmup();
			warmedSnapshot = null;
			diskCacheGeneration = generation;
		}
	}

	private static Key key(Source source, Object session) {
		return new Key(source, source.hasPersistentIdentity() ? null : session);
	}

	Bitmap get(Source source, Object session) {
		Key key = key(source, session);
		Bitmap bitmap = bitmaps.get(key);
		if (bitmap != null && isExpired(savedTimes.getOrDefault(key, 0L))) {
			bitmaps.remove(key);
			savedTimes.remove(key);
			usedBytes -= bitmap.getAllocationByteCount();
			evicted++;
			return null;
		}
		return bitmap;
	}

	static boolean isExpired(long savedAt) {
		return DataRetention.get(DataRetention.Category.ATTACHMENT_THUMBNAILS)
				.isExpired(savedAt, System.currentTimeMillis());
	}

	long savedAt(Source source, Object session) {
		return savedTimes.getOrDefault(key(source, session), 0L);
	}

	void put(Source source, Object session, Bitmap bitmap, long savedAt) {
		int bytes = bitmap.getAllocationByteCount();
		if (bytes > budgetBytes || isExpired(savedAt)) return;
		Key key = key(source, session);
		Bitmap previous = bitmaps.put(key, bitmap);
		savedTimes.put(key, savedAt);
		usedBytes += bytes - (previous != null ? previous.getAllocationByteCount() : 0);
		trim(budgetBytes);
	}

	void clearMediaStore() {
		removeIf(key -> MediaStore.AUTHORITY.equals(key.source.uri().getAuthority()));
	}

	void closeSession(Object session) {
		removeIf(key -> key.session == session);
	}

	private void removeIf(Predicate<Key> condition) {
		Iterator<Map.Entry<Key, Bitmap>> iterator = bitmaps.entrySet().iterator();
		while (iterator.hasNext()) {
			var entry = iterator.next();
			if (condition.test(entry.getKey())) {
				usedBytes -= entry.getValue().getAllocationByteCount();
				savedTimes.remove(entry.getKey());
				iterator.remove();
				evicted++;
			}
		}
	}

	private void trim(int target) {
		if (usedBytes <= target) return;
		removeIf(key -> usedBytes > target && !hot.contains(key.source));
		if (usedBytes > target) removeIf(key -> usedBytes > target);
	}

	int maxBytes() { return budgetBytes; }
	int usedBytes() { return usedBytes; }

	String diagnosticState() {
		int hotCount = 0;
		for (Source source : hot) if (bitmaps.containsKey(key(source, null))) hotCount++;
		return " ram_limit_bytes=" + budgetBytes + " ram_used_bytes=" + usedBytes
				+ " ram_profile_mib=" + budgetBytes / MIB + " ram_count=" + bitmaps.size()
				+ " ram_hot=" + hotCount + " ram_evicted=" + evicted;
	}

	static boolean isStartupAlbum(String album, String folder) {
		var start = Preferences.getAttachmentGalleryStart();
		String target = switch (start) {
			case ALL_MEDIA -> null;
			case DOWNLOADS -> AttachmentGalleryAlbums.DOWNLOADS;
			case LAST_ALBUM -> Preferences.getAttachmentGalleryLastAlbum();
		};
		String targetFolder = start == Preferences.AttachmentGalleryStart.LAST_ALBUM
				&& AttachmentGalleryAlbums.DOWNLOADS.equals(target)
				&& Preferences.getAttachmentGalleryDownloadsView() == Preferences.AttachmentGalleryDownloadsView.FOLDERS
				? Preferences.getAttachmentGalleryLastDownloadsFolder() : null;
		return (!AttachmentGalleryAlbums.CACHED_MEDIA.equals(target) || Preferences.isAttachmentGalleryCachedMediaEnabled())
				&& Objects.equals(target, album) && Objects.equals(targetFolder, folder);
	}

	void rememberHotSet(String album, String folder, List<Source> sources) {
		if (!isStartupAlbum(album, folder)) return;
		boolean persistent = !com.mishiranu.dashchan.content.security.ProfileVault.enabled() && DataRetention.get(DataRetention.Category.ATTACHMENT_THUMBNAILS) == DataRetention.Mode.DEFAULT;
		JSONArray entries = persistent ? new JSONArray() : null;
		hot.clear();
		for (Source source : sources) {
			if (!source.hasPersistentIdentity()) continue;
			hot.add(source);
			if (persistent) {
				entries.put(new JSONArray().put(source.uri().toString()).put(source.size()).put(source.modified())
						.put(source.revision()).put(source.length()).put(source.video())
						.put(source.cachedThumbnail() != null ? source.cachedThumbnail().toString() : org.json.JSONObject.NULL));
			}
		}
		warmedSnapshot = null;
		if (!persistent) return;
		JSONArray state = new JSONArray().put(album).put(folder).put(entries);
		String snapshot = state.toString();
		if (!snapshot.equals(Preferences.PREFERENCES.getString(STARTUP_SNAPSHOT, null))) {
			Preferences.PREFERENCES.editAsync().put(STARTUP_SNAPSHOT, snapshot).close();
		}
	}

	static void warmPosting(Context context, PostingFragment owner) {
		if (!Preferences.isAttachmentGalleryEnabled()
				|| DataRetention.get(DataRetention.Category.ATTACHMENT_THUMBNAILS) != DataRetention.Mode.DEFAULT) return;
		String snapshot = Preferences.PREFERENCES.getString(STARTUP_SNAPSHOT, null);
		if (snapshot == null) return;
		AttachmentGalleryThumbnailCache cache = get(context);
		if (cache.openPickers != 0 || owner == cache.warmOwner
				|| cache.warmOwner == null && snapshot.equals(cache.warmedSnapshot)) return;
		try {
			JSONArray state = new JSONArray(snapshot);
			String album = state.isNull(0) ? null : state.getString(0);
			String folder = state.isNull(1) ? null : state.getString(1);
			if (!isStartupAlbum(album, folder)) return;
			JSONArray entries = state.getJSONArray(2);
			List<Source> sources = new ArrayList<>();
			for (int i = 0; i < Math.min(entries.length(), HOT_LIMIT); i++) {
				JSONArray entry = entries.getJSONArray(i);
				Source source = new Source(Uri.parse(entry.getString(0)), entry.getInt(1), entry.getLong(2),
						entry.getLong(3), entry.getLong(4), entry.getBoolean(5),
						entry.isNull(6) ? null : Uri.parse(entry.getString(6)));
				if (source.size() > 0 && source.hasPersistentIdentity()) sources.add(source);
			}
			cache.warmedSnapshot = snapshot;
			cache.hot.clear();
			cache.hot.addAll(sources);
			cache.warmOwner = owner;
			long capture = PostingFormDiagnostics.isRecording() ? PostingFormDiagnostics.captureId() : 0;
			cache.warmNext(sources, 0, ++cache.warmGeneration, capture, 0);
		} catch (JSONException ignored) {
			cache.warmedSnapshot = snapshot;
		}
	}

	private void warmNext(List<Source> sources, int index, int generation, long capture, int loaded) {
		if (generation != warmGeneration) return;
		while (index < sources.size() && get(sources.get(index), null) != null) index++;
		if (index == sources.size()) {
			warmOwner = null;
			PostingFormDiagnostics.recordAttachmentGallery(capture, "thumbnail_priority priority=low event=posting_warm"
					+ " total=" + sources.size() + " disk_loaded=" + loaded + diagnosticState());
			return;
		}
		int next = index + 1;
		Source source = sources.get(index);
		BACKGROUND.execute(() -> {
			if (generation != warmGeneration) return;
			long start = SystemClock.elapsedRealtime();
			Bitmap bitmap;
			long[] savedAt = {System.currentTimeMillis()};
			try {
				bitmap = CacheManager.getInstance().loadThumbnailExternal(source.diskKey(), source.size(), null, time -> savedAt[0] = time);
			} catch (RuntimeException | OutOfMemoryError ignored) {
				bitmap = null;
			}
			Bitmap result = bitmap;
			long elapsed = SystemClock.elapsedRealtime() - start;
			ConcurrentUtils.HANDLER.post(() -> {
				if (generation != warmGeneration) {
					if (result != null) result.recycle();
					return;
				}
				if (result != null) put(source, null, result, savedAt[0]);
				PostingFormDiagnostics.recordGalleryPriority(capture, AttachmentGalleryThumbnailDiagnostics.Priority.LOW,
						result != null ? AttachmentGalleryThumbnailDiagnostics.PriorityStats.Source.DISK
								: AttachmentGalleryThumbnailDiagnostics.PriorityStats.Source.DISK_MISS, elapsed);
				warmNext(sources, next, generation, capture, loaded + (result != null ? 1 : 0));
			});
		});
	}

	void cancelWarmup() {
		if (warmOwner != null) {
			warmOwner = null;
			warmedSnapshot = null;
		}
		warmGeneration++;
	}

	void galleryOpened() {
		openPickers++;
		cancelWarmup();
	}

	void galleryClosed() {
		openPickers--;
	}

	static void stopPostingWarmup(PostingFragment owner) {
		if (instance != null && instance.warmOwner == owner) instance.cancelWarmup();
	}

	// Match the existing image loader's memory-pressure handling.
	@SuppressWarnings("deprecation")
	public static void onTrimMemory(int level) {
		if (instance == null) return;
		int before = instance.usedBytes;
		if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
				level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
			instance.cancelWarmup();
			instance.warmedSnapshot = null;
			instance.trim(0);
		} else if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
				level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
			instance.cancelWarmup();
			instance.warmedSnapshot = null;
			instance.trim(instance.budgetBytes / 2);
		}
		AttachmentGalleryThumbnailDiagnostics.cacheEvent("thumbnail_ram event=trim level=" + level
				+ " before_bytes=" + before + instance.diagnosticState());
	}
}
