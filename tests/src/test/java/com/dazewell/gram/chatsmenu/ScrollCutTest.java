package com.dazewell.gram.chatsmenu;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;

public class ScrollCutTest {

    private static int rows(int count, int available) {
        final int[] heights = new int[count];
        final boolean[] isRow = new boolean[count];
        Arrays.fill(heights, 48);
        Arrays.fill(isRow, true);
        return ScrollCut.height(heights, isRow, available);
    }

    @Test
    public void everythingFits() {
        assertEquals(240, rows(5, 240));
        assertEquals(96, rows(2, 500));
        assertEquals(0, rows(0, 100));
    }

    @Test
    public void overflowEndsInTheMiddleOfARow() {
        // room for exactly five rows would look complete
        assertEquals(4 * 48 + 24, rows(6, 240));
        assertEquals(4 * 48 + 24, rows(6, 263));
        assertEquals(5 * 48 + 24, rows(6, 264));
    }

    @Test
    public void neverCutsInsideAGap() {
        final int[] heights = {48, 8, 48};
        final boolean[] isRow = {true, false, true};
        assertEquals(24, ScrollCut.height(heights, isRow, 54));
        assertEquals(80, ScrollCut.height(heights, isRow, 90));
    }

    @Test
    public void lessRoomThanHalfARow() {
        assertEquals(10, rows(3, 10));
        assertEquals(0, rows(3, -20));
    }
}
