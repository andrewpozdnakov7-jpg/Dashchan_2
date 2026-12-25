package com.mishiranu.dashchan.content;

import android.content.ContentResolver;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import chan.util.DataFile;
import chan.util.StringUtils;
import com.mishiranu.dashchan.util.IOUtils;
import com.mishiranu.dashchan.util.Hasher;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import com.mishiranu.dashchan.content.security.VaultArchive;
import com.mishiranu.dashchan.content.security.ArchiveWrite;
import com.mishiranu.dashchan.content.security.ProfileVault;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.json.JSONException;
import org.json.JSONObject;
import org.jsoup.Jsoup;

public class LocalArchiveManager {
	public static final String DIRECTORY_ARCHIVE = "Archive";
	public static final String DIRECTORY_FILES = "src";
	public static final String DIRECTORY_THUMBNAILS = "thumb";
	public static final String MANIFEST_SCHEMA = "slooop-local-archive";
	public static final int MANIFEST_FORMAT = 2;
	public static final String RESOURCE_SCHEME = "slooop-archive";

	private static final ConcurrentHashMap<String, Item> RESOURCE_ITEMS = new ConcurrentHashMap<>();

	private LocalArchiveManager() {}

	public static class Item {
		public final String id;
		public final String name;
		public final String sourceName;
		public final long lastModified;
		private String title;
		private final DataFile directory;
		private final DataFile htmlFile;
		private final DataFile zipFile;
		private final DataFile manifestFile;
		private final Uri treeUri;
		private final Uri htmlUri;
		private final Uri zipUri;
		private final Uri manifestUri;

		private Item(String sourceId, String name, String sourceName, DataFile directory, DataFile htmlFile, DataFile zipFile,
				DataFile manifestFile, Uri treeUri, Uri htmlUri, Uri zipUri, Uri manifestUri,
				long htmlModified, long zipModified) {
			this.id = createId(sourceId, name);
			this.name = name;
			this.sourceName = sourceName;
			this.directory = directory;
			this.htmlFile = htmlFile;
			this.zipFile = zipFile;
			this.manifestFile = manifestFile;
			this.treeUri = treeUri;
			this.htmlUri = htmlUri;
			this.zipUri = zipUri;
			this.manifestUri = manifestUri;
			lastModified = Math.max(htmlModified, zipModified);
		}

		public boolean hasHtml() {
			return htmlFile != null || htmlUri != null;
		}

		public boolean hasZip() {
			return zipFile != null || zipUri != null;
		}

		public boolean isExternal() {
			return treeUri != null;
		}

		public String getTitle() {
			return title;
		}

		public String getDisplayName() {
			return !StringUtils.isEmpty(title) ? title : name;
		}
	}

	private static String createId(String sourceId, String name) {
		return sourceId + ':' + name.toLowerCase(Locale.ROOT);
	}

	public static String createDefaultId(String name) {
		return createId("default", name);
	}

	private static class MutableItem {
		public final String name;
		public DataFile htmlFile;
		public DataFile zipFile;
		public DataFile manifestFile;
		public Uri htmlUri;
		public Uri zipUri;
		public Uri manifestUri;
		public long htmlModified;
		public long zipModified;

		private MutableItem(String name) {
			this.name = name;
		}
	}

	public static List<Item> collect() {
		ArrayList<Item> items = new ArrayList<>();
		collectDefault(items, VaultArchive.directory());
		for (DataFile restored : VaultArchive.restoredArchiveSets()) {
			collectLocal(items, restored, "restored:" + restored.getName(),
					MainApplication.getInstance().getString(com.mishiranu.dashchan.R.string.vault_exit_archives));
		}
		if (!ProfileVault.enabled()) for (String uriString : Preferences.getLocalArchiveUriTrees()) {
			try {
				collectTree(items, Uri.parse(uriString));
			} catch (RuntimeException e) {
				// A provider may disappear or revoke access. Keep other sources available.
			}
		}
		for (Item item : items) {
			item.title = readManifestTitle(item);
		}
		items.sort((first, second) -> Long.compare(second.lastModified, first.lastModified));
		return items;
	}

	public static Item findById(String id) {
		for (Item item : collect()) {
			if (item.id.equals(id)) {
				return item;
			}
		}
		return null;
	}

	public static List<Item> findDefaultThreadArchives(DataFile directory, String chanName, String boardName,
			String threadNumber) {
		ArrayList<Item> items = new ArrayList<>();
		collectDefault(items, directory);
		items.removeIf(item -> {
			JSONObject manifest = readManifest(item);
			return !(manifest != null && MANIFEST_SCHEMA.equals(manifest.optString("schema"))
					&& chanName.equals(manifest.optString("chan"))
					&& boardName.equals(manifest.optString("board"))
					&& threadNumber.equals(manifest.optString("thread")));
		});
		items.sort((first, second) -> Long.compare(second.lastModified, first.lastModified));
		return items;
	}

	public static boolean delete(Item item) {
		if (!safeDirectory(item.name)) return false;
		boolean success;
		if (item.treeUri == null) {
			success = deleteLocal(item);
		} else {
			String resourceDirectory = resourceDirectory(item);
			ContentResolver resolver = MainApplication.getInstance().getContentResolver();
			if (!hasWritePermission(resolver, item.treeUri)) {
				return false;
			}
			try {
				success = delete(resolver, item.htmlUri) & delete(resolver, item.zipUri)
						& delete(resolver, item.manifestUri);
				if (success && !hasResourceFamily(item.treeUri, null, resourceDirectory)) {
					success = delete(resolver, findDocument(item.treeUri, resourceDirectory));
				}
			} catch (RuntimeException e) {
				success = false;
			}
		}
		if (success) {
			for (String token : RESOURCE_ITEMS.keySet()) {
				RESOURCE_ITEMS.remove(token, item);
			}
		}
		return success;
	}

	public static boolean deleteDefault(String name) {
		try { return deleteDefaultInternal(name); }
		catch (RuntimeException e) { return false; }
	}

	private static boolean deleteDefaultInternal(String name) {
		if (!safeDirectory(name)) {
			return false;
		}
		return deleteLocal(defaultItem(VaultArchive.directory(), name));
	}

