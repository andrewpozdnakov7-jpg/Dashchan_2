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
		return new AttachmentGalleryMedia.Item(u, "x", bucket, "Camera", 100 - id, video, 0, 0, 0, -1L);
	}
	@Test public void coversAndCountsUseOnlyTheAllowedSnapshotEvenWhenTwoBucketsHaveTheSameName() {
		Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
		var a = item(1, "7", false); var b = item(2, "42", true); var c1 = item(3, "7", true);
		var visible = List.of(a, b, c1);
		var downloads = List.of(item(4, "12", false));
		var albums = new AttachmentGalleryAlbums(c, visible, downloads);
		assertEquals(3, albums.get(null).count());
		assertEquals(downloads.get(0).uri(), albums.get(AttachmentGalleryAlbums.DOWNLOADS).cover());
		assertEquals(b.uri(), albums.get(AttachmentGalleryAlbums.VIDEOS).cover());
		assertEquals(List.of(b, c1), AttachmentGalleryAlbums.filter(visible, AttachmentGalleryAlbums.VIDEOS));
		assertEquals(List.of(a, c1), AttachmentGalleryAlbums.filter(visible, "bucket:7"));
		assertEquals(1, albums.get("bucket:42").count());
		var limited = new AttachmentGalleryAlbums(c, List.of(a), null);
		assertNull(limited.get(AttachmentGalleryAlbums.VIDEOS));
		assertNull(limited.get("bucket:42"));
		assertEquals(1, limited.get("bucket:7").count());
	}
}
