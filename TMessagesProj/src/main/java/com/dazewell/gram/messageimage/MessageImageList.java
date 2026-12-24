package com.dazewell.gram.messageimage;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.GridLayoutManagerFixed;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessageObject;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Components.RecyclerListView;

/**
 * The card's messages, newest at position 0 like in the chat. An album's cells draw only their own photo and leave
 * the shared bubble, name, caption, reactions and time to the list, so this does ChatActivity's part of that: the
 * grid its layout manager makes, and the drawing before and after the cells. MessageEntityView does the same for one
 * album in a story.
 */
@SuppressLint("ViewConstructor")
class MessageImageList extends RecyclerListView {

    private final MessageImageContent content;

    MessageImageList(Context context, MessageImageContent content, Theme.ResourcesProvider resources) {
        super(context, resources);
        this.content = content;
        setClipChildren(false); // photos and captions reach past their own cell
        GridLayoutManagerFixed layout = new GridLayoutManagerFixed(context, 1000, LinearLayoutManager.VERTICAL, true) {
            @Override
            public boolean shouldLayoutChildFromOpositeSide(View child) {
                return child instanceof ChatMessageCell && !((ChatMessageCell) child).getMessageObject().isOutOwner();
            }

            @Override
            protected boolean hasSiblingChild(int position) {
                MessageObject message = messageAt(position);
                MessageObject.GroupedMessages group = message == null ? null : content.group(message);
                if (group == null) {
                    return false;
                }
                MessageObject.GroupedMessagePosition pos = group.getPosition(message);
                if (pos.minX == pos.maxX || pos.minY != pos.maxY || pos.minY == 0) {
                    return false;
                }
                for (MessageObject.GroupedMessagePosition p : group.posArray) {
                    if (p != pos && p.minY <= pos.minY && p.maxY >= pos.minY) {
                        return true;
                    }
                }
                return false;
            }
        };
        layout.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                MessageObject message = messageAt(position);
                MessageObject.GroupedMessages group = message == null ? null : content.group(message);
                return group == null ? 1000 : group.getPosition(message).spanSize;
            }
        });
        setLayoutManager(layout);
        addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(@NonNull Rect outRect, @NonNull View view, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
                outRect.set(0, 0, 0, view instanceof ChatMessageCell ? -overlap((ChatMessageCell) view) : 0);
            }
        });
    }

    private MessageObject messageAt(int position) {
        int i = content.messages.size() - 1 - position;
        return i >= 0 && i < content.messages.size() ? content.messages.get(i) : null;
    }

    /** How far a tall photo runs down beside the rows next to it (the chat list's item decoration). */
    private static int overlap(ChatMessageCell cell) {
        MessageObject.GroupedMessages group = cell.getCurrentMessagesGroup();
        MessageObject.GroupedMessagePosition position = cell.getCurrentPosition();
        if (group == null || position == null || position.siblingHeights == null) {
            return 0;
        }
        float maxHeight = Math.max(AndroidUtilities.displaySize.x, AndroidUtilities.displaySize.y) * 0.5f;
        int h = cell.getExtraInsetHeight();
        for (float sibling : position.siblingHeights) {
            h += (int) Math.ceil(maxHeight * sibling);
        }
        h += (position.maxY - position.minY) * Math.round(7 * AndroidUtilities.density);
        for (MessageObject.GroupedMessagePosition pos : group.posArray) {
            if (pos.minY == position.minY && (pos.minX != position.minX || pos.maxX != position.maxX || pos.maxY != position.maxY)) {
                h -= (int) Math.ceil(maxHeight * pos.ph) - dp(4);
                break;
            }
        }
        return h;
    }

    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {
        for (int i = 0; i < getChildCount(); i++) {
            ChatMessageCell cell = albumCell(i);
            // once per album, on its first photo
            if (cell != null && cell.getCurrentMessagesGroup().messages.get(0) == cell.getMessageObject()) {
                drawBubble(canvas, cell.getCurrentMessagesGroup());
            }
        }
        super.dispatchDraw(canvas);
        for (int i = 0; i < getChildCount(); i++) {
            ChatMessageCell cell = albumCell(i);
            if (cell != null) {
                canvas.save();
                canvas.translate(cell.getX(), cell.getY() + cell.getPaddingTop());
                drawShared(canvas, cell);
                canvas.restore();
            }
        }
    }

    private ChatMessageCell albumCell(int child) {
        View view = getChildAt(child);
        ChatMessageCell cell = view instanceof ChatMessageCell ? (ChatMessageCell) view : null;
        return cell != null && cell.getCurrentMessagesGroup() != null && cell.getCurrentPosition() != null ? cell : null;
    }

    private void drawBubble(Canvas canvas, MessageObject.GroupedMessages group) {
        int left = Integer.MAX_VALUE, top = Integer.MAX_VALUE, right = Integer.MIN_VALUE, bottom = Integer.MIN_VALUE;
        boolean pinnedTop = false, pinnedBottom = false;
        ChatMessageCell any = null;
        for (int i = 0; i < getChildCount(); i++) {
            ChatMessageCell cell = albumCell(i);
            if (cell == null || cell.getCurrentMessagesGroup() != group) {
                continue;
            }
            any = cell;
            int flags = cell.getCurrentPosition().flags;
            boolean first = (flags & MessageObject.POSITION_FLAG_TOP) != 0, last = (flags & MessageObject.POSITION_FLAG_BOTTOM) != 0;
            int y = cell.getTop() + cell.getPaddingTop();
            left = Math.min(left, cell.getLeft() + cell.getBackgroundDrawableLeft());
            right = Math.max(right, cell.getLeft() + cell.getBackgroundDrawableRight());
            top = Math.min(top, y + cell.getBackgroundDrawableTop() - (first ? 0 : dp(10)));
            bottom = Math.max(bottom, y + cell.getBackgroundDrawableBottom() + (last ? 0 : dp(10)));
            // the rows in between are always pinned; the edge ones know the neighbours outside
            if (first) {
                pinnedTop = cell.isPinnedTop();
            }
            if (last) {
                pinnedBottom = cell.isPinnedBottom();
            }
        }
        if (any != null) {
            any.drawBackground(canvas, left, top, right, bottom, pinnedTop, pinnedBottom, false, 0);
            group.transitionParams.drawCaptionLayout = group.hasCaption;
        }
    }

    private static void drawShared(Canvas canvas, ChatMessageCell cell) {
        MessageObject.GroupedMessagePosition position = cell.getCurrentPosition();
        boolean leftmost = (position.flags & MessageObject.POSITION_FLAG_LEFT) != 0;
        if (position.last) {
            cell.drawTime(canvas, 1f, true);
        }
        if (position.minX == 0 && position.minY == 0 && cell.hasNameLayout()) {
            cell.drawNamesLayout(canvas, 1f);
        }
        if ((position.flags & cell.captionFlag()) != 0) {
            cell.drawCaptionLayout(canvas, !leftmost, 1f);
        }
        if (leftmost && (position.flags & MessageObject.POSITION_FLAG_BOTTOM) != 0) {
            cell.drawReactionsLayout(canvas, 1f, null);
        }
    }
}
