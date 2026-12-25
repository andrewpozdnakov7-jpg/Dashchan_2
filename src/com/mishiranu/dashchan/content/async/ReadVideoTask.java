package com.mishiranu.dashchan.content.async;

import com.mishiranu.dashchan.content.security.VaultStreams;
import com.mishiranu.dashchan.content.security.VaultCacheFiles;

import android.net.Uri;
import chan.content.Chan;
import chan.content.ExtensionException;
import chan.content.InvalidResponseException;
import chan.http.HttpException;
import chan.http.HttpHolder;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.LocalArchiveManager;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

public class ReadVideoTask extends HttpHolderTask<long[], Boolean> {
	private static final int CONNECT_TIMEOUT = 15000;
	private static final int READ_TIMEOUT = 15000;

	private final Callback callback;
	private final Chan chan;
	private final Uri uri;
	private final long start;
	private final File file;
	private final File partialFile;

	private ErrorItem errorItem;
	private boolean disallowRangeRequests;
	private final boolean localArchiveResource;

	public interface Callback {
		void onReadVideoInit(File partialFile);
		void onReadVideoProgressUpdate(long progress, long progressMax);
		void onReadVideoRangeUpdate(long start, long end);
		void onReadVideoSuccess(boolean partial, File file);
		void onReadVideoFail(boolean partial, ErrorItem errorItem, boolean disallowRangeRequests);
	}

	private final TimedProgressHandler progressHandler = new TimedProgressHandler() {
		@Override
		public void onProgressChange(long progress, long progressMax) {
			notifyProgress(new long[] {progress, progressMax});
		}
	};

	public ReadVideoTask(Callback callback, Chan chan, Uri uri, File file, long start) {
		super(chan);
		this.callback = callback;
		this.chan = chan;
		this.uri = uri;
		this.start = start;
		localArchiveResource = LocalArchiveManager.RESOURCE_SCHEME.equals(uri.getScheme());
		this.file = file;
		partialFile = file != null ? VaultCacheFiles.sibling(file, file.getName() + ".part") : null;
	}

	@Override
	protected Boolean run(HttpHolder holder) {
		if (file == null || partialFile == null) {
			errorItem = new ErrorItem(R.string.cache_is_unavailable);
			return false;
		}
		CacheManager cacheManager = CacheManager.getInstance();
		if ((start <= 0 || localArchiveResource) && !cacheManager.beginMediaWrite(file)) {
			errorItem = new ErrorItem(R.string.cache_is_unavailable);
			return false;
		}
		boolean success = false;
		try {
			if (localArchiveResource) {
				try (InputStream input = LocalArchiveManager.openResource(uri);
						java.io.OutputStream output = VaultStreams.writeMedia(partialFile, file, -1)) {
					if (input == null) {
						throw new IOException("Local archive resource is missing");
					}
					if (!VaultStreams.protectedFile(file)) ConcurrentUtils.mainGet(() -> {
						callback.onReadVideoInit(partialFile);
						return null;
					});
					byte[] buffer = new byte[8192];
					long progress = 0L;
					int count;
					while ((count = input.read(buffer)) >= 0) {
						if (isCancelled()) {
							throw new IOException("Cancelled");
						}
						if (count > 0) {
							output.write(buffer, 0, count);
							progress += count;
							progressHandler.updateProgress(progress);
						}
					}
				}
				publish();
				success = true;
				return true;
			}
			RetryableMediaDownload.download(chan, uri, holder, partialFile, start,
					CONNECT_TIMEOUT, READ_TIMEOUT, new RetryableMediaDownload.Callback() {
						@Override
						public boolean isCancelled() {
							return ReadVideoTask.this.isCancelled();
						}

						@Override
						public void onInit(long total) {
							if (start <= 0) {
								progressHandler.setInputProgressMax(total);
								if (!VaultStreams.protectedFile(file)) ConcurrentUtils.mainGet(() -> {
									callback.onReadVideoInit(partialFile);
									return null;
								});
							}
						}

						@Override
						public void onProgress(long position, long total) {
							if (start <= 0) {
								if (total >= 0L) {
									progressHandler.setInputProgressMax(total);
								}
								progressHandler.updateProgress(position);
							} else {
								notifyProgress(new long[] {position - start});
							}
						}

						@Override
						public void onRestart() {
							if (start <= 0) {
								progressHandler.updateProgress(0L);
							}
						}
					});
			if (start <= 0) publish();
			success = true;
			return true;
		} catch (VaultCacheFiles.CapacityException e) {
			errorItem = new ErrorItem(R.string.vault_video_cache_capacity);
			return false;
		} catch (RetryableMediaDownload.RangeNotSupportedException e) {
			errorItem = new ErrorItem(ErrorItem.Type.INVALID_RESPONSE);
			disallowRangeRequests = start > 0;
			return false;
		} catch (IOException e) {
			ErrorItem.Type errorType = ReadFileTask.getErrorTypeFromExceptionAndHandle(e);
			errorItem = errorType == ErrorItem.Type.NO_ACCESS_TO_MEMORY ? new ErrorItem(R.string.cache_is_unavailable)
					: new ErrorItem(errorType != null ? errorType : ErrorItem.Type.DOWNLOAD);
			return false;
		} catch (ExtensionException | HttpException | InvalidResponseException e) {
			errorItem = e.getErrorItemAndHandle();
			return false;
		} finally {
			if (start <= 0 || localArchiveResource) {
				if (!success) partialFile.delete();
				CacheManager.getInstance().handleDownloadedFile(partialFile, false);
				cacheManager.finishMediaWrite(file, success);
				if (chan.name != null) {
					chan.configuration.commit();
				}
			}
		}
	}

	private void publish() throws IOException {
		if (isCancelled()) throw new java.io.InterruptedIOException();
		VaultCacheFiles.move(partialFile, file);
	}

	@Override
	protected void onProgress(long[] values) {
		if (start > 0 && !localArchiveResource) {
			callback.onReadVideoRangeUpdate(start, start + values[0]);
		} else {
			callback.onReadVideoProgressUpdate(values[0], values[1]);
		}
	}

	@Override
	protected void onComplete(Boolean success) {
		if (success) {
			callback.onReadVideoSuccess(!localArchiveResource && start > 0, file);
		} else {
			callback.onReadVideoFail(start > 0, errorItem, disallowRangeRequests);
		}
	}

	public boolean isError() {
		return errorItem != null;
	}
}
