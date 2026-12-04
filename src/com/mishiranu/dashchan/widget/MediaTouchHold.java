package com.mishiranu.dashchan.widget;

import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import com.mishiranu.dashchan.content.Preferences;

/** Confirms a finger hold using input timestamps instead of a timer on the UI thread. */
final class MediaTouchHold {
	private long downTime = -1;
	private float startX, startY;
	private boolean eligible;

	void start(MotionEvent event) {
		clear();
		if (Preferences.isLenovoTb375fcBackFixEnabled() && event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)
				&& event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) {
			downTime = event.getDownTime();
			startX = event.getRawX();
			startY = event.getRawY();
			eligible = true;
		}
	}

	boolean isTracking() {
		return downTime >= 0;
	}

	boolean update(MotionEvent event, float slop) {
		int action = event.getActionMasked();
		if (!isTracking() || !eligible) return false;
		if (event.getDownTime() != downTime || event.getPointerCount() != 1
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
