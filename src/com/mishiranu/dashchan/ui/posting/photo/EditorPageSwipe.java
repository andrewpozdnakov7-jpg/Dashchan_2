package com.mishiranu.dashchan.ui.posting.photo;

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
        boolean claimed = locked;
        cancel();
        float dx = displacement(x), distance = Math.abs(dx);
        if (!claimed || width <= 0 || distance <= 1.4f * Math.abs(y - this.y)) return 0;
        float threshold = Math.max(48 * density, Math.min(112 * density, width * .20f));
        long elapsed = Math.max(1L, time - start);
        boolean flick = distance >= 24 * density && distance * 1000f >= 900 * density * elapsed;
        return distance >= threshold || flick ? (dx < 0 ? 1 : -1) : 0;
    }
}
