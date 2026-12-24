package com.dazewell.gram.messageimage;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class MessageImageTextTest {

    @Test
    public void trimDropsBlanksAtTheEdgesOnly() {
        assertArrayEquals(new int[]{2, 5}, MessageImageText.trim("a b c d", 1, 6));
        assertArrayEquals(new int[]{0, 7}, MessageImageText.trim("a b c d", 0, 7));
    }

    @Test
    public void trimRefusesABlankOrMissingSelection() {
        assertNull(MessageImageText.trim("a \n b", 1, 4));
        assertNull(MessageImageText.trim("abc", 2, 2));
        assertNull(MessageImageText.trim(null, 0, 1));
    }

    @Test
    public void trimClampsARangeTheTextNoLongerHas() {
        assertArrayEquals(new int[]{1, 3}, MessageImageText.trim("abc", 1, 9));
        assertNull(MessageImageText.trim("abc", 5, 9));
    }

    @Test
    public void clipMovesFormattingIntoTheFragment() {
        assertArrayEquals(new int[]{2, 3}, MessageImageText.clip(12, 3, 10, 20));
    }

    @Test
    public void clipCutsFormattingThatSticksOut() {
        assertArrayEquals(new int[]{0, 2}, MessageImageText.clip(5, 7, 10, 20));
        assertArrayEquals(new int[]{8, 2}, MessageImageText.clip(18, 7, 10, 20));
        assertArrayEquals(new int[]{0, 10}, MessageImageText.clip(0, 50, 10, 20));
    }

    @Test
    public void clipDropsFormattingThatOnlyTouches() {
        assertNull(MessageImageText.clip(5, 5, 10, 20));
        assertNull(MessageImageText.clip(20, 5, 10, 20));
    }
}
