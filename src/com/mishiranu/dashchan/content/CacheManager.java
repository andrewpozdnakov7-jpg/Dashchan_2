package com.mishiranu.dashchan.content;

import com.mishiranu.dashchan.content.security.ProfileVault;
import com.mishiranu.dashchan.content.security.VaultStreams;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Environment;
import android.os.SystemClock;
import android.util.Pair;
import androidx.annotation.NonNull;
import chan.content.Chan;
import chan.content.ChanResourceAccess;
import chan.util.StringUtils;
import com.mishiranu.dashchan.util.AndroidUtils;
import com.mishiranu.dashchan.util.CacheDirectory;
import com.mishiranu.dashchan.util.Hasher;
import com.mishiranu.dashchan.util.LruCache;
import com.mishiranu.dashchan.util.MimeTypes;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

public class CacheManager implements Runnable {
	public static final String ATTACHMENT_THUMBNAIL_PREFIX = "attachment-v1-";

	private static final int MAX_THUMBNAILS_PART = 1;
	private static final int MAX_MEDIA_PART = 4;

	private static final float TRIM_FACTOR = 0.3f;

	private static final CacheManager INSTANCE = new CacheManager();

	public static CacheManager getInstance() {
		return INSTANCE;
	}

	private CacheManager() {
		if (MainApplication.getInstance().isMainProcess()) {
			removeExpiredShareFiles(getExternalTempDirectory());
			removeExpiredShareFiles(FileProvider.getSharedAttachmentDirectory());
			Preferences.PREFERENCES.register(retentionListener);
			syncCache();
			IntentFilter intentFilter = new IntentFilter(Intent.ACTION_MEDIA_MOUNTED);
			intentFilter.addDataScheme("file");
			AndroidUtils.registerSystemReceiver(MainApplication.getInstance(),
					AndroidUtils.createReceiver((r, c, i) -> {
						synchronized (directoryLocker) {
							externalCacheDirectory = null;
							externalTempDirectory = null;
							thumbnailsWriteDirectory = null;
							mediaWriteDirectory = null;
						}
						syncCache();
					}), intentFilter);
			new Thread(this, "CacheManagerWorker").start();
		}
	}

	private final LinkedBlockingQueue<CacheItem> cacheItemsToDelete = new LinkedBlockingQueue<>();

	@Override
	public void run() {
		while (true) {
			CacheItem cacheItem;
			try {
				cacheItem = cacheItemsToDelete.take();
			} catch (InterruptedException e) {
				return;
			}
			File file = cacheItem.file;
			LinkedHashMap<String, CacheItem> items = getCacheItems(cacheItem.type);
			synchronized (items) {
				// An eviction queued before a replacement/scan must not delete the replacement.
				boolean exists = file.exists();
				if (exists && (file.length() != cacheItem.length
						|| file.lastModified() != cacheItem.lastModified)) continue;
				if (cacheItem.type == CacheItem.Type.MEDIA
						&& (mediaInUse.containsValue(file) || mediaWrites.contains(file))) {
					if (exists && !mediaWrites.contains(file) && !items.containsKey(cacheItem.key)) {
						items.put(cacheItem.key, cacheItem);
						modifyCacheSize(cacheItem.type, file, cacheItem.length);
						getCacheScan(cacheItem.type).record(cacheItem.key, cacheItem);
					}
					continue;
				}
				boolean deleted = exists && file.delete();
				if (!exists || deleted) {
					if (deleted && cacheItem.type == CacheItem.Type.THUMBNAILS && isAttachmentThumbnail(cacheItem)) {
						attachmentPngRemoved.incrementAndGet();
					}
					CacheItem removed = items.remove(cacheItem.key);
					if (removed != null) modifyCacheSize(removed.type, removed.file, -removed.length);
					getCacheScan(cacheItem.type).record(cacheItem.key, null);
				}
			}
		}
	}

	private volatile CountDownLatch cacheBuildingLatch;
	private volatile boolean cacheScanFailed;
	private final Object scanLock = new Object();

	private static class CacheItem {
		public enum Type {
			THUMBNAILS("thumbnails"), MEDIA("media");

			final String directoryName;

			Type(String directoryName) { this.directoryName = directoryName; }
		}

		public final File file;
		public final String key;
		public final long length;
		public long lastModified;
		public final Type type;

		public CacheItem(File file, Type type) {
			this.file = file;
			key = cacheKey(file);
			length = file.length();
			lastModified = file.lastModified();
			this.type = type;
		}

		@NonNull
		@Override
		public String toString() {
			return "CacheItem [\"" + file.getName() + "\", " + length + "]";
		}

		@Override
		public boolean equals(Object o) {
			if (o == this) {
				return true;
			}
			if (o instanceof CacheItem) {
				CacheItem co = (CacheItem) o;
				return type == co.type && key.equals(co.key);
			}
			return false;
		}

		@Override
		public int hashCode() {
			int prime = 31;
			int result = 1;
			result = prime * result + type.hashCode();
			result = prime * result + key.hashCode();
			return result;
		}
	}

	private static String cacheKey(File file) {
		return file.getParent() + File.separator + file.getName().toLowerCase(Locale.US);
	}

	private static final Comparator<CacheItem> SORT_BY_DATE_COMPARATOR =
			(lhs, rhs) -> ((Long) lhs.lastModified).compareTo(rhs.lastModified);

	private final LinkedHashMap<String, CacheItem> thumbnailsCache = new LinkedHashMap<>();
	private final LinkedHashMap<String, CacheItem> mediaCache = new LinkedHashMap<>();
	private final CacheScanChanges<CacheItem> thumbnailsScan = new CacheScanChanges<>();
	private final CacheScanChanges<CacheItem> mediaScan = new CacheScanChanges<>();

	private volatile long thumbnailsCacheSize;
	private volatile long attachmentThumbnailsCacheSize;
	private final AtomicLong attachmentPngWritten = new AtomicLong();
	private final AtomicLong attachmentPngRemoved = new AtomicLong();
	private final AtomicLong attachmentPngWriteFailed = new AtomicLong();
	private final AtomicLong attachmentPngClearFailed = new AtomicLong();
	private volatile long thumbnailCacheGeneration;
	private volatile long attachmentThumbnailCacheGeneration;
	private volatile long mediaCacheSize;

