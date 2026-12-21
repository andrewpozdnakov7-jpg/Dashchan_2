package com.mishiranu.dashchan.content.push;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;
import com.mishiranu.dashchan.content.Preferences;
import chan.util.StringUtils;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

final class ReplyPushPrivateStore {
	private static final String NAME = "reply_push_private";
	private static final String KEY_INSTALLATION_ID = "installation_id";
	private static final String KEY_INSTALLATION_SECRET = "installation_secret";
	private static final String KEY_FIREBASE_REGISTRATION_ID = "firebase_registration_id";
	private static final String KEY_CONSENT_ACCEPTED = "consent_accepted";
	private static final String KEY_WATCH_IDS = "watch_ids";
	private static final String KEY_REJECTED_WATCH_IDS = "rejected_watch_ids";
	private static final String KEY_RESET_PENDING = "reset_pending";
	private static final String KEY_RESET_FAILED = "reset_failed";
	private static final String KEY_RESET_SERVER_DELETED = "reset_server_deleted";
	private static final String KEY_LAST_RESET_SUCCESS = "last_reset_success";
	private static final String KEY_SYNC_REQUESTED = "sync_requested";
	private static final String KEY_SYNC_CLAIMED = "sync_claimed";
	private static final String KEY_SYNC_COMPLETED = "sync_completed";
	private static final String KEY_LAST_SYNC_SUCCESS = "last_sync_success";
	private static final String KEY_CLEANUP_PENDING = "cleanup_pending";
	private static final String KEY_CLEANUP_GENERATION = "cleanup_generation";
	private static final String KEY_CLEANUP_FIREBASE_DONE = "cleanup_firebase_done";
	private static final String KEY_CLEANUP_SERVER_DONE = "cleanup_server_done";
	private static final String KEY_SYNC_FAILURE_STEP = "sync_failure_step";
	private static final String KEY_SYNC_HTTP_STATUS = "sync_http_status";
	private static final String KEY_SYNC_GENERATION = "sync_failure_generation";
	private static final String KEY_SYNC_SERVER_FAILURES = "sync_server_failures";
	private static final String KEY_SYNC_WARNING_OFFERED = "sync_warning_offered";
	private static final String KEY_SYNC_TERMINAL = "sync_terminal";
	private static final String KEY_AUTH_RECOVERY_USED = "sync_auth_recovery_used";

	static final String RETRY_SYNC = "sync";
	static final String RETRY_DELETE = "delete";
	static final String RETRY_RESET = "reset";

	record RetryState(int failures, long scheduledAt, long dueAt, long firstFailureAt,
			long elapsedAt, int bootCount) {
		long remainingSeconds(long now) {
			if (dueAt <= 0L) return 0L;
			if (elapsedAt >= 0L && SystemClock.elapsedRealtime() >= elapsedAt) {
				return ReplyPushRetryPolicy.remainingSeconds(SystemClock.elapsedRealtime(), elapsedAt,
						elapsedAt + Math.max(0L, dueAt - scheduledAt));
			}
			return ReplyPushRetryPolicy.remainingSeconds(now, scheduledAt, dueAt);
		}

		long displayDueAt(long now) {
			return dueAt <= 0L ? 0L : now + remainingSeconds(now) * 1000L;
		}
	}


	private ReplyPushPrivateStore() {}

	private static String retryKey(String mode, String field) {
		return "retry_" + mode + "_" + field;
	}

	private static Integer currentBoot;
	private static final Set<String> rebasedWithoutBootCount = new HashSet<>();

	private static int bootCount(Context context) {
		if (currentBoot == null) {
			try { currentBoot = Settings.Global.getInt(context.getContentResolver(), "boot_count", -1); }
			catch (RuntimeException e) { currentBoot = -1; }
		}
		return currentBoot;
	}

