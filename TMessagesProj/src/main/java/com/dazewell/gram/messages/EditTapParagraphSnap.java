package com.dazewell.gram.messages;

import android.text.Layout;

import org.telegram.messenger.MessageObject;
import org.telegram.ui.Cells.ChatMessageTransitionParams;

import java.util.ArrayList;

/**
 * Double-tap edit: a tap on the empty line between paragraphs (or in the gap a paragraph break leaves
 * between two text blocks) has no character under it. Rather than give up and let the caret fall back to
 * the end of the text, snap to the nearest paragraph: the end of the one above or the start of the one below.
 */
public final class EditTapParagraphSnap {

    private EditTapParagraphSnap() {
    }

    /**
     * @param localY tap y relative to {@code hitBlock}'s top, in the same coordinates
     *               ChatMessageCell.getTextBlockOffsetForTap uses
     * @return an offset into the message text, or -1 when the tap is on (not above or below) a line that has text,
     *         which is not ours to handle
     */
    public static int offsetForBlankTap(ArrayList<MessageObject.TextLayoutBlock> blocks, ChatMessageTransitionParams tp,
                                        MessageObject.TextLayoutBlock hitBlock, int hitLine, int localY) {
        if (blocks == null || hitBlock == null || hitBlock.textLayout == null) {
            return -1;
        }
        final Layout hitLayout = hitBlock.textLayout;
        // above the line covers a quote or code header gap, where getLineForVertical clamps to line 0
        if (!isBlank(hitLayout, hitLine) && localY >= hitLayout.getLineTop(hitLine) && localY < hitLayout.getLineBottom(hitLine)) {
            return -1;
        }
        final float tapY = hitBlock.textYOffset(blocks, tp) + hitBlock.padTop + localY;

        int bestOffset = -1;
        float bestDistance = Float.MAX_VALUE;
        for (int b = 0; b < blocks.size(); b++) {
            final MessageObject.TextLayoutBlock block = blocks.get(b);
            final Layout layout = block.textLayout;
            if (layout == null) {
                continue;
            }
            // lines draw padTop below the block top (quote and code headers)
            final float blockTop = block.textYOffset(blocks, tp) + block.padTop;
            // a collapsed quote hides the lines past its collapsed height
            final int visibleHeight = block.height(tp);
            for (int line = 0; line < layout.getLineCount(); line++) {
                final int top = layout.getLineTop(line);
                if (top >= visibleHeight) {
                    break;
                }
                if (isBlank(layout, line)) {
                    continue;
                }
                final float lineTop = blockTop + top;
                final float lineBottom = blockTop + Math.min(layout.getLineBottom(line), visibleHeight);
                final float distance;
                final int offset;
                if (lineBottom <= tapY) {
                    distance = tapY - lineBottom;
                    offset = layout.getLineVisibleEnd(line);
                } else if (lineTop >= tapY) {
                    distance = lineTop - tapY;
                    offset = layout.getLineStart(line);
                } else {
                    distance = 0;
                    offset = layout.getLineVisibleEnd(line);
                }
                // strict < keeps the paragraph above on a tie
                if (distance < bestDistance) {
                    bestDistance = distance;
                    bestOffset = block.charactersOffset + offset;
                }
            }
        }
        return bestOffset;
    }

    private static boolean isBlank(Layout layout, int line) {
        return layout.getLineVisibleEnd(line) <= layout.getLineStart(line);
    }
}
