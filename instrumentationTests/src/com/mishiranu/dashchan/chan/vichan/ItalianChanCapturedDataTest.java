package com.mishiranu.dashchan.chan.vichan;

import android.net.Uri;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import chan.content.Chan;
import chan.content.InvalidResponseException;
import chan.content.model.Board;
import chan.content.model.BoardCategory;
import chan.content.model.Post;
import chan.content.model.Posts;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ItalianChanCapturedDataTest {
	private static String asset(String file) throws Exception {
		try (InputStream input = InstrumentationRegistry.getInstrumentation().getContext().getAssets()
				.open("vichan/" + file)) {
			ByteArrayOutputStream output = new ByteArrayOutputStream();
			byte[] buffer = new byte[8192];
			int count;
			while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
			return new String(output.toByteArray(), StandardCharsets.UTF_8);
		}
	}

	private static ItalianChanLocator locator(String name) {
		return (ItalianChanLocator) Chan.get(name).locator;
	}

	@Test
	public void realBoardCategoriesAndTitles() throws Exception {
		JSONObject expected = new JSONObject(asset("boards.json"));
		for (String site : List.of("diochan", "vecchiochan")) {
			ItalianChanLocator locator = locator(site);
			List<BoardCategory> categories = ItalianChanPerformer.readBoardCategories(asset(site + "/home.html"),
					locator.buildPath(), locator);
			JSONObject groups = expected.getJSONObject(site).getJSONObject("groups");
			assertEquals(3, categories.size());
			int count = 0;
			for (BoardCategory category : categories) {
				JSONObject boards = groups.getJSONObject(category.getTitle());
				assertEquals(boards.length(), category.getBoards().length);
				for (Board board : category.getBoards()) {
					assertEquals(boards.getString(board.getBoardName()), board.getTitle());
					count++;
				}
			}
			assertEquals(site.equals("diochan") ? 13 : 11, count);
		}
	}

	@Test
	public void allCapturedCatalogAndPreviewCounters() throws Exception {
		for (String site : List.of("diochan", "vecchiochan")) {
			ItalianChanLocator locator = locator(site);
			String board = site.equals("diochan") ? "ck" : "t";
			JSONArray pages = new JSONArray(asset(site + "/catalog.json"));
			int count = 0;
			for (int i = 0; i < pages.length(); i++) {
				JSONArray entries = pages.getJSONObject(i).getJSONArray("threads");
				for (int j = 0; j < entries.length(); j++) {
					JSONObject op = entries.getJSONObject(j);
					Posts posts = VichanModelMapper.readCatalogEntry(op, locator, board, ItalianChanLocator::resolveMedia);
					assertCounts(op, posts);
					count++;
				}
			}
			assertEquals(100, count);
			count = 0;
			for (String page : List.of("0", "1", "9")) {
				JSONArray entries = new JSONObject(asset(site + "/" + page + ".json")).getJSONArray("threads");
				for (int i = 0; i < entries.length(); i++) {
					JSONArray preview = entries.getJSONObject(i).getJSONArray("posts");
					Posts posts = VichanModelMapper.readPreview(preview, locator, board, ItalianChanLocator::resolveMedia);
					assertCounts(preview.getJSONObject(0), posts);
					assertEquals(preview.length(), posts.getPosts().length);
					count++;
				}
			}
			assertEquals(30, count);
		}
	}

	private static void assertCounts(JSONObject op, Posts posts) throws JSONException {
		assertEquals("post " + op.getString("no"), op.getInt("replies") + 1, posts.getPostsCount());
		int files = posts.getPosts()[0].getAttachmentsCount() + op.optInt("images") + op.optInt("omitted_images");
		assertEquals("files for " + op.getString("no"), files == 0 ? -1 : files, posts.getFilesCount());
	}

	@Test
	public void fiveFullThreadsAndProtectionAgainstPartialResults() throws Exception {
		assertFull("diochan", "ck", "14969", 8, 3);
		assertFull("diochan", "ck", "14312", 60, 11);
		assertFull("vecchiochan", "t", "70", 145, 98);
		assertFull("vecchiochan", "t", "506", 8, 3);
		assertFull("vecchiochan", "t", "1725", 11, 3);
		ItalianChanLocator locator = locator("diochan");
		JSONArray scenarios = new JSONObject(asset("synthetic.json")).getJSONArray("cases");
		for (int i = 0; i < scenarios.length(); i++) {
			JSONObject scenario = scenarios.getJSONObject(i);
			String expected = scenario.getString("expected");
			JSONObject body = scenario.optJSONObject("body");
			if (body == null) continue;
			JSONArray entries = body.getJSONArray("posts");
			if (expected.startsWith("reject")) {
				assertThrows(scenario.getString("name"), JSONException.class,
						() -> VichanModelMapper.readFullThread(entries, locator, "ck", "14969", ItalianChanLocator::resolveMedia));
			} else {
				List<Post> posts = VichanModelMapper.readFullThread(entries, locator, "ck", "14969", ItalianChanLocator::resolveMedia);
				assertEquals(expected.equals("hold_for_confirmation"), VichanModelMapper.hasRegressedTail(posts, "14977"));
			}
		}
	}

	private static void assertFull(String site, String board, String thread, int expectedPosts, int expectedFiles)
			throws Exception {
		JSONArray input = new JSONObject(asset(site + "/" + thread + ".json")).getJSONArray("posts");
		List<Post> posts = VichanModelMapper.readFullThread(input, locator(site), board, thread, ItalianChanLocator::resolveMedia);
		assertEquals(expectedPosts, posts.size());
		assertEquals(expectedFiles, posts.stream().mapToInt(Post::getAttachmentsCount).sum());
	}

	@Test
	public void capturedMediaPathsAndUnknownSpoiler() throws Exception {
		for (String site : List.of("diochan", "vecchiochan")) {
			ItalianChanLocator locator = locator(site);
			String board = site.equals("diochan") ? "ck" : "t";
			JSONArray pairs = new JSONArray(asset(site + "/media_pairs.json"));
			for (int i = 0; i < pairs.length(); i++) {
				JSONObject pair = pairs.getJSONObject(i);
				VichanModelMapper.Media media = ItalianChanLocator.resolveMedia(locator, board, pair.getString("tim"),
						pair.getString("ext"), "", pair.optInt("tn_w") > 0 && pair.optInt("tn_h") > 0, false);
				assertNotNull(media);
				assertEquals(Uri.parse(pair.getString("source")).getPath(), media.file().getPath());
				assertNotNull(media.thumbnail());
				assertEquals(Uri.parse(pair.getString("observed_thumb")).getPath(), media.thumbnail().getPath());
			}
		}
		ItalianChanLocator locator = locator("vecchiochan");
		Uri base = locator.createThreadUri("t", "70");
		String html = "<div class='thread' id='thread_70'><div class='files'><a href='../../external/t/src/1.png'>"
				+ "<img class='post-image' src='../../external/t/thumb/1.png'></a></div></div>";
		VichanMediaIndex index = VichanMediaIndex.read(html, base, locator);
		assertFalse(index.resolve(locator, "t", "70", "external/t/src/1", ".png", "", true, false, false).spoiler());
		assertTrue(index.resolve(locator, "t", "71", "external/t/src/1", ".png", "", true, false, false).spoiler());
		assertTrue(index.resolve(locator, "t", "70", "external/t/src/1", ".png", "", true, true, true).spoiler());
	}

	@Test
	public void searchCanReturnStandaloneReplyAndEmbeddedVideoIsOnlyAUrl() throws Exception {
		ItalianChanLocator locator = locator("vecchiochan");
		List<Post> posts = VichanSearchParser.read(asset("vecchiochan/search.html"),
				locator.buildQuery("search.php", "search", "stampanti", "board", "t"), locator, "t");
		assertEquals("786", posts.get(0).getPostNumber());
		assertEquals("731", posts.get(0).getThreadNumber());
		assertEquals(1, posts.get(0).getAttachmentsCount());
		assertEquals("https://www.youtube.com/watch?v=TDkH3EbWTYc", VichanModelMapper.safeEmbeddedLink(
				"<iframe src='https://www.youtube-nocookie.com/embed/TDkH3EbWTYc'></iframe>"));
		assertNull(VichanModelMapper.safeEmbeddedLink("<iframe src='https://example.invalid/video'></iframe>"));
	}

	@Test
	public void confirmedVecchiochanFormFieldsAreSerializedWithoutSending() throws Exception {
		ItalianChanLocator locator = locator("vecchiochan");
		Uri base = locator.createThreadUri("t", "70");
		String html = asset("vecchiochan/form_reply.html");
		VecchiochanForms.Posting reply = VecchiochanForms.readPosting(html, base, locator, "t", "70");
		var fields = reply.fields("Anonimo", "", "old subject", "Example", "example", true);
		assertEquals("Nuova Risposta", fields.get("post"));
		assertEquals("70", fields.get("thread"));
		assertEquals("on", fields.get("spoiler"));
		assertFalse(fields.containsKey("subject"));
		assertEquals(List.of("file", "file2", "file3", "file4", "file5", "file6", "file7", "file8", "file9", "file10"),
				reply.fileFields(10));
		assertThrows(IllegalArgumentException.class, () -> reply.fileFields(11));
		VecchiochanForms.Posting op = VecchiochanForms.readPosting(asset("vecchiochan/form_op.html"),
				locator.createBoardUri("t", 0), locator, "t", null);
		var opFields = op.fields("Anonimo", "", "Example subject", "Example", "example", false);
		assertEquals("Nuovo Filo", opFields.get("post"));
		assertEquals("Example subject", opFields.get("subject"));
		assertFalse(opFields.containsKey("thread"));
		var delete = VecchiochanForms.readDelete(html, base, locator, "t", List.of("70"), "example", true);
		assertEquals("Elimina", delete.get("delete"));
		assertEquals("on", delete.get("delete_70"));
		assertEquals("on", delete.get("file"));
		assertThrows(InvalidResponseException.class, () -> VecchiochanForms.readPosting(html, base, locator, "t", "71"));
	}
}
