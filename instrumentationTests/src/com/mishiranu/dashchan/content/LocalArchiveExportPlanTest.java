package com.mishiranu.dashchan.content;

import static org.junit.Assert.*;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class LocalArchiveExportPlanTest {
	private static final byte[] HTML = ("<span data-file='saved/src/first.webp' data-thumbnail='saved/thumb/first.png'>"
			+ "</span><a href='saved/src/second.webp'>second</a><a href='saved/src/second.webp'>same file</a>")
			.getBytes(StandardCharsets.UTF_8);

	@Test public void anIncompleteReceiptListCannotDefineTheExpectedContent() throws Exception {
		JSONObject manifest = manifest(true, false);
		manifest.put("mediaBytes", new JSONObject().put("saved/src/first.webp", 10));
		assertThrows(LocalArchiveManager.IncompleteArchiveException.class,
				() -> LocalArchiveManager.expectedExportMedia("saved", HTML, manifest));

		manifest.getJSONObject("mediaBytes").put("saved/src/second.webp", 20);
		assertEquals(Map.of("saved/src/first.webp", 10L, "saved/src/second.webp", 20L),
				LocalArchiveManager.expectedExportMedia("renamed ZIP", HTML, manifest));
		manifest.put("mediaPending", true);
		assertThrows(LocalArchiveManager.IncompleteArchiveException.class,
				() -> LocalArchiveManager.expectedExportMedia("saved", HTML, manifest));
	}

	@Test public void followsExplicitTextOnlyAndThumbnailOnlySelections() throws Exception {
		JSONObject text = manifest(false, false).put("mediaBytes", new JSONObject());
		assertTrue(LocalArchiveManager.expectedExportMedia("saved", HTML, text).isEmpty());

		JSONObject thumbs = manifest(false, true).put("mediaBytes", new JSONObject().put("saved/thumb/first.png", 15));
		assertEquals(Map.of("saved/thumb/first.png", 15L), LocalArchiveManager.expectedExportMedia("saved", HTML, thumbs));

		assertEquals(Map.of("saved/src/first.webp", -1L, "saved/src/second.webp", -1L, "saved/thumb/first.png", -1L),
				LocalArchiveManager.expectedExportMedia("saved", HTML, null));
	}

	@Test public void resolvesLegacyRelativeLinksWithoutDecodingManifestNamesTwice() throws Exception {
		byte[] html = ("<img src='./saved/src/a%20%D0%B1.png?v=1#top'><a href='saved/src/first.webp'>x</a>"
				+ "<video poster='././saved/thumb/%D0%B2.png'>")
				.getBytes(StandardCharsets.UTF_8);
		assertEquals(Map.of("saved/src/a б.png", -1L, "saved/src/first.webp", -1L, "saved/thumb/в.png", -1L),
				LocalArchiveManager.expectedExportMedia("saved", html, null));
		assertThrows(java.io.IOException.class, () -> LocalArchiveManager.expectedExportMedia("saved",
				"<img src='./../saved/src/first.webp'>".getBytes(StandardCharsets.UTF_8), null));
	}

	@Test public void rejectsMissingDuplicateAndTruncatedPostRecords() throws Exception {
		JSONObject manifest = manifest(false, false).put("posts", 2);
		String begin = "<html><body><form id='delform'>";
		String first = "<span data-number='100'></span><div><a name='100'></a></div><div data-comment>one</div>";
		String second = "<span data-number='101' class='deleted'></span><div><a name='101'></a></div>"
				+ "<div data-comment>deleted</div>";
		String end = "</form></body></html>";
		assertTrue(LocalArchiveManager.expectedExportMedia("saved",
				(begin + first + second + end).getBytes(StandardCharsets.UTF_8), manifest).isEmpty());
		for (String incomplete : java.util.List.of(begin + first + end, begin + first + first + end,
				begin + first + second)) {
			assertThrows(LocalArchiveManager.IncompleteArchivePostsException.class,
					() -> LocalArchiveManager.expectedExportMedia("saved", incomplete.getBytes(StandardCharsets.UTF_8), manifest));
		}
	}

	private static JSONObject manifest(boolean files, boolean thumbnails) throws Exception {
		return new JSONObject().put("schema", LocalArchiveManager.MANIFEST_SCHEMA)
				.put("name", "saved").put("resources", "saved")
				.put("savedFiles", files).put("savedThumbnails", thumbnails);
	}
}
