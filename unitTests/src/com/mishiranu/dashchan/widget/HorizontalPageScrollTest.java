package com.mishiranu.dashchan.widget;

import org.junit.Test;
import static org.junit.Assert.*;

public class HorizontalPageScrollTest {
    @Test public void slowDragsUseTheHalfPageThresholdAndFlingsUseTheirDirection() {
        assertEquals(1, HorizontalPageScroll.targetIndex(1, 3, 400, 199, 0, 24, 400));
        assertEquals(2, HorizontalPageScroll.targetIndex(1, 3, 400, 200, 0, 24, 400));
        assertEquals(2, HorizontalPageScroll.targetIndex(1, 3, 400, 30, -500, 24, 400));
        assertEquals(1, HorizontalPageScroll.targetIndex(1, 3, 400, 30, 500, 24, 400));
        assertEquals(0, HorizontalPageScroll.targetIndex(0, 3, 400, -300, 600, 24, 400));
    }

    @Test public void settlingUsesGalleryDistanceAndVelocityTiming() {
        assertEquals(0, HorizontalPageScroll.settleDuration(0, 400, 0, 400));
        assertEquals(300, HorizontalPageScroll.settleDuration(200, 400, 0, 400));
        assertEquals(400, HorizontalPageScroll.settleDuration(50, 400, 500, 400));
        assertEquals(600, HorizontalPageScroll.settleDuration(1000, 400, 500, 400));
    }
}
