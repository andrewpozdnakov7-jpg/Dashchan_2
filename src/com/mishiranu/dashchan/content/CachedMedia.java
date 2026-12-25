package com.mishiranu.dashchan.content;

import com.mishiranu.dashchan.content.security.VaultStreams;
import com.mishiranu.dashchan.content.security.VaultCacheFiles;

import android.net.Uri;
import com.mishiranu.dashchan.C;
import com.mishiranu.dashchan.content.model.GalleryItem;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** Read-only snapshot of completed cached media. No URL reconstruction, downloads or LRU touches. */
public final class CachedMedia {
	private CachedMedia() {}
	private static final Pattern CACHE_NAME = Pattern.compile("[a-fA-F0-9]{64}");
	private static final Pattern SVG_HEADER = Pattern.compile("<svg(?:\\s|>)");
	private static final String THUMBNAIL_REVISION = "slooop-cache-local-";

	/** Run on a worker. Only small headers are read; no full-size pixels are allocated here. */
	public static ArrayList<GalleryItem> scan(BooleanSupplier cancelled) throws IOException, InterruptedException {
		CacheManager cache = CacheManager.getInstance();
		Map<String, CachedMediaThumbnailIndex.Link> links = Preferences.isCachedMediaGalleryEnabled()
				? CachedMediaThumbnailIndex.snapshot() : Collections.emptyMap();
		return scanFiles(cache.getCompletedMediaFiles(cancelled), cancelled,
				file -> cache.isCompletedMediaFile(file, file.length(), file.lastModified()), links);
	}
	/** Only files belonging to the completed media index are eligible for internal attachment import. */
	public static File attachmentFile(Uri uri) {
		if (uri == null || !"file".equals(uri.getScheme()) || uri.getAuthority() != null && !uri.getAuthority().isEmpty()
				|| uri.getFragment() != null || uri.getQuery() != null || uri.getPath() == null) return null;
		File path = new File(uri.getPath());
		if (!CACHE_NAME.matcher(path.getName()).matches()) return null;
		File file = VaultCacheFiles.wrap(path);
		return isCacheFile(file)
				&& CacheManager.getInstance().isCompletedMediaFile(file, file.length(), file.lastModified()) ? file : null;
	}

