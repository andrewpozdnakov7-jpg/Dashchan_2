package com.mishiranu.dashchan.content.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ServiceInfo;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.PowerManager;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.DisplayMetrics;
import android.util.Pair;
import android.view.HapticFeedbackConstants;
import android.view.View;
import androidx.core.app.NotificationCompat;
import chan.content.Chan;
import chan.content.ChanManager;
import chan.util.CommonUtils;
import chan.util.DataFile;
import com.mishiranu.dashchan.content.security.VaultArchive;
import com.mishiranu.dashchan.content.security.ArchiveWrite;
import com.mishiranu.dashchan.content.security.ProfileVault;
import chan.util.StringUtils;
import com.mishiranu.dashchan.ui.MainNavigationIntent;
import com.mishiranu.dashchan.C;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.DataRetention;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.DownloadDirectoryPolicy;
import com.mishiranu.dashchan.content.LocaleManager;
import com.mishiranu.dashchan.content.OpenFileActivity;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.async.ExecutorTask;
import com.mishiranu.dashchan.content.async.ReadFileTask;
import com.mishiranu.dashchan.content.database.ChanDatabase;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.content.model.FileHolder;
import com.mishiranu.dashchan.util.AndroidUtils;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.IOUtils;
import com.mishiranu.dashchan.util.MimeTypes;
import com.mishiranu.dashchan.util.WeakObservable;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;

public class DownloadService extends BaseService implements ReadFileTask.Callback {
	private static final ExecutorService SINGLE_THREAD_EXECUTOR = Executors.newSingleThreadExecutor();

	private static final String ACTION_CANCEL = "cancel";
	private static final String ACTION_RETRY = "retry";

	private NotificationManager notificationManager;
	private int notificationColor;
	private PowerManager.WakeLock wakeLock;

	private Thread notificationsWorker;
	private final LinkedBlockingQueue<NotificationData> notificationsQueue = new LinkedBlockingQueue<>();
	private boolean isForegroundWorker;

	private final WeakObservable<Callback> callbacks = new WeakObservable<>();
	private final ConcurrentHashMap<String, DataFile> cachedDirectories = new ConcurrentHashMap<>();

	private Request primaryRequest;
	private final ArrayList<DirectRequest> directRequests = new ArrayList<>();
	private final ArrayList<java.util.function.Consumer<Boolean>> storageWaiters = new ArrayList<>();

	private final LinkedHashMap<String, TaskData> queuedTasks = new LinkedHashMap<>();
	private final LinkedHashMap<String, TaskData> successTasks = new LinkedHashMap<>();
	private final LinkedHashMap<String, TaskData> errorTasks = new LinkedHashMap<>();
	private Pair<TaskData, ReadFileTask> activeTask;
	private TaskData activePreparingTask;
	private Future<?> activePreparingFuture;
	private DataFile activeTaskDataFile;
	private volatile TaskData activeInputTask;
	private Future<?> activeInputFuture;
	private DataFile lastSuccessTaskDataFile;

	private NotificationCompat.Builder builder;

	private int progress;
	private int progressMax;
	private long lastUpdate;

	private static final int RETRY_QUEUE_V1 = 0x534c5201;
	private static File getSavedDownloadRetryFile() {
		return CacheManager.getInstance().getInternalCacheFile("saved-download-retry");
	}

	@Override
	protected void attachBaseContext(Context newBase) {
		super.attachBaseContext(LocaleManager.getInstance().apply(newBase));
	}

