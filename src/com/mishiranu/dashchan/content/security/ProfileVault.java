package com.mishiranu.dashchan.content.security;

import android.content.Context;
import android.os.SystemClock;
import android.util.Base64;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.content.MainApplication;
import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import javax.crypto.Mac;
import org.json.JSONObject;

/** The persistent state contains only sealed key material. A remembered UI login
 * cannot re-create a working vault key after process death or screen lock. */
public final class ProfileVault {
	private ProfileVault() {}
	private static volatile boolean enabled, migrating, deferred;
	static final int HISTORY_MIGRATION_STAGE = 5;
	private static final int COMPLETE_STAGE = 6;
	private static volatile int stage;
	private static volatile String source;
	private static final Object migrationLock = new Object();
	private static final ThreadLocal<VaultKeys.Session> migratingSession = new ThreadLocal<>();
	private static final ThreadLocal<VaultKeys.Session> exitSession = new ThreadLocal<>();
	private record ExitRecovery(VaultKeys.Session lease, BooleanSupplier permitted) {}
	private static final ThreadLocal<ExitRecovery> recoveringExit = new ThreadLocal<>();
	private static volatile VaultKeys.Session exitOwner;
	private static volatile boolean exitReady;
	private static void restore(JSONObject record) {
		stage = record.optInt("stage", 0);
		source = record.optString("archiveSource", "");
		migrating = record.optBoolean("migrating", true) || stage < COMPLETE_STAGE;
	}
	private static volatile VaultKeys.Session current;
	private static volatile long currentEpoch = -1;
	private static volatile int minutes;
	private static volatile long deadline = Long.MAX_VALUE;
	private static volatile boolean background;
	private static final String FIELD = VaultKeys.FIELD;

