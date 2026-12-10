package com.mishiranu.dashchan.ui.posting;

import android.content.Context;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.util.ConcurrentUtils;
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
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.net.ssl.HttpsURLConnection;

/** Downloads the optional, versioned pack after the user's explicit action. */
public final class SoyjakPostScenes {
	private static final String URL = "https://raw.githubusercontent.com/andrewpozdnakov7-jpg/"
			+ "Slooop_Addons/37c35800c58befe1d58c708be127864264f7eb7d/"
			+ "posting-animations/soyjak/v1/soyjak-post-scenes-v1.zip";
	private static final long BYTES = 4_442_000L;
	private static final long MAX_EXTRACTED_BYTES = 5_000_000L;
	private static final String SHA256 = "cf07921a5ac1e8092956d931ac2d843a29be424ff9d6182f639938909a1a28e8";
	private static volatile boolean downloading;

	private SoyjakPostScenes() {}

	private static File directory(Context context) {
		return new File(context.getNoBackupFilesDir(), "soyjak_post_scenes_v1");
	}

	public static boolean isInstalled(Context context) {
		return new File(directory(context), ".complete").isFile();
	}

	public static boolean isDownloading() {
		return downloading;
	}

	static File findFrame(Context context, String filename) {
		if (!isInstalled(context)) return null;
		File file = new File(directory(context), filename);
		return file.isFile() ? file : null;
	}

	public static void download(Context context) {
		Context application = context.getApplicationContext();
		synchronized (SoyjakPostScenes.class) {
			if (downloading) return;
			if (isInstalled(application)) {
				ClickableToast.show(R.string.soyjak_scenes_installed);
				return;
			}
			downloading = true;
		}
		ClickableToast.show(R.string.soyjak_scenes_downloading);
		ConcurrentUtils.PARALLEL_EXECUTOR.execute(() -> {
			boolean ok;
			try {
				install(application);
				ok = true;
			} catch (Exception e) {
				ok = false;
			} finally {
				downloading = false;
			}
			int result = ok ? R.string.soyjak_scenes_installed : R.string.soyjak_scenes_failed;
			ConcurrentUtils.HANDLER.post(() -> ClickableToast.show(result));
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
				if (copy(input, output, BYTES) != BYTES) throw new IOException("Artwork size mismatch");
			}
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
		try (ZipInputStream input = new ZipInputStream(new FileInputStream(archive))) {
			ZipEntry entry;
			while ((entry = input.getNextEntry()) != null) {
				String name = entry.getName();
				if (entry.isDirectory() || !missing.remove(name)) throw new IOException("Unexpected artwork entry");
				try (FileOutputStream output = new FileOutputStream(new File(staging, name))) {
					long bytes = copy(input, output, remaining);
					if (bytes == 0) throw new IOException("Empty artwork entry");
					remaining -= bytes;
				}
				input.closeEntry();
			}
		}
		if (!missing.isEmpty()) throw new IOException("Incomplete artwork pack");
	}

	private static long copy(InputStream input, FileOutputStream output, long limit) throws IOException {
		byte[] buffer = new byte[16_384];
		long count = 0;
		int read;
		while ((read = input.read(buffer)) != -1) {
			count += read;
			if (count > limit) throw new IOException("Artwork exceeds size limit");
			output.write(buffer, 0, read);
		}
		return count;
	}

	private static void remove(File file) {
		File[] children = file.listFiles();
		if (children != null) for (File child : children) remove(child);
		file.delete();
	}
}
