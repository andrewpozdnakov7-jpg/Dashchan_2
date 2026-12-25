package com.mishiranu.dashchan.content;

import com.mishiranu.dashchan.content.security.VaultStreams;

import com.mishiranu.dashchan.util.AuditDiagnostics;
import android.graphics.Bitmap;
import android.content.res.AssetFileDescriptor;
import android.media.ThumbnailUtils;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.util.Size;
import android.content.ComponentCallbacks2;
import android.net.Uri;
import android.os.Process;
import android.os.SystemClock;
import android.util.Base64;
import android.view.View;
import android.widget.ImageView;
import chan.content.Chan;
import chan.content.ChanConfiguration;
import chan.content.ChanResourceAccess;
import chan.content.ChanPerformer;
import chan.content.ExtensionException;
import chan.http.HttpException;
import chan.http.HttpHolder;
import chan.http.HttpResponse;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.async.HttpHolderTask;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.content.model.FileHolder;
import com.mishiranu.dashchan.media.VideoDiagnostics;
import com.mishiranu.dashchan.media.VideoPlayer;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.CancellableSleep;
import com.mishiranu.dashchan.util.WeightedLruCache;
import com.mishiranu.dashchan.widget.AttachmentView;
import java.io.IOException;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.concurrent.Executor;

public class ImageLoader {
	private static final int CONNECT_TIMEOUT = 10000;
	private static final int READ_TIMEOUT = 5000;

	private static final ImageLoader INSTANCE = new ImageLoader();

	public static ImageLoader getInstance() {
		return INSTANCE;
	}

	private ImageLoader() {}

	private final HashMap<String, LoaderTask> loaderTasks = new HashMap<>();
	private long memoryGeneration;
	private final MissingImageCache notFoundMap =
			new MissingImageCache(1024, 5 * 60 * 1000L, SystemClock::elapsedRealtime);

	private final HashMap<String, Executor> executors = new HashMap<>();

	private Executor getExecutor(String chanName) {
		Executor executor = executors.get(chanName);
		if (executor == null) {
			// Keep three independent workers per chan; reclaim them only after a minute of idle time.
			executor = ConcurrentUtils.newIdleThreadPool(3, 60000, "ImageLoader", chanName);
			executors.put(chanName, executor);
		}
		return executor;
	}

	private interface TaskCallback {
		void onTaskFinished(String key, String taskKey, Bitmap bitmap, Bitmap standardBitmap, boolean error);
		void onResourcesChanged(Chan chan, Uri uri, String key, String taskKey, boolean fromCacheOnly);
	}

	private class LoaderTask extends HttpHolderTask<Void, Bitmap> {
		public final Uri uri;
		public final Chan chan;
		public final String key;
		public final String memoryKey;
		public final int targetSize, standardSize;
		private final String sizedMemoryKey;
		private Bitmap standardBitmap;
		private long bitmapSavedAt;
		public final boolean fromCacheOnly;
		private final long resourcesGeneration;
		private final long cacheGeneration, memoryGenerationAtStart;

		public final HashSet<TaskCallback> callbacks = new HashSet<>();
		private final Runnable startRunnable = this::start;

		private void start() {
			if (!isCancelled()) execute(getExecutor(chan.name));
		}

		private boolean notFound;
		private String diagnosticSource = "none";
		private String diagnosticFailure = "none";
		private final CancellationSignal localThumbnailCancellation = new CancellationSignal();
		private final String sharedThumbnailKey, sharedMemoryKey;
		private boolean reusedSharedThumbnail;

