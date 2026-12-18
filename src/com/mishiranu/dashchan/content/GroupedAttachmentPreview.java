package com.mishiranu.dashchan.content;

import android.graphics.Bitmap;
import android.net.Uri;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.WeightedLruCache;
import com.mishiranu.dashchan.widget.AttachmentView;
import java.io.File;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** A published-post attachment tile can obtain a sharper preview from a completed local original. */
public final class GroupedAttachmentPreview {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> new Thread(r, "GroupedPreview"));
    private static final WeightedLruCache<Key, Bitmap> CACHE = new WeightedLruCache<>(24L * 1024 * 1024, 24,
            bitmap -> Math.max(1, bitmap.getAllocationByteCount()));
    private record Key(String uri, String path, long length, long modified, int width, int height, boolean crop) {}
    private final AttachmentView view;
    private Uri original;
    private Future<?> task;
    private long revision;
    private int width, height;
    private boolean crop;
    private boolean attempted;

    public GroupedAttachmentPreview(AttachmentView view) { this.view = view; }

    static void trimMemory() { WORKER.execute(() -> CACHE.trimToWeight(0)); }

    public void bind(Uri original) {
        if (!Objects.equals(this.original, original)) {
            reset();
            this.original = original;
        }
        layout();
    }

    public void reset() {
        cancel();
        original = null;
        attempted = false;
    }

    public void cancel() {
        revision++;
        if (task != null) task.cancel(true);
        task = null;
        attempted = false;
    }

    public void layout() {
        int w = view.getWidth(), h = view.getHeight();
        boolean c = view.isCropEnabled();
        if (width != w || height != h || crop != c) {
            cancel(); width = w; height = h; crop = c;
        }
        if (!attempted) refresh();
    }

    public void refresh() {
        if (original == null || !view.isAttachedToWindow() || width <= 0 || height <= 0 || !view.canImproveGroupedPreview()) return;
        cancel();
        attempted = true;
        Uri uri = original;
        int w = width, h = height;
        boolean c = crop;
        long request = revision, binding = view.getImageBindingGeneration();
        task = WORKER.submit(() -> {
            CacheManager cache = CacheManager.getInstance();
            try {
                File candidate = cache.getMediaFile(uri, false);
                if (candidate == null || !candidate.isFile()) return;
                if (!cache.isCompletedMediaFile(candidate, candidate.length(), candidate.lastModified())) {
                    // A tile opened during startup may precede the completed-media index.
                    cache.getCompletedMediaFiles(() -> Thread.currentThread().isInterrupted());
                    candidate = cache.getMediaFile(uri, false);
                }
                File file = candidate;
                if (file == null || !file.isFile()) return;
                long length = file.length(), modified = file.lastModified();
                if (length <= 0 || !cache.isCompletedMediaFile(file, length, modified)) return;
                Key key = new Key(uri.toString(), file.getPath(), length, modified, w, h, c);
                Bitmap bitmap = CACHE.get(key);
                if (bitmap == null) {
                    bitmap = ThumbnailDecoder.decodeStaticOriginal(file, w, h, c);
                    if (bitmap == null) return;
                    if (Thread.currentThread().isInterrupted() || !file.isFile() || file.length() != length
                            || file.lastModified() != modified || !cache.isCompletedMediaFile(file, length, modified)) {
                        bitmap.recycle(); return;
                    }
                    CACHE.put(key, bitmap);
                }
                Bitmap result = bitmap;
                ConcurrentUtils.HANDLER.post(() -> {
                    if (revision == request && view.isAttachedToWindow() && binding == view.getImageBindingGeneration()
                            && uri.equals(original) && cache.isCompletedMediaFile(file, length, modified)) {
                        view.applyGroupedOriginal(uri.toString(), binding, result);
                    }
                });
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException | RuntimeException | OutOfMemoryError ignored) {
                // The existing thumbnail remains visible when an original is absent or unreadable.
            }
        });
    }
}
