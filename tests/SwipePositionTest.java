package com.tarek.tunedwallpaper;

public final class SwipePositionTest {
    private static void check(boolean expr) { if (!expr) throw new AssertionError(); }
    private static void approximate(float expected, float actual) { check(Math.abs(expected-actual)<0.001f); }
    public static void main(String[] args) {
        check(!SwipePosition.changed(.5f,.5f));
        check(SwipePosition.changed(.5f,.6f));
        approximate(-.5f,SwipePosition.travel(0f,.25f,.5f));
        approximate(.5f,SwipePosition.travel(.5f,.25f,.5f));
        approximate(-1f,SwipePosition.travel(0f,1f,.5f));
        approximate(0f,SwipePosition.travel(0f,.4f,0f));
        check(SwipePosition.count(.5f)==3);
        check(SwipePosition.page(.5f,.5f)==2);
        check(SwipePosition.page(1f,.5f)==3);
        System.out.println("Swipe coordinate regression: PASS");
    }
}
