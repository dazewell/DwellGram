package com.dazewell.gram.messageimage;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.UserObject;
import org.telegram.ui.ChatActivity;

/** The stretch of one message's text that was selected in the chat. */
final class MessageImagePart {

    final MessageObject message; // the one that holds the text: an album's caption message, whichever photo was touched
    final int start, end;

    MessageImagePart(MessageObject message, int start, int end) {
        this.message = message;
        this.start = start;
        this.end = end;
    }

    /** Null when the selection can't become a picture. Same rules as the message menu's item: a picture is a copy. */
    static MessageImagePart of(ChatActivity chat, MessageObject touched, int start, CharSequence text) {
        if (touched == null || text == null || start < 0 || touched.type == MessageObject.TYPE_ARTICLE
            || chat.getCurrentEncryptedChat() != null || chat.isPeerNoForwards()
            || chat.getChatMode() == ChatActivity.MODE_SCHEDULED || chat.getChatMode() == ChatActivity.MODE_WELCOME_MESSAGES
            || chat.getDialogId() == UserObject.VERIFY || !touched.canForwardMessage()) {
            return null;
        }
        MessageObject.GroupedMessages album = chat.getValidGroupedMessage(touched);
        MessageObject message = album != null && !album.isDocuments ? album.captionMessage : touched;
        if (message == null || message.messageOwner.message == null || !showsOwnText(message) || !message.messageOwner.message.startsWith(text.toString(), start)) {
            return null;
        }
        int[] range = MessageImageText.trim(message.messageOwner.message, start, start + text.length());
        return range == null ? null : new MessageImagePart(message, range[0], range[1]);
    }

    /**
     * What's on screen can be something else than the message's own text (a translation, a transcript, a summary), and
     * then the selection's offsets mean nothing here. A translation shown below the original leaves them right.
     */
    static boolean showsOwnText(MessageObject message) {
        if (message.isVoiceTranscriptionOpen()) {
            return false;
        }
        CharSequence shown = message.caption != null ? message.caption : message.messageText;
        return !message.isTranslated() && !message.summarized || String.valueOf(shown).startsWith(message.messageOwner.message);
    }
}