	private static boolean deleteLocal(Item item) {
		DataFile directory = item.directory;
		String name = item.name;
		String resources = resourceDirectory(item);
		boolean success = delete(directory.getChild(name + ".html"))
				& delete(directory.getChild(name + ".htm"))
				& delete(directory.getChild(name + ".zip"))
				& delete(directory.getChild(name + ".json"));
		return success && (hasResourceFamily(null, directory, resources) || deleteRecursively(directory.getChild(resources)));
	}

	private static Item defaultItem(DataFile root, String name) {
		DataFile html = root.getChild(name + ".html"), zip = root.getChild(name + ".zip"), manifest = root.getChild(name + ".json");
		if (!html.exists()) html = root.getChild(name + ".htm");
		return new Item("default", name, null, root, html.exists() ? html : null, zip.exists() ? zip : null,
				manifest.exists() ? manifest : null, null, null, null, null, 0, 0);
	}

	private static boolean safeDirectory(String name) {
		return DataFile.isValidSegment(name) && name.indexOf('/') < 0 && name.indexOf('\\') < 0;
	}

	private static boolean familyName(String name, String resources) {
		if (name.equals(resources)) return true;
		if (!name.startsWith(resources + "_")) return false;
		String suffix = name.substring(resources.length() + 1);
		return !suffix.isEmpty() && suffix.chars().allMatch(value -> value >= '0' && value <= '9');
	}

	public static String resourceDirectory(Item item) {
		return resourceDirectory(item, readManifest(item));
	}

	private static String resourceDirectory(Item item, JSONObject manifest) {
		String resources = manifest != null ? manifest.optString("resources", "") : "";
		if (resources.isEmpty() && item.hasHtml()) {
			try {
				org.jsoup.nodes.Element meta = Jsoup.parse(new String(readHtml(item), StandardCharsets.UTF_8))
						.selectFirst("meta[name=slooop-local-archive-resources]");
				if (meta != null) resources = meta.attr("content");
			} catch (IOException | RuntimeException ignored) {}
		}
		return safeDirectory(resources) && familyName(item.name, resources) ? resources : item.name;
	}

