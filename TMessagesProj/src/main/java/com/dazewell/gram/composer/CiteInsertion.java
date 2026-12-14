package com.dazewell.gram.composer;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.URLSpan;

import org.telegram.ui.Components.QuoteSpan;
import org.telegram.ui.Components.TextStyleSpan;
import org.telegram.utils.code.highlight.CodeHighlighting;

/**
 * Places a Cite (#cite) quote block into a draft at the caret, keeping the blank-line spacing Cite has
 * always used: one blank line between the quote and text before it, topped up rather than doubled.
 */
public final class CiteInsertion {

    private CiteInsertion() {
    }

    /**
     * Inserts {@code cite} into {@code builder} at {@code pos} as a quote block and returns where the
     * caret should go: the line right after the quote. A negative or stale {@code pos} (no caret yet)
     * falls back to the end of the draft. A range selection inserts after it, never replacing it.
     */
    public static int insert(SpannableStringBuilder builder, int pos, CharSequence cite) {
        if (pos < 0 || pos > builder.length()) {
            pos = builder.length();
        }
        // A caret inside a quote, link, mention or code block would put the citation inside it,
        // so move past that block. Repeat, since its end can sit inside another one.
        boolean moved = true;
        while (moved) {
            moved = false;
            Object[] hosts = builder.getSpans(pos, pos, Object.class);
            for (int i = 0; i < hosts.length; i++) {
                if (!(hosts[i] instanceof QuoteSpan || hosts[i] instanceof URLSpan || hosts[i] instanceof CodeHighlighting.Span)) {
                    continue;
                }
                int hStart = builder.getSpanStart(hosts[i]);
                int hEnd = builder.getSpanEnd(hosts[i]);
                if (hStart < pos && pos < hEnd) {
                    pos = hEnd;
                    moved = true;
                }
            }
        }
        // Inserting inside a bold/italic/... run would stretch it over the citation, so split
        // each run that crosses the caret into two, the way removeStyle splits one.
        TextStyleSpan[] runs = builder.getSpans(pos, pos, TextStyleSpan.class);
        for (int i = 0; i < runs.length; i++) {
            int rStart = builder.getSpanStart(runs[i]);
            int rEnd = builder.getSpanEnd(runs[i]);
            if (rStart < pos && pos < rEnd) {
                builder.removeSpan(runs[i]);
                builder.setSpan(new TextStyleSpan(new TextStyleSpan.TextStyleRun(runs[i].getTextStyleRun())), rStart, pos, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                builder.setSpan(new TextStyleSpan(new TextStyleSpan.TextStyleRun(runs[i].getTextStyleRun())), pos, rEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        // Leave a blank line between the citation and text before it, so it reads as a separate
        // block rather than butting up against whatever was already typed. Top up however many
        // \n already precede the caret instead of always adding two, or a lone \n (e.g. the user
        // just pressed Enter) would end up with a double gap.
        if (pos > 0) {
            int trailingNewlines = 0;
            while (trailingNewlines < 2 && trailingNewlines < pos && builder.charAt(pos - 1 - trailingNewlines) == '\n') {
                trailingNewlines++;
            }
            for (int i = trailingNewlines; i < 2; i++) {
                builder.insert(pos++, "\n");
            }
        }
        int start = pos;
        builder.insert(pos, cite);
        int end = start + cite.length();
        // With text after the caret, leave the same blank line below the citation, and topped up
        // the same way. The caret then sits on that blank line, ready for the answer.
        if (end < builder.length()) {
            int leadingNewlines = 0;
            while (leadingNewlines < 2 && end + leadingNewlines < builder.length() && builder.charAt(end + leadingNewlines) == '\n') {
                leadingNewlines++;
            }
            for (int i = leadingNewlines; i < 2; i++) {
                builder.insert(end, "\n");
            }
        }
        // putQuoteToEditable always leaves a trailing \n after the quote, so typed text lands outside it,
        // and returns the offset just past that \n.
        return QuoteSpan.putQuoteToEditable(builder, start, end, false);
    }
}
