package com.tarek.tunedwallpaper;

/** Coordinate math shared by touch and launcher-offset animation paths. */
final class SwipePosition {
    private SwipePosition() {}
    static float clamp(float travel) { return Math.max(-1f, Math.min(1f, travel)); }
    static boolean changed(float before, float after) { return Math.abs(after-before)>0.0001f; }
    static float travel(float anchor, float offset, float step) {
        return step > 0f ? clamp((anchor-offset)/step) : 0f;
    }
    static int count(float step) {
        return step > 0f && step <= 1f ? Math.min(100,1+Math.round(1f/step)) : 1;
    }
    static int page(float offset, float step) {
        int count=count(step);
        return count>1 ? Math.max(1,Math.min(count,1+Math.round(offset/step))) : 1;
    }
}
