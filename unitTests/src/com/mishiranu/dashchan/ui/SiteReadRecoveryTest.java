package com.mishiranu.dashchan.ui;

import static org.junit.Assert.*;
import com.mishiranu.dashchan.chan.SiteAccess;
import com.mishiranu.dashchan.ui.navigator.Page;
import org.junit.Test;

public class SiteReadRecoveryTest {
	private static Page board(String site, String board) {
		return new Page(Page.Content.THREADS, site, board, null, null);
	}

	@Test public void onlySupportedSitesOfferReset() {
		for (String site : new String[] {"arhivach", "onechancaexp", "fourchan", "soyjak"}) {
			assertTrue(SiteAccess.supports(site));
		}
		assertFalse(SiteAccess.supports("onechan"));
		assertFalse(SiteAccess.supports("dvach"));
		assertFalse(SiteAccess.supports(null));
	}

	@Test public void differentPageOrOwnerCannotConsumeAppend() {
		var model = new SiteReadRecovery();
		var page = board("onechancaexp", "news/all");
		var request = model.start("first", page, 7, true);
		assertNotNull(request);
		assertSame(request, model.find(request.token()));
		assertNull(model.start("first", page, 7, true));
		assertTrue(model.complete(request));
		assertFalse(model.complete(request));
		model.cancel(request.token()); // destruction of the completed browser
		assertNull(model.consume(request.token(), "second", page));
		assertNull(model.consume(request.token(), "first", board("onechancaexp", "news")));
		assertNull(model.consume("old", "first", page));
		var result = model.consume(request.token(), "first", board("onechancaexp", "news/all"));
		assertSame(request, result);
		assertEquals(7, result.number());
		assertTrue(result.append());
		assertNull(model.consume(request.token(), "first", page));
	}

	@Test public void cancelledCallbackDoesNotCompleteNewRequest() {
		var model = new SiteReadRecovery();
		var page = new Page(Page.Content.POSTS, "fourchan", "g", "123", null);
		var old = model.start("owner", page, 0, false);
		model.cancel(old.token());
		var next = model.start("owner", page, 0, false);
		assertNotNull(next);
		assertFalse(model.complete(old));
		model.cancel(old.token());
		assertTrue(model.complete(next));
		assertNull(model.consume(next.token(), "owner", new Page(Page.Content.POSTS, "fourchan", "g", "124", null)));
		assertSame(next, model.consume(next.token(), "owner", page));
	}

	@Test public void resetInvalidatesPendingAndCompletedReadsOfThatSiteOnly() {
		var model = new SiteReadRecovery();
		var page = board("arhivach", null);
		var pending = model.start("feed", page, 1, false);
		model.invalidate("fourchan");
		assertSame(pending, model.find(pending.token()));
		model.invalidate("arhivach");
		assertFalse(model.complete(pending));
		var next = model.start("feed", page, 1, false);
		assertTrue(model.complete(next));
		model.invalidate("arhivach");
		assertNull(model.consume(next.token(), "feed", page));
	}

	@Test public void tagsCannotReplaceTheListingOrAnotherPicker() {
		var model = new SiteReadRecovery();
		var request = model.startTags("picker", 3);
		assertTrue(model.complete(request));
		assertNull(model.consume(request.token(), "picker", board("arhivach", null)));
		assertNull(model.consume(request.token(), "other", null));
		assertEquals(3, model.consume(request.token(), "picker", null).number());
	}

	@Test public void catalogIsNotPageZeroAndSoyjakKeepsItsOwnRecovery() {
		var model = new SiteReadRecovery();
		assertNull(model.start("owner", board("soyjak", "tech"), 0, false));
		assertNull(model.start("owner", board("onechan", "news"), 0, false));
		assertNull(model.start("owner", new Page(Page.Content.ARCHIVE, "fourchan", "g", null, null), 0, false));
		var page = board("fourchan", "g");
		var request = model.start("owner", page, -1, false);
		assertTrue(model.complete(request));
		assertEquals(-1, model.consume(request.token(), "owner", page).number());
	}
}
