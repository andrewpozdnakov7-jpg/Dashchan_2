package com.mishiranu.dashchan.content;

import android.net.Uri;
import android.util.AtomicFile;
import chan.content.Chan;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/** Local, bounded index of original cache keys and their existing thread thumbnail keys. */
public final class CachedMediaThumbnailIndex {
	private static final int MAX_LINKS = 16_384;
	private static final long MAX_BYTES = 5L * 1024 * 1024;
	private static final Pattern HASH = Pattern.compile("[a-f0-9]{64}");
	private static final Pattern CHAN = Pattern.compile("[A-Za-z0-9._-]{1,128}");
	private static final Object LOCK = new Object();
	private static final Object IO_LOCK = new Object();
	private static final LinkedHashMap<String, Link> links = new LinkedHashMap<>(16, .75f, true);
	private static boolean loaded, saveScheduled;
	private static volatile long generation;

	record Link(String chanName, String thumbnailKey) {
		static Link parse(String chanName, String thumbnailKey) {
			return chanName != null && CHAN.matcher(chanName).matches()
					&& thumbnailKey != null && HASH.matcher(thumbnailKey).matches() ? new Link(chanName, thumbnailKey) : null;
		}
	}

	private CachedMediaThumbnailIndex() {}

	public static long generation() { return generation; }

	private static AtomicFile indexFile() {
		return new AtomicFile(new File(MainApplication.getInstance().getCacheDir(), "media-thumbnail-links-v1"));
	}

	private static boolean isWeb(Uri uri) {
		return uri != null && ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()));
	}

	public static void remember(Chan chan, Uri media, Uri thumbnail, String thumbnailKey) {
		if (!Preferences.isCachedMediaGalleryEnabled()
				|| DataRetention.get(DataRetention.Category.MEDIA_THUMBNAILS) != DataRetention.Mode.DEFAULT
				|| !isWeb(media) || !isWeb(thumbnail)) return;
		Link link = Link.parse(chan.name, thumbnailKey);
		if (link == null) return;
		String mediaKey = CacheManager.getInstance().getCachedFileKey(media);
		if (mediaKey == null || !HASH.matcher(mediaKey).matches()) return;
		synchronized (LOCK) {
			if (Objects.equals(links.get(mediaKey), link)) return;
			links.put(mediaKey, link);
			trim(links);
			if (!saveScheduled) {
				saveScheduled = true;
				ConcurrentUtils.HANDLER.postDelayed(() -> ConcurrentUtils.PARALLEL_EXECUTOR.execute(
						CachedMediaThumbnailIndex::save), 1500L);
			}
		}
	}

	private static void trim(LinkedHashMap<String, Link> map) {
		while (map.size() > MAX_LINKS) map.remove(map.keySet().iterator().next());
	}

	/** Load in a worker. Merge links recorded during initial reading without losing them. */
	private static void ensureLoaded() {
		synchronized (IO_LOCK) {
			synchronized (LOCK) { if (loaded) return; }
			LinkedHashMap<String, Link> saved = new LinkedHashMap<>(16, .75f, true);
			AtomicFile file = indexFile();
			if (file.getBaseFile().length() <= MAX_BYTES) {
				try (BufferedReader reader = new BufferedReader(new InputStreamReader(file.openRead(), StandardCharsets.UTF_8))) {
					String line;
					while ((line = reader.readLine()) != null) {
						String[] fields = line.split("\t", -1);
						if (fields.length == 3 && HASH.matcher(fields[0]).matches()) {
							Link link = Link.parse(fields[1], fields[2]);
							if (link != null) saved.put(fields[0], link);
						}
						trim(saved);
					}
				} catch (FileNotFoundException ignored) {
				} catch (IOException ignored) { saved.clear(); }
			}
			synchronized (LOCK) {
				saved.putAll(links);
				trim(saved);
				links.clear();
				links.putAll(saved);
				loaded = true;
			}
		}
	}

	static Map<String, Link> snapshot() {
		if (DataRetention.get(DataRetention.Category.MEDIA_THUMBNAILS) != DataRetention.Mode.DEFAULT) {
			return java.util.Collections.emptyMap();
		}
		ensureLoaded();
		HashMap<String, Link> result;
		synchronized (LOCK) {
			result = new HashMap<>(links);
		}
		// A shared placeholder may appear on several attachments. Never treat it as a unique preview.
		HashSet<String> seen = new HashSet<>(), ambiguous = new HashSet<>();
		for (Link link : result.values()) {
			if (!seen.add(link.thumbnailKey())) ambiguous.add(link.thumbnailKey());
		}
		result.values().removeIf(link -> ambiguous.contains(link.thumbnailKey()));
		return result;
	}

	private static void save() {
		if (com.mishiranu.dashchan.content.security.ProfileVault.enabled()) {
			synchronized (LOCK) { saveScheduled = false; }
			return;
		}
		synchronized (IO_LOCK) {
			if (DataRetention.get(DataRetention.Category.MEDIA_THUMBNAILS) != DataRetention.Mode.DEFAULT) {
				synchronized (LOCK) { saveScheduled = false; }
				return;
			}
			ensureLoaded();
			Map<String, Link> copy;
			synchronized (LOCK) {
				copy = new LinkedHashMap<>(links);
				saveScheduled = false;
			}
			if (DataRetention.get(DataRetention.Category.MEDIA_THUMBNAILS) != DataRetention.Mode.DEFAULT) return;
			AtomicFile file = indexFile();
			FileOutputStream stream = null;
			try {
				stream = file.startWrite();
				BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(stream, StandardCharsets.UTF_8));
				for (Map.Entry<String, Link> entry : copy.entrySet()) {
					Link link = entry.getValue();
					writer.write(entry.getKey() + "\t" + link.chanName() + "\t" + link.thumbnailKey());
					writer.newLine();
				}
				writer.flush();
				if (DataRetention.get(DataRetention.Category.MEDIA_THUMBNAILS) == DataRetention.Mode.DEFAULT) {
					file.finishWrite(stream);
				} else file.failWrite(stream);
			} catch (IOException e) {
				if (stream != null) file.failWrite(stream);
			}
		}
	}

	static boolean clear() {
		synchronized (IO_LOCK) {
			synchronized (LOCK) {
				links.clear();
				loaded = true;
				generation++;
			}
			AtomicFile file = indexFile();
			file.delete();
			File base = file.getBaseFile();
			return !base.exists() && !new File(base.getPath() + ".bak").exists()
					&& !new File(base.getPath() + ".new").exists();
		}
	}
}