		public LoaderTask(Uri uri, Chan chan, String key, String memoryKey, int targetSize, boolean fromCacheOnly,
				long resourcesGeneration, String sharedThumbnailKey, String sharedMemoryKey, int standardSize, String sizedMemoryKey) {
			super(chan);
			this.uri = uri;
			this.chan = chan;
			this.key = key;
			this.memoryKey = memoryKey;
			this.targetSize = targetSize;
			this.standardSize = standardSize;
			this.sizedMemoryKey = sizedMemoryKey;
			this.fromCacheOnly = fromCacheOnly;
			this.resourcesGeneration = resourcesGeneration;
			this.cacheGeneration = CacheManager.getInstance().getThumbnailWriteGeneration(key);
			this.memoryGenerationAtStart = memoryGeneration;
			this.sharedThumbnailKey = sharedThumbnailKey;
			this.sharedMemoryKey = sharedMemoryKey;
		}

		@Override
		protected Bitmap run(HttpHolder holder) {
			Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
			String scheme = uri.getScheme();
			boolean chanScheme = ChanConfiguration.SCHEME_CHAN.equals(scheme);
			boolean dataScheme = "data".equals(scheme);
			boolean localArchiveScheme = LocalArchiveManager.RESOURCE_SCHEME.equals(scheme);
			boolean fileScheme = "file".equals(scheme);
			boolean enhancedCachedMedia = fileScheme && Preferences.isCachedMediaGalleryEnabled()
					&& CachedMedia.isCachedThumbnail(uri);
			boolean storeExternal = !chanScheme && !dataScheme && (!fileScheme || enhancedCachedMedia);
			Bitmap bitmap = null;
			bitmapSavedAt = System.currentTimeMillis();
			try {
				if (storeExternal && sharedThumbnailKey != null) {
					bitmap = CacheManager.getInstance().loadThumbnailExternal(sharedThumbnailKey, targetSize, null, time -> bitmapSavedAt = time);
					reusedSharedThumbnail = bitmap != null;
				}
				if (bitmap == null && storeExternal) bitmap = CacheManager.getInstance().loadThumbnailExternal(key, targetSize, null, time -> bitmapSavedAt = time);
				if (bitmap != null) diagnosticSource = reusedSharedThumbnail ? "shared_disk" : "disk";
				VideoDiagnostics.recordImageCacheBitmap("thumbnail_loader", bitmap != null ? "disk_hit" : storeExternal ? "disk_miss" : "disk_bypassed",
						uri.toString(), null, "cache_only=" + fromCacheOnly + " target_px=" + targetSize, bitmap);
				if (isCancelled()) {
					if (bitmap != null) bitmap.recycle();
					return null;
				}
				if (bitmap == null && (!fromCacheOnly || localArchiveScheme || fileScheme)) {
					diagnosticSource = chanScheme ? "extension_resource" : dataScheme ? "inline_image"
							: localArchiveScheme ? "local_archive" : fileScheme ? "local_file" : "network";
					VideoDiagnostics.recordImageCache("thumbnail_loader", "fetch", uri.toString(), null, "source=" + diagnosticSource);
					if (chanScheme) {
						ThumbnailDecoder.LimitedOutput output = new ThumbnailDecoder.LimitedOutput();
						Chan resourceChan = ChanResourceAccess.resolveResourceChan(chan, uri);
						if (!resourceChan.configuration.readResourceUri(uri, output)) {
							throw HttpException.createNotFoundException();
						}
						bitmap = output.decode(targetSize);
					} else if (dataScheme) {
						String data = uri.toString();
						int index = data.indexOf("base64,");
						if (index >= 0) {
							if ((long) data.length() - index - 7 > ThumbnailDecoder.MAX_INPUT_BYTES * 4L / 3 + 4) {
								throw new IOException("Thumbnail data URI exceeds size limit");
							}
							data = data.substring(index + 7);
							byte[] bytes = Base64.decode(data, Base64.DEFAULT);
							if (bytes != null) {
								bitmap = ThumbnailDecoder.decode(bytes, bytes.length, targetSize);
							}
						}
					} else if (fileScheme) {
						String path = uri.getPath();
						File file = path != null ? new File(path) : null;
						if (CacheManager.getInstance().isMediaReadable(file)) {
							if (CachedMedia.isVideoThumbnail(uri)) {
								if (enhancedCachedMedia || VaultStreams.protectedFile(file)) {
									try (AssetFileDescriptor source = new AssetFileDescriptor(VaultStreams.descriptor(file), 0, VaultStreams.size(file))) {
										bitmap = VideoPlayer.decodeVideoThumbnail(MainApplication.getInstance(), source,
												targetSize, localThumbnailCancellation);
									} catch (IOException | RuntimeException e) {
										localThumbnailCancellation.throwIfCanceled();
									}
								}
								if (bitmap == null && !VaultStreams.protectedFile(file)) bitmap = ThumbnailUtils.createVideoThumbnail(file,
										new Size(targetSize, targetSize), localThumbnailCancellation);
							} else {
								bitmap = ThumbnailDecoder.decode(file, targetSize);
								if (bitmap == null && enhancedCachedMedia) {
									bitmap = FileHolder.obtain(file).readImageBitmap(targetSize, true, false);
								}
							}
							}
						// Local files never fall through to HTTP, even if evicted while opening.
					} else if (localArchiveScheme) {
						try (InputStream input = LocalArchiveManager.openResource(uri)) {
							if (input != null) {
								bitmap = ThumbnailDecoder.decode(input, targetSize);
							}
						}
						if (bitmap == null) {
							throw HttpException.createNotFoundException();
						}
					} else {
						HttpException lastException = null;
						for (int attempt = 0; attempt < 2 && bitmap == null; attempt++) {
							HttpResponse response = null;
							try {
								ChanPerformer.ReadContentResult result = chan.performer.safe()
										.onReadContent(new ChanPerformer.ReadContentData(uri,
												CONNECT_TIMEOUT, READ_TIMEOUT, holder, -1, -1));
								response = result != null ? result.response : null;
								if (response != null) {
									try (InputStream input = response.open()) {
										bitmap = ThumbnailDecoder.decode(input, targetSize);
									} catch (IOException e) {
										throw response.fail(e);
									}
								}
							} catch (ExtensionException e) {
								diagnosticFailure = "extension";
								e.getErrorItemAndHandle();
								return null;
							} catch (HttpException e) {
								lastException = e;
								if (!e.isSocketException() || attempt > 0 || isCancelled()) {
									throw e;
								}
							} finally {
								if (response != null) {
									response.cleanupAndDisconnect();
								}
							}
							if (bitmap == null && lastException != null) {
								if (!CancellableSleep.await(250L, () -> isCancelled() || holder.isInterrupted())) return null;
							}
						}
						if (bitmap == null) {
							if (lastException != null) {
								throw lastException;
							}
							throw new HttpException(ErrorItem.Type.DOWNLOAD, false, false);
						}
					}
					if (isCancelled()) {
						if (bitmap != null) bitmap.recycle();
						return null;
					}
					if (storeExternal && bitmap != null) {
						// The ordinary disk key retains its 72dp contract for all other screens.
						standardBitmap = standardBitmap(bitmap);
						CacheManager.getInstance().storeThumbnailExternal(key, standardBitmap, cacheGeneration, bitmapSavedAt);
					}
				}
			} catch (HttpException e) {
				diagnosticFailure = "http";
				int responseCode = e.getResponseCode();
				VideoDiagnostics.recordImageCache("thumbnail_loader", "http_error", uri.toString(), null, "status=" + responseCode);
				if (responseCode == HttpURLConnection.HTTP_NOT_FOUND ||
						responseCode == HttpURLConnection.HTTP_GONE) {
					notFound = true;
				}
			} catch (Exception | OutOfMemoryError e) {
				diagnosticFailure = e instanceof OutOfMemoryError ? "out_of_memory" : "decode_or_read";
				e.printStackTrace();
			}
			if (bitmap != null && standardBitmap == null) {
				try { standardBitmap = standardBitmap(bitmap); }
				catch (RuntimeException | OutOfMemoryError e) { bitmap.recycle(); bitmap = null; }
			}
			return bitmap;
		}

