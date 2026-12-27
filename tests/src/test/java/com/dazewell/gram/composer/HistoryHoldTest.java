package com.dazewell.gram.composer;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class HistoryHoldTest {

    @Test
    public void messageAboveTheKeyboardStays() {
        assertEquals(0, HistoryHold.lift(800, 900, 100));
        assertEquals(0, HistoryHold.lift(800, 800, 100));
    }

    @Test
    public void coveredMessageMovesJustEnough() {
        assertEquals(500, HistoryHold.lift(800, 300, 1000));
        // the newest message, right above the composer
        assertEquals(800, HistoryHold.lift(800, 0, 1000));
    }

    @Test
    public void messageAlreadyPartlyCoveredStaysAsVisibleAsItWas() {
        assertEquals(800, HistoryHold.lift(800, -40, 1000));
    }

    @Test
    public void neverPushesTheTopUnderTheHeader() {
        assertEquals(200, HistoryHold.lift(800, 0, 200));
        assertEquals(0, HistoryHold.lift(800, 0, -50));
    }

    @Test
    public void nothingToDoWhenTheKeyboardCloses() {
        assertEquals(0, HistoryHold.lift(-800, 0, 1000));
        assertEquals(0, HistoryHold.lift(0, 0, 1000));
    }
}