	private void fillCache(LinkedHashMap<String, CacheItem> cacheItems, CacheItem.Type type)
			throws IOException {
		File writeDirectory = getWritableCacheDirectory(type);
		ArrayList<CacheItem> cacheItemsList = new ArrayList<>();
		boolean scanned = false;
		for (File directory : getCacheDirectories(type)) {
			File[] files = directory.listFiles();
			if (files == null) {
				if (directory.equals(writeDirectory)) throw new IOException("Cache directory scan failed");
				continue;
			}
			scanned = true;
			for (File file : files) {
				if (type == CacheItem.Type.MEDIA) {
					if (ProfileVault.enabled() && file.getName().endsWith(".part")) continue;
					if (file.getName().endsWith(".incomplete")) {
						String name = file.getName();
						File destination = new File(file.getParentFile(), name.substring(0, name.length() - ".incomplete".length()));
						synchronized (mediaCache) {
							if (!mediaWrites.contains(destination) && incompleteMarker(destination).exists()
									&& (!destination.exists() || destination.delete())) file.delete();
						}
						continue;
					}
					if (incompleteMarker(file).exists() || isMediaWriteActive(file)) continue;
				}
				if (file.isFile()) cacheItemsList.add(new CacheItem(file, type));
			}
		}
		if (!scanned) throw new IOException("Cache directory unavailable");
		Collections.sort(cacheItemsList, SORT_BY_DATE_COMPARATOR);
		for (CacheItem cacheItem : cacheItemsList) {
			cacheItems.put(cacheItem.key, cacheItem);
		}
	}

	/** Offline conversion. Never touch the public download tree here. */
	public void protectCache() throws IOException {
		if (!ProfileVault.enabled() || !ProfileVault.migrating()) throw new IOException("No migration in progress");
		synchronized (directoryLocker) { mediaWriteDirectory = null; thumbnailsWriteDirectory = null; }
		synchronized (mediaCache) { if (!mediaWrites.isEmpty()) throw new IOException("Pending downloads"); }
		for (CacheItem.Type type : CacheItem.Type.values()) {
			File dest = getWritableCacheDirectory(type);
			if (dest == null) throw new IOException("No protected storage");
			for (File root : new File[] {getInternalCacheDirectory(), getExternalCacheDirectory()}) {
				if (root == null) continue;
				File dir = new File(root, type.directoryName);
				if (!dir.exists()) continue;
				File[] files = dir.listFiles();
				if (files == null) throw new IOException("Unavailable old cache");
				for (File source : files) {
					ProfileVault.migrationId();
					if (!source.isFile() || Files.isSymbolicLink(source.toPath())) continue;
					if (source.getName().endsWith(".incomplete")) {
						String n = source.getName();
						File partial = new File(dir, n.substring(0, n.length() - ".incomplete".length()));
						if (partial.isFile() && !partial.delete()) throw new IOException("Incomplete download");
					}
					if (source.getName().endsWith(".part") || source.getName().endsWith(".incomplete")
							|| type == CacheItem.Type.MEDIA && incompleteMarker(source).exists()) {
						if (!source.delete() && source.exists()) throw new IOException("Incomplete cache file");
						continue;
					}
					VaultStreams.migrateMedia(source, new File(dest, source.getName()));
				}
			}
		}
		if (!CachedMediaThumbnailIndex.clear()
				|| !com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailCache.clearSavedWarmup())
			throw new IOException("Thumbnail index unavailable");
		com.mishiranu.dashchan.ui.gallery.GalleryRestoreStore.clearBeforeProtection();
		syncCache();
	}

	private void syncCache() {
		final CountDownLatch latch = new CountDownLatch(1);
		final long thumbnailsToken;
		final long mediaToken;
		synchronized (scanLock) {
			cacheBuildingLatch = latch;
			cacheScanFailed = false;
			synchronized (thumbnailsCache) { thumbnailsToken = thumbnailsScan.begin(); }
			synchronized (mediaCache) { mediaToken = mediaScan.begin(); }
		}
		new Thread(() -> {
			boolean success = false;
			try {
				// No shared index lock during directory traversal, stat calls or sorting.
				LinkedHashMap<String, CacheItem> thumbnails = new LinkedHashMap<>();
				LinkedHashMap<String, CacheItem> media = new LinkedHashMap<>();
				fillCache(thumbnails, CacheItem.Type.THUMBNAILS);
				fillCache(media, CacheItem.Type.MEDIA);
				synchronized (scanLock) {
					if (cacheBuildingLatch == latch) {
						synchronized (thumbnailsCache) {
							thumbnailsScan.merge(thumbnailsToken, thumbnails);
							thumbnailsCache.clear();
							thumbnailsCache.putAll(thumbnails);
							updateThumbnailsCacheSizes();
						}
						synchronized (mediaCache) {
							mediaScan.merge(mediaToken, media);
							mediaCache.clear();
							mediaCache.putAll(media);
							mediaCacheSize = sumCacheSize(mediaCache);
						}
						success = true;
					}
				}
			} catch (IOException | RuntimeException e) {
				android.util.Log.w("CacheManager", "cache_index_failed " + e.getClass().getSimpleName());
			} finally {
				synchronized (scanLock) {
					if (cacheBuildingLatch == latch && !success) {
						cacheScanFailed = true;
						synchronized (thumbnailsCache) { thumbnailsScan.fail(thumbnailsToken); }
						synchronized (mediaCache) { mediaScan.fail(mediaToken); }
					}
					latch.countDown();
				}
			}
			if (success) {
				expireThumbnails();
				expireMedia();
				cleanupAsync(true, true);
			}
		}, "CacheIndexScan").start();
	}

	private static long sumCacheSize(LinkedHashMap<String, CacheItem> items) {
		long size = 0;
		for (CacheItem item : items.values()) size += item.length;
		return size;
	}

	private static boolean isAttachmentThumbnail(CacheItem item) {
		return item.file.getName().startsWith(ATTACHMENT_THUMBNAIL_PREFIX);
	}

	private static DataRetention.Mode thumbnailRetention(String key) {
		return DataRetention.get(key != null && key.startsWith(ATTACHMENT_THUMBNAIL_PREFIX)
				? DataRetention.Category.ATTACHMENT_THUMBNAILS : DataRetention.Category.MEDIA_THUMBNAILS);
	}

	public boolean canStoreThumbnailExternal(String key) {
		return thumbnailRetention(key).usesDisk();
	}

	private final RetentionExpiry thumbnailExpiry = new RetentionExpiry(this::refreshThumbnailRetention);
	private final RetentionExpiry mediaExpiry = new RetentionExpiry(this::refreshMediaRetention);
	private final java.util.WeakHashMap<Object, File> mediaInUse = new java.util.WeakHashMap<>();
	private final java.util.HashSet<File> mediaWrites = new java.util.HashSet<>();

	private static File incompleteMarker(File file) {
		return new File(file.getParentFile(), file.getName() + ".incomplete");
	}

	public boolean beginMediaWrite(File file) {
		return beginMediaWrite(file, false);
	}

	public boolean beginMediaWrite(File file, boolean skipReadable) {
		if (file == null || ProfileVault.enabled() && (!VaultStreams.protectedFile(file)
				|| !ProfileVault.available() || ProfileVault.mediaBlocked())) return false;
		synchronized (mediaCache) {
			if ((skipReadable && isMediaReadable(file)) || !mediaWrites.add(file)) return false;
			try {
				File marker = incompleteMarker(file);
				if (!marker.isFile() && !marker.createNewFile()) throw new IOException("Cache write marker unavailable");
				validateNewCachedFile(file, CacheItem.Type.MEDIA, false);
				return true;
			} catch (IOException | RuntimeException e) {
				mediaWrites.remove(file);
				return false;
			}
		}
	}

