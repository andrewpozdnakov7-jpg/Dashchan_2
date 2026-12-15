package com.mishiranu.dashchan.content.storage;

import android.util.AtomicFile;
import androidx.annotation.MainThread;
import chan.content.Chan;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.model.Post;
import com.mishiranu.dashchan.content.model.PostNumber;
import com.mishiranu.dashchan.util.MimeTypes;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Retains references to files already in the attachment cache. The index lives in the private cache. */
@MainThread
public final class SoyjakPendingMediaStorage {
	private static final int FORMAT = 1;
	private static final int MAX_POSTS = 64;
	private static final int MAX_FILES = 32;
	private static final long RETENTION_MS = TimeUnit.DAYS.toMillis(7);
	private static LinkedHashMap<Key, Entry> entries;

	private SoyjakPendingMediaStorage() {}

	public record SentFile(File file, String mime) {}
	public record LocalImage(String hash, String extension, File file) {
		public String fileName() {
			return "image." + extension;
		}
	}
	private record Key(String board, String thread, PostNumber number) {}
	private record ImageRef(String hash, String extension) {}
	private record Entry(long sentAt, int fileCount, Map<Integer, ImageRef> images) {}

	private static AtomicFile index() {
		return new AtomicFile(new File(MainApplication.getInstance().getCacheDir(), "soyjak-pending-media"));
	}

	private static boolean validImageRef(String hash, String extension) {
		return hash.matches("[0-9a-f]{64}") && extension.matches("[a-z0-9]{1,10}");
	}

	private static LinkedHashMap<Key, Entry> getEntries() {
		if (entries != null) return entries;
		LinkedHashMap<Key, Entry> loaded = new LinkedHashMap<>();
		try (DataInputStream input = new DataInputStream(index().openRead())) {
			if (input.readInt() != FORMAT) throw new IOException("Unknown pending media index format");
			int count = input.readInt();
			if (count < 0 || count > MAX_POSTS) throw new IOException("Invalid pending post count");
			for (int i = 0; i < count; i++) {
				String board = input.readUTF();
				String thread = input.readUTF();
				PostNumber number = PostNumber.parseNullable(input.readUTF());
				long sentAt = input.readLong();
				int fileCount = input.readInt();
				int imageCount = input.readInt();
				if (number == null || fileCount < 1 || fileCount > MAX_FILES ||
						imageCount < 1 || imageCount > fileCount) throw new IOException("Invalid pending post");
				Map<Integer, ImageRef> images = new HashMap<>();
				for (int image = 0; image < imageCount; image++) {
					int position = input.readInt();
					String hash = input.readUTF();
					String extension = input.readUTF();
					if (position < 0 || position >= fileCount || !validImageRef(hash, extension)) {
						throw new IOException("Invalid pending file");
					}
					images.put(position, new ImageRef(hash, extension));
				}
				loaded.put(new Key(board, thread, number), new Entry(sentAt, fileCount, Map.copyOf(images)));
			}
		} catch (IOException e) {
			loaded.clear();
		}
		entries = loaded;
		return entries;
	}

	private static boolean save(LinkedHashMap<Key, Entry> updated) {
		AtomicFile index = index();
		FileOutputStream stream = null;
		try {
			stream = index.startWrite();
			DataOutputStream output = new DataOutputStream(stream);
			output.writeInt(FORMAT);
			output.writeInt(updated.size());
			for (Map.Entry<Key, Entry> item : updated.entrySet()) {
				Key key = item.getKey();
				Entry entry = item.getValue();
				output.writeUTF(key.board);
				output.writeUTF(key.thread);
				output.writeUTF(key.number.toString());
				output.writeLong(entry.sentAt);
				output.writeInt(entry.fileCount);
				output.writeInt(entry.images.size());
				for (Map.Entry<Integer, ImageRef> image : entry.images.entrySet()) {
					output.writeInt(image.getKey());
					output.writeUTF(image.getValue().hash);
					output.writeUTF(image.getValue().extension);
				}
			}
			output.flush();
			index.finishWrite(stream);
			return true;
		} catch (IOException e) {
			if (stream != null) index.failWrite(stream);
			return false;
		}
	}

