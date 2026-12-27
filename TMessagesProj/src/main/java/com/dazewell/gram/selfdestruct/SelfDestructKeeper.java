package com.dazewell.gram.selfdestruct;

import android.text.TextUtils;

import com.radolyn.ayugram.AyuConstants;
import com.radolyn.ayugram.database.entities.DeletedMessageFull;
import com.radolyn.ayugram.messages.AyuMessagesController;
import com.radolyn.ayugram.messages.AyuSavePreferences;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import tw.nekomimi.nekogram.helpers.MessageHelper;

/**
 * Saves a message that is about to self-destruct the way Save Deleted Messages does one that someone else deleted, but
 * whatever that setting covers. Before the delete goes out, which takes the message and its files off this phone.
 */
final class SelfDestructKeeper {

    private final int account;
    private final SelfDestructEntry entry;
    private final Utilities.Callback2<List<Integer>, Boolean> done;
    private final long userId;
    private final int generation;
    private final ArrayList<Integer> ids;

    private SelfDestructKeeper(int account, SelfDestructEntry entry, Utilities.Callback2<List<Integer>, Boolean> done) {
        this.account = account;
        this.entry = entry;
        this.done = done;
        this.userId = UserConfig.getInstance(account).getClientUserId();
        this.generation = SelfDestructStore.generation(account);
        this.ids = new ArrayList<>(entry.ids);
    }

    /**
     * Main thread, and so is {@code done}. It gets the ids that have a copy now, and false when one has none, so that
     * another try may help. Not called once the entry is gone.
     */
    static void keep(int account, SelfDestructEntry entry, Utilities.Callback2<List<Integer>, Boolean> done) {
        new SelfDestructKeeper(account, entry, done).load();
    }

    private void load() {
        final MessageHelper helper = MessageHelper.getInstance(account);
        MessagesStorage.getInstance(account).getStorageQueue().postRunnable(() -> {
            ArrayList<TLRPC.Message> stored = helper.getMessagesStorageMessages(entry.dialogId, ids);
            final ArrayList<TLRPC.Message> messages = stored != null ? stored : new ArrayList<>();
            Utilities.globalQueue.postRunnable(() -> {
                final ArrayList<Integer> absent = new ArrayList<>(ids);
                for (int i = 0; i < messages.size(); i++) absent.remove((Integer) messages.get(i).id);
                try {
                    // an earlier try has saved it, and its delete took it out of the storage
                    if (!absent.isEmpty()) absent.removeAll(saved());
                } catch (Exception e) {
                    FileLog.e(e);
                }
                if (absent.isEmpty()) {
                    save(messages, true);
                } else {
                    AndroidUtilities.runOnUIThread(() -> fetch(messages, absent));
                }
            });
        });
    }

    /** The phone doesn't hold every message: a long time offline or a cleared database takes them out. */
    private void fetch(ArrayList<TLRPC.Message> messages, ArrayList<Integer> absent) {
        SelfDestructController.getMessages(account, entry.dialogId, entry.channel, absent, answer -> {
            for (int i = 0; answer != null && i < answer.size(); i++) {
                TLRPC.Message m = answer.get(i);
                if (!(m instanceof TLRPC.TL_messageEmpty) && absent.contains(m.id) && MessageObject.getDialogId(m) == entry.dialogId) messages.add(m);
            }
            Utilities.globalQueue.postRunnable(() -> save(messages, answer != null));
        });
    }

    private void save(ArrayList<TLRPC.Message> messages, boolean complete) {
        // after a logout it would be saved for no account
        if (SelfDestructStore.generation(account) != generation) return;
        List<Integer> kept = Collections.emptyList();
        boolean settled = complete;
        try {
            // or one in a forum's General topic is saved for no topic, and doesn't show in it
            final boolean forum = MessagesController.getInstance(account).isForum(entry.dialogId);
            final int now = (int) (System.currentTimeMillis() / 1000);
            for (int i = 0; i < messages.size(); i++) {
                TLRPC.Message m = messages.get(i);
                AyuSavePreferences prefs = new AyuSavePreferences(m, account, entry.dialogId, MessageObject.getTopicId(account, m, forum), m.id, now);
                // it reads the account's user itself, who may have logged out by now. What was saved so far gets dropped below
                if (prefs.getUserId() != userId) break;
                // of an earlier try, or it would count as saved
                if (lacksFile(m)) AyuMessagesController.getInstance().delete(userId, entry.dialogId, m.id);
                prefs.setAlways();
                AyuMessagesController.getInstance().onMessageDeleted(prefs, false);
            }
            // what is there, not what was asked for
            kept = saved();
            SelfDestructKept.add(userId, entry.dialogId, kept);
            for (int i = 0; i < messages.size(); i++) {
                // a full disk fails without a word
                if (!kept.contains(messages.get(i).id) || lacksFile(messages.get(i))) settled = false;
            }
        } catch (Exception e) {
            FileLog.e(e);
            settled = false;
        }
        finish(kept, settled);
    }

    /** Its copy has no file while the phone does. Without one on the phone there is nothing more to save. */
    private boolean lacksFile(TLRPC.Message message) {
        DeletedMessageFull copy = AyuMessagesController.getInstance().getMessage(userId, entry.dialogId, message.id);
        return copy != null && TextUtils.isEmpty(copy.message.mediaPath)
                && (copy.message.documentType == AyuConstants.DOCUMENT_TYPE_PHOTO || copy.message.documentType == AyuConstants.DOCUMENT_TYPE_FILE)
                && FileLoader.getInstance(account).getPathToMessage(message).isFile();
    }

    private List<Integer> saved() {
        return AyuMessagesController.getInstance().getExistingMessageIds(userId, entry.dialogId, ids);
    }

    private void finish(List<Integer> kept, boolean settled) {
        AndroidUtilities.runOnUIThread(() -> {
            // a save that took long may have been started twice, and the other one has sent the delete
            if (entry.deleteSent) return;
            if (SelfDestructStore.generation(account) == generation && SelfDestructStore.holds(account, entry)) {
                done.run(kept, settled);
            } else {
                drop(account, userId, entry.dialogId, kept);
            }
        });
    }

    /** Main thread, once the entry is out of the store. An earlier try may have saved copies of what stays after all. */
    static void drop(int account, SelfDestructEntry entry) {
        // with the delete sent the message may be gone, and the copy the only one left
        if (entry.fired && !entry.deleteSent) drop(account, UserConfig.getInstance(account).getClientUserId(), entry.dialogId, new ArrayList<>(entry.ids));
    }

    /** The message stays, so its copy has to go. Unless it was armed again and that one needs it. */
    private static void drop(int account, long userId, long dialogId, List<Integer> ids) {
        final ArrayList<Integer> unused = new ArrayList<>();
        for (Integer id : ids) {
            SelfDestructEntry other = SelfDestructStore.find(account, dialogId, id);
            if (other == null || !other.fired || other.replace) unused.add(id);
        }
        SelfDestructKept.remove(userId, dialogId, unused);
        Utilities.globalQueue.postRunnable(() -> {
            // one by one: deleting them together also wipes the edit history
            for (Integer id : unused) AyuMessagesController.getInstance().delete(userId, dialogId, id);
        });
    }
}
