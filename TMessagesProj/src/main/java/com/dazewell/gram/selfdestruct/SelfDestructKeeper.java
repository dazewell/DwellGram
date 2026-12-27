package com.dazewell.gram.selfdestruct;

import com.radolyn.ayugram.messages.AyuMessagesController;
import com.radolyn.ayugram.messages.AyuSavePreferences;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.List;

import tw.nekomimi.nekogram.helpers.MessageHelper;

/**
 * Has Save Deleted Messages keep a message that is about to self-destruct, as it does one that someone else deleted. Before
 * the delete goes out, which takes the message and its files off this phone.
 */
final class SelfDestructKeeper {

    private final int account;
    private final SelfDestructEntry entry;
    private final Utilities.Callback<List<Integer>> done;
    private final long userId;
    private final int generation;
    private final ArrayList<Integer> ids;

    private SelfDestructKeeper(int account, SelfDestructEntry entry, Utilities.Callback<List<Integer>> done) {
        this.account = account;
        this.entry = entry;
        this.done = done;
        this.userId = UserConfig.getInstance(account).getClientUserId();
        this.generation = SelfDestructStore.generation(account);
        this.ids = new ArrayList<>(entry.ids);
    }

    /**
     * Main thread, and so is {@code done}. It gets the ids that have a copy now: not all of them if the chat or the type is
     * left out of Save Deleted Messages, and null when that couldn't be settled. Not called once the entry is gone.
     */
    static void keep(int account, SelfDestructEntry entry, Utilities.Callback<List<Integer>> done) {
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
                    finish(null);
                    return;
                }
                if (absent.isEmpty()) {
                    save(messages);
                } else {
                    AndroidUtilities.runOnUIThread(() -> fetch(messages, absent));
                }
            });
        });
    }

    /** The phone doesn't hold every message: a long time offline or a cleared database takes them out. */
    private void fetch(ArrayList<TLRPC.Message> messages, ArrayList<Integer> absent) {
        SelfDestructController.getMessages(account, entry.dialogId, entry.channel, absent, answer -> {
            if (answer == null) {
                finish(null);
                return;
            }
            for (int i = 0; i < answer.size(); i++) {
                TLRPC.Message m = answer.get(i);
                if (!(m instanceof TLRPC.TL_messageEmpty) && absent.contains(m.id) && MessageObject.getDialogId(m) == entry.dialogId) messages.add(m);
            }
            Utilities.globalQueue.postRunnable(() -> save(messages));
        });
    }

    private void save(ArrayList<TLRPC.Message> messages) {
        // after a logout it would be saved for no account
        if (SelfDestructStore.generation(account) != generation) return;
        List<Integer> kept = null;
        try {
            for (int i = 0; i < messages.size(); i++) {
                AyuSavePreferences prefs = new AyuSavePreferences(messages.get(i), account);
                prefs.setDialogId(entry.dialogId);
                AyuMessagesController.getInstance().onMessageDeleted(prefs, false);
            }
            // what is there, not what was asked for
            kept = saved();
        } catch (Exception e) {
            FileLog.e(e);
        }
        finish(kept);
    }

    private List<Integer> saved() {
        return AyuMessagesController.getInstance().getExistingMessageIds(userId, entry.dialogId, ids);
    }

    private void finish(List<Integer> kept) {
        AndroidUtilities.runOnUIThread(() -> {
            // a save that took long may have been started twice, and the other one has sent the delete
            if (entry.deleteSent) return;
            if (SelfDestructStore.generation(account) == generation && SelfDestructStore.holds(account, entry)) {
                done.run(kept);
            } else if (kept != null) {
                drop(kept);
            }
        });
    }

    /** Disarmed meanwhile: the message stays, so its copy has to go. Unless it was armed again and that one needs it. */
    private void drop(List<Integer> kept) {
        final ArrayList<Integer> unused = new ArrayList<>();
        for (Integer id : kept) {
            SelfDestructEntry other = SelfDestructStore.find(account, entry.dialogId, id);
            if (other == null || !other.fired) unused.add(id);
        }
        Utilities.globalQueue.postRunnable(() -> {
            // one by one: deleting them together also wipes the edit history
            for (Integer id : unused) AyuMessagesController.getInstance().delete(userId, entry.dialogId, id);
        });
    }
}
