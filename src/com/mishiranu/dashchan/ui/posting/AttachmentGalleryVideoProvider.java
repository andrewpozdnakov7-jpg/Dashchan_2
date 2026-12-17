package com.mishiranu.dashchan.ui.posting;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.CancellationSignal;
import android.util.Size;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.VideoRequest;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class AttachmentGalleryVideoProvider {
	private static final long WAIT_MS = 50;
	// A stalled content provider holds one slot across all picker sessions.
	private static final ThreadPoolExecutor PROVIDER = new ThreadPoolExecutor(1, 1, 15, TimeUnit.SECONDS,
			new SynchronousQueue<>(), task -> new Thread(task, "AttachmentVideoProvider"));
	static { PROVIDER.allowCoreThreadTimeOut(true); }

	static Bitmap load(ContentResolver resolver, Uri uri, int size, CancellationSignal request, VideoRequest trace) {
		request.throwIfCanceled();
		CancellationSignal provider = new CancellationSignal();
		CompletableFuture<Bitmap> result = new CompletableFuture<>();
		try {
			PROVIDER.execute(() -> {
				try {
					Bitmap bitmap = resolver.loadThumbnail(uri, new Size(size, size), provider);
					if (!result.complete(bitmap) && bitmap != null) bitmap.recycle();
				} catch (IOException | RuntimeException | OutOfMemoryError error) {
					result.completeExceptionally(error);
				}
			});
		} catch (RejectedExecutionException error) {
			if (trace != null) trace.recordFailure("provider_busy");
			return null;
		}
		try {
			Bitmap bitmap = result.get(WAIT_MS, TimeUnit.MILLISECONDS);
			if (request.isCanceled() && bitmap != null) bitmap.recycle();
			request.throwIfCanceled();
			return bitmap;
		} catch (TimeoutException error) {
			if (trace != null) trace.recordFailure("provider_timeout");
		} catch (ExecutionException error) {
			if (trace != null) trace.recordFailure("provider_io_fallback");
			return null;
		} catch (InterruptedException error) {
			Thread.currentThread().interrupt();
		}
		if (!result.cancel(false)) result.thenAccept(bitmap -> { if (bitmap != null) bitmap.recycle(); });
		// Cancellation can call into the remote provider. The fallback can start independently.
		ConcurrentUtils.PARALLEL_EXECUTOR.execute(provider::cancel);
		request.throwIfCanceled();
		return null;
	}

	private AttachmentGalleryVideoProvider() {}
}
