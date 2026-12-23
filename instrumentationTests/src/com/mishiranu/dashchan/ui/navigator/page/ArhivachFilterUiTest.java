package com.mishiranu.dashchan.ui.navigator.page;

import static org.junit.Assert.*;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.chan.arhivach.ArhivachChanPerformer.Tag;
import com.mishiranu.dashchan.chan.arhivach.ArhivachQuery;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class ArhivachFilterUiTest {
	private static void measure(View view, int width) {
		view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
				View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
		view.layout(0, 0, width, view.getMeasuredHeight());
	}

	@Test public void summaryRetainsTheCountAndIndependentResetAtNarrowWidths() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			Context context = ThemeEngine.attach(InstrumentationRegistry.getInstrumentation().getTargetContext());
			float density = ResourceUtils.obtainDensity(context);
			ArhivachFilterUi ui = new ArhivachFilterUi(context);
			int[] actions = {0, 0};
			String title = "A deliberately long title that cannot fit on a narrow phone screen";
			ArhivachQuery query = new ArhivachQuery(List.of(new Tag("1", title), new Tag("2", "GTA")),
					ArhivachQuery.Sort.VIEWS, ArhivachQuery.Period.MONTH, null, null);
			LinearLayout row = ui.summary(query, () -> actions[0]++, () -> actions[1]++);
			measure(row, Math.round(320 * density));
			ViewGroup open = (ViewGroup) row.getChildAt(0);
			TextView label = (TextView) open.getChildAt(1);
			assertTrue(label.getText().toString().contains(context.getString(R.string.arhivach_more_selected, 1)));
			assertTrue(open.getContentDescription().toString().contains(title));
			assertTrue(open.getContentDescription().toString().contains("GTA"));
			assertTrue(row.getChildAt(1).getWidth() >= Math.round(48 * density));
			assertTrue(row.getHeight() >= label.getHeight());
			open.performClick();
			assertArrayEquals(new int[]{1, 0}, actions);
			row.getChildAt(1).performClick();
			assertArrayEquals(new int[]{1, 1}, actions);
		});
	}

	@Test public void applyingReorderedTagsChangesSummaryButKeepsTheSameRequest() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			var state = new ArhivachFilterState(new androidx.lifecycle.SavedStateHandle());
			Tag first = new Tag("1", "First"), second = new Tag("2", "Second");
			ArhivachQuery original = ArhivachQuery.DEFAULT.withTags(List.of(first, second));
			state.setDraft(original); state.apply(); state.begin();
			ArhivachQuery reordered = original.withTags(List.of(second, first));
			state.setDraft(reordered); state.apply();
			assertEquals(reordered, state.applied());
			assertTrue(original.sameRequest(state.applied()));
			assertFalse(original.sameRequest(reordered.withSort(ArhivachQuery.Sort.VIEWS)));
		});
	}
	@Test public void periodWithoutTagsHasNoDuplicatedSummary() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			Context context = ThemeEngine.attach(InstrumentationRegistry.getInstrumentation().getTargetContext());
			ArhivachFilterUi ui = new ArhivachFilterUi(context);
			LinearLayout row = ui.summary(ArhivachQuery.DEFAULT.withPeriod(ArhivachQuery.Period.WEEK, null, null),
					() -> {}, () -> {});
			measure(row, Math.round(360 * ResourceUtils.obtainDensity(context)));
			TextView label = (TextView) ((ViewGroup) row.getChildAt(0)).getChildAt(1);
			assertEquals(context.getString(R.string.arhivach_period_week), label.getText().toString());
		});
	}
}