	static synchronized RetryState getRetry(Context context, String mode) {
		SharedPreferences preferences = getPreferences(context);
		int failures = preferences.getInt(retryKey(mode, "failures"), 0);
		long firstFailureAt = preferences.getLong(retryKey(mode, "first_failure_at"), 0L);
		long scheduledAt = preferences.getLong(retryKey(mode, "scheduled_at"), 0L);
		long dueAt = preferences.getLong(retryKey(mode, "due_at"), 0L);
		long elapsedAt = preferences.getLong(retryKey(mode, "elapsed_at"), -1L);
		int current = bootCount(context), previous = preferences.getInt(retryKey(mode, "boot_count"), -1);
		if (dueAt > 0L && ((current < 0 ? !rebasedWithoutBootCount.contains(mode) : current != previous) || elapsedAt < 0L
				|| SystemClock.elapsedRealtime() < elapsedAt)) {
			long now = System.currentTimeMillis();
			// Rebase once after a reboot, retaining the remaining wall-clock delay.
			long remaining = ReplyPushRetryPolicy.remainingSeconds(now, scheduledAt, dueAt);
			scheduledAt = now;
			dueAt = now + remaining * 1000L;
			elapsedAt = SystemClock.elapsedRealtime();
			if (current < 0) rebasedWithoutBootCount.add(mode);
			preferences.edit().putLong(retryKey(mode, "scheduled_at"), scheduledAt)
					.putLong(retryKey(mode, "due_at"), dueAt).putLong(retryKey(mode, "elapsed_at"), elapsedAt)
					.putInt(retryKey(mode, "boot_count"), current).commit();
		}
		return new RetryState(failures, scheduledAt, dueAt, firstFailureAt, elapsedAt, current);
	}

	static synchronized RetryState recordRetry(Context context, String mode, int retryAfterSeconds, long now, String step, int httpStatus, boolean serverFailure) {
		RetryState previous = getRetry(context, mode);
		int failures = Math.min(1000, Math.max(0, previous.failures));
		long delay = ReplyPushRetryPolicy.delaySeconds(RETRY_DELETE.equals(mode), failures, retryAfterSeconds);
		long maximum = Math.max(86400L, retryAfterSeconds);
		long jitterLimit = Math.min(delay / 4L, maximum - delay);
		if (jitterLimit > 0L) delay += java.util.concurrent.ThreadLocalRandom.current().nextLong(jitterLimit + 1L);
		long dueAt = now + delay * 1000L;
		int current = bootCount(context);
		long elapsedAt = SystemClock.elapsedRealtime();
		if (current < 0) rebasedWithoutBootCount.add(mode);
		RetryState next = new RetryState(failures + 1, now, dueAt, failures == 0 ? now : previous.firstFailureAt,
				elapsedAt, current);
		SharedPreferences preferences = getPreferences(context);
		SharedPreferences.Editor editor = preferences.edit().putInt(retryKey(mode, "failures"), next.failures)
				.putLong(retryKey(mode, "scheduled_at"), now).putLong(retryKey(mode, "due_at"), dueAt)
				.putLong(retryKey(mode, "first_failure_at"), next.firstFailureAt)
				.putLong(retryKey(mode, "elapsed_at"), elapsedAt).putInt(retryKey(mode, "boot_count"), current);
		if (RETRY_SYNC.equals(mode)) {
			if (failures == 0) {
				editor.putLong(KEY_SYNC_GENERATION, preferences.getLong(KEY_SYNC_GENERATION, 0L) + 1L)
						.remove(KEY_SYNC_WARNING_OFFERED);
			}
			int consecutive = failures == 0 ? 0 : preferences.getInt(KEY_SYNC_SERVER_FAILURES, 0);
			editor.putString(KEY_SYNC_FAILURE_STEP, step).putInt(KEY_SYNC_HTTP_STATUS, httpStatus)
					.putInt(KEY_SYNC_SERVER_FAILURES, serverFailure ? Math.min(1000, consecutive + 1) : 0);
		}
		editor.commit();
		ReplyPushManager.notifyStatusChanged();
		return next;
	}

