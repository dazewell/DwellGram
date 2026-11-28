package com.dazewell.gram.reactioneditdate;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;

import java.util.Arrays;

import xyz.nextalone.nagram.NaConfig;

/**
 * In private chats Telegram's server moves edit_date to the time of a reaction when someone reacts
 * to a message that was edited before, so "edited at" turns into "reacted at". This keeps the last
 * real edit date we saw for such messages and puts it back whenever a MessageObject is built for one.
 * <p>
 * The kept date lives in a per-account prefs file, not in the stored message: history reloads
 * replace the stored row wholesale, so a date fixed only there would be lost on the next chat open.
 */
public final class ReactionEditDate {

    // The stamp matched to the second in every capture we have; one second of slack is cheap insurance.
    private static final int TOLERANCE_SECONDS = 1;

    private static final SharedPreferences[] PREFS = new SharedPreferences[UserConfig.MAX_ACCOUNT_COUNT];

    private ReactionEditDate() {
    }

    /**
     * Storage thread, from the edit-update path that has the previously stored copy. Notices a
     * reaction stamp, remembers the real date and writes it back into the incoming message.
     */
    public static void onServerEdit(int account, TLRPC.Message oldMessage, TLRPC.Message message) {
        if (oldMessage == null || message == null || !enabled()) {
            return;
        }
        long dialogId = MessageObject.getDialogId(message);
        if (!eligible(account, dialogId, message)) {
            return;
        }
        String key = key(dialogId, message.id);
        int hash = contentHash(message);
        if (hash != contentHash(oldMessage)) {
            // A real edit: from here on the server's date is the right one.
            remove(account, key);
            return;
        }
        if (message.edit_date == 0 || message.edit_date == oldMessage.edit_date
                || !matchesReaction(message, message.edit_date) || !isEdited(oldMessage)) {
            return;
        }
        int realDate;
        int[] kept = read(account, key);
        if (kept != null && kept[1] == hash) {
            realDate = kept[0];
        } else if (matchesReaction(oldMessage, oldMessage.edit_date)) {
            // The date we had is itself a stamp, so there is nothing true to keep.
            return;
        } else {
            realDate = oldMessage.edit_date;
        }
        if (realDate <= 0 || realDate > message.edit_date) {
            return;
        }
        if (kept == null || kept[0] != realDate || kept[1] != hash) {
            prefs(account).edit().putString(key, realDate + ":" + hash).apply();
        }
        message.edit_date = realDate;
    }

    /**
     * Any thread, from MessageObject's constructor. Puts the kept date back over whatever the
     * server copy says, as long as the text, formatting and media are still the ones it was kept for.
     */
    public static void apply(int account, TLRPC.Message message) {
        if (message == null || message.edit_date == 0 || !enabled()) {
            return;
        }
        long dialogId = MessageObject.getDialogId(message);
        if (!eligible(account, dialogId, message)) {
            return;
        }
        int[] kept = read(account, key(dialogId, message.id));
        // A hash mismatch means a real edit since, or a history revision row; neither gets the date.
        if (kept != null && kept[1] == contentHash(message) && message.edit_date >= kept[0]) {
            message.edit_date = kept[0];
        }
    }

    private static boolean enabled() {
        return NaConfig.INSTANCE.getReactionEditDateFix().Bool();
    }

    private static boolean eligible(int account, long dialogId, TLRPC.Message message) {
        // Live location moves edit_date with every position update, which the content hash cannot see,
        // so a kept date would freeze its "updated" time.
        return account >= 0 && account < UserConfig.MAX_ACCOUNT_COUNT && message.id > 0
                && !(message.media instanceof TLRPC.TL_messageMediaGeoLive)
                && DialogObject.isUserDialog(dialogId)
                && dialogId != UserConfig.getInstance(account).getClientUserId();
    }

    private static boolean isEdited(TLRPC.Message message) {
        return (message.flags & TLRPC.MESSAGE_FLAG_EDITED) != 0 && message.edit_date != 0 && !message.edit_hide;
    }

