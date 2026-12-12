package com.dazewell.gram.personalreplies;

import android.text.TextUtils;
import android.util.SparseArray;
import android.util.SparseIntArray;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;

import xyz.nextalone.nagram.NaConfig;

/**
 * Keeps the locally derived reply counts for the private chats looked at
 * lately, one instance per account.
 *
 * <p>A page of history read from the local database brings its counts along
 * (see {@link #preload}), so its messages are first drawn with the right number.
 * Everything else is pulled lazily: a cell asks for a count, and an id nobody
 * has answered for yet goes into a pending set that gets resolved in a single
 * coalesced query.
 *
 * <p>A shown count never drops to zero just to be read again. A reply to an id
 * already in the cache bumps that one count in place; a change no single bump
 * can repair (a delete, a history clear) only marks the counts stale, and the
 * old value stays up until the new one is known.
 *
 * <p>Everything but the storage reads runs on the main thread.
 */
public final class PersonalRepliesController implements NotificationCenter.NotificationCenterDelegate {

    /** Guard against a very long scrollback filling a dialog's cache. */
    private static final int CACHE_LIMIT = 20000;
    /** Chats kept at once. Two can be on screen together during a transition. */
    private static final int DIALOG_LIMIT = 8;
    /** Size of {@link #recentReplies}. */
    private static final int RECENT_LIMIT = 256;
    /** A history page with more reply rows than this is left to the lazy path, so it can't hold up the chat. */
    private static final int PRELOAD_ROW_LIMIT = 500;

    private static final PersonalRepliesController[] instances = new PersonalRepliesController[UserConfig.MAX_ACCOUNT_COUNT];

    private final int currentAccount;
    /** Most recently used last. */
    private final ArrayList<DialogCounts> dialogs = new ArrayList<>();
    /**
     * The latest replies announced in private chats: parent id in the high half of
     * the key and child id in the low one, message ids being unique across an
     * account's private chats, with the dialog id as the value. A reply is announced
     * before its database write is even queued (see {@code TL_updateShortMessage}),
     * so a query can miss one whichever of the two came first, even in a chat that
     * is only now being opened. {@link DialogCounts#settle} adds those it didn't
     * see, by membership and not by any assumed order.
     */
    private final LinkedHashMap<Long, Long> recentReplies = new LinkedHashMap<>();
    /** Bumped by every invalidate, so a preload that read the database before it can tell. */
    private volatile int invalidations;

    private PersonalRepliesController(int account) {
        currentAccount = account;
        // the cell bind path is what creates this, so registration has to be posted rather than
        // run inline: NotificationCenter only accepts observers from the main thread
        AndroidUtilities.runOnUIThread(() -> {
            NotificationCenter center = NotificationCenter.getInstance(currentAccount);
            center.addObserver(this, NotificationCenter.didReceiveNewMessages);
            center.addObserver(this, NotificationCenter.messagesDeleted);
            center.addObserver(this, NotificationCenter.historyCleared);
            center.addObserver(this, NotificationCenter.messageReceivedByServer);
            center.addObserver(this, NotificationCenter.appDidLogout);
        });
    }

    public static synchronized PersonalRepliesController getInstance(int account) {
        PersonalRepliesController instance = instances[account];
        if (instance == null) {
            instance = instances[account] = new PersonalRepliesController(account);
        }
        return instance;
    }

    public static boolean enabled() {
        return NaConfig.INSTANCE.getPersonalReplies().Bool();
    }

    /**
     * Ordinary one-to-one cloud chats only. Bots, Saved Messages, the Replies
     * service peer, groups and channels all either have their own thread UI or
     * no meaningful notion of a private reply. Secret chats fall out for free:
     * their dialog ids are encrypted-encoded, never a plain positive user id.
     */
    public static boolean isEligibleDialog(int account, long dialogId) {
        if (!enabled() || dialogId <= 0 || DialogObject.isEncryptedDialog(dialogId)) {
            return false;
        }
        if (dialogId == UserConfig.getInstance(account).getClientUserId() || UserObject.isReplyUser(dialogId)) {
            return false;
        }
        TLRPC.User user = MessagesController.getInstance(account).getUser(dialogId);
        return user != null && !user.bot && !user.deleted;
    }

