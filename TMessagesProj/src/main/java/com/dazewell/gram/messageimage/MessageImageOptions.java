package com.dazewell.gram.messageimage;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.WeakHashMap;

import tw.nekomimi.nekogram.helpers.MessageHelper;
import xyz.nextalone.nagram.NaConfig;

/**
 * What the picture leaves out and what it looks like. The content toggles start as the chat shows the messages and
 * reset on every open; the background and theme are a matter of taste and are remembered.
 */
final class MessageImageOptions {

    static final int BACKGROUND_WALLPAPER = 0;
    static final int BACKGROUND_ROUNDED = 1;
    static final int BACKGROUND_TRANSPARENT = 2;

    static final int THEME_CURRENT = 0;   // the chat as it looks now
    static final int THEME_ALTERNATE = 1; // the user's own app theme in the other light/dark mode
    static final int THEME_DEFAULT = 2;   // Telegram's stock light theme

    boolean chatNames; // the chat itself names some of these bubbles; then Sender name starts on and means the chat's names
    boolean names;     // otherwise it starts off, and on names every bubble with a background, yours included
    boolean reactions = true;
    boolean reply = true;
    /** The photos left out of the picture, by identity. */
    final Set<MessageObject> unchecked = new HashSet<>();
    MessageImagePart part;  // the text selected in the chat, null when whole messages were
    boolean partOnly = true;
    int background = readBackground();
    int theme = readTheme();

    private static int readBackground() {
        int value = NaConfig.INSTANCE.getMessageImageBackground().Int();
        return value >= BACKGROUND_WALLPAPER && value <= BACKGROUND_TRANSPARENT ? value : BACKGROUND_WALLPAPER;
    }

    private static int readTheme() {
        int value = NaConfig.INSTANCE.getMessageImageTheme().Int();
        return value >= THEME_CURRENT && value <= THEME_DEFAULT ? value : THEME_CURRENT;
    }

    void cycleTheme() {
        theme = (theme + 1) % 3;
        NaConfig.INSTANCE.getMessageImageTheme().setConfigInt(theme);
    }

    void cycleBackground() {
        background = (background + 1) % 3;
        NaConfig.INSTANCE.getMessageImageBackground().setConfigInt(background);
    }

    /** Rounded corners or no background at all: the PNG carries transparency, which a photo send would turn black. */
    boolean hasAlpha() {
        return background != BACKGROUND_WALLPAPER;
    }

