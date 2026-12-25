package com.dazewell.gram.hidename;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;

import androidx.annotation.Nullable;
import androidx.collection.LongSparseArray;
import androidx.core.app.Person;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.IconCompat;

import com.dazewell.gram.chatprivacy.NotificationCoverController;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;

import java.util.ArrayList;
import java.util.Collection;

/**
 * Puts a hidden chat's shown name and photo into its notifications, whatever "Apply to" says: that picks between
 * places inside the app. A disguised chat never gets here, its notification is built by NotificationCoverController.
 */
public final class HideNameNotifications {

    private HideNameNotifications() {}

    /** {@code name}, or the shown name when this dialog is hidden. */
    public static String name(int account, long dialogId, String name) {
        return HideNameController.isHidden(account, dialogId) ? HideNameController.label(account, dialogId) : name;
    }

    /** {@code name} of someone who wrote in {@code dialogId}. A member keeps their name in a group: only their own chat hides it. */
    public static String senderName(int account, long dialogId, long senderId, String name) {
        return dialogId == senderId ? name(account, dialogId, name) : name;
    }

    /**
     * Last step of both of NotificationsController's message texts. The names it filled in itself are the shown ones
     * already; a push and most service messages come with the real name inside the text.
     *
     * @param senderName the name put beside the text, corrected in place; null when there is none
     * @param withPreview false when the text only says that there is a message
     */
    public static String text(MessageObject message, String text, @Nullable String[] senderName, boolean withPreview) {
        int account = message.currentAccount;
        long dialogId = message.getDialogId();
        if (text == null || DialogObject.isEncryptedDialog(dialogId) || !HideNameController.isHidden(account, dialogId)) return text;
        boolean isChat = DialogObject.isChatDialog(dialogId);
        if (message.isStoryPush) return text; // made of shown names
        String label = HideNameController.label(account, dialogId);
        String[] real = realNames(account, dialogId);
        if (!message.isFcmMessage()) {
            return hasRealName(message, text) ? HideNameText.inServiceText(text, label, real) : text;
        }
        // A pin in a group carries who pinned it where every other push has the chat's name.
        boolean pinnedBy = isChat && message.localUserName == null && !message.localChannel && message.getFromChatId() != dialogId;
        if (pinnedBy && real[0] == null) {
            // The push came before the chat was loaded, and says nowhere else which part is the title.
            TLRPC.Chat chat = MessagesStorage.getInstance(account).getChatSync(-dialogId);
            if (chat != null) real[0] = chat.title;
        }
        // With no message of its own the text is all Telegram's wording, and what it quotes may name the chat again.
        boolean wording = TextUtils.equals(message.messageOwner.message, message.messageText);
        if (senderName != null) {
            if (!pinnedBy && senderName[0] != null && senderName[0].equals(message.localName)) senderName[0] = label;
            // The message alone, without the name in front of it.
            if (withPreview && !wording && !pinnedBy) return text;
        }
        // A reaction in a private chat doesn't name the person, any mention is in what it quotes.
        if (!isChat && (message.isReactionPush || message.isStoryReactionPush) && TextUtils.equals(text, message.messageText)) return text;
        String sender = pinnedBy ? message.localName : isChat ? message.localUserName : null;
        return HideNameText.inPush(text, sender, label, isChat && (wording || pinnedBy), pinnedBy ? null : message.localName, real[0], real[1]);
    }

    /** Whether this text was not put together from the shown name: it is Telegram's ready one, or carries a title in the action. */
    private static boolean hasRealName(MessageObject message, String text) {
        if (!(message.messageOwner instanceof TLRPC.TL_messageService)) return false;
        TLRPC.MessageAction action = message.messageOwner.action;
        return TextUtils.equals(text, message.messageText) || action instanceof TLRPC.TL_messageActionChatEditTitle
                || action instanceof TLRPC.TL_messageActionChannelMigrateFrom;
    }

    /** The full name and the first name; a group or channel has only the first of the two. */
    private static String[] realNames(int account, long dialogId) {
        if (DialogObject.isChatDialog(dialogId)) {
            TLRPC.Chat chat = MessagesController.getInstance(account).getChat(-dialogId);
            return new String[]{chat == null ? null : chat.title, null};
        }
        TLRPC.User user = HideNameController.user(account, dialogId);
        return user == null ? new String[2] : new String[]{UserObject.getUserName(user), user.first_name};
    }