	private static boolean isExpired(Entry entry, long now) {
		return entry.sentAt <= 0 || entry.sentAt > now || now - entry.sentAt >= RETENTION_MS;
	}

	private static LinkedHashMap<Key, Entry> copyActiveEntries() {
		LinkedHashMap<Key, Entry> updated = new LinkedHashMap<>(getEntries());
		long now = System.currentTimeMillis();
		updated.values().removeIf(entry -> isExpired(entry, now));
		return updated;
	}

	private static void update(LinkedHashMap<Key, Entry> updated) {
		if (updated.equals(getEntries()) || !save(updated)) return;
		HashSet<String> previousHashes = new HashSet<>();
		for (Entry entry : entries.values()) {
			for (ImageRef image : entry.images.values()) previousHashes.add(image.hash);
		}
		entries = updated;
		DraftsStorage.getInstance().deleteUnreferencedAttachmentFiles(previousHashes);
	}

	static void collectActiveHashes(Set<String> hashes) {
		long now = System.currentTimeMillis();
		for (Entry entry : getEntries().values()) {
			if (!isExpired(entry, now)) {
				for (ImageRef image : entry.images.values()) hashes.add(image.hash);
			}
		}
	}

	public static void remember(String board, String thread, PostNumber number, List<SentFile> sentFiles) {
		if (board == null || thread == null || number == null || sentFiles.isEmpty() ||
				sentFiles.size() > MAX_FILES) return;
		DraftsStorage drafts = DraftsStorage.getInstance();
		Chan chan = Chan.get("soyjak");
		Map<Integer, ImageRef> images = new HashMap<>();
		for (int position = 0; position < sentFiles.size(); position++) {
			SentFile sent = sentFiles.get(position);
			String hash = sent.file.getName();
			String extension = sent.mime.startsWith("image/") ? MimeTypes.toExtension(sent.mime, "") : "";
			if (validImageRef(hash, extension) && chan.locator.isImageExtension("image." + extension) &&
					sent.file.equals(drafts.getAttachmentDraftFile(hash))) {
				images.put(position, new ImageRef(hash, extension));
			}
		}
		if (images.isEmpty()) return;
		Key key = new Key(board, thread, number);
		LinkedHashMap<Key, Entry> updated = copyActiveEntries();
		// Keep the retained slots for a receipt already known during recreation.
		if (updated.containsKey(key)) return;
		updated.put(key, new Entry(System.currentTimeMillis(), sentFiles.size(), Map.copyOf(images)));
		while (updated.size() > MAX_POSTS) {
			updated.remove(updated.keySet().iterator().next());
		}
		update(updated);
	}

	public static LocalImage find(String board, String thread, PostNumber number, int position, int slots) {
		Entry entry = getEntries().get(new Key(board, thread, number));
		if (entry == null || entry.fileCount != slots) return null;
		if (isExpired(entry, System.currentTimeMillis())) {
			update(copyActiveEntries());
			return null;
		}
		ImageRef image = entry.images.get(position);
		if (image == null) return null;
		File file = DraftsStorage.getInstance().getAttachmentDraftFile(image.hash);
		return file != null ? new LocalImage(image.hash, image.extension, file) : null;
	}

	/** Call after a fresh thread snapshot was committed. Omitted posts may still arrive on a later refresh. */
	public static void reconcile(String board, String thread, List<Post> posts) {
		if (getEntries().isEmpty()) return;
		LinkedHashMap<Key, Entry> updated = copyActiveEntries();
		for (Post post : posts) {
			Key key = new Key(board, thread, post.number);
			Entry entry = updated.get(key);
			if (entry == null) continue;
			List<Integer> pending = post.soyjakPendingMediaPositions;
			if (post.deleted || pending.isEmpty() || post.attachments.size() + pending.size() != entry.fileCount) {
				updated.remove(key);
				continue;
			}
			Map<Integer, ImageRef> images = new HashMap<>(entry.images);
			images.keySet().retainAll(pending);
			if (images.isEmpty()) updated.remove(key);
			else if (images.size() != entry.images.size()) {
				updated.put(key, new Entry(entry.sentAt, entry.fileCount, Map.copyOf(images)));
			}
		}
		update(updated);
	}
}
