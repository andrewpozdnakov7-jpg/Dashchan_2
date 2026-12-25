package com.mishiranu.dashchan.ui.posting;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.model.FileHolder;
import com.mishiranu.dashchan.content.storage.DraftsStorage;
import com.mishiranu.dashchan.ui.posting.photo.PhotoAttachmentOptions;
import com.mishiranu.dashchan.ui.posting.photo.PhotoEditorContract;
import java.io.File;
import com.mishiranu.dashchan.content.security.ProfileVault;
import com.mishiranu.dashchan.content.security.VaultStreams;
import java.io.OutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Private picker scratch space. The original URI and the display name are never used as file paths. */
final class AttachmentGalleryStage {
	static final String SESSION = "attachmentGallerySession", EDITS = "attachmentGalleryEdits";
	private static final long MAX_AGE = 7L * 24 * 60 * 60 * 1000;
	private static final HashSet<String> active = new HashSet<>();
	private static final ExecutorService janitor = Executors.newSingleThreadExecutor();

	private AttachmentGalleryStage() {}

	static boolean validId(String id) {
		if (id == null || id.length() != 36) return false;
		try { return UUID.fromString(id).toString().equals(id); }
		catch (IllegalArgumentException ignored) { return false; }
	}

	private static File root(Context context) {
		return new File(ProfileVault.enabled() ? ProfileVault.directory() : context.getCacheDir(), "attachment-picker-v1");
	}
	private static File dir(Context context, String id) {
		if (!validId(id)) throw new IllegalArgumentException("Invalid gallery session");
		return new File(root(context), id);
	}

	static synchronized void open(Context context, String id) {
		if (!validId(id) || !active.add(id)) return;
		File parent = root(context);
		File current = dir(context, id);
		if (current.isDirectory()) current.setLastModified(System.currentTimeMillis());
		else current.mkdirs();
		janitor.execute(() -> {
			File[] dirs = parent.listFiles();
			if (dirs == null) return;
			for (File candidate : dirs) synchronized (AttachmentGalleryStage.class) {
				if (validId(candidate.getName()) && !active.contains(candidate.getName()) &&
						(VaultStreams.protectedFile(new File(candidate, "probe")) ||
						candidate.lastModified() < System.currentTimeMillis() - MAX_AGE)) erase(candidate);
			}
		});
	}

	static synchronized void close(Context context, String id) {
		if (!validId(id)) return;
		active.remove(id);
		File closed = dir(context, id);
		janitor.execute(() -> {
			synchronized (AttachmentGalleryStage.class) {
				if (!active.contains(id)) erase(closed);
			}
		});
	}

	private static void erase(File folder) {
		File[] files = folder.listFiles();
		if (files != null) for (File file : files) file.delete();
		folder.delete();
	}

	static File file(Context context, String id, String hash) {
		if (!validId(id) || hash == null || !hash.matches("[0-9a-f]{64}")) return null;
		File file = new File(dir(context, id), hash);
		return file.isFile() ? file : null;
	}

	/** Called on a worker; closed sessions cannot be recreated by an obsolete callback. */
	static String copy(Context context, String id, InputStream input) throws IOException {
		if (input == null) throw new IOException("Source unavailable");
		try (InputStream in = input) {
			File directory = dir(context, id);
			File temp = File.createTempFile("copy-", ".part", directory);
			try {
				MessageDigest digest;
				try { digest = MessageDigest.getInstance("SHA-256"); }
				catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
				try (OutputStream out = VaultStreams.writeWorkspace(temp)) {
					byte[] bytes = new byte[64 * 1024];
					int n;
					while ((n = in.read(bytes)) != -1) {
						if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
						out.write(bytes, 0, n);
						digest.update(bytes, 0, n);
					}
				}
				String hash = StringUtils.formatHex(digest.digest());
				File ready = new File(directory, hash);
				if (!ready.isFile() && !temp.renameTo(ready) && !ready.isFile()) throw new IOException("Copy failed");
				return hash;
			} finally { temp.delete(); }
		}
	}

	static FileHolder editorInput(Context context, Intent intent, String hash) {
		File local = editorInputFile(context, intent, hash);
		return local != null ? FileHolder.obtain(local) : null;
	}

	static File editorInputFile(Context context, Intent intent, String hash) {
		return intent.hasExtra(SESSION) ? file(context, intent.getStringExtra(SESSION), hash)
				: DraftsStorage.getInstance().getAttachmentDraftFile(hash);
	}

	static String editorOutput(Context context, Intent intent, FileHolder holder) throws IOException {
		if (!intent.hasExtra(SESSION)) return DraftsStorage.getInstance().storeAttachmentFile(holder);
		return copy(context, intent.getStringExtra(SESSION), holder.openInputStream());
	}

	static Bundle edit(String hash, String name, String mime, Intent result) {
		Bundle out = new Bundle();
		out.putString("hash", hash);
		out.putString("name", name);
		out.putString("mime", mime);
		out.putString(PhotoEditorContract.OPTIONS, result.getStringExtra(PhotoEditorContract.OPTIONS));
		return out;
	}

	static PhotoAttachmentOptions options(Bundle edit) {
		return edit != null ? PhotoAttachmentOptions.parse(edit.getString(PhotoEditorContract.OPTIONS)) : null;
	}
}
