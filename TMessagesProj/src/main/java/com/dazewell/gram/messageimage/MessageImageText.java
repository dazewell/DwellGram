package com.dazewell.gram.messageimage;

/** Which characters a picture of a selected fragment keeps, and where the message's formatting lands in it. */
final class MessageImageText {

    private MessageImageText() {
    }

    /** {start, end} without the blanks at either edge, or null when nothing readable is selected. */
    static int[] trim(String text, int start, int end) {
        if (text == null) {
            return null;
        }
        start = Math.max(0, start);
        end = Math.min(end, text.length());
        while (start < end && Character.isWhitespace(text.charAt(start))) {
            start++;
        }
        while (end > start && Character.isWhitespace(text.charAt(end - 1))) {
            end--;
        }
        return start < end ? new int[]{start, end} : null;
    }

    /** {offset, length} of a formatting run inside the fragment [start, end), or null when it lies outside. */
    static int[] clip(int offset, int length, int start, int end) {
        int from = Math.max(offset, start), to = Math.min(offset + length, end);
        return from < to ? new int[]{from - start, to - from} : null;
    }
}