	private static boolean isCacheFile(File file) {
		return VaultCacheFiles.packed(file) ? file.isFile() : Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS);
	}

	public static GalleryItem describeAttachment(Uri uri) throws IOException {
		File file = attachmentFile(uri);
		if (file == null) return null;
		CacheManager cache = CacheManager.getInstance();
		try {
			var items = scanFiles(Collections.singletonList(file), () -> false,
					candidate -> cache.isCompletedMediaFile(candidate, candidate.length(), candidate.lastModified()), Collections.emptyMap());
			return items.isEmpty() ? null : items.get(0);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new java.io.InterruptedIOException();
		}
	}

	public static String sharedThumbnailKey(Uri thumbnail) {
		var link = sharedThumbnail(thumbnail);
		return link != null ? link.thumbnailKey() : originalMediaKey(thumbnail);
	}

	static ArrayList<GalleryItem> scan(File directory, BooleanSupplier cancelled) throws IOException, InterruptedException {
		return scan(directory, cancelled, file -> true);
	}
	static ArrayList<GalleryItem> scan(File directory, BooleanSupplier cancelled, Predicate<File> completed)
			throws IOException, InterruptedException {
		if (directory == null) throw new IOException("Media cache unavailable");
		return scan(Collections.singletonList(directory), cancelled, completed);
	}

	private static ArrayList<GalleryItem> scan(List<File> directories, BooleanSupplier cancelled,
			Predicate<File> completed) throws IOException, InterruptedException {
		ArrayList<File> files = new ArrayList<>();
		boolean inaccessible = false;
		boolean scanned = false;
		for (File directory : directories) {
			if (!directory.exists()) continue;
			File[] listed = directory.listFiles();
			if (listed != null) {
				Collections.addAll(files, listed);
				scanned = true;
			} else {
				inaccessible = true;
			}
		}
		if (inaccessible && !scanned) throw new IOException("Media cache cannot be listed");
		return scanFiles(files, cancelled, completed, Collections.emptyMap());
	}

	private record MediaFile(File file, long size, long modified) {}

	private static ArrayList<GalleryItem> scanFiles(List<File> files, BooleanSupplier cancelled,
			Predicate<File> completed, Map<String, CachedMediaThumbnailIndex.Link> links) throws InterruptedException {
		ArrayList<MediaFile> candidates = new ArrayList<>(files.size());
		for (File file : files) {
			if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new InterruptedException();
			if (CACHE_NAME.matcher(file.getName()).matches() && isCacheFile(file)) {
				candidates.add(new MediaFile(file, file.length(), file.lastModified()));
			}
		}
		candidates.sort(Comparator.comparingLong(MediaFile::modified).reversed()
				.thenComparing(candidate -> candidate.file().getName()));
		ArrayList<GalleryItem> result = new ArrayList<>();
		HashSet<String> added = new HashSet<>();
		byte[] header = new byte[4096];
		for (MediaFile candidate : candidates) {
			if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new InterruptedException();
			File file = candidate.file();
			long size = candidate.size(), modified = candidate.modified();
			if (size <= 0 || !completed.test(file)) continue;
			int length = 0;
			try (java.io.InputStream input = VaultStreams.read(file)) {
				while (length < header.length) {
					int count = input.read(header, length, header.length - length);
					if (count <= 0) break;
					length += count;
				}
			} catch (IOException ignored) { continue; } // Eviction can race this snapshot.
			String extension = extension(header, length);
			if (extension == null || !file.isFile() || file.length() != size || file.lastModified() != modified || !completed.test(file)) continue;
			if (!added.add(file.getName())) continue;
			boolean video = C.VIDEO_EXTENSIONS.contains(extension);
			Uri uri = Uri.fromFile(file);
			Uri thumbnail = thumbnailUri(uri, modified, size, video, links.get(file.getName()));
			size = VaultStreams.size(file);
			result.add(GalleryItem.fromRestoreDescriptor(uri.toString(), thumbnail.toString(),
					file.getName().substring(0, 12) + "." + extension, null, null, null, null,
					0, 0, size <= Integer.MAX_VALUE ? (int) size : 0));
		}
		return result;
	}

	public static boolean isVideoThumbnail(Uri uri) {
		if (!isCachedThumbnail(uri)) return false;
		return thumbnailRevision(uri).endsWith("-video");
	}

	static String thumbnailRevision(Uri uri) {
		String fragment = uri.getFragment();
		int separator = fragment.indexOf('|');
		return separator >= 0 ? fragment.substring(0, separator) : fragment;
	}

	static Uri thumbnailUri(Uri file, long modified, long size, boolean video, CachedMediaThumbnailIndex.Link link) {
		String fragment = THUMBNAIL_REVISION + modified + "-" + size + (video ? "-video" : "-image");
		if (link != null) fragment += "|" + link.chanName() + "|" + link.thumbnailKey();
		return file.buildUpon().fragment(fragment).build();
	}

	static CachedMediaThumbnailIndex.Link sharedThumbnail(Uri uri) {
		if (!isCachedThumbnail(uri)) return null;
		String[] fields = uri.getFragment().split("\\|", -1);
		return fields.length == 3 ? CachedMediaThumbnailIndex.Link.parse(fields[1], fields[2]) : null;
	}

	static String originalMediaKey(Uri uri) {
		String name = isCachedThumbnail(uri) ? uri.getLastPathSegment() : null;
		return name != null && CACHE_NAME.matcher(name).matches() ? name : null;
	}

	public static boolean isCachedThumbnail(Uri uri) {
		String fragment = uri != null && "file".equals(uri.getScheme()) ? uri.getFragment() : null;
		return fragment != null && fragment.startsWith(THUMBNAIL_REVISION);
	}

	/** The cache snapshot stores the timestamp in the thumbnail revision, which is also restored with the gallery. */
	public static long lastAccessSeconds(Uri uri) {
		String fragment = uri != null && "file".equals(uri.getScheme()) ? uri.getFragment() : null;
		if (fragment == null || !fragment.startsWith(THUMBNAIL_REVISION)) return 0;
		int start = THUMBNAIL_REVISION.length();
		int end = fragment.indexOf('-', start);
		if (end <= start) return 0;
		try { return Math.max(0, Long.parseLong(fragment.substring(start, end)) / 1000L); }
		catch (NumberFormatException e) { return 0; }
	}

	static String extension(byte[] data, int length) {
		if (length < 0 || length > data.length) return null;
		if (matches(data, length, 0, 0xff, 0xd8, 0xff)) return "jpg";
		if (matches(data, length, 0, 0x89, 'P', 'N', 'G', 13, 10, 26, 10)) return "png";
		if (matches(data, length, 0, 'G', 'I', 'F', '8') && length >= 6 &&
				(data[4] == '7' || data[4] == '9') && data[5] == 'a') return "gif";
		if (matches(data, length, 0, 'R', 'I', 'F', 'F') && matches(data, length, 8, 'W', 'E', 'B', 'P')) return "webp";
		if (matches(data, length, 0, 'R', 'I', 'F', 'F') && matches(data, length, 8, 'A', 'V', 'I', ' ')) return "avi";
		if (matches(data, length, 0, 'B', 'M')) return "bmp";
		if (matches(data, length, 0, 'I', 'I', 42, 0) || matches(data, length, 0, 'M', 'M', 0, 42)) return "tiff";
		if (matches(data, length, 0, 0x1a, 0x45, 0xdf, 0xa3)) {
			for (int i = 4; i + 7 <= length; i++) {
				if (matches(data, length, i, 0x42, 0x82, 0x84, 'w', 'e', 'b', 'm')) return "webm";
			}
			return "mkv";
		}
		if (length >= 12 && matches(data, length, 4, 'f', 't', 'y', 'p')) {
			String brand = new String(data, 8, 4, StandardCharsets.US_ASCII);
			if (brand.equals("qt  ")) return "mov";
			if (brand.equals("avif") || brand.equals("avis")) return "avif";
			if (brand.equals("heic") || brand.equals("heix") || brand.equals("hevc") || brand.equals("hevx")
					|| brand.equals("heim") || brand.equals("heis") || brand.equals("hevm") || brand.equals("hevs")) return "heic";
			if (brand.equals("mif1") || brand.equals("msf1")) return "heif";
			// Audio-only MP4 brands should not be classified as video.
			if (brand.startsWith("iso") || brand.equals("mp41") || brand.equals("mp42") ||
					brand.equals("avc1") || brand.equals("hvc1") || brand.equals("hev1") || brand.startsWith("3gp")) return "mp4";
			return null;
		}
		String xml = new String(data, 0, length, StandardCharsets.UTF_8).trim();
		if ((xml.startsWith("<") || xml.startsWith("\ufeff")) && SVG_HEADER.matcher(xml).find()) return "svg";
		return null;
	}
	private static boolean matches(byte[] data, int length, int offset, int... expected) {
		if (offset + expected.length > length) return false;
		for (int i = 0; i < expected.length; i++) if ((data[offset + i] & 255) != expected[i]) return false;
		return true;
	}
}
