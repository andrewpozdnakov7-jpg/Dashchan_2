package com.mishiranu.dashchan.ui.posting;

import android.content.Context;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.IOUtils;
import com.mishiranu.dashchan.widget.ClickableToast;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.LongConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.net.ssl.HttpsURLConnection;

/** Downloads the optional, versioned pack after the user's explicit action. */
public final class SoyjakPostScenes {
	private static final String URL = "https://raw.githubusercontent.com/andrewpozdnakov7-jpg/"
			+ "Slooop_Addons/37c35800c58befe1d58c708be127864264f7eb7d/"
			+ "posting-animations/soyjak/v1/soyjak-post-scenes-v1.zip";
	public static final long BYTES = 4_442_000L;
	private static final long MAX_EXTRACTED_BYTES = 5_000_000L;
	private static final String SHA256 = "cf07921a5ac1e8092956d931ac2d843a29be424ff9d6182f639938909a1a28e8";
	private static final String PREFERENCES = "soyjak_post_scenes";
	private static final String OFFER_DISMISSED = "offer_dismissed";
	private static final Set<Runnable> LISTENERS = new CopyOnWriteArraySet<>();

	public enum State { IDLE, DOWNLOADING, INSTALLING, INSTALLED, FAILED }

	private static final Snapshot IDLE = new Snapshot(State.IDLE, 0L);
	private static final Snapshot INSTALLED = new Snapshot(State.INSTALLED, BYTES);
	private static volatile Snapshot snapshot = IDLE;

	public static final class Snapshot {
		public final State state;
		public final long downloadedBytes;

		private Snapshot(State state, long downloadedBytes) {
			this.state = state;
			this.downloadedBytes = downloadedBytes;
		}
	}

	private SoyjakPostScenes() {}

	public static boolean isSupported() {
		return true;
	}

	private static File directory(Context context) {
		return new File(context.getNoBackupFilesDir(), "soyjak_post_scenes_v1");
	}

	public static boolean isInstalled(Context context) {
		return new File(directory(context), ".complete").isFile();
	}

	public static Snapshot getSnapshot(Context context) {
		Snapshot current = snapshot;
		return current.state == State.IDLE && isInstalled(context) ? INSTALLED : current;
	}

	public static void register(Runnable listener) {
		LISTENERS.add(listener);
	}

	public static void unregister(Runnable listener) {
		LISTENERS.remove(listener);
	}

	public static boolean isOfferDismissed(Context context) {
		return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(OFFER_DISMISSED, false);
	}

	public static boolean isBusy() {
		State state = snapshot.state;
		return state == State.DOWNLOADING || state == State.INSTALLING;
	}

	static File findFrame(Context context, String filename) {
		if (!isInstalled(context)) return null;
		File file = new File(directory(context), filename);
		return file.isFile() ? file : null;
	}

	public static synchronized void download(Context context) {
		Context application = context.getApplicationContext();
		if (isBusy()) return;
		if (isInstalled(application)) {
			publish(INSTALLED);
			return;
		}
		publish(new Snapshot(State.DOWNLOADING, 0L));
		ConcurrentUtils.PARALLEL_EXECUTOR.execute(() -> {
			try {
				install(application);
				publish(INSTALLED, R.string.soyjak_scenes_installed);
			} catch (Exception e) {
				publish(new Snapshot(State.FAILED, snapshot.downloadedBytes), R.string.soyjak_scenes_failed);
			}
		});
	}

	public static boolean hasPackageFiles(Context context) {
		return directory(context).isDirectory();
	}

	public static synchronized boolean delete(Context context) {
		if (isBusy()) return false;
		Context application = context.getApplicationContext();
		File target = directory(application);
		File marker = new File(target, ".complete");
		if (marker.exists() && !marker.delete()) return false;
		IOUtils.deleteRecursive(target);
		// Deleting a pack is an explicit choice. Keep future downloads available from Settings.
		application.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
				.edit().putBoolean(OFFER_DISMISSED, true).apply();
		publish(IDLE);
		return !target.exists();
	}

	private static void onBytesWritten(long bytes) {
		Snapshot current = snapshot;
		if (bytes * 100L / BYTES != current.downloadedBytes * 100L / BYTES) {
			publish(new Snapshot(State.DOWNLOADING, bytes));
		}
	}

	private static void publish(Snapshot next) {
		publish(next, 0);
	}