	/** A failed directory listing retains data. Metadata-only interrupted snapshots count as references too. */
	private static boolean hasResourceFamily(Uri tree, DataFile directory, String resources) {
		try {
			java.util.HashSet<String> seen = new java.util.HashSet<>();
			if (tree == null) {
				List<DataFile> children = directory.getChildren();
				if (children == null) return true;
				for (DataFile child : children) if (!child.isDirectory() && familyFile(child.getName(), resources)) {
					String name = snapshotName(child.getName());
					if (seen.add(name) && referencesResources(defaultItem(directory, name), resources)) return true;
				}
			} else {
				ArrayList<Item> items = new ArrayList<>();
				collectTree(items, tree);
				HashMap<String, Item> byName = new HashMap<>();
				for (Item item : items) byName.put(item.name, item);
				ContentResolver resolver = MainApplication.getInstance().getContentResolver();
				Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
				try (Cursor cursor = resolver.query(children, new String[] {DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
					if (cursor == null) return true;
					while (cursor.moveToNext()) if (familyFile(cursor.getString(0), resources)) {
						String name = snapshotName(cursor.getString(0));
						if (seen.add(name)) {
							Item item = byName.get(name);
							if (item == null || referencesResources(item, resources)) return true;
						}
					}
				}
			}
			return false;
		} catch (RuntimeException e) { return true; }
	}

	private static boolean referencesResources(Item item, String resources) {
		JSONObject manifest = readManifest(item);
		if (manifest == null) {
			// Unknown metadata is not evidence that this snapshot no longer needs its media.
			if (!item.hasHtml()) return true;
			try {
				org.jsoup.nodes.Element meta = Jsoup.parse(new String(readHtml(item), StandardCharsets.UTF_8))
						.selectFirst("meta[name=slooop-local-archive-resources]");
				if (meta == null) return resources.equals(item.name); // Legacy independent resource folder.
				String declared = meta.attr("content");
				return !safeDirectory(declared) || !familyName(item.name, declared) || resources.equals(declared);
			} catch (IOException | RuntimeException e) { return true; }
		}
		return resources.equals(resourceDirectory(item, manifest));
	}

	private static String snapshotName(String fileName) {
		String extension = StringUtils.getFileExtension(fileName);
		return fileName.substring(0, fileName.length() - extension.length() - 1);
	}

	private static boolean familyFile(String name, String resources) {
		String extension = StringUtils.getFileExtension(name);
		return ("html".equalsIgnoreCase(extension) || "htm".equalsIgnoreCase(extension)
				|| "json".equalsIgnoreCase(extension) || "zip".equalsIgnoreCase(extension))
				&& familyName(snapshotName(name), resources);
	}

	/** Called only after the new snapshot and every requested resource are complete. */
	public static boolean deleteSuperseded(DataFile directory, String currentName, List<Item> previousItems) {
		Item current = defaultItem(directory, currentName);
		JSONObject identity = readManifest(current);
		LocalArchiveReader.Archive currentArchive = LocalArchiveReader.readForUpdate(current, identity);
		if (currentArchive == null) return false;
		String resources = resourceDirectory(current);
		boolean success = true;
		for (Item previous : previousItems) {
			JSONObject manifest = readManifest(previous);
			if (manifest != null && MANIFEST_SCHEMA.equals(manifest.optString("schema"))
					&& resources.equals(resourceDirectory(previous))
					&& identity.optString("chan").equals(manifest.optString("chan"))
					&& identity.optString("board").equals(manifest.optString("board"))
					&& identity.optString("thread").equals(manifest.optString("thread"))
					&& (!previous.hasZip() || current.hasZip())
					&& includesArchiveMedia(identity, manifest)) {
				LocalArchiveReader.Archive archive = LocalArchiveReader.readForUpdate(previous, manifest);
				if (archive != null && currentArchive.postItems.keySet().containsAll(archive.postItems.keySet())) {
					// The validated replacement in this directory still uses the shared media.
					success &= delete(directory.getChild(previous.name + ".html"))
							& delete(directory.getChild(previous.name + ".htm"))
							& delete(directory.getChild(previous.name + ".zip"))
							& delete(directory.getChild(previous.name + ".json"));
				}
			}
		}
		return success;
	}

	private static boolean includesArchiveMedia(JSONObject current, JSONObject previous) {
		JSONObject oldBytes = previous.optJSONObject("mediaBytes");
		if (oldBytes == null || oldBytes.length() == 0) {
			return !previous.optBoolean("savedFiles") && !previous.optBoolean("savedThumbnails");
		}
		JSONObject newBytes = current.optJSONObject("mediaBytes");
		JSONObject oldSources = previous.optJSONObject("mediaSources");
		JSONObject newSources = current.optJSONObject("mediaSources");
		if (newBytes == null || oldSources == null || newSources == null) return false;
		for (java.util.Iterator<String> keys = oldBytes.keys(); keys.hasNext();) {
			String path = keys.next();
			String source = oldSources.optString(path);
			long size = oldBytes.optLong(path, -1);
			if (size <= 0 || newBytes.optLong(path, -1) != size
					|| source.isEmpty() || !source.equals(newSources.optString(path))) return false;
		}
		return true;
	}

	private static boolean hasWritePermission(ContentResolver resolver, Uri treeUri) {
		for (UriPermission permission : resolver.getPersistedUriPermissions()) {
			if (treeUri.equals(permission.getUri()) && permission.isWritePermission()) {
				return true;
			}
		}
		return false;
	}

	private static boolean delete(DataFile file) {
		return file == null || !file.exists() || file.delete();
	}

	private static boolean deleteRecursively(DataFile file) {
		if (!file.exists()) {
			return true;
		}
		boolean success = true;
		if (file.isDirectory()) {
			List<DataFile> children = file.getChildren();
			if (children != null) {
				for (DataFile child : children) {
					success &= deleteRecursively(child);
				}
			}
		}
		return file.delete() && success;
	}

	private static boolean delete(ContentResolver resolver, Uri uri) {
		if (uri == null) {
			return true;
		}
		try {
			return DocumentsContract.deleteDocument(resolver, uri);
		} catch (FileNotFoundException | SecurityException | IllegalArgumentException e) {
			return false;
		}
	}

	public static String getTreeName(String uriString) {
		try {
			Uri treeUri = Uri.parse(uriString);
			ContentResolver resolver = MainApplication.getInstance().getContentResolver();
			String name = queryDisplayName(resolver, DocumentsContract.buildDocumentUriUsingTree(treeUri,
					DocumentsContract.getTreeDocumentId(treeUri)));
			return !StringUtils.isEmpty(name) ? name : treeUri.getLastPathSegment();
		} catch (RuntimeException e) {
			return uriString;
		}
	}

	private static void collectDefault(List<Item> items, DataFile directory) {
		collectLocal(items, directory, "default", null);
	}

	private static void collectLocal(List<Item> items, DataFile directory, String sourceId, String sourceName) {
		List<DataFile> children = directory.getChildren();
		HashMap<String, MutableItem> mutableItems = new HashMap<>();
		if (children != null) {
			for (DataFile child : children) {
				if (child.isDirectory()) {
					continue;
				}
				String fileName = child.getName();
				String extension = StringUtils.getFileExtension(fileName);
				if (!"html".equalsIgnoreCase(extension) && !"htm".equalsIgnoreCase(extension)
						&& !"zip".equalsIgnoreCase(extension)
						&& !"json".equalsIgnoreCase(extension)) {
					continue;
				}
				String name = fileName.substring(0, fileName.length() - extension.length() - 1);
				MutableItem mutableItem = obtainMutable(mutableItems, name);
				if ("html".equalsIgnoreCase(extension) || "htm".equalsIgnoreCase(extension)) {
					mutableItem.htmlFile = child;
					mutableItem.htmlModified = child.getLastModified();
				} else if ("zip".equalsIgnoreCase(extension)) {
					mutableItem.zipFile = child;
					mutableItem.zipModified = child.getLastModified();
				} else {
					mutableItem.manifestFile = child;
				}
			}
		}
		for (MutableItem mutableItem : mutableItems.values()) {
			if (mutableItem.htmlFile != null || mutableItem.zipFile != null) {
				items.add(new Item(sourceId, mutableItem.name, sourceName, directory, mutableItem.htmlFile,
						mutableItem.zipFile, mutableItem.manifestFile, null, null, null, null,
						mutableItem.htmlModified, mutableItem.zipModified));
			}
		}
	}

	private static void collectTree(List<Item> items, Uri treeUri) {
		ContentResolver resolver = MainApplication.getInstance().getContentResolver();
		String sourceName = queryDisplayName(resolver, DocumentsContract.buildDocumentUriUsingTree(treeUri,
				DocumentsContract.getTreeDocumentId(treeUri)));
		if (StringUtils.isEmpty(sourceName)) {
			sourceName = treeUri.getLastPathSegment();
		}
		HashMap<String, MutableItem> mutableItems = new HashMap<>();
		Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri,
				DocumentsContract.getTreeDocumentId(treeUri));
		String[] projection = {DocumentsContract.Document.COLUMN_DOCUMENT_ID,
				DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
				DocumentsContract.Document.COLUMN_LAST_MODIFIED};
		try (Cursor cursor = resolver.query(childrenUri, projection, null, null, null)) {
			if (cursor == null) {
				return;
			}
			while (cursor.moveToNext()) {
				String mimeType = cursor.getString(2);
				if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mimeType)) {
					continue;
				}
				String fileName = cursor.getString(1);
				String extension = StringUtils.getFileExtension(fileName);
				if (!"html".equalsIgnoreCase(extension) && !"htm".equalsIgnoreCase(extension)
						&& !"zip".equalsIgnoreCase(extension)
						&& !"json".equalsIgnoreCase(extension)) {
					continue;
				}
				String name = fileName.substring(0, fileName.length() - extension.length() - 1);
				MutableItem mutableItem = obtainMutable(mutableItems, name);
				Uri uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(0));
				long modified = cursor.isNull(3) ? 0L : cursor.getLong(3);
				if ("html".equalsIgnoreCase(extension) || "htm".equalsIgnoreCase(extension)) {
					mutableItem.htmlUri = uri;
					mutableItem.htmlModified = modified;
				} else if ("zip".equalsIgnoreCase(extension)) {
					mutableItem.zipUri = uri;
					mutableItem.zipModified = modified;
				} else {
					mutableItem.manifestUri = uri;
				}
			}
		} catch (SecurityException e) {
			return;
		}
		String sourceId = "tree:" + treeUri;
		for (MutableItem mutableItem : mutableItems.values()) {
			if (mutableItem.htmlUri != null || mutableItem.zipUri != null) {
				items.add(new Item(sourceId, mutableItem.name, sourceName, null, null, null, null, treeUri,
						mutableItem.htmlUri, mutableItem.zipUri, mutableItem.manifestUri,
						mutableItem.htmlModified, mutableItem.zipModified));
			}
		}
	}

	private static MutableItem obtainMutable(HashMap<String, MutableItem> mutableItems, String name) {
		String key = name.toLowerCase(Locale.ROOT);
		MutableItem mutableItem = mutableItems.get(key);
		if (mutableItem == null) {
			mutableItem = new MutableItem(name);
			mutableItems.put(key, mutableItem);
		}
		return mutableItem;
	}

	public static JSONObject createManifest(String archiveName, String chanName, String boardName,
			String threadNumber, String title, int postsCount, int attachmentsCount,
			boolean savedFiles, boolean savedThumbnails) throws JSONException {
		JSONObject manifest = new JSONObject();
		manifest.put("schema", MANIFEST_SCHEMA);
		manifest.put("format", MANIFEST_FORMAT);
		manifest.put("generator", "Slooop");
		manifest.put("created", System.currentTimeMillis());
		manifest.put("name", archiveName);
		manifest.put("html", archiveName + ".html");
		manifest.put("resources", archiveName);
		manifest.put("view", "native");
		manifest.put("chan", chanName);
		manifest.put("board", boardName);
		manifest.put("thread", threadNumber);
		manifest.put("posts", postsCount);
		manifest.put("attachments", attachmentsCount);
		manifest.put("savedFiles", savedFiles);
		manifest.put("savedThumbnails", savedThumbnails);
		if (!StringUtils.isEmpty(title)) {
			manifest.put("title", title);
		}
		return manifest;
	}

	/** Rewrite only the newly staged snapshot. A failure never modifies its previous snapshot. */
	public static void writeDefaultManifest(DataFile directory, String archiveName, byte[] manifest) throws IOException {
		if (!safeDirectory(archiveName)) throw new IOException("Invalid archive name");
		DataFile file = directory.getChild(archiveName + ".json");
		try (ArchiveWrite write = VaultArchive.begin(file, true)) {
			try (java.io.OutputStream output = write.output()) { output.write(manifest); }
			write.commit(() -> true);
		}
	}

	public enum SnapshotVerification { MATCH, HTML_MISMATCH, MANIFEST_MISMATCH }

	public static SnapshotVerification verifyDefaultSnapshot(DataFile directory, String archiveName, byte[] htmlDigest,
			byte[] manifest) throws IOException {
		Hasher hasher = Hasher.getInstanceSha256();
		try (InputStream html = directory.getChild(archiveName + ".html").openInputStream()) {
			if (html == null) throw new IOException("Archive HTML input unavailable");
			if (!java.util.Arrays.equals(htmlDigest, hasher.calculate(html))) return SnapshotVerification.HTML_MISMATCH;
		}
		try (InputStream metadata = directory.getChild(archiveName + ".json").openInputStream()) {
			if (metadata == null) throw new IOException("Archive manifest input unavailable");
			byte[] metadataDigest = hasher.calculate(manifest);
			return java.util.Arrays.equals(metadataDigest, hasher.calculate(metadata))
					? SnapshotVerification.MATCH : SnapshotVerification.MANIFEST_MISMATCH;
		}
	}

	public static boolean createZip(DataFile archiveDirectory, String archiveName, String resources,
			List<String> files, List<String> thumbnails) {
		return createZip(archiveDirectory, archiveName, resources, files, thumbnails, () -> true);
	}

	public static boolean createZip(DataFile archiveDirectory, String archiveName, String resources,
			List<String> files, List<String> thumbnails, java.util.function.BooleanSupplier permitted) {
		if (!permitted.getAsBoolean() || !safeDirectory(archiveName) || !safeDirectory(resources) || !familyName(archiveName, resources)) return false;
		DataFile zipFile = archiveDirectory.getChild(archiveName + ".zip");
		try (ArchiveWrite write = VaultArchive.begin(zipFile, true)) {
			java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
			try (ZipOutputStream output = new ZipOutputStream(new java.security.DigestOutputStream(
					write.output(), digest))) {
				output.setLevel(Deflater.NO_COMPRESSION);
				DataFile manifestFile = archiveDirectory.getChild(archiveName + ".json");
				putFile(output, "manifest.json", manifestFile);
				DataFile htmlFile = archiveDirectory.getChild(archiveName + ".html");
				putFile(output, archiveName + ".html", htmlFile);
				for (String name : thumbnails) {
					putFile(output, resources + "/" + DIRECTORY_THUMBNAILS + "/" + name,
							archiveDirectory.getChild(resources + "/" + DIRECTORY_THUMBNAILS + "/" + name));
				}
				for (String name : files) {
					putFile(output, resources + "/" + DIRECTORY_FILES + "/" + name,
							archiveDirectory.getChild(resources + "/" + DIRECTORY_FILES + "/" + name));
				}
			}
			validateZip(write, archiveName, resources, files, thumbnails, digest);
			write.commit(permitted);
			return true;
		} catch (IOException | java.security.NoSuchAlgorithmException | RuntimeException e) {
			com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("archive_update stage=pack_io_failed type=" + e.getClass().getSimpleName());
			return false;
		}
	}

	private static void validateZip(ArchiveWrite write, String archiveName, String resources,
			List<String> files, List<String> thumbnails, java.security.MessageDigest digest) throws IOException {
		java.util.HashSet<String> expected = new java.util.HashSet<>();
		expected.add("manifest.json");
		expected.add(archiveName + ".html");
		for (String name : files) expected.add(resources + "/" + DIRECTORY_FILES + "/" + name);
		for (String name : thumbnails) expected.add(resources + "/" + DIRECTORY_THUMBNAILS + "/" + name);
		byte[] buffer = new byte[8192];
		byte[] writtenDigest = digest.digest();
		try (java.security.DigestInputStream raw = new java.security.DigestInputStream(write.staged(), digest);
				ZipInputStream input = new ZipInputStream(raw)) {
			ZipEntry entry;
			while ((entry = input.getNextEntry()) != null) {
				if (!expected.remove(entry.getName())) throw new IOException("Unexpected archive entry");
				long size = 0;
				int count;
				while ((count = input.read(buffer)) != -1) size += count;
				if (size == 0) throw new IOException("Empty archive entry");
			}
			// ZipInputStream reads local entries. Include the rest of the file, including the central directory.
			while (raw.read(buffer) != -1) {}
		}
		if (!expected.isEmpty()) throw new IOException("Missing archive entries");
		if (!java.util.Arrays.equals(writtenDigest, digest.digest())) throw new IOException("Incomplete archive ZIP");
	}

	private static void putFile(ZipOutputStream output, String name, DataFile file) throws IOException {
		if (!file.exists() || file.isDirectory()) {
			throw new IOException("Archive file is missing: " + file.getRelativePath());
		}
		try (InputStream input = file.openInputStream()) {
			putStream(output, name, input);
		}
	}

	private static void putStream(ZipOutputStream output, String name, InputStream input) throws IOException {
		output.putNextEntry(new ZipEntry(name));
		IOUtils.copyStream(input, output);
		output.closeEntry();
	}

	public static final class IncompleteArchiveException extends IOException {
		IncompleteArchiveException() { super("Archive has missing selected attachments"); }
	}

	public static final class IncompleteArchivePostsException extends IOException {
		IncompleteArchivePostsException() { super("Archive posts do not match the manifest"); }
	}

	/** Produce a portable ZIP and confirm its content at the URI returned by the provider. */
	public static void exportZip(Item item, Uri tree, java.util.function.BooleanSupplier permitted) throws IOException {
		if (!safeDirectory(item.name) || !permitted.getAsBoolean()) throw new IOException("Archive unavailable");
		DataFile destination = DataFile.obtainExportDocument(tree, item.name + ".zip");
		java.security.MessageDigest digest;
		try { digest = java.security.MessageDigest.getInstance("SHA-256"); }
		catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
		byte[] matchingHtml = null;
		byte[] matchingMetadata = null;
		long started = android.os.SystemClock.elapsedRealtime();
		long packedAt = 0, verifiedAt = 0, publishedAt = 0;
		try (ArchiveWrite write = ArchiveWrite.beginVerifiedExport(destination)) {
			try (ZipOutputStream output = new ZipOutputStream(new java.security.DigestOutputStream(write.output(), digest))) {
				output.setLevel(Deflater.NO_COMPRESSION);
				if (!item.hasHtml()) exportPackedArchive(item, output, permitted);
				else {
					byte[] html = readHtml(item);
					byte[] metadata = readExportManifest(item);
					if (matchesPackedExport(item, html, metadata)) {
						exportPackedArchive(item, output, permitted);
						matchingHtml = html;
						matchingMetadata = metadata;
					} else exportFolder(item, html, metadata, output, permitted);
				}
			}
			packedAt = android.os.SystemClock.elapsedRealtime();
			validateExportZip(write, item.name, matchingHtml, matchingMetadata, digest, permitted);
			verifiedAt = android.os.SystemClock.elapsedRealtime();
			write.commit(permitted);
			publishedAt = android.os.SystemClock.elapsedRealtime();
		} finally {
			if (com.mishiranu.dashchan.media.VideoDiagnostics.isRecording()) {
				com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("archive_export_io"
						+ " pack_ms=" + (packedAt > 0 ? packedAt - started : -1)
						+ " verify_ms=" + (verifiedAt > 0 ? verifiedAt - packedAt : -1)
						+ " publish_ms=" + (publishedAt > 0 ? publishedAt - verifiedAt : -1));
			}
		}
	}

	/** Repack existing entries with a new central directory. The source stream
	 * also checks the CRC of each entry as it is read. */
	private static void exportPackedArchive(Item item, ZipOutputStream output,
			java.util.function.BooleanSupplier permitted) throws IOException {
		InputStream source = open(item.zipFile, item.zipUri);
		if (source == null) throw new IOException("Archive ZIP unavailable");
		try (ZipInputStream input = new ZipInputStream(source)) {
			ZipEntry entry;
			while ((entry = input.getNextEntry()) != null) {
				if (entry.isDirectory()) continue;
				String name = entry.getName();
				if (!isSafePath(name)) throw new IOException("Invalid archive entry");
				output.putNextEntry(new ZipEntry(name));
				copyExportEntry(input, output, permitted);
				output.closeEntry();
			}
		}
	}

	private static JSONObject parseExportManifest(byte[] bytes) throws IOException {
		if (bytes == null) return null;
		try { return new JSONObject(new String(bytes, StandardCharsets.UTF_8)); }
		catch (JSONException e) { throw new IOException("Unreadable archive manifest", e); }
	}

	private static byte[] readExportManifest(Item item) throws IOException {
		InputStream input = open(item.manifestFile, item.manifestUri);
		if (input == null) return null;
		try (input) { return readExportMetadata(input); }
	}

	private static boolean matchesPackedExport(Item item, byte[] html, byte[] metadata) throws IOException {
		if (!item.hasZip()) return false;
		InputStream source = open(item.zipFile, item.zipUri);
		if (source == null) return false;
		try (InputStream input = openZipEntry(source, "manifest.json")) {
			byte[] packedMetadata = input != null ? readExportMetadata(input) : null;
			if (metadata != null && !java.util.Arrays.equals(metadata, packedMetadata)) return false;
			JSONObject packed = parseExportManifest(packedMetadata);
			if (packed == null || !MANIFEST_SCHEMA.equals(packed.optString("schema"))
					|| !item.name.equals(packed.optString("name"))) return false;
		}
		source = open(item.zipFile, item.zipUri);
		if (source == null) return false;
		try (InputStream input = openZipHtml(source, item.name)) {
			return input != null && java.util.Arrays.equals(html, readExportMetadata(input));
		}
	}

	private static void exportFolder(Item item, byte[] html, byte[] metadata, ZipOutputStream output,
			java.util.function.BooleanSupplier permitted) throws IOException {
		JSONObject manifest = parseExportManifest(metadata);
		var expected = expectedExportMedia(item.name, html, manifest);
		if (metadata != null) putStream(output, "manifest.json", new java.io.ByteArrayInputStream(metadata));
		putStream(output, item.name + ".html", new java.io.ByteArrayInputStream(html));
		for (var entry : expected.entrySet()) {
			String path = entry.getKey();
			try (InputStream input = openLooseResource(item, path)) {
				if (input == null) throw new IncompleteArchiveException();
				output.putNextEntry(new ZipEntry(path));
				long size = copyExportEntry(input, output, permitted);
				if (!exportSizeMatches(entry.getValue(), size)) throw new IncompleteArchiveException();
				output.closeEntry();
			}
		}
		// If an update replaced the selected snapshot while it was being copied,
		// discard the temporary export. The user can retry with the new snapshot.
		if (!java.util.Arrays.equals(html, readHtml(item))
				|| !java.util.Arrays.equals(metadata, readExportManifest(item))) {
			throw new IOException("Archive changed during export");
		}
	}

	/** Compute requirements from the HTML and original media plan. Receipts
	 * supply sizes for the selected paths, never the list of required paths. */
	static java.util.Map<String, Long> expectedExportMedia(String archiveName, byte[] html, JSONObject manifest)
			throws IOException {
		if (manifest != null && manifest.optBoolean("mediaPending")) throw new IncompleteArchiveException();
		String markup = new String(html, StandardCharsets.UTF_8);
		org.jsoup.nodes.Document document = Jsoup.parse(markup);
		Integer expectedPosts = manifest != null && MANIFEST_SCHEMA.equals(manifest.optString("schema"))
				&& manifest.has("posts") ? manifest.optInt("posts", -1) : null;
		// Our HTML also declares the number of records, including deleted posts.
		// Legacy pages with no count at all retain the existing media-only check.
		var postsRoot = document.getElementById("delform");
		if (postsRoot != null && postsRoot.hasAttr("data-posts")) {
			int declared;
			try { declared = Integer.parseInt(postsRoot.attr("data-posts").trim()); }
			catch (NumberFormatException e) { throw new IncompleteArchivePostsException(); }
			if (expectedPosts != null && declared != expectedPosts) throw new IncompleteArchivePostsException();
			expectedPosts = declared;
		}
		if (expectedPosts != null && !LocalArchiveReader.hasCompletePosts(document, markup, expectedPosts)) {
			throw new IncompleteArchivePostsException();
		}
		String resources = manifest != null ? manifest.optString("resources", "") : "";
		if (resources.isEmpty()) {
			var meta = document.selectFirst("meta[name=slooop-local-archive-resources]");
			if (meta != null) resources = meta.attr("content");
		}
		// SAF may rename the outer ZIP. The structured archive's internal identity
		// is preserved, independently of the display name chosen by the provider.
		String logicalName = manifest != null && MANIFEST_SCHEMA.equals(manifest.optString("schema"))
				? manifest.optString("name", archiveName) : archiveName.replaceFirst(" \\(slooop-export-[0-9a-f]{32}\\)$", "");
		if (resources.isEmpty()) resources = logicalName;
		if (!safeDirectory(logicalName) || !safeDirectory(resources) || !familyName(logicalName, resources)) {
			throw new IOException("Invalid archive media root");
		}
		boolean originals = manifest == null || manifest.optBoolean("savedFiles", true);
		boolean thumbnails = manifest == null || manifest.optBoolean("savedThumbnails", true);
		java.util.LinkedHashSet<String> paths = new java.util.LinkedHashSet<>();
		for (var element : document.select("[data-file], [data-thumbnail], [src], [href], [poster]")) {
			for (String attribute : List.of("data-file", "data-thumbnail")) {
				addExportPath(paths, element.attr(attribute), resources, originals, thumbnails);
			}
			for (String attribute : List.of("src", "href", "poster")) {
				Uri uri = Uri.parse(element.attr(attribute));
				if (uri.isRelative() && uri.getAuthority() == null) {
					String path = uri.getPath();
					if (path != null && !path.startsWith("/")) {
						while (path.startsWith("./")) path = path.substring(2);
						addExportPath(paths, path, resources, originals, thumbnails);
					}
				}
			}
		}
		JSONObject plan = manifest != null ? manifest.optJSONObject("mediaSources") : null;
		if (plan != null) {
			for (var keys = plan.keys(); keys.hasNext();) {
				addExportPath(paths, keys.next(), resources, originals, thumbnails);
			}
		}
		JSONObject receipts = manifest != null ? manifest.optJSONObject("mediaBytes") : null;
		java.util.LinkedHashMap<String, Long> expected = new java.util.LinkedHashMap<>();
		for (String path : paths) {
			long size = receipts != null ? receipts.optLong(path, -1) : -1;
			if ((plan != null || receipts != null) && size <= 0) throw new IncompleteArchiveException();
			expected.put(path, size);
		}
		return expected;
	}

	private static void addExportPath(java.util.Set<String> paths, String path, String resources,
			boolean originals, boolean thumbnails) throws IOException {
		if (path == null) return;
		boolean selected = originals && path.startsWith(resources + "/" + DIRECTORY_FILES + "/")
				|| thumbnails && path.startsWith(resources + "/" + DIRECTORY_THUMBNAILS + "/");
		if (!selected) {
			String[] segments = path.split("/", -1);
			for (int i = 0; i + 1 < segments.length; i++) {
				if ((originals && DIRECTORY_FILES.equals(segments[i]))
						|| (thumbnails && DIRECTORY_THUMBNAILS.equals(segments[i]))) {
					throw new IOException("Cannot resolve archive attachment path");
				}
			}
			return;
		}
		if (!isSafePath(path) || path.split("/", -1).length != 3) throw new IOException("Invalid archive attachment path");
		paths.add(path);
	}

	private static boolean exportSizeMatches(long expected, long actual) {
		return actual > 0 && (expected < 0 || expected == actual);
	}

	private static byte[] readExportMetadata(InputStream input) throws IOException {
		return readExportMetadata(input, () -> true);
	}

	private static byte[] readExportMetadata(InputStream input, java.util.function.BooleanSupplier permitted)
			throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		byte[] buffer = new byte[32 * 1024];
		for (int count; (count = input.read(buffer)) != -1;) {
			checkExportPermitted(permitted);
			if (bytes.size() > 64 * 1024 * 1024 - count) throw new IOException("Archive metadata exceeds export limit");
			bytes.write(buffer, 0, count);
		}
		return bytes.toByteArray();
	}

	private static void validateExportZip(ArchiveWrite write, String archiveName, byte[] matchingHtml,
			byte[] matchingMetadata, java.security.MessageDigest digest,
			java.util.function.BooleanSupplier permitted) throws IOException {
		byte[] written = digest.digest();
		byte[] html = null, manifest = null;
		String htmlName = null;
		java.util.HashMap<String, Long> delivered = new java.util.HashMap<>();
		try (java.security.DigestInputStream raw = new java.security.DigestInputStream(write.staged(), digest);
				ZipInputStream input = new ZipInputStream(raw)) {
			ZipEntry entry;
			byte[] buffer = new byte[64 * 1024];
			while ((entry = input.getNextEntry()) != null) {
				String name = entry.getName();
				if (!isSafePath(name) || delivered.containsKey(name)) throw new IOException("Invalid exported archive entry");
				boolean canonicalHtml = (archiveName + ".html").equals(name) || (archiveName + ".htm").equals(name);
				String extension = StringUtils.getFileExtension(name);
				if (canonicalHtml || html == null && ("html".equalsIgnoreCase(extension) || "htm".equalsIgnoreCase(extension))) {
					html = readExportMetadata(input, permitted);
					htmlName = name;
					delivered.put(name, (long) html.length);
				} else if (name.equals("manifest.json")) {
					manifest = readExportMetadata(input, permitted);
					delivered.put(name, (long) manifest.length);
				} else {
					long size = 0;
					for (int count; (count = input.read(buffer)) != -1;) {
						checkExportPermitted(permitted);
						size += count;
					}
					delivered.put(name, size);
				}
			}
			while (raw.read(buffer) != -1) checkExportPermitted(permitted);
		}
		if (!java.security.MessageDigest.isEqual(written, digest.digest())) throw new IOException("Incomplete archive ZIP");
		if (html == null || html.length == 0) throw new IOException("Exported archive is missing HTML");
		if (matchingHtml != null && (!java.util.Arrays.equals(matchingHtml, html)
				|| matchingMetadata != null && !java.util.Arrays.equals(matchingMetadata, manifest))) {
			throw new IOException("Packed archive changed during export");
		}
		JSONObject metadata = parseExportManifest(manifest);
		if (matchingHtml != null && (metadata == null || !MANIFEST_SCHEMA.equals(metadata.optString("schema"))
				|| !archiveName.equals(metadata.optString("name")))) {
			throw new IOException("Packed archive identity changed during export");
		}
		if (metadata != null && !htmlName.equals(metadata.optString("html", htmlName))) {
			throw new IOException("Archive HTML does not match the manifest");
		}
		for (var entry : expectedExportMedia(archiveName, html, metadata).entrySet()) {
			if (!exportSizeMatches(entry.getValue(), delivered.getOrDefault(entry.getKey(), -1L))) {
				throw new IncompleteArchiveException();
			}
		}
	}

	private static long copyExportEntry(InputStream input, java.io.OutputStream output,
			java.util.function.BooleanSupplier permitted) throws IOException {
		byte[] buffer = new byte[64 * 1024];
		long size = 0;
		try {
			for (int count; (count = input.read(buffer)) != -1;) {
				checkExportPermitted(permitted);
				output.write(buffer, 0, count);
				size += count;
			}
		} finally { java.util.Arrays.fill(buffer, (byte) 0); }
		return size;
	}

	private static void checkExportPermitted(java.util.function.BooleanSupplier permitted) throws IOException {
		if (Thread.currentThread().isInterrupted() || !permitted.getAsBoolean()) throw new java.io.InterruptedIOException();
	}

	public static byte[] readHtml(Item item) throws IOException {
		InputStream htmlInput = open(item.htmlFile, item.htmlUri);
		if (htmlInput != null) {
			return readBytes(htmlInput);
		}
		return readZipHtml(item);
	}

	static byte[] readZipHtml(Item item) throws IOException {
		InputStream zipInput = open(item.zipFile, item.zipUri);
		if (zipInput != null) {
			try (InputStream input = openZipHtml(zipInput, item.name)) {
				if (input != null) {
					return readBytes(input);
				}
			}
		}
		throw new IOException("Archive HTML is missing");
	}

	public static JSONObject readManifest(Item item) {
		try {
			InputStream manifestInput = open(item.manifestFile, item.manifestUri);
			if (manifestInput != null) {
				return new JSONObject(new String(readBytes(manifestInput), StandardCharsets.UTF_8));
			}
		} catch (IOException | JSONException | SecurityException e) {
			// The packed copy can still have a readable manifest.
		}
		try {
			InputStream zipInput = open(item.zipFile, item.zipUri);
			if (zipInput != null) {
				try (InputStream input = openZipEntry(zipInput, "manifest.json")) {
					if (input != null) {
						return new JSONObject(new String(readBytes(input), StandardCharsets.UTF_8));
					}
				}
			}
		} catch (IOException | JSONException | SecurityException e) {
			// Old and third-party archives may not have a manifest.
		}
		return null;
	}

	private static String readManifestTitle(Item item) {
		JSONObject manifest = readManifest(item);
		if (manifest == null) {
			return null;
		}
		String title = manifest.optString("title", null);
		if (StringUtils.isEmpty(title)) {
			return null;
		}
		title = StringUtils.cutIfLongerToLine(title.replace('\r', ' ').replace('\n', ' '), 100, true);
		return StringUtils.nullIfEmpty(title);
	}

	public static boolean prefersAdaptiveView(Item item) {
		JSONObject manifest = readManifest(item);
		return manifest != null && MANIFEST_SCHEMA.equals(manifest.optString("schema"))
				&& manifest.optInt("format", 0) >= MANIFEST_FORMAT
				&& "adaptive".equals(manifest.optString("view"));
	}

	private static Item refreshArchiveSession(Item item) throws IOException {
		if (!VaultArchive.needsSessionRefresh(item.directory)) return item;
		Item current = RESOURCE_ITEMS.get(item.id);
		if (current != null && VaultArchive.sameProtectedProfile(item.directory, current.directory)) return current;
		current = findById(item.id);
		if (current == null || !VaultArchive.sameProtectedProfile(item.directory, current.directory)) {
			throw new IOException("Archive session unavailable");
		}
		RESOURCE_ITEMS.put(item.id, current);
		return current;
	}

	public static InputStream openResource(Item item, String path) throws IOException {
		if (!isSafePath(path)) {
			return null;
		}
		item = refreshArchiveSession(item);
		InputStream loose = openLooseResource(item, path);
		if (loose != null) return loose;
		InputStream zipInput = open(item.zipFile, item.zipUri);
		return zipInput != null ? openZipEntry(zipInput, path) : null;
	}

	private static InputStream openLooseResource(Item item, String path) throws IOException {
		if (item.htmlFile != null) {
			DataFile file = item.directory.getChild(path);
			if (file.exists() && !file.isDirectory()) {
				return file.openInputStream();
			}
		} else if (item.htmlUri != null && item.treeUri != null) {
			Uri uri = findDocument(item.treeUri, path);
			if (uri != null) {
				return MainApplication.getInstance().getContentResolver().openInputStream(uri);
			}
		}
		return null;
	}

	public static Uri createResourceUri(Item item, String path) {
		if (item == null || !isSafePath(path)) {
			return null;
		}
		String token = StringUtils.formatHex(Hasher.getInstanceSha256().calculate(item.id));
		RESOURCE_ITEMS.put(token, item);
		return new Uri.Builder().scheme(RESOURCE_SCHEME).authority(token)
				.encodedPath('/' + Uri.encode(path, "/")).build();
	}

	public static InputStream openResource(Uri uri) throws IOException {
		if (uri == null || !RESOURCE_SCHEME.equals(uri.getScheme())) {
			return null;
		}
		Item item = RESOURCE_ITEMS.get(uri.getHost());
		String path = uri.getPath();
		if (item == null || path == null || path.length() <= 1) {
			return null;
		}
		return uri.getBooleanQueryParameter("zipOnly", false) ? openZipResource(item, path.substring(1))
				: openResource(item, path.substring(1));
	}

	public static InputStream openZipResource(Item item, String path) throws IOException {
		if (item == null || !isSafePath(path)) return null;
		item = refreshArchiveSession(item);
		InputStream input = open(item.zipFile, item.zipUri);
		return input != null ? openZipEntry(input, path) : null;
	}

	private static InputStream open(DataFile file, Uri uri) throws IOException {
		if (file != null) {
			return file.openInputStream();
		}
		if (uri != null) {
			return MainApplication.getInstance().getContentResolver().openInputStream(uri);
		}
		return null;
	}

	private static boolean isSafePath(String path) {
		if (StringUtils.isEmpty(path) || path.startsWith("/") || path.contains("\\")) {
			return false;
		}
		for (String segment : path.split("/")) {
			if (!DataFile.isValidSegment(segment)) {
				return false;
			}
		}
		return true;
	}

	private static Uri findDocument(Uri treeUri, String path) {
		ContentResolver resolver = MainApplication.getInstance().getContentResolver();
		String parentId = DocumentsContract.getTreeDocumentId(treeUri);
		for (String segment : path.split("/")) {
			Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId);
			String[] projection = {DocumentsContract.Document.COLUMN_DOCUMENT_ID,
					DocumentsContract.Document.COLUMN_DISPLAY_NAME};
			String nextId = null;
			try (Cursor cursor = resolver.query(childrenUri, projection, null, null, null)) {
				if (cursor == null) {
					return null;
				}
				while (cursor.moveToNext()) {
					if (segment.equals(cursor.getString(1))) {
						nextId = cursor.getString(0);
						break;
					}
				}
			} catch (SecurityException e) {
				return null;
			}
			if (nextId == null) {
				return null;
			}
			parentId = nextId;
		}
		return DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId);
	}

	private static String queryDisplayName(ContentResolver resolver, Uri uri) {
		String[] projection = {DocumentsContract.Document.COLUMN_DISPLAY_NAME};
		try (Cursor cursor = resolver.query(uri, projection, null, null, null)) {
			return cursor != null && cursor.moveToFirst() ? cursor.getString(0) : null;
		} catch (SecurityException e) {
			return null;
		}
	}

	private static InputStream openZipEntry(InputStream source, String name) throws IOException {
		ZipInputStream input = new ZipInputStream(source);
		try {
			ZipEntry entry;
			while ((entry = input.getNextEntry()) != null) {
				if (!entry.isDirectory() && name.equals(entry.getName())) {
					return input;
				}
			}
		} catch (IOException e) {
			input.close();
			throw e;
		}
		input.close();
		return null;
	}

	private static InputStream openZipHtml(InputStream source, String archiveName) throws IOException {
		ZipInputStream input = new ZipInputStream(source);
		try {
			ZipEntry entry;
			while ((entry = input.getNextEntry()) != null) {
				if (!entry.isDirectory()) {
					String name = entry.getName();
					String extension = StringUtils.getFileExtension(name);
					if ((archiveName + ".html").equals(name) || (archiveName + ".htm").equals(name)
							|| "html".equalsIgnoreCase(extension) || "htm".equalsIgnoreCase(extension)) {
						return input;
					}
				}
			}
		} catch (IOException e) {
			input.close();
			throw e;
		}
		input.close();
		return null;
	}

	private static byte[] readBytes(InputStream input) throws IOException {
		try (InputStream closeable = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
			IOUtils.copyStream(closeable, output);
			return output.toByteArray();
		}
	}
}
