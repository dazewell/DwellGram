package com.dazewell.gram.composer;

import android.graphics.Canvas;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.text.Editable;
import android.text.Layout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.TextStyleSpan;

/**
 * A faint rounded box behind monospace runs in an edit field. Monospace alone is
 * hard to spot while typing, so inline code looked like plain text until it was sent.
 */
public final class InlineCodeBackground {

    private static final Path path = new Path();
    private static Paint paint;

    private InlineCodeBackground() {
    }

    // Main thread only, from onDraw. offsetY is the field's gravity offset, the same one its spoilers use.
    public static void draw(Canvas canvas, TextView view, int offsetY) {
        final Layout layout = view.getLayout();
        final Editable text = view.getEditableText();
        if (layout == null || text == null || text.length() == 0) {
            return;
        }
        final TextStyleSpan[] spans = text.getSpans(0, text.length(), TextStyleSpan.class);
        if (spans.length == 0) {
            return;
        }
        path.rewind();
        boolean any = false;
        for (TextStyleSpan span : spans) {
            if ((span.getStyleFlags() & TextStyleSpan.FLAG_STYLE_MONO) == 0) {
                continue;
            }
            final int from = text.getSpanStart(span);
            final int to = text.getSpanEnd(span);
            if (from < 0 || from >= to) {
                continue;
            }
            // One rect per line, never getSelectionPath: an end on a line's last offset is also the next line's
            // start, so that API treats it as a two-line range and fills out to the field's edge.
            final int lastLine = layout.getLineForOffset(to);
            for (int i = layout.getLineForOffset(from); i <= lastLine; i++) {
                final int start = Math.max(from, layout.getLineStart(i));
                int end = Math.min(to, layout.getLineEnd(i));
                if (end > start && text.charAt(end - 1) == '\n') {
                    end--;
                }
                if (end <= start) {
                    continue;
                }
                final float x0 = layout.getPrimaryHorizontal(start);
                final float x1;
                if (end == layout.getLineEnd(i) && i < layout.getLineCount() - 1) {
                    // Soft wrap: getPrimaryHorizontal(end) would read the next line's start.
                    x1 = layout.getParagraphDirection(i) == Layout.DIR_RIGHT_TO_LEFT ? layout.getLineLeft(i) : layout.getLineRight(i);
                } else {
                    x1 = layout.getPrimaryHorizontal(end);
                }
                if (x0 == x1) {
                    continue;
                }
                path.addRect(Math.min(x0, x1), layout.getLineTop(i), Math.max(x0, x1), layout.getLineBottom(i), Path.Direction.CW);
                any = true;
            }
        }
        if (!any) {
            return;
        }
        if (paint == null) {
            paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setStyle(Paint.Style.FILL);
            paint.setPathEffect(new CornerPathEffect(AndroidUtilities.dp(4)));
        }
        paint.setColor(Theme.multAlpha(view.getCurrentTextColor(), .12f));
        canvas.save();
        canvas.translate(view.getPaddingLeft(), offsetY);
        canvas.drawPath(path, paint);
        canvas.restore();
    }
}
