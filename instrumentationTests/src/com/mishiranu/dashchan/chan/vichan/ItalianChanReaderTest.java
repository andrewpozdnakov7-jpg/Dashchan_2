package com.mishiranu.dashchan.chan.vichan;

import android.net.Uri;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import chan.content.Chan;
import chan.content.model.BoardCategory;
import chan.content.model.Posts;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class ItalianChanReaderTest {
	private static ItalianChanLocator locator(String name) {
		return (ItalianChanLocator) Chan.get(name).locator;
	}

	@Test
	public void boardCategoriesPreferBoardListOverNavigation() {
		ItalianChanLocator locator = locator("diochan");
		String html = """
				<nav><a href="/ck/" title="ck">ck</a></nav>
				<h2>SFW</h2><ul><li><a href="/ck/">/ck/</a> - Cucina</li></ul>
				<h2>Utils</h2><a href="/sug/">/sug/ - Suggerimenti</a>
				<a href="/regole.html" title="Regole">Regole</a>
				<a href="//vecchiochan.com/t/" title="External">/t/</a>
				""";
		List<BoardCategory> categories = ItalianChanPerformer.readBoardCategories(html, locator.buildPath(), locator);
		assertEquals(2, categories.size());
		assertEquals("SFW", categories.get(0).getTitle());
		assertEquals("Cucina", categories.get(0).getBoards()[0].getTitle());
		assertEquals("Utils", categories.get(1).getTitle());
		assertEquals("sug", categories.get(1).getBoards()[0].getBoardName());
	}

	@Test
	public void previewIncludesOmittedRepliesAndAllVisibleAttachments() throws JSONException {
		ItalianChanLocator locator = locator("vecchiochan");
		JSONObject op = new JSONObject("""
				{"no":100,"resto":0,"tim":"1-0","ext":".png","omitted_posts":4,"omitted_images":3}
				""");
		JSONObject reply = new JSONObject("""
				{"no":101,"resto":100,"tim":"2-0","ext":".png",
				"extra_files":[{"tim":"2-1","ext":".jpg"}]}
				""");
		Posts preview = VichanModelMapper.readPreview(new JSONArray().put(op).put(reply), locator, "t",
				ItalianChanLocator::resolveMedia);
		assertEquals(6, preview.getPostsCount());
		assertEquals(6, preview.getFilesCount());
		assertEquals(2, preview.getPosts()[1].getAttachmentsCount());
	}

	@Test
	public void catalogIncludesOmittedReplyImages() throws JSONException {
		ItalianChanLocator locator = locator("vecchiochan");
		JSONObject op = new JSONObject("""
				{"no":100,"resto":0,"tim":"1","ext":".png","replies":4,"images":6,"omitted_images":3}
				""");
		Posts preview = VichanModelMapper.readCatalogEntry(op, locator, "t", ItalianChanLocator::resolveMedia);
		assertEquals(5, preview.getPostsCount());
		assertEquals(10, preview.getFilesCount());
	}

	@Test
	public void explicitThumbnailAndSpoilerUseDifferentPaths() {
		ItalianChanLocator locator = locator("diochan");
		VichanModelMapper.Media media = ItalianChanLocator.resolveMedia(locator, "ck", "12-1", ".jpeg",
				"12-1.jpg", true, false);
		assertEquals("/ck/src/12-1.jpeg", media.file().getPath());
		assertEquals("/ck/thumb/12-1.jpg", media.thumbnail().getPath());
		assertNull(ItalianChanLocator.resolveMedia(locator, "ck", "12-1", ".jpeg", "12-1.jpg", true, true).thumbnail());
	}

	@Test
	public void linksKeepTheirSiteAndThread() {
		ItalianChanLocator locator = locator("vecchiochan");
		Uri link = Uri.parse("https://vecchiochan.com/t/res/123+50.html#q456");
		assertTrue(locator.isThreadUri(link));
		assertEquals("123", locator.getThreadNumber(link));
		assertEquals("456", locator.getPostNumber(link));
		assertFalse(locator.isBoardUri(Uri.parse("//diochan.com/ck/")));
		assertFalse(locator.isThreadUri(Uri.parse("//diochan.com/ck/res/123.html#456")));
	}

	@Test
	public void duplicatePostCannotReplaceCachedThread() throws JSONException {
		ItalianChanLocator locator = locator("vecchiochan");
		JSONArray posts = new JSONArray("[{\"no\":100,\"resto\":0},{\"no\":101,\"resto\":100},"
				+ "{\"no\":101,\"resto\":100}]");
		assertThrows(JSONException.class,
				() -> VichanModelMapper.readPosts(posts, locator, "t", "100", ItalianChanLocator::resolveMedia));
	}
}