	public void finishMediaWrite(File file, boolean success) {
		synchronized (mediaCache) {
			if (!mediaWrites.remove(file)) return;
			File marker = incompleteMarker(file);
			// Failed writes that still exist stay marked incomplete until a later scan removes them.
			if ((success || !file.exists()) && marker.exists() && !marker.delete()) success = false;
			validateNewCachedFile(file, CacheItem.Type.MEDIA, success);
		}
	}

	private boolean isMediaWriteActive(File file) {
		synchronized (mediaCache) {
			return mediaWrites.contains(file);
		}
	}

	public boolean isOwnedMedia(File file) {
		if (file == null) return false;
		if (ProfileVault.enabled() && !VaultStreams.protectedFile(file)) {
			File parent = file.getParentFile();
			return parent != null && (parent.equals(CacheDirectory.child(getInternalCacheDirectory(), "media"))
					|| parent.equals(CacheDirectory.child(getExternalCacheDirectory(), "media")));
		}
		return getCacheDirectories(CacheItem.Type.MEDIA).contains(file.getParentFile());
	}

	/** Read eligibility independent of the deferred cache sweep and writable destination. */
	public boolean isMediaReadable(File file) {
		if (file == null || !file.isFile()) return false;
		if (ProfileVault.enabled() && (!ProfileVault.available() || ProfileVault.mediaBlocked())) return false;
		if (!isOwnedMedia(file)) return true;
		if (ProfileVault.enabled() && !VaultStreams.protectedFile(file)) return false;
		synchronized (mediaCache) {
			return isMediaReadableAt(file, DataRetention.get(DataRetention.Category.MEDIA), System.currentTimeMillis());
		}
	}

	boolean isMediaReadableAt(File file, DataRetention.Mode mode, long now) {
		if (file == null || !file.isFile()) return false;
		if (ProfileVault.enabled() && (!ProfileVault.available() || ProfileVault.mediaBlocked())) return false;
		if (!isOwnedMedia(file)) return true;
		if (ProfileVault.enabled() && !VaultStreams.protectedFile(file)) return false;
		synchronized (mediaCache) {
			if (mediaWrites.contains(file) || incompleteMarker(file).exists()
					|| file.getName().endsWith(".part") || file.getName().endsWith(".incomplete")) return false;
			if (!mode.hasExpiration()) return true;
			CacheItem item = mediaCache.get(cacheKey(file));
			return item != null && item.length == file.length() && item.lastModified == file.lastModified()
					&& !mode.isExpired(item.lastModified, now);
		}
	}

	/** Acquire a new local-media viewing session without a gap between validation and retention. */
	public boolean retainReadableMedia(Object owner, File file) {
		synchronized (mediaCache) {
			boolean readable = isMediaReadable(file);
			retainMedia(owner, readable ? file : null);
			return readable;
		}
	}

	/** A viewer may continue using its current file until it leaves the screen. */
	public void retainMedia(Object owner, File file) {
		synchronized (mediaCache) {
			File previous = file != null ? mediaInUse.put(owner, file) : mediaInUse.remove(owner);
			if (previous != null && !previous.equals(file)
					&& DataRetention.get(DataRetention.Category.MEDIA).hasExpiration()) {
				mediaExpiry.schedule(System.currentTimeMillis());
			}
			if (previous != null && !previous.equals(file)) cleanupAsync(false, true);
		}
	}

	void refreshMediaRetention() {
		com.mishiranu.dashchan.util.ConcurrentUtils.PARALLEL_EXECUTOR.execute(this::expireMedia);
	}

	private void expireMedia() {
		long now = System.currentTimeMillis();
		long deadline = Long.MAX_VALUE;
		ArrayList<CacheItem> expired = new ArrayList<>();
		DataRetention.Mode mode = DataRetention.get(DataRetention.Category.MEDIA);
		boolean unindexed;
		synchronized (mediaCache) {
			if (!mode.hasExpiration() || mediaScan.isBuilding()) return;
			unindexed = cacheScanFailed;
			if (!unindexed) for (CacheItem item : mediaCache.values()) {
				if (mediaInUse.containsValue(item.file) || mediaWrites.contains(item.file)) continue;
				if (mode.isExpired(item.lastModified, now)) expired.add(item);
				else deadline = Math.min(deadline, item.lastModified + mode.lifetimeMillis);
			}
		}
		if (unindexed) {
			expireUnindexedMedia(now, mode);
			return;
		}
		for (CacheItem item : expired) {
			if (!discardExpiredMedia(item.file)) deadline = Math.min(deadline, now + 60_000L);
		}
		mediaExpiry.schedule(deadline);
	}

	// A failed full scan must not suspend the user's expiration policy indefinitely.
	private void expireUnindexedMedia(long now, DataRetention.Mode mode) {
		long deadline = Long.MAX_VALUE;
		for (File directory : getCacheDirectories(CacheItem.Type.MEDIA)) {
			File[] files = directory.listFiles();
			if (files == null) { deadline = Math.min(deadline, now + 60_000L); continue; }
			for (File file : files) {
				if (!file.isFile()) continue;
				synchronized (mediaCache) {
					if (mediaInUse.containsValue(file) || mediaWrites.contains(file)
							|| file.getName().endsWith(".incomplete")) continue;
				}
				long modified = file.lastModified();
				if (mode.isExpired(modified, now)) {
					if (!discardExpiredMedia(file)) deadline = Math.min(deadline, now + 60_000L);
				} else deadline = Math.min(deadline, modified + mode.lifetimeMillis);
			}
		}
		mediaExpiry.schedule(deadline);
	}

	// A caller that needs the destination immediately must not reuse expired bytes.
	// Only completed cache entries are eligible; in-progress transfers use the existing path.
	private boolean discardExpiredMedia(File file) {
		DataRetention.Mode mode = DataRetention.get(DataRetention.Category.MEDIA);
		if (file == null || !mode.hasExpiration()) return true;
		synchronized (mediaCache) {
			mode = DataRetention.get(DataRetention.Category.MEDIA);
			if (mediaInUse.containsValue(file) || mediaWrites.contains(file)) return true;
			CacheItem item = mediaCache.get(cacheKey(file));
			long modified = item != null ? item.lastModified : file.lastModified();
			if (!mode.isExpired(modified, System.currentTimeMillis())) return true;
			if (file.exists() && !file.delete()) return false;
			validateNewCachedFile(file, CacheItem.Type.MEDIA, false);
			return true;
		}
	}

	void refreshThumbnailRetention() {
		com.mishiranu.dashchan.util.ConcurrentUtils.PARALLEL_EXECUTOR.execute(this::expireThumbnails);
	}

