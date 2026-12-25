package com.mishiranu.dashchan.ui;

import static org.junit.Assert.*;
import android.content.Context;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.test.platform.app.InstrumentationRegistry;
import com.mishiranu.dashchan.widget.CustomDrawerLayout;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class DeferredThreadScrollTest {
	private static final long DOWN = 1_000L;
	private static final int SLOP = 8;

	private static DeferredThreadScroll start() {
		MotionEvent event = MotionEvent.obtain(DOWN, DOWN, MotionEvent.ACTION_DOWN, 100, 200, 0);
		try { return new DeferredThreadScroll(event, SLOP, false); }
		finally { event.recycle(); }
	}

	private static boolean append(DeferredThreadScroll input, long down, long time, int action, float x, float y) {
		MotionEvent event = MotionEvent.obtain(down, time, action, x, y, 0);
		try { return input.append(event); }
		finally { event.recycle(); }
	}

	@Test public void retainsDownAndMovesFromBeforeRecoverySettles() {
		try (DeferredThreadScroll input = start()) {
			assertTrue(append(input, DOWN, DOWN + 8, MotionEvent.ACTION_MOVE, 101, 204));
			assertFalse(input.canReplay());
			assertTrue(append(input, DOWN, DOWN + 20, MotionEvent.ACTION_MOVE, 102, 221));
			assertTrue(input.canReplay());
			ArrayList<Integer> actions = new ArrayList<>();
			ArrayList<Long> times = new ArrayList<>();
			input.dispatch(event -> {
				assertEquals(DOWN, event.getDownTime());
				actions.add(event.getActionMasked());
				times.add(event.getEventTime());
			});
			assertEquals(List.of(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_MOVE), actions);
			assertEquals(List.of(DOWN, DOWN + 8, DOWN + 20), times);
		}
	}

	@Test public void retainsUpWhenTheWholeVerticalSwipeHappensDuringRecovery() {
		try (DeferredThreadScroll input = start()) {
			assertTrue(append(input, DOWN, DOWN + 20, MotionEvent.ACTION_MOVE, 101, 215));
			assertTrue(append(input, DOWN, DOWN + 35, MotionEvent.ACTION_MOVE, 101, 234));
			assertTrue(append(input, DOWN, DOWN + 44, MotionEvent.ACTION_UP, 103, 240));
			assertFalse(append(input, DOWN, DOWN + 50, MotionEvent.ACTION_MOVE, 103, 244));
			ArrayList<Integer> actions = new ArrayList<>();
			input.dispatch(event -> actions.add(event.getActionMasked()));
			assertEquals(List.of(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE,
					MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP), actions);
		}
	}

	@Test public void ignoresTapsHorizontalSwipesAndUnrelatedStreams() {
		try (DeferredThreadScroll input = start()) {
			assertFalse(append(input, DOWN, DOWN + 8, MotionEvent.ACTION_UP, 101, 201));
			input.dispatch(event -> fail("Replayed a tap"));
		}
		try (DeferredThreadScroll input = start()) {
			assertTrue(append(input, DOWN, DOWN + 8, MotionEvent.ACTION_MOVE, 120, 203));
			assertFalse(append(input, DOWN, DOWN + 18, MotionEvent.ACTION_UP, 138, 204));
			input.dispatch(event -> fail("Replayed a horizontal gesture"));
		}
		try (DeferredThreadScroll input = start()) {
			assertFalse(append(input, DOWN + 1, DOWN + 8, MotionEvent.ACTION_MOVE, 103, 225));
			input.dispatch(event -> fail("Accepted a move from a different gesture"));
		}
	}

	@Test public void acceptsTheDiagonalScrollFromTheOnePlusTrace() {
		MotionEvent down = MotionEvent.obtain(DOWN, DOWN, MotionEvent.ACTION_DOWN, 1236, 1965, 0);
		try (DeferredThreadScroll input = new DeferredThreadScroll(down, SLOP, false)) {
			assertTrue(append(input, DOWN, DOWN + 8, MotionEvent.ACTION_MOVE, 1220, 1967));
			assertFalse(input.canReplay());
			assertTrue(append(input, DOWN, DOWN + 20, MotionEvent.ACTION_MOVE, 1180, 1996));
			assertTrue(input.canReplay());
			assertTrue(append(input, DOWN, DOWN + 120, MotionEvent.ACTION_UP, 1012, 2157));
		} finally { down.recycle(); }
	}
	@Test public void scrollBeginningBeforeBackCancelWaitsForConfirmation() {
		MotionEvent down = MotionEvent.obtain(DOWN, DOWN, MotionEvent.ACTION_DOWN, 1162, 1839, 0);
		try (DeferredThreadScroll input = new DeferredThreadScroll(down, SLOP, true)) {
			assertTrue(append(input, DOWN, DOWN + 16, MotionEvent.ACTION_MOVE, 1169, 1812));
			assertTrue(append(input, DOWN, DOWN + 32, MotionEvent.ACTION_MOVE, 1180, 1745));
			assertFalse(input.canReplay());
			input.dispatch(event -> fail("Replayed while the system Back gesture was active"));
			assertTrue(input.confirmBackCancellation());
			assertTrue(input.canReplay());
			assertTrue(append(input, DOWN, DOWN + 64, MotionEvent.ACTION_MOVE, 1183, 1684));
			ArrayList<Integer> actions = new ArrayList<>();
			input.dispatch(event -> actions.add(event.getActionMasked()));
			assertEquals(List.of(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE,
					MotionEvent.ACTION_MOVE, MotionEvent.ACTION_MOVE), actions);
		} finally { down.recycle(); }
	}

	@Test public void drawerDoesNotCancelReplayedDiagonalScrollAndAcceptsNextSwipe() {
		var instrumentation = InstrumentationRegistry.getInstrumentation();
		instrumentation.runOnMainSync(() -> {
			Context context = instrumentation.getTargetContext();
			CustomDrawerLayout drawer = new CustomDrawerLayout(context, null);
			ArrayList<Integer> received = new ArrayList<>();
			View content = new View(context);
			content.setOnTouchListener((view, event) -> {
				received.add(event.getActionMasked());
				return true;
			});
			drawer.addView(content, new DrawerLayout.LayoutParams(-1, -1));
			View panel = new View(context);
			drawer.addView(panel, new DrawerLayout.LayoutParams(200, -1, Gravity.START));
			drawer.measure(View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY),
					View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY));
			drawer.layout(0, 0, 640, 600);

			int slop = ViewConfiguration.get(context).getScaledTouchSlop();
			long time = SystemClock.uptimeMillis();
			MotionEvent down = MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, 300, 180, 0);
			try (DeferredThreadScroll input = new DeferredThreadScroll(down, slop, false)) {
				assertTrue(append(input, time, time + 16, MotionEvent.ACTION_MOVE, 324 + slop, 198 + slop));
				assertTrue(append(input, time, time + 32, MotionEvent.ACTION_MOVE, 330 + slop, 270 + slop));
				assertTrue(input.canReplay());
				drawer.protectReplayedThreadScroll(input.getDownTime());
				input.dispatch(drawer::dispatchTouchEvent);
				dispatch(drawer, time, time + 48, MotionEvent.ACTION_MOVE, 320, 340);
				dispatch(drawer, time, time + 64, MotionEvent.ACTION_CANCEL, 320, 340);
			} finally { down.recycle(); }

			assertEquals(List.of(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_MOVE,
					MotionEvent.ACTION_MOVE, MotionEvent.ACTION_CANCEL), received);
			assertFalse(drawer.isDrawerVisible(panel));
			received.clear();
			long next = time + 120;
			dispatch(drawer, next, next, MotionEvent.ACTION_DOWN, 220, 180);
			for (int x : new int[]{300, 380, 460, 540}) {
				dispatch(drawer, next, next + x, MotionEvent.ACTION_MOVE, x, 180);
			}
			assertTrue(received.contains(MotionEvent.ACTION_CANCEL));
			assertTrue(drawer.isDrawerVisible(panel));
			dispatch(drawer, next, next + 560, MotionEvent.ACTION_UP, 540, 180);
			drawer.closeDrawers();
		});
	}

	private static void dispatch(View target, long down, long time, int action, float x, float y) {
		MotionEvent event = MotionEvent.obtain(down, time, action, x, y, 0);
		try { target.dispatchTouchEvent(event); }
		finally { event.recycle(); }
	}
}
