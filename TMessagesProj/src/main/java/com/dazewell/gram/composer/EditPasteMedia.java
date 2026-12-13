package com.dazewell.gram.composer;

import org.telegram.messenger.MessageObject;

/** Rules for an image pasted, dropped or inserted by the keyboard while a message is being edited. */
public final class EditPasteMedia {

    private EditPasteMedia() {
    }

    /** File and music albums only take their own kind, and voice, stickers or polls take no media at all. */
    public static boolean canAttach(MessageObject message) {
        return message.canEditMedia()
                && !(message.hasValidGroupId() && (message.isMusic() || message.isDocument()));
    }

    /**
     * The send path picks photo or document by file extension. A .webp would be attached as a file, and so
     * would a .gif, which a photo album rejects. Decoding goes by content, so .jpg makes both a photo.
     */
    public static String extension(MessageObject message, String mime) {
        if (mime.contains("video")) {
            return "mp4";
        }
        return "image/gif".equals(mime) && !message.hasValidGroupId() ? "gif" : "jpg";
    }
}
