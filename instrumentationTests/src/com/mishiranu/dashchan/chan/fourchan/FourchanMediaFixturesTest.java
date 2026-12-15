package com.mishiranu.dashchan.chan.fourchan;

import static org.junit.Assert.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import chan.content.Chan;
import chan.content.model.FileAttachment;
import chan.content.model.Post;
import chan.text.JsonSerial;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class FourchanMediaFixturesTest {
	private static FourchanChanLocator locator() {
		return (FourchanChanLocator) Chan.get("fourchan").locator;
	}

	private static Post parse(int deleted) throws Exception {
		String data = "{\"no\":42,\"resto\":0,\"tim\":9001,\"ext\":\".webm\",\"fsize\":120,"
				+ "\"spoiler\":1,\"filedeleted\":" + deleted + "}";
		try (JsonSerial.Reader reader = JsonSerial.reader(data.getBytes(StandardCharsets.UTF_8))) {
			return FourchanModelMapper.createPost(reader, locator(), "g", false, null);
		}
	}

	@Test public void deletedFileWinsOverThumbnailAndSpoiler() throws Exception {
		Post post = parse(0);
		assertEquals(1, post.getAttachmentsCount());
		assertTrue(((FileAttachment) post.getAttachmentAt(0)).isSpoiler());
		assertEquals(0, parse(1).getAttachmentsCount());
	}

	@Test public void numberedBoardLinkRoundTrips() {
		FourchanChanLocator locator = locator();
		assertEquals("/g/2", locator.createBoardUri("g", 1).getPath());
		assertTrue(locator.isBoardUri(locator.createBoardUri("g", 1)));
	}
}
