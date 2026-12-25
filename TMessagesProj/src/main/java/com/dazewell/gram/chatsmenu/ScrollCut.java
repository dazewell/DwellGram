package com.dazewell.gram.chatsmenu;

/** How tall a scrolling part of a menu is, so that its edge cuts a row in half when more rows follow. */
public final class ScrollCut {

    private ScrollCut() {}

    /**
     * The height for these items within the available one: all of them when they fit, else up to the middle of the
     * last row that reaches that far. Gaps (isRow false) are never cut on purpose, half a gap tells nothing.
     */
    public static int height(int[] heights, boolean[] isRow, int available) {
        int top = 0, cut = -1;
        for (int i = 0; i < heights.length; i++) {
            final int middle = top + heights[i] / 2;
            if (isRow[i] && middle <= available) {
                cut = middle;
            }
            top += heights[i];
        }
        if (top <= available) {
            return top;
        }
        return cut >= 0 ? cut : Math.max(0, available);
    }
}
