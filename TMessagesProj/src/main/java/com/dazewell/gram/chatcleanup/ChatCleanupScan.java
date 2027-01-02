package com.dazewell.gram.chatcleanup;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Loads the rest of an account's chat list and Archive, then finds out in which of the chats the user ever wrote (#chat-cleanup).
 *
 * <p>LIST to CHECK to DONE, never back, all on the UI thread. Every answer that comes in later than its phase is dropped,
 * so {@link #stop} may be called at any time. A chat without an answer is UNKNOWN.
 *
 * <p>The history itself is read because the server is known to ignore {@code from_id} when a private chat is searched,
 * so it can't be asked for the user's own messages there. Reading it marks nothing as read.
 */
final class ChatCleanupScan implements NotificationCenter.NotificationCenterDelegate {

    private static final int LIST = 0;
    private static final int CHECK = 1;
    private static final int DONE = 2;

    private static final int[] FOLDERS = {0, 1}; // the main list, the Archive
    private static final int PAGE = 100;
    private static final int MAX_PAGES = 3;
    private static final int PARALLEL = 4;

    private final int account;
    private final int guid;
    private final Runnable onChange;
    private final Map<Long, Integer> answers = new HashMap<>();
    private final ArrayDeque<Long> queue = new ArrayDeque<>();
    private int phase = LIST;
    private int running;
    private int total;
    private boolean archiveStarted;
    private boolean listCut;
    private boolean contactsKnown;

    ChatCleanupScan(int account, int guid, Runnable onChange) {
        this.account = account;
        this.guid = guid;
        this.onChange = onChange;
    }

    void start() {
        NotificationCenter center = NotificationCenter.getInstance(account);
        center.addObserver(this, NotificationCenter.dialogsNeedReload);
        center.addObserver(this, NotificationCenter.contactsDidLoad);
        loadList();
    }

    /** Ends the scan without telling anyone. */
    void stop() {
        phase = DONE;
        removeObservers();
    }

    /** Goes on with what is there so far: a list cut short, or chats left unchecked. */
    void skip() {
        if (phase == LIST) {
            MessagesController controller = MessagesController.getInstance(account);
            for (int folder : FOLDERS) listCut |= !controller.isDialogsEndReached(folder) || !controller.isServerDialogsEndReached(folder);
            check();
        } else if (phase == CHECK) {
            finish();
        }
    }

    boolean isDone() {
        return phase == DONE;
    }

    boolean isListCut() {
        return listCut;
    }

    /** False when the user didn't wait for the contacts, so that one of them could pass for a stranger. */
    boolean areContactsKnown() {
        return contactsKnown;
    }

    /** How many chats had to be asked for; 0 while that isn't known yet. */
    int total() {
        return total;
    }

    int checked() {
        return total - queue.size() - running;
    }

    int wrote(long dialogId) {
        Integer answer = answers.get(dialogId);
        return answer == null ? ChatCleanupRules.UNKNOWN : answer;
    }

    void markWrote(long dialogId) {
        answers.put(dialogId, ChatCleanupRules.WROTE);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        loadList();
    }

    private void loadList() {
        if (phase != LIST) return;
        if (!contactsReady()) return;
        MessagesController controller = MessagesController.getInstance(account);
        for (int folder : FOLDERS) {
            // loadDialogs itself posts dialogsNeedReload, so this also ends the recursion. After a failed page the flag
            // stays set for good, which only skip() gets past.
            if (controller.isLoadingDialogs(folder)) return;
            boolean fromCache = !controller.isDialogsEndReached(folder);
            if (folder == 1 && !archiveStarted) {
                // a page of the main list with a few archived chats marks the Archive as read to its end, which it may not be
                archiveStarted = true;
                fromCache = true;
            }
            if (fromCache || !controller.isServerDialogsEndReached(folder)) {
                controller.loadDialogs(folder, -1, 100, fromCache);
                return;
            }
        }
        check();
    }

    private boolean contactsReady() {
        ContactsController contacts = ContactsController.getInstance(account);
        // the first flag can stay unset while the app asks about importing the phone book, the second also follows an empty cache
        return contacts.contactsLoaded || contacts.doneLoadingContacts && !contacts.contacts.isEmpty();
    }

    private void check() {
        phase = CHECK;
        contactsKnown = contactsReady();
        removeObservers();
        ArrayList<Long> unknown = new ArrayList<>();
        for (Map.Entry<Long, TLRPC.User> chat : ChatCleanupChats.eligible(account).entrySet()) {
            long id = chat.getKey();
            // the answer changes nothing for a contact or an ordinary bot
            int group = ChatCleanupChats.group(account, chat.getValue(), ChatCleanupRules.NEVER_WROTE);
            if (group == ChatCleanupRules.NONE || group == ChatCleanupRules.BOT) continue;
            if (ChatCleanupChats.wroteInMemory(account, id)) markWrote(id);
            else unknown.add(id);
        }
        if (unknown.isEmpty()) {
            finish();
            return;
        }
        onChange.run();
        MessagesStorage storage = MessagesStorage.getInstance(account);
        storage.getStorageQueue().postRunnable(() -> {
            Set<Long> wrote = ChatCleanupChats.wroteInDatabase(storage, unknown);
            AndroidUtilities.runOnUIThread(() -> {
                if (phase != CHECK) return;
                if (wrote == null) { // the history alone doesn't show a scheduled message
                    finish();
                    return;
                }
                for (long id : unknown) {
                    if (wrote.contains(id)) markWrote(id);
                    else queue.add(id);
                }
                total = queue.size();
                onChange.run();
                for (int i = 0; i < PARALLEL; i++) next();
            });
        });
    }

    private void next() {
        if (phase != CHECK) return;
        Long id = queue.poll();
        if (id != null) {
            running++;
            askHistory(id, 0, MAX_PAGES - 1, false);
        } else if (running == 0) {
            finish();
        }
    }

    private void askHistory(long dialogId, int offsetId, int pagesLeft, boolean gapsSoFar) {
        MessagesController controller = MessagesController.getInstance(account);
        TLRPC.TL_messages_getHistory req = new TLRPC.TL_messages_getHistory();
        req.peer = controller.getInputPeer(dialogId);
        req.offset_id = offsetId;
        req.limit = PAGE;
        ConnectionsManager connections = ConnectionsManager.getInstance(account);
        int token = connections.sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (phase != CHECK) return;
            int answer = ChatCleanupRules.UNKNOWN;
            int lastId = 0;
            boolean gaps = gapsSoFar;
            if (response instanceof TLRPC.messages_Messages) {
                TLRPC.messages_Messages page = (TLRPC.messages_Messages) response;
                TLRPC.Dialog dialog = controller.dialogs_dict.get(dialogId);
                boolean own = false;
                gaps |= dialog == null || dialog.ttl_period != 0;
                // nothing at all: the chat was cleared, and the mark of that is kept only on the phone that did it
                gaps |= offsetId == 0 && page.messages.isEmpty();
                for (TLRPC.Message message : page.messages) {
                    own |= ChatCleanupChats.isOwn(message);
                    gaps |= ChatCleanupChats.leavesGaps(message);
                    lastId = message.id;
                }
                // a part of the history comes as a slice, however few messages it holds
                boolean last = page.messages.isEmpty() || page instanceof TLRPC.TL_messages_messages;
                answer = ChatCleanupRules.afterPage(own, gaps, last, pagesLeft);
                // remembered by the app from then on, so the next scan doesn't ask for this chat
                if (own) controller.checkDialogRepliedMessages(dialogId, page.messages);
            }
            if (answer == ChatCleanupRules.ASK_MORE) {
                askHistory(dialogId, lastId, pagesLeft - 1, gaps);
                return;
            }
            answers.put(dialogId, answer);
            running--;
            onChange.run();
            next();
        }));
        connections.bindRequestToGuid(token, guid);
    }

    private void finish() {
        stop();
        onChange.run();
    }

    private void removeObservers() {
        NotificationCenter center = NotificationCenter.getInstance(account);
        center.removeObserver(this, NotificationCenter.dialogsNeedReload);
        center.removeObserver(this, NotificationCenter.contactsDidLoad);
    }
}