	public static void boot(Context context) {
		if (!BuildConfig.ENABLE_APP_SECURITY_SETTINGS) return;
		try {
			SecurityStore.update(context, s -> {
				enabled = s.has(FIELD);
				if (enabled) restore(s.getJSONObject(FIELD));
				return null;
			});
		} catch (IOException e) { enabled = migrating = true; }
	}
	static boolean uiKeyMissing() {
		return enabled && MainApplication.getInstance() != null && MainApplication.getInstance().isMainProcess()
				&& (!available() || migrating && !deferred);
	}
	static JSONObject rewrap(Context context, char[] pin) throws Exception {
		VaultKeys.Session lease = require();
		byte[] salt = PinCredential.salt();
		byte[] derived = PinCredential.derive(pin, salt);
		try {
			return new JSONObject().put("id", lease.id).put("salt", SecurityStore.encode(salt))
					.put("pin", lease.newSlot(context, "pin", derived));
		} finally { Arrays.fill(derived, (byte) 0); }
	}
	public static boolean enabled() { return enabled; }
	public static boolean migrating() { return migrating; }
	static boolean reauthenticatesImmediately() { return enabled && minutes == 0; }
	public static boolean available() { return !enabled || current != null && SystemClock.elapsedRealtime() < deadline; }
	static VaultKeys.Session require() throws IOException {
		ExitRecovery recovery = recoveringExit.get();
		if (recovery != null) {
			if (!recovery.permitted().getAsBoolean() || Thread.currentThread().isInterrupted()) {
				throw new InterruptedIOException("Vault transfer authorization ended");
			}
			recovery.lease().check();
			return recovery.lease();
		}
		VaultKeys.Session value = current;
		long epoch = currentEpoch;
		VaultKeys.Session transfer = exitOwner;
		if (transfer != null && exitSession.get() != transfer) throw new IOException("Vault transfer in progress");
		VaultKeys.Session owner = migratingSession.get();
		if (owner != null && owner != value) throw new IOException("Migration session changed");
		if (value == null || SystemClock.elapsedRealtime() >= deadline) throw new IOException("Protected data locked");
		if (epoch < 0 || SecuritySessionProvider.vaultEpoch(MainApplication.getInstance()) != epoch || current != value)
			throw new IOException("Protected data authorization ended");
		value.check();
		return value;
	}
	static synchronized void close() {
		VaultKeys.Session previous = current;
		current = null;
		currentEpoch = -1;
		deferred = false;
		deadline = 0;
		if (previous != null) previous.close();
		VaultStreams.revoke();
		VaultCacheFiles.revoke();
	}
	static void reconcileAuthorization(Context context) {
		VaultKeys.Session value = current;
		long epoch = currentEpoch;
		if (value != null && SecuritySessionProvider.vaultEpoch(context) != epoch) {
			synchronized (ProfileVault.class) { if (current == value && currentEpoch == epoch) close(); }
		}
	}
	static synchronized void interact() {
		if (current != null && !background && exitOwner == null && available() && (!migrating || deferred)) {
			deadline = minutes == 0 ? Long.MAX_VALUE : SystemClock.elapsedRealtime() + 60000L * minutes;
		}
	}
	static synchronized void visibility(boolean visible) {
		if (!enabled || background == !visible) return;
		background = !visible;
		if (current != null && (!available() || !visible && minutes == 0)) close();
	}
	static synchronized long backgroundDeadline() {
		return background && current != null ? deadline : 0L;
	}
	public static void videoProgress() { if (enabled && !background) interact(); }
	static long remaining() {
		long until = deadline;
		return current == null || until == Long.MAX_VALUE ? Long.MAX_VALUE : until - SystemClock.elapsedRealtime();
	}
	static synchronized void interval(int value) {
		minutes = ReauthenticationPolicy.normalize(value);
		interact();
	}
	static final class Prepared implements AutoCloseable {
		private VaultKeys.Session session;
		private final JSONObject record;
		private final String primary;
		private final int minutes;
		private final long profile;
		private final boolean installing;
		private final Context application;
		private boolean attempted;
		Prepared(Context context, char[] pin, boolean installing) throws Exception {
			if (installing && !BuildConfig.ENABLE_EXPERIMENTAL_SECURITY_SETTINGS) {
				throw new IOException("Vault setup is unavailable in this distribution");
			}
			this.installing = installing;
			application = context.getApplicationContext();
			JSONObject state = SecurityStore.update(context, s -> new JSONObject(s.toString()));
			if (state.optBoolean("reset_pending") || !state.has("primary")
					|| state.has(FIELD) == installing) throw new IOException("Invalid vault state");
			primary = state.optString("primary");
			minutes = state.optInt(ReauthenticationPolicy.KEY, 0);
			profile = state.optLong("profile_generation");
			String origin = installing ? VaultImport.identity(context) : null;
			record = installing ? VaultKeys.create(context, pin) : state.getJSONObject(FIELD);
			try {
				if (installing) record.put("archiveSource", origin).put("stage", 0);
				session = VaultKeys.fromPin(context, record, pin);
			}
			catch (Exception failure) { close(); throw failure; }
		}
		String id() { return session.id; }
		void bindBiometric(Context context, BiometricAttempt proof) throws Exception {
			if (!installing) throw new IOException("Unexpected credential change");
			byte[] secret = proof.vaultSecret(session.id);
			try { record.put("bio", session.newSlot(context, "bio", secret)); }
			finally { Arrays.fill(secret, (byte) 0); }
		}
		void publish(Context context, BooleanSupplier valid) throws IOException {
			attempted = true; // An ambiguous disk commit must never cause deletion of a live alias.
			SecurityStore.authorizedUpdate(context, valid, state -> {
				if (state.optBoolean("reset_pending") || state.optLong("profile_generation") != profile
						|| !primary.equals(state.optString("primary")) || state.has(FIELD) == installing)
					throw new IOException("Profile changed");
				if (installing) {
					if (SecurityStore.authenticationMode(state).biometric != record.has("bio"))
						throw new IOException("Biometric proof required");
					state.put(FIELD, record);
				} else if (!session.id.equals(state.getJSONObject(FIELD).getString("id"))) throw new IOException("Profile changed");
				return null;
			});
			enabled = true;
			restore(record);
			install(session, minutes, valid);
			session = null;
		}
		@Override public void close() {
			if (session != null) session.close();
			if (installing && !attempted) {
				attempted = true;
				try { VaultKeys.destroy(application, record); } catch (Exception ignored) {}
			}
		}
	}
	static synchronized void install(VaultKeys.Session value, int interval, BooleanSupplier valid) throws IOException {
		if (!valid.getAsBoolean()) throw new IOException("Authorization expired");
		long epoch = SecuritySessionProvider.vaultEpoch(MainApplication.getInstance());
		if (epoch < 0 || !valid.getAsBoolean()) throw new IOException("Authorization expired");
		close();
		background = false;
		deadline = Long.MAX_VALUE;
		currentEpoch = epoch;
		current = value;
		interval(interval);
		VaultCacheFiles.onUnlock();
	}
	static void biometric(Context context, BiometricAttempt attempt, BooleanSupplier valid) throws Exception {
		if (!enabled) return;
		JSONObject state = SecurityStore.authorizedUpdate(context, valid, s -> new JSONObject(s.toString()));
		JSONObject record = state.getJSONObject(FIELD);
		byte[] secret = attempt.vaultSecret(record.getString("id"));
		VaultKeys.Session candidate = null;
		try {
			candidate = VaultKeys.fromSlot(context, record, "bio", secret);
			restore(record);
			install(candidate, state.optInt(ReauthenticationPolicy.KEY, 0), valid);
			candidate = null;
		} finally {
			Arrays.fill(secret, (byte) 0);
			if (candidate != null) candidate.close();
		}
	}
	static void stageExit(Context context, boolean includeMediaCache, BooleanSupplier valid, VaultProgress progress)
			throws IOException {
		synchronized (migrationLock) {
			VaultKeys.Session lease;
			long previousDeadline;
			synchronized (ProfileVault.class) {
				if (!enabled || migrating || background || !valid.getAsBoolean()) {
					throw new IOException("Protected transfer unavailable");
				}
				lease = require();
				previousDeadline = deadline;
				exitSession.set(lease);
				exitOwner = lease;
				deadline = Long.MAX_VALUE;
			}
			try {
				VaultExit.stage(context, lease, includeMediaCache, () -> valid.getAsBoolean() && current == lease, progress);
				exitReady = true;
				close();
			} finally {
				synchronized (ProfileVault.class) {
					if (current == lease) deadline = previousDeadline;
					exitOwner = null;
				}
				exitSession.remove();
				AppSecurity.watchIdle();
			}
		}
	}