		private Bitmap standardBitmap(Bitmap bitmap) {
			if (targetSize == standardSize) return bitmap;
			int[] size = ThumbnailSizing.dimensions(bitmap.getWidth(), bitmap.getHeight(), standardSize);
			return size[0] == bitmap.getWidth() && size[1] == bitmap.getHeight() ? bitmap
					: Bitmap.createScaledBitmap(bitmap, size[0], size[1], true);
		}

		@Override
		protected void onComplete(Bitmap bitmap) {
			// FutureTask holds its result: retaining completed tasks would bypass the bitmap cache budget.
			if (loaderTasks.get(memoryKey) == this) loaderTasks.remove(memoryKey);
			if (memoryGenerationAtStart != memoryGeneration
					|| cacheGeneration != CacheManager.getInstance().getThumbnailWriteGeneration(key)) {
				if (standardBitmap != null && standardBitmap != bitmap) standardBitmap.recycle();
				if (bitmap != null) bitmap.recycle();
				for (TaskCallback callback : callbacks) callback.onTaskFinished(key, memoryKey, null, null, false);
				callbacks.clear();
				return;
			}
			boolean obsoleteResource = ChanConfiguration.SCHEME_CHAN.equals(uri.getScheme()) &&
					resourcesGeneration != ChanResourceAccess.resolveResourceChan(chan, uri)
							.configuration.getResourcesGenerationInternal();
			if (obsoleteResource) {
				VideoDiagnostics.recordImageCache("thumbnail_loader", "discard", uri.toString(), null, "reason=resource_generation_changed");
				// Never publish a resource decoded while its extension/configuration was being replaced.
				if (standardBitmap != null && standardBitmap != bitmap) standardBitmap.recycle();
				if (bitmap != null) bitmap.recycle();
				standardBitmap = null;
				bitmap = null;
				notFound = false;
			}
			ArrayList<TaskCallback> completedCallbacks = new ArrayList<>(callbacks);
			callbacks.clear();
			if (obsoleteResource) {
				// Retry only targets still awaiting THIS generation, not a newer request or a detached view.
				for (TaskCallback callback : completedCallbacks) {
					callback.onResourcesChanged(chan, uri, key, memoryKey, fromCacheOnly);
				}
				return;
			}
			if (bitmap != null && DataRetention.get(DataRetention.Category.MEDIA_THUMBNAILS)
					.isExpired(bitmapSavedAt, System.currentTimeMillis())) {
				if (standardBitmap != null && standardBitmap != bitmap) standardBitmap.recycle();
				bitmap.recycle();
				standardBitmap = null;
				bitmap = null;
			}
			if (notFound && !LocalArchiveManager.RESOURCE_SCHEME.equals(uri.getScheme())) {
				notFoundMap.put(memoryKey);
			}
			if (bitmap != null) {
				notFoundMap.remove(memoryKey);
				bitmapCache.put(reusedSharedThumbnail && sharedMemoryKey != null ? sharedMemoryKey : memoryKey,
						new MemoryThumbnail(standardBitmap != null ? standardBitmap : bitmap, bitmapSavedAt));
				if (standardBitmap != bitmap && targetSize != standardSize) {
					bitmapCache.put(sizedMemoryKey, new MemoryThumbnail(bitmap, bitmapSavedAt));
				}
			}
			VideoDiagnostics.recordImageCacheBitmap("thumbnail_loader", "result", uri.toString(), null,
					"source=" + diagnosticSource + " success=" + (bitmap != null) + " not_found=" + notFound
							+ " failure=" + diagnosticFailure + " cache_only=" + fromCacheOnly + " targets=" + completedCallbacks.size(), bitmap);
			for (TaskCallback callback : completedCallbacks) {
				callback.onTaskFinished(key, memoryKey, bitmap, standardBitmap, !fromCacheOnly);
			}
		}

