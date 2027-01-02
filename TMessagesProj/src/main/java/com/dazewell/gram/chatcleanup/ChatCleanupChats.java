package com.dazewell.gram.chatcleanup;

import android.text.TextUtils;

import com.dazewell.gram.specialchats.SpecialChats;
import com.dazewell.gram.statustrack.StatusTrackController;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What the app knows about an account's private chats right now (#chat-cleanup). Stores nothing; UI thread unless noted. */
final class ChatCleanupChats {

    private ChatCleanupChats() {}

    /**
     * The private chats that may be offered at all, those in the Archive too, in the list's order. Left out is whatever the user
     * has singled out: pinned chats, chats added to a folder by hand, tracked people, and chats with a setting of their
     * own, which may also hide their name or last message.
     */
    static Map<Long, TLRPC.User> eligible(int account) {
        MessagesController controller = MessagesController.getInstance(account);
        StatusTrackController tracker = StatusTrackController.getInstance(account);
        Set<Long> kept = new HashSet<>(SpecialChats.dialogs(account));
        for (MessagesController.DialogFilter folder : controller.getDialogFilters()) {
            kept.addAll(folder.alwaysShow);
            for (int i = 0; i < folder.pinnedDialogs.size(); i++) kept.add(folder.pinnedDialogs.keyAt(i));
        }
        kept.add(UserConfig.getInstance(account).getClientUserId());
        kept.add(UserObject.VERIFY);

        Map<Long, TLRPC.User> chats = new LinkedHashMap<>();
        for (TLRPC.Dialog dialog : controller.getAllDialogs()) {
            long id = dialog.id;
            if (dialog.pinned || !DialogObject.isUserDialog(id) || kept.contains(id)
                    || UserObject.isReplyUser(id) || UserObject.isService(id) || controller.isPromoDialog(id, false) || tracker.hasEntry(id)) continue;
            TLRPC.User user = controller.getUser(id);
            // without the access hash the server refuses the whole request that names the chat
            if (user == null || user.access_hash == 0 || MessagesController.isSupportUser(user)) continue;
            chats.put(id, user);
        }
        return chats;
    }

    static int group(int account, TLRPC.User user, int wrote) {
        // not UserObject.isDeleted, which also calls a user that isn't loaded deleted
        boolean spam = MessagesController.getInstance(account).isDialogSpam(user.id);
        return ChatCleanupRules.group(user.deleted, isContact(account, user), spam, user.bot, wrote);
    }

    private static boolean isContact(int account, TLRPC.User user) {
        return UserObject.isContact(user) || ContactsController.getInstance(account).isContact(user.id);
    }

    /**
     * Chats chosen for an action that runs a moment later. One that was answered, became a contact or was singled out in
     * between is let go; what was already so when it was chosen doesn't count.
     */
    static final class Choice {
        private final int account;
        private final List<Long> ids;
        private final Set<Long> contactsBefore = new HashSet<>();
        private final Map<Long, Integer> wroteBefore = new HashMap<>();

        Choice(int account, List<Long> ids) {
            this.account = account;
            this.ids = ids;
            for (long id : ids) {
                if (isContactNow(id)) contactsBefore.add(id);
                wroteBefore.put(id, lastWroteInMemory(account, id));
            }
        }

        List<Long> ids() {
            return ids;
        }

        /** For all of them at once; going through the chat list for each would hold up the screen. */
        ArrayList<Long> stillHolding() {
            return stillHolding(ids);
        }

        boolean stillHolds(long id) {
            return !stillHolding(Collections.singletonList(id)).isEmpty();
        }

        private ArrayList<Long> stillHolding(List<Long> some) {
            Set<Long> eligible = eligible(account).keySet();
            ArrayList<Long> holding = new ArrayList<>();
            for (long id : some) {
                if (eligible.contains(id) && (contactsBefore.contains(id) || !isContactNow(id))
                        && lastWroteInMemory(account, id) <= wroteBefore.get(id)) holding.add(id);
            }
            return holding;
        }

        private boolean isContactNow(long id) {
            TLRPC.User user = MessagesController.getInstance(account).getUser(id);
            return user != null && isContact(account, user);
        }
    }

    /** Signs in memory that the user wrote there. The preference is the app's own mark for it, set for every loaded message. */
    static boolean wroteInMemory(int account, long dialogId) {
        return lastWroteInMemory(account, dialogId) > 0;
    }

    /** The date of the latest such sign, 1 for one without a date, or 0. */
    private static int lastWroteInMemory(int account, long dialogId) {
        int date = MessagesController.getNotificationsSettings(account).getBoolean("dialog_bar_replied" + dialogId, false) ? 1 : 0;
        TLRPC.DraftMessage draft = MediaDataController.getInstance(account).getDraft(dialogId, 0);
        if (draft != null) date = Math.max(1, draft.date);
        ArrayList<MessageObject> last = MessagesController.getInstance(account).dialogMessage.get(dialogId);
        if (last == null) return date;
        for (MessageObject message : last) {
            if (message != null && message.messageOwner != null && isOwn(message.messageOwner)) date = Math.max(date, Math.max(1, message.messageOwner.date));
        }
        return date;
    }

    /** Which of these chats have a stored or a scheduled message of the user; null if that can't be told. Storage queue only. */
    static Set<Long> wroteInDatabase(MessagesStorage storage, ArrayList<Long> dialogIds) {
        Set<Long> wrote = new HashSet<>();
        String ids = TextUtils.join(",", dialogIds);
        boolean read = collect(storage, "SELECT DISTINCT uid FROM messages_v2 WHERE uid IN (" + ids + ") AND out = 1", wrote)
                && collect(storage, "SELECT DISTINCT uid FROM scheduled_messages_v2 WHERE uid IN (" + ids + ")", wrote);
        return read ? wrote : null;
    }

    private static boolean collect(MessagesStorage storage, String query, Set<Long> ids) {
        SQLiteCursor cursor = null;
        try {
            cursor = storage.getDatabase().queryFinalized(query);
            while (cursor.next()) ids.add(cursor.longValue(0));
            return true;
        } catch (Exception e) {
            FileLog.e(e);
            return false;
        } finally {
            if (cursor != null) cursor.dispose();
        }
    }

    /** A message of the user, a call they took part in, or a message they reacted to. */
    static boolean isOwn(TLRPC.Message message) {
        if (message.out) return true;
        if ((message.action instanceof TLRPC.TL_messageActionPhoneCall || message.action instanceof TLRPC.TL_messageActionConferenceCall)
                && callDuration(message.action) > 0) return true;
        if (message.reactions == null) return false;
        for (TLRPC.ReactionCount reaction : message.reactions.results) {
            if (reaction.chosen) return true;
        }
        return false;
    }

    private static int callDuration(TLRPC.MessageAction action) {
        // this one hides the field it inherits
        return action instanceof TLRPC.TL_messageActionConferenceCall ? ((TLRPC.TL_messageActionConferenceCall) action).duration : action.duration;
    }

    /** The chat deletes, or has deleted, messages without leaving a trace of them. */
    static boolean leavesGaps(TLRPC.Message message) {
        return message.ttl_period != 0 || message.action instanceof TLRPC.TL_messageActionHistoryClear
                || message.action instanceof TLRPC.TL_messageActionSetMessagesTTL;
    }
}