    private static boolean matchesReaction(TLRPC.Message message, int date) {
        if (date == 0 || message.reactions == null || message.reactions.recent_reactions == null) {
            return false;
        }
        for (int i = 0, n = message.reactions.recent_reactions.size(); i < n; i++) {
            TLRPC.MessagePeerReaction reaction = message.reactions.recent_reactions.get(i);
            if (reaction != null && Math.abs(reaction.date - date) <= TOLERANCE_SECONDS) {
                return true;
            }
        }
        return false;
    }

    private static int contentHash(TLRPC.Message message) {
        int h = message.message == null ? 0 : message.message.hashCode();
        if (message.entities != null) {
            for (int i = 0, n = message.entities.size(); i < n; i++) {
                TLRPC.MessageEntity e = message.entities.get(i);
                if (e == null) {
                    continue;
                }
                // Whole entity: custom emoji ids, quote collapse, code language and mention targets are all edits.
                h = 31 * h + serializedHash(e);
            }
        }
        // Edits that keep the text and the file still count: caption above or below, spoiler, preview size, buttons.
        h = 31 * h + (message.invert_media ? 1 : 0);
        h = 31 * h + (message.media == null ? 0 : message.media.getClass().getName().hashCode());
        if (message.media instanceof TLRPC.TL_messageMediaWebPage) {
            // A link preview fills in after the fact without anyone editing, so only the choices the author made count.
            h = 31 * h + (message.media.force_large_media ? 1 : 0);
            h = 31 * h + (message.media.force_small_media ? 2 : 0);
        } else {
            TLRPC.Photo photo = MessageObject.getPhoto(message);
            TLRPC.Document document = MessageObject.getDocument(message);
            h = 31 * h + (photo == null ? 0 : Long.hashCode(photo.id));
            h = 31 * h + (document == null ? 0 : Long.hashCode(document.id));
            h = 31 * h + (message.media != null && message.media.spoiler ? 1 : 0);
            // Checklists, polls and the like carry their content in the media itself. Files are left to their ids,
            // because a reload refreshes their file references without an edit.
            if (photo == null && document == null && message.media != null && !(message.media instanceof TLRPC.TL_messageMediaEmpty)) {
                h = 31 * h + serializedHash(message.media);
            }
        }
        if (message.reply_markup != null) {
            h = 31 * h + serializedHash(message.reply_markup);
        }
        return h;
    }

    private static int serializedHash(TLObject object) {
        try {
            SerializedData data = new SerializedData(object.getObjectSize());
            object.serializeToStream(data);
            int h = Arrays.hashCode(data.toByteArray());
            data.cleanup();
            return h;
        } catch (Exception e) {
            // Runs inside MessageObject's constructor, so it must not throw. An identity hash never matches a kept one,
            // which leaves the server's date in place.
            return System.identityHashCode(object);
        }
    }

    private static String key(long dialogId, int messageId) {
        return dialogId + "_" + messageId;
    }

    // {date, hash}, or null when absent or unparseable.
    private static int[] read(int account, String key) {
        String value = prefs(account).getString(key, null);
        if (value == null) {
            return null;
        }
        int colon = value.indexOf(':');
        if (colon <= 0) {
            return null;
        }
        try {
            return new int[]{Integer.parseInt(value.substring(0, colon)), Integer.parseInt(value.substring(colon + 1))};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void remove(int account, String key) {
        SharedPreferences p = prefs(account);
        if (p.contains(key)) {
            p.edit().remove(key).apply();
        }
    }

    private static SharedPreferences prefs(int account) {
        SharedPreferences p = PREFS[account];
        if (p == null) {
            // Racing threads get the same instance back from the framework, so this needs no lock.
            p = ApplicationLoader.applicationContext.getSharedPreferences("reactioneditdate_" + account, Context.MODE_PRIVATE);
            PREFS[account] = p;
        }
        return p;
    }
}
