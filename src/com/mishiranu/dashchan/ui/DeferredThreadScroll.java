package com.mishiranu.dashchan.ui;

import android.view.MotionEvent;
import java.util.ArrayList;
import java.util.function.Consumer;

/** Keeps one new vertical drag intact while a cancelled Back presentation returns to rest. */
final class DeferredThreadScroll implements AutoCloseable {
	private static final int MAX_EVENTS = 64;

	private final ArrayList<MotionEvent> events = new ArrayList<>();
	private final float touchSlop;
	private boolean awaitingBackCancellation;
	private boolean vertical, ended;

	DeferredThreadScroll(MotionEvent down, float touchSlop, boolean awaitingBackCancellation) {
		this.touchSlop = touchSlop;
		this.awaitingBackCancellation = awaitingBackCancellation;
		events.add(MotionEvent.obtainNoHistory(down));
	}

	boolean append(MotionEvent event) {
		MotionEvent down = events.get(0);
		if (ended || event.getDownTime() != down.getDownTime() || event.getDeviceId() != down.getDeviceId()
				|| event.getPointerCount() != 1) return false;
		int action = event.getActionMasked();
		if (action == MotionEvent.ACTION_MOVE) {
			// A RecyclerView drag only needs to cross slop on its scroll axis.
			vertical |= Math.abs(event.getY() - down.getY()) > touchSlop;
		} else if (action == MotionEvent.ACTION_UP && vertical) ended = true;
		else return false;
		// At high touch rates retain the start and the most recent event.
		if (events.size() == MAX_EVENTS) events.remove(events.size() - 1).recycle();
		events.add(MotionEvent.obtainNoHistory(event));
		return true;
	}

	boolean canReplay() { return vertical && !awaitingBackCancellation; }

	boolean confirmBackCancellation() {
		if (!awaitingBackCancellation) return false;
		awaitingBackCancellation = false;
		return true;
	}

	long getDownTime() { return events.get(0).getDownTime(); }

	String describeReplay(long now) {
		MotionEvent down = events.get(0);
		MotionEvent last = events.get(events.size() - 1);
		return "gesture=" + down.getDownTime() + " deferredMs=" + Math.max(0, now - down.getEventTime())
				+ " bufferedEvents=" + events.size() + " ended=" + ended
				+ " awaitingBackCancellation=" + awaitingBackCancellation
				+ " lastDx=" + Math.round(last.getX() - down.getX()) + " lastDy=" + Math.round(last.getY() - down.getY());
	}

	void dispatch(Consumer<MotionEvent> consumer) {
		if (!canReplay()) return;
		for (MotionEvent event : events) consumer.accept(event);
	}

	@Override public void close() {
		for (MotionEvent event : events) event.recycle();
		events.clear();
	}
}
