package com.mishiranu.dashchan.content;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.database.sqlite.SQLiteException;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import androidx.annotation.NonNull;
import chan.util.StringUtils;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.util.MimeTypes;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

public class FileProvider extends ContentProvider {
	private static final String AUTHORITY = BuildConfig.FILE_PROVIDER_AUTHORITY;
	private static final String PATH_UPDATES = "updates";
	private static final String PATH_SHARE = "share";
	private static final String PATH_SHARED_ATTACHMENT = "shared-attachment";
	private static final String PATH_CRASH_REPORT = "crash-report";
	private static final String PATH_DIAGNOSTIC_REPORT = "diagnostic-report";
	static final String GALLERY_SHARE_FILE_NAME_START = "gallery-share-";

	@Override
	public boolean onCreate() {
		return true;
	}

	public static File getUpdatesDirectory() {
		File directory = MainApplication.getInstance().getExternalCacheDir();
		if (directory == null) {
			return null;
		}
		directory = new File(directory, "updates");
		directory.mkdirs();
		return directory;
	}

	public static File getUpdatesFile(String name) {
		try {
			return name != null && name.indexOf('/') < 0
					? ProviderFileResolver.resolve(getUpdatesDirectory(), name) : null;
		} catch (IOException e) {
			return null;
		}
	}

