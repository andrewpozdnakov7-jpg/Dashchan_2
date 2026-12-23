package com.mishiranu.dashchan.content;

import static org.junit.Assert.*;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import chan.content.Chan;
import com.mishiranu.dashchan.content.model.GalleryItem;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Read-only browser snapshot and local URI contracts. Source fixtures, NOT RUN. */
@RunWith(AndroidJUnit4.class)
public class CachedMediaTest {
	private static File png(File directory, String name, long modified) throws IOException {
		File file = new File(directory, name);
		Bitmap image = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
		try (FileOutputStream output = new FileOutputStream(file)) { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, output)); }
		finally { image.recycle(); }
		assertTrue(file.setLastModified(modified)); return file;
	}
	@Test public void listsCompletedMediaNewestFirstWithoutTouchingOrCopyingFiles() throws Exception {
		Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
		File directory = new File(context.getCacheDir(), "cache-browser-fixture-" + UUID.randomUUID());
		assertTrue(directory.mkdir());
		try {
			String older = new String(new char[64]).replace('\0', 'a'), newer = new String(new char[64]).replace('\0', 'b');
			File old = png(directory, older, 1000000L), next = png(directory, newer, 2000000L);
			png(directory, older + ".part", 3000000L); png(directory, "unmanaged.png", 4000000L);
			new File(directory, new String(new char[64]).replace('\0', 'c')).mkdir();
			ArrayList<GalleryItem> items = CachedMedia.scan(directory, () -> false);
			assertEquals(2, items.size()); Chan chan = Chan.get(null);
			// A writer using the final hashed name is also excluded until the completed index accepts it.
			assertEquals(1, CachedMedia.scan(directory, () -> false, file -> !file.equals(next)).size());
			assertEquals(Uri.fromFile(next), items.get(0).getFileUri(chan));
			assertEquals(Uri.fromFile(old), items.get(1).getFileUri(chan));
			assertEquals(2000L, CachedMedia.lastAccessSeconds(items.get(0).getThumbnailUri(chan)));
			assertEquals(1000L, CachedMedia.lastAccessSeconds(items.get(1).getThumbnailUri(chan)));
			assertEquals(0L, CachedMedia.lastAccessSeconds(items.get(0).getFileUri(chan)));
			assertTrue(items.get(0).isImage(chan));
			assertEquals(next, CacheManager.getInstance().getMediaFile(items.get(0).getFileUri(chan), true));
			assertEquals(1000000L, old.lastModified()); assertEquals(2000000L, next.lastModified());
			assertEquals(5, directory.listFiles().length);
			assertTrue(next.delete()); // A vanished cached source remains local; it is not a URL to retry.
			assertEquals(next, CacheManager.getInstance().getMediaFile(items.get(0).getFileUri(chan), false));
			assertEquals(1, CachedMedia.scan(directory, () -> false).size());
			try { CachedMedia.scan(directory, () -> true); fail("Cancelled scan returned a partial gallery"); }
			catch (InterruptedException expected) {}
		} finally {
			File[] files = directory.listFiles(); if (files != null) for (File file : files) file.delete();
			directory.delete();
		}
	}
	@Test public void mediaHeadersDistinguishImagesVideosAndNonMedia() {
		assertEquals("gif", CachedMedia.extension(new byte[]{'G','I','F','8','9','a'}, 6));
		assertNull(CachedMedia.extension(new byte[]{'G','I','F','8','9','a'}, 3));
		assertEquals("mkv", CachedMedia.extension(new byte[]{0x1a,0x45,(byte)0xdf,(byte)0xa3}, 4));
		assertEquals("webm", CachedMedia.extension(new byte[]{0x1a,0x45,(byte)0xdf,(byte)0xa3,
				0x42,(byte)0x82,(byte)0x84,'w','e','b','m'}, 11));
		assertEquals("tiff", CachedMedia.extension(new byte[]{'I','I',42,0}, 4));
		assertEquals("avi", CachedMedia.extension(new byte[]{'R','I','F','F',0,0,0,0,'A','V','I',' '}, 12));
		for (String brand : new String[]{"isom", "mp42", "qt  ", "avif", "heic", "M4A "}) {
			byte[] header = ("0000ftyp" + brand).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
			String extension = CachedMedia.extension(header, header.length);
			if (brand.equals("qt  ")) assertEquals("mov", extension);
			else if (brand.equals("isom") || brand.equals("mp42")) assertEquals("mp4", extension);
			else if (brand.equals("avif") || brand.equals("heic")) assertEquals(brand, extension);
			else assertNull(extension);
		}
		byte[] html = "<html>not cached media</html>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
		assertNull(CachedMedia.extension(html, html.length));
	}

	@Test public void ownedOriginalReadChecksExactExpiryEvenBeforeDiskCleanup() throws Exception {
		CacheManager manager = CacheManager.getInstance();
		File directory = manager.getMediaDirectory();
		assertNotNull(directory);
		String name = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "");
		File file = new File(directory, name);
		Object owner = new Object();
		try {
			png(directory, name, System.currentTimeMillis());
			manager.retainMedia(owner, file);
			manager.handleDownloadedFile(file, true);
			long created = file.lastModified();
			DataRetention.Mode mode = DataRetention.Mode.FIVE_MINUTES;
			long boundary = created + mode.lifetimeMillis;
			assertTrue(manager.isOwnedMedia(file));
			assertTrue(manager.isMediaReadableAt(file, mode, boundary - 1));
			assertTrue(file.isFile());
			assertFalse(manager.isMediaReadableAt(file, mode, boundary));
			assertTrue(file.delete());
			assertFalse(manager.isMediaReadableAt(file, mode, boundary));
		} finally {
			file.delete();
			manager.handleDownloadedFile(file, false);
			manager.retainMedia(owner, null);
		}
	}

	@Test public void localThumbnailKeepsDateTypeAndSharedCacheIdentitySeparate() {
		Uri file = Uri.fromFile(new File("/cache/media/" + "a".repeat(64)));
		CachedMediaThumbnailIndex.Link link = CachedMediaThumbnailIndex.Link.parse("dvach", "b".repeat(64));
		Uri original = CachedMedia.thumbnailUri(file, 1000000L, 123L, true, null);
		Uri shared = CachedMedia.thumbnailUri(file, 1000000L, 123L, true, link);
		assertTrue(CachedMedia.isVideoThumbnail(shared));
		assertEquals(1000L, CachedMedia.lastAccessSeconds(shared));
		assertEquals(link, CachedMedia.sharedThumbnail(shared));
		assertEquals("a".repeat(64), CachedMedia.originalMediaKey(shared));
		assertNull(CachedMedia.sharedThumbnail(original));
		assertEquals(CacheManager.getInstance().getCachedFileKey(original),
				CacheManager.getInstance().getCachedFileKey(shared));
		assertNull(CachedMediaThumbnailIndex.Link.parse("bad\nname", "b".repeat(64)));
		assertNull(CachedMediaThumbnailIndex.Link.parse("dvach", "../wrong"));
	}
}