	static void finishExit(Context context, char[] credential, BooleanSupplier permitted, VaultProgress progress)
			throws Exception {
		JSONObject record = SecurityStore.update(context, state -> {
			JSONObject value = state.getJSONObject(FIELD);
			if (!value.getString("id").equals(state.optString(VaultExit.PENDING))) {
				throw new IOException("Unexpected transfer profile");
			}
			return value;
		});
		try (VaultKeys.Session lease = VaultKeys.fromPin(context, record, credential)) {
			recoveringExit.set(new ExitRecovery(lease, permitted));
			try { VaultExit.finish(context, progress); }
			finally { recoveringExit.remove(); }
		}
	}

	public static boolean transferring() { return exitOwner != null || exitReady; }

	public static boolean discardAbandonedTransfer(Context context) {
		try { VaultExit.discardAbandoned(context); return true; }
		catch (IOException e) { return false; }
	}

	static void reset(Context context) throws IOException {
		close();
		// If power fails after alias deletion, the same pending transaction may be retried.
		SecurityStore.update(context, state -> {
			if (!state.optBoolean("reset_pending")) throw new IOException("No reset authorized");
			if (state.has(FIELD)) {
				VaultKeys.destroy(context, state.getJSONObject(FIELD));
				state.remove(FIELD);
			}
			return null;
		});
		enabled = migrating = false;
	}
	public static File directory() { return new File(MainApplication.getInstance().getCacheDir(), "vault-v1"); }
	public static byte[] encode(String purpose, byte[] input) throws IOException {
		return enabled ? encodeProtected(purpose, input) : input;
	}
	public static byte[] encodeProtected(String purpose, byte[] input) throws IOException {
		VaultKeys.Session value = require();
		try {
			byte[] out = VaultKeys.seal(value.records(), input, VaultKeys.bytes("Slooop/v1/" + purpose));
			if (require() != value) throw new IOException("Vault authorization ended");
			return out;
		} catch (GeneralSecurityException e) { throw new IOException("Cannot protect record", e); }
	}
	public static byte[] decode(String purpose, byte[] input) throws IOException {
		return enabled ? decodeProtected(purpose, input) : input;
	}
	public static byte[] decodeProtected(String purpose, byte[] input) throws IOException {
		VaultKeys.Session value = require();
		try {
			byte[] out = VaultKeys.open(value.records(), input, VaultKeys.bytes("Slooop/v1/" + purpose));
			if (require() != value) throw new IOException("Vault authorization ended");
			return out;
		} catch (GeneralSecurityException e) { throw new IOException("Invalid protected record", e); }
	}
	static int stage() { return stage; }
	public static String migrationId() throws IOException {
		VaultKeys.Session value = require();
		if (!migrating || deferred || migratingSession.get() != value) throw new IOException("No migration session");
		return value.id;
	}
	public static boolean mediaBlocked() { return migrating && (!deferred || stage < 2); }
	public static boolean pagesBlocked() { return migrating && (!deferred || stage < 1); }
	public static final class PageUnavailableException extends android.os.OperationCanceledException {
		public PageUnavailableException(IOException cause) {
			super("Protected page unavailable");
			initCause(cause);
		}
	}

