package com.mishiranu.dashchan.content.async;

import com.mishiranu.dashchan.content.security.VaultStreams;
import com.mishiranu.dashchan.content.security.VaultCacheFiles;
import com.mishiranu.dashchan.content.security.VaultArchive;
import com.mishiranu.dashchan.content.security.ArchiveWrite;

import android.net.Uri;
import android.util.Log;
import chan.content.Chan;
import chan.content.ChanConfiguration;
import chan.content.ChanResourceAccess;
import chan.content.ChanManager;
import chan.content.ChanPerformer;
import chan.content.ExtensionException;
import chan.content.InvalidResponseException;
import chan.http.HttpException;
import chan.http.HttpHolder;
import chan.http.HttpResponse;
import chan.util.DataFile;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.LocalArchiveManager;
import com.mishiranu.dashchan.content.model.ErrorItem;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

public class ReadFileTask extends HttpHolderTask<long[], Boolean> {
	private static final int CONNECT_TIMEOUT = 15000;
	private static final int READ_TIMEOUT = 15000;
	private static final int UPDATE_READ_TIMEOUT = 30000;

	public interface Callback {
		void onStartDownloading();
		void onFinishDownloading(boolean success, Uri uri, DataFile file, ErrorItem errorItem);
		default void onCancelDownloading() {}
		void onUpdateProgress(long progress, long progressMax);
	}

	public interface FileCallback extends Callback {
		void onFinishDownloading(boolean success, Uri uri, File file, ErrorItem errorItem);

		@Override
		default void onFinishDownloading(boolean success, Uri uri, DataFile file, ErrorItem errorItem) {
			File realFile = file.getFileOrUri().first;
			if (realFile == null) {
				throw new IllegalStateException();
			}
			onFinishDownloading(success, uri, realFile, errorItem);
		}
	}

	private final Callback callback;
	private final Chan chan;
	private final Uri fromUri;
	private final DataFile toFile;
	private final File cachedMediaFile;
	private final boolean overwrite;
	private final byte[] checkSha256;
	private final ChanManager.Fingerprints checkFingerprints;

	private java.util.function.IntPredicate mediaBudget;
	private boolean archive;
	private ErrorItem errorItem;

	private volatile boolean loadingStarted, destinationOpened;
	private ArchiveWrite archiveWrite;
	private File stagedCacheFile;
	private OutputStream openDestination() throws IOException {
		if (stagedCacheFile != null) {
			destinationOpened = true;
			return VaultStreams.write(stagedCacheFile);
		}
		if (toFile instanceof VaultArchive) {
			archiveWrite = VaultArchive.begin(toFile, false);
			return archiveWrite.output();
		}
		if (toFile.getTarget().isExternal()) {
			archiveWrite = ArchiveWrite.beginDocument(toFile, !archive);
			return archiveWrite.output();
		}
		OutputStream result = toFile.openOutputStream();
		destinationOpened = true;
		return result;
	}

	private final TimedProgressHandler progressHandler = new TimedProgressHandler() {
		@Override
		public void onProgressChange(long progress, long progressMax) {
			notifyProgress(new long[] {progress, progressMax});
		}
	};

	public static ReadFileTask createCachedMediaFile(FileCallback callback, Chan chan,
			Uri fromUri, File cachedMediaFile) {
		DataFile toFile = DataFile.obtainCacheFile(cachedMediaFile);
		return new ReadFileTask(callback, chan, fromUri, toFile, null, true, null, null);
	}

	public static ReadFileTask createBoundedCachedMediaFile(FileCallback callback, Chan chan,
			Uri uri, File file, java.util.function.IntPredicate mediaBudget) {
		ReadFileTask task = new ReadFileTask(callback, chan, uri, DataFile.obtainCacheFile(file),
				null, false, null, null);
		task.mediaBudget = mediaBudget;
		return task;
	}

	public static ReadFileTask createShared(Callback callback, Chan chan, Uri fromUri, DataFile toFile,
			boolean overwrite, byte[] checkSha256, ChanManager.Fingerprints checkFingerprints, boolean archive) {
		File cachedMediaFile = CacheManager.getInstance().getMediaFile(fromUri, true);
		if (cachedMediaFile == null || !cachedMediaFile.exists() ||
				!"file".equals(fromUri.getScheme()) && CacheManager.getInstance().cancelCachedMediaBusy(cachedMediaFile)) {
			cachedMediaFile = null;
		}
		ReadFileTask task = new ReadFileTask(callback, chan, fromUri, toFile, cachedMediaFile,
				overwrite, checkSha256, checkFingerprints);
		task.archive = archive;
		return task;
	}

