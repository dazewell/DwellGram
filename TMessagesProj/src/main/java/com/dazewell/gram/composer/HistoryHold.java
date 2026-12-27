package com.dazewell.gram.composer;

/** How far a chat held in place still has to move when the keyboard or the composer grows over the message being answered. */
public final class HistoryHold {

    private HistoryHold() {}

    /**
     * How far to move the messages up, in pixels.
     *
     * @param growth    how much taller the covered bottom of the list has become, negative when it shrank
     * @param roomBelow from the bottom of the message to the top of the composer, before the growth
     * @param roomAbove from the header to the top of the message, before the growth
     */
    public static int lift(int growth, int roomBelow, int roomAbove) {
        final int covered = growth - Math.max(0, roomBelow);
        // a message taller than the room left keeps its top in sight rather than its bottom
        return Math.max(0, Math.min(covered, roomAbove));
    }
}
