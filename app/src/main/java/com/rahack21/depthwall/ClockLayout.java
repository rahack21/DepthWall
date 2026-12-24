package com.rahack21.depthwall;

/**
 * Where the clock sits, in screen fractions. Position runs from one edge of the screen to
 * the other, so the clock is always fully visible whatever its size. No Android classes.
 */
final class ClockLayout {
    static final int MIN_SIZE = 30, MAX_SIZE = 115;
    float left, top, width, height;

    /** x and y are 0..1000, size is a percentage, screen is width / height. */
    ClockLayout(int x, int y, int size, float screen) {
        width = 0.84f * size / 100f;
        height = width * 0.5f * screen;
        // On a wide screen the clock would otherwise be taller than the display.
        float k = Math.min(1f, 0.9f / height);
        width *= k;
        height *= k;
        left = (1f - width) * x / 1000f;
        top = (1f - height) * y / 1000f;
    }

    boolean contains(float px, float py) {
        return px >= left && px <= left + width && py >= top && py <= top + height;
    }

    /** Position after moving by a fraction of the screen. */
    int movedX(int x, float by) {
        return limit(x + by * 1000f / Math.max(0.05f, 1f - width));
    }

    int movedY(int y, float by) {
        return limit(y + by * 1000f / Math.max(0.05f, 1f - height));
    }

    static int size(float percent) {
        return Math.max(MIN_SIZE, Math.min(MAX_SIZE, Math.round(percent)));
    }

    private static int limit(float v) {
        return Math.max(0, Math.min(1000, Math.round(v)));
    }
}
