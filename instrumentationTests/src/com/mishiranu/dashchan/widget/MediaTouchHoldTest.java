package com.mishiranu.dashchan.widget;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import androidx.test.platform.app.InstrumentationRegistry;
import com.mishiranu.dashchan.content.Preferences;
import org.junit.Test;

public class MediaTouchHoldTest {
	private static final String FIX = Preferences.KEY_LENOVO_TB375FC_BACK_FIX;
	private static final float SLOP = 8f;

	private static void withFix(boolean enabled, Runnable test) {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			Object previous = Preferences.PREFERENCES.getAll().get(FIX);
			try {
				Preferences.PREFERENCES.edit().put(FIX, enabled).close();
				test.run();
			} finally {
				if (previous instanceof Boolean) Preferences.PREFERENCES.edit().put(FIX, (Boolean) previous).close();
				else Preferences.PREFERENCES.edit().remove(FIX).close();
			}
		});
	}

	private static MotionEvent finger(long down, long time, int action, float x) {
		MotionEvent.PointerProperties properties = new MotionEvent.PointerProperties();
		properties.id = 0;
		properties.toolType = MotionEvent.TOOL_TYPE_FINGER;
		MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
		coords.x = x;
		coords.y = 20f;
		return MotionEvent.obtain(down, time, action, 1, new MotionEvent.PointerProperties[] {properties},
				new MotionEvent.PointerCoords[] {coords}, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
	}

	private static void start(MediaTouchHold hold, long down) {
		start(hold, down, false);
	}

	private static void start(MediaTouchHold hold, long down, boolean trackWhileHeld) {
		MotionEvent event = finger(down, down, MotionEvent.ACTION_DOWN, 20f);
		try {
			hold.start(event, trackWhileHeld);
		} finally {
			event.recycle();
		}
	}

	private static boolean update(MediaTouchHold hold, long down, long time, int action, float x) {
		MotionEvent event = finger(down, time, action, x);
		try {
			return hold.update(event, SLOP);
		} finally {
			event.recycle();
		}
	}

	@Test public void aLateShortTapStaysShortAndAHoldRequiresRelease() {
		withFix(true, () -> {
			long now = SystemClock.uptimeMillis();
			int limit = ViewConfiguration.getLongPressTimeout();
			long down = now - limit - 150L;
			MediaTouchHold hold = new MediaTouchHold();
			start(hold, down);
			assertFalse(update(hold, down, down + limit - 1, MotionEvent.ACTION_UP, 20f));
			start(hold, down);
			assertFalse(update(hold, down, down + limit, MotionEvent.ACTION_MOVE, 20f));
			assertTrue(update(hold, down, down + limit, MotionEvent.ACTION_UP, 20f));
		});
	}

	@Test public void galleryMenuFiresOnceWhileHeldOnResponsiveDevices() {
		withFix(true, () -> {
			long down = SystemClock.uptimeMillis();
			long deadline = down + ViewConfiguration.getLongPressTimeout();
			MediaTouchHold hold = new MediaTouchHold();
			start(hold, down);
			assertFalse(hold.confirmGalleryMenu(deadline - 1, false));
			assertTrue(hold.confirmGalleryMenu(deadline, false));
			assertFalse(hold.confirmGalleryMenu(deadline + 1, false));
			assertFalse(update(hold, down, deadline + 20, MotionEvent.ACTION_UP, 20f));
		});
	}

	@Test public void lenovoAndDelayedTimersStillRequireARealLongPressOnRelease() {
		assertTrue(MediaTouchHold.isTb375fc("Lenovo TB375FC"));
		assertTrue(MediaTouchHold.isTb375fc("tb-375fc_row"));
		assertFalse(MediaTouchHold.isTb375fc("TB375"));
		withFix(true, () -> {
			long down = SystemClock.uptimeMillis();
			long deadline = down + ViewConfiguration.getLongPressTimeout();
			MediaTouchHold hold = new MediaTouchHold();
			start(hold, down);
			assertFalse(hold.confirmGalleryMenu(deadline, true));
			assertTrue(update(hold, down, deadline + 20, MotionEvent.ACTION_UP, 20f));
			long late = deadline + ViewConfiguration.getTapTimeout();
			start(hold, down);
			assertFalse(hold.confirmGalleryMenu(late, false));
			assertFalse(update(hold, down, deadline - 1, MotionEvent.ACTION_UP, 20f));
			start(hold, down);
			assertFalse(hold.confirmGalleryMenu(late, false));
			assertTrue(update(hold, down, late + 10, MotionEvent.ACTION_UP, 20f));
		});
	}

	@Test public void cancellationMotionAndDisabledFixDoNotConfirmAHold() {
		withFix(true, () -> {
			int limit = ViewConfiguration.getLongPressTimeout();
			long down = SystemClock.uptimeMillis() - limit - 150L;
			MediaTouchHold hold = new MediaTouchHold();
			start(hold, down);
			assertFalse(update(hold, down, down + 10, MotionEvent.ACTION_MOVE, 50f));
			assertFalse(hold.confirmGalleryMenu(down + limit, false));
			assertFalse(update(hold, down, down + limit, MotionEvent.ACTION_UP, 20f));
			start(hold, down);
			assertFalse(update(hold, down, down + 10, MotionEvent.ACTION_CANCEL, 20f));
			assertFalse(hold.confirmGalleryMenu(down + limit, false));
			assertFalse(update(hold, down, down + limit, MotionEvent.ACTION_UP, 20f));
		});
		withFix(false, () -> {
			MediaTouchHold hold = new MediaTouchHold();
			start(hold, SystemClock.uptimeMillis());
			assertFalse(hold.isTracking());
		});
	}

	@Test public void livePlaybackHoldTracksWithoutLenovoFixAndCancelsOnMovement() {
		withFix(false, () -> {
			long down = SystemClock.uptimeMillis();
			MediaTouchHold hold = new MediaTouchHold();
			start(hold, down, true);
			assertTrue(hold.isEligible());
			MotionEvent staleRelease = finger(down - 1, down + 10, MotionEvent.ACTION_UP, 20f);
			try {
				assertFalse(hold.isSameTouch(staleRelease));
				assertTrue(hold.isEligible());
			} finally {
				staleRelease.recycle();
			}
			assertFalse(update(hold, down, down + 10, MotionEvent.ACTION_MOVE, 24f));
			assertTrue(hold.isEligible());
			assertFalse(update(hold, down, down + 20, MotionEvent.ACTION_MOVE, 50f));
			assertFalse(hold.isEligible());
			start(hold, down, true);
			assertFalse(update(hold, down, down + 20, MotionEvent.ACTION_CANCEL, 20f));
			assertFalse(hold.isEligible());
		});
	}
}
