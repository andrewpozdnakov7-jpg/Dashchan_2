package com.mishiranu.dashchan.widget;

/** Shared horizontal media-paging geometry and OverScroller timing. */
public final class HorizontalPageScroll {
    public static final int FLING_DISTANCE_DP = 24;
    public static final int MIN_FLING_VELOCITY_DP = 400;
    private static final int MAX_SETTLE_DURATION = 600;

    private HorizontalPageScroll() {}

    public static int clamp(int position, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, position));
    }

    public static int targetIndex(int index, int count, int width, int deltaX, int velocity,
            int flingDistance, int minimumVelocity) {
        if (width <= 0 || count <= 0) return index;
        int target;
        if (Math.abs(deltaX) > flingDistance && Math.abs(velocity) > minimumVelocity) {
            // A reversal must settle on the current page rather than flinging through two pages.
            target = (long) deltaX * velocity > 0 ? index : velocity > 0 ? index - 1 : index + 1;
        } else {
            target = (int) (index + (float) deltaX / width + 0.5f);
        }
        return clamp(target, 0, count - 1);
    }

    public static int settleDuration(int delta, int width, int velocity, int minimumVelocity) {
        if (delta == 0 || width <= 0) return 0;
        int duration;
        if (Math.abs(velocity) > minimumVelocity) {
            duration = 4 * Math.round(1000 * Math.abs((float) delta / velocity));
        } else {
            duration = (int) (((float) Math.abs(delta) / width + 1) * 200);
        }
        return Math.min(duration, MAX_SETTLE_DURATION);
    }
}
