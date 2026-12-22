package com.mishiranu.dashchan.util;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.content.security.PrivacyReset;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/** Local-only diagnostics. No network client, uploads, content text, URLs, account IDs or raw dumps. */
public final class CrashReports {
	/** Append new values to preserve the on-disk event codes. */
	public enum Event {
		START('A'), ACTIVITY_RESUMED('B'), ACTIVITY_PAUSED('C'), SCREEN('D'), GALLERY_OPEN('E'), GALLERY_PAGE('F'),
		VIDEO_START('G'), PIP_ENTER('H'), POSTING_OPEN('I'), TEST_CRASH('J'), ATTACHMENT_GALLERY_OPEN('K'),
		PHOTO_EDITOR_OPEN('L'), LOCAL_ARCHIVE_WRITE('M'), VIDEO_READY('N'), VIDEO_ERROR('O'), MEMORY_TRIM('P'), CONFIGURATION_CHANGED('Q');

		// Codes are persisted by Android and are independent of enum order.
		private final char code;
		Event(char code) { this.code = code; }
	}
	/** Append new values to preserve the on-disk event codes. */
	public enum VideoSurfaceEvent {
		DECODER_OPEN, PREPARED_TEXTURE, VIEW_ATTACHED, VIEW_DETACHING, TEXTURE_AVAILABLE,
		TRANSFER_START, TRANSFERRED, TRANSFER_FAILED, OUTPUT_REQUESTED, OUTPUT_APPLIED, FIRST_FRAME_SAMPLE,
		FIRST_FRAME_COMMITTED, TEXTURE_DESTROY_CALLBACK, TEXTURE_DESTROY_RESULT, TEXTURE_RELEASE_QUEUED,
		TEXTURE_RELEASE_BEGIN, TEXTURE_RELEASED, DECODER_CLOSE_BEGIN, DECODER_CLOSED, STALE_FRAME_CALLBACK,
		PREPARED_FRESH_OUTPUT, OUTPUT_BACKEND, SEEK_REQUEST, SEEK_REWIND_BEGIN, SEEK_REWIND_RESULT, SEEK_RESULT,
		BACKEND_FALLBACK, OUTPUT_CONFIGURE_BEGIN
	}
	private record Breadcrumb(Event event, long elapsed, String label, int detail) {}
	private static final long SUMMARY_INTERVAL = 1000;
	private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> new Thread(r, "CrashReports"));
	private static final Handler MAIN = new Handler(Looper.getMainLooper());
	private static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
	private static volatile CrashReports instance;
	private final Application application;
	private final String session = UUID.randomUUID().toString().replace("-", "");
	private final ReentrantLock lock = new ReentrantLock();
	private final ArrayDeque<Breadcrumb> events = new ArrayDeque<>();
	private final Runnable flushSummary = this::writeProcessSummary;
	private final AtomicBoolean crashing = new AtomicBoolean();
	private final Thread.UncaughtExceptionHandler previous;
	private CrashReportStore store;
	private volatile boolean ready;
	private volatile CrashEventJournal eventJournal;
	private long lastSummary = Long.MIN_VALUE;
	private boolean summaryPending;
	private byte[] emergencyMemory = new byte[16 * 1024];
	private CrashReports(Application application, boolean mainProcess) {
		this.application = application;
		previous = Thread.getDefaultUncaughtExceptionHandler();
		Thread.setDefaultUncaughtExceptionHandler(this::uncaught);
		try {
			store = new CrashReportStore(new File(application.getNoBackupFilesDir(), "crash-reports-v1"));
			if (mainProcess) store.cursor(System.currentTimeMillis());
		} catch (IOException | RuntimeException ignored) { store = null; }
		application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
			@Override public void onActivityResumed(Activity activity) { record(Event.ACTIVITY_RESUMED, activity.getClass()); }
			@Override public void onActivityPaused(Activity activity) { record(Event.ACTIVITY_PAUSED, activity.getClass()); }
			@Override public void onActivityCreated(Activity a, Bundle b) {}
			@Override public void onActivityStarted(Activity a) {}
			@Override public void onActivityStopped(Activity a) {}
			@Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
			@Override public void onActivityDestroyed(Activity a) {}
		});
		if (mainProcess) execute(() -> {
			try {
				if (store != null && !PrivacyReset.requiresRecovery(application)) {
					CrashEventJournal journal = new CrashEventJournal(store.crashEventJournal(session));
					synchronized (events) {
						for (Breadcrumb event : events) journal.recordApp(event.elapsed, event.event, event.detail);
						eventJournal = journal;
					}
				}
			} catch (IOException | RuntimeException ignored) { /* General crash reports are still available. */ }
			try { collectPrevious(); pruneShares(application); }
			catch (IOException | RuntimeException ignored) { /* Optional diagnostics must never break startup. */ }
			finally { ready = true; for (Runnable listener : LISTENERS) MAIN.post(listener); }
		}); else ready = true;
	}
	public static synchronized void install(Application application, boolean mainProcess) {
		if (instance != null) return;
		instance = new CrashReports(application, mainProcess);
		record(Event.START);
	}
	public static void execute(Runnable work) {
		IO.execute(() -> { try { work.run(); } catch (RuntimeException ignored) { /* Optional diagnostics only. */ } });
	}
	public static boolean ready() { return instance == null || instance.ready; }
	public static void listen(Runnable listener) { LISTENERS.add(listener); }
	public static void unlisten(Runnable listener) { LISTENERS.remove(listener); }
	private static void changed() { for (Runnable listener : LISTENERS) MAIN.post(listener); }
	public static void recordVideoSurface(VideoSurfaceEvent event, int player, long value, int detail) {
		CrashReports current = instance;
		CrashEventJournal trace = current != null && !current.crashing.get() ? current.eventJournal : null;
		if (trace != null) {
			try { trace.recordVideo(SystemClock.elapsedRealtime(), event, player, value, detail); }
			catch (RuntimeException ignored) { /* Optional context must not interfere with playback. */ }
		}
	}
	public static void record(Event event) { record(event, null); }
	/** Typed events and Class objects only; cannot accept UI text, filenames, URLs or exception messages. */
	public static void record(Event event, Class<?> component) {
		record(event, component, 0);
	}

	public static void recordMemoryTrim(int level) { record(Event.MEMORY_TRIM, null, level); }

	private static void record(Event event, Class<?> component, int detail) {
		CrashReports current = instance;
		if (current == null || current.crashing.get()) return;
		String label = event.name() + (component == null ? "" : ":" + CrashReportPolicy.token(component.getSimpleName(), 64));
		synchronized (current.events) {
			if (current.events.size() == CrashReportPolicy.MAX_EVENTS) current.events.removeFirst();
			long elapsed = SystemClock.elapsedRealtime();
			current.events.addLast(new Breadcrumb(event, elapsed, label, detail));
			CrashEventJournal journal = current.eventJournal;
			if (journal != null) {
				try { journal.recordApp(elapsed, event, detail); }
				catch (RuntimeException ignored) { /* General crash summaries are still available. */ }
			}
		}
		current.writeProcessSummary();
	}
	private void writeProcessSummary() {
		if (crashing.get()) return;
		long now = SystemClock.uptimeMillis();
		synchronized (this) {
			long due = Math.max(now, lastSummary + SUMMARY_INTERVAL);
			// Publish on the main looper so worker hooks never block on a system service call.
			if (Looper.myLooper() != Looper.getMainLooper() || due > now) {
				if (!summaryPending) summaryPending = MAIN.postAtTime(flushSummary, due);
				return;
			}
			if (summaryPending) {
				MAIN.removeCallbacks(flushSummary);
				summaryPending = false;
			}
			lastSummary = now;
		}
		String history, lastEvent;
		synchronized (events) {
			Breadcrumb last = events.peekLast();
			if (last == null) return;
			lastEvent = last.label;
			StringBuilder codes = new StringBuilder(events.size());
			for (Breadcrumb breadcrumb : events) codes.append(breadcrumb.event.code);
			history = codes.toString();
		}
		try {
			ActivityManager manager = application.getSystemService(ActivityManager.class);
			if (manager != null) manager.setProcessStateSummary(CrashReportPolicy.summaryWithHistory(session,
					BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME, lastEvent, Build.VERSION.SDK_INT,
					BuildConfig.FLAVOR + ":" + BuildConfig.BUILD_TYPE, history).getBytes(StandardCharsets.US_ASCII));
		} catch (RuntimeException ignored) { /* System rate limits and unavailable services are non-fatal. */ }
	}
	private static void appendHistory(StringBuilder text, String[] state) {
		text.append("Last sampled event: ").append(state[4]).append('\n');
		if (state.length < 8 || state[7].isEmpty()) return;
		text.append("Sampled events (oldest first): ");
		String separator = "";
		Event[] knownEvents = Event.values();
		for (int i = 0; i < state[7].length(); i++) {
			for (Event event : knownEvents) {
				if (event.code == state[7].charAt(i)) {
					text.append(separator).append(event.name());
					separator = " > ";
					break;
				}
			}
		}
		text.append('\n');
	}
	private String header(String kind, long timestamp, String crashedSession, String version, String code, String sdk, String variant) {
		StringBuilder text = new StringBuilder("Slooop local crash report v2\nKind: ").append(kind)
				.append("\nTimestamp: ").append(timestamp).append("\nSession: ").append(crashedSession)
				.append("\nCrashed build: ").append(version).append(" / ").append(code)
				.append("\nCrashed Android API: ").append(sdk).append("\nCrashed variant: ").append(variant)
				.append("\nReporter build: ").append(CrashReportPolicy.token(BuildConfig.VERSION_NAME, 24))
				.append(" / ").append(BuildConfig.VERSION_CODE).append("\nReporter variant: ")
				.append(CrashReportPolicy.token(BuildConfig.FLAVOR + ":" + BuildConfig.BUILD_TYPE, 64))
				.append("\nReporter feature: crash-reports-v3\nNative player: ")
				.append(CrashReportPolicy.token(BuildConfig.NATIVE_PLAYER_FFMPEG_FLAVOR, 32)).append("\nPackaged native ABI: ")
				.append(CrashReportPolicy.token(String.join(",", BuildConfig.NATIVE_PLAYER_ABIS), 100))
				.append("\nReporter Android: ").append(CrashReportPolicy.token(Build.VERSION.RELEASE, 40))
				.append(" / API ").append(Build.VERSION.SDK_INT).append("\nOS build: ")
				.append(CrashReportPolicy.token(Build.ID, 100)).append("\nSecurity patch: ")
				.append(CrashReportPolicy.token(Build.VERSION.SECURITY_PATCH, 32)).append("\nDevice: ")
				.append(CrashReportPolicy.token(Build.MANUFACTURER, 64)).append(' ')
				.append(CrashReportPolicy.token(Build.MODEL, 80)).append("\nABI: ")
				.append(CrashReportPolicy.token(String.join(",", Build.SUPPORTED_ABIS), 100))
				.append("\nHardware: ").append(CrashReportPolicy.token(Build.HARDWARE, 64))
				.append("\nReporter target SDK: ").append(application.getApplicationInfo().targetSdkVersion).append('\n');
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
			text.append("SoC: ").append(CrashReportPolicy.token(Build.SOC_MANUFACTURER, 64)).append(' ')
					.append(CrashReportPolicy.token(Build.SOC_MODEL, 64)).append('\n');
		}
		return text.toString();
	}
	private void uncaught(Thread thread, Throwable error) {
		emergencyMemory = null;
		boolean held = false;
		try {
			if (crashing.compareAndSet(false, true) && store != null && (held = lock.tryLock(150, TimeUnit.MILLISECONDS))) {
				long now = System.currentTimeMillis();
				StringBuilder text = new StringBuilder(header(error instanceof TestCrash ? "TEST_JAVA" : "JAVA", now,
						session, CrashReportPolicy.token(BuildConfig.VERSION_NAME, 24), Integer.toString(BuildConfig.VERSION_CODE),
						Integer.toString(Build.VERSION.SDK_INT), CrashReportPolicy.token(BuildConfig.FLAVOR + ":" + BuildConfig.BUILD_TYPE, 64)));
				text.append("Main thread: ").append(thread == Looper.getMainLooper().getThread()).append('\n');
				Runtime runtime = Runtime.getRuntime();
				text.append("PID/TID: ").append(Process.myPid()).append('/').append(Process.myTid())
						.append("\nProcess 64-bit: ").append(Process.is64Bit())
						.append("\nJava heap used/total/limit KB: ").append((runtime.totalMemory() - runtime.freeMemory()) / 1024)
						.append('/').append(runtime.totalMemory() / 1024).append('/').append(runtime.maxMemory() / 1024).append('\n');
				synchronized (events) {
					for (Breadcrumb event : events) text.append("Event: ").append(event.elapsed).append(' ').append(event.label).append('\n');
				}
				text.append(CrashReportPolicy.stack(error));
				appendCrashEventJournal(text, session);
				store.write("report-" + Math.max(0, now) + "-" + session.substring(0, 12) + ".txt", text.toString(), now);
			}
		} catch (Throwable ignored) {
			// No dialogs, waiting on logcat, recursive reporting or recovery attempts in a dying process.
		} finally {
			if (held) lock.unlock();
			if (previous != null) previous.uncaughtException(thread, error);
			else { Process.killProcess(Process.myPid()); System.exit(10); }
		}
	}
	private void collectPrevious() throws IOException {
		if (store == null || PrivacyReset.requiresRecovery(application)) return;
		lock.lock();
		try {
			long cutoff = store.cursor(System.currentTimeMillis()), cursor = cutoff;
			ActivityManager manager = application.getSystemService(ActivityManager.class);
			if (manager == null) return;
			List<ApplicationExitInfo> exits = new ArrayList<>(manager.getHistoricalProcessExitReasons(null, 0, 32));
			exits.sort(Comparator.comparingLong(ApplicationExitInfo::getTimestamp));
			for (ApplicationExitInfo exit : exits) {
				long timestamp = exit.getTimestamp();
				if (timestamp <= cutoff) continue;
				if (System.currentTimeMillis() - timestamp <= CrashReportPolicy.MAX_AGE) {
					byte[] summary = exit.getProcessStateSummary();
					String[] state = summary != null ? CrashReportPolicy.parseSummary(new String(summary, StandardCharsets.US_ASCII)) : null;
					String kind = exitKind(exit, state != null);
					if (kind != null && (state == null || exit.getReason() != ApplicationExitInfo.REASON_CRASH
							|| !store.containsSession(state[1]))) {
						StringBuilder text = new StringBuilder(header(kind, timestamp, state != null ? state[1] : "unknown",
								state != null ? state[3] : "unknown", state != null ? state[2] : "unknown",
								state != null ? state[5] : "unknown", state != null ? state[6] : "unknown"));
						text.append("System reason: ").append(exit.getReason()).append("\nStatus/signal: ")
								.append(exit.getStatus()).append("\nPID: ").append(exit.getPid())
								.append("\nProcess importance: ").append(exit.getImportance())
								.append("\nLast sampled PSS/RSS KB: ").append(exit.getPss()).append('/').append(exit.getRss()).append('\n');
						if (state != null) {
							appendHistory(text, state);
							appendCrashEventJournal(text, state[1]);
						}
						appendSystemTrace(text, exit);
						String suffix = String.format(java.util.Locale.US, "%012x", ((long) exit.getPid() << 8) | exit.getReason());
						store.write("report-" + Math.max(0, timestamp) + "-" + suffix + ".txt", text.toString(), System.currentTimeMillis());
					}
				}
				cursor = Math.max(cursor, timestamp);
			}
			store.advanceCursor(cursor);
			long now = System.currentTimeMillis();
			store.prune(now);
			store.pruneCrashEventJournals(session, now);
			com.mishiranu.dashchan.content.DataRetention.diagnosticsChanged();
		} finally { lock.unlock(); }
	}
	private void appendCrashEventJournal(StringBuilder report, String session) {
		try { CrashEventJournal.append(report, store.crashEventJournal(session)); }
		catch (IOException | RuntimeException ignored) { /* Optional context must not prevent a crash report. */ }
	}
	private static String exitKind(ApplicationExitInfo exit, boolean hasSummary) {
		return switch (exit.getReason()) {
			case ApplicationExitInfo.REASON_CRASH_NATIVE -> "NATIVE";
			case ApplicationExitInfo.REASON_ANR -> "ANR";
			case ApplicationExitInfo.REASON_CRASH -> "SYSTEM_JAVA";
			case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE";
			case ApplicationExitInfo.REASON_OTHER ->
					CrashReportPolicy.hasMemoryLimiterMarker(exit.getDescription()) ? "MEMORY_LIMIT" : null;
			case ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE ->
					hasSummary && exit.getImportance() == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
							? "FOREGROUND_RESOURCE_EXIT" : null;
			default -> null;
		};
	}
	private static void appendSystemTrace(StringBuilder text, ApplicationExitInfo exit) {
		try (InputStream input = exit.getTraceInputStream()) {
			if (input == null) { text.append("System trace: unavailable\n"); return; }
			if (exit.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE) {
				text.append(NativeCrashTrace.read(input));
			} else {
				appendAnrTrace(text, input);
			}
		} catch (IOException | RuntimeException ignored) { text.append("System trace: unavailable\n"); }
	}
	private static void appendAnrTrace(StringBuilder text, InputStream input) throws IOException {
		final int maxInput = 256 * 1024;
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		byte[] buffer = new byte[4096];
		int read;
		while (bytes.size() < maxInput && (read = input.read(buffer, 0, Math.min(buffer.length, maxInput - bytes.size()))) > 0) {
			bytes.write(buffer, 0, read);
		}
		text.append("Filtered ANR frames:\n");
		boolean hasFrames = false, outputLimit = false;
		String thread = null;
		for (String line : new String(bytes.toByteArray(), StandardCharsets.UTF_8).split("\n")) {
			if (text.length() >= 40000) { outputLimit = true; break; }
			String header = CrashReportPolicy.anrThread(line);
			if (header != null) {
				thread = header;
				continue;
			}
			String frame = CrashReportPolicy.anrFrame(line);
			if (frame == null) frame = NativeCrashTrace.anrFrame(line);
			if (frame != null) {
				if (thread != null) {
					text.append(thread).append('\n');
					thread = null;
				}
				text.append(frame).append('\n');
				hasFrames = true;
			}
		}
		if (!hasFrames) text.append("No readable frames.\n");
		if (outputLimit || bytes.size() == maxInput) text.append("ANR trace is partial.\n");
	}
	private static CrashReports available() throws IOException {
		CrashReports current = instance;
		if (current == null || current.store == null) throw new IOException("Report storage unavailable");
		return current;
	}
	public static long expireCompletedReports() {
		var mode = com.mishiranu.dashchan.content.DataRetention.get(
				com.mishiranu.dashchan.content.DataRetention.Category.DIAGNOSTICS);
		if (!mode.hasExpiration()) return Long.MAX_VALUE;
		long deadline = Long.MAX_VALUE;
		boolean removed = false;
		try {
			CrashReports current = available();
			current.lock.lock();
			try {
				long now = System.currentTimeMillis();
				for (File file : current.store.list()) {
					if (com.mishiranu.dashchan.content.DataRetention.get(
							com.mishiranu.dashchan.content.DataRetention.Category.DIAGNOSTICS) != mode) break;
					if (mode.isExpired(file.lastModified(), now)) {
						current.store.delete(file.getName());
						removed = true;
					} else deadline = Math.min(deadline, file.lastModified() + mode.lifetimeMillis);
				}
				File[] shares = shareDirectory(current.application).listFiles();
				if (shares != null) for (File file : shares) {
					if (CrashReportPolicy.shareName(file.getName())) {
						if (file.exists() && !file.delete()) deadline = Math.min(deadline, now + 60_000L);
					}
				}
			} finally { current.lock.unlock(); }
		} catch (IOException | RuntimeException e) {
			deadline = Math.min(deadline, System.currentTimeMillis() + 60_000L);
		}
		if (removed) changed();
		return deadline;
	}

	public static ArrayList<File> list() throws IOException {
		CrashReports current = available(); current.lock.lock();
		try {
			current.store.prune(System.currentTimeMillis());
			ArrayList<File> files = current.store.list();
			files.removeIf(file -> !com.mishiranu.dashchan.content.DataRetention.isDiagnosticReadable(file));
			return files;
		} finally { current.lock.unlock(); }
	}
	public static String nextUnseen() throws IOException {
		CrashReports current = available(); current.lock.lock();
		try {
			for (File file : current.store.list()) {
				if (com.mishiranu.dashchan.content.DataRetention.isDiagnosticReadable(file)
						&& !current.store.offered(file.getName())) return file.getName();
			}
			return null;
		}
		finally { current.lock.unlock(); }
	}
	public static boolean markOffered(String id) throws IOException {
		CrashReports current = available(); current.lock.lock();
		try { return com.mishiranu.dashchan.content.DataRetention.isDiagnosticReadable(current.store.resolve(id))
				&& current.store.markOffered(id); } finally { current.lock.unlock(); }
	}
	public static String read(String id) throws IOException {
		CrashReports current = available(); current.lock.lock();
		try {
			if (!com.mishiranu.dashchan.content.DataRetention.isDiagnosticReadable(current.store.resolve(id))) {
				throw new IOException("Report expired or unavailable");
			}
			return current.store.read(id);
		} finally { current.lock.unlock(); }
	}
	public static void delete(String id) throws IOException {
		CrashReports current = available(); current.lock.lock();
		try { current.store.delete(id); clearShares(current.application); } finally {
			current.lock.unlock(); changed(); com.mishiranu.dashchan.content.DataRetention.diagnosticsChanged();
		}
	}
	private static File shareDirectory(Context context) { return new File(context.getCacheDir(), "crash-report-shares"); }
	public static File export(Context context, String id) throws IOException {
		CrashReports current = available();
		current.lock.lock();
		try {
			return com.mishiranu.dashchan.content.DiagnosticShareStore.create(current.store.resolve(id));
		} finally { current.lock.unlock(); }
	}
	public static File resolveShare(Context context, String name) throws IOException {
		if (!CrashReportPolicy.shareName(name)) return null;
		File linked = com.mishiranu.dashchan.content.DiagnosticShareStore.resolve(name, true);
		if (linked != null) return linked;
		// Old exports lack a source identity. The bounded legacy window is available only in default mode.
		if (com.mishiranu.dashchan.content.DataRetention.get(
				com.mishiranu.dashchan.content.DataRetention.Category.DIAGNOSTICS).hasExpiration()) return null;
		File directory = shareDirectory(context).getCanonicalFile(), file = new File(directory, name);
		return file.getCanonicalFile().equals(file.getAbsoluteFile()) && Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)
				&& CrashReportPolicy.freshShare(file.lastModified(), System.currentTimeMillis()) ? file : null;
	}
	private static void pruneShares(Context context) throws IOException {
		File[] files = shareDirectory(context).listFiles(); if (files == null) return;
		java.util.Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed()); int retained = 0;
		for (File file : files) if (CrashReportPolicy.shareName(file.getName())) {
			if (resolveShare(context, file.getName()) == null || ++retained >= CrashReportPolicy.MAX_REPORTS) Files.deleteIfExists(file.toPath());
		}
	}
	private static void clearShares(Context context) throws IOException {
		File[] files = shareDirectory(context).listFiles(); if (files == null) return;
		for (File file : files) if (CrashReportPolicy.shareName(file.getName())) Files.deleteIfExists(file.toPath());
	}
	public static final class TestCrash extends RuntimeException {
		private static final long serialVersionUID = 1L;
		private TestCrash() { super("Intentional local crash-report test"); }
	}
	public static void crashForUserTest() { record(Event.TEST_CRASH); throw new TestCrash(); }
}