	private static SharedPreferences.Editor clearRetry(SharedPreferences.Editor editor, String mode) {
		return editor.remove(retryKey(mode, "failures")).remove(retryKey(mode, "scheduled_at"))
				.remove(retryKey(mode, "due_at")).remove(retryKey(mode, "first_failure_at")).remove(retryKey(mode, "elapsed_at"))
				.remove(retryKey(mode, "boot_count"));
	}

	static synchronized void clearRetry(Context context, String mode) {
		clearRetry(getPreferences(context).edit(), mode).commit();
	}

	// Events before the worker claims a revision are covered by the same snapshot.
	static synchronized boolean requestSync(Context context) {
		SharedPreferences preferences = getPreferences(context);
		long requested = preferences.getLong(KEY_SYNC_REQUESTED, 0L);
		if (requested > preferences.getLong(KEY_SYNC_CLAIMED, 0L)) return false;
		preferences.edit().putLong(KEY_SYNC_REQUESTED, requested + 1L).commit();
		return true;
	}

	static synchronized boolean needsSync(Context context, long now, long renewAfterMillis) {
		SharedPreferences preferences = getPreferences(context);
		long lastSuccess = preferences.getLong(KEY_LAST_SYNC_SUCCESS, 0L);
		return !preferences.getBoolean(KEY_SYNC_TERMINAL, false)
				&& (preferences.getLong(KEY_SYNC_REQUESTED, 0L) > preferences.getLong(KEY_SYNC_COMPLETED, 0L)
				|| lastSuccess <= 0L || lastSuccess > now || now - lastSuccess >= renewAfterMillis);
	}

	static synchronized long claimSync(Context context) {
		SharedPreferences preferences = getPreferences(context);
		long revision = preferences.getLong(KEY_SYNC_REQUESTED, 0L);
		if (revision <= preferences.getLong(KEY_SYNC_COMPLETED, 0L)) revision++;
		preferences.edit().putLong(KEY_SYNC_REQUESTED, revision).putLong(KEY_SYNC_CLAIMED, revision).commit();
		return revision;
	}

	static synchronized void completeSync(Context context, long revision, long now) {
		SharedPreferences.Editor editor = getPreferences(context).edit().putLong(KEY_SYNC_COMPLETED, revision)
				.putLong(KEY_LAST_SYNC_SUCCESS, now);
		clearRetry(editor, RETRY_SYNC).remove(KEY_SYNC_FAILURE_STEP).remove(KEY_SYNC_HTTP_STATUS)
				.remove(KEY_SYNC_SERVER_FAILURES).remove(KEY_SYNC_WARNING_OFFERED).remove(KEY_SYNC_TERMINAL)
				.remove(KEY_AUTH_RECOVERY_USED).commit();
		ReplyPushManager.notifyStatusChanged();
	}

	static synchronized ReplyPushStatus getStatus(Context context) {
		SharedPreferences preferences = getPreferences(context);
		boolean cleanup = isCleanupPending(context);
		RetryState retry = getRetry(context, cleanup ? RETRY_DELETE : RETRY_SYNC);
		return new ReplyPushStatus(preferences.getLong(KEY_LAST_SYNC_SUCCESS, 0L), retry.displayDueAt(System.currentTimeMillis()),
				cleanup, retry.failures, preferences.getString(KEY_SYNC_FAILURE_STEP, null),
				preferences.getInt(KEY_SYNC_HTTP_STATUS, 0), preferences.getLong(KEY_SYNC_GENERATION, 0L),
				preferences.getInt(KEY_SYNC_SERVER_FAILURES, 0), preferences.getBoolean(KEY_SYNC_WARNING_OFFERED, false),
				preferences.getBoolean(KEY_SYNC_TERMINAL, false));
	}

	static synchronized boolean claimWarning(Context context, long generation) {
		ReplyPushStatus status = getStatus(context);
		if (!status.isOutage(generation) || status.warningOffered()) return false;
		return getPreferences(context).edit().putBoolean(KEY_SYNC_WARNING_OFFERED, true).commit();
	}