    /**
     * The copies bound into a picture, by identity (MessageObject has no equals override). The private-chat reply
     * count is looked up by dialog and message id, which a copy shares with the chat's message, so that count is
     * switched off by recognising the copy (MessageImagePreview.isPictureCopy) rather than by anything the copy carries.
     */
    static final Set<MessageObject> copies = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    /**
     * The message to bind: the original itself unless something in it has to change, or it carries the "edited"
     * mark or a reply count, which the picture never shows; then a copy. Never mutates the original, which the chat
     * is still drawing.
     *
     * @param captionFrom   an unchecked album photo whose caption moves to this message, or null
     * @param reactionsFrom the album's message that holds its reactions, or null
     * @param textOnly      this message's own photo is unchecked: only its text stays
     */
    MessageObject bindable(MessageObject original, MessageObject captionFrom, MessageObject reactionsFrom, boolean textOnly) {
        TLRPC.Message owner = original.messageOwner;
        boolean takeReactions = reactions && owner.reactions == null && reactionsFrom != null && reactionsFrom.messageOwner.reactions != null;
        boolean dropReactions = !reactions && owner.reactions != null;
        MessageObject textFrom = captionFrom != null ? captionFrom : original;
        int[] range = partOnly && part != null && part.message == textFrom ? MessageImageText.trim(textFrom.messageOwner.message, part.start, part.end) : null;
        boolean dropReply = !reply && (owner.reply_to != null || owner.replyMessage != null || owner.replyStory != null);
        boolean dropEdited = (owner.flags & TLRPC.MESSAGE_FLAG_EDITED) != 0;
        boolean dropReplies = owner.replies != null
            || com.dazewell.gram.personalreplies.PersonalRepliesController.getCount(original.currentAccount, original) > 0;
        if (!takeReactions && !dropReactions && !dropReply && !dropEdited && !dropReplies && captionFrom == null && range == null && !textOnly) {
            return original;
        }
        TLRPC.Message copy = shallowCopy(owner);
        if (copy == null) {
            return original;
        }
        if (dropReactions) {
            copy.reactions = null;
        } else if (takeReactions) {
            copy.reactions = reactionsFrom.messageOwner.reactions;
        }
        if (captionFrom != null) {
            // As the chat shows it: a translation is looked up by message id, so it wouldn't follow by itself.
            boolean asShown = range == null && captionFrom.caption != null && (captionFrom.isTranslated() || captionFrom.summarized);
            copy.message = asShown ? captionFrom.caption.toString() : captionFrom.messageOwner.message;
            copy.entities = asShown ? MessageHelper.getEntitiesForText(captionFrom, copy.message, captionFrom.summarized) : captionFrom.messageOwner.entities;
            copy.invert_media |= captionFrom.messageOwner.invert_media; // caption above the photos
        }
        if (range != null) {
            copy.entities = clip(copy.entities, range);
            copy.message = copy.message.substring(range[0], range[1]);
        }
        // A link preview describes the whole message, so a selected part goes without it.
        if (textOnly || range != null && owner.media instanceof TLRPC.TL_messageMediaWebPage) {
            copy.media = new TLRPC.TL_messageMediaEmpty();
            copy.flags &= ~TLRPC.MESSAGE_FLAG_HAS_MEDIA;
            copy.grouped_id = 0;
        }
        if (dropReply) {
            copy.reply_to = null;
            copy.replyMessage = null;
            copy.replyStory = null;
            copy.flags &= ~TLRPC.MESSAGE_FLAG_REPLY; // isReply() reads the flag, not just reply_to
        }
        copy.flags &= ~TLRPC.MESSAGE_FLAG_EDITED; // the flag half of the cell's test; an edit still sending (isEditing) keeps the mark
        copy.replies = null; // a group thread's reply count by the time (MessageObject.hasReplies); the private-chat one is below
        // checkMediaExists false: the original already knows, and the check is disk work on the main thread.
        MessageObject result = new MessageObject(original.currentAccount, copy, null, null, null, null, null, true, false, 0, false, false, original.isSaved, original.searchType);
        if (captionFrom != null || range != null) {
            // The constructor puts the whole translation or summary over this text, and can fetch a translation the
            // message didn't carry (TranslateController.applyNewsTranslation), so they go only now.
            copy.translatedText = null;
            copy.translatedMessage = null;
            copy.translated = false;
            copy.summarizedOpen = false;
            copy.summaryText = null;
            copy.translatedSummaryText = null;
            result.updateTranslation(true);
        }
        result.copyStableParams(original); // spoilers as revealed in the chat; also puts replyStory back
        if (dropReply) {
            copy.replyStory = null;
        } else {
            result.replyMessageObject = original.replyMessageObject; // may have loaded after the message did
        }
        result.isMediaSpoilersRevealed = original.isMediaSpoilersRevealed;
        result.mediaExists = original.mediaExists;
        result.attachPathExists = original.attachPathExists;
        if (captionFrom != null) {
            result.isSpoilersRevealed = captionFrom.isSpoilersRevealed;
        }
        copies.add(result);
        return result;
    }

    /** The formatting that falls inside the kept range, moved to where it lands there. */
    private static ArrayList<TLRPC.MessageEntity> clip(ArrayList<TLRPC.MessageEntity> entities, int[] range) {
        ArrayList<TLRPC.MessageEntity> result = new ArrayList<>();
        if (entities == null) {
            return result;
        }
        for (TLRPC.MessageEntity entity : entities) {
            int[] run = MessageImageText.clip(entity.offset, entity.length, range[0], range[1]);
            TLRPC.MessageEntity copy = run == null ? null : shallowCopy(entity);
            if (copy != null) {
                copy.offset = run[0];
                copy.length = run[1];
                result.add(copy);
            }
        }
        return result;
    }

    /**
     * Every instance field, whatever the TL layer class, so a field upstream adds later still reaches the picture.
     * A hand-written list (MessageEntityView.copyMessage) is already missing fields the cell reads.
     */
    @SuppressWarnings("unchecked")
    private static <T> T shallowCopy(T message) {
        try {
            T copy = (T) message.getClass().getDeclaredConstructor().newInstance();
            for (Class<?> c = message.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    int modifiers = field.getModifiers();
                    if (Modifier.isStatic(modifiers) || Modifier.isFinal(modifiers)) {
                        continue;
                    }
                    field.setAccessible(true);
                    field.set(copy, field.get(message));
                }
            }
            return copy;
        } catch (Throwable e) {
            FileLog.e(e);
            return null;
        }
    }
}
