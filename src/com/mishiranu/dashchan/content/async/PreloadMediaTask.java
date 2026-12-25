package com.mishiranu.dashchan.content.async;

import com.mishiranu.dashchan.content.security.VaultStreams;
import com.mishiranu.dashchan.content.security.VaultCacheFiles;

import android.net.Uri;
import chan.content.Chan;
import chan.content.ChanPerformer;
import chan.content.ExtensionException;
import chan.content.InvalidResponseException;
import chan.http.HttpException;
import chan.http.HttpHolder;
import chan.http.HttpResponse;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.NetworkObserver;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Optional, bounded download. Never uses the foreground player's shared .part file. */
public final class PreloadMediaTask extends HttpHolderTask<Void, File> {
	private final Chan chan;
	private final Uri uri;
	private final long maxBytes;
	private final String networkMode;
	private final Runnable callback;

	public PreloadMediaTask(Chan chan, Uri uri, long maxBytes,
			String networkMode, Runnable callback) {
		super(chan);
		this.chan = chan;
		this.uri = uri;
		this.maxBytes = maxBytes;
		this.networkMode = networkMode;
		this.callback = callback;
	}

	public static boolean isNetworkAllowed(String networkMode) {
		return NetworkObserver.getInstance().getSnapshot().allowsPreload(networkMode);
	}

	private boolean allowed() {
		return !isCancelled() && isNetworkAllowed(networkMode);
	}

	@Override
	protected File run(HttpHolder holder) {
		File temporary = null;
		HttpResponse response = null;
		boolean complete = false;
		try {
			if (!allowed()) return null;
			CacheManager cache = CacheManager.getInstance();
			File destination = cache.getMediaFile(uri, false);
			if (destination == null) destination = cache.getMediaFileForWrite(uri);
			if (!cache.isCacheAvailable() || destination == null || destination.exists()) return null;
			ChanPerformer.ReadContentResult result = chan.performer.safe().onReadContent(
					new ChanPerformer.ReadContentData(uri, 10000, 10000, holder, -1L, -1L));
			response = result != null ? result.response : null;
			if (response == null || response.getResponseCode() != 200) return null;
			long length = response.getLength();
			// Check actual response headers before opening/reading the body, not just post metadata.
			if (length <= 0 || length > maxBytes || !allowed()) return null;
			temporary = VaultCacheFiles.temporary(destination);
			try (InputStream input = response.open(); java.io.OutputStream output = VaultStreams.writeMedia(temporary, destination, length)) {
				byte[] buffer = new byte[8192];
				long received = 0;
				// The gallery's network callback interrupts this holder on a disallowed network.
				// Do not perform a ConnectivityManager binder round-trip for every 8 KiB chunk.
				while (!isCancelled()) {
					int count = input.read(buffer);
					if (count < 0) {
						complete = received == length && allowed();
						break;
					}
					if (received + count > length || received + count > maxBytes || isCancelled()) return null;
					output.write(buffer, 0, count);
					received += count;
				}
			}
			if (VaultCacheFiles.packed(temporary)) {
				boolean ready = complete;
				complete = false;  // All packed I/O, including cleanup, belongs to this worker.
				if (ready && allowed() && cache.beginMediaWrite(destination, true)) {
					boolean published = false;
					try {
						if (allowed() && cache.isCacheAvailable() && !destination.exists()) {
							VaultCacheFiles.move(temporary, destination);
							published = true;
						}
					} finally { cache.finishMediaWrite(destination, published); }
				}
				return null;
			}
			return complete ? temporary : null;
		} catch (IOException | HttpException | ExtensionException | InvalidResponseException e) {
			// Best effort only: no retries, notifications, or media/session URLs in logs.
			complete = false;
			return null;
		} finally {
			if (response != null) response.cleanupAndDisconnect();
			if (!complete && temporary != null) {
				if (VaultCacheFiles.packed(temporary) && Thread.currentThread().isInterrupted()) {
					VaultCacheFiles.discardPreload(temporary);
				} else temporary.delete();
			}
		}
	}

	@Override
	protected void onComplete(File temporary) {
		// Publish on the UI thread: a gallery switch cancels this task before starting foreground I/O.
		if (temporary != null) {
			CacheManager cache = CacheManager.getInstance();
			File destination = cache.getMediaFile(uri, false);
			if (destination == null) destination = cache.getMediaFileForWrite(uri);
			if (allowed() && cache.isCacheAvailable() && destination != null && !destination.exists()
					&& VaultStreams.protectedFile(temporary) == VaultStreams.protectedFile(destination)
					&& temporary.renameTo(destination)) {
				cache.handleDownloadedFile(destination, true);
			}
			temporary.delete();
		}
		callback.run();
	}

	@Override
	protected void onCancel(File temporary) {
		if (temporary != null) temporary.delete();
	}
}
