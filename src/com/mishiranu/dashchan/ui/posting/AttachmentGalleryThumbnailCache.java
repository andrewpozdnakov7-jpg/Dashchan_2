package com.mishiranu.dashchan.ui.posting;

import android.app.ActivityManager;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.graphics.Bitmap;
import android.provider.MediaStore;
import android.util.LruCache;
import com.mishiranu.dashchan.content.CacheManager;
import java.util.function.Predicate;

/** Process-wide RAM cache for the attachment picker, owned by the UI thread. */
public final class AttachmentGalleryThumbnailCache {
	private record Key(AttachmentGalleryThumbnails.Source source, Object session) {}

	private static AttachmentGalleryThumbnailCache instance;
	private final LruCache<Key, Bitmap> bitmaps;
	private long diskCacheGeneration;

	private AttachmentGalleryThumbnailCache(int budgetBytes, long diskCacheGeneration) {
		this.diskCacheGeneration = diskCacheGeneration;
		bitmaps = new LruCache<>(budgetBytes) {
			@Override protected int sizeOf(Key key, Bitmap bitmap) { return bitmap.getAllocationByteCount(); }
		};
	}

	static AttachmentGalleryThumbnailCache get(Context context) {
		long diskCacheGeneration = CacheManager.getInstance().getAttachmentThumbnailCacheGeneration();
		if (instance == null) {
			var manager = context.getSystemService(ActivityManager.class);
			// The same budget calculation as Telegram's image cache, using Android's normal memory class.
			int memoryClass = manager != null ? manager.getMemoryClass() : 0;
			int budgetMiB = memoryClass > 0 ? Math.min(memoryClass >= 192 ? 30 : 15, memoryClass / 7) : 8;
			instance = new AttachmentGalleryThumbnailCache(Math.max(1, budgetMiB) * 1024 * 1024, diskCacheGeneration);
		} else {
			instance.evictStale(diskCacheGeneration);
		}
		return instance;
	}

	public static void onDiskCacheCleared() {
		if (instance != null) {
			instance.evictStale(CacheManager.getInstance().getAttachmentThumbnailCacheGeneration());
		}
	}

	private void evictStale(long generation) {
		if (diskCacheGeneration != generation) {
			bitmaps.evictAll();
			diskCacheGeneration = generation;
		}
	}

	private static Key key(AttachmentGalleryThumbnails.Source source, Object session) {
		return new Key(source, source.hasPersistentIdentity() ? null : session);
	}

	Bitmap get(AttachmentGalleryThumbnails.Source source, Object session) {
		return bitmaps.get(key(source, session));
	}

	void put(AttachmentGalleryThumbnails.Source source, Object session, Bitmap bitmap) {
		bitmaps.put(key(source, session), bitmap);
	}

	void clearMediaStore() {
		removeIf(key -> MediaStore.AUTHORITY.equals(key.source.uri().getAuthority()));
	}

	void closeSession(Object session) {
		removeIf(key -> key.session == session);
	}

	private void removeIf(Predicate<Key> condition) {
		for (Key key : bitmaps.snapshot().keySet()) if (condition.test(key)) bitmaps.remove(key);
	}

	int maxBytes() { return bitmaps.maxSize(); }

	// Match the existing image loader's memory-pressure handling.
	@SuppressWarnings("deprecation")
	public static void onTrimMemory(int level) {
		if (instance == null) return;
		if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
				level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
			instance.bitmaps.evictAll();
		} else if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
				level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
			instance.bitmaps.trimToSize(instance.bitmaps.maxSize() / 2);
		}
	}
}
