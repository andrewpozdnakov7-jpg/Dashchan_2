package com.mishiranu.dashchan.ui.gallery;

import static org.junit.Assert.*;
import com.mishiranu.dashchan.media.VideoPanelStyle;
import org.junit.Test;

public class PlayerPanelSpecTest {
	@Test public void untouchedOrUnknownStyleKeepsOriginalPlayer() {
		assertSame(VideoPanelStyle.STANDARD, VideoPanelStyle.decode(null));
		assertSame(VideoPanelStyle.STANDARD, VideoPanelStyle.decode("unknown"));
		for (VideoPanelStyle value : VideoPanelStyle.values()) assertSame(value, VideoPanelStyle.decode(value.id));
	}

	@Test public void bothLabelsHaveHoursFromTheFirstFrameOfALongClip() {
		assertEquals("00:09", PlayerPanelSpec.clock(9000, 29000));
		assertEquals("59:59", PlayerPanelSpec.clock(3599999, 3599999));
		assertEquals("00:00:00", PlayerPanelSpec.clock(0, 3600000));
		assertEquals("00:59:59", PlayerPanelSpec.clock(3599999, 5076000));
		assertEquals("01:24:36", PlayerPanelSpec.clock(5076000, 5076000));
		assertEquals("100:00:00", PlayerPanelSpec.clock(360000000, 360000000));
		assertEquals("00:00", PlayerPanelSpec.clock(-1000, 0));
	}

	@Test public void inlineRequiresBothWideViewportAndEnoughRealTrack() {
		assertFalse(PlayerPanelSpec.inline(false, 600, 500));
		assertFalse(PlayerPanelSpec.inline(true, 600, 359));
		assertTrue(PlayerPanelSpec.inline(true, 600, 360));
		assertFalse(PlayerPanelSpec.inline(true, 601, 360));
		assertFalse(PlayerPanelSpec.inline(true, 0, 0));
	}

	@Test public void bubbleDoesNotLeavePanelAtEitherEnd() {
		assertEquals(0, PlayerPanelSpec.tipLeft(12, 64, 336));
		assertEquals(136, PlayerPanelSpec.tipLeft(168, 64, 336));
		assertEquals(272, PlayerPanelSpec.tipLeft(324, 64, 336));
		assertEquals(0, PlayerPanelSpec.tipLeft(2, 128, 100));
		assertEquals(.20f, PlayerPanelSpec.FADED_ALPHA, .00001f);
	}
}
