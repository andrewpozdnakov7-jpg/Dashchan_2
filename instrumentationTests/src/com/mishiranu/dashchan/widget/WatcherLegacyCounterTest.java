package com.mishiranu.dashchan.widget;

import static org.junit.Assert.*;
import android.content.Context;
import com.mishiranu.dashchan.util.SharedPreferences;
import android.graphics.RectF;
import android.view.View;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.service.WatcherService;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Classic drawer counter geometry across font scales; detached views only. */
@RunWith(AndroidJUnit4.class)
public class WatcherLegacyCounterTest {
	private static Context context() {
		return ThemeEngine.attach(InstrumentationRegistry.getInstrumentation().getTargetContext());
	}

	private static void setDrawerTextScale(int percent) {
		try (SharedPreferences.Editor editor = Preferences.PREFERENCES.edit()) {
			editor.put(Preferences.KEY_DRAWER_TEXT_SCALE, percent);
		}
	}

	private static WatcherService.Counter counter(int newCount) {
		return new WatcherService.Counter(WatcherService.Counter.State.ENABLED, false, newCount,
				false, false);
	}

	private static WatcherView watcher(Context context) {
		return new WatcherView(context, new WatcherView.ColorSet(0, 0, 0));
	}

	private static void measure(WatcherView view, int widthSpec, int heightSpec) {
		view.measure(widthSpec, heightSpec);
		view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
	}

	private static RectF capsule(WatcherView view) {
		RectF bounds = new RectF();
		view.getCapsuleBounds(bounds);
		return bounds;
	}

	@Test public void shortCounterKeepsCompactWidthAt105Percent() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			int previous = Preferences.getDrawerTextScalePercent();
			try {
				Context context = context();
				float density = context.getResources().getDisplayMetrics().density;
				int dp48 = Math.round(48f * density), dp32 = Math.round(32f * density);
				int heightSpec = View.MeasureSpec.makeMeasureSpec(dp48, View.MeasureSpec.EXACTLY);
				int widthSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);

				setDrawerTextScale(100);
				WatcherView baseline = watcher(context);
				baseline.update(counter(0));
				measure(baseline, widthSpec, heightSpec);
				assertEquals(dp48, baseline.getMeasuredWidth());
				assertEquals(dp32, capsule(baseline).width(), .5f);

				setDrawerTextScale(105);
				for (int value : new int[]{0, 7, 79}) {
					WatcherView view = watcher(context);
					view.update(counter(value));
					measure(view, widthSpec, heightSpec);
					assertEquals("Короткий счётчик " + value + " при 105% должен быть компактным",
							dp48, view.getMeasuredWidth());
					assertEquals("Плашка " + value + " при 105% должна быть 32 dp",
							dp32, capsule(view).width(), .5f);
				}

				WatcherView longView = watcher(context);
				longView.update(new WatcherService.Counter(WatcherService.Counter.State.ENABLED, false,
						999999, true, false));
				measure(longView, widthSpec, heightSpec);
				assertTrue(longView.getMeasuredWidth() > dp48);
				assertTrue(capsule(longView).width() > dp32);

				longView.update(counter(0));
				assertTrue("Смена длинного счётчика на короткий должна переизмерить строку",
						longView.isLayoutRequested());
				measure(longView, widthSpec, heightSpec);
				assertEquals(dp48, longView.getMeasuredWidth());

				WatcherView constrained = watcher(context);
				constrained.update(new WatcherService.Counter(WatcherService.Counter.State.ENABLED, false,
						999999, true, false));
				int narrowWidth = dp48 + dp32;
				constrained.measure(View.MeasureSpec.makeMeasureSpec(narrowWidth, View.MeasureSpec.AT_MOST),
						heightSpec);
				constrained.layout(0, 0, constrained.getMeasuredWidth(), constrained.getMeasuredHeight());
				assertTrue(constrained.getMeasuredWidth() <= narrowWidth);
				RectF bounds = capsule(constrained);
				assertTrue(bounds.left >= 0f);
				assertTrue(bounds.right <= constrained.getWidth());
				assertEquals(constrained.getWidth() / 2f, bounds.centerX(), .5f);
			} finally {
				setDrawerTextScale(previous);
			}
		});
	}
}