	static synchronized boolean tryAuthRecovery(Context context) {
		SharedPreferences preferences = getPreferences(context);
		if (preferences.getBoolean(KEY_AUTH_RECOVERY_USED, false)) return false;
		return preferences.edit().putBoolean(KEY_AUTH_RECOVERY_USED, true).commit();
	}

	static synchronized void markSyncTerminal(Context context, String reason, int status) {
		clearRetry(getPreferences(context).edit(), RETRY_SYNC).putBoolean(KEY_SYNC_TERMINAL, true)
				.putString(KEY_SYNC_FAILURE_STEP, reason).putInt(KEY_SYNC_HTTP_STATUS, status).commit();
		ReplyPushManager.notifyStatusChanged();
	}

	static synchronized void allowNewSync(Context context) {
		getPreferences(context).edit().remove(KEY_SYNC_TERMINAL).remove(KEY_AUTH_RECOVERY_USED).commit();
	}

	static synchronized boolean beginCleanup(Context context) {
		SharedPreferences preferences = getPreferences(context);
		if (preferences.getBoolean(KEY_CLEANUP_PENDING, false)) return false;
		SharedPreferences.Editor editor = preferences.edit().remove(KEY_CONSENT_ACCEPTED)
				.putBoolean(KEY_CLEANUP_PENDING, true).putLong(KEY_CLEANUP_GENERATION,
						preferences.getLong(KEY_CLEANUP_GENERATION, 0L) + 1L)
				.remove(KEY_CLEANUP_FIREBASE_DONE).remove(KEY_CLEANUP_SERVER_DONE);
		clearRetry(editor, RETRY_DELETE).commit();
		ReplyPushManager.notifyStatusChanged();
		return true;
	}

	static synchronized boolean isCleanupPending(Context context) {
		return getPreferences(context).getBoolean(KEY_CLEANUP_PENDING, false);
	}

	static synchronized boolean isFirebaseCleanupDone(Context context) {
		return getPreferences(context).getBoolean(KEY_CLEANUP_FIREBASE_DONE, false);
	}

	static synchronized boolean isServerCleanupDone(Context context) {
		return getPreferences(context).getBoolean(KEY_CLEANUP_SERVER_DONE, false);
	}

	static synchronized long cleanupGeneration(Context context) {
		return getPreferences(context).getLong(KEY_CLEANUP_GENERATION, 0L);
	}

	static synchronized boolean isCleanupCurrent(Context context, long generation) {
		return isCleanupPending(context) && cleanupGeneration(context) == generation
				&& !Preferences.isReplyPushEnabled();
	}

	static synchronized void markFirebaseCleanupDone(Context context, long generation, String registrationId) {
		SharedPreferences.Editor editor = getPreferences(context).edit();
		if (java.util.Objects.equals(registrationId, getFirebaseRegistrationId(context))) {
			editor.remove(KEY_FIREBASE_REGISTRATION_ID);
		}
		if (isCleanupCurrent(context, generation)) editor.putBoolean(KEY_CLEANUP_FIREBASE_DONE, true);
		editor.commit();
	}

	static synchronized void markServerCleanupDone(Context context, long generation) {
		if (isCleanupCurrent(context, generation)) {
			getPreferences(context).edit().putBoolean(KEY_CLEANUP_SERVER_DONE, true).commit();
		}
	}

	static synchronized void cancelCleanup(Context context) {
		SharedPreferences.Editor editor = getPreferences(context).edit().remove(KEY_CLEANUP_PENDING)
				.remove(KEY_CLEANUP_FIREBASE_DONE).remove(KEY_CLEANUP_SERVER_DONE);
		clearRetry(editor, RETRY_DELETE).commit();
	}

	static synchronized void finishCleanup(Context context, long generation) {
		if (isCleanupCurrent(context, generation) && isFirebaseCleanupDone(context) && isServerCleanupDone(context)) {
			SharedPreferences preferences = getPreferences(context);
			long failureGeneration = preferences.getLong(KEY_SYNC_GENERATION, 0L);
			preferences.edit().clear().putLong(KEY_CLEANUP_GENERATION, generation)
					.putLong(KEY_SYNC_GENERATION, failureGeneration).commit();
			ReplyPushManager.notifyStatusChanged();
		}
	}