    /** Locally derived reply count for a message, 0 while unknown or ineligible. */
    public static int getCount(int account, MessageObject message) {
        if (message == null || message.messageOwner == null || message.getId() <= 0 || message.scheduled) {
            return 0;
        }
        if (com.dazewell.gram.messageimage.MessageImagePreview.isPictureCopy(message)) {
            return 0; // a Share as image picture shows no reply count; the copy shares the chat message's id
        }
        long dialogId = message.getDialogId();
        if (!isEligibleDialog(account, dialogId)) {
            return 0;
        }
        return getInstance(account).dialog(dialogId).count(message.getId());
    }

    /**
     * Whether the message menu offers the thread view: the message has stored
     * replies, or is itself a reply to something in this chat.
     */
    public static boolean canViewThread(int account, MessageObject message) {
        if (message == null || message.messageOwner == null || message.getId() <= 0 || message.scheduled) {
            return false;
        }
        long dialogId = message.getDialogId();
        if (!isEligibleDialog(account, dialogId)) {
            return false;
        }
        return getInstance(account).dialog(dialogId).count(message.getId()) > 0
                || PersonalRepliesStorage.isReplyInDialog(message.messageOwner, dialogId);
    }

    /**
     * The message a thread should be looked up from. A reply to an album targets
     * whichever member was pressed, so any member can hold its replies or its
     * own reply link: the pressed member is used when it qualifies, then the
     * primary, as the item opened from it before threads walked upward, then the
     * first member that does. For anything but an album it's the message itself.
     */
    public static MessageObject threadAnchor(int account, MessageObject message, MessageObject.GroupedMessages group) {
        if (group == null || group.messages.isEmpty()) {
            return message;
        }
        if (canViewThread(account, message)) {
            return message;
        }
        MessageObject primary = group.findPrimaryMessageObject();
        if (primary == null) {
            primary = message;
        }
        if (primary != message && canViewThread(account, primary)) {
            return primary;
        }
        for (int i = 0; i < group.messages.size(); i++) {
            MessageObject member = group.messages.get(i);
            if (member != primary && member != message && canViewThread(account, member)) {
                return member;
            }
        }
        return primary;
    }

    /** Stored replies to every member of an album together, 0 while unknown or ineligible. */
    public static int getCount(int account, MessageObject.GroupedMessages group) {
        int total = 0;
        for (int i = 0; i < group.messages.size(); i++) {
            total += getCount(account, group.messages.get(i));
        }
        return Math.min(total, PersonalRepliesStorage.THREAD_LIMIT);
    }

    private DialogCounts find(long dialogId) {
        for (int i = dialogs.size() - 1; i >= 0; i--) {
            if (dialogs.get(i).dialogId == dialogId) {
                return dialogs.get(i);
            }
        }
        return null;
    }

    private DialogCounts dialog(long dialogId) {
        DialogCounts dialog = find(dialogId);
        if (dialog == null) {
            dialog = new DialogCounts(dialogId);
            if (dialogs.size() >= DIALOG_LIMIT) {
                dialogs.remove(0).inFlightIds = null;
            }
            dialogs.add(dialog);
        } else if (dialogs.get(dialogs.size() - 1) != dialog) {
            dialogs.remove(dialog);
            dialogs.add(dialog);
        }
        return dialog;
    }

