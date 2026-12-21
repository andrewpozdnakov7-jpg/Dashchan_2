package com.mishiranu.dashchan.ui.navigator.page;

import java.util.Collection;
import java.util.LinkedHashMap;

/** Complete pages and their cursor must be changed together, and only by an accepted response. */
final class FeedSourcePages<T> {
	private final LinkedHashMap<Integer, T> pages = new LinkedHashMap<>();
	private SourcePageCursor cursor = new SourcePageCursor();

	T get(int page) { return pages.get(page); }
	Collection<T> snapshots() { return pages.values(); }
	int nextPage() { return cursor.nextPage(); }
	boolean canAppend(int pageCount) {
		return pages.containsKey(0) && cursor.nextPage() > 0 && cursor.canLoad(pageCount);
	}

	void accept(int page, T snapshot, boolean empty) {
		if (page == 0) {
			pages.clear();
			cursor = new SourcePageCursor();
		}
		pages.put(page, snapshot);
		cursor.success(page, empty);
	}

	boolean reuse(int page, T expected) {
		return expected != null && pages.get(page) == expected;
	}
}
