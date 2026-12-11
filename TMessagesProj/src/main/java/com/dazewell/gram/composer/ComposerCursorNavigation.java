package com.dazewell.gram.composer;

import android.icu.text.BreakIterator;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.ReplacementSpan;

import java.util.Locale;

/** Visual navigation with grapheme and inline-image boundaries for composer gestures. */
final class ComposerCursorNavigation {
    private final String value;
    private final boolean[] boundaries;
    private float desiredX = Float.NaN;
    private boolean[] wordStops;

    ComposerCursorNavigation(CharSequence text) {
        value = text.toString();
        boundaries = new boolean[value.length() + 1];
        BreakIterator iterator = BreakIterator.getCharacterInstance(Locale.getDefault());
        iterator.setText(value);
        for (int i = iterator.first(); i != BreakIterator.DONE; i = iterator.next()) {
            boundaries[i] = true;
        }
        if (text instanceof Spanned) {
            Spanned spans = (Spanned) text;
            for (ReplacementSpan span : spans.getSpans(0, text.length(), ReplacementSpan.class)) {
                int start = Math.max(0, spans.getSpanStart(span));
                int end = Math.min(text.length(), spans.getSpanEnd(span));
                for (int i = start + 1; i < end; i++) {
                    boundaries[i] = false;
                }
            }
        }
        boundaries[0] = boundaries[text.length()] = true;
    }

    int[] wordAt(int offset) {
        offset = Math.max(0, Math.min(value.length(), offset));
        if (value.isEmpty()) return null;
        BreakIterator iterator = BreakIterator.getWordInstance(Locale.getDefault());
        iterator.setText(value);
        int start = iterator.preceding(offset == value.length() ? offset : offset + 1);
        int end = iterator.following(start);
        // At the end of a word, prefer that word over the following space or punctuation.
        if (!hasWord(start, end) && offset == start && start > 0) {
            end = start;
            start = iterator.preceding(start);
        }
        if (!hasWord(start, end)) return null;
        // Word boundaries must not split graphemes or inline replacement spans either.
        while (start > 0 && !boundaries[start]) start--;
        while (end < value.length() && !boundaries[end]) end++;
        return new int[] { start, end };
    }

    /** Word starts and ends, plus both ends of the text, as caret stops for word steps. Built on first use. */
    private boolean[] wordStops() {
        if (wordStops != null) return wordStops;
        wordStops = new boolean[boundaries.length];
        wordStops[0] = wordStops[value.length()] = true;
        BreakIterator iterator = BreakIterator.getWordInstance(Locale.getDefault());
        iterator.setText(value);
        for (int start = iterator.first(), end = iterator.next(); end != BreakIterator.DONE; start = end, end = iterator.next()) {
            if (hasWord(start, end)) {
                wordStops[start] = wordStops[end] = true;
            }
        }
        // A stop inside a grapheme or an inline image is no place for the caret.
        for (int i = 0; i < wordStops.length; i++) {
            wordStops[i] &= boundaries[i];
        }
        return wordStops;
    }

    /** Logical next or previous word stop; the caller maps left and right onto that per paragraph direction. */
    int moveWord(int focus, boolean forward) {
        desiredX = Float.NaN;
        boolean[] stops = wordStops();
        focus = Math.max(0, Math.min(stops.length - 1, focus));
        int step = forward ? 1 : -1;
        for (int i = focus + step; i >= 0 && i < stops.length; i += step) {
            if (stops[i]) return i;
        }
        return focus;
    }

    private boolean hasWord(int start, int end) {
        for (int i = start; i < end; i += Character.charCount(value.codePointAt(i))) {
            if (Character.isLetterOrDigit(value.codePointAt(i))) {
                return true;
            }
        }
        return false;
    }

    int move(Layout layout, int focus, int direction) {
        focus = Math.max(0, Math.min(boundaries.length - 1, focus));
        if (direction == 0 || direction == 1) {
            desiredX = Float.NaN;
            int next = focus;
            // Layout knows the visual order at bidi runs and wrapped line edges.
            for (int remaining = boundaries.length; remaining > 0; remaining--) {
                int candidate = direction == 0 ? layout.getOffsetToLeftOf(next) : layout.getOffsetToRightOf(next);
                if (candidate == next || candidate < 0 || candidate >= boundaries.length) {
                    return focus;
                }
                if (boundaries[candidate]) {
                    return candidate;
                }
                next = candidate;
            }
            return focus;
        }
        int line = layout.getLineForOffset(focus);
        int target = line + (direction == 2 ? -1 : 1);
        // Captured before an edge jump too, so dragging back returns to the column the drag started at.
        if (Float.isNaN(desiredX)) {
            desiredX = layout.getPrimaryHorizontal(focus);
        }
        // Past the first or last line, go to that end of the text, as text editors do,
        // so the last line can be selected without a sideways drag.
        if (target < 0) return 0;
        if (target >= layout.getLineCount()) return boundaries.length - 1;
        int candidate = layout.getOffsetForHorizontal(target, desiredX);
        if (boundaries[candidate]) {
            return candidate;
        }
        int left = candidate, right = candidate;
        while (left > 0 && !boundaries[left]) left--;
        while (right + 1 < boundaries.length && !boundaries[right]) right++;
        boolean leftOnLine = layout.getLineForOffset(left) == target;
        boolean rightOnLine = layout.getLineForOffset(right) == target;
        if (!leftOnLine && !rightOnLine) return focus;
        if (!leftOnLine) return right;
        if (!rightOnLine) return left;
        return Math.abs(layout.getPrimaryHorizontal(left) - desiredX)
                <= Math.abs(layout.getPrimaryHorizontal(right) - desiredX) ? left : right;
    }
}