	private final com.mishiranu.dashchan.util.SharedPreferences.Listener retentionListener = key -> {
		if (DataRetention.isPolicyKey(DataRetention.Category.MEDIA, key)) {
			mediaExpiry.cancel();
			refreshMediaRetention();
		}
		boolean thumbnails = DataRetention.isPolicyKey(DataRetention.Category.MEDIA_THUMBNAILS, key);
		boolean attachments = DataRetention.isPolicyKey(DataRetention.Category.ATTACHMENT_THUMBNAILS, key);
		if (thumbnails || attachments) {
			synchronized (thumbnailsCache) {
				if (thumbnails) thumbnailCacheGeneration++;
				if (attachments) attachmentThumbnailCacheGeneration++;
			}
			thumbnailExpiry.cancel();
			refreshThumbnailRetention();
		}
	};

	/** Reuse the completed-file index and the normal eviction worker. No periodic polling. */
	private void expireThumbnails() {
		long now = System.currentTimeMillis();
		long deadline = Long.MAX_VALUE;
		ArrayList<CacheItem> expired = new ArrayList<>();
		synchronized (thumbnailsCache) {
			DataRetention.Mode media = DataRetention.get(DataRetention.Category.MEDIA_THUMBNAILS);
			DataRetention.Mode attachments = DataRetention.get(DataRetention.Category.ATTACHMENT_THUMBNAILS);
			if (!media.hasExpiration() && !attachments.hasExpiration()) return;
			if (thumbnailsScan.isBuilding() || cacheScanFailed) return;
			Iterator<CacheItem> iterator = thumbnailsCache.values().iterator();
			while (iterator.hasNext()) {
				CacheItem item = iterator.next();
				DataRetention.Mode mode = isAttachmentThumbnail(item) ? attachments : media;
				if (mode.isExpired(item.lastModified, now)) {
					iterator.remove();
					modifyCacheSize(item.type, item.file, -item.length);
					expired.add(item);
				} else if (mode.hasExpiration()) {
					deadline = Math.min(deadline, item.lastModified + mode.lifetimeMillis);
				}
			}
		}
		cacheItemsToDelete.addAll(expired);
		thumbnailExpiry.schedule(deadline);
	}

	private void updateThumbnailsCacheSizes() {
		long regular = 0, attachments = 0;
		for (CacheItem item : thumbnailsCache.values()) {
			if (isAttachmentThumbnail(item)) attachments += item.length;
			else regular += item.length;
		}
		thumbnailsCacheSize = regular;
		attachmentThumbnailsCacheSize = attachments;
	}

	public void trimAttachmentThumbnailsCache() {
		cleanupAsync(true, false);
	}

	private void cleanupAsync(boolean thumbnails, boolean media) {
		int maxCache = MAX_THUMBNAILS_PART + MAX_MEDIA_PART;
		long maxCacheSize = Preferences.getCacheSize() * 1000L * 1000L;
		ArrayList<CacheItem> cleanupCacheItems = null;
		if (thumbnails) {
			synchronized (thumbnailsCache) {
				long maxSize = MAX_THUMBNAILS_PART * maxCacheSize / maxCache;
				long attachmentMaxSize = Preferences.getAttachmentThumbnailsCacheSize() * 1000L * 1000L;
				if (!thumbnailsScan.isBuilding() && !cacheScanFailed) {
					if (thumbnailsCacheSize > maxSize) {
						cleanupCacheItems = new ArrayList<>();
						obtainCacheItemsToCleanup(cleanupCacheItems, thumbnailsCache, thumbnailsCacheSize,
								maxSize, item -> !isAttachmentThumbnail(item));
					}
					if (attachmentThumbnailsCacheSize > attachmentMaxSize) {
						if (cleanupCacheItems == null) cleanupCacheItems = new ArrayList<>();
						obtainCacheItemsToCleanup(cleanupCacheItems, thumbnailsCache, attachmentThumbnailsCacheSize,
								attachmentMaxSize, CacheManager::isAttachmentThumbnail);
					}
				}
			}
		}
		if (media) {
			synchronized (mediaCache) {
				long maxSize = MAX_MEDIA_PART * maxCacheSize / maxCache;
				if (!mediaScan.isBuilding() && !cacheScanFailed && mediaCacheSize > maxSize) {
					if (cleanupCacheItems == null) {
						cleanupCacheItems = new ArrayList<>();
					}
					obtainCacheItemsToCleanup(cleanupCacheItems, mediaCache,
							mediaCacheSize, maxSize, item -> !mediaInUse.containsValue(item.file) && !mediaWrites.contains(item.file));
				}
			}
		}
		if (cleanupCacheItems != null && cleanupCacheItems.size() > 0) {
			// Start handling
			cacheItemsToDelete.addAll(cleanupCacheItems);
		}
	}

	private void obtainCacheItemsToCleanup(ArrayList<CacheItem> cleanupCacheItems,
			LinkedHashMap<String, CacheItem> cacheItems, long size, long maxSize, DeleteCondition deleteCondition) {
		long trimAmount = (long) (TRIM_FACTOR * maxSize);
		long deleteAmount = size - maxSize + trimAmount;
		Iterator<CacheItem> iterator = cacheItems.values().iterator();
		while (iterator.hasNext() && deleteAmount > 0) {
			CacheItem cacheItem = iterator.next();
			if (deleteCondition == null || deleteCondition.allowDeleteCacheItem(cacheItem)) {
				deleteAmount -= cacheItem.length;
				modifyCacheSize(cacheItem.type, cacheItem.file, -cacheItem.length);
				iterator.remove();
				cleanupCacheItems.add(cacheItem);
			}
		}
	}

	private interface DeleteCondition {
		boolean allowDeleteCacheItem(CacheItem cacheItem);
	}

	// Only the explicit background cache-clearing task may wait for a complete index.
	private void awaitCacheScanForErase() throws InterruptedException {
		if (com.mishiranu.dashchan.util.ConcurrentUtils.isMain()) {
			throw new IllegalStateException("Cache clearing must run off the UI thread");
		}
		while (true) {
			CountDownLatch latch = cacheBuildingLatch;
			if (latch != null) latch.await();
			if (latch == cacheBuildingLatch) return;
		}
	}

	private CacheScanChanges<CacheItem> getCacheScan(CacheItem.Type type) {
		return type == CacheItem.Type.THUMBNAILS ? thumbnailsScan : mediaScan;
	}

	private LinkedHashMap<String, CacheItem> getCacheItems(CacheItem.Type type) {
		switch (type) {
			case THUMBNAILS: {
				return thumbnailsCache;
			}
			case MEDIA: {
				return mediaCache;
			}
		}
		throw new RuntimeException("Unknown cache type");
	}