	private static SharedPreferences getPreferences(Context context) {
		return context.getSharedPreferences(NAME, Context.MODE_PRIVATE);
	}

	public static synchronized String getInstallationId(Context context) {
		String installationId = getPreferences(context).getString(KEY_INSTALLATION_ID, null);
		return ReplyPushContract.isInstallationId(installationId) ? installationId : null;
	}

	public static synchronized void setInstallationId(Context context, String installationId) {
		if (installationId != null && !ReplyPushContract.isInstallationId(installationId)) {
			throw new IllegalArgumentException();
		}
		SharedPreferences preferences = getPreferences(context);
		String currentInstallationId = preferences.getString(KEY_INSTALLATION_ID, null);
		if (java.util.Objects.equals(currentInstallationId, installationId)) {
			return;
		}
		SharedPreferences.Editor editor = preferences.edit().remove(KEY_INSTALLATION_SECRET)
				.remove(KEY_WATCH_IDS).remove(KEY_REJECTED_WATCH_IDS);
		if (installationId != null) {
			editor.putString(KEY_INSTALLATION_ID, installationId);
		} else {
			editor.remove(KEY_INSTALLATION_ID);
		}
		editor.commit();
	}

	public static synchronized boolean hasConsent(Context context) {
		return getPreferences(context).getBoolean(KEY_CONSENT_ACCEPTED, false);
	}

	public static synchronized void setConsent(Context context, boolean accepted) {
		SharedPreferences.Editor editor = getPreferences(context).edit();
		if (accepted) {
			editor.putBoolean(KEY_CONSENT_ACCEPTED, true);
		} else {
			editor.remove(KEY_CONSENT_ACCEPTED);
		}
		editor.commit();
	}

	public static synchronized String getSecret(Context context, String installationId) {
		if (StringUtils.isEmpty(installationId)) {
			return null;
		}
		SharedPreferences preferences = getPreferences(context);
		return installationId.equals(preferences.getString(KEY_INSTALLATION_ID, null))
				? preferences.getString(KEY_INSTALLATION_SECRET, null) : null;
	}

	public static synchronized void putSecret(Context context, String installationId, String secret) {
		if (!ReplyPushContract.isInstallationId(installationId) || StringUtils.isEmpty(secret)) {
			throw new IllegalArgumentException();
		}
		if (installationId.equals(getInstallationId(context))) {
			getPreferences(context).edit().putString(KEY_INSTALLATION_SECRET, secret).commit();
		}
	}

	public static synchronized String getFirebaseRegistrationId(Context context) {
		return getPreferences(context).getString(KEY_FIREBASE_REGISTRATION_ID, null);
	}

	public static synchronized void setFirebaseRegistrationId(Context context, String registrationId) {
		SharedPreferences.Editor editor = getPreferences(context).edit();
		if (StringUtils.isEmpty(registrationId)) {
			editor.remove(KEY_FIREBASE_REGISTRATION_ID);
		} else {
			editor.putString(KEY_FIREBASE_REGISTRATION_ID, registrationId);
		}
		editor.apply();
	}

	static synchronized void onFirebaseUnregistered(Context context, String registrationId) {
		if (registrationId.equals(getFirebaseRegistrationId(context))) setFirebaseRegistrationId(context, null);
	}

	public static synchronized Set<String> getWatchIds(Context context, String installationId) {
		if (installationId == null || !installationId.equals(
				getPreferences(context).getString(KEY_INSTALLATION_ID, null))) {
			return Collections.emptySet();
		}
		return new HashSet<>(getPreferences(context).getStringSet(KEY_WATCH_IDS,
				Collections.emptySet()));
	}

	public static synchronized void setWatchIds(Context context, String installationId,
			Set<String> watchIds) {
		SharedPreferences preferences = getPreferences(context);
		if (installationId != null && installationId.equals(
				preferences.getString(KEY_INSTALLATION_ID, null))) {
			preferences.edit().putStringSet(KEY_WATCH_IDS, new HashSet<>(watchIds)).apply();
		}
	}

