package com.mishiranu.dashchan.widget;

import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import com.mishiranu.dashchan.content.Preferences;
import java.util.Locale;

/** Tracks whether a finger has stayed within the same touch since ACTION_DOWN. */
final class MediaTouchHold {
	private long downTime = -1;
	private int pointerId;
	private float startX, startY;
	private boolean eligible;

	void start(MotionEvent event) {
		start(event, false);
	}

	void start(MotionEvent event, boolean trackWhileHeld) {
		clear();
		if ((trackWhileHeld || Preferences.isLenovoTb375fcBackFixEnabled())
				&& event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)
				&& event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) {
			downTime = event.getDownTime();
			pointerId = event.getPointerId(0);
			startX = event.getRawX();
			startY = event.getRawY();
			eligible = true;
		}
	}

	boolean isTracking() {
		return downTime >= 0;
	}

	boolean isEligible() {
		return eligible;
	}

	static boolean isTb375fc(String identifier) {
		return identifier != null && identifier.toUpperCase(Locale.ROOT)
				.replace("-", "").replace("_", "").replace(" ", "").contains("TB375FC");
	}

	// Only the full-screen gallery may confirm a tracked menu hold before UP.
	// A delayed DOWN or a stalled main thread can put a short tap's UP behind the timer.
	boolean confirmGalleryMenu(long now, boolean releaseOnly) {
		if (!eligible || releaseOnly) return false;
		long delay = now - downTime - ViewConfiguration.getLongPressTimeout();
		if (delay < 0 || delay >= ViewConfiguration.getTapTimeout()) return false;
		eligible = false;
		return true;
	}

	boolean isSameTouch(MotionEvent event) {
		return downTime == event.getDownTime();
	}

	boolean update(MotionEvent event, float slop) {
		int action = event.getActionMasked();
		if (!isTracking() || !eligible) return false;
		if (!isSameTouch(event) || event.getPointerCount() != 1 || event.getPointerId(0) != pointerId
				|| action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_CANCEL) {
			eligible = false;
			return false;
		}
		if (!withinSlop(event.getRawX(), event.getRawY(), slop)) {
			eligible = false;
			return false;
		}
		float offsetX = event.getRawX() - event.getX();
		float offsetY = event.getRawY() - event.getY();
		for (int i = 0; i < event.getHistorySize(); i++) {
			if (!withinSlop(event.getHistoricalX(i) + offsetX, event.getHistoricalY(i) + offsetY, slop)) {
				eligible = false;
				return false;
			}
		}
		return action == MotionEvent.ACTION_UP
				&& event.getEventTime() - downTime >= ViewConfiguration.getLongPressTimeout();
	}

	private boolean withinSlop(float x, float y, float slop) {
		float dx = x - startX;
		float dy = y - startY;
		return dx * dx + dy * dy <= slop * slop;
	}

	void disqualify() {
		eligible = false;
	}

	void clear() {
		downTime = -1;
		eligible = false;
	}
}
