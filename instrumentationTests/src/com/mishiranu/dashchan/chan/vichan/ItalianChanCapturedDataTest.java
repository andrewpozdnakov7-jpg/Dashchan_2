package com.mishiranu.dashchan.chan.vichan;

import android.net.Uri;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import chan.content.ApiException;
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
		var delete = VecchiochanForms.readDelete(html, base, locator, "t", "70", "example", true).fields();
		assertEquals("Elimina", delete.get("delete"));
		assertEquals("on", delete.get("delete_70"));
		assertEquals("on", delete.get("file"));
		assertThrows(InvalidResponseException.class, () -> VecchiochanForms.readPosting(html, base, locator, "t", "71"));
	}

	@Test
	public void diochanFormPreservesGeneratedFieldsAndUsesVichanFileNames() throws Exception {
		ItalianChanLocator locator = locator("diochan");
		String html = "<form name=\"post\" action=\"/post.php\" method=\"post\" enctype=\"multipart/form-data\">"
				+ "<input type=\"text\" name=\"message\" value=\"generated\">"
				+ "<input type=\"hidden\" name=\"thread\" value=\"70\">"
				+ "<input type=\"hidden\" name=\"board\" value=\"b\">"
				+ "<input type=\"hidden\" name=\"hash\" value=\"generated-hash\">"
				+ "<input type=\"text\" name=\"name\">"
				+ "<input type=\"text\" name=\"email\">"
				+ "<input type=\"checkbox\" name=\"spoiler\">"
				+ "<input type=\"submit\" name=\"post\" value=\"Rispondi\">"
				+ "<textarea name=\"body\" style=\"display:none\"></textarea>"
				+ "<input type=\"file\" name=\"file[]\">"
				+ "<input type=\"password\" name=\"password\">"
				+ "</form>";
		Uri base = locator.createThreadUri("b", "70");
		VecchiochanForms.Posting reply = VecchiochanForms.readPosting(html, base, locator, "b", "70");
		var fields = reply.fields("Anonimo", "", "ignored", "Example", "secret", true, false);
		assertEquals("generated", fields.get("message"));
		assertEquals("generated-hash", fields.get("hash"));
		assertEquals("Rispondi", fields.get("post"));
		assertEquals("on", fields.get("spoiler"));
		assertFalse(fields.containsKey("visitor_id"));
		assertEquals("1", fields.get("json_response"));
		assertFalse(fields.containsKey("subject"));
		assertEquals(List.of("file", "file2", "file3"), reply.fileFields(3));
		assertThrows(IllegalArgumentException.class, () -> reply.fileFields(4));
		assertEquals("sage", reply.fields("", "mail", "", "Example", "secret", false, true).get("email"));
	}

	@Test
	public void diochanNewThreadAllowsOneFileAndPreservesHiddenFields() throws Exception {
		ItalianChanLocator locator = locator("diochan");
		String html = "<form name=\"post\" action=\"/post.php\" method=\"post\" enctype=\"multipart/form-data\">"
				+ "<input type=\"hidden\" name=\"board\" value=\"b\">"
				+ "<input type=\"hidden\" name=\"hash\" value=\"generated-hash\">"
				+ "<input type=\"text\" name=\"user\" value=\"generated-user\">"
				+ "<input type=\"text\" name=\"name\">"
				+ "<input type=\"text\" name=\"email\">"
				+ "<input type=\"text\" name=\"subject\">"
				+ "<input type=\"submit\" name=\"post\" value=\"Nuovo Thread\">"
				+ "<textarea name=\"body\"></textarea>"
				+ "<input type=\"password\" name=\"password\">"
				+ "</form>";
		VecchiochanForms.Posting op = VecchiochanForms.readPosting(html,
				locator.createBoardUri("b", 0), locator, "b", null);
		var fields = op.fields("Anonimo", "", "Title", "Example", "secret", false, false);
		assertEquals("generated-user", fields.get("user"));
		assertEquals("generated-hash", fields.get("hash"));
		assertEquals("Title", fields.get("subject"));
		assertFalse(fields.containsKey("thread"));
		assertEquals(List.of("file"), op.fileFields(1));
		assertThrows(IllegalArgumentException.class, () -> op.fileFields(2));
	}

	@Test
	public void vecchiochanLiveFormPreservesGeneratedControls() throws Exception {
		ItalianChanLocator locator = locator("vecchiochan");
		String html = "<form name=\"post\" action=\"/post.php\" method=\"post\" enctype=\"multipart/form-data\">"
				+ "<input type=\"hidden\" name=\"search\" value=\"generated-search\">"
				+ "<input type=\"hidden\" name=\"thread\" value=\"1737\">"
				+ "<input type=\"hidden\" name=\"user\" value=\"62665\">"
				+ "<input type=\"hidden\" name=\"board\" value=\"t\">"
				+ "<input type=\"hidden\" name=\"lastname\" value=\"74426\">"
				+ "<input type=\"text\" name=\"name\">"
				+ "<textarea style=\"display:none\" name=\"q\"></textarea>"
				+ "<input type=\"text\" name=\"email\">"
				+ "<input type=\"submit\" name=\"post\" value=\"Nuova Risposta\">"
				+ "<input type=\"checkbox\" name=\"spoiler\">"
				+ "<textarea name=\"body\"></textarea>"
				+ "<input type=\"file\" name=\"file\">"
				+ "<input type=\"password\" name=\"password\">"
				+ "<input type=\"hidden\" name=\"hash\" value=\"generated-hash\">"
				+ "</form>";
		VecchiochanForms.Posting reply = VecchiochanForms.readPosting(html,
				locator.createThreadUri("t", "1737"), locator, "t", "1737");
		var fields = reply.fields("Anonimo", "", "", "Example", "secret", false, false);
		assertEquals("generated-search", fields.get("search"));
		assertEquals("62665", fields.get("user"));
		assertEquals("74426", fields.get("lastname"));
		assertEquals("generated-hash", fields.get("hash"));
		assertEquals("Nuova Risposta", fields.get("post"));
		assertFalse(fields.containsKey("visitor_id"));
	}

	@Test
	public void diochanPreservesVisitorIdFromTheForm() throws Exception {
		ItalianChanLocator locator = locator("diochan");
		String html = testPostingForm("<input type=\"hidden\" name=\"visitor_id\" value=\"from-form\">");
		var form = VecchiochanForms.readPosting(html, locator.createBoardUri("t", 0), locator, "t", null);
		assertEquals("from-form", form.fields("", "", "", "test", "", false).get("visitor_id"));
	}

	@Test
	public void detectsPostingCaptchaBeforeSending() throws Exception {
		ItalianChanLocator locator = locator("vecchiochan");
		for (String extra : List.of("<div class=\"g-recaptcha\"></div>",
				"<input type=\"hidden\" name=\"g-recaptcha-response\">",
				"<input type=\"hidden\" name=\"cf-turnstile-response\">",
				"<input name=\"CAPTCHA_TEXT\">")) {
			ApiException error = assertThrows(ApiException.class, () -> VecchiochanForms.readPosting(
					testPostingForm(extra), locator.createBoardUri("t", 0), locator, "t", null));
			assertEquals(ApiException.SEND_ERROR_CAPTCHA, error.getErrorType());
		}
	}

	@Test
	public void validatesDiochanFileRequirementAndVecchiochanLimits() throws Exception {
		ApiException missing = assertThrows(ApiException.class, () ->
				ItalianChanPerformer.validatePostingFiles(true, "ck", true, 0));
		assertEquals(ApiException.SEND_ERROR_EMPTY_FILE, missing.getErrorType());
		ItalianChanPerformer.validatePostingFiles(true, "ck", true, 1);
		ItalianChanPerformer.validatePostingFiles(true, "ck", false, 0);
		ItalianChanPerformer.validatePostingFiles(true, "ck", false, 3);
		ItalianChanPerformer.validatePostingFiles(true, "sug", true, 0);
		assertThrows(ApiException.class, () -> ItalianChanPerformer.validatePostingFiles(true, "sug", true, 1));
		ItalianChanPerformer.validatePostingFiles(false, "t", true, 10);
		assertThrows(ApiException.class, () -> ItalianChanPerformer.validatePostingFiles(false, "t", true, 11));
		var config = (ItalianChanConfiguration) Chan.get("vecchiochan").configuration;
		assertTrue(config.obtainPostingConfiguration("t", false).attachmentMimeTypes.contains("text/plain"));
		assertEquals(600, ItalianChanConfiguration.maxVideoSeconds(true));
		assertEquals(300, ItalianChanConfiguration.maxVideoSeconds(false));
	}

	@Test
	public void confirmsThreadAndPostInResolvedRedirect() throws Exception {
		ItalianChanLocator locator = locator("vecchiochan");
		Uri boardPage = locator.createBoardUri("t", 0);
		Uri threadPage = locator.createThreadUri("t", "73");
		JSONObject newThread = new JSONObject().put("id", 73).put("redirect", "res/73.html");
		var op = ItalianChanPerformer.parsePostingLocation(locator, boardPage, "t", null, newThread);
		assertEquals("73", op.thread());
		assertFalse(op.confirmOnThread());
		JSONObject reply = new JSONObject().put("id", 75).put("redirect", "73.html#75");
		var posted = ItalianChanPerformer.parsePostingLocation(locator, threadPage, "t", "73", reply);
		assertEquals("75", posted.post());
		assertFalse(posted.confirmOnThread());
		for (String wrong : List.of("/a/res/73.html#75", "/t/res/74.html#75", "/t/res/73.html#76",
				"https://example.org/t/res/73.html#75")) {
			reply.put("redirect", wrong);
			assertThrows(InvalidResponseException.class, () ->
					ItalianChanPerformer.parsePostingLocation(locator, threadPage, "t", "73", reply));
		}
		newThread.put("id", 74);
		assertThrows(InvalidResponseException.class, () ->
				ItalianChanPerformer.parsePostingLocation(locator, boardPage, "t", null, newThread));
		assertThrows(InvalidResponseException.class, () -> ItalianChanPerformer.parsePostingLocation(
				locator, boardPage, "t", null, new JSONObject()));
	}

	@Test
	public void checksReturnedPostWhenServerRedirectsToBoardIndex() throws Exception {
		ItalianChanLocator locator = locator("vecchiochan");
		Uri threadPage = locator.createThreadUri("t", "73");
		JSONObject reply = new JSONObject().put("id", 75).put("redirect", "/t/index.html");
		var location = ItalianChanPerformer.parsePostingLocation(locator, threadPage, "t", "73", reply);
		assertTrue(location.confirmOnThread());
		JSONObject result = new JSONObject("{\"posts\":[{\"no\":73},{\"no\":75,\"resto\":73}]}");
		assertTrue(ItalianChanPerformer.containsPostedMessage(result, location));
		assertFalse(ItalianChanPerformer.containsPostedMessage(
				new JSONObject("{\"posts\":[{\"no\":73},{\"no\":75,\"resto\":74}]}"), location));
		assertFalse(ItalianChanPerformer.containsPostedMessage(
				new JSONObject("{\"posts\":[{\"no\":73}]}"), location));
	}


	@Test
	public void diochanDeletionTargetsOnePostAndLeavesTheFileIndexEmpty() throws Exception {
		ItalianChanLocator locator = locator("diochan");
		Uri thread = locator.createThreadUri("b", "70");
		String html = "<form name=\"postcontrols\" action=\"/post.php\" method=\"post\">"
				+ "<input type=\"hidden\" name=\"board\" value=\"b\">"
				+ "<input type=\"checkbox\" name=\"delete_70\">"
				+ "<input type=\"checkbox\" name=\"delete_71\" value=\"on\">"
				+ "<input type=\"checkbox\" name=\"file\">"
				+ "<input type=\"password\" name=\"password\">"
				+ "<input type=\"hidden\" name=\"file_single\">"
				+ "<input type=\"submit\" name=\"delete\" value=\"Elimina\"></form>";
		var form = VecchiochanForms.readDelete(html, thread, locator, "b", "71", "my password", true);
		assertEquals("/post.php", form.action().getPath());
		assertEquals("b", form.fields().get("board"));
		assertEquals("on", form.fields().get("delete_71"));
		assertEquals("on", form.fields().get("file"));
		assertEquals("", form.fields().get("file_single"));
		assertEquals("my password", form.fields().get("password"));
		assertEquals("1", form.fields().get("json_response"));
		assertFalse(form.fields().containsKey("delete_70"));
		var postOnly = VecchiochanForms.readDelete(html, thread, locator, "b", "71", "my password", false);
		assertFalse(postOnly.fields().containsKey("file"));
		ApiException absent = assertThrows(ApiException.class, () ->
				VecchiochanForms.readDelete(html, thread, locator, "b", "72", "my password", false));
		assertEquals(ApiException.DELETE_ERROR_NOT_FOUND, absent.getErrorType());
		assertThrows(InvalidResponseException.class, () ->
				VecchiochanForms.readDelete(html, thread, locator, "v", "71", "my password", false));
		assertThrows(InvalidResponseException.class, () -> VecchiochanForms.readDelete(
				html.replace("/post.php", "https://example.org/post.php"), thread, locator, "b", "71",
				"my password", false));
	}

	@Test
	public void vichanDeleteRejectionAndConfirmationAreDifferent() throws Exception {
		assertTrue(VichanDeletion.acceptsBody("{\"success\":true}"));
		assertFalse(VichanDeletion.acceptsBody("{\"success\":false}"));
		assertFalse(VichanDeletion.acceptsBody("<html><body></body></html>"));
		for (String reply : List.of("{\"error\":\"Password non valida.\"}", "<h2>Invalid password.</h2>")) {
			ApiException failure = assertThrows(ApiException.class, () -> VichanDeletion.acceptsBody(reply));
			assertEquals(ApiException.DELETE_ERROR_PASSWORD, failure.getErrorType());
		}
		JSONObject removed = new JSONObject("{\"posts\":[{\"no\":70}]}");
		assertTrue(VichanDeletion.confirmsDeletion(removed, "70", "71", false));
		assertFalse(VichanDeletion.confirmsDeletion(removed, "70", "71", true));
		assertFalse(VichanDeletion.confirmsDeletion(removed, "71", "72", false));
		JSONObject attached = new JSONObject("{\"posts\":[{\"no\":70},{\"no\":71,\"resto\":70,"
				+ "\"filedeleted\":1,\"extra_files\":[{\"tim\":\"123\"}]}]}");
		assertFalse(VichanDeletion.confirmsDeletion(attached, "70", "71", true));
		JSONObject filesRemoved = new JSONObject("{\"posts\":[{\"no\":70},{\"no\":71,\"resto\":70,"
				+ "\"filedeleted\":1,\"tim\":\"123\"}]}");
		assertTrue(VichanDeletion.confirmsDeletion(filesRemoved, "70", "71", true));
		assertFalse(VichanDeletion.confirmsDeletion(filesRemoved, "70", "71", false));
	}

	private static String testPostingForm(String extra) {
		return "<form name=\"post\" action=\"/post.php\" method=\"post\" enctype=\"multipart/form-data\">"
				+ "<input type=\"hidden\" name=\"board\" value=\"t\">"
				+ "<input type=\"submit\" name=\"post\" value=\"Post\">"
				+ "<textarea name=\"body\"></textarea><input type=\"password\" name=\"password\">"
				+ extra + "</form>";
	}
}