		@Override
		public void cancel() {
			VideoDiagnostics.recordImageCache("thumbnail_loader", "cancel", uri != null ? uri.toString() : null, null, "targets=" + callbacks.size());
			ConcurrentUtils.HANDLER.removeCallbacks(startRunnable);
			localThumbnailCancellation.cancel();
			super.cancel();
		}

		@Override
		protected void onCancel(Bitmap bitmap) {
			VideoDiagnostics.recordImageCache("thumbnail_loader", "discard", uri != null ? uri.toString() : null, null, "reason=task_cancelled had_bitmap=" + (bitmap != null));
			if (standardBitmap != null && standardBitmap != bitmap) standardBitmap.recycle();
			if (bitmap != null) bitmap.recycle(); // Never published to cache or a View.
			callbacks.clear();
		}
	}

	// Upper bound only: entries are allocated on demand and trimmed under memory pressure.
	private final long bitmapCacheBytes = 200L * 1024 * 1024;
	private record MemoryThumbnail(Bitmap bitmap, long savedAt) {}
	private final WeightedLruCache<String, MemoryThumbnail> bitmapCache = new WeightedLruCache<>(bitmapCacheBytes, 512,
			entry -> Math.max(1L, entry.bitmap.getAllocationByteCount()));

	private Bitmap freshMemoryThumbnail(String key) {
		MemoryThumbnail entry = bitmapCache.get(key);
		if (entry == null) return null;
		if (DataRetention.get(DataRetention.Category.MEDIA_THUMBNAILS).isExpired(entry.savedAt, System.currentTimeMillis())) {
			bitmapCache.remove(key);
			return null;
		}
		return entry.bitmap;
	}

