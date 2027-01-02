package com.dazewell.gram.chatcleanup;

import android.content.SharedPreferences;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.List;

/** What the clean-up page does to the chosen chats (#chat-cleanup). Tied to the account, not to the page, which may be gone. */
final class ChatCleanupActions {

    /** One request moves a whole batch, and one chat the server refuses would fail all of it. */
    private static final int ARCHIVE_BATCH = 20;
    /** Reports are dropped without a retry once the server asks to slow down. */
    private static final long BLOCK_INTERVAL_MS = 300;

    private ChatCleanupActions() {}

    /** Muted too, or a chat would come back to the main list with its next message. */
    static void archiveAndMute(int account, ChatCleanupChats.Choice choice) {
        MessagesController controller = MessagesController.getInstance(account);
        ArrayList<Long> dialogIds = new ArrayList<>();
        for (long id : choice.ids()) {
            if (choice.stillHolds(id)) dialogIds.add(id);
        }
        for (long id : dialogIds) {
            TLRPC.User user = controller.getUser(id);
            if (user != null && !user.deleted && !isMutedForGood(account, id)) {
                NotificationsController.getInstance(account).muteDialog(id, 0, true);
            }
        }
        for (int from = 0; from < dialogIds.size(); from += ARCHIVE_BATCH) {
            List<Long> batch = dialogIds.subList(from, Math.min(from + ARCHIVE_BATCH, dialogIds.size()));
            controller.addDialogToFolder(new ArrayList<>(batch), 1, -1, null, 0);
        }
    }

    private static boolean isMutedForGood(int account, long dialogId) {
        SharedPreferences settings = MessagesController.getNotificationsSettings(account);
        boolean forAWhile = settings.getInt("notify2_" + NotificationsController.getSharedPrefKey(dialogId, 0), -1) == 3;
        return !forAWhile && MessagesController.getInstance(account).isDialogMuted(dialogId, 0);
    }

    /** From this account only; the other side keeps its copy. */
    static void delete(int account, List<Long> dialogIds) {
        for (long id : dialogIds) deleteOne(account, id);
    }

    private static void deleteOne(int account, long dialogId) {
        MessagesController.getInstance(account).deleteDialog(dialogId, 0, false);
        if (AndroidUtilities.isTablet()) {
            NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.closeChats, dialogId);
        }
    }

    static void block(int account, ChatCleanupChats.Choice choice, boolean report, boolean delete) {
        long owner = UserConfig.getInstance(account).getClientUserId();
        for (int i = 0; i < choice.ids().size(); i++) {
            long id = choice.ids().get(i);
            AndroidUtilities.runOnUIThread(() -> {
                // logged out meanwhile, or someone else in the same slot
                if (UserConfig.getInstance(account).getClientUserId() != owner) return;
                // the last of a few hundred chats waits a minute or more, and its deletion can't be taken back
                if (!choice.stillHolds(id)) return;
                MessagesController controller = MessagesController.getInstance(account);
                if (report) controller.reportSpam(id, controller.getUser(id), null, null, false);
                if (delete) deleteOne(account, id);
                controller.blockPeer(id);
            }, i * BLOCK_INTERVAL_MS);
        }
    }
}
