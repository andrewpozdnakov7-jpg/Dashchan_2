package com.mishiranu.dashchan.content.security;

import android.content.Context;
import android.os.SystemClock;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.content.MainApplication;
import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import org.json.JSONObject;

/** The persistent state contains only sealed key material. A remembered UI login
 * cannot re-create a working vault key after process death or screen lock. */
public final class ProfileVault {
	private ProfileVault() {}
	private static volatile boolean enabled, migrating, deferred;
	private static volatile int stage;
	private static volatile String source;
	private static final Object migrationLock = new Object();
	private static final ThreadLocal<VaultKeys.Session> migratingSession = new ThreadLocal<>();
	private static void restore(JSONObject record) {
		stage = record.optInt("stage", 0);
		source = record.optString("archiveSource", "");
		migrating = record.optBoolean("migrating", true);
	}
	private static volatile VaultKeys.Session current;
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
	public static boolean available() { return !enabled || current != null && SystemClock.elapsedRealtime() < deadline; }
	static VaultKeys.Session require() throws IOException {
		VaultKeys.Session value = current;
		VaultKeys.Session owner = migratingSession.get();
		if (owner != null && owner != value) throw new IOException("Migration session changed");
		if (value == null || SystemClock.elapsedRealtime() >= deadline) throw new IOException("Protected data locked");
		value.check();
		return value;
	}
	static synchronized void close() {
		VaultKeys.Session previous = current;
		current = null;
		deferred = false;
		deadline = 0;
		if (previous != null) previous.close();
		VaultStreams.revoke();
	}
	static synchronized void interact() {
		if (current != null && !background && available() && (!migrating || deferred)) {
			deadline = minutes == 0 ? Long.MAX_VALUE : SystemClock.elapsedRealtime() + 60000L * minutes;
		}
	}
	static synchronized void visibility(boolean visible) {
		if (!enabled || background == !visible) return;
		background = !visible;
		if (current == null) return;
		if (!available() || !visible && minutes == 0) { close(); return; }
		if (!visible) deadline = SystemClock.elapsedRealtime() + minutes * 60000L;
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
		close();
		background = false;
		deadline = Long.MAX_VALUE;
		current = value;
		interval(interval);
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
		if (!enabled) return input;
		VaultKeys.Session value = require();
		try {
			byte[] out = VaultKeys.seal(value.records(), input, VaultKeys.bytes("Slooop/v1/" + purpose));
			value.check();
			return out;
		} catch (GeneralSecurityException e) { throw new IOException("Cannot protect record", e); }
	}
	public static byte[] decode(String purpose, byte[] input) throws IOException {
		if (!enabled) return input;
		VaultKeys.Session value = require();
		try {
			byte[] out = VaultKeys.open(value.records(), input, VaultKeys.bytes("Slooop/v1/" + purpose));
			value.check();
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
					|| !record.getBoolean("migrating") || record.optInt("stage", 0) != next - 1)
				throw new IOException("Migration state changed");
			record.put("stage", next);
			if (next == 3) record.put("migrating", false);
			return null;
		});
		synchronized (ProfileVault.class) {
			if (require() != active) throw new IOException("Stale migration");
			stage = next;
			migrating = next != 3;
		}
	}
	static void migrate(Context context, VaultKeys.Session active, VaultImport.Report report) throws IOException {
		synchronized (migrationLock) {
			synchronized (ProfileVault.class) {
				if (!migrating || deferred || background || require() != active) throw new IOException("No active migration");
				deadline = Long.MAX_VALUE;
			}
			migratingSession.set(active);
			try { runSteps(context, active, report); }
			finally { migratingSession.remove(); }
		}
	}
	private static void runSteps(Context context, VaultKeys.Session active, VaultImport.Report report) throws IOException {
		if (stage == 0) {
			com.mishiranu.dashchan.content.database.PagesDatabase.getInstance().protectCache();
			checkpoint(context, active, 1);
		}
		if (stage == 1) {
			com.mishiranu.dashchan.content.CacheManager.getInstance().protectCache();
			checkpoint(context, active, 2);
		}
		if (stage != 2 || require() != active) throw new IOException("Unknown migration stage");
		VaultImport.run(context, source, report, active);
		checkpoint(context, active, 3);
		interact();
	}
}