	public static Uri convertUpdatesUri(Uri uri) {
		if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
			File file = new File(uri.getPath());
			try {
				String path = ProviderFileResolver.relativePath(getUpdatesDirectory(), file);
				if (path.indexOf('/') < 0) {
					return buildUri(PATH_UPDATES, path, null);
				}
			} catch (IOException e) {
				// Leave unsupported locations to the caller, as before.
			}
		}
		return uri;
	}

	private static Uri buildUri(String providerPath, String relativePath, String type) {
		Uri.Builder builder = new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(providerPath);
		for (String part : relativePath.split("/")) {
			// Encode each filename component, including spaces, #, % and non-ASCII text.
			builder.appendPath(part);
		}
		if (!StringUtils.isEmpty(type)) {
			builder.appendQueryParameter("type", type);
		}
		return builder.build();
	}

	static File shareRoot() {
		return com.mishiranu.dashchan.content.security.ProfileVault.enabled()
				? new File(com.mishiranu.dashchan.content.security.ProfileVault.directory(), "share")
				: MainApplication.getInstance().getExternalCacheDir();
	}
	public static Uri convertShareFile(File directory, File file, String type) {
		try {
			File root = shareRoot();
			if (root != null && directory != null && root.getCanonicalFile().equals(directory.getCanonicalFile())) {
				String path = ProviderFileResolver.relativePath(root, file);
				if (isShareFileName(path)) {
					return buildUri(PATH_SHARE, path, type);
				}
			}
		} catch (IOException e) {
			// No arbitrary caller-supplied directory is exposed by the provider.
		}
		return Uri.fromFile(file);
	}

	static File getSharedAttachmentDirectory() {
		if (com.mishiranu.dashchan.content.security.ProfileVault.enabled()) return new File(com.mishiranu.dashchan.content.security.ProfileVault.directory(), "shared-attachments");
		File cache = MainApplication.getInstance().getCacheDir();
		return cache != null ? new File(cache, "shared-attachments") : null;
	}

	static Uri sharedAttachmentUri(File file) throws IOException {
		String name = ProviderFileResolver.relativePath(getSharedAttachmentDirectory(), file);
		return isShareFileName(name) ? buildUri(PATH_SHARED_ATTACHMENT, name, null) : null;
	}

	static boolean isSharedAttachmentUri(Uri uri) {
		if (!"content".equals(uri.getScheme()) || !AUTHORITY.equals(uri.getAuthority())) return false;
		List<String> segments = uri.getPathSegments();
		if (segments.size() != 2 || !PATH_SHARED_ATTACHMENT.equals(segments.get(0))) return false;
		String name = segments.get(1);
		// Accept only a canonical URI for an actual file staged for sharing in the private cache.
		return buildUri(PATH_SHARED_ATTACHMENT, name, null).equals(uri) && resolveFile(uri) != null;
	}

	private static boolean isShareFileName(String name) {
		return name.startsWith(GALLERY_SHARE_FILE_NAME_START) && name.indexOf('/') < 0;
	}

	public static Uri diagnosticReportUri(String name) throws IOException {
		if (DiagnosticShareStore.resolve(name, false) == null) throw new IOException("Report export unavailable");
		return buildUri(PATH_DIAGNOSTIC_REPORT, name, null);
	}

	public static Uri crashReportUri(String name) throws IOException {
		if (com.mishiranu.dashchan.util.CrashReports.resolveShare(MainApplication.getInstance(), name) == null) {
			throw new IOException("Report export unavailable");
		}
		return buildUri(PATH_CRASH_REPORT, name, null);
	}

	private static List<String> getSegments(Uri uri) {
		if (!"content".equals(uri.getScheme()) || !AUTHORITY.equals(uri.getAuthority())) {
			throw new IllegalArgumentException("Unknown provider URI");
		}
		List<String> segments = uri.getPathSegments();
		if (segments.size() < 2) {
			throw new IllegalArgumentException("Missing provider path");
		}
		return segments;
	}

	private static File resolveFile(Uri uri) {
		List<String> segments = getSegments(uri);
		String path = String.join("/", segments.subList(1, segments.size()));
		try {
			switch (segments.get(0)) {
				case PATH_DIAGNOSTIC_REPORT: {
					return segments.size() == 2 ? DiagnosticShareStore.resolve(path, false) : null;
				}
				case PATH_CRASH_REPORT: {
					return segments.size() == 2 ? com.mishiranu.dashchan.util.CrashReports
							.resolveShare(MainApplication.getInstance(), path) : null;
				}
				case PATH_UPDATES: {
					return segments.size() == 2 ? getUpdatesFile(path) : null;
				}
				case PATH_SHARE: {
					return segments.size() == 2 && isShareFileName(path)
							? ProviderFileResolver.resolve(shareRoot(), path) : null;
				}
				case PATH_SHARED_ATTACHMENT: {
					return segments.size() == 2 && isShareFileName(path)
							? ProviderFileResolver.resolve(getSharedAttachmentDirectory(), path) : null;
				}
				default: throw new IllegalArgumentException("Unknown provider path");
			}
		} catch (IOException e) {
			return null;
		}
	}

	@Override
	public String getType(@NonNull Uri uri) {
		File file = resolveFile(uri);
		if (file == null) {
			return null;
		}
		if (PATH_UPDATES.equals(getSegments(uri).get(0))) {
			return "application/vnd.android.package-archive";
		}
		if (PATH_CRASH_REPORT.equals(getSegments(uri).get(0))
				|| PATH_DIAGNOSTIC_REPORT.equals(getSegments(uri).get(0))) return "text/plain";
		String type = uri.getQueryParameter("type");
		return !StringUtils.isEmpty(type) ? type
				: MimeTypes.forExtension(StringUtils.getFileExtension(file.getName()), "application/octet-stream");
	}

	@Override
	public ParcelFileDescriptor openFile(@NonNull Uri uri, @NonNull String mode) throws FileNotFoundException {
		if (!"r".equals(mode)) {
			throw new FileNotFoundException("Provider is read-only");
		}
		File file = resolveFile(uri);
		if (file == null) {
			throw new FileNotFoundException("Provider file is unavailable");
		}
		try {
			String route = getSegments(uri).get(0);
			if (PATH_SHARE.equals(route) || PATH_SHARED_ATTACHMENT.equals(route)) {
				long created = file.lastModified(), now = System.currentTimeMillis();
				if (created <= 0L || created > now || now - created >= 3600000L) {
					throw new FileNotFoundException("Share copy expired");
				}
			}
			return com.mishiranu.dashchan.content.security.VaultStreams.descriptor(file);
		} catch (IOException e) { throw new FileNotFoundException("File unavailable"); }
	}

	private static final String[] PROJECTION = {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};

	@Override
	public Cursor query(@NonNull Uri uri, String[] projection,
			String selection, String[] selectionArgs, String sortOrder) {
		File file = resolveFile(uri);
		if (projection == null) {
			projection = PROJECTION;
		}
		String[] columns = new String[projection.length];
		Object[] values = new Object[projection.length];
		int columnCount = 0;
		for (String column : projection) {
			switch (column) {
				case OpenableColumns.DISPLAY_NAME: {
					columns[columnCount] = OpenableColumns.DISPLAY_NAME;
					values[columnCount++] = file != null ? file.getName() : null;
					break;
				}
				case OpenableColumns.SIZE: {
					columns[columnCount] = OpenableColumns.SIZE;
					values[columnCount++] = file != null ? com.mishiranu.dashchan.content.security.VaultStreams.size(file) : null;
					break;
				}
			}
		}
		MatrixCursor cursor = new MatrixCursor(Arrays.copyOf(columns, columnCount), 1);
		if (file != null) {
			cursor.addRow(Arrays.copyOf(values, columnCount));
		}
		return cursor;
	}

	@Override
	public Uri insert(@NonNull Uri uri, ContentValues values) {
		throw new SQLiteException("Unsupported operation");
	}

	@Override
	public int update(@NonNull Uri uri, ContentValues values, String selection, String[] selectionArgs) {
		throw new SQLiteException("Unsupported operation");
	}

	@Override
	public int delete(@NonNull Uri uri, String selection, String[] selectionArgs) {
		throw new SQLiteException("Unsupported operation");
	}
}
