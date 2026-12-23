package com.mishiranu.dashchan.ui.navigator.page;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class FeedSourcePagesTest {
	@Test public void initialLoadRequiresUnattemptedSourcesAndNoFirstPage() {
		FeedSourcePages<String> a = new FeedSourcePages<>(), b = new FeedSourcePages<>();
		assertFalse(FeedSourcePages.shouldStartInitial(java.util.List.of()));
		assertTrue(FeedSourcePages.shouldStartInitial(java.util.List.of(a, b)));
		a.markFirstAttempted(); b.markFirstAttempted();
		assertFalse(FeedSourcePages.shouldStartInitial(java.util.List.of(a, b)));
		FeedSourcePages<String> replacement = new FeedSourcePages<>();
		assertTrue(FeedSourcePages.shouldStartInitial(java.util.List.of(replacement)));
		a.accept(0, "empty", true);
		assertFalse(FeedSourcePages.shouldStartInitial(java.util.List.of(a, replacement)));
		assertFalse(a.canRequestInitial());
	}
	@Test public void appendRequiresACompletedFirstPage() {
		FeedSourcePages<String> pages = new FeedSourcePages<>();
		assertFalse(pages.canAppend(10));
		pages.accept(0, "first", false);
		assertTrue(pages.canAppend(10));
		assertEquals(1, pages.nextPage());
		pages.accept(1, "empty", true);
		assertFalse(pages.canAppend(10));
	}

	@Test public void notModifiedKeepsAllPagesAndCursor() {
		FeedSourcePages<Object> pages = new FeedSourcePages<>();
		Object first = new Object(), second = new Object();
		pages.accept(0, first, false);
		pages.accept(1, second, false);
		assertTrue(pages.reuse(0, first));
		assertFalse(pages.reuse(0, new Object()));
		assertFalse(pages.reuse(2, null));
		assertEquals(2, pages.nextPage());
		assertSame(second, pages.get(1));
		assertTrue(pages.canAppend(10));
	}

	@Test public void oneChangedSourceDoesNotInvalidateOtherSources() {
		FeedSourcePages<Object> first = new FeedSourcePages<>(), second = new FeedSourcePages<>();
		Object a = new Object(), b = new Object(), replacement = new Object();
		first.accept(0, a, false);
		first.accept(1, new Object(), false);
		second.accept(0, b, false);
		first.accept(0, replacement, false);
		assertFalse(first.reuse(0, a));
		assertEquals(1, first.nextPage());
		assertEquals(1, first.snapshots().size());
		assertTrue(second.reuse(0, b));
		assertSame(b, second.get(0));
	}
}
