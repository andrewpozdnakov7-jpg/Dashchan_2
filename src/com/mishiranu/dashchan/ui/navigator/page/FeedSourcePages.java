package com.mishiranu.dashchan.ui.navigator.page;

import java.util.Collection;
import java.util.LinkedHashMap;

/** Complete pages and their cursor must be changed together, and only by an accepted response. */
final class FeedSourcePages<T> {
	private final LinkedHashMap<Integer, T> pages = new LinkedHashMap<>();
	private SourcePageCursor cursor = new SourcePageCursor();
	private boolean firstAttempted;

	T get(int page) { return pages.get(page); }
	Collection<T> snapshots() { return pages.values(); }
	boolean hasFirstPage() { return pages.containsKey(0); }
	boolean canRequestInitial() { return !firstAttempted && !hasFirstPage(); }
	void markFirstAttempted() { firstAttempted = true; }
	static boolean shouldStartInitial(Collection<? extends FeedSourcePages<?>> sources) {
		boolean unattempted = false;
		for (FeedSourcePages<?> source : sources) {
			if (source.hasFirstPage()) return false;
			unattempted |= source.canRequestInitial();
		}
		return unattempted;
	}
	int nextPage() { return cursor.nextPage(); }
	boolean canAppend(int pageCount) {
		return pages.containsKey(0) && cursor.nextPage() > 0 && cursor.canLoad(pageCount);
	}

	void accept(int page, T snapshot, boolean empty) {
		if (page == 0) {
			firstAttempted = true;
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
