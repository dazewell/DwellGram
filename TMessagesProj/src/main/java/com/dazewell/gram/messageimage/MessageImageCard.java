package com.dazewell.gram.messageimage;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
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
    private final RecyclerListView listView;
    private final int pad = dp(10);
    private int contentLeft;

    MessageImageCard(Context context, ChatActivity chat, ArrayList<MessageObject> messages) {
        super(context);
        this.chat = chat;
        this.messages = messages;
        setWillNotDraw(false);

        listView = new RecyclerListView(context, chat.themeDelegate);
        listView.setItemAnimator(null);
        listView.setOverScrollMode(OVER_SCROLL_NEVER);
        listView.setVerticalScrollBarEnabled(false);
        // Album items are bound without their group: a grouped cell leaves its caption, time and name to the chat
        // list's own draw pass (ChatMessageCell forceNotDrawTime / shouldDrawCaptionLayout), which this list lacks.
        listView.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, true));
        listView.setAdapter(new Adapter());
        addView(listView);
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
            boolean pinnedTop = i > 0 && joins(messages.get(i - 1), message);
            boolean pinnedBottom = i + 1 < messages.size() && joins(message, messages.get(i + 1));
            ((ChatMessageCell) holder.itemView).setMessageObject(message, null, pinnedBottom, pinnedTop, false);
        }

        @Override
        public int getItemCount() {
            return messages.size();
        }
    }
}
