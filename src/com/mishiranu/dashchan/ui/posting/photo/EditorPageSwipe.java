package com.mishiranu.dashchan.ui.posting.photo;

import com.mishiranu.dashchan.widget.HorizontalPageScroll;

/** A page drag must own a fresh one-finger stream from DOWN. Distances are in pixels. */
public final class EditorPageSwipe {
    private final float slop, density;
    private float x, y;
    private long start;
    private boolean possible, locked;

    public EditorPageSwipe(float slop, float density) {
        this.slop = slop;
        this.density = density;
    }

    public void begin(float x, float y, long time, float zoom, boolean free) {
        this.x = x;
        this.y = y;
        start = time;
        possible = free && zoom == 1f;
        locked = false;
    }

    public void cancel() {
        possible = locked = false;
    }

    public boolean drag(float x, float y) {
        if (!possible) return false;
        if (!locked) {
            float dx = Math.abs(x - this.x), dy = Math.abs(y - this.y);
            if (Math.max(dx, dy) <= slop) return false;
            if (dx <= 1.4f * dy) {
                cancel();
                return false;
            }
            locked = true;
        }
        return true;
    }

    public float displacement(float x) { return x - this.x; }

    public int release(float x, float y, long time, int width) {
        long elapsed = Math.max(1L, time - start);
        return releaseWithVelocity(x, y, width, (int) (displacement(x) * 1000f / elapsed));
    }

    public int releaseWithVelocity(float x, float y, int width, int velocity) {
        boolean claimed = locked;
        cancel();
        float dx = displacement(x), distance = Math.abs(dx);
        if (!claimed || width <= 0 || distance <= 1.4f * Math.abs(y - this.y)) return 0;
        return HorizontalPageScroll.targetIndex(1, 3, width, (int) -dx, velocity,
                (int) (HorizontalPageScroll.FLING_DISTANCE_DP * density),
                (int) (HorizontalPageScroll.MIN_FLING_VELOCITY_DP * density)) - 1;
    }
}