	private void modifyCacheSize(CacheItem.Type type, File file, long lengthDelta) {
		switch (type) {
			case THUMBNAILS: {
				if (file.getName().startsWith(ATTACHMENT_THUMBNAIL_PREFIX)) {
					attachmentThumbnailsCacheSize += lengthDelta;
				} else {
					thumbnailsCacheSize += lengthDelta;
				}
				break;
			}
			case MEDIA: {
				mediaCacheSize += lengthDelta;
				break;
			}
		}
	}

	private boolean isFileExistsInCache(File file, CacheItem.Type type) {
		LinkedHashMap<String, CacheItem> cacheItems = getCacheItems(type);
		synchronized (cacheItems) {
			// A known file must remain readable even before the full index is ready.
			if (getCacheScan(type).isBuilding() || cacheScanFailed) return file.isFile();
			CacheItem cacheItem = cacheItems.get(cacheKey(file));
			if (cacheItem != null && !file.isFile()) {
				cacheItems.remove(cacheItem.key);
				modifyCacheSize(type, file, -cacheItem.length);
				cacheItem = null;
			}
			return cacheItem != null;
		}
	}

	private void updateCachedFileLastModified(File file, CacheItem.Type type) {
		LinkedHashMap<String, CacheItem> cacheItems = getCacheItems(type);
		synchronized (cacheItems) {
			if (type == CacheItem.Type.THUMBNAILS
					&& thumbnailRetention(file.getName()) != DataRetention.Mode.DEFAULT) return;
			if (type == CacheItem.Type.MEDIA && DataRetention.get(DataRetention.Category.MEDIA).hasExpiration()) return;
			String key = cacheKey(file);
			CacheItem cacheItem = cacheItems.remove(key);
			if (cacheItem == null && (getCacheScan(type).isBuilding() || cacheScanFailed) && file.isFile()) {
				cacheItem = new CacheItem(file, type);
				modifyCacheSize(type, file, cacheItem.length);
			}
			if (cacheItem != null) {
				if (file.exists()) {
					long lastModified = System.currentTimeMillis();
					file.setLastModified(lastModified);
					cacheItem.lastModified = lastModified;
					cacheItems.put(key, cacheItem);
					getCacheScan(type).record(key, cacheItem);
				} else {
					modifyCacheSize(type, file, -cacheItem.length);
					getCacheScan(type).record(key, null);
				}
			}
			if (!cacheItems.containsKey(key)) getCacheScan(type).record(key, null);
		}
	}

	private void validateNewCachedFile(File file, CacheItem.Type type, boolean success) {
		LinkedHashMap<String, CacheItem> cacheItems = getCacheItems(type);
		synchronized (cacheItems) {
			success &= file.isFile();
			String key = cacheKey(file);
			long lengthDelta = 0L;
			CacheItem cacheItem = cacheItems.remove(key);
			if (cacheItem != null) {
				lengthDelta = -cacheItem.length;
			}
			if (success) {
				cacheItem = new CacheItem(file, type);
				cacheItems.put(key, cacheItem);
				lengthDelta += cacheItem.length;
			}
			getCacheScan(type).record(key, success ? cacheItem : null);
			modifyCacheSize(type, file, lengthDelta);
			if (success) {
				cleanupAsync(type == CacheItem.Type.THUMBNAILS, type == CacheItem.Type.MEDIA);
				if (type == CacheItem.Type.MEDIA) {
					DataRetention.Mode mode = DataRetention.get(DataRetention.Category.MEDIA);
					if (mode.hasExpiration()) mediaExpiry.schedule(cacheItem.lastModified + mode.lifetimeMillis);
				}
			}
		}
	}

	public boolean isCacheAvailable() {
		return getMediaDirectory() != null;
	}

	/** Non-blocking snapshot: -1 while scanning, -2 if the index could not be built. */
	public long getCacheSize() {
		long status = getCacheScanStatus();
		return status < 0 ? status : thumbnailsCacheSize + attachmentThumbnailsCacheSize + mediaCacheSize;
	}

	public long getAttachmentThumbnailsCacheSize() {
		long status = getCacheScanStatus();
		return status < 0 ? status : attachmentThumbnailsCacheSize;
	}

	public long getAttachmentThumbnailCacheLimitBytes() {
		return Preferences.getAttachmentThumbnailsCacheSize() * 1000L * 1000L;
	}

	public boolean hasAttachmentThumbnail(String key) {
		File file = getThumbnailFile(key);
		return file != null && isFileExistsInCache(file, CacheItem.Type.THUMBNAILS);
	}

	public String getAttachmentThumbnailDiskStats() {
		return " disk_limit_bytes=" + getAttachmentThumbnailCacheLimitBytes()
				+ " disk_used_bytes=" + getAttachmentThumbnailsCacheSize()
				+ " disk_written_process=" + attachmentPngWritten.get()
				+ " disk_removed_process=" + attachmentPngRemoved.get()
				+ " disk_write_failed_process=" + attachmentPngWriteFailed.get()
				+ " disk_clear_failed_process=" + attachmentPngClearFailed.get();
	}

	private long getCacheScanStatus() {
		CountDownLatch latch = cacheBuildingLatch;
		if (latch != null && latch.getCount() > 0) return -1L;
		return cacheScanFailed ? -2L : 0L;
	}

	public File getMediaDirectory() {
		return getWritableCacheDirectory(CacheItem.Type.MEDIA);
	}

	public List<File> getMediaDirectories() {
		return getCacheDirectories(CacheItem.Type.MEDIA);
	}

	private File getCacheDirectory(CacheItem.Type type, boolean internal) {
		if (ProfileVault.enabled()) return internal ? new File(ProfileVault.directory(), type.directoryName) : null;
		File root = internal ? getInternalCacheDirectory() : getExternalCacheDirectory();
		return CacheDirectory.child(root, type.directoryName);
	}

	private List<File> getCacheDirectories(CacheItem.Type type) {
		ArrayList<File> directories = new ArrayList<>(2);
		File external = getCacheDirectory(type, false);
		if (external != null) directories.add(external);
		File internal = getCacheDirectory(type, true);
		if (internal != null && !internal.equals(external)) directories.add(internal);
		return directories;
	}

