package com.mishiranu.dashchan.ui.gallery;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.res.Configuration;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.ArrayList;
import java.util.Arrays;
import org.junit.Test;

/** Real view measurement and scrub states. No file, network, player or preference writes. */
public class WidePlayerPanelTest {
	private static final class Sample {
		final float density;
		final WidePlayerPanel panel;
		final ImageButton play, mute, full;
		final LinearLayout clock;
		final SeekBar seek;

		Sample(float font, boolean landscape, boolean longVideo) {
			Context host = InstrumentationRegistry.getInstrumentation().getTargetContext();
			Configuration config = new Configuration(host.getResources().getConfiguration());
			config.fontScale = font;
			Context context = host.createConfigurationContext(config);
			density = context.getResources().getDisplayMetrics().density;
			play = new ImageButton(context);
			mute = new ImageButton(context);
			full = new ImageButton(context);
			clock = new LinearLayout(context);
			for (String part : new String[] {longVideo ? "00:00:00" : "00:09", " / ", longVideo ? "01:24:36" : "00:29"}) {
				TextView v = new TextView(context);
				v.setText(part);
				clock.addView(v);
			}
			seek = new SeekBar(context);
			PlayerControlsStyle.slider(seek, density, true);
			seek.setMax(longVideo ? 5076000 : 29000);
			ArrayList<View> buttons = new ArrayList<>();
			for (int i = 0; i < 4; i++) {
				ImageButton button = new ImageButton(context);
				PlayerControlsStyle.button(button, density, false);
				buttons.add(button);
			}
			panel = new WidePlayerPanel(context, play, clock, seek, buttons,
					Arrays.asList(mute, full), 4, landscape, false);
			panel.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
		}

		int dp(int n) { return Math.round(density * n); }

		void layout(int width) {
			panel.measure(View.MeasureSpec.makeMeasureSpec(dp(width), View.MeasureSpec.EXACTLY),
					View.MeasureSpec.makeMeasureSpec(dp(500), View.MeasureSpec.AT_MOST));
			panel.layout(0, 0, panel.getMeasuredWidth(), panel.getMeasuredHeight());
		}
	}

	private static float artworkCenter(View v) {
		return v.getTop() + (v.getHeight() + v.getPaddingTop() - v.getPaddingBottom()) / 2f;
	}

	@Test public void shorterVisualGapKeepsIndependentTouchTargetsAndBottomMargin() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			Sample s = new Sample(1, false, false);
			s.layout(336);
			ScrollView upper = (ScrollView) s.panel.getChildAt(0);
			View plate = s.panel.getChildAt(1);
			AccessibilityManager access = upper.getContext().getSystemService(AccessibilityManager.class);
			boolean large = access != null && access.isTouchExplorationEnabled();
			assertEquals(4 * s.dp(large ? 48 : 32) + 2 * s.dp(8), upper.getWidth());
			assertEquals(large ? s.dp(48) : s.dp(32) + 2 * s.dp(4), upper.getHeight());
			assertEquals(s.dp(8), plate.getTop() - upper.getBottom());
			assertEquals(s.dp(16), s.panel.getHeight() - plate.getBottom());
			assertTrue(upper.getBottom() <= s.seek.getTop());
			assertEquals(s.dp(48), s.seek.getHeight());
			assertEquals(s.dp(48), s.play.getHeight());
			assertEquals(s.seek.getBottom(), s.play.getTop());
			float rail = artworkCenter(s.seek);
			assertEquals(s.dp(48) - 2 * s.dp(8), artworkCenter(s.clock) - rail, 1f);
			for (View v : new View[] {s.play, s.mute, s.full}) {
				assertEquals(artworkCenter(s.clock), artworkCenter(v), 1f);
			}
			assertTrue(s.seek.getPaddingTop() + s.seek.getThumb().getIntrinsicHeight() <= s.seek.getHeight());
		});
	}

	@Test public void largeFontKeepsLargerShortcuts() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			Sample s = new Sample(2, false, true);
			s.layout(296);
			ScrollView upper = (ScrollView) s.panel.getChildAt(0);
			assertEquals(s.dp(48), upper.getHeight());
			assertEquals(4 * s.dp(48), upper.getChildAt(0).getWidth());
		});
	}

	@Test public void portraitKeepsAllOfTheTrackAndMovesLongTimeOntoItsOwnRow() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			for (float font : new float[] {1f, 1.3f, 2f}) {
				Sample s = new Sample(font, false, true);
				for (int width : new int[] {296, 336, 396}) {
					s.layout(width);
					assertEquals(s.dp(width), s.seek.getWidth());
					assertEquals(s.dp(48), s.seek.getHeight());
					assertEquals(s.dp(12), s.seek.getPaddingLeft());
					assertTrue(s.seek.getBottom() <= s.clock.getTop());
					assertTrue(s.clock.getRight() <= s.mute.getLeft() || s.clock.getBottom() <= s.mute.getTop());
					assertTrue(s.clock.getRight() <= s.panel.getWidth());
					assertTrue(s.play.getRight() <= s.mute.getLeft());
					assertTrue(s.mute.getRight() <= s.full.getLeft());
					assertSame(s.panel, s.seek.getParent());
				}
			}
		});
	}

	@Test public void orientationUsesActualRemainingSpaceAndKeepsTheSameSlider() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			Sample s = new Sample(1, true, false);
			s.layout(940);
			assertEquals(s.play.getTop(), s.seek.getTop());
			assertTrue(s.seek.getWidth() - s.seek.getPaddingLeft() - s.seek.getPaddingRight() >= s.panel.getWidth() * .6);
			s.layout(320);
			assertTrue(s.seek.getBottom() <= s.play.getTop());
			assertEquals(2 * s.dp(8), s.seek.getPaddingTop());
			s.layout(940);
			assertEquals(artworkCenter(s.play), artworkCenter(s.seek), 1f);
			assertEquals(s.play.getPaddingBottom(), s.play.getPaddingTop());
			assertEquals(s.dp(8), s.seek.getPaddingTop());
			assertEquals(s.dp(8), s.seek.getPaddingBottom());
			assertSame(s.panel, s.seek.getParent());
		});
	}

	@Test public void scrubbingFadesOnlyTheShortcutsAndResetIsIdempotent() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			Sample s = new Sample(1, false, true);
			s.layout(336);
			ScrollView upper = (ScrollView) s.panel.getChildAt(0);
			TextView tip = (TextView) s.panel.getChildAt(s.panel.getChildCount() - 1);
			for (int position : new int[] {0, 5076000}) {
				s.seek.setProgress(position);
				s.panel.scrub(true, false);
				s.layout(336);
				assertEquals(.2f, upper.getAlpha(), .001f);
				assertEquals(1f, s.seek.getAlpha(), .001f);
				assertEquals(1f, s.play.getAlpha(), .001f);
				assertEquals(1f, tip.getAlpha(), .001f);
				assertEquals(position == 0 ? "00:00:00" : "01:24:36", tip.getText().toString());
				assertTrue(tip.getX() >= 0 && tip.getX() + tip.getWidth() <= s.panel.getWidth());
				s.panel.scrub(false, false);
				s.panel.scrub(false, false);
				assertEquals(1f, upper.getAlpha(), .001f);
				assertEquals(View.INVISIBLE, tip.getVisibility());
			}
		});
	}
}
