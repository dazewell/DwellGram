package com.dazewell.gram.headercollapse;

/** The timing and width rules behind {@link HeaderCollapse}. No Android or Telegram imports, so tests/ can run it without a phone. */
final class HeaderCollapseMath {

    private HeaderCollapseMath() {
    }

    /** Where a part that plays between {@code from} and {@code to} of the whole move is, 0 to 1. */
    static float part(float progress, float from, float to) {
        return Math.max(0f, Math.min(1f, (progress - from) / (to - from)));
    }

    /**
     * Shares one line between the name and the status: {name width, status width}. The status gives way first, down to
     * {@code minStatus}, and only then does the name shorten.
     */
    static int[] share(int available, int name, int status, int gap, int minStatus) {
        available = Math.max(0, available);
        if (status <= 0) {
            return new int[]{Math.min(name, available), 0};
        }
        final int room = Math.max(0, available - gap);
        final int statusWidth = Math.min(room, Math.min(status, Math.max(room - name, minStatus)));
        return new int[]{Math.min(name, room - statusWidth), statusWidth};
    }
}