	public static synchronized Set<String> getRejectedWatchIds(Context context, String installationId) {
		if (installationId == null || !installationId.equals(
				getPreferences(context).getString(KEY_INSTALLATION_ID, null))) {
			return Collections.emptySet();
		}
		return new HashSet<>(getPreferences(context).getStringSet(KEY_REJECTED_WATCH_IDS,
				Collections.emptySet()));
	}

	public static synchronized void setRejectedWatchIds(Context context, String installationId,
			Set<String> watchIds) {
		SharedPreferences preferences = getPreferences(context);
		if (installationId != null && installationId.equals(
				preferences.getString(KEY_INSTALLATION_ID, null))) {
			preferences.edit().putStringSet(KEY_REJECTED_WATCH_IDS, new HashSet<>(watchIds)).apply();
		}
	}

	public static synchronized void clearInstallation(Context context, String installationId) {
		SharedPreferences preferences = getPreferences(context);
		if (installationId == null || installationId.equals(
				preferences.getString(KEY_INSTALLATION_ID, null))) {
			preferences.edit().remove(KEY_INSTALLATION_ID).remove(KEY_INSTALLATION_SECRET)
					.remove(KEY_WATCH_IDS).remove(KEY_REJECTED_WATCH_IDS).apply();
		}
	}

	public static synchronized boolean beginIdentityReset(Context context) {
		SharedPreferences preferences = getPreferences(context);
		if (preferences.getBoolean(KEY_RESET_PENDING, false)
				|| getIdentityResetCooldownRemaining(context) > 0L) {
			return false;
		}
		return preferences.edit().putBoolean(KEY_RESET_PENDING, true)
				.remove(KEY_RESET_FAILED).remove(KEY_RESET_SERVER_DELETED).commit();
	}

	public static synchronized boolean isIdentityResetPending(Context context) {
		return getPreferences(context).getBoolean(KEY_RESET_PENDING, false);
	}

	public static synchronized boolean didIdentityResetFail(Context context) {
		return getPreferences(context).getBoolean(KEY_RESET_FAILED, false);
	}

	public static synchronized long getIdentityResetCooldownRemaining(Context context) {
		long lastSuccess = getPreferences(context).getLong(KEY_LAST_RESET_SUCCESS, 0L);
		return ReplyPushContract.getCooldownRemaining(System.currentTimeMillis(), lastSuccess,
				ReplyPushContract.IDENTITY_RESET_COOLDOWN_MILLIS);
	}

	public static synchronized boolean isIdentityResetServerDeleted(Context context) {
		return getPreferences(context).getBoolean(KEY_RESET_SERVER_DELETED, false);
	}

	public static synchronized void markIdentityResetServerDeleted(Context context) {
		getPreferences(context).edit().putBoolean(KEY_RESET_SERVER_DELETED, true).commit();
	}

	public static synchronized void markIdentityResetSucceeded(Context context) {
		getPreferences(context).edit().remove(KEY_RESET_PENDING).remove(KEY_RESET_FAILED)
				.remove(KEY_RESET_SERVER_DELETED)
				.putLong(KEY_LAST_RESET_SUCCESS, System.currentTimeMillis()).commit();
	}

	public static synchronized void markIdentityResetFailed(Context context) {
		getPreferences(context).edit().remove(KEY_RESET_PENDING)
				.remove(KEY_RESET_SERVER_DELETED).putBoolean(KEY_RESET_FAILED, true).commit();
	}

	public static synchronized void clearRegistration(Context context) {
		getPreferences(context).edit().remove(KEY_INSTALLATION_ID).remove(KEY_INSTALLATION_SECRET)
				.remove(KEY_FIREBASE_REGISTRATION_ID).remove(KEY_WATCH_IDS)
				.remove(KEY_REJECTED_WATCH_IDS).commit();
	}

	public static synchronized void clearAll(Context context) {
		getPreferences(context).edit().clear().apply();
	}
}
