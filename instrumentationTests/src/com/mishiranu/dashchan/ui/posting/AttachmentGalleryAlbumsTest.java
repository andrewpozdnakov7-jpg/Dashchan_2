package com.mishiranu.dashchan.ui.posting;

import static org.junit.Assert.*;
import android.content.Context;
import android.net.Uri;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class AttachmentGalleryAlbumsTest {
	private static AttachmentGalleryMedia.Item item(int id, String bucket, boolean video) {
		Uri u = Uri.parse("content://media/external/" + (video ? "video" : "images") + "/media/" + id);
		return new AttachmentGalleryMedia.Item(u, "x", bucket, "Camera", 100 - id, video, 0, 0, 0, -1L, 0, 0);
	}
	@Test public void coversAndCountsUseOnlyTheAllowedSnapshotEvenWhenTwoBucketsHaveTheSameName() {
		Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
		var a = item(1, "7", false); var b = item(2, "42", true); var c1 = item(3, "7", true);
		var visible = List.of(a, b, c1);
		var downloads = List.of(item(4, "12", false));
		var albums = new AttachmentGalleryAlbums(c, visible, downloads);
		assertEquals(3, albums.get(null).count());
		assertEquals(downloads.get(0).uri(), albums.get(AttachmentGalleryAlbums.DOWNLOADS).cover().uri());
		assertEquals(b.uri(), albums.get(AttachmentGalleryAlbums.VIDEOS).cover().uri());
		assertEquals(List.of(b, c1), AttachmentGalleryAlbums.filter(visible, AttachmentGalleryAlbums.VIDEOS));
		assertEquals(List.of(a, c1), AttachmentGalleryAlbums.filter(visible, "bucket:7"));
		assertEquals(1, albums.get("bucket:42").count());
		var limited = new AttachmentGalleryAlbums(c, List.of(a), null);
		assertNull(limited.get(AttachmentGalleryAlbums.VIDEOS));
		assertNull(limited.get("bucket:42"));
		assertEquals(1, limited.get("bucket:7").count());
	}
	@Test public void cachedMediaIsAnIndependentOptionalAlbum() {
		Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
		var photo = item(1, "7", false);
		var cached = new AttachmentGalleryMedia.Item(Uri.parse("file:///cache/example"), "cached.mp4",
				null, null, 100, true, 0, 0, 0, 1024, 100000, 0, Uri.parse("file:///cache/example#revision"));
		var enabled = new AttachmentGalleryAlbums(c, List.of(photo), List.of(), true, List.of(cached));
		assertEquals(1, enabled.get(null).count());
		assertNull(enabled.get(AttachmentGalleryAlbums.VIDEOS));
		assertEquals(cached, enabled.get(AttachmentGalleryAlbums.CACHED_MEDIA).cover());
		assertEquals(1, enabled.get(AttachmentGalleryAlbums.CACHED_MEDIA).count());
		var unloaded = new AttachmentGalleryAlbums(c, List.of(photo), null, true, null);
		assertEquals(-1, unloaded.get(AttachmentGalleryAlbums.CACHED_MEDIA).count());
		var disabled = new AttachmentGalleryAlbums(c, List.of(photo), null, false, List.of(cached));
		assertNull(disabled.get(AttachmentGalleryAlbums.CACHED_MEDIA));
	}

}
