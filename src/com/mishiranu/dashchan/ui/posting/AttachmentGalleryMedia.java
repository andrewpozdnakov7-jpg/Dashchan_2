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
import android.provider.MediaStore;
import androidx.core.content.ContextCompat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

final class AttachmentGalleryMedia {
	private AttachmentGalleryMedia() {}

	record Item(Uri uri, String name, String albumId, String album, long added, boolean video, long duration, int width, int height) {}

	static boolean supports(Collection<String> mimeTypes, String group) {
		if (mimeTypes.isEmpty()) return true;
		for (String mimeType : mimeTypes) {
			String normalized = mimeType.toLowerCase(Locale.ROOT);
			if (normalized.equals("*/*") || normalized.startsWith(group + "/")) return true;
		}
		return false;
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

	private static void read(ContentResolver resolver, Collection<String> mimeTypes, boolean video,
			CancellationSignal cancellation, List<Item> items) {
		Uri collection = video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
		String[] projection = video ? new String[] {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
				MediaStore.MediaColumns.BUCKET_ID, MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
				MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.MIME_TYPE, MediaStore.Video.VideoColumns.DURATION, MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT}
				: new String[] {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
						MediaStore.MediaColumns.BUCKET_ID, MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
						MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT};
		try (Cursor cursor = resolver.query(collection, projection, null, null, null, cancellation)) {
			while (cursor != null && cursor.moveToNext()) {
				cancellation.throwIfCanceled();
				String mimeType = cursor.getString(5);
				if (allows(mimeTypes, mimeType, video)) {
					items.add(new Item(ContentUris.withAppendedId(collection, cursor.getLong(0)), cursor.getString(1),
							cursor.getString(2), cursor.getString(3), cursor.getLong(4), video, video ? cursor.getLong(6) : 0,
							cursor.getInt(video ? 7 : 6), cursor.getInt(video ? 8 : 7)));
				}
			}
		} catch (SecurityException ignored) {
			// Media access can be revoked while switching back from system settings.
		}
	}
}
