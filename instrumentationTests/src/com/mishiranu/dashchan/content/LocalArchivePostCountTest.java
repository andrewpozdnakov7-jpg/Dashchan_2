package com.mishiranu.dashchan.content;

import static org.junit.Assert.*;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class LocalArchivePostCountTest {
	private static byte[] onePost(String count) {
		return ("<html><body><div id='delform' data-posts='" + count + "' data-files='0'>"
				+ "<span data-number='100'></span><div><a name='100'></a></div>"
				+ "<div data-comment>one</div></div></body></html>").getBytes(StandardCharsets.UTF_8);
	}

	@Test public void htmlCountIsCheckedWithoutManifest() throws Exception {
		assertTrue(LocalArchiveManager.expectedExportMedia("saved", onePost("1"), null).isEmpty());
		for (String count : java.util.List.of("2", "0", "bad", "2147483648")) {
			assertThrows(LocalArchiveManager.IncompleteArchivePostsException.class,
					() -> LocalArchiveManager.expectedExportMedia("saved", onePost(count), null));
		}
	}

	@Test public void missingOrConflictingJsonCountCannotHideIncompleteHtml() throws Exception {
		JSONObject manifest = new JSONObject().put("schema", LocalArchiveManager.MANIFEST_SCHEMA)
				.put("name", "saved").put("resources", "saved");
		assertThrows(LocalArchiveManager.IncompleteArchivePostsException.class,
				() -> LocalArchiveManager.expectedExportMedia("saved", onePost("2"), manifest));
		manifest.put("posts", 1);
		assertThrows(LocalArchiveManager.IncompleteArchivePostsException.class,
				() -> LocalArchiveManager.expectedExportMedia("saved", onePost("2"), manifest));
		assertTrue(LocalArchiveManager.expectedExportMedia("saved", onePost("1"), manifest).isEmpty());
	}
}