	/** Access is confined to this purpose and this unlocked session. Bulk callers check
	 * authorization between batches and again before publishing a result. */
	public static final class HistoryAccess {
		private static final String PURPOSE = "Slooop/v1/history/";
		private final VaultKeys.Session session;

		private HistoryAccess(VaultKeys.Session session) { this.session = session; }

		public void check() throws IOException {
			if (require() != session || stage < COMPLETE_STAGE && migratingSession.get() != session
					&& recoveringExit.get() == null) {
				throw new IOException("Protected history unavailable");
			}
		}

		public String token(String identity) throws IOException {
			try {
				Mac mac = Mac.getInstance("HmacSHA256");
				mac.init(session.names());
				return Base64.encodeToString(mac.doFinal(VaultKeys.bytes(PURPOSE + identity)),
						Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
			} catch (GeneralSecurityException e) {
				throw new IOException("Cannot identify history record", e);
			}
		}

		public byte[] seal(String token, byte[] input) throws IOException {
			try {
				return VaultKeys.seal(session.records(), input, VaultKeys.bytes(PURPOSE + token));
			} catch (GeneralSecurityException e) {
				throw new IOException("Cannot protect history record", e);
			}
		}

		public byte[] open(String token, byte[] input) throws IOException {
			try {
				return VaultKeys.open(session.records(), input, VaultKeys.bytes(PURPOSE + token));
			} catch (GeneralSecurityException e) {
				throw new IOException("Invalid history record", e);
			}
		}
	}

	public static HistoryAccess historyAccess() throws IOException {
		HistoryAccess access = new HistoryAccess(require());
		access.check();
		return access;
	}

	/** A legacy restore must reopen the history migration even if a lock/unlock
	 * ran the scheduled migration before the staged database was actually applied. */
	public static void prepareHistoryRestore(Context context, boolean applying) throws IOException {
		if (!enabled) return;
		int historyStage = SecurityStore.update(context, state -> {
			JSONObject record = state.getJSONObject(FIELD);
			if (state.optBoolean("reset_pending")) throw new IOException("Profile reset pending");
			if (record.optInt("stage", 0) >= COMPLETE_STAGE) {
				record.put("stage", HISTORY_MIGRATION_STAGE);
				record.put("migrating", true);
			}
			return record.optInt("stage", 0);
		});
		if (applying) synchronized (ProfileVault.class) {
			stage = historyStage;
			migrating = true;
		}
	}

