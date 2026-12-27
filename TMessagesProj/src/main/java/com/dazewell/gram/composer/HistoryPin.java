package com.dazewell.gram.composer;

import android.view.View;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessageObject;
import org.telegram.ui.Cells.ChatActionCell;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Components.RecyclerListView;

import xyz.nextalone.nagram.NaConfig;

/**
 * Keeps the messages still on screen while the keyboard, the emoji panel or the composer changes how much of the chat
 * list's bottom is covered. The list is bottom-anchored, so its bottom padding would move every message. Instead one of
 * them is pinned to its place on the screen. A pin lasts until the list is laid out: the padding can change several times
 * before that, and the next frame pins afresh from where the messages stand.
 * <p>
 * With {@code NaConfig.keepChatStill} off only the composer's own resizing holds the messages, and only in a chat
 * scrolled up from its newest one (#fullscreen-input). A keyboard moving along with that resize is held too, a keyboard
 * alone moves the chat.
 */
public final class HistoryPin {

    private int lastPadding = -1;
    private int lastComposerHeight = -1;
    private boolean composerResize; // with the setting off: a resize to hold the messages through is running
    private boolean active;
    private boolean scrolling; // the pin's own scroll is being requested
    private boolean blocked; // the list has a move the pin did not make and that isn't laid out yet
    private int position;
    private int offset;
    private int startPadding;
    private boolean hasTarget; // the message being answered or edited is on screen, and must stay uncovered
    private int roomBelow;
    private int roomAbove;

    /** The list stands where its last move put it. */
    public void onLaidOut() {
        active = blocked = false;
    }

    /** A scroll to a position was requested. Any but the pin's own wins over the pin, which would undo it. */
    public void onScrollRequested() {
        if (!scrolling) {
            active = composerResize = false;
            blocked = true;
        }
    }

    /**
     * Called before the list gets a new bottom padding, returns whether {@link #hold} has to follow once it has it.
     *
     * @param folding the composer folds to one row or back, which the keyboard comes with
     * @param target  the message being answered or edited
     */
    public boolean onPaddingChange(RecyclerListView list, LinearLayoutManager layoutManager, int padding, int paddingTop,
                                   int composerHeight, boolean folding, @Nullable MessageObject target) {
        final boolean always = NaConfig.INSTANCE.getKeepChatStill().Bool();
        final boolean moving = lastPadding >= 0 && padding != lastPadding;
        final boolean resizing = lastComposerHeight >= 0 && composerHeight != lastComposerHeight;
        lastComposerHeight = composerHeight;
        if (always || !moving && !resizing) {
            composerResize = false;
        } else if (resizing && !folding && !blocked && layoutManager != null && layoutManager.findFirstVisibleItemPosition() != 0) {
            composerResize = true;
        }
        if (moving && !active) {
            // a list that isn't reversed hangs from its top and doesn't move
            if ((always || composerResize) && !blocked && layoutManager != null && layoutManager.getReverseLayout()
                    && !list.isFastScrollAnimationRunning() && list.getScrollState() == RecyclerView.SCROLL_STATE_IDLE) {
                pin(list, layoutManager, padding > lastPadding, paddingTop, always ? target : null);
            }
            blocked = !active;
        }
        lastPadding = padding;
        return moving && active;
    }

    public void hold(LinearLayoutManager layoutManager) {
        final int growth = lastPadding - startPadding;
        final int lift = hasTarget ? HistoryHold.lift(growth, roomBelow, roomAbove) : 0;
        scrolling = true;
        layoutManager.scrollToPositionWithOffset(position, offset - growth + lift);
        scrolling = false;
    }

    private void pin(RecyclerListView list, LinearLayoutManager layoutManager, boolean growing, int paddingTop, MessageObject target) {
        final int listBottom = list.getMeasuredHeight() - list.getPaddingBottom();
        View pin = null;
        boolean pinInAlbum = false; // a last resort: an album's row can be laid out from another of its cells
        int targetTop = Integer.MAX_VALUE;
        int targetBottom = Integer.MIN_VALUE;
        for (int i = 0; i < list.getChildCount(); i++) {
            final View child = list.getChildAt(i);
            final MessageObject message = child instanceof ChatMessageCell ? ((ChatMessageCell) child).getMessageObject()
                : child instanceof ChatActionCell ? ((ChatActionCell) child).getMessageObject() : null;
            if (message == null || list.getChildAdapterPosition(child) < 0) {
                continue;
            }
            if (pin == null || pinInAlbum && message.getGroupId() == 0) {
                pin = child;
                pinInAlbum = message.getGroupId() != 0;
            }
            if (target != null && message.getDialogId() == target.getDialogId() && (message.getId() == target.getId()
                    || target.getGroupId() != 0 && message.getGroupId() == target.getGroupId())) {
                targetTop = Math.min(targetTop, child.getTop());
                targetBottom = Math.max(targetBottom, child.getBottom());
            }
        }
        if (pin == null) {
            return;
        }
        // rows behind the keyboard are children too, and one the user scrolled away from is not brought back
        hasTarget = targetTop < listBottom && targetBottom > paddingTop;
        if (!composerResize && (!growing || !hasTarget) && layoutManager.findFirstVisibleItemPosition() == 0) {
            // At the end of the newest message the chat follows the composer, scrolled up inside it the chat stays put.
            final View newest = layoutManager.findViewByPosition(0);
            if (newest == null || newest.getBottom() <= listBottom + AndroidUtilities.dp(5)) {
                return;
            }
        }
        roomBelow = listBottom - targetBottom;
        roomAbove = targetTop - paddingTop;
        position = list.getChildAdapterPosition(pin);
        offset = listBottom - pin.getBottom();
        startPadding = lastPadding;
        active = true;
    }
}
