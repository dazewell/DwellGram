package com.dazewell.gram.hidename;

import android.text.TextUtils;
import android.widget.TextView;

import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.ChatAvatarContainer;

/** Draws a hidden chat's shown name and quiet stand-in photo where the real name and photo would go. */
public final class HideNameHeader {

    // Fixed, because the theme's own avatar gray is an accent colour in some Monet themes. White letters read on it in light and dark.
    private static final int GRAY = 0xFF8A939B;

    private HideNameHeader() {}

    /**
     * Titles the chat's header with the shown name. False when this screen's title isn't the chat's own
     * name: topics, comments, scheduled, pinned and the saved sub-chats name themselves.
     */
    public static boolean applyTitle(ChatActivity fragment, ChatAvatarContainer container) {
        int mode = fragment.getChatMode();
        if (mode != ChatActivity.MODE_DEFAULT && !(mode == ChatActivity.MODE_SUGGESTIONS && fragment.getTopicId() == 0)) return false;
        if (mode == ChatActivity.MODE_DEFAULT && fragment.isThreadChat() && !UserObject.isBotForum(fragment.getCurrentUser())) return false;
        int account = fragment.getCurrentAccount();
        if (!HideNameController.inChat(account, fragment.getDialogId())) return false;
        container.setHiddenTitle(HideNameController.label(account, fragment.getDialogId()));
        return true;
    }

    /** False when the header should show its own photo. */
    public static boolean applyAvatar(ChatActivity fragment, BackupImageView view) {
        int mode = fragment.getChatMode();
        // Both show another peer's photo: the saved sub-chat's, or the person's in a channel's direct messages.
        if (view == null || mode == ChatActivity.MODE_SAVED || mode == ChatActivity.MODE_SUGGESTIONS && fragment.getTopicId() != 0) return false;
        if (!HideNameController.inChat(fragment.getCurrentAccount(), fragment.getDialogId())) return false;
        applyPhoto(view, fragment.getCurrentAccount(), fragment.getDialogId());
        return true;
    }

    /** The topic list has its own header for the same chat. */
    public static void applyTopicList(ChatAvatarContainer container, int account, long dialogId) {
        if (!HideNameController.inChat(account, dialogId)) return;
        container.setTitle(HideNameController.label(account, dialogId));
        applyPhoto(container.getAvatarImageView(), account, dialogId);
    }

    /** Rebinds the topics side panel's header, which upstream fills once; it does nothing until the setting changes. */
    public static Runnable sidePanel(int account, long dialogId, BackupImageView view, AvatarDrawable ownDrawable, TextView titleView) {
        final CharSequence ownTitle = titleView.getText();
        final String[] shown = new String[1];
        return () -> {
            String label = HideNameController.chatName(account, dialogId, null);
            String state = label == null ? null : HideNameController.getPhoto(account, dialogId) + label;
            if (TextUtils.equals(state, shown[0])) return;
            shown[0] = state;
            titleView.setText(label != null ? label : ownTitle);
            if (label != null) {
                applyPhoto(view, account, dialogId);
                return;
            }
            view.setImageDrawable(ownDrawable);
            TLObject peer = panelPeer(account, dialogId);
            if (peer != null) view.setForUserOrChat(peer, ownDrawable);
        };
    }

    /** Whose photo the panel shows; null for Saved Messages, which has only its icon. */
    private static TLObject panelPeer(int account, long dialogId) {
        MessagesController controller = MessagesController.getInstance(account);
        if (dialogId > 0) {
            return dialogId == UserConfig.getInstance(account).getClientUserId() ? null : controller.getUser(dialogId);
        }
        TLRPC.Chat chat = controller.getChat(-dialogId);
        TLRPC.Chat channel = ChatObject.isMonoForum(chat) ? controller.getChat(chat.linked_monoforum_id) : null;
        return channel != null ? channel : chat;
    }

    public static void applyRowPhoto(ImageReceiver image, AvatarDrawable drawable, int account, long dialogId) {
        style(drawable, account, dialogId);
        image.setImage(null, null, drawable, null, null, 0);
    }

    /** Every style is one an ordinary chat could have: a photo that looks special only draws the eye to the row. */
    private static void style(AvatarDrawable drawable, int account, long dialogId) {
        int photo = HideNameController.getPhoto(account, dialogId);
        if (photo == HideNameController.PHOTO_ICON) {
            drawable.setAvatarType(iconType(account, dialogId));
        } else {
            drawable.setInfo(dialogId, HideNameController.label(account, dialogId), null);
        }
        if (photo != HideNameController.PHOTO_LETTERS) {
            drawable.setColor(GRAY);
        }
    }

    private static int iconType(int account, long dialogId) {
        MessagesController controller = MessagesController.getInstance(account);
        if (DialogObject.isChatDialog(dialogId)) {
            return ChatObject.isChannelAndNotMegaGroup(controller.getChat(-dialogId)) ? AvatarDrawable.AVATAR_TYPE_FILTER_CHANNELS : AvatarDrawable.AVATAR_TYPE_FILTER_GROUPS;
        }
        return DialogObject.isUserDialog(dialogId) && UserObject.isBot(controller.getUser(dialogId)) ? AvatarDrawable.AVATAR_TYPE_FILTER_BOTS : AvatarDrawable.AVATAR_TYPE_FILTER_NON_CONTACTS;
    }

    private static void applyPhoto(BackupImageView view, int account, long dialogId) {
        AvatarDrawable drawable = new AvatarDrawable();
        style(drawable, account, dialogId);
        drawable.setScaleSize(.8f);
        view.setAnimatedEmojiDrawable(null);
        view.setImage(null, null, drawable, (Object) null);
    }
}
