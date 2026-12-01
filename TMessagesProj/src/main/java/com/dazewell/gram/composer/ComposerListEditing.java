package com.dazewell.gram.composer;

import java.util.ArrayList;
import java.util.List;

final class ComposerListEditing {

    record Item(int start, int prefixEnd, int end, int number, char bullet) {
        boolean followedBy(Item next) {
            return end + 1 == next.start && (number == 0
                    ? next.number == 0 && next.bullet == bullet
                    : next.number > 1 && next.number - 1 == number);
        }
    }

    record Edit(int start, int end, String replacement) {}

    record Plan(List<Edit> edits, int caret) {}

    interface ParagraphFilter {
        boolean allowsList(int start, int end);
    }

    static List<Item> items(CharSequence text, ParagraphFilter filter) {
        List<Item> items = new ArrayList<>();
        Item previous = null;
        int start = 0;
        while (start < text.length()) {
            int end = start;
            while (end < text.length() && text.charAt(end) != '\n') {
                end++;
            }
            Item item = marker(text, start, end);
            if (item != null && (item.number <= 1 || previous != null && previous.followedBy(item))
                    && filter.allowsList(start, end)) {
                items.add(item);
                previous = item;
            } else {
                previous = null;
            }
            start = end + 1;
        }
        return items;
    }

    private static Item marker(CharSequence text, int start, int end) {
        if (end - start < 2) {
            return null;
        }
        char first = text.charAt(start);
        if ((first == '*' || first == '-') && text.charAt(start + 1) == ' ') {
            return new Item(start, start + 2, end, 0, first);
        }
        if (first < '1' || first > '9') {
            return null;
        }
        int number = 0;
        int offset = start;
        while (offset < end) {
            int digit = text.charAt(offset) - '0';
            if (digit < 0 || digit > 9) {
                break;
            }
            if (number > (Integer.MAX_VALUE - digit) / 10) {
                return null;
            }
            number = number * 10 + digit;
            offset++;
        }
        if (end - offset >= 2 && text.charAt(offset) == '.' && text.charAt(offset + 1) == ' ') {
            return new Item(start, offset + 2, end, number, '\0');
        }
        return null;
    }

    static Plan enter(CharSequence text, int newline, ParagraphFilter filter) {
        // Reconstruct the old line boundaries so Enter in the middle of an item can split it.
        List<Item> items = items(new StringBuilder(text).deleteCharAt(newline), filter);
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            if (newline < item.prefixEnd || newline > item.end) {
                continue;
            }
            int nextLine = newline + 1;
            List<Edit> edits = new ArrayList<>();
            if (item.prefixEnd == item.end) {
                boolean followedByItem = i + 1 < items.size() && item.followedBy(items.get(i + 1));
                edits.add(new Edit(item.start, nextLine + (followedByItem ? 1 : 0), ""));
                shiftNumbers(items, i + 1, item, 1, -1, edits);
                return new Plan(edits, caretAfterRemovingEmptyItem(items, i, followedByItem));
            } else {
                String prefix = item.number == 0 ? item.bullet + " " : (item.number + 1) + ". ";
                edits.add(new Edit(nextLine, nextLine, prefix));
                shiftNumbers(items, i + 1, item, 1, 1, edits);
                return new Plan(edits, nextLine + prefix.length());
            }
        }
        return new Plan(List.of(), -1);
    }

    static Plan delete(List<Item> items, CharSequence text, int start, int end) {
        List<Edit> edits = new ArrayList<>();
        int removed = 0;
        Item previous = null;
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            if (previous == null || !previous.followedBy(item)) {
                removed = 0;
            }
            if (item.start >= end) {
                if (removed > 0) {
                    int mappedStart = item.start - (end - start);
                    if (mappedStart == start + 1 && text.charAt(start) == '\n' && isLineStart(text, start)) {
                        // Cutting the entire item can leave its separator behind.
                        edits.add(new Edit(start, start + 1, ""));
                    }
                    if (isLineStart(text, mappedStart)) {
                        shiftNumbers(items, i, previous, start - end, -removed, edits);
                    }
                }
                break;
            }
            if (start <= item.start && item.end <= end) {
                removed++;
            } else if (item.prefixEnd == item.end && start == item.end - 1 && end == item.end) {
                boolean followedByItem = i + 1 < items.size() && item.followedBy(items.get(i + 1));
                edits.add(new Edit(item.start, start + (followedByItem ? 1 : 0), ""));
                shiftNumbers(items, i + 1, item, -1, -1, edits);
                return new Plan(edits, caretAfterRemovingEmptyItem(items, i, followedByItem));
            }
            previous = item;
        }
        return new Plan(edits, -1);
    }

    private static int caretAfterRemovingEmptyItem(List<Item> items, int index, boolean followedByItem) {
        Item item = items.get(index);
        if (!followedByItem) {
            return item.start;
        }
        if (index > 0 && items.get(index - 1).followedBy(item)) {
            return items.get(index - 1).end;
        }
        // The following item takes over this line and, for numbers, this marker.
        return item.prefixEnd;
    }

    private static boolean isLineStart(CharSequence text, int offset) {
        return offset == 0 || text.charAt(offset - 1) == '\n';
    }

    private static void shiftNumbers(List<Item> items, int index, Item previous, int offset, int delta, List<Edit> edits) {
        for (int i = index; i < items.size(); i++) {
            Item item = items.get(i);
            if (item.number == 0 || !previous.followedBy(item)) {
                break;
            }
            edits.add(new Edit(item.start + offset, item.prefixEnd - 2 + offset, Integer.toString(item.number + delta)));
            previous = item;
        }
    }
}