	private ReadFileTask(Callback callback, Chan chan, Uri fromUri, DataFile toFile, File cachedMediaFile,
			boolean overwrite, byte[] checkSha256, ChanManager.Fingerprints checkFingerprints) {
		super(chan);
		this.callback = callback;
		this.chan = chan;
		this.fromUri = fromUri;
		this.toFile = toFile;
		this.cachedMediaFile = cachedMediaFile;
		this.overwrite = overwrite;
		this.checkSha256 = checkSha256;
		this.checkFingerprints = checkFingerprints;
	}

	@Override
	protected void onPrepare() {
		callback.onStartDownloading();
	}

	private static void copyStream(InputStream input, OutputStream output,
			TimedProgressHandler progressHandler, MessageDigest digest) throws IOException {
		byte[] data = new byte[8192];
		int count;
		long read = 0;
		while ((count = input.read(data)) != -1) {
			output.write(data, 0, count);
			read += count;
			progressHandler.updateProgress(read);
			if (digest != null) {
				digest.update(data, 0, count);
			}
		}
	}

	@Override
	protected Boolean run(HttpHolder holder) {
		CacheManager cacheManager = CacheManager.getInstance();
		File outputFile = toFile.getTarget() == DataFile.Target.CACHE ? toFile.getFileOrUri().first : null;
		File cacheDestination = cacheManager.isOwnedMedia(outputFile) ? outputFile : null;
		if (mediaBudget != null && (cacheDestination == null || !mediaBudget.test(0))) {
			errorItem = new ErrorItem(ErrorItem.Type.DOWNLOAD);
			return false;
		}
		if (mediaBudget != null && cacheManager.isMediaReadable(cacheDestination)) return true;
		if (cacheDestination != null && !cacheManager.beginMediaWrite(cacheDestination, mediaBudget != null)) {
			errorItem = new ErrorItem(R.string.cache_is_unavailable);
			return false;
		}
		if (VaultCacheFiles.packed(cacheDestination)) {
			stagedCacheFile = VaultCacheFiles.sibling(cacheDestination, cacheDestination.getName() + ".part");
		}
		File cachedMediaFile = this.cachedMediaFile;
		if (cachedMediaFile != null && !cacheManager.isMediaReadable(cachedMediaFile)) cachedMediaFile = null;
		boolean success = false;
		try {
			loadingStarted = true;
			boolean updateApk = toFile.getTarget() == DataFile.Target.UPDATES;
			File updateFile = updateApk ? toFile.getFileOrUri().first : null;
			if (updateFile != null) {
				try { com.mishiranu.dashchan.content.update.DownloadedApk.invalidate(updateFile); }
				catch (IOException e) { errorItem = new ErrorItem(ErrorItem.Type.DOWNLOAD); return false; }
			}
			MessageDigest digest = null;
			if (checkSha256 != null || updateApk) {
				try {
					digest = MessageDigest.getInstance("SHA-256");
				} catch (NoSuchAlgorithmException e) {
					throw new RuntimeException(e);
				}
			}
			// noinspection StatementWithEmptyBody
			if (!overwrite && toFile.exists()) {
				// Do nothing
			} else if (cachedMediaFile != null) {
				progressHandler.setInputProgressMax(VaultStreams.size(cachedMediaFile));
				try (InputStream input = VaultStreams.read(cachedMediaFile);
						OutputStream output = openDestination()) {
					copyStream(input, output, progressHandler, digest);
				} catch (IOException e) {
					ErrorItem.Type type = getErrorTypeFromExceptionAndHandle(e);
					errorItem = new ErrorItem(type != null ? type : ErrorItem.Type.UNKNOWN);
					return false;
				}
			} else if ("file".equals(fromUri.getScheme())) {
				// A cache file may disappear between listing and Save. Never retry it over HTTP.
				errorItem = new ErrorItem(ErrorItem.Type.DOWNLOAD);
				return false;
			} else if (LocalArchiveManager.RESOURCE_SCHEME.equals(fromUri.getScheme())) {
				try (InputStream input = LocalArchiveManager.openResource(fromUri)) {
					if (input == null) {
						throw new FileNotFoundException("Local archive resource is missing");
					}
					try (OutputStream output = openDestination()) {
						copyStream(input, output, progressHandler, digest);
					}
				} catch (IOException e) {
					ErrorItem.Type type = getErrorTypeFromExceptionAndHandle(e);
					errorItem = new ErrorItem(type != null ? type : ErrorItem.Type.UNKNOWN);
					return false;
				}
			} else if (ChanConfiguration.SCHEME_CHAN.equals(fromUri.getScheme())) {
				try (OutputStream output = openDestination()) {
					Chan resourceChan = ChanResourceAccess.resolveResourceChan(chan, fromUri);
					if (!resourceChan.configuration.readResourceUri(fromUri, output)) {
						throw HttpException.createNotFoundException();
					}
				} catch (IOException e) {
					ErrorItem.Type type = getErrorTypeFromExceptionAndHandle(e);
					errorItem = new ErrorItem(type != null ? type : ErrorItem.Type.UNKNOWN);
					return false;
				}
			} else {
				File regularFile = toFile.getFileOrUri().first;
				if (regularFile != null) {
					MessageDigest downloadDigest = digest;
					try {
						int readTimeout = toFile.getTarget() == DataFile.Target.UPDATES
								? UPDATE_READ_TIMEOUT : READ_TIMEOUT;
						if (VaultStreams.protectedFile(regularFile) && !com.mishiranu.dashchan.content.security.ProfileVault.available())
							throw new IOException("Cache locked");
						destinationOpened = true;
						RetryableMediaDownload.download(chan, fromUri, holder,
								stagedCacheFile != null ? stagedCacheFile : regularFile, 0L,
								CONNECT_TIMEOUT, readTimeout, new RetryableMediaDownload.Callback() {
									@Override
									public boolean isCancelled() {
										return ReadFileTask.this.isCancelled();
									}

									@Override
									public void onInit(long total) {
										progressHandler.setInputProgressMax(total);
									}

									@Override
									public void beforeWrite(int count) throws IOException {
										if (mediaBudget != null && !mediaBudget.test(count)) {
											throw new java.io.InterruptedIOException("Media prefetch budget exhausted");
										}
									}

									@Override
									public void onBytes(byte[] buffer, int count) {
										if (downloadDigest != null) {
											downloadDigest.update(buffer, 0, count);
										}
									}

									@Override
									public void onProgress(long position, long total) {
										if (total >= 0L) {
											progressHandler.setInputProgressMax(total);
										}
										progressHandler.updateProgress(position);
									}

									@Override
									public void onRestart() {
										if (downloadDigest != null) {
											downloadDigest.reset();
										}
										progressHandler.updateProgress(0L);
									}
								});
					} catch (RetryableMediaDownload.RangeNotSupportedException e) {
						errorItem = new ErrorItem(ErrorItem.Type.INVALID_RESPONSE);
						return false;
					} catch (IOException e) {
						ErrorItem.Type errorType = getErrorTypeFromExceptionAndHandle(e);
						errorItem = errorType == ErrorItem.Type.NO_ACCESS_TO_MEMORY
								&& toFile.getTarget() == DataFile.Target.CACHE
								? new ErrorItem(R.string.cache_is_unavailable)
								: new ErrorItem(errorType != null ? errorType : ErrorItem.Type.DOWNLOAD);
						return false;
					}
				} else {
					ChanPerformer.ReadContentResult result = chan.performer.safe()
							.onReadContent(new ChanPerformer.ReadContentData(fromUri,
									CONNECT_TIMEOUT, READ_TIMEOUT, holder, -1, -1));
					HttpResponse response = result != null ? result.response : null;
					if (response == null) {
						errorItem = new ErrorItem(ErrorItem.Type.DOWNLOAD);
						return false;
					}
					progressHandler.setInputProgressMax(response.getLength());
					try (InputStream input = response.open();
							OutputStream output = openDestination()) {
						copyStream(input, output, progressHandler, digest);
						if (archiveWrite != null && archive && (archiveWrite.bytes() == 0 || response.getLength() > 0
								&& response.getLength() != archiveWrite.bytes())) throw new java.io.EOFException("Short archive media");
					} catch (IOException e) {
						ErrorItem.Type errorType = getErrorTypeFromExceptionAndHandle(e);
						if (errorType != null) {
							errorItem = new ErrorItem(errorType);
							return false;
						} else {
							throw response.fail(e);
						}
					} finally {
						response.cleanupAndDisconnect();
					}
				}
			}
			byte[] downloadedSha256 = digest != null ? digest.digest() : null;
			if (checkSha256 != null) {
				if (!Arrays.equals(downloadedSha256, checkSha256)) {
					Log.e("ReadFileTask", "SHA-256 validation failed: requested " +
							Arrays.toString(checkSha256) + ", got " + Arrays.toString(downloadedSha256));
					errorItem = new ErrorItem(ErrorItem.Type.INVALID_RESPONSE);
					return false;
				}
			}
			if (checkFingerprints != null) {
				String errorReason = null;
				File file = toFile.getFileOrUri().first;
				if (file == null) {
					errorReason = "not a regular file";
				} else {
					ChanManager.Fingerprints fingerprints = ChanManager.getInstance().getFingerprints(file);
					if (fingerprints == null) {
						errorReason = "invalid file";
					} else {
						if (!checkFingerprints.equals(fingerprints)) {
							errorReason = "fingerprints do not match";
						}
					}
				}
				if (errorReason != null) {
					Log.e("ReadFileTask", "Fingerprint validation failed: " + errorReason);
					errorItem = new ErrorItem(ErrorItem.Type.INVALID_RESPONSE);
					return false;
				}
			}
			if (updateFile != null) {
				try {
					com.mishiranu.dashchan.content.update.DownloadedApk.record(updateFile, downloadedSha256);
				} catch (IOException e) {
					errorItem = new ErrorItem(ErrorItem.Type.DOWNLOAD);
					return false;
				}
			}
			if (archiveWrite != null) {
				try { archiveWrite.commit(() -> !isCancelled()); }
				catch (IOException e) { errorItem = new ErrorItem(ErrorItem.Type.DOWNLOAD); return false; }
			}
			if (stagedCacheFile != null && destinationOpened) {
				try {
					if (isCancelled()) throw new java.io.InterruptedIOException();
					VaultCacheFiles.move(stagedCacheFile, cacheDestination);
				} catch (IOException e) { errorItem = new ErrorItem(ErrorItem.Type.DOWNLOAD); return false; }
			}
			success = true;
			return true;
		} catch (ExtensionException | HttpException | InvalidResponseException e) {
			errorItem = e.getErrorItemAndHandle();
			return false;
		} finally {
			if (archiveWrite != null) archiveWrite.close();
			if (stagedCacheFile != null) {
				if (!success && destinationOpened) stagedCacheFile.delete();
			} else if (!success && destinationOpened) {
				toFile.delete();
			}
			File file = toFile.getFileOrUri().first;
			if (cacheDestination != null) cacheManager.finishMediaWrite(cacheDestination, success);
			else if (file != null) cacheManager.handleDownloadedFile(file, success);
			if (chan.name != null) {
				chan.configuration.commit();
			}
		}
	}

	public static ErrorItem.Type getErrorTypeFromExceptionAndHandle(IOException exception) {
		if (exception instanceof FileNotFoundException) {
			exception.printStackTrace();
			return ErrorItem.Type.NO_ACCESS_TO_MEMORY;
		} else {
			String message = exception.getMessage();
			if (message != null && message.contains("ENOSPC")) {
				exception.printStackTrace();
				return ErrorItem.Type.INSUFFICIENT_SPACE;
			}
		}
		return null;
	}

	@Override
	protected void onProgress(long[] values) {
		callback.onUpdateProgress(values[0], values[1]);
	}

	@Override
	protected void onComplete(Boolean success) {
		callback.onFinishDownloading(success, fromUri, toFile, errorItem);
	}

	public boolean isDownloadingFromCache() {
		return cachedMediaFile != null;
	}

	public String getFileName() {
		return toFile.getName();
	}

	@Override
	public void cancel() {
		super.cancel();

		if (loadingStarted && destinationOpened) {
			toFile.delete();
			File file = toFile.getFileOrUri().first;
			if (file != null) {
				CacheManager.getInstance().handleDownloadedFile(file, false);
			}
		}
		callback.onCancelDownloading();
	}
}
