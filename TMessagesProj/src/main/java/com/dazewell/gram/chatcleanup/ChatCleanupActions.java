package com.dazewell.gram.chatcleanup;

import android.content.SharedPreferences;
import android.os.SystemClock;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** What the clean-up page does to the chosen chats (#chat-cleanup). Tied to the account, not to the page, which may be gone. */
final class ChatCleanupActions {

    /** One request moves a whole batch, and one chat the server refuses would fail all of it. */
    private static final int ARCHIVE_BATCH = 20;
    /** Reports are dropped without a retry once the server asks to slow down. */
    private static final long BLOCK_INTERVAL_MS = 300;

    /** When the next block of each account may go out, so that one batch started during another keeps the distance. */
    private static final long[] nextBlockAt = new long[UserConfig.MAX_ACCOUNT_COUNT];

    private ChatCleanupActions() {}

    /** Muted too, or a chat would come back to the main list with its next message. */
    static void archiveAndMute(int account, ChatCleanupChats.Choice choice) {
        MessagesController controller = MessagesController.getInstance(account);
        List<Long> dialogIds = choice.stillHolding();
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

    /** {@code onSkipped} gets each chat that no longer holds when its turn comes. */
    static void block(int account, ChatCleanupChats.Choice choice, boolean report, boolean delete, Consumer<Long> onSkipped) {
        long now = SystemClock.elapsedRealtime();
        long start = Math.max(now, nextBlockAt[account]);
        nextBlockAt[account] = start + choice.ids().size() * BLOCK_INTERVAL_MS;
        long owner = UserConfig.getInstance(account).getClientUserId();
        for (int i = 0; i < choice.ids().size(); i++) {
            long id = choice.ids().get(i);
            AndroidUtilities.runOnUIThread(() -> {
                // logged out meanwhile, or someone else in the same slot
                if (UserConfig.getInstance(account).getClientUserId() != owner) return;
                // the last of a few hundred chats waits a minute or more, and its deletion can't be taken back
                if (!choice.stillHolds(id)) {
                    onSkipped.accept(id);
                    return;
                }
                MessagesController controller = MessagesController.getInstance(account);
                if (report) controller.reportSpam(id, controller.getUser(id), null, null, false);
                if (delete) deleteOne(account, id);
                controller.blockPeer(id);
            }, start - now + i * BLOCK_INTERVAL_MS);
        }
    }
}