	public static boolean canReadPages() {
		if (!enabled) return true;
		if (pagesBlocked()) return false;
		try { require(); return true; } catch (IOException e) { return false; }
	}
	static synchronized void defer(VaultKeys.Session active) throws IOException {
		if (require() != active || !migrating || background) throw new IOException("No migration to defer");
		deferred = true;
		interact();
	}
	private static void checkpoint(Context context, VaultKeys.Session active, int next) throws IOException {
		if (require() != active || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
		SecurityStore.update(context, state -> {
			active.check();
			JSONObject record = state.getJSONObject(FIELD);
			if (state.optBoolean("reset_pending") || !active.id.equals(record.getString("id"))
					|| (!record.getBoolean("migrating") && next < 4) || record.optInt("stage", 0) != next - 1)
				throw new IOException("Migration state changed");
			record.put("stage", next);
			record.put("migrating", next != COMPLETE_STAGE);
			return null;
		});
		synchronized (ProfileVault.class) {
			if (require() != active) throw new IOException("Stale migration");
			stage = next;
			migrating = next != COMPLETE_STAGE;
		}
	}
	static void migrate(Context context, VaultKeys.Session active, VaultImport.Report report, byte[] confirmedProposal,
			VaultDiagnostics trace) throws IOException {
		synchronized (migrationLock) {
			synchronized (ProfileVault.class) {
				if (!migrating || deferred || background || require() != active) throw new IOException("No active migration");
				deadline = Long.MAX_VALUE;
			}
			migratingSession.set(active);
			try {
				trace.finish("ok", "next_stage=" + (stage + 1));
				runSteps(context, active, report, confirmedProposal, trace);
			} finally { migratingSession.remove(); }
		}
	}
	private static void runSteps(Context context, VaultKeys.Session active, VaultImport.Report report, byte[] confirmedProposal,
			VaultDiagnostics trace) throws IOException {
		if (stage == 0) {
			report.progress.begin(VaultProgress.Phase.protecting(stage));
			trace.start("1_threads");
			com.mishiranu.dashchan.content.database.PagesDatabase.getInstance()
					.protectCache(new VaultDiagnostics(context, "thread_database"));
			checkpoint(context, active, 1);
			trace.finish("ok", "");
		}
		if (stage == 1) {
			trace.start("2_media_cache");
			report.progress.begin(VaultProgress.Phase.protecting(stage));
			com.mishiranu.dashchan.content.CacheManager.getInstance()
					.protectCache(report.progress::read, report.progress::file);
			checkpoint(context, active, 2);
			trace.finish("ok", "");
		}
		if (stage == 2) {
			report.progress.begin(VaultProgress.Phase.protecting(stage));
			trace.start("3_local_archives");
			boolean imported = VaultImport.run(context, source, report, active, confirmedProposal);
			String counts = "copied=" + report.copied + " verified=" + report.verified + " skipped=" + report.skipped;
			if (!imported) {
				trace.finish("waiting_for_confirmation", counts);
				return;
			}
			checkpoint(context, active, 3);
			trace.finish("ok", counts);
		}
		if (stage == 3) {
			trace.start("4_work_files");
			report.progress.begin(VaultProgress.Phase.protecting(stage));
			com.mishiranu.dashchan.content.CacheManager.getInstance()
					.protectCache(report.progress::read, report.progress::file);
			com.mishiranu.dashchan.content.CacheManager.getInstance().protectLegacyWorkFiles();
			com.mishiranu.dashchan.content.translation.TranslationController.clearDiskForVault();
			com.mishiranu.dashchan.content.storage.MyPostsStorage.getInstance().protectSavedComments();
			checkpoint(context, active, 4);
			trace.finish("ok", "");
		}
		if (stage == 4) {
			report.progress.begin(VaultProgress.Phase.protecting(stage));
			trace.start("5_saved_tabs");
			com.mishiranu.dashchan.content.CacheManager.getInstance().removeLegacyTransferFiles();
			com.mishiranu.dashchan.ui.PageSessionStore.protectSavedState(context);
			checkpoint(context, active, HISTORY_MIGRATION_STAGE);
			trace.finish("ok", "");
		}
		trace.start("6_history");
		if (stage != HISTORY_MIGRATION_STAGE || require() != active) throw new IOException("Unknown migration stage");
		report.progress.begin(VaultProgress.Phase.RESTORED);
		VaultArchive.protectRestoredArchives(context, active, report.progress);
		report.progress.begin(VaultProgress.Phase.HISTORY);
		com.mishiranu.dashchan.content.database.CommonDatabase.getInstance().getHistory()
				.protectHistory(report.progress::entries);
		checkpoint(context, active, COMPLETE_STAGE);
		interact();
		trace.finish("ok", "migration_complete=true");
	}
}
