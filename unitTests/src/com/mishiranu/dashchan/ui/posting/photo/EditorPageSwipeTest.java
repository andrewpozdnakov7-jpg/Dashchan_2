package com.mishiranu.dashchan.ui.posting.photo;

import org.junit.Test;
import static org.junit.Assert.*;

public class EditorPageSwipeTest {
    private final EditorPageSwipe swipe = new EditorPageSwipe(8, 1);

    @Test public void aFreshSwipeWorksInBothDirectionsAtFit() {
        swipe.begin(300, 10, 0, 1f, true);
        assertTrue(swipe.drag(200, 15));
        assertEquals(1, swipe.release(200, 15, 320, 400));
        swipe.begin(120, 10, 500, 1f, true);
        assertTrue(swipe.drag(240, 15));
        assertEquals(-1, swipe.release(240, 15, 900, 400));
    }

    @Test public void evenTheSmallestZoomAndToolGesturesBlockPaging() {
        for (float zoom : new float[] {Math.nextUp(1f), 1.01f, 2f, 6f}) {
            swipe.begin(300, 10, 0, zoom, true);
            assertFalse(swipe.drag(0, 10));
            assertEquals(0, swipe.release(0, 10, 100, 400));
        }
        swipe.begin(300, 10, 0, 1, false);
        assertFalse(swipe.drag(0, 10));
    }

    @Test public void pinchOrCancelCannotBecomeAPageTurnUntilFreshDown() {
        swipe.begin(300, 20, 0, 1, true);
        assertTrue(swipe.drag(210, 22));
        swipe.cancel();
        assertFalse(swipe.drag(0, 22));
        assertEquals(0, swipe.release(0, 22, 200, 400));
        swipe.begin(300, 20, 500, 1, true);
        assertTrue(swipe.drag(100, 25));
        assertEquals(1, swipe.release(100, 25, 900, 400));
        assertEquals(0, swipe.release(100, 25, 900, 400));
    }

    @Test public void rejectsDiagonalAndVerticalStartsEvenAfterDirectionChanges() {
        swipe.begin(300, 0, 0, 1, true);
        assertFalse(swipe.drag(297, 4));
        assertFalse(swipe.drag(280, 20));
        assertFalse(swipe.drag(0, 20));
        swipe.begin(300, 0, 0, 1, true);
        assertFalse(swipe.drag(300, 110));
        assertFalse(swipe.drag(0, 110));
    }

    @Test public void onlyDeliberateDistanceOrFlickCounts() {
        swipe.begin(300, 0, 0, 1, true);
        assertTrue(swipe.drag(250, 1));
        assertEquals(0, swipe.release(250, 1, 200, 400));
        swipe.begin(300, 0, 0, 1, true);
        assertTrue(swipe.drag(250, 1));
        assertEquals(1, swipe.release(250, 1, 40, 400));
        swipe.begin(300, 0, 0, 1, true);
        assertTrue(swipe.drag(200, 1));
        assertEquals(0, swipe.release(298, 1, 100, 400));
    }
}