	private static void publish(Snapshot next, int toast) {
		snapshot = next;
		ConcurrentUtils.HANDLER.post(() -> {
			// A fast transfer can advance before the next UI frame.
			if (snapshot != next) return;
			for (Runnable listener : LISTENERS) listener.run();
			if (toast != 0 && LISTENERS.isEmpty()) ClickableToast.show(toast);
		});
	}

	private static void install(Context context) throws Exception {
		File target = directory(context);
		File archive = File.createTempFile("soyjak-scenes-", ".zip", context.getCacheDir());
		File staging = new File(target.getParentFile(), target.getName() + ".staging");
		try {
			remove(staging);
			if (!staging.mkdir()) throw new IOException("Cannot create artwork staging directory");
			downloadVerified(archive);
			extract(archive, staging);
			if (!new File(staging, ".complete").createNewFile()) throw new IOException("Cannot finish artwork");
			if (isInstalled(context)) return;
			remove(target);
			if (!staging.renameTo(target)) throw new IOException("Cannot publish artwork directory");
		} finally {
			remove(staging);
			archive.delete();
		}
	}

	private static void downloadVerified(File archive) throws Exception {
		MessageDigest digest = MessageDigest.getInstance("SHA-256");
		HttpsURLConnection connection = (HttpsURLConnection) new URL(URL).openConnection();
		connection.setInstanceFollowRedirects(false);
		connection.setConnectTimeout(15_000);
		connection.setReadTimeout(30_000);
		connection.setRequestProperty("Accept-Encoding", "identity");
		try {
			if (connection.getResponseCode() != HttpsURLConnection.HTTP_OK) throw new IOException("Artwork HTTP error");
			long contentLength = connection.getContentLengthLong();
			if (contentLength >= 0 && contentLength != BYTES) throw new IOException("Artwork size mismatch");
			try (InputStream input = new DigestInputStream(connection.getInputStream(), digest);
					FileOutputStream output = new FileOutputStream(archive)) {
				if (copy(input, output, BYTES, SoyjakPostScenes::onBytesWritten) != BYTES) {
					throw new IOException("Artwork size mismatch");
				}
			}
			publish(new Snapshot(State.INSTALLING, BYTES));
			byte[] receivedHash = digest.digest();
			StringBuilder hex = new StringBuilder(receivedHash.length * 2);
			for (byte value : receivedHash) {
				hex.append(Character.forDigit((value & 0xf0) >> 4, 16));
				hex.append(Character.forDigit(value & 0x0f, 16));
			}
			if (!SHA256.contentEquals(hex)) throw new IOException("Artwork checksum mismatch");
		} finally {
			connection.disconnect();
		}
	}

	private static void extract(File archive, File staging) throws IOException {
		Set<String> missing = new HashSet<>();
		for (SoyjakPostArtwork scene : SoyjakPostArtwork.values()) {
			for (SoyjakPostArtwork.State state : SoyjakPostArtwork.State.values()) {
				missing.add(scene.filename(state, false));
				missing.add(scene.filename(state, true));
			}
		}
		long remaining = MAX_EXTRACTED_BYTES;
		String stagingPrefix = staging.getCanonicalPath() + File.separator;
		try (ZipInputStream input = new ZipInputStream(new FileInputStream(archive))) {
			ZipEntry entry;
			while ((entry = input.getNextEntry()) != null) {
				String name = entry.getName();
				if (entry.isDirectory() || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0
						|| name.contains("..") || !missing.remove(name)) {
					throw new IOException("Unexpected artwork entry");
				}
				File outputFile = new File(staging, name);
				if (!outputFile.getCanonicalPath().startsWith(stagingPrefix)) {
					throw new IOException("Unexpected artwork entry");
				}
				try (FileOutputStream output = new FileOutputStream(outputFile)) {
					long bytes = copy(input, output, remaining, null);
					if (bytes == 0) throw new IOException("Empty artwork entry");
					remaining -= bytes;
				}
				input.closeEntry();
			}
		}
		if (!missing.isEmpty()) throw new IOException("Incomplete artwork pack");
	}

	private static long copy(InputStream input, FileOutputStream output, long limit, LongConsumer progress)
			throws IOException {
		byte[] buffer = new byte[16_384];
		long count = 0;
		int read;
		while ((read = input.read(buffer)) != -1) {
			count += read;
			if (count > limit) throw new IOException("Artwork exceeds size limit");
			output.write(buffer, 0, read);
			if (progress != null) progress.accept(count);
		}
		return count;
	}

	private static void remove(File file) {
		File[] children = file.listFiles();
		if (children != null) for (File child : children) remove(child);
		file.delete();
	}
}
