package com.mishiranu.dashchan.chan.arhivach;

import static org.junit.Assert.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import chan.content.Chan;
import chan.content.InvalidResponseException;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Legacy-format fixtures, with no live requests. */
@RunWith(AndroidJUnit4.class)
public class ArhivachTagSearchTest {
	@Test public void preservesAllDistinctChoicesAndTheirOrder() throws Exception {
		var tags = ArhivachChanPerformer.parseTagSuggestions(
				"({\"tags\":[{\"id\":12,\"title\":\"/b/\"},{\"id\":13,\"title\":\"/biz/\"},"
						+ "{\"id\":12,\"title\":\"Duplicate\"}]});");
		assertEquals(List.of(new ArhivachChanPerformer.Tag("12", "/b/"),
				new ArhivachChanPerformer.Tag("13", "/biz/")), tags);
		assertTrue(ArhivachChanPerformer.parseTagSuggestions("{\"tags\":[]}").isEmpty());
	}

	@Test public void taggedPageDoesNotChangeTheOrdinaryBoardUri() {
		ArhivachChanLocator locator = (ArhivachChanLocator) Chan.get("arhivach").locator;
		var uri = locator.createTaggedBoardUri(2, List.of("12", "13"));
		assertEquals("/index/50", uri.getPath());
		assertEquals("12,13", uri.getQueryParameter("tags"));
		assertEquals(locator.createBoardUri(null, 0), locator.createTaggedBoardUri(0, List.of()));
	}

	@Test(expected = InvalidResponseException.class)
	public void rejectsHtmlAndOtherNonTagResponses() throws Exception {
		ArhivachChanPerformer.parseTagSuggestions("<html>Unavailable</html>");
	}
}
