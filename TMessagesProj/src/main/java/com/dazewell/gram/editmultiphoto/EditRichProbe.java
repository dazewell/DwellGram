package com.dazewell.gram.editmultiphoto;

import android.util.Log;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_iv;
import org.telegram.tgnet.tl.TL_update;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.iv.RichEditor;
import org.telegram.ui.iv.RichMessageConvert;

/**
 * Temporary. Answers one question on a device: does the server accept a rich message as the edit of a message
 * that was sent as plain text, or as one photo. Only Saved Messages, only messages whose text starts with "probe".
 */
public final class EditRichProbe {

    private static final String TAG = "NAX_SMOKE_edit-multi-photo";

    private EditRichProbe() {
    }

    private static boolean matches(int account, MessageObject message) {
        return message != null && message.messageOwner != null
                && message.getDialogId() == UserConfig.getInstance(account).getClientUserId()
                && !message.scheduled && message.getGroupId() == 0
                && message.messageOwner.message != null
                && message.messageOwner.message.toLowerCase(java.util.Locale.ROOT).startsWith("probe");
    }

    /** Opens the rich editor on the message being edited; false leaves the normal edit alone. */
    public static boolean open(ChatActivity chat, MessageObject message) {
        final int account = chat.getCurrentAccount();
        if (!matches(account, message) || message.messageOwner.rich_message != null) {
            return false;
        }
        final TLRPC.MessageMedia media = message.messageOwner.media;
        final boolean plain = media == null || media instanceof TLRPC.TL_messageMediaEmpty || media instanceof TLRPC.TL_messageMediaWebPage;
        final TLRPC.Photo photo = media instanceof TLRPC.TL_messageMediaPhoto ? media.photo : null;
        Log.e(TAG, TAG + " BEGIN build=" + BuildConfig.BUILD_VERSION_STRING + " app=" + BuildConfig.APPLICATION_ID
                + " account=" + account + " source=" + (plain ? "text" : photo != null ? "photo" : "other")
                + " premium=" + UserConfig.getInstance(account).isPremium()
                + " allowed=" + MessagesController.getInstance(account).richEditorAllowed());
        if (!plain && photo == null) {
            return false;
        }
        final TL_iv.RichMessage rich = RichMessageConvert.fromCharSequence(message.messageOwner.message);
        if (photo != null) {
            final TL_iv.pageBlockPhoto block = new TL_iv.pageBlockPhoto();
            block.photo_id = photo.id;
            block.spoiler = media.spoiler;
            block.caption = new TL_iv.PageCaption();
            block.caption.text = new TL_iv.textEmpty();
            block.caption.credit = new TL_iv.textEmpty();
            rich.blocks.add(block);
            rich.photos.add(photo);
        }
        chat.presentFragment(new RichEditor(rich).setChatActivity(chat).setEditing(message));
        return true;
    }

    /** Reports what the server made of the edit. Called off the main thread, with the raw answer. */
    public static void onResult(int account, MessageObject message, TLRPC.TL_messages_editMessage req, TLObject response, TLRPC.TL_error error) {
        if (!matches(account, message)) {
            return;
        }
        final String sent = "sentBlocks=" + req.rich_message.blocks.size() + " sentPhotos=" + req.rich_message.photos.size();
        final String result;
        if (error != null) {
            result = "REFUSED " + error.code + " " + error.text;
        } else {
            String got = "no edit update, " + (response == null ? "null" : response.getClass().getSimpleName());
            if (response instanceof TLRPC.Updates) {
                for (TLRPC.Update update : ((TLRPC.Updates) response).updates) {
                    if (update instanceof TL_update.TL_updateEditMessage) {
                        final TLRPC.Message edited = ((TL_update.TL_updateEditMessage) update).message;
                        got = "sameId=" + (edited.id == message.getId())
                                + " rich=" + (edited.rich_message != null)
                                + " photos=" + (edited.rich_message == null ? 0 : edited.rich_message.photos.size())
                                + " media=" + (edited.media == null ? "none" : edited.media.getClass().getSimpleName());
                    }
                }
            }
            result = "ACCEPTED " + got;
        }
        Log.e(TAG, TAG + " END " + sent + " " + result);
        AndroidUtilities.runOnUIThread(() -> Toast.makeText(ApplicationLoader.applicationContext, "probe: " + result, Toast.LENGTH_LONG).show());
    }
}