	private File getWritableCacheDirectory(CacheItem.Type type) {
		synchronized (directoryLocker) {
			boolean media = type == CacheItem.Type.MEDIA;
			File current = media ? mediaWriteDirectory : thumbnailsWriteDirectory;
			if (current != null && (!ProfileVault.enabled() || VaultStreams.protectedFile(new File(current, "test")))
					&& current.isDirectory() && current.canWrite()) return current;
			File external = Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())
					? getCacheDirectory(type, false) : null;
			File internal = getCacheDirectory(type, true);
			File directory;
			if (CacheDirectory.isWritable(external)) {
				directory = external;
			} else if (CacheDirectory.isWritable(internal)) {
				directory = internal;
				android.util.Log.i("CacheManager", "internal_cache_selected type=" + type);
			} else {
				directory = null;
			}
			if (media) {
				mediaWriteDirectory = directory;
			} else {
				thumbnailsWriteDirectory = directory;
			}
			return directory;
		}
	}

	private File getCachedOrWritableFile(String name, CacheItem.Type type) {
		if (name == null) return null;
		File writeDirectory = getWritableCacheDirectory(type);
		File destination = CacheDirectory.child(writeDirectory, name);
		if (destination != null && isFileExistsInCache(destination, type)) return destination;
		for (File directory : getCacheDirectories(type)) {
			if (directory.equals(writeDirectory)) continue;
			File file = new File(directory, name);
			if (isFileExistsInCache(file, type) && file.canRead()) return file;
		}
		return destination;
	}

	public File getMediaFile(Uri uri, boolean touch) {
		// Gallery-local sources already identify a file. They are not remote cache keys;
		// browsing them must not touch the eviction order or create another cached copy.
		if (uri != null && "file".equals(uri.getScheme())) {
			String path = uri.getPath();
			File file = path != null ? new File(path) : null;
			return isOwnedMedia(file) && !isMediaReadable(file) ? null : file;
		}
		File file = getCachedOrWritableFile(getCachedFileKey(uri), CacheItem.Type.MEDIA);
		if (DataRetention.get(DataRetention.Category.MEDIA).hasExpiration()) {
			if (!isMediaReadable(file)) return null;
		} else if (file != null && (isMediaWriteActive(file) || incompleteMarker(file).exists())) return null;
		if (touch && file != null) updateCachedFileLastModified(file, CacheItem.Type.MEDIA);
		return file;
	}

	public File getMediaFileForWrite(Uri uri) {
		if (uri == null || "file".equals(uri.getScheme())) return null;
		String key = getCachedFileKey(uri);
		File file = key != null ? CacheDirectory.child(getMediaDirectory(), key) : null;
		if (file == null) return null;
		synchronized (mediaCache) {
			if (mediaWrites.contains(file)) return null;
			if (file.exists() && !isMediaReadable(file)) {
				// Unknown legacy entries are not safe to overwrite until indexing establishes their state.
				DataRetention.Mode mode = DataRetention.get(DataRetention.Category.MEDIA);
				boolean stale = mode.isExpired(file.lastModified(), System.currentTimeMillis())
						|| incompleteMarker(file).exists();
				if (!stale || mediaInUse.containsValue(file) || !file.delete()) return null;
				validateNewCachedFile(file, CacheItem.Type.MEDIA, false);
			}
			return file;
		}
	}

	/** Completed-index check for the browser; does not wait for scans or renew an entry. */
	boolean isCompletedMediaFile(File file, long length, long modified) {
		synchronized (mediaCache) {
			CacheItem item = mediaCache.get(cacheKey(file));
			return item != null && item.length == length && item.lastModified == modified
					&& isMediaReadable(file);
		}
	}

	/** A cancellable worker snapshot. The existing cache index is the source of completed files. */
	List<File> getCompletedMediaFiles(BooleanSupplier cancelled) throws IOException, InterruptedException {
		if (com.mishiranu.dashchan.util.ConcurrentUtils.isMain()) {
			throw new IllegalStateException("Media cache listing must run off the UI thread");
		}
		boolean retried = false;
		while (true) {
			if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new InterruptedException();
			CountDownLatch latch = cacheBuildingLatch;
			if (latch != null && !latch.await(100, TimeUnit.MILLISECONDS)) continue;
			synchronized (scanLock) {
				if (latch != cacheBuildingLatch) continue;
				if (cacheScanFailed) {
					if (retried) throw new IOException("Media cache index unavailable");
					retried = true;
					syncCache();
					continue;
				}
				synchronized (mediaCache) {
					ArrayList<File> files = new ArrayList<>(mediaCache.size());
					DataRetention.Mode mode = DataRetention.get(DataRetention.Category.MEDIA);
					long now = System.currentTimeMillis();
					for (CacheItem item : mediaCache.values()) {
						if (!mode.isExpired(item.lastModified, now)) files.add(item.file);
					}
					return files;
				}
			}
		}
	}

	private boolean eraseCache(LinkedHashMap<String, CacheItem> cacheItems, CacheItem.Type type, DeleteCondition condition)
			throws InterruptedException {
		// This explicit operation runs on the clearing worker. Rescan its directory
		// so a failed/startup index never silently leaves unindexed files behind.
		LinkedHashMap<String, CacheItem> snapshot = new LinkedHashMap<>();
		try {
			fillCache(snapshot, type);
		} catch (IOException e) {
			cacheScanFailed = true;
			return false;
		}
		cacheItems.clear();
		cacheItems.putAll(snapshot);
		boolean success = true;
		Iterator<CacheItem> iterator = cacheItems.values().iterator();
		while (iterator.hasNext()) {
			if (Thread.interrupted()) throw new InterruptedException();
			CacheItem cacheItem = iterator.next();
			if (condition != null && !condition.allowDeleteCacheItem(cacheItem)) continue;
			File file = cacheItem.file;
			boolean deleted = file.delete();
			if (deleted || !file.exists()) {
				if (deleted && type == CacheItem.Type.THUMBNAILS && isAttachmentThumbnail(cacheItem)) {
					attachmentPngRemoved.incrementAndGet();
				}
				iterator.remove();
				getCacheScan(type).record(cacheItem.key, null);
			} else {
				getCacheScan(type).record(cacheItem.key, cacheItem);
				success = false;
			}
		}
		return success;
	}

	public void eraseThumbnailsCache() throws InterruptedException {
		awaitCacheScanForErase();
		synchronized (thumbnailsCache) {
			thumbnailCacheGeneration++;
			attachmentThumbnailCacheGeneration++;
			try {
				eraseCache(thumbnailsCache, CacheItem.Type.THUMBNAILS, null);
			} finally {
				updateThumbnailsCacheSizes();
			}
		}
		CachedMediaThumbnailIndex.clear();
	}

	public boolean eraseMediaThumbnailsCache() throws InterruptedException {
		awaitCacheScanForErase();
		boolean success;
		synchronized (thumbnailsCache) {
			thumbnailCacheGeneration++;
			try {
				success = eraseCache(thumbnailsCache, CacheItem.Type.THUMBNAILS, item -> !isAttachmentThumbnail(item));
			} finally {
				updateThumbnailsCacheSizes();
			}
		}
		return CachedMediaThumbnailIndex.clear() && success;
	}

	public boolean eraseAttachmentThumbnailsCache() throws InterruptedException {
		awaitCacheScanForErase();
		synchronized (thumbnailsCache) {
			attachmentThumbnailCacheGeneration++;
			try {
				boolean success = eraseCache(thumbnailsCache, CacheItem.Type.THUMBNAILS, CacheManager::isAttachmentThumbnail);
				if (!success) attachmentPngClearFailed.incrementAndGet();
				return success;
			} catch (SecurityException e) {
				attachmentPngClearFailed.incrementAndGet();
				return false;
			} finally {
				updateThumbnailsCacheSizes();
			}
		}
	}

	public void eraseMediaCache() throws InterruptedException {
		awaitCacheScanForErase();
		synchronized (mediaCache) {
			try {
				eraseCache(mediaCache, CacheItem.Type.MEDIA, null);
			} finally {
				mediaCacheSize = sumCacheSize(mediaCache);
			}
		}
	}

	private final LruCache<String, String> cachedFileKeys = new LruCache<>(1000);

	public String getCachedFileKey(Uri uri) {
		if (uri != null) {
			String data;
			String scheme = uri.getScheme();
			if ("data".equals(scheme)) {
				String uriString = uri.toString();
				int index = uriString.indexOf("base64,");
				if (index >= 0) {
					data = uriString.substring(index + 7);
				} else {
					data = uriString;
				}
			} else if ("chan".equals(scheme)) {
				data = ChanResourceAccess.canonicalize(uri).toString();
			} else if (LocalArchiveManager.RESOURCE_SCHEME.equals(scheme)) {
				data = uri.toString();
			} else {
				Chan chan = Chan.getPreferred(null, uri);
				String path = uri.getPath();
				String query = uri.getQuery();
				String fragment = uri.getFragment();
				if (CachedMedia.isCachedThumbnail(uri)) fragment = CachedMedia.thumbnailRevision(uri);
				StringBuilder dataBuilder = new StringBuilder();
				if (chan.name != null) {
					dataBuilder.append(chan.name);
				}
				dataBuilder.append(path);
				if (query != null) {
					dataBuilder.append('?').append(query);
				}
				// HTTP fragments normally do not identify different downloaded files. Internal fragments with this
				// prefix carry a cache revision for content that must be transformed before it is displayed.
				if (fragment != null && fragment.startsWith("slooop-cache-")) {
					dataBuilder.append('#').append(fragment);
				}
				data = dataBuilder.toString();
			}
			LruCache<String, String> cachedFileKeys = this.cachedFileKeys;
			synchronized (cachedFileKeys) {
				String hash = cachedFileKeys.get(data);
				if (hash != null) {
					return hash;
				}
			}
			String hash = StringUtils.formatHex(Hasher.getInstanceSha256().calculate(data));
			synchronized (cachedFileKeys) {
				cachedFileKeys.put(data, hash);
			}
			return hash;
		}
		return null;
	}

	public boolean cancelCachedMediaBusy(File file) {
		synchronized (mediaCache) {
			if (mediaInUse.containsValue(file) || mediaWrites.contains(file)) return false;
			if (cacheItemsToDelete.remove(new CacheItem(file, CacheItem.Type.MEDIA))) {
				file.delete();
				validateNewCachedFile(file, CacheItem.Type.MEDIA, false);
				return true;
			}
			return false;
		}
	}

	public void handleDownloadedFile(File file, boolean success) {
		File directory = file.getParentFile();
		if (directory != null) {
			CacheItem.Type type = null;
			if (getCacheDirectories(CacheItem.Type.THUMBNAILS).contains(directory)) {
				type = CacheItem.Type.THUMBNAILS;
			} else if (getCacheDirectories(CacheItem.Type.MEDIA).contains(directory)) {
				type = CacheItem.Type.MEDIA;
			}
			if (type != null) {
				validateNewCachedFile(file, type, success);
			}
		}
	}

	public File getThumbnailFile(String thumbnailKey) {
		DataRetention.Mode mode = thumbnailRetention(thumbnailKey);
		if (!mode.usesDisk()) return null;
		File file = getCachedOrWritableFile(thumbnailKey, CacheItem.Type.THUMBNAILS);
		if (mode.hasExpiration() && file != null && file.isFile()) {
			long now = System.currentTimeMillis();
			if (mode.isExpired(file.lastModified(), now)) {
				thumbnailExpiry.schedule(now);
				return null;
			}
		}
		return file;
	}

	public Bitmap loadThumbnailExternal(String thumbnailKey) {
		return loadThumbnailExternal(thumbnailKey,
				ThumbnailDecoder.targetSize(MainApplication.getInstance().getResources()));
	}

	public Bitmap loadThumbnailExternal(String thumbnailKey, int targetSize) {
		return loadThumbnailExternal(thumbnailKey, targetSize, null);
	}

	public Bitmap loadThumbnailExternal(String thumbnailKey, int targetSize, ThumbnailDecoder.ReadTiming timing) {
		return loadThumbnailExternal(thumbnailKey, targetSize, timing, null);
	}

	public Bitmap loadThumbnailExternal(String thumbnailKey, int targetSize, ThumbnailDecoder.ReadTiming timing,
			java.util.function.LongConsumer savedAt) {
		long started = timing != null ? SystemClock.elapsedRealtimeNanos() : 0;
		if (ProfileVault.enabled() && (!ProfileVault.available() || ProfileVault.mediaBlocked())) return null;
		File file = getThumbnailFile(thumbnailKey);
		boolean cached = file != null && isFileExistsInCache(file, CacheItem.Type.THUMBNAILS);
		if (timing != null) timing.lookupNanos = SystemClock.elapsedRealtimeNanos() - started;
		if (!cached) return null;
		long modified = file.lastModified();
		Bitmap bitmap;
		try {
			bitmap = ThumbnailDecoder.decode(file, targetSize, timing);
			if (bitmap == null) {
				if (!VaultStreams.protectedFile(file) && !Thread.currentThread().isInterrupted()) {
					file.delete();
					validateNewCachedFile(file, CacheItem.Type.THUMBNAILS, false);
				}
				return null;
			}
			DataRetention.Mode mode = thumbnailRetention(thumbnailKey);
			if (!mode.usesDisk() || mode.isExpired(modified, System.currentTimeMillis())) {
				bitmap.recycle();
				return null;
			}
			if (savedAt != null) savedAt.accept(modified);
			started = timing != null ? SystemClock.elapsedRealtimeNanos() : 0;
			// A fixed lifetime is measured from the stored PNG's write time, independently of reads.
			updateCachedFileLastModified(file, CacheItem.Type.THUMBNAILS);
			if (timing != null) timing.touchNanos = SystemClock.elapsedRealtimeNanos() - started;
			return bitmap;
		} catch (RuntimeException | OutOfMemoryError e) {
			return null;
		}
	}

	public void storeThumbnailExternal(String thumbnailKey, Bitmap data) {
		storeThumbnailExternal(thumbnailKey, data, getThumbnailWriteGeneration(thumbnailKey));
	}

	public long getAttachmentThumbnailCacheGeneration() {
		return attachmentThumbnailCacheGeneration;
	}

	private long getThumbnailWriteGeneration(String thumbnailKey) {
		return thumbnailKey.startsWith(ATTACHMENT_THUMBNAIL_PREFIX)
				? attachmentThumbnailCacheGeneration : thumbnailCacheGeneration;
	}

	public boolean storeThumbnailExternal(String thumbnailKey, Bitmap data, long generation) {
		return storeThumbnailExternal(thumbnailKey, data, generation, System.currentTimeMillis());
	}

	public boolean storeThumbnailExternal(String thumbnailKey, Bitmap data, long generation, long savedAt) {
		if (ProfileVault.enabled() && (ProfileVault.mediaBlocked() || !ProfileVault.available())) return false;
		if (!canStoreThumbnailExternal(thumbnailKey)) return false;
		boolean saved = writeThumbnailExternal(thumbnailKey, data, generation, savedAt);
		if (thumbnailKey.startsWith(ATTACHMENT_THUMBNAIL_PREFIX)) {
			if (saved) attachmentPngWritten.incrementAndGet();
			else if (generation == getThumbnailWriteGeneration(thumbnailKey)
					&& canStoreThumbnailExternal(thumbnailKey)) attachmentPngWriteFailed.incrementAndGet();
		}
		return saved;
	}

	private boolean writeThumbnailExternal(String thumbnailKey, Bitmap data, long generation, long savedAt) {
		if (generation != getThumbnailWriteGeneration(thumbnailKey) || !canStoreThumbnailExternal(thumbnailKey)) return false;
		File directory = getWritableCacheDirectory(CacheItem.Type.THUMBNAILS);
		if (directory == null) return false;
		File file = new File(directory, thumbnailKey);
		File temporary = null;
		try {
			// Keep partial writes out of the thumbnail directory and its index.
			temporary = File.createTempFile("thumbnail-", ".tmp", directory.getParentFile());
			try (java.io.OutputStream output = VaultStreams.writeFor(temporary, file)) {
				if (!data.compress(Bitmap.CompressFormat.PNG, 100, output)) return false;
			}
			synchronized (thumbnailsCache) {
				if (ProfileVault.enabled() && (!VaultStreams.protectedFile(file) || !ProfileVault.available())) return false;
				DataRetention.Mode mode = thumbnailRetention(thumbnailKey);
				if (generation != getThumbnailWriteGeneration(thumbnailKey) || !mode.usesDisk()
						|| mode.isExpired(savedAt, System.currentTimeMillis())) return false;
				if (mode.hasExpiration() && !temporary.setLastModified(savedAt)) return false;
				Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
						StandardCopyOption.REPLACE_EXISTING);
				validateNewCachedFile(file, CacheItem.Type.THUMBNAILS, true);
				if (mode.hasExpiration()) thumbnailExpiry.schedule(file.lastModified() + mode.lifetimeMillis);
			}
			return true;
		} catch (IOException e) {
			return false;
		} finally {
			if (temporary != null) temporary.delete();
		}
	}

	private final Object directoryLocker = new Object();

	private volatile File externalCacheDirectory;
	private volatile File externalTempDirectory;
	private volatile File internalCacheDirectory;
	private File thumbnailsWriteDirectory;
	private File mediaWriteDirectory;

	private File getExternalCacheDirectory() {
		if (externalCacheDirectory == null) {
			synchronized (directoryLocker) {
				if (externalCacheDirectory == null) {
					externalCacheDirectory = MainApplication.getInstance().getExternalCacheDir();
				}
			}
		}
		return externalCacheDirectory;
	}

	private File getInternalCacheDirectory() {
		File directory = internalCacheDirectory;
		if (directory == null) {
			directory = MainApplication.getInstance().getCacheDir();
			internalCacheDirectory = directory;
		}
		return directory;
	}

	private File getExternalTempDirectory() {
		if (ProfileVault.enabled()) return FileProvider.shareRoot();
		if (externalTempDirectory == null) {
			synchronized (directoryLocker) {
				if (externalTempDirectory == null) {
					externalTempDirectory = MainApplication.getInstance().getExternalCacheDir();
				}
			}
		}
		return externalTempDirectory;
	}

	public File getInternalCacheFile(String fileName) {
		File cacheDirectory = MainApplication.getInstance().getCacheDir();
		if (cacheDirectory != null) {
			return new File(cacheDirectory, fileName);
		}
		return null;
	}

	private static final String GALLERY_SHARE_FILE_NAME_START = FileProvider.GALLERY_SHARE_FILE_NAME_START;

	private static void removeExpiredShareFiles(File tempDirectory) {
		if (tempDirectory == null) {
			return;
		}
		long time = System.currentTimeMillis();
		File[] files = tempDirectory.listFiles();
		if (files != null) {
			for (File tempFile : files) {
				if (tempFile.getName().startsWith(GALLERY_SHARE_FILE_NAME_START)) {
					boolean delete = tempFile.lastModified() + 60 * 60 * 1000 < time; // 1 hour
					if (delete) {
						tempFile.delete();
					}
				}
			}
		}
	}

	private Pair<Uri, String> prepareDiagnosticShare(File file) {
		try {
			File copy = DiagnosticShareStore.create(file);
			return new Pair<>(FileProvider.diagnosticReportUri(copy.getName()), "text/plain");
		} catch (IOException | RuntimeException e) { return null; }
	}

	public Pair<Uri, String> prepareFileForShare(File file, String fileName) {
		if (DiagnosticShareStore.isReport(file)) return prepareDiagnosticShare(file);
		return prepareFileForShare(file, fileName, getExternalTempDirectory(), false);
	}

	public Pair<Uri, String> prepareAttachmentForShare(File file, String fileName) {
		if (DiagnosticShareStore.isReport(file)) return prepareDiagnosticShare(file);
		File directory = FileProvider.getSharedAttachmentDirectory();
		if (directory == null || !directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
			return null;
		}
		return prepareFileForShare(file, fileName, directory, true);
	}

	private Pair<Uri, String> prepareFileForShare(File file, String fileName, File tempDirectory, boolean attachment) {
		if (tempDirectory == null || !CacheDirectory.prepare(tempDirectory)) return null;
		String extension = StringUtils.getFileExtension(fileName);
		String mimeType = MimeTypes.forExtension(extension);
		if (mimeType == null) {
			mimeType = "image/jpeg";
			extension = "jpg";
		}
		removeExpiredShareFiles(tempDirectory);
		fileName = GALLERY_SHARE_FILE_NAME_START + java.util.UUID.randomUUID() + "." + extension;
		File shareFile = new File(tempDirectory, fileName);
		if (!ShareFileCopy.copy(file, shareFile)) {
			return null;
		}
		Uri uri;
		try {
			uri = attachment ? FileProvider.sharedAttachmentUri(shareFile)
					: FileProvider.convertShareFile(tempDirectory, shareFile, mimeType);
		} catch (IOException e) {
			uri = null;
		}
		if (uri == null) {
			shareFile.delete();
			return null;
		}
		return new Pair<>(uri, mimeType);
	}
}
