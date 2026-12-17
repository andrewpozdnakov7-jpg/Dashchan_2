package com.mishiranu.dashchan.ui.posting;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.view.View;
import android.widget.LinearLayout;
import androidx.test.platform.app.InstrumentationRegistry;
import com.mishiranu.dashchan.widget.AppearanceColors;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.util.Locale;
import org.junit.Test;

public class VideoConversionActionsTest {
	private static VideoConversionActions actions(float scale, boolean multiple) {
		Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
		Configuration config = new Configuration(base.getResources().getConfiguration());
		config.fontScale = scale;
		config.setLocale(Locale.forLanguageTag("ru"));
		Context context = ThemeEngine.attach(base.createConfigurationContext(config));
		ThemeEngine.applyTheme(context);
		AppearanceColors colors = AppearanceColors.standardInterface(false, Color.WHITE, Color.BLUE,
				Color.BLACK, Color.RED);
		return new VideoConversionActions(VideoConversionSetup.materialContext(context), colors, multiple);
	}

	private static void measure(View view, int widthDp) {
		int width = AttachmentGalleryAlbums.dp(view.getContext(), widthDp);
		view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
				View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
		view.layout(0, 0, width, view.getMeasuredHeight());
	}

	@Test public void twoSeparateTargetsAndOneUnavailableEncoder() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			var row = actions(1f, true);
			row.bind("MP4", true, true);
			measure(row, 328);
			assertEquals(LinearLayout.HORIZONTAL, row.getOrientation());
			int min = AttachmentGalleryAlbums.dp(row.getContext(), 48);
			assertTrue(row.start.getHeight() >= min && row.format.getWidth() >= min);
			assertTrue(row.start.getRight() <= row.format.getLeft());
			assertTrue(row.start.getContentDescription().toString().contains("MP4"));
			row.bind("WebM", false, true);
			assertFalse(row.start.isEnabled());
			assertTrue(row.format.isEnabled());
			assertTrue(row.format.getContentDescription().toString().contains("WebM"));
			row.bind("MP4", false, false);
			assertFalse(row.start.isEnabled());
			assertFalse(row.format.isEnabled());
		});
	}

	@Test public void largeFontStacksAndSingleChoiceHasNoFakeDropdown() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			var row = actions(2f, true);
			row.bind("WebM", true, true);
			measure(row, 288);
			assertEquals(LinearLayout.VERTICAL, row.getOrientation());
			assertTrue(row.start.getBottom() <= row.format.getTop());
			assertEquals(row.getWidth(), row.start.getWidth());
			measure(row, 720);
			assertEquals(LinearLayout.HORIZONTAL, row.getOrientation());
			var single = actions(1f, false);
			single.bind("MP4", true, true);
			measure(single, 288);
			assertEquals(View.GONE, single.format.getVisibility());
			assertTrue(single.start.getText().toString().contains("MP4"));
			assertEquals(single.getWidth(), single.start.getWidth());
			single.bind(null, false, false);
			assertEquals(View.GONE, single.getVisibility());
		});
	}
}
