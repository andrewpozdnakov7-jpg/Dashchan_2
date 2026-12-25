package com.mishiranu.dashchan.widget;

import static org.junit.Assert.*;
import android.content.Context;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.test.core.app.ActivityScenario;
import com.mishiranu.dashchan.ui.gallery.PlayerPanelPreview;
import org.junit.Test;

public class PlayerPanelPreviewDrawerTest {
	private static final class Fixture {
		final CustomDrawerLayout drawer;
		final SeekBar seek;
		final int width, height;
		final Rect seekBounds = new Rect();
		long down, time;

		Fixture(PostingGestureTestActivity activity, boolean wide) {
			Context context = PostingTestContext.create(activity);
			float density = context.getResources().getDisplayMetrics().density;
			width = Math.round(density * 360);
			height = Math.round(density * 520);
			drawer = new CustomDrawerLayout(context, null);
			drawer.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
			ScrollView scroll = new ScrollView(context);
			drawer.addView(scroll, new DrawerLayout.LayoutParams(-1, -1));
			View panel = new View(context);
			DrawerLayout.LayoutParams panelParams = new DrawerLayout.LayoutParams(width / 2, -1);
			panelParams.gravity = Gravity.START;
			drawer.addView(panel, panelParams);
			LinearLayout body = new LinearLayout(context);
			body.setOrientation(LinearLayout.VERTICAL);
			scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
			PlayerPanelPreview preview = new PlayerPanelPreview(context, wide, false);
			body.addView(preview, new LinearLayout.LayoutParams(-1, -2));
			body.addView(new View(context), new LinearLayout.LayoutParams(-1, height));
			seek = findSeek(preview);
			assertNotNull(seek);
			activity.setContentView(drawer);
			drawer.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
					View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
			drawer.layout(0, 0, width, height);
			seek.getDrawingRect(seekBounds);
			drawer.offsetDescendantRectToMyCoords(seek, seekBounds);
		}

		private static SeekBar findSeek(View view) {
			if (view instanceof SeekBar seek) return seek;
			if (view instanceof ViewGroup group) {
				for (int i = 0; i < group.getChildCount(); i++) {
					SeekBar seek = findSeek(group.getChildAt(i));
					if (seek != null) return seek;
				}
			}
			return null;
		}

		void touch(int action, float x, float y) {
			if (action == MotionEvent.ACTION_DOWN) down = time = SystemClock.uptimeMillis();
			MotionEvent event = MotionEvent.obtain(down, time += 24, action, x, y, 0);
			try { drawer.dispatchTouchEvent(event); } finally { event.recycle(); }
		}

		void swipeOnSeek(int end) {
			float x = seekBounds.left + seekBounds.width() * .28f;
			float y = seekBounds.exactCenterY();
			touch(MotionEvent.ACTION_DOWN, x, y);
			for (float part : new float[]{.42f, .58f, .74f}) {
				x = seekBounds.left + seekBounds.width() * part;
				touch(MotionEvent.ACTION_MOVE, x, y);
				assertFalse(drawer.isDrawerVisible(GravityCompat.START));
			}
			touch(end, x, y);
		}
	}

	@Test public void bothPreviewSlidersHandleHorizontalDragInsideTheDrawer() {
		try (ActivityScenario<PostingGestureTestActivity> scenario = ActivityScenario.launch(PostingGestureTestActivity.class)) {
			scenario.onActivity(activity -> {
				for (boolean wide : new boolean[]{false, true}) {
					Fixture f = new Fixture(activity, wide);
					int initial = f.seek.getProgress();
					f.swipeOnSeek(MotionEvent.ACTION_UP);
					assertTrue(f.seek.getProgress() > initial);
					assertFalse(f.drawer.isDrawerVisible(GravityCompat.START));
				}
			});
		}
	}

	@Test public void cancellingTheSliderLeavesTheNextOutsideDrawerSwipeAvailable() {
		try (ActivityScenario<PostingGestureTestActivity> scenario = ActivityScenario.launch(PostingGestureTestActivity.class)) {
			scenario.onActivity(activity -> {
				Fixture f = new Fixture(activity, true);
				f.swipeOnSeek(MotionEvent.ACTION_CANCEL);
				float y = f.height * .8f;
				f.touch(MotionEvent.ACTION_DOWN, f.width * .25f, y);
				for (float part : new float[]{.39f, .55f, .71f, .87f}) {
					f.touch(MotionEvent.ACTION_MOVE, f.width * part, y);
				}
				assertTrue(f.drawer.isDrawerVisible(GravityCompat.START));
				f.touch(MotionEvent.ACTION_UP, f.width * .87f, y);
			});
		}
	}
}
