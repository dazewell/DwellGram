package com.dazewell.gram.messageimage;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.collection.LongSparseArray;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.GridLayoutManagerFixed;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Stories.recorder.StoryEntry;

import java.util.ArrayList;

/**
 * The selected messages drawn as real chat bubbles on the chat's wallpaper. The preview shows this view and the
 * exported picture is this same view drawn into a bitmap, so what you see is what gets copied.
 * It has to be attached to a window: a cell only wires up its photos, custom emoji and reactions once attached
 * (ChatMessageCell.checkImageReceiversAttachState).
 */
@SuppressLint("ViewConstructor")
class MessageImageCard extends FrameLayout {

    private final ChatActivity chat;
    private final ArrayList<MessageObject> messages; // oldest first
    private final LongSparseArray<MessageObject.GroupedMessages> groups = new LongSparseArray<>();
    private final RecyclerListView listView;
    private final int pad = dp(10);
    private int contentLeft;

    MessageImageCard(Context context, ChatActivity chat, ArrayList<MessageObject> messages) {
        super(context);
        this.chat = chat;
        this.messages = messages;
        setWillNotDraw(false);
        buildGroups();

        listView = new RecyclerListView(context, chat.themeDelegate);
        listView.setItemAnimator(null);
        listView.setOverScrollMode(OVER_SCROLL_NEVER);
        listView.setVerticalScrollBarEnabled(false);
        // Albums lay out exactly like the chat list: a reversed 1000-span grid (same setup as MessageEntityView).
        GridLayoutManagerFixed layoutManager = new GridLayoutManagerFixed(context, 1000, LinearLayoutManager.VERTICAL, true) {
            @Override
            public boolean supportsPredictiveItemAnimations() {
                return false;
            }

            @Override
            public boolean shouldLayoutChildFromOpositeSide(View child) {
                return child instanceof ChatMessageCell && !((ChatMessageCell) child).getMessageObject().isOutOwner();
            }

            @Override
            protected boolean hasSiblingChild(int position) {
                MessageObject message = messageAt(position);
                MessageObject.GroupedMessages group = message == null ? null : groupOf(message);
                if (group == null) {
                    return false;
                }
                MessageObject.GroupedMessagePosition pos = group.getPosition(message);
                if (pos == null || pos.minX == pos.maxX || pos.minY != pos.maxY || pos.minY == 0) {
                    return false;
                }
                for (int a = 0; a < group.posArray.size(); a++) {
                    MessageObject.GroupedMessagePosition p = group.posArray.get(a);
                    if (p != pos && p.minY <= pos.minY && p.maxY >= pos.minY) {
                        return true;
                    }
                }
                return false;
            }
        };
        layoutManager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                MessageObject message = messageAt(position);
                MessageObject.GroupedMessages group = message == null ? null : groupOf(message);
                MessageObject.GroupedMessagePosition pos = group == null ? null : group.getPosition(message);
                return pos != null ? pos.spanSize : 1000;
            }
        });
        listView.setLayoutManager(layoutManager);
        listView.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(@NonNull Rect outRect, @NonNull View view, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
                outRect.bottom = 0;
                if (!(view instanceof ChatMessageCell)) {
                    return;
                }
                ChatMessageCell cell = (ChatMessageCell) view;
                MessageObject.GroupedMessages group = cell.getCurrentMessagesGroup();
                MessageObject.GroupedMessagePosition position = cell.getCurrentPosition();
                if (group == null || position == null || position.siblingHeights == null) {
                    return;
                }
                float maxHeight = Math.max(AndroidUtilities.displaySize.x, AndroidUtilities.displaySize.y) * 0.5f;
                int h = cell.getExtraInsetHeight();
                for (int a = 0; a < position.siblingHeights.length; a++) {
                    h += (int) Math.ceil(maxHeight * position.siblingHeights[a]);
                }
                h += (position.maxY - position.minY) * Math.round(7 * AndroidUtilities.density);
                for (int a = 0; a < group.posArray.size(); a++) {
                    MessageObject.GroupedMessagePosition pos = group.posArray.get(a);
                    if (pos.minY != position.minY || pos.minX == position.minX && pos.maxX == position.maxX && pos.minY == position.minY && pos.maxY == position.maxY) {
                        continue;
                    }
                    h -= (int) Math.ceil(maxHeight * pos.ph) - dp(4);
                    break;
                }
                outRect.bottom = -h;
            }
        });
        listView.setAdapter(new Adapter());
        addView(listView);
    }

    /** Only messages that share an album with another selected one are grouped; a lone album item is a plain message. */
    private void buildGroups() {
        LongSparseArray<ArrayList<MessageObject>> byGroup = new LongSparseArray<>();
        for (MessageObject m : messages) {
            if (!m.hasValidGroupId()) {
                continue;
            }
            ArrayList<MessageObject> list = byGroup.get(m.getGroupIdForUse());
            if (list == null) {
                byGroup.put(m.getGroupIdForUse(), list = new ArrayList<>());
            }
            list.add(m);
        }
        for (int i = 0; i < byGroup.size(); i++) {
            ArrayList<MessageObject> list = byGroup.valueAt(i);
            if (list.size() < 2) {
                continue;
            }
            MessageObject.GroupedMessages group = new MessageObject.GroupedMessages();
            group.reversed = false;
            group.groupId = byGroup.keyAt(i);
            group.messages.addAll(list);
            group.calculate();
            groups.put(group.groupId, group);
        }
    }

    private MessageObject.GroupedMessages groupOf(MessageObject m) {
        return m.hasValidGroupId() ? groups.get(m.getGroupIdForUse()) : null;
    }

    private MessageObject messageAt(int adapterPosition) {
        int i = messages.size() - 1 - adapterPosition;
        return i >= 0 && i < messages.size() ? messages.get(i) : null;
    }

    /** The nearest selected message before (dir -1) or after (dir 1) index i that is not in the same album. */
    private MessageObject neighbour(int i, int dir, MessageObject.GroupedMessages group) {
        int j = i + dir;
        while (group != null && j >= 0 && j < messages.size() && groupOf(messages.get(j)) == group) {
            j += dir;
        }
        return j >= 0 && j < messages.size() ? messages.get(j) : null;
    }

    /** Whether lower continues upper's bubble run, the core of ChatActivity's pinnedBottom rule. */
    private boolean joins(MessageObject upper, MessageObject lower) {
        if (upper == null || lower == null || upper.isOutOwner() != lower.isOutOwner()) {
            return false;
        }
        if (upper.messageOwner.reply_markup instanceof TLRPC.TL_replyInlineMarkup) {
            return false;
        }
        if (Math.abs(lower.messageOwner.date - upper.messageOwner.date) > 5 * 60) {
            return false;
        }
        return chat.getCurrentChat() == null || upper.getFromChatId() == lower.getFromChatId();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // Cells size their bubbles against the screen width (ChatMessageCell.getParentWidth), so lay the list out
        // at that width and crop the card to the bubbles.
        int width = AndroidUtilities.displaySize.x;
        listView.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int left = width, right = 0;
        for (int i = 0; i < listView.getChildCount(); i++) {
            View child = listView.getChildAt(i);
            if (child instanceof ChatMessageCell) {
                left = Math.min(left, child.getLeft() + ((ChatMessageCell) child).getBoundsLeft());
                right = Math.max(right, child.getLeft() + ((ChatMessageCell) child).getBoundsRight());
            }
        }
        if (right <= left) {
            left = 0;
            right = width;
        }
        contentLeft = Math.max(0, left);
        setMeasuredDimension(Math.min(width, right) - contentLeft + pad * 2, listView.getMeasuredHeight() + pad * 2);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        listView.layout(pad - contentLeft, pad, pad - contentLeft + listView.getMeasuredWidth(), pad + listView.getMeasuredHeight());
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        Drawable wallpaper = chat.themeDelegate.getWallpaperDrawable();
        if (wallpaper == null) {
            // still loading, or none: the plain chat background colour
            canvas.drawColor(Theme.getColor(Theme.key_chat_wallpaper, chat.themeDelegate));
            return;
        }
        // The drawable is shared with the live chat; drawBackgroundDrawable puts its bounds back, alpha is ours to restore.
        int alpha = wallpaper.getAlpha();
        wallpaper.setAlpha(255);
        StoryEntry.drawBackgroundDrawable(canvas, wallpaper, getWidth(), getHeight());
        wallpaper.setAlpha(alpha);
    }

    /** The card at full size, spoilers left covered. Null when it would be too large to hold. */
    Bitmap render(int maxHeight) {
        if (getWidth() <= 0 || getHeight() <= 0 || getHeight() > maxHeight) {
            return null;
        }
        Bitmap bitmap = Bitmap.createBitmap(getWidth(), getHeight(), Bitmap.Config.ARGB_8888);
        setDrawingToBitmap(true);
        try {
            draw(new Canvas(bitmap));
        } finally {
            setDrawingToBitmap(false);
        }
        return bitmap;
    }

    private void setDrawingToBitmap(boolean value) {
        for (int i = 0; i < listView.getChildCount(); i++) {
            View child = listView.getChildAt(i);
            if (child instanceof ChatMessageCell) {
                ((ChatMessageCell) child).drawingToBitmap = value;
            }
        }
    }

    private class Adapter extends RecyclerListView.SelectionAdapter {

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return false;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ChatMessageCell cell = new ChatMessageCell(parent.getContext(), chat.getCurrentAccount(), false, null, chat.themeDelegate) {
                @Override
                protected boolean checkNeedDrawShareButton(MessageObject messageObject) {
                    return false; // the side share button is chat chrome, not part of the quote
                }

                @Override
                protected void dispatchDraw(@NonNull Canvas canvas) {
                    // The chat list draws the side avatar, not the cell (ChatActivity drawChild), so draw it here,
                    // once per run like the chat does.
                    ImageReceiver avatar = getAvatarImage();
                    if (isAvatarVisible && !drawPinnedBottom() && avatar != null && avatar.getImageHeight() != 0) {
                        avatar.setImageCoords(avatar.getImageX(), getMeasuredHeight() - avatar.getImageHeight() - dp(4), avatar.getImageWidth(), avatar.getImageHeight());
                        avatar.setRoundRadius((int) (avatar.getImageHeight() / 2f));
                        avatar.draw(canvas);
                    }
                    super.dispatchDraw(canvas);
                }
            };
            cell.setDelegate(new ChatMessageCell.ChatMessageCellDelegate() {});
            TLRPC.Chat currentChat = chat.getCurrentChat();
            TLRPC.User currentUser = chat.getCurrentUser();
            cell.isChat = currentChat != null || UserObject.isUserSelf(currentUser) || UserObject.isReplyUser(currentUser);
            cell.isMegagroup = currentChat != null && currentChat.megagroup;
            cell.isBot = currentUser != null && currentUser.bot;
            cell.isRepliesChat = UserObject.isReplyUser(currentUser);
            return new RecyclerListView.Holder(cell);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            int i = messages.size() - 1 - position;
            MessageObject message = messages.get(i);
            MessageObject.GroupedMessages group = groupOf(message);
            MessageObject.GroupedMessagePosition pos = group == null ? null : group.getPosition(message);
            boolean pinnedTop = pos != null && (pos.flags & MessageObject.POSITION_FLAG_TOP) == 0;
            if (!pinnedTop) {
                pinnedTop = joins(neighbour(i, -1, group), message);
            }
            boolean pinnedBottom = pos != null && (pos.flags & MessageObject.POSITION_FLAG_BOTTOM) == 0;
            if (!pinnedBottom) {
                pinnedBottom = joins(message, neighbour(i, 1, group));
            }
            ((ChatMessageCell) holder.itemView).setMessageObject(message, group, pinnedBottom, pinnedTop, false);
        }

        @Override
        public int getItemCount() {
            return messages.size();
        }
    }
}
