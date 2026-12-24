package com.dazewell.gram.messageimage;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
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
    private final MessageImageOptions options;
    private final MessageImageTheme theme; // null: the chat's own look
    private final Theme.ResourcesProvider resources;
    private final MessageImageContent content;
    private final ArrayList<MessageObject> messages; // content's, oldest first
    private final MessageImageList listView;
    private final int pad = dp(16);
    private int contentLeft;
    private float cornerRadius;
    private final Path corners = new Path();
    private final RectF rect = new RectF();
    private final Paint cornerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    MessageImageCard(Context context, ChatActivity chat, MessageImageContent content, MessageImageOptions options, MessageImageTheme theme) {
        super(context);
        this.chat = chat;
        this.options = options;
        this.theme = theme;
        resources = theme != null ? theme : chat.themeDelegate;
        this.content = content;
        messages = content.messages;
        setWillNotDraw(false);
        // Antialiased on the export's software canvas too, which clipPath is not.
        cornerPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));

        listView = new MessageImageList(context, content, resources);
        listView.setItemAnimator(null);
        listView.setOverScrollMode(OVER_SCROLL_NEVER);
        listView.setVerticalScrollBarEnabled(false);
        listView.setAdapter(new Adapter());
        addView(listView);
    }

    /** The chat would draw names on these bubbles (and side avatars): groups, channels, Saved Messages and Replies. */
    static boolean isChatLike(ChatActivity chat) {
        TLRPC.User user = chat.getCurrentUser();
        return chat.getCurrentChat() != null || UserObject.isUserSelf(user) || UserObject.isReplyUser(user);
    }

    /** The cell flags ChatActivity sets that decide the reply panel and names, so the card draws what the chat does. */
    private static void applyChatFlags(ChatMessageCell cell, ChatActivity chat) {
        TLRPC.Chat currentChat = chat.getCurrentChat();
        TLRPC.User currentUser = chat.getCurrentUser();
        cell.isMegagroup = currentChat != null && currentChat.megagroup;
        cell.isBot = currentUser != null && currentUser.bot;
        cell.isRepliesChat = UserObject.isReplyUser(currentUser);
        cell.isBotForum = UserObject.isBotForum(currentUser);
        cell.isSavedChat = chat.getChatMode() == ChatActivity.MODE_SAVED;
        cell.isForum = ChatObject.isForum(currentChat);
        cell.isMonoForum = ChatObject.isMonoForum(currentChat);
        cell.isForumGeneral = cell.isForum && chat.isTopic && chat.getTopicId() == 1;
        cell.isThreadChat = (chat.getThreadId() != 0 || cell.isForum && chat.isTopic) && !cell.isMonoForum;
    }

    /** Whether the cell would draw a reply panel for m in this chat: the condition in ChatMessageCell.setMessageContent. */
    static boolean hasReplyPanel(ChatActivity chat, MessageObject m) {
        TLRPC.MessageReplyHeader reply = m.messageOwner.reply_to;
        if (reply == null) {
            return false;
        }
        if (m.isReplyToStory() || !TextUtils.isEmpty(reply.quote_text) || reply.reply_from != null) {
            return true;
        }
        TLRPC.Chat currentChat = chat.getCurrentChat();
        boolean forum = ChatObject.isForum(currentChat), monoForum = ChatObject.isMonoForum(currentChat);
        boolean thread = (chat.getThreadId() != 0 || forum && chat.isTopic) && !monoForum;
        boolean general = forum && chat.isTopic && chat.getTopicId() == 1;
        boolean saved = chat.getChatMode() == ChatActivity.MODE_SAVED;
        return (!thread || monoForum || m.isQuickReply() || saved || m.getReplyTopMsgId(forum) != 0 || general) && m.hasValidReplyMessageObject();
    }

    /** Matches the preview's rounded corners; the preview shrinks the card, so its radius in card pixels grows. */
    void setCornerRadius(float radius) {
        if (cornerRadius != radius) {
            cornerRadius = radius;
            updateCorners();
            invalidate();
        }
    }

    private void updateCorners() {
        corners.rewind();
        rect.set(0, 0, getWidth(), getHeight());
        corners.addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW);
        corners.setFillType(Path.FillType.INVERSE_WINDING); // after rewind(), which resets it to WINDING
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateCorners();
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
        if (options.background == MessageImageOptions.BACKGROUND_TRANSPARENT) {
            return;
        }
        boolean rounded = options.background == MessageImageOptions.BACKGROUND_ROUNDED && cornerRadius > 0;
        int restore = rounded ? canvas.saveLayer(0, 0, getWidth(), getHeight(), null) : -1;
        Drawable wallpaper = theme != null ? theme.wallpaper : chat.themeDelegate.getWallpaperDrawable();
        if (wallpaper == null) {
            // still loading, or none: the plain chat background colour
            canvas.drawColor(Theme.getColor(Theme.key_chat_wallpaper, resources));
        } else {
            // The chat's drawable is shared with the live chat; drawBackgroundDrawable puts its bounds and callback back.
            StoryEntry.drawBackgroundDrawable(canvas, wallpaper, getWidth(), getHeight());
        }
        if (rounded) {
            canvas.drawPath(corners, cornerPaint); // inverse fill: erases everything outside the rounded rect
            canvas.restoreToCount(restore);
        }
    }

    /** The card at full size, exactly as previewed (a spoiler revealed in the chat stays revealed). Null when too tall. */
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
            boolean chatLike = isChatLike(chat);
            // Names on where the chat draws none on these bubbles (a private chat, only your own messages): name
            // every bubble, so the picture says who wrote each. Not a sticker or round video: their name chip sits
            // outside the bounds the card crops to.
            boolean forceNames = options.names && !options.chatNames;
            ChatMessageCell cell = new ChatMessageCell(parent.getContext(), chat.getCurrentAccount(), false, null, resources) {
                @Override
                protected boolean isNeedAuthorName() {
                    if (!options.names) {
                        return false;
                    }
                    MessageObject message = getMessageObject();
                    MessageObject.GroupedMessagePosition position = getCurrentPosition();
                    boolean top = position == null || (position.flags & MessageObject.POSITION_FLAG_TOP) != 0; // a file album pins none of its rows
                    if (forceNames && message != null && top && !pinnedTop && !message.shouldDrawWithoutBackground()) {
                        return true;
                    }
                    return super.isNeedAuthorName();
                }

                @Override
                protected boolean checkNeedDrawShareButton(MessageObject messageObject) {
                    return false; // the side share button is chat chrome, not part of the quote
                }

                @Override
                public void invalidate() {
                    super.invalidate();
                    if (getCurrentMessagesGroup() != null) {
                        listView.invalidate(); // it draws the album's bubble, caption, name and time
                    }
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
            applyChatFlags(cell, chat);
            // Off drops the side avatar with the chat's names: the cell draws both or neither. Where the chat names
            // none of these, the flag stays as the chat sets it.
            cell.isChat = chatLike && (options.names || !options.chatNames);
            return new RecyclerListView.Holder(cell);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            int i = messages.size() - 1 - position;
            MessageObject message = messages.get(i);
            MessageObject.GroupedMessages group = content.group(message);
            int first = i, last = i;
            boolean insideTop = false, insideBottom = false;
            if (group != null) {
                // The album joins its neighbours as one bubble; between its own rows the photos always join.
                first = i - group.messages.indexOf(message);
                last = first + group.messages.size() - 1;
                int flags = group.isDocuments ? MessageObject.POSITION_FLAG_TOP | MessageObject.POSITION_FLAG_BOTTOM : group.getPosition(message).flags;
                insideTop = (flags & MessageObject.POSITION_FLAG_TOP) == 0;
                insideBottom = (flags & MessageObject.POSITION_FLAG_BOTTOM) == 0;
            }
            boolean pinnedTop = insideTop || first > 0 && joins(messages.get(first - 1), message);
            boolean pinnedBottom = insideBottom || last + 1 < messages.size() && joins(message, messages.get(last + 1));
            ((ChatMessageCell) holder.itemView).setMessageObject(message, group, pinnedBottom, pinnedTop, false);
        }

        @Override
        public int getItemCount() {
            return messages.size();
        }
    }
}
