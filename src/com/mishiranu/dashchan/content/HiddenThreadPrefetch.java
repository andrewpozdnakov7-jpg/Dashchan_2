package com.mishiranu.dashchan.content;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import chan.content.Chan;
import com.mishiranu.dashchan.content.async.ReadFileTask;
import com.mishiranu.dashchan.content.model.AttachmentItem;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import java.io.File;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.function.Consumer;

public final class HiddenThreadPrefetch {
	private static final int MAX_BYTES = 16 * 1024 * 1024;
	private static final int MAX_FILE_BYTES = 4 * 1024 * 1024;
	private static final int MAX_FILES = 32;

	private final HashSet<Uri> attempted = new HashSet<>();
	private final ArrayDeque<AttachmentItem> pending = new ArrayDeque<>();
	private volatile boolean active;
	private volatile long session;
	private int remaining = MAX_BYTES;
	private ReadFileTask task;

	public void resume() { active = true; }

	public void pause() {
		active = false;
		session++;
		pending.clear();
		if (task != null) {
			task.cancel();
			task = null;
		}
	}

	public void offer(Context context, Chan chan, String board, List<AttachmentItem> visible,
			Consumer<AttachmentItem> changed) {
		Context app = context.getApplicationContext();
		if (!allowed(app, chan, board)) return;
		pending.clear();
		for (AttachmentItem item : visible) {
			if (pending.size() >= MAX_FILES) break;
			pending.add(item);
		}
		startNext(app, chan, board, changed);
	}

	private boolean allowed(Context context, Chan chan, String board) {
		return active && HiddenThreadSettings.prefetch() && HiddenThreadSettings.autoRead(chan.name, board)
				&& HiddenThreadMedia.available(context) && !Preferences.isSfwMode()
				&& DataRetention.get(DataRetention.Category.MEDIA).usesDisk() && unmetered(context);
	}

	private static boolean unmetered(Context context) {
		ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
		if (manager == null || manager.isActiveNetworkMetered()) return false;
		NetworkCapabilities capabilities = manager.getNetworkCapabilities(manager.getActiveNetwork());
		return capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
				&& capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
	}

	private synchronized boolean canFit(int bytes) { return bytes <= remaining; }

	private synchronized boolean consume(int bytes) {
		if (bytes > remaining) {
			remaining = 0;
			return false;
		}
		remaining -= bytes;
		return true;
	}

	private void startNext(Context context, Chan chan, String board,
			Consumer<AttachmentItem> changed) {
		if (task != null || !allowed(context, chan, board)) return;
		while (!pending.isEmpty() && attempted.size() < MAX_FILES && canFit(1)) {
			AttachmentItem item = pending.removeFirst();
			int size = item.getSize();
			if (size <= 0 || size > MAX_FILE_BYTES || !canFit(size) || item.isMarkedSpoiler()
					|| !item.hasOriginalFile() || !HiddenThreadMedia.pngName(item.getFileName(chan))) continue;
			Uri uri = item.getFileUri(chan);
			if (uri == null || (!"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme()))
					|| uri.getHost() == null || !chan.locator.isChanHost(uri.getHost()) || attempted.contains(uri)) continue;
			File cached = HiddenThreadMedia.cached(uri);
			if (cached != null && cached.isFile()) continue;
			File destination = CacheManager.getInstance().getMediaFileForWrite(uri);
			if (destination == null) continue;
			attempted.add(uri);
			long token = session;
			int[] fileBytes = {0};
			ReadFileTask.FileCallback callback = new ReadFileTask.FileCallback() {
				@Override public void onStartDownloading() {}
				@Override public void onUpdateProgress(long progress, long max) {}

				@Override public void onFinishDownloading(boolean success, Uri uri, File file, ErrorItem error) {
					if (token != session) return;
					task = null;
					if (success && allowed(context, chan, board)) changed.accept(item);
					startNext(context, chan, board, changed);
				}

				@Override public void onCancelDownloading() {
					if (token == session) task = null;
				}
			};
			task = ReadFileTask.createBoundedCachedMediaFile(callback, chan, uri, destination, count -> {
				if (token != session || !allowed(context, chan, board)) return false;
				fileBytes[0] += count;
				return consume(count) && fileBytes[0] <= MAX_FILE_BYTES;
			});
			task.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
			return;
		}
	}
}
