package com.dazewell.gram.composer;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import org.telegram.ui.Components.NumberTextView;

/**
 * Where the characters-left counter sits while the composer has its tools row: inside the field, at the end of the last
 * visible line, with the text wrapped clear of it. Upstream's spot, just above its send button, is under ours or across
 * the text, depending on where Send is set. Composers without a tools row keep upstream's spot.
 */
public final class ComposerCounter {

    // Room for three characters, so the text only wraps again past -99.
    private static final int MIN_GUTTER = 36;
    private static final int TEXT_GAP = 8;

    private ComposerCounter() {
    }

    /** The end padding that keeps the field's text clear of the counter, in px; 0 while the counter is hidden. */
    public static int gutterPx(@Nullable NumberTextView counter, boolean shown) {
        return counter == null || !shown ? 0 : Math.max(dp(MIN_GUTTER), width(counter) + dp(TEXT_GAP));
    }

    /** Lines the counter up with the field's end edge and its last visible line. Call after the field's margins are set. */
    public static void place(@Nullable NumberTextView counter, TextView field) {
        if (counter == null) {
            return;
        }
        final ViewGroup.MarginLayoutParams fieldParams = (ViewGroup.MarginLayoutParams) field.getLayoutParams();
        final FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) counter.getLayoutParams();
        final int width = width(counter);
        final int end = fieldParams.getMarginEnd();
        final int bottom = Math.round(fieldParams.bottomMargin + field.getPaddingBottom()
                + (field.getLineHeight() - params.height) / 2f - field.getTranslationY());
        if (params.width != width || params.rightMargin != end || params.bottomMargin != bottom) {
            params.width = width;
            params.rightMargin = end;
            params.bottomMargin = bottom;
            counter.setLayoutParams(params);
        }
    }

    // The box is as wide as the number, so the number stays against the end edge as it loses digits.
    private static int width(NumberTextView counter) {
        return (int) Math.ceil(counter.getTextWidth());
    }
}
