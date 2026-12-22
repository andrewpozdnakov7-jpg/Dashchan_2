package com.mishiranu.dashchan.chan.arhivach;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import chan.content.Chan;
import chan.content.model.Post;
import chan.text.ParseException;
import com.mishiranu.dashchan.content.model.AttachmentItem;
import com.mishiranu.dashchan.content.model.GalleryItem;
import com.mishiranu.dashchan.content.model.PostItem;
import com.mishiranu.dashchan.content.model.PostNumber;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Local fixtures only. Does not request live content or change any account settings. */
@RunWith(AndroidJUnit4.class)
public class ArhivachDeletedImagesTest {
	private static final String THREAD = "1483107";
	private static final String FILE = "<div class=\"post_image_block\"><a class=\"expand_image\" "
			+ "onclick=\"expand('/src/cat.jpg')\"><img src=\"/thumb/cat.jpg\"></a></div>";
	private static final String OP = post("10", false, FILE, "OP");

	private static String post(String number, boolean deleted, String media, String comment) {
		return "<div class=\"post" + (deleted ? " post_deleted" : "") + "\""
				+ (number != null ? " postid=\"" + number + "\"" : "") + ">" + media
				+ "<div class=\"post_comment_body\">" + comment + "</div></div>";
	}

	private static Post[] parse(String body, boolean all) throws Exception {
		ArhivachPostsParser parser = new ArhivachPostsParser(Chan.get("arhivach").performer, THREAD);
		ByteArrayInputStream input = new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
		return (all ? parser.convertAllImages(input) : parser.convert(input)).getPosts();
	}

	@Test public void ordinaryReadDoesNotPersistDeletedFiles() throws Exception {
		ArhivachChanLocator locator = (ArhivachChanLocator) Chan.get("arhivach").locator;
		assertEquals("/thread/1483107/allimages/", locator.createAllImagesUri(THREAD).getPath());
		assertEquals("/thread/1483107", locator.createThreadUri(null, THREAD).getPath());
		Post[] normal = parse(OP + post("11", true, FILE, "hidden")
				+ post("12", true, "", "text") + post("13", false, FILE, "live"), false);
		assertEquals(4, normal.length);
		assertEquals(1, normal[0].getAttachmentsCount());
		assertEquals(0, normal[1].getAttachmentsCount());
		var deleted = normal[1].build();
		assertTrue(deleted.isArhivachDeleted());
		assertTrue(deleted.hasArhivachHiddenMedia());
		assertFalse(deleted.deleted);
		assertFalse(normal[2].build().hasArhivachHiddenMedia());
		assertFalse(normal[3].build().isArhivachDeleted());
		assertEquals(1, normal[3].getAttachmentsCount());
	}

	@Test public void revealAndRemoveKeepOrdinaryGalleryAndPostUnchanged() throws Exception {
		Chan chan = Chan.get("arhivach");
		Post[] normal = parse(OP + post("11", true, "", "cat"), false);
		Post[] all = parse(OP + post("11", true, FILE, "cat"), true);
		var media = ArhivachChanPerformer.selectDeletedImages(all);
		assertEquals(1, media.size());
		var base = normal[1].build();
		var extra = media.get(base.number);
		assertTrue(ArhivachChanPerformer.matchesDeletedImagePost(base, extra));
		var op = normal[0].build();
		PostItem first = PostItem.createPost(op, chan, null, THREAD, op.number);
		PostItem item = PostItem.createPost(base, chan, null, THREAD, op.number);
		GalleryItem.Set gallery = new GalleryItem.Set(true);
		gallery.put(op.number, first.getAttachmentItems());
		assertEquals(-1, gallery.findIndex(item));
		gallery.put(base.number, AttachmentItem.obtain(item, extra, chan.locator));
		assertEquals(1, gallery.findIndex(item));
		gallery.remove(base.number);
		assertEquals(-1, gallery.findIndex(item));
		assertEquals(0, gallery.findIndex(first));
		assertFalse(item.hasAttachments());
	}

	@Test public void skipDuplicateNumbersAndShiftedSyntheticRows() throws Exception {
		String row = post("11", true, FILE, "cat");
		assertTrue(ArhivachChanPerformer.selectDeletedImages(parse(OP + row + row, true)).isEmpty());
		var base = parse(OP + post(null, true, "", "cat"), false)[1].build();
		var shifted = parse(OP + post(null, true, FILE, "other"), true)[1].build();
		assertEquals(new PostNumber(10, 1), base.number);
		assertFalse(ArhivachChanPerformer.matchesDeletedImagePost(base, shifted));
	}

	@Test public void oldCacheRequiresIndependentMatch() throws Exception {
		var extra = parse(OP + post("11", true, FILE, "cat"), true)[1].build();
		var old = parse(OP + post("11", false, "", "cat"), false)[1].build();
		var other = parse(OP + post("11", false, "", "dog"), false)[1].build();
		assertTrue(ArhivachChanPerformer.matchesDeletedImagePost(old, extra));
		assertFalse(ArhivachChanPerformer.matchesDeletedImagePost(other, extra));
	}

	@Test(expected = ParseException.class) public void rejectNonThreadResponse() throws Exception {
		ArhivachChanPerformer.selectDeletedImages(parse("<html>Unavailable</html>", true));
	}
}