    /** The person behind a hidden chat's conversation shortcut. {@code name} is the notification's title. */
    public static Person person(int account, long dialogId, String name, boolean withPhoto) {
        Person.Builder person = new Person.Builder().setName(name);
        if (withPhoto) setPhoto(person, photo(account, dialogId));
        return person.build();
    }

    public static void setPhoto(Person.Builder person, @Nullable Bitmap photo) {
        if (photo != null) person.setIcon(IconCompat.createWithBitmap(photo));
    }

    /** The round stand-in photo, or null when this dialog isn't hidden. */
    @Nullable
    public static Bitmap photo(int account, long dialogId) {
        if (!HideNameController.isHidden(account, dialogId)) return null;
        // Not AvatarDrawable: it paints with a Paint shared with the screen, and this runs on the notifications thread.
        try {
            int size = AndroidUtilities.dp(64);
            Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            int style = HideNameController.getPhoto(account, dialogId);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            if (style == HideNameController.PHOTO_LETTERS) {
                int color = AvatarDrawable.getColorIndex(dialogId);
                paint.setShader(new LinearGradient(0, 0, 0, size, Theme.getColor(Theme.keys_avatar_background[color]),
                        Theme.getColor(Theme.keys_avatar_background2[color]), Shader.TileMode.CLAMP));
            } else {
                paint.setColor(HideNameHeader.GRAY);
            }
            canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint);
            if (style == HideNameController.PHOTO_ICON) {
                Drawable icon = ContextCompat.getDrawable(ApplicationLoader.applicationContext, icon(account, dialogId)).mutate();
                int inset = size * 27 / 100;
                icon.setBounds(inset, inset, size - inset, size - inset);
                icon.draw(canvas);
                return bitmap;
            }
            StringBuilder symbols = new StringBuilder();
            AvatarDrawable.getAvatarSymbols(HideNameController.label(account, dialogId), null, null, symbols);
            String letters = symbols.toString().toUpperCase();
            Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
            text.setTypeface(AndroidUtilities.bold());
            text.setTextSize(size * .36f);
            text.setTextAlign(Paint.Align.CENTER);
            text.setColor(0xFFFFFFFF);
            Rect bounds = new Rect();
            text.getTextBounds(letters, 0, letters.length(), bounds);
            canvas.drawText(letters, size / 2f, size / 2f - bounds.exactCenterY(), text);
            return bitmap;
        } catch (Throwable e) {
            FileLog.e(e);
            return null;
        }
    }

    private static int icon(int account, long dialogId) {
        switch (HideNameHeader.iconType(account, dialogId)) {
            case AvatarDrawable.AVATAR_TYPE_FILTER_CHANNELS:
                return R.drawable.msg_folders_channels;
            case AvatarDrawable.AVATAR_TYPE_FILTER_GROUPS:
                return R.drawable.msg_folders_groups;
            case AvatarDrawable.AVATAR_TYPE_FILTER_BOTS:
                return R.drawable.msg_folders_bots;
            default:
                return R.drawable.msg_folders_requests;
        }
    }

    /** False when the popup notification should show the chat's own photo. */
    public static boolean applyPopupPhoto(@Nullable BackupImageView view, int account, long dialogId) {
        if (view == null || !HideNameController.isHidden(account, dialogId)) return false;
        HideNameHeader.applyPhoto(view, account, dialogId);
        return true;
    }

    /** After a change: rewrites what is in the shade now. */
    static void refresh(int account, Collection<Long> dialogIds) {
        ArrayList<Long> changed = new ArrayList<>(dialogIds);
        Utilities.globalQueue.postRunnable(() -> renameChannels(account, changed));
        NotificationsController.getInstance(account).showNotifications();
    }

    /** On every rebuild, for chats hidden before notifications followed the setting: their channels were made with the real name. */
    public static void renameChannels(int account, LongSparseArray<ArrayList<MessageObject>> byDialog) {
        ArrayList<Long> hidden = new ArrayList<>();
        for (int i = 0; i < byDialog.size(); i++) {
            if (HideNameController.isHidden(account, byDialog.keyAt(i))) hidden.add(byDialog.keyAt(i));
        }
        renameChannels(account, hidden);
    }

    /** A chat with its own sound has a channel named after it, which Android settings and a long press show. */
    private static void renameChannels(int account, Collection<Long> dialogIds) {
        NotificationCoverController.renameChatChannels(account, dialogIds, dialogId ->
                NotificationCoverController.isCovered(account, dialogId) || DialogObject.isEncryptedDialog(dialogId)
                        ? null : name(account, dialogId, realNames(account, dialogId)[0]));
    }
}
