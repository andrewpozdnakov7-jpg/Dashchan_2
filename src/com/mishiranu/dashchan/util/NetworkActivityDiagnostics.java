package com.mishiranu.dashchan.util;

import android.app.Activity;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.TrafficStats;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.content.NetworkObserver;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Separate event-driven report. No wake lock, periodic work, or modification of app diagnostics. */
public final class NetworkActivityDiagnostics {
    private static final long MAX_BYTES = 64L * 1024 * 1024;
    private static final long LOG_LIMIT = MAX_BYTES - 2048L;
    private static final int MAX_PENDING = 4096;
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(r -> new Thread(r, "NetworkActivityLog"));
    private static final ArrayList<Event> pending = new ArrayList<>();
    private static boolean drainScheduled;
    private static long dropped;
    private static volatile long mainCapture;
    private static volatile long fullCapture;
    private static volatile boolean busy;
    private static volatile int visibleActivities;
    private static Application app;
    private static boolean mainProcess;
    private static String process;
    private static PowerManager power;
    private static File directory, marker;
    private static boolean observing;

    private NetworkActivityDiagnostics() {}

    private static final class Event {
        final long capture;
        final String line;
        Event(long capture, String line) { this.capture = capture; this.line = line; }
    }

    public static void install(Application application, boolean main, File sharedCache) {
        app = application;
        mainProcess = main;
        String name = Application.getProcessName();
        int colon = name != null ? name.indexOf(':') : -1;
        process = colon >= 0 ? name.substring(colon + 1) : "main";
        directory = new File(sharedCache, "network-activity");
        marker = new File(directory, "active.session");
        power = application.getSystemService(PowerManager.class);
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityStarted(Activity activity) {
                if (visibleActivities++ == 0) contextEvent("app_foreground");
            }
            @Override public void onActivityStopped(Activity activity) {
                visibleActivities = Math.max(0, visibleActivities - 1);
                if (visibleActivities == 0) contextEvent("app_background");
            }
            @Override public void onActivityCreated(Activity a, Bundle b) {}
            @Override public void onActivityResumed(Activity a) {}
            @Override public void onActivityPaused(Activity a) {}
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
            @Override public void onActivityDestroyed(Activity a) {}
        });
        if (main) {
            mainCapture = readCapture();
            if (mainCapture != 0L) {
                contextEvent("process_resumed_capture");
                ConcurrentUtils.HANDLER.post(NetworkActivityDiagnostics::startObserving);
            }
        } else if (captureId() != 0L) {
            contextEvent("process_started");
        }
    }

    private static File sessionFile(long token) {
        return new File(directory, "capture-" + token + ".txt");
    }

    private static long readCapture() {
        if (marker == null || !marker.isFile()) return 0L;
        try {
            long token = Long.parseLong(new String(Files.readAllBytes(marker.toPath()), StandardCharsets.UTF_8)
                    .trim().split(" ")[0]);
            return token > 0L && sessionFile(token).isFile() ? token : 0L;
        } catch (IOException | RuntimeException e) { return 0L; }
    }

    public static long captureId() { return mainProcess ? mainCapture : readCapture(); }
    public static boolean isRecording() { return captureId() != 0L; }
    public static boolean isBusy() { return busy; }
    public static boolean active() { return captureId() != 0L; }

    private static long[] counters() {
        int uid = Process.myUid();
        long[] result = {-1L, -1L, -1L, -1L};
        try { result[0] = TrafficStats.getUidRxBytes(uid); } catch (RuntimeException ignored) {}
        try { result[1] = TrafficStats.getUidTxBytes(uid); } catch (RuntimeException ignored) {}
        try { result[2] = TrafficStats.getUidRxPackets(uid); } catch (RuntimeException ignored) {}
        try { result[3] = TrafficStats.getUidTxPackets(uid); } catch (RuntimeException ignored) {}
        return result;
    }

    private static boolean httpObserved(File file) {
        try (java.io.BufferedReader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.contains("event=http_response status=") || line.contains("event=tls_handshake_finished")
                        || line.contains("event=websocket_connected")) return true;
            }
        } catch (IOException ignored) {}
        return false;
    }

    private static int bootCount() {
        try {
            return android.provider.Settings.Global.getInt(app.getContentResolver(),
                    android.provider.Settings.Global.BOOT_COUNT, -1);
        } catch (RuntimeException e) { return -1; }
    }

    private static String battery() {
        try {
            Intent intent = app.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (intent != null) {
                return " battery_level=" + intent.getIntExtra("level", -1)
                        + " battery_scale=" + intent.getIntExtra("scale", -1)
                        + " plugged=" + intent.getIntExtra("plugged", -1);
            }
        } catch (RuntimeException ignored) {}
        return " battery_state=unavailable";
    }

    private static String traffic(long[] values) {
        return " uid_rx_bytes=" + values[0] + " uid_tx_bytes=" + values[1]
                + " uid_rx_packets=" + values[2] + " uid_tx_packets=" + values[3];
    }

    private static String state() {
        String visible = " process_foreground=" + (visibleActivities > 0);
        try {
            return visible + " interactive=" + (power != null && power.isInteractive())
                    + " idle=" + (power != null && power.isDeviceIdleMode())
                    + " power_save=" + (power != null && power.isPowerSaveMode());
        } catch (RuntimeException e) { return visible + " power_state=unavailable"; }
    }

    private static String line(String details, boolean snapshot) {
        return "utc_ms=" + System.currentTimeMillis() + " elapsed_realtime_ms=" + SystemClock.elapsedRealtime()
                + " process=" + process + state() + " " + details
                + (snapshot ? traffic(counters()) : "") + "\n";
    }

    public static void event(String details, boolean snapshot) {
        long token = captureId();
        if (token != 0L) event(token, details, snapshot);
    }

    public static void event(long token, String details, boolean snapshot) {
        if (token == 0L || token == fullCapture || app == null || mainProcess && token != mainCapture) return;
        synchronized (pending) {
            if (pending.size() >= MAX_PENDING) { dropped++; return; }
            try { pending.add(new Event(token, line(details, snapshot))); }
            catch (RuntimeException e) { dropped++; return; }
            if (!drainScheduled) {
                drainScheduled = true;
                WRITER.execute(NetworkActivityDiagnostics::drain);
            }
        }
    }

    public static void webResource(String source, android.webkit.WebResourceRequest request) {
        long token = captureId();
        if (token == 0L) return;
        String scheme = request.getUrl().getScheme();
        if ("http".equals(scheme) || "https".equals(scheme)) {
            event(token, "event=webview_resource_requested source=" + source + " main_frame=" + request.isForMainFrame()
                    + " method=" + request.getMethod(), false);
        }
    }

    private static void contextEvent(String event) {
        if (active()) event("event=" + event, true);
    }

    private static final Runnable connectionChanged = () -> {
        if (!active()) return;
        NetworkObserver observer = NetworkObserver.getInstance();
        NetworkObserver.Snapshot s = observer.getSnapshot();
        event("event=connection_changed available=" + s.available + " wifi=" + s.wifi
                + " cellular=" + s.cellular + " vpn=" + s.vpn + " validated=" + s.validated
                + " metered=" + s.metered + observer.describeDiagnosticState(), true);
    };
    private static final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (active()) {
                String exempt = "unknown";
                try {
                    if (power != null) exempt = Boolean.toString(power.isIgnoringBatteryOptimizations(app.getPackageName()));
                } catch (RuntimeException ignored) {}
                event("event=power_state_changed action=" + intent.getAction()
                        + " battery_optimization_exempt=" + exempt, true);
            }
        }
    };

    private static void startObserving() {
        if (!mainProcess || !isRecording() || observing) return;
        observing = true;
        NetworkObserver.getInstance().addListener(connectionChanged);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED);
        filter.addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
        try {
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(screen, filter, Context.RECEIVER_NOT_EXPORTED);
            else app.registerReceiver(screen, filter);
        } catch (RuntimeException e) { event("event=power_observer_unavailable", true); }
        connectionChanged.run();
    }

    private static void stopObserving() {
        if (!observing) return;
        observing = false;
        NetworkObserver.getInstance().removeListener(connectionChanged);
        try { app.unregisterReceiver(screen); } catch (IllegalArgumentException ignored) {}
    }

    private static void drain() {
        List<Event> batch;
        long lost;
        synchronized (pending) {
            batch = new ArrayList<>(pending);
            pending.clear();
            lost = dropped;
            dropped = 0;
            drainScheduled = false;
        }
        if (batch.isEmpty()) return;
        if (directory == null || !directory.isDirectory()) return;
        try (RandomAccessFile lock = new RandomAccessFile(new File(directory, "writer.lock"), "rw");
                FileLock ignored = lock.getChannel().lock()) {
            long token = readCapture();
            if (token == 0L) return;
            File target = sessionFile(token);
            if (target.length() >= LOG_LIMIT) { fullCapture = token; return; }
            try (FileOutputStream output = new FileOutputStream(target, true)) {
                long remaining = LOG_LIMIT - target.length();
                if (lost > 0L) remaining = writeBounded(output, line("event=queue_dropped count=" + lost, false), remaining);
                if (remaining <= 0L) fullCapture = token;
                for (Event event : batch) {
                    if (remaining <= 0L) break;
                    if (event.capture == token) remaining = writeBounded(output, event.line, remaining);
                    if (remaining <= 0L) { fullCapture = token; break; }
                }
            }
        } catch (IOException | RuntimeException ignored) {}
    }

    private static long writeBounded(FileOutputStream output, String line, long remaining) throws IOException {
        byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
        // Crossing the threshold once is intentional; reserve space for the final summary.
        output.write(bytes);
        if (bytes.length >= remaining) {
            output.write("event=report_size_limit_reached\n".getBytes(StandardCharsets.UTF_8));
            return 0L;
        }
        return remaining - bytes.length;
    }

    public static void start(Consumer<Boolean> callback) {
        if (app == null || !mainProcess || busy || mainCapture != 0L) { callback.accept(false); return; }
        busy = true;
        WRITER.execute(() -> {
            boolean success = false;
            try {
                if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cannot create report directory");
                try (RandomAccessFile lock = new RandomAccessFile(new File(directory, "writer.lock"), "rw");
                        FileLock ignored = lock.getChannel().lock()) {
                    long token = System.currentTimeMillis();
                    File file = sessionFile(token);
                    while (!file.createNewFile()) file = sessionFile(++token);
                    long[] baseline = counters();
                    int originalBoot = bootCount();
                    String header = "Slooop network activity\nschema=1\napp=" + BuildConfig.VERSION_NAME
                            + " code=" + BuildConfig.VERSION_CODE + "\n"
                            + "traffic_scope=application_uid_all_interfaces counters_since_boot=true source=TrafficStats.getUid\n"
                            + "payload_bytes_separate_from_uid_counters=true\n"
                            + "transport_rx_bytes=observed_HTTP_body_bytes_before_content_decoding_not_wire_packets\n"
                            + "capture_source=event_driven no_periodic_sampling=true\n"
                            + "foreground_scope=process webview_resources_are_observed_requests_not_wire_bytes\n"
                            + "may_omit_isolated_process_and_google_services_traffic=true\n"
                            + line("event=capture_start" + traffic(baseline) + " process_uid=" + Process.myUid()
                                    + " boot_count=" + originalBoot + battery(), false);
                    try (FileOutputStream output = new FileOutputStream(file)) {
                        output.write(header.getBytes(StandardCharsets.UTF_8));
                    }
                    File temp = new File(directory, "active.tmp");
                    String session = token + " " + SystemClock.elapsedRealtime() + " " + baseline[0] + " " + baseline[1]
                            + " " + baseline[2] + " " + baseline[3] + " " + originalBoot + " " + Process.myUid();
                    Files.write(temp.toPath(), session.getBytes(StandardCharsets.UTF_8));
                    Files.move(temp.toPath(), marker.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    mainCapture = token;
                    success = true;
                }
            } catch (IOException | RuntimeException ignored) {}
            boolean result = success;
            ConcurrentUtils.HANDLER.post(() -> {
                busy = false;
                if (result) startObserving();
                callback.accept(result);
            });
        });
    }

    public static void stopAndSave(Consumer<File> callback) {
        if (busy || mainCapture == 0L) { callback.accept(null); return; }
        busy = true;
        long token = mainCapture;
        mainCapture = 0L;
        NetworkActivityCheck.clear();
        stopObserving();
        WRITER.execute(() -> {
            drain();
            File result = null;
            try (RandomAccessFile lock = new RandomAccessFile(new File(directory, "writer.lock"), "rw");
                    FileLock ignored = lock.getChannel().lock()) {
                String[] parts = new String(Files.readAllBytes(marker.toPath()), StandardCharsets.UTF_8).trim().split(" ");
                if (Long.parseLong(parts[0]) != token) throw new IOException("Capture replaced");
                File source = sessionFile(token);
                boolean http = httpObserved(source);
                long[] end = counters();
                int originalBoot = parts.length > 6 ? Integer.parseInt(parts[6]) : -1;
                int currentBoot = bootCount();
                boolean bootKnown = originalBoot >= 0 && currentBoot >= 0;
                boolean sameBoot = !bootKnown || originalBoot == currentBoot;
                int originalUid = parts.length > 7 ? Integer.parseInt(parts[7]) : Process.myUid();
                boolean sameUid = originalUid == Process.myUid();
                long duration = sameBoot ? SystemClock.elapsedRealtime() - Long.parseLong(parts[1]) : -1L;
                StringBuilder summary = new StringBuilder("event=capture_stop duration_ms=").append(Math.max(-1L, duration));
                String[] keys = {"rx_bytes", "tx_bytes", "rx_packets", "tx_packets"};
                for (int i = 0; i < keys.length; i++) {
                    long start = Long.parseLong(parts[i + 2]);
                    NetworkTrafficDelta.Value delta = NetworkTrafficDelta.calculate(start, end[i],
                            sameBoot && duration >= 0L, sameUid, http);
                    summary.append(" initial_uid_").append(keys[i]).append('=').append(start)
                            .append(" final_uid_").append(keys[i]).append('=').append(end[i])
                            .append(" total_uid_").append(keys[i]).append('=').append(delta.delta())
                            .append(" uid_").append(keys[i]).append("_status=").append(delta.status());
                }
                try (FileOutputStream output = new FileOutputStream(source, true)) {
                    output.write(line(summary + " same_boot=" + sameBoot + " boot_known=" + bootKnown
                            + " same_uid=" + sameUid + " process_uid=" + Process.myUid()
                            + " http_observed=" + http + battery() + traffic(end), false).getBytes(StandardCharsets.UTF_8));
                }
                File target = new File(directory, "network-activity.txt");
                Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                marker.delete();
                result = target;
            } catch (IOException | RuntimeException ignored) { mainCapture = readCapture(); }
            File report = result;
            ConcurrentUtils.HANDLER.post(() -> {
                busy = false;
                if (isRecording()) startObserving();
                com.mishiranu.dashchan.content.DataRetention.diagnosticsChanged();
                callback.accept(report);
            });
        });
    }

    public static void expireCompletedReport(java.util.function.LongConsumer callback) {
        // Serialize with the final atomic move of the completed network report.
        WRITER.execute(() -> callback.accept(com.mishiranu.dashchan.content.DataRetention.expireDiagnosticFile(getLastFileRaw())));
    }

    private static File getLastFileRaw() {
        File file = directory == null ? null : new File(directory, "network-activity.txt");
        return file != null && file.isFile() ? file : null;
    }

    public static File getLastFile() {
        File file = getLastFileRaw();
        return com.mishiranu.dashchan.content.DataRetention.isDiagnosticReadable(file) ? file : null;
    }

    public static boolean deleteLastFile() {
        File file = getLastFileRaw();
        boolean deleted = !busy && !isRecording() && (file == null || file.delete());
        if (deleted) com.mishiranu.dashchan.content.DataRetention.diagnosticsChanged();
        return deleted;
    }
}
