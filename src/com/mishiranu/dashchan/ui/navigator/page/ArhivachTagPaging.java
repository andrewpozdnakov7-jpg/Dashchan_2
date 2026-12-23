package com.mishiranu.dashchan.ui.navigator.page;

/** Load ahead once the last added batch is half visible; only a short initial list may fill itself. */
final class ArhivachTagPaging {
	private int batchStart, batchEnd;
	private int initialFillRemaining;

	void reset() { batchStart = batchEnd = 0; initialFillRemaining = 2; }

	void appended(int previousCount, int currentCount) {
		batchStart = previousCount;
		batchEnd = currentCount;
	}

	boolean shouldLoad(int lastVisible, boolean scrollingForward, boolean shortList) {
		if (batchEnd <= batchStart || lastVisible < 0) return false;
		if (scrollingForward && lastVisible >= batchStart + (batchEnd - batchStart - 1) / 2) return true;
		if (shortList && lastVisible >= batchEnd - 1 && initialFillRemaining > 0) {
			initialFillRemaining--;
			return true;
		}
		return false;
	}
}
