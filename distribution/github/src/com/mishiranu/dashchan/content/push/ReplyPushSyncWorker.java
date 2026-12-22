package com.mishiranu.dashchan.content.push;

import android.content.Context;
import android.os.SystemClock;
import androidx.annotation.NonNull;
import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.NetworkObserver;
import com.mishiranu.dashchan.content.service.WorkerDiagnostics;
import com.mishiranu.dashchan.content.storage.MyPostsStorage;
import com.mishiranu.dashchan.util.Logger;
import com.mishiranu.dashchan.util.NetworkActivityDiagnostics;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public class ReplyPushSyncWorker extends Worker {
	private static final String UNIQUE_SYNC = "reply-push-sync";
	private static final String UNIQUE_DELAYED_SYNC = "reply-push-sync-delayed";
	private static final String UNIQUE_DELETE = "reply-push-delete";
	private static final String UNIQUE_RESET = "reply-push-reset";
	private static final String UNIQUE_PERIODIC = "reply-push-renew";
	private static final String KEY_MODE = "mode";
	private static final String KEY_INSTALLATION_ID = "installation_id";
	private static final String MODE_SYNC = "sync";
	private static final String MODE_RENEW = "renew";
	private static final String MODE_DELETE = "delete";
	private static final String MODE_RESET = "reset";
	private static final int MAX_WATCHES = 20;
	private static final long RESTORE_RENEW_MILLIS = TimeUnit.DAYS.toMillis(5);
	private static final Object RUN_LOCK = new Object();
	private static final java.util.concurrent.atomic.AtomicLong NEXT_RUN = new java.util.concurrent.atomic.AtomicLong();
	private final long runRef = NEXT_RUN.incrementAndGet();

	private static final class WatchTarget {
		public final MyPostsStorage.TrackedPost post;
		public final String watchId;

		private WatchTarget(MyPostsStorage.TrackedPost post, String watchId) {
			this.post = post;
			this.watchId = watchId;
		}
	}

	public ReplyPushSyncWorker(@NonNull Context context, @NonNull WorkerParameters workerParams) {
		super(context, workerParams);
	}

	private static boolean pushEnabled() {
		return Preferences.isTrackMyPostsEnabled() && Preferences.isReplyPushEnabled();
	}

	public static void enqueueSync(Context context) {
		if (!pushEnabled()) return;
		boolean newRevision = ReplyPushPrivateStore.requestSync(context);
		if (ReplyPushPrivateStore.getStatus(context).terminal()) return;
		scheduleSync(context, newRevision ? ExistingWorkPolicy.APPEND_OR_REPLACE : ExistingWorkPolicy.KEEP);
	}

	public static void resumeSync(Context context) {
		if (pushEnabled() && ReplyPushPrivateStore.needsSync(context, System.currentTimeMillis(), RESTORE_RENEW_MILLIS)) {
			scheduleSync(context, ExistingWorkPolicy.KEEP);
		}
	}

	private static void scheduleSync(Context context, ExistingWorkPolicy policy) {
		long delay = ReplyPushPrivateStore.getRetry(context, ReplyPushPrivateStore.RETRY_SYNC)
				.remainingSeconds(System.currentTimeMillis());
		WorkManager manager = WorkManager.getInstance(context.getApplicationContext());
		if (delay > 0L) {
			manager.enqueueUniqueWork(UNIQUE_DELAYED_SYNC, ExistingWorkPolicy.KEEP, newSyncRequest(delay));
		} else {
			manager.enqueueUniqueWork(UNIQUE_SYNC, policy, newSyncRequest(0L));
		}
		WorkerDiagnostics.sampleQueue(context, delay > 0L ? UNIQUE_DELAYED_SYNC : UNIQUE_SYNC);
	}

	public static void updatePeriodicSchedule(Context context, boolean enabled) {
		WorkManager manager = WorkManager.getInstance(context.getApplicationContext());
		if (enabled) {
			PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(ReplyPushSyncWorker.class,
					6L, TimeUnit.DAYS, 1L, TimeUnit.DAYS)
					.setInputData(new Data.Builder().putString(KEY_MODE, MODE_RENEW).build())
					.setConstraints(networkConstraints())
					.setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10L, TimeUnit.SECONDS).build();
			manager.enqueueUniquePeriodicWork(UNIQUE_PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request);
		} else {
			manager.cancelUniqueWork(UNIQUE_PERIODIC);
		}
	}

	public static void enqueueDelete(Context context, String installationId) {
		WorkManager manager = WorkManager.getInstance(context.getApplicationContext());
		manager.cancelUniqueWork(UNIQUE_SYNC);
		manager.cancelUniqueWork(UNIQUE_DELAYED_SYNC);
		manager.cancelUniqueWork(UNIQUE_PERIODIC);
		manager.cancelUniqueWork(UNIQUE_RESET);
		long delay = ReplyPushPrivateStore.getRetry(context, ReplyPushPrivateStore.RETRY_DELETE)
				.remainingSeconds(System.currentTimeMillis());
		manager.enqueueUniqueWork(UNIQUE_DELETE, ExistingWorkPolicy.KEEP,
				newOperationRequest(MODE_DELETE, installationId, delay));
	}

	public static void cancelCleanup(Context context) {
		WorkManager.getInstance(context.getApplicationContext()).cancelUniqueWork(UNIQUE_DELETE);
		if (ReplyPushPrivateStore.isCleanupPending(context)) ReplyPushPrivateStore.cancelCleanup(context);
	}

	public static void enqueueIdentityReset(Context context, String installationId) {
		WorkManager manager = WorkManager.getInstance(context.getApplicationContext());
		manager.cancelUniqueWork(UNIQUE_SYNC);
		manager.cancelUniqueWork(UNIQUE_DELAYED_SYNC);
		manager.cancelUniqueWork(UNIQUE_PERIODIC);
		ReplyPushPrivateStore.clearRetry(context, ReplyPushPrivateStore.RETRY_RESET);
		manager.enqueueUniqueWork(UNIQUE_RESET, ExistingWorkPolicy.KEEP,
				newOperationRequest(MODE_RESET, installationId, 0L));
	}

	public static void resumeIdentityReset(Context context, String installationId) {
		long delay = ReplyPushPrivateStore.getRetry(context, ReplyPushPrivateStore.RETRY_RESET)
				.remainingSeconds(System.currentTimeMillis());
		WorkManager.getInstance(context.getApplicationContext()).enqueueUniqueWork(UNIQUE_RESET,
				ExistingWorkPolicy.KEEP, newOperationRequest(MODE_RESET, installationId, delay));
	}

	private static OneTimeWorkRequest newSyncRequest(long delaySeconds) {
		return newOperationRequest(MODE_SYNC, null, delaySeconds);
	}

	private static OneTimeWorkRequest newOperationRequest(String mode, String installationId, long delaySeconds) {
		Data.Builder data = new Data.Builder().putString(KEY_MODE, mode);
		if (installationId != null) data.putString(KEY_INSTALLATION_ID, installationId);
		OneTimeWorkRequest.Builder builder = new OneTimeWorkRequest.Builder(ReplyPushSyncWorker.class)
				.setInputData(data.build()).setConstraints(networkConstraints())
				.setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10L, TimeUnit.SECONDS);
		if (delaySeconds > 0L) builder.setInitialDelay(delaySeconds, TimeUnit.SECONDS);
		return builder.build();
	}

	private static Constraints networkConstraints() {
		return new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
	}

	@NonNull
	@Override
	public Result doWork() {
		long startedAt = SystemClock.elapsedRealtime();
		WorkerDiagnostics.event(this, "start", 0L);
		for (String name : new String[] {UNIQUE_SYNC, UNIQUE_DELAYED_SYNC, UNIQUE_DELETE,
				UNIQUE_RESET, UNIQUE_PERIODIC}) WorkerDiagnostics.sampleQueue(getApplicationContext(), name);
		try {
			synchronized (RUN_LOCK) {
				WorkerDiagnostics.event(this, "lock_acquired", SystemClock.elapsedRealtime() - startedAt);
				String mode = getInputData().getString(KEY_MODE);
				Result result = MODE_DELETE.equals(mode) ? delete()
						: MODE_RESET.equals(mode) ? resetIdentity() : sync(MODE_RENEW.equals(mode));
				WorkerDiagnostics.event(this, result.getClass().getSimpleName(),
						SystemClock.elapsedRealtime() - startedAt);
				return result;
			}
		} finally {
			WorkerDiagnostics.event(this, "finish", SystemClock.elapsedRealtime() - startedAt);
		}
	}

	private static boolean networkAvailable() {
		NetworkObserver.Snapshot snapshot = NetworkObserver.getInstance().getSnapshot();
		return snapshot.available && snapshot.internet;
	}

	@Override
	public void onStopped() {
		super.onStopped();
		WorkerDiagnostics.event(this, "stopped", 0L);
	}

	private Result sync(boolean renewal) {
		Context context = getApplicationContext();
		if (!pushEnabled() || ReplyPushPrivateStore.isIdentityResetPending(context)) return Result.success();
		long now = System.currentTimeMillis();
		if (!ReplyPushPrivateStore.needsSync(context, now,
				renewal ? TimeUnit.DAYS.toMillis(1) : RESTORE_RENEW_MILLIS)) {
			trace("sync", "skip_current", 0L, 0L, "already_synchronized");
			return Result.success();
		}
		if (deferUntilDue(ReplyPushPrivateStore.RETRY_SYNC, null)) return Result.success();
		if (!networkAvailable()) return awaitNetwork("sync");
		long revision = ReplyPushPrivateStore.claimSync(context);
		String installationId = ReplyPushPrivateStore.getInstallationId(context);
		if (!ReplyPushContract.isInstallationId(installationId)) {
			installationId = rotateInstallation(context, installationId);
		}
		String firebaseRegistrationId = ReplyPushPrivateStore.getFirebaseRegistrationId(context);
		if (StringUtils.isEmpty(firebaseRegistrationId)) {
			if (!pushEnabled() || isStopped()) return Result.success();
			try {
				ReplyPushFirebase.setAutoInitEnabled(context, true);
				trace("sync", "firebase_register", revision, 0L, "start");
				ReplyPushFirebase.awaitRegistration(context);
			} catch (Exception e) {
				return retry("firebase_register", 0, e.getClass().getSimpleName());
			} finally {
				if (!pushEnabled()) {
					try { ReplyPushFirebase.setAutoInitEnabled(context, false); }
					catch (RuntimeException ignored) {}
				}
			}
			firebaseRegistrationId = ReplyPushPrivateStore.getFirebaseRegistrationId(context);
			if (StringUtils.isEmpty(firebaseRegistrationId)) return retry("firebase_register", 0, "missing_registration");
		}
		if (!pushEnabled() || isStopped()) return Result.success();
		revision = ReplyPushPrivateStore.claimSync(context);

		ReplyPushBackendClient client = new ReplyPushBackendClient();
		for (int identityAttempt = 0; identityAttempt < 2; identityAttempt++) {
			String secret = ReplyPushPrivateStore.getSecret(context, installationId);
			if (!pushEnabled() || isStopped()) return Result.success();
			ReplyPushBackendClient.Result registration = client.registerInstallation(
					installationId, firebaseRegistrationId, secret);
			traceServer("sync", "installation_put", revision, registration);
			if (registration.kind == ReplyPushBackendClient.Kind.TEMPORARY) {
				return retryServer("installation_put", registration);
			}
			if (registration.kind == ReplyPushBackendClient.Kind.AUTH_INVALID
					|| registration.kind == ReplyPushBackendClient.Kind.CONFLICT) {
				if (!pushEnabled() || isStopped()) return Result.success();
				if (!ReplyPushPrivateStore.tryAuthRecovery(context)) return terminal("installation_auth", registration.httpStatus);
				installationId = rotateInstallation(context, installationId);
				continue;
			}
			if (registration.kind != ReplyPushBackendClient.Kind.SUCCESS) {
				return terminal("installation_put", registration.httpStatus);
			}
			if (registration.installationSecret != null) {
				ReplyPushPrivateStore.putSecret(context, installationId,
						registration.installationSecret);
				secret = registration.installationSecret;
			}
			if (StringUtils.isEmpty(secret)) {
				if (!ReplyPushPrivateStore.tryAuthRecovery(context)) return terminal("missing_secret", 0);
				installationId = rotateInstallation(context, installationId);
				continue;
			}
			if (!pushEnabled() || isStopped()) return Result.success();
			Result watchesResult = syncWatches(client, installationId, secret, revision);
			if (watchesResult != null) {
				return watchesResult;
			}
			if (!pushEnabled() || isStopped()) return Result.success();
			ReplyPushPrivateStore.completeSync(context, revision, System.currentTimeMillis());
			trace("sync", "synchronized", revision, 0L, "success");
			updatePeriodicSchedule(context, true);
			return Result.success();
		}
		return terminal("installation_auth", 0);
	}

	private Result terminal(String step, int status) {
		if (!pushEnabled() || isStopped()) return Result.success();
		ReplyPushPrivateStore.markSyncTerminal(getApplicationContext(), step, status);
		updatePeriodicSchedule(getApplicationContext(), false);
		return Result.failure();
	}

	private Result syncWatches(ReplyPushBackendClient client, String installationId, String secret, long revision) {
		List<MyPostsStorage.TrackedPost> posts = new ArrayList<>(MyPostsStorage.getInstance().getPosts());
		ArrayList<WatchTarget> targets = new ArrayList<>(MAX_WATCHES);
		for (MyPostsStorage.TrackedPost post : posts) {
			if (targets.size() >= MAX_WATCHES) {
				break;
			}
			String postNumber = post.postNumber.toString();
			if (!post.trackingActive || post.threadDeleted
					|| !ReplyPushContract.SUPPORTED_CHAN_NAME.equals(post.chanName)
					|| !ReplyPushContract.SUPPORTED_BOARD_NAME.equals(post.boardName)
					|| !ReplyPushContract.isCanonicalPositiveNumber(post.threadNumber)
					|| !ReplyPushContract.isCanonicalPositiveNumber(postNumber)) {
				continue;
			}
			String watchId = ReplyPushContract.makeWatchId(installationId, post.chanName,
					post.boardName, post.threadNumber, postNumber);
			if (watchId != null) {
				targets.add(new WatchTarget(post, watchId));
			}
		}

		Context context = getApplicationContext();
		Set<String> storedWatchIds = ReplyPushPrivateStore.getWatchIds(context, installationId);
		Set<String> storedRejectedWatchIds = ReplyPushPrivateStore.getRejectedWatchIds(context,
				installationId);
		HashSet<String> desiredWatchIds = new HashSet<>();
		for (WatchTarget target : targets) {
			desiredWatchIds.add(target.watchId);
		}
		HashSet<String> retainedWatchIds = new HashSet<>(storedWatchIds);
		HashSet<String> rejectedWatchIds = new HashSet<>(storedRejectedWatchIds);
		rejectedWatchIds.retainAll(desiredWatchIds);
		for (String watchId : storedWatchIds) {
			if (desiredWatchIds.contains(watchId)) {
				continue;
			}
			if (!pushEnabled() || isStopped()) return Result.success();
			ReplyPushBackendClient.Result result = client.deleteWatch(installationId, secret, watchId);
			traceServer("sync", "watch_delete", revision, result);
			if (result.kind == ReplyPushBackendClient.Kind.TEMPORARY) {
				return retryServer("watch_delete", result);
			}
			if (result.kind == ReplyPushBackendClient.Kind.AUTH_INVALID
					|| result.kind == ReplyPushBackendClient.Kind.CONFLICT) {
				if (!pushEnabled() || isStopped()) return Result.success();
				if (!ReplyPushPrivateStore.tryAuthRecovery(context)) return terminal("watch_auth", result.httpStatus);
				rotateInstallation(context, installationId);
				return retry("watch_auth", 0, result.kind.name());
			}
			if (result.kind == ReplyPushBackendClient.Kind.SUCCESS
					|| result.kind == ReplyPushBackendClient.Kind.PERMANENT) {
				retainedWatchIds.remove(watchId);
			}
		}

		for (WatchTarget target : targets) {
			if (rejectedWatchIds.contains(target.watchId)) {
				continue;
			}
			MyPostsStorage.TrackedPost post = target.post;
			if (!pushEnabled() || isStopped()) return Result.success();
			ReplyPushBackendClient.Result result = client.putWatch(installationId, secret,
					post.chanName, post.boardName, post.threadNumber, post.postNumber.toString());
			traceServer("sync", "watch_put", revision, result);
			if (result.kind == ReplyPushBackendClient.Kind.TEMPORARY) {
				return retryServer("watch_put", result);
			}
			if (result.kind == ReplyPushBackendClient.Kind.AUTH_INVALID
					|| result.kind == ReplyPushBackendClient.Kind.CONFLICT) {
				if (!pushEnabled() || isStopped()) return Result.success();
				if (!ReplyPushPrivateStore.tryAuthRecovery(context)) return terminal("watch_auth", result.httpStatus);
				rotateInstallation(context, installationId);
				return retry("watch_auth", 0, result.kind.name());
			}
			if (result.kind == ReplyPushBackendClient.Kind.SUCCESS) {
				retainedWatchIds.add(target.watchId);
			} else {
				retainedWatchIds.remove(target.watchId);
				if (result.kind == ReplyPushBackendClient.Kind.PERMANENT) {
					rejectedWatchIds.add(target.watchId);
				}
			}
		}
		retainedWatchIds.retainAll(desiredWatchIds);
		ReplyPushPrivateStore.setWatchIds(context, installationId, retainedWatchIds);
		ReplyPushPrivateStore.setRejectedWatchIds(context, installationId, rejectedWatchIds);
		return null;
	}

	private Result delete() {
		Context context = getApplicationContext();
		if (pushEnabled()) return Result.success();
		if (!ReplyPushPrivateStore.isCleanupPending(context)) {
			if (ReplyPushPrivateStore.getInstallationId(context) == null
					&& ReplyPushPrivateStore.getFirebaseRegistrationId(context) == null) return Result.success();
			ReplyPushPrivateStore.beginCleanup(context);
		}
		long generation = ReplyPushPrivateStore.cleanupGeneration(context);
		if (deferUntilDue(ReplyPushPrivateStore.RETRY_DELETE, null)) return Result.success();
		if (!networkAvailable()) return awaitNetwork("delete");
		boolean firebaseFailed = false;
		boolean serverFailed = false;
		int retryAfter = 0, httpStatus = 0;
		if (!ReplyPushPrivateStore.isFirebaseCleanupDone(context)) {
			String registrationId = ReplyPushPrivateStore.getFirebaseRegistrationId(context);
			try {
				ReplyPushFirebase.setAutoInitEnabled(context, false);
				firebaseFailed = !ReplyPushFirebase.unregister(context);
			} catch (RuntimeException e) {
				firebaseFailed = true;
			}
			trace("delete", "firebase_unregister", generation, 0L, firebaseFailed ? "temporary" : "success");
			if (!firebaseFailed) ReplyPushPrivateStore.markFirebaseCleanupDone(context, generation, registrationId);
		}
		if (!ReplyPushPrivateStore.isCleanupCurrent(context, generation) || isStopped()) return Result.success();
		if (!ReplyPushPrivateStore.isServerCleanupDone(context)) {
			String installationId = ReplyPushPrivateStore.getInstallationId(context);
			String secret = ReplyPushPrivateStore.getSecret(context, installationId);
			if (ReplyPushContract.isInstallationId(installationId) && !StringUtils.isEmpty(secret)) {
				ReplyPushBackendClient.Result result = new ReplyPushBackendClient().deleteInstallation(installationId, secret);
				traceServer("delete", "installation_delete", generation, result);
				serverFailed = result.kind == ReplyPushBackendClient.Kind.TEMPORARY;
				retryAfter = result.retryAfterSeconds;
				httpStatus = result.httpStatus;
				if (!serverFailed) {
					if (result.kind != ReplyPushBackendClient.Kind.SUCCESS) {
						trace("delete", "installation_delete_terminal", generation, 0L, result.kind.name());
					}
					ReplyPushPrivateStore.clearInstallation(context, installationId);
				}
			}
			if (!serverFailed) ReplyPushPrivateStore.markServerCleanupDone(context, generation);
		}
		if (!ReplyPushPrivateStore.isCleanupCurrent(context, generation) || isStopped()) return Result.success();
		if (firebaseFailed || serverFailed) {
			return retryOperation(ReplyPushPrivateStore.RETRY_DELETE, null,
					serverFailed ? "installation_delete" : "firebase_unregister", retryAfter, "temporary", httpStatus, false);
		}
		ReplyPushPrivateStore.finishCleanup(context, generation);
		trace("delete", "cleanup_finished", generation, 0L, "local_cleanup_complete");
		return Result.success();
	}

	private Result resetIdentity() {
		Context context = getApplicationContext();
		if (!pushEnabled() || !ReplyPushPrivateStore.isIdentityResetPending(context)) return Result.success();
		String installationId = getInputData().getString(KEY_INSTALLATION_ID);
		if (deferUntilDue(ReplyPushPrivateStore.RETRY_RESET, installationId)) return Result.success();
		if (!networkAvailable()) return awaitNetwork("reset");
		MyPostsStorage storage = MyPostsStorage.getInstance();
		storage.deactivateAllTracking();
		if (!storage.awaitSaved()) {
			Logger.write(Logger.Type.ERROR, "ReplyPush", "identity_reset_save_failed");
			// Do not delete server state/rotate identity until local tracking changes are durable.
			return retryOperation(ReplyPushPrivateStore.RETRY_RESET, installationId, "save_tracking", 0, "temporary");
		}
		String secret = ReplyPushPrivateStore.getSecret(context, installationId);
		if (!ReplyPushContract.isInstallationId(installationId) || StringUtils.isEmpty(secret)) {
			ReplyPushPrivateStore.markIdentityResetFailed(context);
			return Result.failure();
		}
		if (!ReplyPushPrivateStore.isIdentityResetServerDeleted(context)) {
			ReplyPushBackendClient.Result deletion = new ReplyPushBackendClient()
					.deleteInstallation(installationId, secret);
			traceServer("reset", "installation_delete", 0L, deletion);
			if (deletion.kind == ReplyPushBackendClient.Kind.TEMPORARY) {
				return retryOperation(ReplyPushPrivateStore.RETRY_RESET, installationId, "installation_delete", deletion.retryAfterSeconds, deletion.kind.name());
			}
			if (deletion.kind != ReplyPushBackendClient.Kind.SUCCESS) {
				ReplyPushPrivateStore.markIdentityResetFailed(context);
				return Result.failure();
			}
			ReplyPushPrivateStore.markIdentityResetServerDeleted(context);
		}
		if (!pushEnabled() || isStopped()) return Result.success();
		try {
			ReplyPushFirebase.setAutoInitEnabled(context, false);
		} catch (RuntimeException ignored) {
			// Token removal below remains authoritative and is retried before identity rotation.
		}
		if (!ReplyPushFirebase.unregister(context)) {
			trace("reset", "firebase_unregister", 0L, 0L, "temporary");
			return retryOperation(ReplyPushPrivateStore.RETRY_RESET, installationId, "firebase_unregister", 0, "temporary");
		}
		trace("reset", "firebase_unregister", 0L, 0L, "success");
		if (!pushEnabled() || isStopped()) return Result.success();
		ReplyPushPrivateStore.clearRegistration(context);
		Preferences.setReplyPushHandledEvents(new HashSet<>());
		Preferences.setReplyPushNotifiedReplies(new HashSet<>());
		if (Preferences.isTrackMyPostsEnabled() && Preferences.isReplyPushEnabled()) {
			ReplyPushPrivateStore.setInstallationId(context, ReplyPushContract.newInstallationId());
		} else {
			ReplyPushPrivateStore.setInstallationId(context, null);
		}
		ReplyPushPrivateStore.markIdentityResetSucceeded(context);
		ReplyPushPrivateStore.clearRetry(context, ReplyPushPrivateStore.RETRY_RESET);
		if (pushEnabled()) {
			ReplyPushPrivateStore.clearRetry(context, ReplyPushPrivateStore.RETRY_SYNC);
			ReplyPushPrivateStore.allowNewSync(context);
			ReplyPushPrivateStore.requestSync(context);
			return sync(false);
		}
		return Result.success();
	}

	private static String rotateInstallation(Context context, String previousId) {
		ReplyPushPrivateStore.clearInstallation(context, previousId);
		String installationId = ReplyPushContract.newInstallationId();
		ReplyPushPrivateStore.setInstallationId(context, installationId);
		return installationId;
	}

	private void trace(String mode, String step, long revision, long retryAfter, String outcome) {
		NetworkActivityDiagnostics.event("event=reply_push_step run_ref=" + runRef + " mode=" + mode + " step=" + step
				+ " revision=" + revision + " retry_after_seconds=" + retryAfter + " outcome=" + outcome, true);
	}

	private void traceServer(String mode, String step, long revision, ReplyPushBackendClient.Result result) {
		NetworkActivityDiagnostics.event("event=reply_push_step run_ref=" + runRef + " mode=" + mode + " step=" + step
				+ " revision=" + revision + " http_status=" + result.httpStatus
				+ " error_type=" + (result.errorType != null ? result.errorType : "none")
				+ " retry_after_seconds=" + result.retryAfterSeconds + " outcome=" + result.kind.name(), true);
	}

	private boolean deferUntilDue(String mode, String installationId) {
		Context context = getApplicationContext();
		ReplyPushPrivateStore.RetryState retry = ReplyPushPrivateStore.getRetry(context, mode);
		long delay = retry.remainingSeconds(System.currentTimeMillis());
		if (delay <= 0L) return false;
		scheduleRetry(mode, installationId, delay);
		NetworkActivityDiagnostics.event("event=reply_push_deferred run_ref=" + runRef + " mode=" + mode + " failures=" + retry.failures()
				+ " remaining_seconds=" + delay + " next_attempt_at=" + retry.displayDueAt(System.currentTimeMillis())
				+ " first_failure_at=" + retry.firstFailureAt(), true);
		return true;
	}

	private Result retry(String reason, int retryAfterSeconds, String outcome) {
		return retryOperation(ReplyPushPrivateStore.RETRY_SYNC, null, reason, retryAfterSeconds, outcome, 0, false);
	}

	private Result retryServer(String reason, ReplyPushBackendClient.Result result) {
		return retryOperation(ReplyPushPrivateStore.RETRY_SYNC, null, reason, result.retryAfterSeconds,
				result.errorType != null ? result.errorType : result.kind.name(), result.httpStatus, true);
	}

	private Result retryOperation(String mode, String installationId, String reason, int retryAfterSeconds, String outcome) {
		return retryOperation(mode, installationId, reason, retryAfterSeconds, outcome, 0, false);
	}

	private Result retryOperation(String mode, String installationId, String reason, int retryAfterSeconds,
			String outcome, int httpStatus, boolean serverFailure) {
		if (isStopped() || (ReplyPushPrivateStore.RETRY_DELETE.equals(mode) ? pushEnabled() : !pushEnabled())) {
			return Result.success();
		}
		if (httpStatus <= 0 && !networkAvailable()) return awaitNetwork(mode);
		Context context = getApplicationContext();
		long now = System.currentTimeMillis();
		ReplyPushPrivateStore.RetryState retry = ReplyPushPrivateStore.recordRetry(context, mode, retryAfterSeconds, now, reason, httpStatus, serverFailure);
		long delay = retry.remainingSeconds(now);
		scheduleRetry(mode, installationId, delay);
		NetworkActivityDiagnostics.event("event=reply_push_retry_scheduled run_ref=" + runRef + " mode=" + mode + " reason=" + reason
				+ " outcome=" + outcome + " failures=" + retry.failures() + " delay_seconds=" + delay
				+ " http_status=" + httpStatus + " retry_after_seconds=" + retryAfterSeconds
				+ " next_attempt_at=" + retry.displayDueAt(System.currentTimeMillis()), true);
		return Result.success();
	}

	private Result awaitNetwork(String mode) {
		NetworkActivityDiagnostics.event("event=reply_push_deferred run_ref=" + runRef + " mode=" + mode + " reason=network_unavailable", true);
		return Result.retry();
	}

	private void scheduleRetry(String mode, String installationId, long delay) {
		String unique = ReplyPushPrivateStore.RETRY_DELETE.equals(mode) ? UNIQUE_DELETE
				: ReplyPushPrivateStore.RETRY_RESET.equals(mode) ? UNIQUE_RESET : UNIQUE_DELAYED_SYNC;
		WorkManager.getInstance(getApplicationContext()).enqueueUniqueWork(unique, ExistingWorkPolicy.REPLACE,
				newOperationRequest(mode, installationId, delay));
	}
}