	void clearThumbnailMemory() {
		ConcurrentUtils.mainGet(() -> {
			memoryGeneration++;
			bitmapCache.trimToWeight(0);
			notFoundMap.clear();
			GroupedAttachmentPreview.trimMemory();
			com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailCache.onDiskCacheCleared();
			return null;
		});
	}

	// Legacy pressure levels remain useful on Android 11-13; newer Android reports UI_HIDDEN.
	@SuppressWarnings("deprecation")
	public void onTrimMemory(int level) {
		if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
				level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
			bitmapCache.trimToWeight(0);
			GroupedAttachmentPreview.trimMemory();
		} else if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
				level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
			bitmapCache.trimToWeight(bitmapCacheBytes / 2);
			GroupedAttachmentPreview.trimMemory();
		}
	}

	public static abstract class Target {
		public String currentKey;
		private String currentTaskKey;
		private int requestedSize;
		private boolean expandedPreview;

		private final TaskCallback taskCallback = new TaskCallback() {
			@Override public void onTaskFinished(String key, String taskKey, Bitmap bitmap, Bitmap standardBitmap, boolean error) {
				if (key.equals(currentKey) && taskKey.equals(currentTaskKey)) {
					onResult(key, expandedPreview ? bitmap : standardBitmap, error, false);
				}
			}

			@Override public void onResourcesChanged(Chan chan, Uri uri, String key, String taskKey,
					boolean fromCacheOnly) {
				if (key.equals(currentKey) && taskKey.equals(currentTaskKey)) {
					INSTANCE.loadImage(chan, uri, key, fromCacheOnly, Target.this, requestedSize);
				}
			}
		};

		public void onStart() {}
		public abstract void onResult(String key, Bitmap bitmap, boolean error, boolean instantly);
	}

	private interface WrapperCallback<T> {
		void onResult(T target, String key, Bitmap bitmap, boolean error, boolean instantly);
	}

	private static final WrapperCallback<ImageView> WRAPPER_CALLBACK_IMAGE_VIEW =
			(target, key, bitmap, error, instantly) -> {
		if (bitmap != null) {
			target.setImageBitmap(bitmap);
		} else {
			target.setImageDrawable(null);
		}
	};

	private static final WrapperCallback<AttachmentView> WRAPPER_CALLBACK_ATTACHMENT_VIEW =
			AttachmentView::handleLoadedImage;

	private static class WrapperTarget<T> extends Target {
		public final T target;
		public final WrapperCallback<T> callback;

		private WrapperTarget(T target, WrapperCallback<T> callback) {
			this.target = target;
			this.callback = callback;
		}

		@Override
		public void onResult(String key, Bitmap bitmap, boolean error, boolean instantly) {
			callback.onResult(target, key, bitmap, error, instantly);
		}
	}

	private interface DetachCallback {
		void onDetach(View view);
	}

	private static class ViewTarget<T extends View> extends WrapperTarget<T>
			implements Runnable, View.OnAttachStateChangeListener {
		private final DetachCallback detachCallback;

		private ViewTarget(T target, WrapperCallback<T> wrapperCallback, DetachCallback detachCallback) {
			super(target, wrapperCallback);

			this.detachCallback = detachCallback;
			target.addOnAttachStateChangeListener(this);
		}

		@Override
		public void onStart() {
			if (!target.isAttachedToWindow()) {
				onViewDetachedFromWindow(target);
			}
		}

		@Override
		public void run() {
			if (detachCallback != null) {
				detachCallback.onDetach(target);
			}
		}

		@Override
		public void onViewAttachedToWindow(View v) {
			ConcurrentUtils.HANDLER.removeCallbacks(this);
		}

		@Override
		public void onViewDetachedFromWindow(View v) {
			ConcurrentUtils.HANDLER.removeCallbacks(this);
			ConcurrentUtils.HANDLER.postDelayed(this, 2000L);
		}
	}

	private final DetachCallback detachCallback = this::cancel;

	private <T extends View> WrapperTarget<T> getWrapperTarget(T view, WrapperCallback<T> wrapperCallback) {
		@SuppressWarnings("unchecked")
		WrapperTarget<T> wrapperTarget = (WrapperTarget<T>) view.getTag(R.id.tag_image_loader);
		if (wrapperTarget == null && wrapperCallback != null) {
			ViewTarget<T> viewTarget = new ViewTarget<>(view, wrapperCallback, detachCallback);
			view.setTag(R.id.tag_image_loader, viewTarget);
			return viewTarget;
		}
		return wrapperTarget;
	}

	public boolean hasRunningTask(View view) {
		WrapperTarget<?> wrapperTarget = getWrapperTarget(view, null);
		if (wrapperTarget != null && wrapperTarget.currentKey != null) {
			LoaderTask loaderTask = loaderTasks.get(((Target) wrapperTarget).currentTaskKey);
			return loaderTask != null;
		}
		return false;
	}

	public boolean hasRunningNetworkTask(View view) {
		WrapperTarget<?> target = getWrapperTarget(view, null);
		LoaderTask task = target != null && target.currentKey != null
				? loaderTasks.get(((Target) target).currentTaskKey) : null;
		return task != null && !task.fromCacheOnly;
	}

	public void cancel(Target target) {
		String key = target.currentTaskKey;
		target.currentKey = null;
		target.currentTaskKey = null;
		if (key != null) {
			LoaderTask loaderTask = loaderTasks.get(key);
			if (loaderTask != null) {
				loaderTask.callbacks.remove(target.taskCallback);
				if (loaderTask.callbacks.isEmpty()) {
					loaderTask.cancel();
					loaderTasks.remove(key);
				}
			}
		}
	}

	public void cancel(View view) {
		if (view instanceof AttachmentView attachment) attachment.cancelDeferredThumbnail();
		WrapperTarget<?> wrapperTarget = getWrapperTarget(view, null);
		if (wrapperTarget != null) {
			cancel(wrapperTarget);
		}
	}

	public void loadImage(Chan chan, Uri uri, boolean fromCacheOnly, ImageView target) {
		WrapperTarget<ImageView> wrapperTarget = getWrapperTarget(target, WRAPPER_CALLBACK_IMAGE_VIEW);
		loadImage(chan, uri, null, fromCacheOnly, wrapperTarget);
	}

	public void loadImage(Chan chan, Uri uri, String key, boolean fromCacheOnly, AttachmentView target) {
		WrapperTarget<AttachmentView> wrapperTarget = getWrapperTarget(target, WRAPPER_CALLBACK_ATTACHMENT_VIEW);
		if (target.hasGroupedPreview()) {
			int size = target.groupedThumbnailSize();
			if (size == 0) {
				long binding = target.getImageBindingGeneration();
				target.deferThumbnailUntilLayout(() -> {
					if (binding == target.getImageBindingGeneration() && target.isAttachedToWindow())
						loadImage(chan, uri, key, fromCacheOnly, wrapperTarget, target.groupedThumbnailSize());
				});
				return;
			}
			loadImage(chan, uri, key, fromCacheOnly, wrapperTarget, size);
		} else loadImage(chan, uri, key, fromCacheOnly, wrapperTarget);
	}

	public boolean loadImage(Chan chan, Uri uri, String key, boolean fromCacheOnly, Target target) {
		return loadImage(chan, uri, key, fromCacheOnly, target, 0);
	}

	private boolean loadImage(Chan chan, Uri uri, String key, boolean fromCacheOnly, Target target, int requestedSize) {
		boolean resource = uri != null && ChanConfiguration.SCHEME_CHAN.equals(uri.getScheme());
		// Models may keep old chan URIs/objects across an extension update. Resolve the current owner.
		if (resource) {
			chan = ChanResourceAccess.resolveResourceChan(chan, uri);
			uri = ChanResourceAccess.canonicalize(uri);
		}
		if (key == null) {
			key = CacheManager.getInstance().getCachedFileKey(uri);
		}
		if (key == null) {
			return false;
		}
		int standardSize = ThumbnailDecoder.targetSize(MainApplication.getInstance().getResources());
		int targetSize = Math.max(standardSize, Math.min(ThumbnailSizing.MAX_EDGE, requestedSize));
		// Keep the public attachment/disk key unchanged (also used by reverse image search).
		long resourcesGeneration = resource ? chan.configuration.getResourcesGenerationInternal() : 0L;
		String memoryKey = ImageMemoryKey.create(chan.name, standardSize, key, resource, resourcesGeneration);
		String sizedMemoryKey = ImageMemoryKey.create(chan.name, targetSize, key, resource, resourcesGeneration);
		CachedMediaThumbnailIndex.Link sharedThumbnail = Preferences.isCachedMediaGalleryEnabled()
				? CachedMedia.sharedThumbnail(uri) : null;
		String sharedThumbnailKey = sharedThumbnail != null ? sharedThumbnail.thumbnailKey()
				: Preferences.isCachedMediaGalleryEnabled() ? CachedMedia.originalMediaKey(uri) : null;
		String sharedMemoryKey = sharedThumbnail != null ? ImageMemoryKey.create(sharedThumbnail.chanName(),
				targetSize, sharedThumbnail.thumbnailKey(), false, 0L) : null;
		Uri lookupUri = uri;
		boolean mainThread = ConcurrentUtils.isMain();
		if (mainThread) {
			cancel(target);
		}
		Bitmap memoryCachedBitmap;
		if (mainThread) {
			memoryCachedBitmap = getThumbnailFromMemory(memoryKey, sizedMemoryKey, sharedMemoryKey, lookupUri);
		} else {
			try (AuditDiagnostics.Scope scope = AuditDiagnostics.begin("Audit/ImageLoader/workerMainRoundTrip")) {
				memoryCachedBitmap = ConcurrentUtils.mainGet(() -> {
					try (AuditDiagnostics.Scope lookup = AuditDiagnostics.begin("Audit/ImageLoader/mainLookup")) {
						Bitmap bitmap = getThumbnailFromMemory(memoryKey, sizedMemoryKey, sharedMemoryKey, lookupUri);
						lookup.result(bitmap != null ? "hit" : "miss");
						return bitmap;
					}
				});
				scope.result(memoryCachedBitmap != null ? "hit" : "miss");
			}
		}
		if (resource && resourcesGeneration != ChanResourceAccess.resolveResourceChan(chan, uri)
				.configuration.getResourcesGenerationInternal()) {
			// A worker's main-thread cache lookup may span a configuration/extension replacement.
			// Follow the existing worker contract: do not enqueue asynchronous work from that caller.
			target.onResult(key, null, false, true);
			return false;
		}
		if (memoryCachedBitmap != null) {
			VideoDiagnostics.recordImageCacheBitmap("thumbnail_loader", "memory_hit", uri != null ? uri.toString() : null, null,
					"cache_only=" + fromCacheOnly + " target_px=" + targetSize, memoryCachedBitmap);
			target.onResult(key, memoryCachedBitmap, false, true);
			return true;
		} else if (!mainThread) {
			VideoDiagnostics.recordImageCache("thumbnail_loader", "miss", uri != null ? uri.toString() : null, null, "reason=worker_cache_only");
			// Don't enqueue tasks requested from non-main thread
			target.onResult(key, null, false, true);
			return false;
		}
		// Check "not found" images once per 5 minutes
		if (notFoundMap.contains(memoryKey)) {
			VideoDiagnostics.recordImageCache("thumbnail_loader", "miss", uri != null ? uri.toString() : null, null, "reason=negative_cache");
			target.onResult(key, null, !fromCacheOnly, true);
			return false;
		}
		target.currentKey = key;
		target.currentTaskKey = memoryKey;
		target.requestedSize = targetSize;
		target.expandedPreview = targetSize > standardSize;
		target.onStart();
		LoaderTask currentLoaderTask = loaderTasks.get(memoryKey);
		boolean startTask = currentLoaderTask == null ||
				currentLoaderTask.fromCacheOnly && !fromCacheOnly;
		LoaderTask registerLoaderTask = currentLoaderTask;
		VideoDiagnostics.recordImageCache("thumbnail_loader", startTask ? "queued" : "joined", uri != null ? uri.toString() : null, null,
				"cache_only=" + fromCacheOnly + " target_px=" + targetSize);
		if (startTask) {
			LoaderTask loaderTask = new LoaderTask(uri, chan, key, memoryKey, targetSize, fromCacheOnly,
					resourcesGeneration, sharedThumbnailKey, sharedMemoryKey, standardSize, sizedMemoryKey);
			registerLoaderTask = loaderTask;
			if (currentLoaderTask != null) {
				currentLoaderTask.cancel();
				loaderTask.callbacks.addAll(currentLoaderTask.callbacks);
			}
			loaderTasks.put(memoryKey, loaderTask);
			// Debounce without occupying a worker thread. Cache-only work does not need a network delay.
			ConcurrentUtils.HANDLER.postDelayed(loaderTask.startRunnable,
					fromCacheOnly || CachedMedia.isCachedThumbnail(uri) ? 0L : 500L);
		}
		registerLoaderTask.callbacks.add(target.taskCallback);
		return false;
	}

	private Bitmap getThumbnailFromMemory(String memoryKey, String sizedMemoryKey, String sharedMemoryKey, Uri uri) {
		if (!memoryKey.equals(sizedMemoryKey)) {
			Bitmap sized = freshMemoryThumbnail(sizedMemoryKey);
			if (sized != null) return sized;
		}
		Bitmap bitmap = sharedMemoryKey != null ? freshMemoryThumbnail(sharedMemoryKey) : null;
		if (bitmap != null) VideoDiagnostics.recordImageCacheBitmap("thumbnail_loader", "shared_memory_hit",
				uri.toString(), null, "source=thread_thumbnail", bitmap);
		return bitmap != null ? bitmap : freshMemoryThumbnail(memoryKey);
	}
}
