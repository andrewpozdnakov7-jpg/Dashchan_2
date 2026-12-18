package com.mishiranu.dashchan.ui.posting;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.MediaStore;
import androidx.core.content.ContextCompat;
import chan.content.Chan;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.CachedMedia;
import com.mishiranu.dashchan.media.compression.CompressionSettings;
import com.mishiranu.dashchan.util.MimeTypes;
import java.io.File;
import java.io.IOException;
import java.text.Collator;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class AttachmentGalleryMedia {
	private AttachmentGalleryMedia() {}

	record Item(Uri uri, String name, String albumId, String album, long added, boolean video, long duration,
			int width, int height, long sizeBytes, long modified, long revision, Uri cachedThumbnail) {
		Item(Uri uri, String name, String albumId, String album, long added, boolean video, long duration,
				int width, int height, long sizeBytes, long modified, long revision) {
			this(uri, name, albumId, album, added, video, duration, width, height, sizeBytes, modified, revision, null);
		}
	}

	static String cachedMime(String name, boolean video) {
		String mime = video ? CompressionSettings.videoMime(name) : null;
		return mime != null ? mime : MimeTypes.forExtension(StringUtils.getFileExtension(name));
	}

	static List<Item> readCached(Collection<String> mimeTypes, CancellationSignal cancellation)
			throws IOException, InterruptedException {
		List<Item> items = new ArrayList<>();
		Chan chan = Chan.getFallback();
		boolean offerConversion = canOfferVideoConversion(mimeTypes);
		for (var gallery : CachedMedia.scan(cancellation::isCanceled)) {
			cancellation.throwIfCanceled();
			Uri uri = gallery.getFileUri(chan);
			File file = CachedMedia.attachmentFile(uri);
			if (file == null) continue;
			String name = gallery.getFileName(chan);
			boolean video = gallery.isVideo(chan);
			String mime = cachedMime(name, video);
			if (mime == null || !allows(mimeTypes, mime, video) && !(video && offerConversion)) continue;
			long modified = file.lastModified();
			items.add(new Item(uri, name, null, null, modified / 1000, video, 0, gallery.width, gallery.height,
					file.length(), modified, 0, gallery.getThumbnailUri(chan)));
		}
		return items;
	}

	static final class Folder {
		final String key, name, parentKey;
		final List<Folder> children = new ArrayList<>();
		final List<Item> items = new ArrayList<>();

		Folder(String key, String name, String parentKey) {
			this.key = key;
			this.name = name;
			this.parentKey = parentKey;
		}
	}

	record Downloads(Folder root, Map<String, Folder> folders, List<Item> items) {
		Folder folder(String key) { return key == null ? root : folders.get(key); }
	}

	static boolean supports(Collection<String> mimeTypes, String group) {
		if (mimeTypes.isEmpty()) return true;
		for (String mimeType : mimeTypes) {
			String normalized = mimeType.toLowerCase(Locale.ROOT);
			if (normalized.equals("*/*") || normalized.startsWith(group + "/")) return true;
		}
		return false;
	}

	static boolean canOfferVideoConversion(Collection<String> mimeTypes) {
		return CompressionSettings.enabled() && CompressionSettings.preferredFormat(mimeTypes) != null;
	}

	static boolean allows(Collection<String> mimeTypes, String mimeType, boolean video) {
		if (mimeTypes.isEmpty()) return true;
		String group = video ? "video/*" : "image/*";
		for (String type : mimeTypes) {
			if (type.equals("*/*") || type.equalsIgnoreCase(group) || type.equalsIgnoreCase(mimeType)) return true;
		}
		return false;
	}

	static String[] permissions(boolean images, boolean videos) {
		if (Build.VERSION.SDK_INT < 33) return new String[] {Manifest.permission.READ_EXTERNAL_STORAGE};
		List<String> permissions = new ArrayList<>(3);
		if (images) permissions.add(Manifest.permission.READ_MEDIA_IMAGES);
		if (videos) permissions.add(Manifest.permission.READ_MEDIA_VIDEO);
		if (Build.VERSION.SDK_INT >= 34) permissions.add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
		return permissions.toArray(new String[0]);
	}

	static boolean hasFullAccess(Context context, boolean video) {
		return granted(context, Build.VERSION.SDK_INT < 33 ? Manifest.permission.READ_EXTERNAL_STORAGE
				: video ? Manifest.permission.READ_MEDIA_VIDEO : Manifest.permission.READ_MEDIA_IMAGES);
	}

	static boolean hasPartialAccess(Context context) {
		return Build.VERSION.SDK_INT >= 34 && granted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
	}

	private static boolean granted(Context context, String permission) {
		return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED;
	}

	static List<Item> read(Context context, Collection<String> mimeTypes, boolean images, boolean videos,
			CancellationSignal cancellation) {
		List<Item> items = new ArrayList<>();
		if (images) read(context.getContentResolver(), mimeTypes, false, cancellation, items);
		if (videos) read(context.getContentResolver(), mimeTypes, true, cancellation, items);
		items.sort(Comparator.comparingLong(Item::added)
				.thenComparingLong(item -> ContentUris.parseId(item.uri())).reversed());
		return items;
	}

	static Downloads readDownloads(Context context, Uri tree, Collection<String> mimeTypes,
			CancellationSignal cancellation) {
		ContentResolver resolver = context.getContentResolver();
		boolean offerVideoConversion = canOfferVideoConversion(mimeTypes);
		ArrayDeque<Folder> directories = new ArrayDeque<>();
		HashSet<String> visited = new HashSet<>();
		Map<String, Folder> folders = new HashMap<>();
		List<Item> items = new ArrayList<>();
		Folder root = new Folder(DocumentsContract.buildDocumentUriUsingTree(tree,
				DocumentsContract.getTreeDocumentId(tree)).toString(), null, null);
		directories.add(root);
		Comparator<Item> byDate = Comparator.comparingLong(Item::added).reversed().thenComparing(item -> item.uri().toString());
		Collator collator = Collator.getInstance();
		Comparator<Folder> byName = Comparator.comparing((Folder folder) -> folder.name, collator)
				.thenComparing(folder -> folder.key);
		String[] projection = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
				Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE};
		while (!directories.isEmpty()) {
			cancellation.throwIfCanceled();
			Folder folder = directories.removeFirst();
			if (!visited.add(folder.key)) continue;
			Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree,
					DocumentsContract.getDocumentId(Uri.parse(folder.key)));
			List<Folder> discovered = new ArrayList<>();
			try (Cursor cursor = resolver.query(children, projection, null, null, null, cancellation)) {
				if (cursor == null) {
					if (folder == root) throw new IllegalStateException("Downloads folder query failed");
					continue;
				}
				int sizeColumn = cursor.getColumnIndex(Document.COLUMN_SIZE);
				while (cursor.moveToNext()) {
					cancellation.throwIfCanceled();
					String id = cursor.getString(0);
					String mime = cursor.getString(2);
					if (id == null) continue;
					if (Document.MIME_TYPE_DIR.equals(mime)) {
						String name = cursor.getString(1);
						String key = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString();
						discovered.add(new Folder(key, name != null && !name.isEmpty() ? name : id, folder.key));
					} else {
						String name = cursor.getString(1);
						String inferredVideo = mime == null || mime.equals("application/octet-stream")
								? CompressionSettings.videoMime(name) : null;
						String type = inferredVideo != null ? inferredVideo : mime;
						boolean video = type != null && type.startsWith("video/");
						if (type != null && (video || type.startsWith("image/"))
								&& (video && offerVideoConversion || allows(mimeTypes, type, video))) {
							Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, id);
							long modified = cursor.getLong(3);
							folder.items.add(new Item(uri, name, null, null, modified / 1000,
									video, 0, 0, 0, readSize(cursor, sizeColumn), modified, 0));
						}
					}
				}
			} catch (IllegalArgumentException | SecurityException e) {
				if (folder == root) throw e;
				continue;
			}
			folders.put(folder.key, folder);
			if (folder.parentKey != null) folders.get(folder.parentKey).children.add(folder);
			folder.items.sort(byDate);
			items.addAll(folder.items);
			directories.addAll(discovered);
		}
		for (Folder folder : folders.values()) folder.children.sort(byName);
		items.sort(byDate);
		return new Downloads(root, folders, items);
	}

	static boolean isInDownloadsTree(Uri tree, Uri uri) {
		if (tree == null || !ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())
				|| !DocumentsContract.isTreeUri(uri)) return false;
		// The provider enforces that the document belongs to the granted tree when it is opened.
		return DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getDocumentId(uri)).equals(uri);
	}

	private static void read(ContentResolver resolver, Collection<String> mimeTypes, boolean video,
			CancellationSignal cancellation, List<Item> items) {
		boolean offerVideoConversion = video && canOfferVideoConversion(mimeTypes);
		Uri collection = video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
		String[] projection = video ? new String[] {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
				MediaStore.MediaColumns.BUCKET_ID, MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
				MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.MIME_TYPE, MediaStore.Video.VideoColumns.DURATION,
				MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT, MediaStore.MediaColumns.SIZE,
				MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.GENERATION_MODIFIED}
				: new String[] {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
						MediaStore.MediaColumns.BUCKET_ID, MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
						MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.MIME_TYPE,
						MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT, MediaStore.MediaColumns.SIZE,
						MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.GENERATION_MODIFIED};
		try (Cursor cursor = resolver.query(collection, projection, null, null, null, cancellation)) {
			if (cursor == null) return;
			int sizeColumn = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE);
			int modifiedColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED);
			int revisionColumn = cursor.getColumnIndex(MediaStore.MediaColumns.GENERATION_MODIFIED);
			while (cursor.moveToNext()) {
				cancellation.throwIfCanceled();
				String mimeType = cursor.getString(5);
				if (offerVideoConversion || allows(mimeTypes, mimeType, video)) {
					items.add(new Item(ContentUris.withAppendedId(collection, cursor.getLong(0)), cursor.getString(1),
							cursor.getString(2), cursor.getString(3), cursor.getLong(4), video, video ? cursor.getLong(6) : 0,
							cursor.getInt(video ? 7 : 6), cursor.getInt(video ? 8 : 7),
							readSize(cursor, sizeColumn), modifiedColumn >= 0 ? cursor.getLong(modifiedColumn) * 1000L : 0,
							revisionColumn >= 0 ? cursor.getLong(revisionColumn) : 0));
				}
			}
		} catch (SecurityException ignored) {
			// Media access can be revoked while switching back from system settings.
		}
	}

	private static long readSize(Cursor cursor, int column) {
		return column >= 0 && !cursor.isNull(column) ? cursor.getLong(column) : -1L;
	}
}
