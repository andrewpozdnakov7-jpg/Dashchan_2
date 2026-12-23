package com.mishiranu.dashchan.ui.navigator.page;

import static org.junit.Assert.*;
import org.junit.Test;

public class ArhivachTagPagingTest {
	@Test public void prefetchUsesMidpointOfLastBatchAndForwardScroll() {
		ArhivachTagPaging paging = new ArhivachTagPaging();
		paging.reset();
		paging.appended(0, 20);
		assertFalse(paging.shouldLoad(8, true, false));
		assertTrue(paging.shouldLoad(9, true, false));
		paging.appended(20, 40);
		assertFalse(paging.shouldLoad(28, true, false));
		assertFalse(paging.shouldLoad(39, false, false));
		assertTrue(paging.shouldLoad(29, true, false));
		paging.appended(40, 40);
		assertFalse(paging.shouldLoad(39, true, true));
	}

	@Test public void shortInitialListFillsAtMostTwoPagesWithoutUserScroll() {
		ArhivachTagPaging paging = new ArhivachTagPaging();
		paging.reset();
		paging.appended(0, 1);
		assertTrue(paging.shouldLoad(0, false, true));
		paging.appended(1, 2);
		assertTrue(paging.shouldLoad(1, false, true));
		paging.appended(2, 3);
		assertFalse(paging.shouldLoad(2, false, true));
	}
}