    /**
     * Counts the replies to a page of history as it's read, on the storage queue,
     * so the counts reach the main thread ahead of the messages themselves.
     */
    public static void preload(int account, long dialogId, ArrayList<TLRPC.Message> messages) {
        if (messages.isEmpty() || !isEligibleDialog(account, dialogId)) {
            return;
        }
        ArrayList<Integer> ids = new ArrayList<>(messages.size());
        for (int i = 0, size = messages.size(); i < size; i++) {
            if (messages.get(i).id > 0) {
                ids.add(messages.get(i).id);
            }
        }
        PersonalRepliesController controller = getInstance(account);
        int invalidations = controller.invalidations;
        SparseIntArray found = new SparseIntArray();
        SparseArray<ArrayList<Integer>> foundChildIds = new SparseArray<>();
        if (!PersonalRepliesStorage.countReplies(account, dialogId, ids, found, foundChildIds, PRELOAD_ROW_LIMIT, false)) {
            AndroidUtilities.runOnUIThread(() -> {
                DialogCounts dialog = controller.find(dialogId);
                if (dialog != null) {
                    dialog.markStale(ids);
                }
            });
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            if (invalidations == controller.invalidations) {
                controller.dialog(dialogId).settle(ids, found, foundChildIds);
            }
        });
    }

    /** The counts of one chat. */
    private final class DialogCounts {

        final long dialogId;
        private final SparseIntArray counts = new SparseIntArray();
        /** Ids in {@link #counts} whose value has to be read again, though it's still the one to show. */
        private final SparseIntArray stale = new SparseIntArray();
        private final SparseIntArray pending = new SparseIntArray();
        /**
         * Exact set of child ids already reflected in the matching entry of
         * {@link #counts}, keyed by parent id. {@code messageReceivedByServer}
         * posts twice for the same send, while two different outgoing replies can
         * be acknowledged out of id order, so only exact membership tells one
         * reply announced twice from two replies; a highest-seen id can't.
         */
        private final SparseArray<ArrayList<Integer>> appliedChildIds = new SparseArray<>();
        /** Ids of the query currently on the storage queue, or null when nothing is outstanding. */
        ArrayList<Integer> inFlightIds;
        private boolean requestScheduled;

        DialogCounts(long dialogId) {
            this.dialogId = dialogId;
        }

        int count(int messageId) {
            int index = counts.indexOfKey(messageId);
            if ((index < 0 || stale.indexOfKey(messageId) >= 0) && pending.indexOfKey(messageId) < 0
                    && (inFlightIds == null || !inFlightIds.contains(messageId))) {
                pending.put(messageId, 1);
                scheduleRequest();
            }
            return index >= 0 ? counts.valueAt(index) : 0;
        }

        /**
         * Bumps one cached count in place. An id not answered for yet is left for
         * the query that will answer it, which picks the reply up from
         * {@link #recentReplies} if it has to. Returns whether a count changed.
         */
        boolean increment(int parentId, int childId) {
            int index = counts.indexOfKey(parentId);
            if (index < 0 || counts.valueAt(index) >= PersonalRepliesStorage.THREAD_LIMIT) {
                // a capped count can't rise any more, so there is no point remembering ids against it
                return false;
            }
            ArrayList<Integer> applied = appliedChildIds.get(parentId);
            if (applied == null) {
                applied = new ArrayList<>();
                appliedChildIds.put(parentId, applied);
            } else if (applied.contains(childId)) {
                return false;
            }
            applied.add(childId);
            counts.put(parentId, counts.valueAt(index) + 1);
            return true;
        }

        private void scheduleRequest() {
            // a query already on the storage queue starts the next one itself once it's done
            if (requestScheduled || inFlightIds != null) {
                return;
            }
            requestScheduled = true;
            // let the rest of the pass queue its ids before going to disk, so one
            // screenful of cells costs one query rather than one query per cell
            AndroidUtilities.runOnUIThread(this::runRequest);
        }

        private void runRequest() {
            requestScheduled = false;
            if (pending.size() == 0 || inFlightIds != null) {
                return;
            }
            final ArrayList<Integer> ids = new ArrayList<>(pending.size());
            for (int i = 0; i < pending.size(); i++) {
                ids.add(pending.keyAt(i));
            }
            pending.clear();
            inFlightIds = ids;
            MessagesStorage.getInstance(currentAccount).getStorageQueue().postRunnable(() -> {
                SparseIntArray found = new SparseIntArray();
                SparseArray<ArrayList<Integer>> foundChildIds = new SparseArray<>();
                boolean read = PersonalRepliesStorage.countReplies(currentAccount, dialogId, ids, found, foundChildIds, PersonalRepliesStorage.CANDIDATE_LIMIT, true);
                AndroidUtilities.runOnUIThread(() -> {
                    // an invalidate or an eviction supersedes an outstanding query by dropping
                    // inFlightIds without waiting for it, so a late result has to check it's still wanted
                    if (inFlightIds != ids) {
                        return;
                    }
                    if (read) {
                        settle(ids, found, foundChildIds);
                    } // else nothing is known about these ids, so they stay as they are and get asked for again on their next use
                    inFlightIds = null;
                    if (pending.size() > 0) {
                        scheduleRequest();
                    }
                });
            });
        }

        /**
         * Takes over what a query found for {@code ids}, plus any reply announced
         * here that it didn't see yet. Only reports a change a cell can be showing.
         */
        private void settle(ArrayList<Integer> ids, SparseIntArray found, SparseArray<ArrayList<Integer>> foundChildIds) {
            for (long reply : recentReplies.keySet()) {
                int parentId = (int) (reply >> 32);
                int childId = (int) reply;
                ArrayList<Integer> children = foundChildIds.get(parentId);
                if (children == null) {
                    children = new ArrayList<>();
                    foundChildIds.put(parentId, children);
                }
                if (!children.contains(childId)) {
                    children.add(childId);
                    found.put(parentId, found.get(parentId) + 1);
                }
            }
            if (counts.size() > CACHE_LIMIT) {
                counts.clear();
                stale.clear();
                appliedChildIds.clear();
            }
            boolean changed = false;
            for (int i = 0; i < ids.size(); i++) {
                int id = ids.get(i);
                int value = Math.min(PersonalRepliesStorage.THREAD_LIMIT, found.get(id));
                // a cell that asked before the answer was known shows 0; an id nobody asked about isn't on screen
                boolean asked = counts.indexOfKey(id) >= 0 || pending.indexOfKey(id) >= 0 || inFlightIds != null && inFlightIds.contains(id);
                changed |= asked && counts.get(id) != value;
                counts.put(id, value);
                stale.delete(id);
                pending.delete(id);
                ArrayList<Integer> children = foundChildIds.get(id);
                if (children != null && value < PersonalRepliesStorage.THREAD_LIMIT) {
                    appliedChildIds.put(id, children);
                } else {
                    appliedChildIds.remove(id);
                }
            }
            if (changed) {
                notifyChanged();
            }
        }

        void markStale(ArrayList<Integer> ids) {
            for (int i = 0; i < ids.size(); i++) {
                if (counts.indexOfKey(ids.get(i)) >= 0) {
                    stale.put(ids.get(i), 1);
                }
            }
        }

        /** Has every count read again on its next use, showing the old one until then. */
        void invalidate() {
            // an outstanding query may have read the database before the change, so it can't be let in
            inFlightIds = null;
            pending.clear();
            for (int i = 0; i < counts.size(); i++) {
                stale.put(counts.keyAt(i), 1);
            }
            // gets the visible cells to ask again
            notifyChanged();
        }

        private void notifyChanged() {
            NotificationCenter.getInstance(currentAccount)
                    .postNotificationName(NotificationCenter.personalRepliesCountsUpdated, dialogId);
        }
    }

    /**
     * Loads the whole stored thread {@code messageId} belongs to for the in-place
     * thread view: the highest stored message it replies up to, then every stored
     * reply below that, root first. Hands back ready-to-render message objects.
     */
    public static void loadThread(int account, long dialogId, int messageId, Utilities.Callback<ArrayList<MessageObject>> onDone) {
        MessagesStorage.getInstance(account).getStorageQueue().postRunnable(() -> {
            ArrayList<Long> usersToLoad = new ArrayList<>();
            ArrayList<Long> chatsToLoad = new ArrayList<>();
            int topId = PersonalRepliesStorage.findThreadTop(account, dialogId, messageId);
            ArrayList<TLRPC.Message> loaded = PersonalRepliesStorage.loadThread(account, dialogId, topId, usersToLoad, chatsToLoad);
            ArrayList<TLRPC.User> users = new ArrayList<>();
            ArrayList<TLRPC.Chat> chats = new ArrayList<>();
            try {
                if (!usersToLoad.isEmpty()) {
                    MessagesStorage.getInstance(account).getUsersInternal(usersToLoad, users);
                }
                if (!chatsToLoad.isEmpty()) {
                    MessagesStorage.getInstance(account).getChatsInternal(TextUtils.join(",", chatsToLoad), chats);
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
            AndroidUtilities.runOnUIThread(() -> {
                MessagesController controller = MessagesController.getInstance(account);
                controller.putUsers(users, true);
                controller.putChats(chats, true);
                ArrayList<MessageObject> result = new ArrayList<>(loaded.size());
                for (int i = 0; i < loaded.size(); i++) {
                    result.add(new MessageObject(account, loaded.get(i), true, true));
                }
                onDone.run(result);
            });
        });
    }

    /**
     * Counts the replies in a page of history that came from the server: they are
     * never announced, and their parent can be a message counted long before.
     */
    public static void onHistoryStored(int account, long dialogId, ArrayList<TLRPC.Message> messages) {
        if (!isEligibleDialog(account, dialogId)) {
            return;
        }
        ArrayList<TLRPC.Message> replies = new ArrayList<>();
        for (int i = 0, size = messages.size(); i < size; i++) {
            TLRPC.Message message = messages.get(i);
            if (isCountedReply(message, dialogId)) {
                replies.add(message);
            }
        }
        if (!replies.isEmpty()) {
            AndroidUtilities.runOnUIThread(() -> getInstance(account).onReplies(dialogId, replies));
        }
    }

    private static boolean isCountedReply(TLRPC.Message message, long dialogId) {
        return message != null && !message.ayuDeleted && message.id > 0 && !MessageObject.isEphemeral(message)
                && PersonalRepliesStorage.isReplyInDialog(message, dialogId);
    }

    private void onReplies(long dialogId, ArrayList<TLRPC.Message> replies) {
        boolean changed = false;
        for (int i = 0, size = replies.size(); i < size; i++) {
            changed |= onReply(dialogId, replies.get(i).reply_to.reply_to_msg_id, replies.get(i).id);
        }
        if (changed) {
            find(dialogId).notifyChanged();
        }
    }

    private boolean onReply(long dialogId, int parentId, int childId) {
        if (parentId <= 0 || !isEligibleDialog(currentAccount, dialogId)) {
            return false;
        }
        recentReplies.put((long) parentId << 32 | childId, dialogId);
        if (recentReplies.size() > RECENT_LIMIT) {
            Iterator<Long> oldest = recentReplies.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
        DialogCounts dialog = find(dialogId);
        return dialog != null && dialog.increment(parentId, childId);
    }

    /** Marks what we know as outdated, for one dialog or, with 0, for all of them. */
    private void invalidate(long dialogId) {
        invalidations++;
        for (DialogCounts dialog : new ArrayList<>(dialogs)) {
            if (dialogId == 0 || dialogId == dialog.dialogId) {
                dialog.invalidate();
            }
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.didReceiveNewMessages) {
            //noinspection unchecked
            onNewMessages((Long) args[0], (ArrayList<MessageObject>) args[1], (Boolean) args[2], (Integer) args[3]);
        } else if (id == NotificationCenter.appDidLogout) {
            // the next login in this slot has its own message ids
            invalidations++;
            for (int i = 0; i < dialogs.size(); i++) {
                dialogs.get(i).inFlightIds = null;
            }
            dialogs.clear();
            recentReplies.clear();
        } else if (id == NotificationCenter.historyCleared) {
            recentReplies.values().removeIf(args[0]::equals);
            invalidate((Long) args[0]);
        } else if (id == NotificationCenter.messagesDeleted) {
            long channelId = (Long) args[1];
            if (channelId > 0) {
                // a delete in a channel/supergroup (positive channelId) can never change a
                // private dialog's reply count; a zero or negative channelId (the latter is how
                // ephemeral deletes in a user dialog are encoded) still falls through below
                return;
            }
            // the payload names neither the message's dialog nor its parent, so there is nothing
            // to increment against; have everything read again
            ArrayList<?> deleted = (ArrayList<?>) args[0];
            recentReplies.keySet().removeIf(reply -> deleted.contains((int) (long) reply));
            invalidate(0);
        } else if (id == NotificationCenter.messageReceivedByServer) {
            onMessageAcked((Long) args[3], (TLRPC.Message) args[2], (Boolean) args[6]);
        }
    }

    /**
     * Bumps the parent's cached count for each newly arrived message that is
     * an eligible reply, instead of the old clear-then-requery: that is what
     * produced a visible drop to zero before every real value returned.
     *
     * <p>{@code didReceiveNewMessages} is also re-used to re-announce messages
     * that are not freshly received at all: {@code mode}/{@code scheduled}
     * filter out scheduled and quick-reply batches, {@code getId() <= 0} skips
     * a reply still using its local temp id (picked up separately once it has
     * a real one, see {@link #onMessageAcked}), {@code ayuDeleted} skips Ghost
     * Mode re-displaying a previously deleted message, and
     * {@link MessageObject#isEphemeral} skips the ephemeral-message replay –
     * none of those three ever land in {@code messages_v2}, so counting them
     * here would produce a value the SQL-backed query can never reproduce.
     */
    private void onNewMessages(long dialogId, ArrayList<MessageObject> messages, boolean scheduled, int mode) {
        if (scheduled || mode != 0 || messages == null) {
            return;
        }
        ArrayList<TLRPC.Message> replies = new ArrayList<>();
        for (int i = 0, size = messages.size(); i < size; i++) {
            MessageObject message = messages.get(i);
            if (message != null && isCountedReply(message.messageOwner, dialogId)) {
                replies.add(message.messageOwner);
            }
        }
        onReplies(dialogId, replies);
    }

    /**
     * A reply sent from this device is announced through
     * {@code didReceiveNewMessages} with its local temp id, which
     * {@link #onNewMessages} deliberately skips – a still-negative id can't be
     * looked back up once the server assigns the real one. This is what
     * counts it once that happens. Every producer of this notification names
     * the dialog in its fourth argument (see e.g. the send-completion
     * callbacks in {@code SendMessagesHelper}), so unlike {@code
     * messagesDeleted} there is always somewhere to increment against; a
     * channel or secret-chat dialog id simply isn't
     * eligible.
     *
     * <p>Ordinary sends post this notification twice for the same message
     * (once right after the send call returns, again after the local database
     * write finishes), and the id-correction path for a channel send (a
     * {@code TL_updateMessageID} update, handled in {@code
     * MessagesController#processUpdates}) posts it with a {@code null}
     * message object since it only has raw ids there, not the full message.
     * Neither needs special-casing here: {@link DialogCounts#increment}'s own exact
     * per-parent membership check absorbs the repeat post - and, unlike a
     * highest-seen-id comparison, also handles two distinct outgoing replies
     * to the same parent acknowledging out of id order - and a {@code null}
     * message is simply dropped.
     */
    private void onMessageAcked(long dialogId, TLRPC.Message message, boolean scheduled) {
        if (!scheduled && isCountedReply(message, dialogId)) {
            ArrayList<TLRPC.Message> replies = new ArrayList<>();
            replies.add(message);
            onReplies(dialogId, replies);
        }
    }
}
