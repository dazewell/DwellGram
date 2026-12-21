package com.dazewell.gram.hidename;

import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.UserObject;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.ChatAvatarContainer;

/** Draws a hidden chat's shown name and neutral icon where the real name and photo would go. */
public final class HideNameHeader {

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
        applyIcon(view);
        return true;
    }

    /** The topic list has its own header for the same chat. */
    public static void applyTopicList(ChatAvatarContainer container, int account, long dialogId) {
        if (!HideNameController.inChat(account, dialogId)) return;
        container.setTitle(HideNameController.label(account, dialogId));
        applyIcon(container.getAvatarImageView());
    }

    public static void applyRowIcon(ImageReceiver image, AvatarDrawable drawable) {
        drawable.setAvatarType(AvatarDrawable.AVATAR_TYPE_ANONYMOUS);
        image.setImage(null, null, drawable, null, null, 0);
    }

    private static void applyIcon(BackupImageView view) {
        AvatarDrawable drawable = new AvatarDrawable();
        drawable.setAvatarType(AvatarDrawable.AVATAR_TYPE_ANONYMOUS);
        drawable.setScaleSize(.8f);
        view.setAnimatedEmojiDrawable(null);
        view.setImage(null, null, drawable, (Object) null);
    }
}