	@Override
	public void onCreate() {
		super.onCreate();

		notificationsWorker = new Thread(notificationsRunnable, "DownloadServiceNotificationThread");
		notificationsWorker.start();
		notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
		ThemeEngine.Theme theme = ThemeEngine.attachAndApply(this);
		int notificationColor = theme.accent;
		this.notificationColor = notificationColor;
		notificationManager.createNotificationChannel
				(new NotificationChannel(C.NOTIFICATION_CHANNEL_DOWNLOADING,
						getString(R.string.downloads), NotificationManager.IMPORTANCE_LOW));
		notificationManager.createNotificationChannel(AndroidUtils
				.createHeadsUpNotificationChannel(C.NOTIFICATION_CHANNEL_DOWNLOADING_COMPLETE,
						getString(R.string.completed_downloads)));
		PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
		wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
				getPackageName() + ":DownloadServiceWakeLock");
		wakeLock.setReferenceCounted(false);
		addOnDestroyListener(ChanDatabase.getInstance().requireCookies());
		SINGLE_THREAD_EXECUTOR.execute(() -> DataFile.recoverStagedDownloads(getApplicationContext()));
	}

	@Override
	public void onDestroy() {
		super.onDestroy();

		if (!errorTasks.isEmpty()) {
			// Preserve existing error tasks for "retry" notification button
			android.util.AtomicFile file = new android.util.AtomicFile(getSavedDownloadRetryFile());
			ArrayList<TaskData> retries = new ArrayList<>(errorTasks.values());
			retries.removeIf(task -> !task.canPersistRetry());
			Parcel parcel = Parcel.obtain();
			FileOutputStream output = null;
			try {
				if (retries.isEmpty()) file.delete();
				else {
					parcel.writeInt(RETRY_QUEUE_V1);
					parcel.writeTypedList(retries);
					output = file.startWrite();
					output.write(parcel.marshall());
					file.finishWrite(output);
				}
			} catch (Exception e) {
				if (output != null) file.failWrite(output);
			} finally {
				parcel.recycle();
			}
		}
		cleanup();
		notificationsWorker.interrupt();
		try {
			notificationsWorker.join();
		} catch (InterruptedException e) {
			throw new RuntimeException(e);
		}
	}

	@Override
	public int onStartCommand(Intent intent, int flags, int startId) {
		return START_NOT_STICKY;
	}

	private void cleanupRequests() {
		if (primaryRequest != null) {
			primaryRequest.cleanup();
			primaryRequest = null;
		}
		ArrayList<String> cancelledArchives = new ArrayList<>();
		for (DirectRequest directRequest : directRequests) {
			directRequest.cleanup();
			if (directRequest.localArchiveId != null && !cancelledArchives.contains(directRequest.localArchiveId)) {
				cancelledArchives.add(directRequest.localArchiveId);
			}
		}
		directRequests.clear();
		for (Callback callback : callbacks) {
			for (String id : cancelledArchives) callback.onArchiveQueueCancelled(id);
		}
		finishStorageWaiters(false);
	}

	private void finishStorageWaiters(boolean ready) {
		if (storageWaiters.isEmpty()) return;
		ArrayList<java.util.function.Consumer<Boolean>> waiters = new ArrayList<>(storageWaiters);
		storageWaiters.clear();
		for (java.util.function.Consumer<Boolean> waiter : waiters) waiter.accept(ready);
	}

	private void cleanup() {
		cleanupRequests();
		for (TaskData taskData : queuedTasks.values()) {
			if (taskData.input != null) {
				IOUtils.close(taskData.input);
			}
		}
		queuedTasks.clear();
		successTasks.clear();
		errorTasks.clear();
		if (activeTask != null) {
			activeTask.second.cancel();
			activeTask = null;
		}
		cancelActivePreparingTask();
		cancelActiveInputTask();
		activeTaskDataFile = null;
		lastSuccessTaskDataFile = null;
		// Should also stop foreground and remove notification
		refreshNotification(NotificationUpdate.SYNC);
		wakeLock.release();
		for (Callback callback : callbacks) {
			callback.requestHandleRequest();
			callback.onCleanup();
		}
	}

	private static String getTargetPathKey(DataFile.Target target, String path) {
		return target + ":" + path.toLowerCase(Locale.getDefault());
	}

	private static String getTargetPathKey(DataFile.Target target, String path, String name) {
		String fullPath = !StringUtils.isEmpty(path) ? path + "/" + name : name;
		return getTargetPathKey(target, fullPath);
	}

	private DataFile getDataFile(TaskData taskData) {
		if (taskData.archiveRoot != null) {
			if (!com.mishiranu.dashchan.content.security.VaultArchive.isCurrentRoot(taskData.archiveRoot))
				throw new IllegalStateException("Local archive destination changed");
			return taskData.archiveRoot.getChild(taskData.path).getChild(taskData.name);
		}
		String key = getTargetPathKey(taskData.target, StringUtils.emptyIfNull(taskData.path));
		DataFile file = cachedDirectories.get(key);
		if (file == null) {
			file = DataFile.obtain(taskData.target, taskData.path);
			if (file.exists()) {
				cachedDirectories.put(key, file);
			}
		}
		return file.getChild(taskData.name);
	}

	private boolean hasStoragePermission() {
		boolean external = primaryRequest != null || !storageWaiters.isEmpty();
		if (!external) {
			for (DirectRequest directRequest : directRequests) {
				if (directRequest.target.isExternal()
						&& !(directRequest.archiveRoot instanceof com.mishiranu.dashchan.content.security.VaultArchive)) {
					external = true;
					break;
				}
			}
		}
		if (external) {
			return Preferences.getDownloadUriTree(this) != null;
		} else {
			return true;
		}
	}

	private void startNextTask() {
		if (activeTask == null && activePreparingTask == null && activeInputTask == null && !queuedTasks.isEmpty()) {
			Iterator<TaskData> iterator = queuedTasks.values().iterator();
			TaskData taskData = iterator.next();
			iterator.remove();
			if (taskData.input != null) {
				activeInputTask = taskData;
				activeInputFuture = SINGLE_THREAD_EXECUTOR.submit(() -> {
					boolean success = false;
					DataFile taskDataFile = null;
					ArchiveWrite write = null;
					try {
						try (InputStream input = taskData.input) {
							taskDataFile = getDataFile(taskData);
							if (taskData.localArchiveId != null && !".nomedia".equals(taskData.name)
									&& taskDataFile.exists()) {
								throw new IOException("Archive snapshot already exists");
							}
							if (taskDataFile instanceof VaultArchive) write = VaultArchive.begin(taskDataFile, false);
							else if (taskDataFile.getTarget().isExternal()) write = ArchiveWrite.beginDocument(taskDataFile, taskData.localArchiveId == null);
							try (OutputStream output = write != null ? write.output() : taskDataFile.openOutputStream()) {
								IOUtils.copyStream(input, output);
							}
						}
						if (write != null) {
							if (taskData.localArchiveId != null && write.bytes() == 0 && !".nomedia".equals(taskData.name)) throw new IOException("Empty archive input");
							write.commit(() -> activeInputTask == taskData);
						}
						success = true;
					} catch (IOException | RuntimeException e) {
						e.printStackTrace();
					} finally { if (write != null) write.close(); }
					boolean finalSuccess = success;
					DataFile finalTaskDataFile = taskDataFile;
					ConcurrentUtils.HANDLER.post(() -> finishInputTask(taskData,
							finalSuccess, finalTaskDataFile));
				});
			} else {
				activePreparingTask = taskData;
				activePreparingFuture = SINGLE_THREAD_EXECUTOR.submit(() -> {
					DataFile taskDataFile = null;
					try {
						taskDataFile = getDataFile(taskData);
					} catch (RuntimeException e) {
						e.printStackTrace();
					}
					DataFile finalTaskDataFile = taskDataFile;
					ConcurrentUtils.HANDLER.post(() -> finishPreparingTask(taskData, finalTaskDataFile));
				});
			}
		} else if (activeTask == null && activePreparingTask == null && activeInputTask == null) {
			cachedDirectories.clear();
		}
	}

	private void finishPreparingTask(TaskData taskData, DataFile taskDataFile) {
		if (activePreparingTask != taskData) {
			return;
		}
		activePreparingTask = null;
		activePreparingFuture = null;
		if (taskDataFile == null) {
			onFinishDownloadingInternal(false, taskData, null);
			return;
		}
		Chan chan = Chan.getPreferred(taskData.chanName, taskData.uri);
		ReadFileTask readFileTask = ReadFileTask.createShared(this, chan,
				taskData.uri, taskDataFile, taskData.overwrite,
				taskData.checkSha256, taskData.checkFingerprints, taskData.localArchiveId != null);
		activeTaskDataFile = taskDataFile;
		activeTask = new Pair<>(taskData, readFileTask);
		readFileTask.execute(SINGLE_THREAD_EXECUTOR);
	}

	private void cancelActivePreparingTask() {
		activePreparingTask = null;
		if (activePreparingFuture != null) {
			activePreparingFuture.cancel(true);
			activePreparingFuture = null;
		}
	}

	private void finishInputTask(TaskData taskData, boolean success, DataFile taskDataFile) {
		if (activeInputTask != taskData) {
			return;
		}
		activeInputTask = null;
		activeInputFuture = null;
		onFinishDownloadingInternal(success, new TaskData(taskData.chanName, taskData.overwrite,
				null, taskData.target, taskData.path, taskData.name, taskData.allowWrite,
				taskData.localArchiveId).withArchiveRoot(taskData.archiveRoot).withSuccessHaptic(taskData.successHapticView), taskDataFile);
	}

	private void cancelActiveInputTask() {
		if (activeInputTask != null) {
			TaskData cancelled = activeInputTask;
			activeInputTask = null;
			IOUtils.close(cancelled.input);
		}
		if (activeInputFuture != null) {
			activeInputFuture.cancel(true);
			activeInputFuture = null;
		}
	}

	private void enqueue(TaskData taskData) {
		String key = taskData.getKey();
		if (activeTask != null && activeTask.first.getKey().equals(key)) {
			activeTask.second.cancel();
			activeTask = null;
			activeTaskDataFile = null;
		}
		if (activePreparingTask != null && activePreparingTask.getKey().equals(key)) {
			cancelActivePreparingTask();
		}
		if (activeInputTask != null && activeInputTask.getKey().equals(key)) {
			cancelActiveInputTask();
		}
		TaskData oldTaskData = queuedTasks.remove(key);
		if (oldTaskData != null && oldTaskData.input != null) {
			IOUtils.close(oldTaskData.input);
		}
		successTasks.remove(key);
		errorTasks.remove(key);
		queuedTasks.put(key, taskData);
	}

	private void handleRequests() {
		if (primaryRequest != null || !directRequests.isEmpty() || !storageWaiters.isEmpty()) {
			if (!hasStoragePermission()) {
				for (Callback callback : callbacks) {
					callback.requestPermission();
				}
			} else {
				if (primaryRequest instanceof ChoiceRequest) {
					ChoiceRequest choiceRequest = (ChoiceRequest) primaryRequest;
					if (!choiceRequest.shouldHandle) {
						DirectRequest directRequest = choiceRequest.complete(null, Preferences.isDownloadDetailName(),
								Preferences.isDownloadOriginalName());
						primaryRequest = null;
						handlePrimaryDirectRequest(directRequest);
					}
				}
				for (DirectRequest directRequest : directRequests) {
					if (directRequest.input != null) {
						if (directRequest.downloadItems.size() != 1) {
							throw new IllegalStateException();
						}
						DownloadItem downloadItem = directRequest.downloadItems.get(0);
						enqueue(new TaskData(downloadItem.chanName, directRequest.overwrite, directRequest.input,
								directRequest.target, directRequest.getPath(downloadItem), downloadItem.name, directRequest.allowWrite,
								directRequest.localArchiveId).withArchiveRoot(directRequest.archiveRoot));
					} else {
						for (DownloadItem downloadItem : directRequest.downloadItems) {
							enqueue(new TaskData(downloadItem.chanName, directRequest.overwrite, downloadItem.uri,
									downloadItem.checkSha256, downloadItem.checkFingerprints, directRequest.target,
									directRequest.getPath(downloadItem), downloadItem.name, directRequest.allowWrite,
									directRequest.localArchiveId).withArchiveRoot(directRequest.archiveRoot)
									.withSuccessHaptic(downloadItem.successHapticView));
						}
					}
				}
				directRequests.clear();
				startNextTask();
				finishStorageWaiters(true);
			}
		}
		for (Callback callback : callbacks) {
			callback.requestHandleRequest();
		}
		refreshNotification(NotificationUpdate.SYNC);
	}

	private static class PrepareTask<T> extends ExecutorTask<Void, T> {
		public interface Task<T> {
			void cleanup();
			T run() throws InterruptedException;
			void onResult(T result);
		}

		private final Task<T> task;

		public PrepareTask(Task<T> task) {
			this.task = task;
		}

		@Override
		protected T run() {
			try {
				return task.run();
			} catch (InterruptedException e) {
				return null;
			}
		}

		@Override
		protected void onComplete(T result) {
			task.onResult(result);
		}
	}

	private HashSet<String> collectActiveKeys() {
		HashSet<String> activeKeys = new HashSet<>(queuedTasks.keySet());
		if (activeTask != null) {
			activeKeys.add(activeTask.first.getKey());
		}
		if (activePreparingTask != null) {
			activeKeys.add(activePreparingTask.getKey());
		}
		if (activeInputTask != null) {
			activeKeys.add(activeInputTask.getKey());
		}
		return activeKeys;
	}

	private static HashMap<String, DataFile> getDownloadChildren(DataFile.Target target, String path,
			HashMap<String, HashMap<String, DataFile>> directories) {
		String key = getTargetPathKey(target, StringUtils.emptyIfNull(path));
		HashMap<String, DataFile> children = directories.get(key);
		if (children == null) {
			children = new HashMap<>();
			List<DataFile> files = DataFile.obtain(target, path).getChildren();
			if (files != null) {
				for (DataFile file : files) children.put(file.getName().toLowerCase(Locale.getDefault()), file);
			}
			directories.put(key, children);
		}
		return children;
	}

	private ReplaceRequest createReplaceRequest(DirectRequest directRequest,
			HashSet<String> activeKeys) throws InterruptedException {
		int queued = 0;
		int exists = 0;
		DataFile lastExistingFile = null;
		HashSet<String> keys = new HashSet<>();
		ArrayList<DownloadItem> availableItems = new ArrayList<>();
		HashMap<String, HashMap<String, DataFile>> directories = new HashMap<>();
		for (DownloadService.DownloadItem downloadItem : directRequest.downloadItems) {
			String path = directRequest.getPath(downloadItem);
			HashMap<String, DataFile> children = getDownloadChildren(directRequest.target, path, directories);
			String key = getTargetPathKey(directRequest.target, path, downloadItem.name);
			if (keys.contains(key) || activeKeys.contains(key)) {
				queued++;
			} else {
				DataFile file = children.get(downloadItem.name.toLowerCase(Locale.getDefault()));
				if (file != null) {
					exists++;
					lastExistingFile = file;
				} else {
					keys.add(key);
					availableItems.add(downloadItem);
				}
			}
			if (Thread.interrupted()) {
				throw new InterruptedException();
			}
		}
		return availableItems.size() == directRequest.downloadItems.size() ? null
				: new ReplaceRequest(directRequest, availableItems, lastExistingFile, queued, exists);
	}

	private void handlePrimaryDirectRequest(DirectRequest directRequest) {
		HashSet<String> activeKeys = collectActiveKeys();
		PrepareTask<ReplaceRequest> task = new PrepareTask<>(new PrepareTask.Task<ReplaceRequest>() {
			@Override
			public void cleanup() {
				directRequest.cleanup();
			}

			@Override
			public ReplaceRequest run() throws InterruptedException {
				return createReplaceRequest(directRequest, activeKeys);
			}

			@Override
			public void onResult(ReplaceRequest result) {
				if (result == null) {
					primaryRequest = null;
					directRequests.add(directRequest);
					handleRequests();
					return;
				}
				switch (Preferences.getDownloadConflictMode()) {
					case RENAME: {
						resolveReplaceRequest(result, ReplaceRequest.Action.KEEP_ALL);
						break;
					}
					case REPLACE: {
						resolveReplaceRequest(result, ReplaceRequest.Action.REPLACE);
						break;
					}
					case SKIP: {
						resolveReplaceRequest(result, ReplaceRequest.Action.SKIP);
						break;
					}
					case ASK: {
						primaryRequest = result;
						handleRequests();
						break;
					}
				}
			}
		});
		task.execute(ConcurrentUtils.SEPARATE_EXECUTOR);
		primaryRequest = new PrepareRequest(task);
	}

	private DirectRequest createDirectRequestKeepAll(ReplaceRequest replaceRequest,
			HashSet<String> activeKeys) throws InterruptedException {
		HashSet<String> keys = new HashSet<>();
		DataFile.Target target = replaceRequest.directRequest.target;
		List<DownloadItem> downloadItems = replaceRequest.directRequest.downloadItems;
		ArrayList<DownloadItem> finalItems = new ArrayList<>(downloadItems.size());
		Map<DownloadItem, String> itemPaths = new IdentityHashMap<>();
		HashMap<String, HashMap<String, DataFile>> directories = new HashMap<>();
		Set<DownloadItem> availableItems = Collections.newSetFromMap(new IdentityHashMap<>());
		availableItems.addAll(replaceRequest.availableItems);
		// Reserve every unchanged item before allocating new names (including later items in the batch).
		for (DownloadItem item : replaceRequest.availableItems) {
			keys.add(getTargetPathKey(target, replaceRequest.directRequest.getPath(item), item.name));
		}
		for (DownloadService.DownloadItem downloadItem : downloadItems) {
			String path = replaceRequest.directRequest.getPath(downloadItem);
			HashMap<String, DataFile> children = getDownloadChildren(target, path, directories);
			if (availableItems.contains(downloadItem)) {
				itemPaths.put(downloadItem, path);
				finalItems.add(downloadItem);
			} else {
				String extension = StringUtils.getFileExtension(downloadItem.name);
				String dotExtension = StringUtils.isEmpty(extension) ? "" : "." + extension;
				String nameWithoutExtension = downloadItem.name.substring(0,
						downloadItem.name.length() - dotExtension.length());
				String name;
				String key;
				int i = 1;
				do {
					String append = "_" + i + dotExtension;
					name = nameWithoutExtension + append;
					key = getTargetPathKey(target, path, nameWithoutExtension + append);
					i++;
				} while (children.containsKey(name.toLowerCase(Locale.getDefault())) ||
						keys.contains(key) || activeKeys.contains(key));
				keys.add(key);
				DownloadItem renamed = new DownloadItem(downloadItem.chanName, downloadItem.uri, name,
						downloadItem.checkSha256, downloadItem.checkFingerprints);
				renamed.successHapticView = downloadItem.successHapticView;
				finalItems.add(renamed);
				itemPaths.put(renamed, path);
			}
			if (Thread.interrupted()) {
				throw new InterruptedException();
			}
		}
		return new DirectRequest(target, replaceRequest.directRequest.path, false, finalItems,
				replaceRequest.directRequest.input, replaceRequest.directRequest.allowWrite,
				replaceRequest.directRequest.localArchiveId, itemPaths);
	}

	private void handlePrimaryReplaceKeepAllReplace(ReplaceRequest replaceRequest) {
		HashSet<String> activeKeys = collectActiveKeys();
		PrepareTask<DirectRequest> task = new PrepareTask<>(new PrepareTask.Task<DirectRequest>() {
			@Override
			public void cleanup() {
				replaceRequest.cleanup();
			}

			@Override
			public DirectRequest run() throws InterruptedException {
				return createDirectRequestKeepAll(replaceRequest, activeKeys);
			}

			@Override
			public void onResult(DirectRequest result) {
				primaryRequest = null;
				directRequests.add(result);
				handleRequests();
			}
		});
		task.execute(ConcurrentUtils.SEPARATE_EXECUTOR);
		primaryRequest = new PrepareRequest(task);
	}

	private void resolveReplaceRequest(ReplaceRequest replaceRequest, ReplaceRequest.Action action) {
		primaryRequest = null;
		if (action != null) {
			switch (action) {
				case REPLACE: {
					directRequests.add(replaceRequest.directRequest);
					break;
				}
				case KEEP_ALL: {
					handlePrimaryReplaceKeepAllReplace(replaceRequest);
					break;
				}
				case SKIP: {
					if (!replaceRequest.availableItems.isEmpty()) {
						directRequests.add(new DirectRequest(replaceRequest.directRequest.target,
								replaceRequest.directRequest.path, replaceRequest.directRequest.overwrite,
								replaceRequest.availableItems, replaceRequest.directRequest.input,
								replaceRequest.directRequest.allowWrite,
								replaceRequest.directRequest.localArchiveId, replaceRequest.directRequest.itemPaths));
					} else {
						// Request with input should contain only 1 download item.
						// Cleanup the request to ensure input stream is closed.
						replaceRequest.cleanup();
					}
					break;
				}
			}
		} else {
			replaceRequest.cleanup();
		}
		handleRequests();
	}

	public interface Callback {
		default void requestHandleRequest() {}
		default void requestPermission() {}
		default void onFinishDownloading(boolean success, DataFile.Target target, String path, String name) {}
		default void onCleanup() {}
		default void onArchiveQueueCancelled(String id) {}
	}

	public enum PermissionResult {SUCCESS, FAIL, CANCEL}

	public class Binder extends android.os.Binder {
		public void whenStorageReady(java.util.function.Consumer<Boolean> callback) {
			if (Preferences.getDownloadUriTree(DownloadService.this) != null) {
				callback.accept(true);
			} else {
				storageWaiters.add(callback);
				handleRequests();
			}
		}

		public void removeStorageWaiter(java.util.function.Consumer<Boolean> callback) {
			storageWaiters.remove(callback);
		}

		public void register(Callback callback) {
			callbacks.register(callback);
		}

		public void unregister(Callback callback) {
			callbacks.unregister(callback);
		}

		public void notifyReadyToHandleRequests() {
			handleRequests();
		}

		public void resolve(ChoiceRequest choiceRequest, DirectRequest directRequest) {
			if (primaryRequest == choiceRequest) {
				primaryRequest = null;
				if (directRequest != null) {
					handlePrimaryDirectRequest(directRequest);
				} else {
					choiceRequest.cleanup();
				}
				handleRequests();
			}
		}

		public void resolve(ReplaceRequest replaceRequest, ReplaceRequest.Action action) {
			if (primaryRequest == replaceRequest) {
				resolveReplaceRequest(replaceRequest, action);
			}
		}

		public void cancel(PrepareRequest prepareRequest) {
			if (primaryRequest == prepareRequest) {
				primaryRequest = null;
				prepareRequest.cleanup();
				handleRequests();
			}
		}

		public Request getPrimaryRequest() {
			return hasStoragePermission() ? primaryRequest : null;
		}

		public void onPermissionResult(PermissionResult result) {
			if (result != PermissionResult.SUCCESS) {
				if (result == PermissionResult.FAIL) {
					ClickableToast.show(R.string.no_access_to_memory);
				}
				cleanupRequests();
			}
			handleRequests();
		}

		private void cancelAll() {
			cleanup();
		}

		private void retry() {
			if (activeTask == null && activePreparingTask == null && activeInputTask == null && queuedTasks.isEmpty()) {
				successTasks.clear();
				ArrayList<TaskData> errorTasks = new ArrayList<>(DownloadService.this.errorTasks.values());
				DownloadService.this.errorTasks.clear();
				if (errorTasks.isEmpty()) {
					android.util.AtomicFile file = new android.util.AtomicFile(getSavedDownloadRetryFile());
					if (file.getBaseFile().exists() || new File(file.getBaseFile().getPath() + ".bak").exists()) {
						Parcel parcel = Parcel.obtain();
						try {
							byte[] data = file.readFully();
							parcel.unmarshall(data, 0, data.length);
							parcel.setDataPosition(0);
							// Before the header was added, the first integer was the list size.
							if (parcel.readInt() != RETRY_QUEUE_V1) parcel.setDataPosition(0);
							ArrayList<TaskData> restored = parcel.createTypedArrayList(TaskData.CREATOR);
							if (restored != null) {
								for (TaskData retry : restored) {
									if (retry != null && retry.canPersistRetry()) errorTasks.add(retry);
								}
							}
						} catch (Exception e) {
							// Ignore
						} finally {
							parcel.recycle();
							file.delete();
						}
					}
				}
				for (TaskData taskData : errorTasks) {
					if (taskData.uri != null) {
						enqueue(taskData);
					}
				}
				startNextTask();
			}
		}

		private Boolean accumulateState;
		private String accumulateLocalArchiveId;
		private DataFile accumulateArchiveRoot;

		public Accumulate accumulate() {
			return accumulate(null, null);
		}

		public Accumulate accumulateLocalArchive(String localArchiveId, DataFile archiveRoot) {
			if (StringUtils.isEmpty(localArchiveId)) {
				throw new IllegalArgumentException();
			}
			return accumulate(localArchiveId, archiveRoot);
		}

		private Accumulate accumulate(String localArchiveId, DataFile archiveRoot) {
			if (accumulateState != null) {
				throw new IllegalStateException();
			}
			if (activeTask == null && activePreparingTask == null && activeInputTask == null &&
					queuedTasks.isEmpty() && primaryRequest == null && directRequests.isEmpty()) {
				successTasks.clear();
				errorTasks.clear();
				lastSuccessTaskDataFile = null;
			}
			accumulateState = false;
			accumulateLocalArchiveId = localArchiveId;
			accumulateArchiveRoot = archiveRoot;
			return () -> {
				boolean accumulateState = this.accumulateState;
				this.accumulateState = null;
				this.accumulateLocalArchiveId = null;
				this.accumulateArchiveRoot = null;
				if (accumulateState) {
					handleRequests();
				}
			};
		}

		private void handleRequestsOrAccumulate() {
			if (accumulateState != null) {
				accumulateState = true;
			} else {
				handleRequests();
			}
		}

		public void downloadDirect(DataFile.Target target, String path, boolean overwrite,
				List<DownloadItem> downloadItems) {
			DirectRequest request = new DirectRequest(target, path, overwrite, downloadItems, null, false,
					accumulateLocalArchiveId);
			request.archiveRoot = accumulateArchiveRoot;
			directRequests.add(request);
			handleRequestsOrAccumulate();
		}

		public void downloadDirect(DataFile.Target target, String path, String name, InputStream input) {
			DirectRequest request = new DirectRequest(target, path, true,
					Collections.singletonList(new DownloadItem(null, null, name, null, null)), input, false,
					accumulateLocalArchiveId);
			request.archiveRoot = accumulateArchiveRoot;
			directRequests.add(request);
			handleRequestsOrAccumulate();
		}

		public void downloadStorage(Uri uri, String fileName, String originalName,
				String chanName, String boardName, String threadNumber, String threadTitle) {
			downloadStorage(new RequestItem(uri, fileName, originalName),
					chanName, boardName, threadNumber, threadTitle);
		}

		public void downloadStorage(RequestItem requestItem,
				String chanName, String boardName, String threadNumber, String threadTitle) {
			downloadStorage(Collections.singletonList(requestItem), false,
					chanName, boardName, threadNumber, threadTitle);
		}

		public void downloadStorage(List<RequestItem> requestItems, boolean multiple,
				String chanName, String boardName, String threadNumber, String threadTitle) {
			if (!DataRetention.allowManualSave(DataRetention.ManualSave.DOWNLOADS)) return;
			boolean modifyingAllowed = false;
			boolean hasOriginalNames = false;
			for (RequestItem requestItem : requestItems) {
				if (isFileNameModifyingAllowed(chanName, requestItem.uri)) {
					modifyingAllowed = true;
				}
				if (!StringUtils.isEmpty(requestItem.originalName)) {
					hasOriginalNames = true;
				}
			}
			boolean allowDetailName = modifyingAllowed;
			boolean allowOriginalName = modifyingAllowed && hasOriginalNames;
			primaryRequest = new UriRequest(Preferences.getDownloadSubdirMode().isEnabled(multiple), requestItems,
					allowDetailName, allowOriginalName, chanName, boardName, threadNumber, threadTitle);
			handleRequestsOrAccumulate();
		}

		public void downloadBackup(InputStream input, String fileName) {
			primaryRequest = new StreamRequest(false, false, input, fileName, null, null, null, null, true);
			handleRequestsOrAccumulate();
		}

		public void downloadStorage(InputStream input, String chanName, String boardName, String threadNumber,
				String threadTitle, String fileName, boolean allowDialog, boolean allowWrite) {
			if (!DataRetention.allowManualSave(DataRetention.ManualSave.DOWNLOADS)) {
				IOUtils.close(input);
				return;
			}
			primaryRequest = new StreamRequest(Preferences.getDownloadSubdirMode().isEnabled(false) && allowDialog,
					allowWrite, input, fileName, chanName, boardName, threadNumber, threadTitle, false);
			handleRequestsOrAccumulate();
		}
	}

	@Override
	public Binder onBind(Intent intent) {
		return new Binder();
	}

	private static class NotificationData {
		public enum Type {
			PROGRESS(android.R.drawable.stat_sys_download),
			PREPARING(android.R.drawable.stat_sys_download),
			RESULT(android.R.drawable.stat_sys_download_done),
			REQUEST(android.R.drawable.stat_sys_warning);

			public final int iconResId;

			Type(int iconResId) {
				this.iconResId = iconResId;
			}
		}

		public final Type type;
		public final boolean allowHeadsUp;
		public final int queuedTasks;
		public final int successTasks;
		public final int errorTasks;
		public final boolean allowRetry;
		public final boolean hasNotFromCache;
		public final DataFile lastSuccessFile;
		public final boolean allowWrite;
		public final String localArchiveId;
		public final String activeName;
		public final int progress;
		public final int progressMax;
		public final boolean updateImageOnly;
		public final CountDownLatch syncLatch;

		private NotificationData(Type type, boolean allowHeadsUp,
				int queuedTasks, int successTasks, int errorTasks, boolean allowRetry,
				boolean hasNotFromCache, DataFile lastSuccessFile, boolean allowWrite,
				String localArchiveId, String activeName, int progress, int progressMax,
				boolean updateImageOnly, CountDownLatch syncLatch) {
			this.type = type;
			this.allowHeadsUp = allowHeadsUp;
			this.queuedTasks = queuedTasks;
			this.successTasks = successTasks;
			this.errorTasks = errorTasks;
			this.allowRetry = allowRetry;
			this.hasNotFromCache = hasNotFromCache;
			this.lastSuccessFile = lastSuccessFile;
			this.allowWrite = allowWrite;
			this.localArchiveId = localArchiveId;
			this.activeName = activeName;
			this.progress = progress;
			this.progressMax = progressMax;
			this.updateImageOnly = updateImageOnly;
			this.syncLatch = syncLatch;
		}

		public static NotificationData updateData(Type type, boolean allowHeadsUp,
				int queuedTasks, int successTasks, int errorTasks, boolean allowRetry, boolean hasExternal,
				DataFile lastSuccessFile, boolean allowWrite, String localArchiveId,
				String activeName, int progress, int progressMax) {
			return new NotificationData(type, allowHeadsUp, queuedTasks, successTasks, errorTasks,
					allowRetry, hasExternal, lastSuccessFile, allowWrite, localArchiveId,
					activeName, progress, progressMax, false, null);
		}

		public static NotificationData updateImageOnly(DataFile lastSuccessFile, boolean allowWrite) {
			return new NotificationData(null, false, 0, 0, 0, false, false,
					lastSuccessFile, allowWrite, null, null, 0, 0, true, null);
		}

		public static NotificationData sync(CountDownLatch syncLatch) {
			return new NotificationData(null, false, 0, 0, 0, false, false,
					null, false, null, null, 0, 0, false, syncLatch);
		}
	}

	private final Runnable notificationsRunnable = () -> {
		boolean interrupted = false;
		while (true) {
			NotificationData notificationData = null;
			if (!interrupted) {
				try {
					notificationData = notificationsQueue.take();
				} catch (InterruptedException e) {
					interrupted = true;
				}
			}
			if (interrupted) {
				notificationData = notificationsQueue.poll();
			}
			if (notificationData == null) {
				return;
			}
			if (notificationData.syncLatch != null) {
				notificationData.syncLatch.countDown();
			} else if (notificationData.updateImageOnly) {
				if (builder != null) {
					setBuilderImage(notificationData.lastSuccessFile);
				}
			} else {
				refreshNotificationFromThread(notificationData);
			}
		}
	};

	private static class TaskData implements Parcelable {
		private DataFile archiveRoot;

		private TaskData withArchiveRoot(DataFile root) {
			archiveRoot = root;
			return this;
		}
		// Ephemeral UI feedback: do not retain the gallery or persist it for background retries.
		private WeakReference<View> successHapticView;

		private TaskData withSuccessHaptic(WeakReference<View> view) {
			successHapticView = view;
			return this;
		}

		public final String chanName;
		public final boolean finishedFromCache;
		public final boolean overwrite;
		public final InputStream input;
		public final Uri uri;
		public final byte[] checkSha256;
		public final ChanManager.Fingerprints checkFingerprints;
		public final DataFile.Target target;
		public final String path;
		public final String name;
		public final boolean allowWrite;
		public final String localArchiveId;

		private TaskData(String chanName, boolean finishedFromCache, boolean overwrite,
				InputStream input, Uri uri, byte[] checkSha256, ChanManager.Fingerprints checkFingerprints,
				DataFile.Target target, String path, String name, boolean allowWrite, String localArchiveId) {
			this.chanName = chanName;
			this.finishedFromCache = finishedFromCache;
			this.overwrite = overwrite;
			this.input = input;
			this.uri = uri;
			this.checkSha256 = checkSha256;
			this.checkFingerprints = checkFingerprints;
			this.target = target;
			this.path = path;
			this.name = name;
			this.allowWrite = allowWrite;
			this.localArchiveId = localArchiveId;
		}

		public TaskData(String chanName, boolean overwrite,
				InputStream input, DataFile.Target target, String path, String name, boolean allowWrite,
				String localArchiveId) {
			this(chanName, true, overwrite, input, null, null, null, target, path, name, allowWrite,
					localArchiveId);
		}

		public TaskData(String chanName, boolean overwrite,
				Uri from, byte[] checkSha256, ChanManager.Fingerprints checkFingerprints,
				DataFile.Target target, String path, String name, boolean allowWrite, String localArchiveId) {
			this(chanName, false, overwrite, null, from, checkSha256, checkFingerprints,
					target, path, name, allowWrite, localArchiveId);
		}

		public TaskData newFinishedFromCache(boolean finishedFromCache) {
			return this.finishedFromCache == finishedFromCache ? this : new TaskData(chanName, finishedFromCache,
					overwrite, input, uri, checkSha256, checkFingerprints, target, path, name, allowWrite,
					localArchiveId).withArchiveRoot(archiveRoot).withSuccessHaptic(successHapticView);
		}

		public String getKey() {
			return getTargetPathKey(target, path, name);
		}

		boolean canPersistRetry() {
			return uri != null && !(archiveRoot instanceof VaultArchive) && !(ProfileVault.enabled()
					&& target == DataFile.Target.DOWNLOADS && path != null
					&& (path.equals("Archive") || path.startsWith("Archive/")));
		}

		@Override
		public int describeContents() {
			return 0;
		}

		@Override
		public void writeToParcel(Parcel dest, int flags) {
			dest.writeString(chanName);
			dest.writeByte((byte) (finishedFromCache ? 1 : 0));
			dest.writeByte((byte) (checkFingerprints != null ? 1 : 0));
			if (checkFingerprints != null) {
				checkFingerprints.writeToParcel(dest, flags);
			}
			dest.writeByte((byte) (overwrite ? 1 : 0));
			dest.writeParcelable(uri, flags);
			dest.writeByteArray(checkSha256);
			dest.writeString(target.name());
			dest.writeString(path);
			dest.writeString(name);
			dest.writeByte((byte) (allowWrite ? 1 : 0));
		}

		public static final Creator<TaskData> CREATOR = new Creator<TaskData>() {
			@Override
			public TaskData createFromParcel(Parcel source) {
				String chanName = source.readString();
				boolean finishedFromCache = source.readByte() != 0;
				ChanManager.Fingerprints checkFingerprints = source.readByte() != 0
						? ChanManager.Fingerprints.CREATOR.createFromParcel(source) : null;
				boolean overwrite = source.readByte() != 0;
				Uri uri = AndroidUtils.readParcelable(source, getClass().getClassLoader(), Uri.class);
				byte[] checkSha256 = source.createByteArray();
				DataFile.Target target = DataFile.Target.valueOf(source.readString());
				String path = source.readString();
				String name = source.readString();
				boolean allowWrite = source.readByte() != 0;
				return new TaskData(chanName, finishedFromCache, overwrite, null, uri,
						checkSha256, checkFingerprints, target, path, name, allowWrite, null);
			}

			@Override
			public TaskData[] newArray(int size) {
				return new TaskData[size];
			}
		};
	}

	private void startStopForeground(boolean foreground, Notification notification) {
		if (notification != null) notification = com.mishiranu.dashchan.content.security.AppSecurity
				.prepareNotification(this, null, C.NOTIFICATION_ID_DOWNLOADING, notification);
		synchronized (this) {
			if (foreground) {
				if (!isForegroundWorker) {
					isForegroundWorker = true;
					AndroidUtils.startAnyService(this, new Intent(this, DownloadService.class));
				}
				startForeground(C.NOTIFICATION_ID_DOWNLOADING, notification,
						ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
			} else {
				if (isForegroundWorker) {
					isForegroundWorker = false;
					AndroidUtils.stopForegroundRemove(this);
					stopSelf();
				}
			}
		}
	}

	private NotificationData.Type oldNotificationDataType;

	private void setBuilderImage(DataFile file) {
		if (file.exists()) {
			FileHolder fileHolder = FileHolder.obtain(file);
			if (fileHolder != null) {
				DisplayMetrics metrics = getResources().getDisplayMetrics();
				int size = Math.max(metrics.widthPixels, metrics.heightPixels);
				builder.setLargeIcon(fileHolder.readImageBitmap(size / 4, false, false));
			}
		}
	}

	private void refreshNotificationFromThread(NotificationData notificationData) {
		if (builder == null || notificationData.type != oldNotificationDataType) {
			oldNotificationDataType = notificationData.type;
			notificationManager.cancel(C.NOTIFICATION_ID_DOWNLOADING);
			builder = new NotificationCompat.Builder(this, C.NOTIFICATION_CHANNEL_DOWNLOADING);
			builder.setDeleteIntent(PendingIntent.getBroadcast(this, 0, new Intent(this, Receiver.class)
					.setAction(ACTION_CANCEL),
					PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
			builder.setSmallIcon(notificationData.type.iconResId);
			builder.setColor(notificationColor);
			if (notificationData.lastSuccessFile != null) {
				setBuilderImage(notificationData.lastSuccessFile);
			}
			switch (notificationData.type) {
				case PROGRESS:
				case PREPARING:
				case REQUEST: {
					builder.addAction(0, getString(android.R.string.cancel), PendingIntent.getBroadcast(this, 0,
									new Intent(this, Receiver.class).setAction(ACTION_CANCEL),
									PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
					break;
				}
				case RESULT: {
					if (notificationData.allowRetry) {
						builder.addAction(0, getString(R.string.retry), PendingIntent.getBroadcast(this, 0,
										new Intent(this, Receiver.class).setAction(ACTION_RETRY),
										PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
					}
					break;
				}
			}
		}
		PendingIntent contentIntent = null;
		if (notificationData.type == NotificationData.Type.REQUEST) {
			contentIntent = PendingIntent.getActivity(this, 0, MainNavigationIntent.create(this),
					PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
		} else if (notificationData.type == NotificationData.Type.RESULT) {
			if (notificationData.localArchiveId != null) {
				Intent intent = MainNavigationIntent.create(this)
						.setAction(C.ACTION_LOCAL_ARCHIVE)
						.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
						.putExtra(C.EXTRA_LOCAL_ARCHIVE_ID, notificationData.localArchiveId);
				contentIntent = PendingIntent.getActivity(this, notificationData.localArchiveId.hashCode(), intent,
						PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
			} else if (notificationData.lastSuccessFile != null) {
				contentIntent = PendingIntent.getActivity(this, 0,
						OpenFileActivity.createIntent(this, notificationData.lastSuccessFile,
								notificationData.allowWrite),
						PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
			}
		}
		builder.setContentIntent(contentIntent);
		String contentTitle;
		String contentText;
		boolean headsUp;
		boolean foreground;
		switch (notificationData.type) {
			case PROGRESS: {
				int ready = notificationData.errorTasks + notificationData.successTasks;
				int total = ready + notificationData.queuedTasks + 1;
				ready++;
				contentTitle = getString(R.string.downloading_number_of_number__format, ready, total);
				contentText = getString(R.string.file_name__format, notificationData.activeName);
				headsUp = false;
				foreground = true;
				builder.setProgress(notificationData.progressMax, notificationData.progress,
						notificationData.progressMax == 0 || notificationData.progress > notificationData.progressMax
								|| notificationData.progress < 0);
				break;
			}
			case PREPARING: {
				contentTitle = getString(R.string.processing_data__ellipsis);
				contentText = getString(R.string.downloads);
				headsUp = false;
				foreground = true;
				builder.setProgress(0, 0, true);
				break;
			}
			case RESULT: {
				contentTitle = getString(notificationData.hasNotFromCache
						? R.string.download_completed : R.string.save_completed);
				contentText = getString(R.string.success_number_not_loaded_number__format,
						notificationData.successTasks, notificationData.errorTasks);
				headsUp = notificationData.allowHeadsUp;
				foreground = false;
				break;
			}
			case REQUEST: {
				contentTitle = getString(R.string.pending_downloading);
				contentText = getString(R.string.confirmation_is_required);
				headsUp = false;
				foreground = true;
				break;
			}
			default: {
				throw new IllegalStateException();
			}
		}
		builder.setContentTitle(contentTitle);
		builder.setContentText(contentText);
		if (headsUp && Preferences.isNotifyDownloadComplete()) {
			builder.setChannelId(C.NOTIFICATION_CHANNEL_DOWNLOADING_COMPLETE);
			builder.setPriority(NotificationCompat.PRIORITY_HIGH);
			builder.setVibrate(new long[0]);
		} else {
			builder.setChannelId(C.NOTIFICATION_CHANNEL_DOWNLOADING);
			builder.setPriority(NotificationCompat.PRIORITY_DEFAULT);
			builder.setVibrate(null);
		}
		startStopForeground(foreground, foreground ? builder.build() : null);
		if (!foreground) {
			// Await notification removed so it could be dismissed by user
			for (int i = 0; i < 10; i++) {
				StatusBarNotification[] notifications = notificationManager.getActiveNotifications();
				if (notifications == null) {
					break;
				}
				boolean found = false;
				for (StatusBarNotification notification : notifications) {
					if (notification.getId() == C.NOTIFICATION_ID_DOWNLOADING) {
						found = true;
						break;
					}
				}
				if (!found) {
					break;
				}
				try {
					Thread.sleep(50);
				} catch (InterruptedException e) {
					return;
				}
			}
			notificationManager.notify(C.NOTIFICATION_ID_DOWNLOADING, com.mishiranu.dashchan.content.security.AppSecurity
					.prepareNotification(this, null, C.NOTIFICATION_ID_DOWNLOADING, builder.build()));
		}
	}

	private enum NotificationUpdate {NORMAL, HEADS_UP, SYNC}

	private void refreshNotification(NotificationUpdate notificationUpdate) {
		boolean hasPrepareRequest = primaryRequest instanceof PrepareRequest;
		boolean hasTransferTask = activeTask != null || activePreparingTask != null || activeInputTask != null;
		boolean hasTask = hasTransferTask || hasPrepareRequest;
		boolean hasResults = !queuedTasks.isEmpty() || !successTasks.isEmpty() || !errorTasks.isEmpty();
		boolean hasRequests = (primaryRequest != null && !hasPrepareRequest) || !directRequests.isEmpty();
		boolean needForegroundOrNotification = hasTask || hasResults || hasRequests;
		if (needForegroundOrNotification) {
			boolean allowRetry = false;
			boolean hasNotFromCache = false;
			boolean hasOrdinarySuccess = false;
			String localArchiveId = null;
			TaskData lastSuccessFileTaskData = null;
			if (hasTask || !hasRequests) {
				for (TaskData taskData : successTasks.values()) {
					if (!taskData.finishedFromCache) {
						hasNotFromCache = true;
					}
					if (taskData.target.isExternal()) {
						lastSuccessFileTaskData = taskData;
					}
					if (taskData.localArchiveId == null) {
						hasOrdinarySuccess = true;
					} else if (localArchiveId == null) {
						localArchiveId = taskData.localArchiveId;
					} else if (!localArchiveId.equals(taskData.localArchiveId)) {
						hasOrdinarySuccess = true;
					}
				}
				for (TaskData taskData : errorTasks.values()) {
					if (!taskData.finishedFromCache) {
						hasNotFromCache = true;
					}
					if (taskData.uri != null) {
						allowRetry = true;
					}
				}
			}
			if (hasOrdinarySuccess) {
				localArchiveId = null;
			}
			DataFile lastSuccessFile = lastSuccessFileTaskData != null ? lastSuccessTaskDataFile : null;
			boolean allowWrite = lastSuccessFileTaskData != null && lastSuccessFileTaskData.allowWrite;
			NotificationData.Type type = hasTransferTask ? NotificationData.Type.PROGRESS
					: hasPrepareRequest ? NotificationData.Type.PREPARING : hasRequests
					? NotificationData.Type.REQUEST : NotificationData.Type.RESULT;
			boolean allowHeadsUp = false;
			String activeName = activeTask != null ? activeTask.second.getFileName()
					: activePreparingTask != null ? activePreparingTask.name
					: activeInputTask != null ? activeInputTask.name : null;
			notificationsQueue.add(NotificationData.updateData(type, allowHeadsUp,
					queuedTasks.size(), successTasks.size(), errorTasks.size(), allowRetry, hasNotFromCache,
					lastSuccessFile, allowWrite, localArchiveId, activeName, progress, progressMax));
		}
		if (hasTask) {
			wakeLock.acquire();
		} else {
			wakeLock.acquire(15000);
		}
		if (notificationUpdate == NotificationUpdate.SYNC || !needForegroundOrNotification) {
			CountDownLatch syncLatch = new CountDownLatch(1);
			notificationsQueue.add(NotificationData.sync(syncLatch));
			try {
				syncLatch.await();
			} catch (InterruptedException e) {
				throw new RuntimeException(e);
			}
		}
		if (!needForegroundOrNotification) {
			startStopForeground(false, null);
		}
	}

	@Override
	public void onStartDownloading() {
		progress = 0;
		progressMax = 0;
		refreshNotification(NotificationUpdate.NORMAL);
	}

	@Override
	public void onFinishDownloading(boolean success, Uri uri, DataFile file, ErrorItem errorItem) {
		TaskData taskData = activeTask.first.newFinishedFromCache(activeTask.second.isDownloadingFromCache());
		DataFile taskDataFile = activeTaskDataFile;
		activeTask = null;
		activeTaskDataFile = null;
		onFinishDownloadingInternal(success, taskData, taskDataFile);
	}

	private void onFinishDownloadingInternal(boolean success, TaskData taskData, DataFile taskDataFile) {
		WeakReference<View> hapticView = taskData.successHapticView;
		taskData.successHapticView = null;
		if (success && hapticView != null) {
			View view = hapticView.get();
			if (view != null && view.isAttachedToWindow() && view.isShown() && view.hasWindowFocus()) {
				view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
			}
		}
		// SAF downloads are already registered by their document provider.
		if (success && !taskData.target.isExternal()) {
			File file = taskDataFile != null ? taskDataFile.getFileOrUri().first : null;
			if (file != null) {
				scanRegularFile(file);
			}
		}
		for (Callback callback : callbacks) {
			String name = success && taskDataFile != null && taskData.target.isExternal() ? taskDataFile.getName() : taskData.name;
			callback.onFinishDownloading(success, taskData.target, taskData.path, name);
		}
		if (success) {
			lastSuccessTaskDataFile = taskDataFile;
			successTasks.put(taskData.getKey(), taskData);
		} else {
			errorTasks.put(taskData.getKey(), taskData);
		}
		if (!queuedTasks.isEmpty()) {
			if (success && taskData.target.isExternal()) {
				// Update image explicitly, because task type won't be changed
				notificationsQueue.add(NotificationData.updateImageOnly(taskDataFile, taskData.allowWrite));
			}
			startNextTask();
		} else {
			cachedDirectories.clear();
			refreshNotification(NotificationUpdate.HEADS_UP);
		}
	}

	@Override
	public void onUpdateProgress(long progress, long progressMax) {
		this.progress = (int) (progress / 1000);
		this.progressMax = (int) (progressMax / 1000);
		long t = SystemClock.elapsedRealtime();
		if (t - lastUpdate >= 500L) {
			lastUpdate = t;
			refreshNotification(NotificationUpdate.NORMAL);
		}
	}

	private void scanRegularFile(File file) {
		String[] fileArray = {file.getAbsolutePath()};
		MediaScannerConnection.scanFile(this, fileArray, null, null);
	}

	private static String getFileNameWithChanBoardThreadData(String fileName,
			String chanName, String boardName, String threadNumber) {
		String extension = StringUtils.getFileExtension(fileName);
		fileName = fileName.substring(0, fileName.length() - extension.length() - 1);
		StringBuilder builder = new StringBuilder();
		builder.append(fileName);
		if (chanName != null) {
			builder.append('-').append(chanName);
		}
		if (boardName != null) {
			builder.append('-').append(boardName);
		}
		if (threadNumber != null) {
			builder.append('-').append(threadNumber);
		}
		return builder.append('.').append(extension).toString();
	}

	private static boolean isFileNameModifyingAllowed(String chanName, Uri uri) {
		Chan chan = Chan.getPreferred(chanName, uri);
		return chanName != null && chan.locator.safe(false).isAttachmentUri(uri);
	}

	private static String getDesiredFileName(Uri uri, String fileName, String originalName, boolean detailName,
			String chanName, String boardName, String threadNumber) {
		if (isFileNameModifyingAllowed(chanName, uri)) {
			if (!StringUtils.isEmpty(originalName) && Preferences.isDownloadOriginalName()) {
				fileName = originalName;
			}
			if (detailName) {
				fileName = getFileNameWithChanBoardThreadData(fileName, chanName, boardName, threadNumber);
			}
		}
		return fileName;
	}

	public interface Accumulate extends Closeable {
		@Override
		void close();
	}

	public interface Request {
		default void cleanup() {}
	}

	public static abstract class ChoiceRequest implements Request {
		protected final DownloadDirectoryPolicy folders = Preferences.getDownloadDirectoryPolicy();

		protected String getDownloadPath(String path, String fileName, boolean backup) {
			String extension = StringUtils.getFileExtension(fileName);
			DownloadDirectoryPolicy.Type type = backup ? DownloadDirectoryPolicy.Type.BACKUPS
					: DownloadDirectoryPolicy.classify(fileName, MimeTypes.forExtension(extension, null));
			return folders.resolve(type, path);
		}

		private final boolean shouldHandle;
		public final String chanName;
		public final String boardName;
		public final String threadNumber;
		public final String threadTitle;
		public final boolean allowWrite;

		public Object state;

		protected ChoiceRequest(boolean shouldHandle, boolean allowWrite,
				String chanName, String boardName, String threadNumber, String threadTitle) {
			this.shouldHandle = shouldHandle;
			this.allowWrite = allowWrite;
			this.chanName = chanName;
			this.boardName = boardName;
			this.threadNumber = threadNumber;
			this.threadTitle = threadTitle;
		}

		public abstract boolean allowDetailName();
		public abstract boolean allowOriginalName();
		public abstract DirectRequest complete(String path, boolean detailName, boolean originalName);
	}

	public static class DirectRequest {
		private DataFile archiveRoot;
		public final DataFile.Target target;
		public final String path;
		public final boolean overwrite;
		public final InputStream input;
		public final List<DownloadItem> downloadItems;
		public final boolean allowWrite;
		public final String localArchiveId;

		private final Map<DownloadItem, String> itemPaths;

		private DirectRequest(DataFile.Target target, String path, boolean overwrite,
				List<DownloadItem> downloadItems, InputStream input, boolean allowWrite, String localArchiveId) {
			this(target, path, overwrite, downloadItems, input, allowWrite, localArchiveId, Collections.emptyMap());
		}

		private DirectRequest(DataFile.Target target, String path, boolean overwrite,
				List<DownloadItem> downloadItems, InputStream input, boolean allowWrite, String localArchiveId,
				Map<DownloadItem, String> itemPaths) {
			this.itemPaths = Collections.unmodifiableMap(new IdentityHashMap<>(itemPaths));
			this.target = target;
			this.path = path;
			this.overwrite = overwrite;
			this.downloadItems = downloadItems;
			this.input = input;
			this.allowWrite = allowWrite;
			this.localArchiveId = localArchiveId;
		}

		private String getPath(DownloadItem item) {
			return itemPaths.containsKey(item) ? itemPaths.get(item) : path;
		}

		private void cleanup() {
			if (input != null) {
				IOUtils.close(input);
			}
		}
	}

	public static class ReplaceRequest implements Request {
		public enum Action {REPLACE, KEEP_ALL, SKIP}

		private final DirectRequest directRequest;
		private final List<DownloadItem> availableItems;

		public final DataFile lastExistingFile;
		public final int queued;
		public final int exists;

		public Object state;

		public boolean savesCopies() {
			return directRequest.target.isExternal() && directRequest.localArchiveId == null;
		}

		private ReplaceRequest(DirectRequest directRequest, List<DownloadItem> availableItems,
				DataFile lastExistingFile, int queued, int exists) {
			this.directRequest = directRequest;
			this.availableItems = availableItems;
			this.lastExistingFile = lastExistingFile;
			this.queued = queued;
			this.exists = exists;
		}

		@Override
		public void cleanup() {
			directRequest.cleanup();
		}
	}

	public static class PrepareRequest implements Request {
		private final PrepareTask<?> task;

		protected PrepareRequest(PrepareTask<?> task) {
			this.task = task;
		}

		@Override
		public void cleanup() {
			task.task.cleanup();
			task.cancel();
		}
	}

	private static class UriRequest extends ChoiceRequest {
		public final List<RequestItem> items;
		public final boolean allowDetailName;
		public final boolean allowOriginalName;

		private UriRequest(boolean shouldHandle, List<RequestItem> items,
				boolean allowDetailName, boolean allowOriginalName,
				String chanName, String boardName, String threadNumber, String threadTitle) {
			super(shouldHandle, false, chanName, boardName, threadNumber, threadTitle);
			this.items = items;
			this.allowDetailName = allowDetailName;
			this.allowOriginalName = allowOriginalName;
		}

		@Override
		public boolean allowDetailName() {
			return allowDetailName;
		}

		@Override
		public boolean allowOriginalName() {
			return allowOriginalName;
		}

		@Override
		public DirectRequest complete(String path, boolean detailName, boolean originalName) {
			List<DownloadItem> downloadItems = new ArrayList<>(items.size());
			Map<DownloadItem, String> itemPaths = new IdentityHashMap<>();
			for (RequestItem requestItem : items) {
				DownloadItem downloadItem = new DownloadItem(chanName, requestItem.uri, getDesiredFileName(requestItem.uri,
						requestItem.fileName, originalName ? requestItem.originalName : null, detailName,
						chanName, boardName, threadNumber), null, null);
				downloadItem.successHapticView = items.size() == 1 ? requestItem.successHapticView : null;
				downloadItems.add(downloadItem);
				itemPaths.put(downloadItem, getDownloadPath(path, downloadItem.name, false));
			}
			return new DirectRequest(DataFile.Target.DOWNLOADS, path, true, downloadItems, null, allowWrite, null, itemPaths);
		}
	}

	private static class StreamRequest extends ChoiceRequest {
		private final boolean backup;
		public final InputStream input;
		public final String fileName;

		private StreamRequest(boolean shouldHandle, boolean allowWrite, InputStream input, String fileName,
				String chanName, String boardName, String threadNumber, String threadTitle, boolean backup) {
			super(shouldHandle, allowWrite, chanName, boardName, threadNumber, threadTitle);
			this.backup = backup;
			this.input = input;
			this.fileName = fileName;
		}

		@Override
		public boolean allowDetailName() {
			return true;
		}

		@Override
		public boolean allowOriginalName() {
			return false;
		}

		@Override
		public DirectRequest complete(String path, boolean detailName, boolean originalName) {
			String fileName = detailName ? getFileNameWithChanBoardThreadData(this.fileName,
					chanName, boardName, threadNumber) : this.fileName;
			DownloadItem downloadItem = new DownloadItem(chanName, null, fileName, null, null);
			return new DirectRequest(DataFile.Target.DOWNLOADS, getDownloadPath(path, fileName, backup), true,
					Collections.singletonList(downloadItem), input, allowWrite, null);
		}

		@Override
		public void cleanup() {
			if (input != null) {
				IOUtils.close(input);
			}
		}
	}

	public static class RequestItem {
		private final WeakReference<View> successHapticView;
		public final Uri uri;
		public final String fileName;
		public final String originalName;

		public RequestItem(Uri uri, String fileName, String originalName) {
			this(uri, fileName, originalName, null);
		}

		public RequestItem(Uri uri, String fileName, String originalName, View successHapticView) {
			this.uri = uri;
			this.fileName = fileName;
			this.originalName = originalName;
			this.successHapticView = successHapticView != null ? new WeakReference<>(successHapticView) : null;
		}
	}

	public static class DownloadItem implements Parcelable {
		private WeakReference<View> successHapticView;
		public final String chanName;
		public final Uri uri;
		public final String name;
		public final byte[] checkSha256;
		public final ChanManager.Fingerprints checkFingerprints;

		public DownloadItem(String chanName, Uri uri, String name,
				byte[] checkSha256, ChanManager.Fingerprints checkFingerprints) {
			this.chanName = chanName;
			this.uri = uri;
			this.name = name;
			this.checkSha256 = checkSha256;
			this.checkFingerprints = checkFingerprints;
		}

		@Override
		public int describeContents() {
			return 0;
		}

		@Override
		public void writeToParcel(Parcel dest, int flags) {
			dest.writeString(chanName);
			dest.writeString(uri != null ? uri.toString() : null);
			dest.writeString(name);
			dest.writeByteArray(checkSha256);
			dest.writeByte((byte) (checkFingerprints != null ? 1 : 0));
			if (checkFingerprints != null) {
				checkFingerprints.writeToParcel(dest, flags);
			}
		}

		public static final Creator<DownloadItem> CREATOR = new Creator<DownloadItem>() {
			@Override
			public DownloadItem[] newArray(int size) {
				return new DownloadItem[size];
			}

			@Override
			public DownloadItem createFromParcel(Parcel source) {
				String chanName = source.readString();
				String uriString = source.readString();
				String name = source.readString();
				byte[] checkSha256 = source.createByteArray();
				ChanManager.Fingerprints checkFingerprints = source.readByte() != 0
						? ChanManager.Fingerprints.CREATOR.createFromParcel(source) : null;
				return new DownloadItem(chanName, uriString != null ? Uri.parse(uriString) : null, name,
						checkSha256, checkFingerprints);
			}
		};

		@Override
		public boolean equals(Object o) {
			if (o == this) {
				return true;
			}
			if (o instanceof DownloadItem) {
				DownloadItem co = (DownloadItem) o;
				return (CommonUtils.equals(uri, co.uri)) &&
						CommonUtils.equals(name, co.name);
			}
			return false;
		}

		@Override
		public int hashCode() {
			int prime = 31;
			int result = 1;
			result = prime * result + (uri != null ? uri.hashCode() : 0);
			result = prime * result + (name != null ? name.hashCode() : 0);
			return result;
		}
	}

	public static class Receiver extends BroadcastReceiver {
		@Override
		public void onReceive(Context context, Intent intent) {
			String action = intent != null ? intent.getAction() : null;
			boolean cancel = ACTION_CANCEL.equals(action);
			boolean retry = ACTION_RETRY.equals(action);
			Context bindContext = context.getApplicationContext();
			if (cancel || retry) {
				// Broadcast receivers can't bind to services
				ServiceConnection[] connection = {null};
				connection[0] = new ServiceConnection() {
					@Override
					public void onServiceConnected(ComponentName componentName, IBinder binder) {
						Binder downloadBinder = (Binder) binder;
						if (cancel) {
							downloadBinder.cancelAll();
						} else {
							downloadBinder.retry();
						}
						bindContext.unbindService(connection[0]);
					}

					@Override
					public void onServiceDisconnected(ComponentName componentName) {}
				};
				bindContext.bindService(new Intent(context, DownloadService.class), connection[0], BIND_AUTO_CREATE);
			}
		}
	}
}
