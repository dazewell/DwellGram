package com.dazewell.gram.eventschedule;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.dazewell.gram.chatprivacy.NotificationCoverController;
import com.dazewell.gram.hidename.HideNameNotifications;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.LaunchActivity;

import xyz.nextalone.nagram.NaConfig;

/**
 * Posts a local heads-up to the sender when a trigger sends a scheduled message early, so the
 * auto-send isn't invisible when they're not looking at the chat. Uses the app's existing
 * "Other" notification channel and opens the chat on tap, the same way message notifications do.
 */
public final class EventScheduleNotifier {

    // Separate bases keep "sent early" and "stalled run" notifications from replacing each other.
    private static final int SENT_ID_BASE = 0x6E780000;
    private static final int STALLED_ID_BASE = 0x6E7A0000;
    private static final int CANCELLED_ID_BASE = 0x6E7C0000;
    private static final int CANCEL_FAILED_ID_BASE = 0x6E7E0000;
    private static final int SELF_DESTRUCT_FAILED_ID_BASE = 0x6E760000;

    private EventScheduleNotifier() {}

    static void notifySent(int account, long dialogId) {
        notify(account, dialogId, SENT_ID_BASE, R.string.EventScheduleSentNotification);
    }

    static void notifyBatchStalled(int account, long dialogId) {
        notify(account, dialogId, STALLED_ID_BASE, R.string.EventScheduleBatchStalled);
    }

    static void notifyCancelled(int account, long dialogId) {
        notify(account, dialogId, CANCELLED_ID_BASE, R.string.FollowUpCancelledNotification);
    }

    static void notifyCancelFailed(int account, long dialogId) {
        notify(account, dialogId, CANCEL_FAILED_ID_BASE, R.string.FollowUpCancelFailedNotification);
    }

    public static void notifySelfDestructFailed(int account, long dialogId) {
        notify(account, dialogId, SELF_DESTRUCT_FAILED_ID_BASE, R.string.SelfDestructFailedNotification);
    }

    private static void notify(int account, long dialogId, int idBase, int bodyRes) {
        try {
            Context context = ApplicationLoader.applicationContext;
            if (context == null) return;
            // Disguised chats must not leak activity via the shade either, so skip the heads-up entirely.
            if (NotificationCoverController.isCovered(account, dialogId)) return;

            // the same rule as message notifications: NotificationsController.shouldHideNotificationContentForPasscode
            boolean hidden = (AndroidUtilities.needShowPasscode() || SharedConfig.isWaitingForPasscodeEnter)
                    && !NaConfig.INSTANCE.getShowNotificationPreviewWhenLocked().Bool();
            String name = !hidden ? resolveName(account, dialogId) : LocaleController.getString(
                    DialogObject.isChatDialog(dialogId) ? R.string.NotificationHiddenChatName : R.string.NotificationHiddenName);
            int id = idBase + (account << 24) + (int) (dialogId ^ (dialogId >>> 32));

            Intent intent = new Intent(context, LaunchActivity.class);
            intent.setAction("com.tmessages.openchat" + Math.random() + Integer.MAX_VALUE);
            intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            intent.putExtra("currentAccount", account);
            if (dialogId > 0) {
                intent.putExtra("userId", dialogId);
            } else {
                intent.putExtra("chatId", -dialogId);
            }
            PendingIntent contentIntent = PendingIntent.getActivity(context, id, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            NotificationsController.checkOtherNotificationsChannel();
            NotificationCompat.Builder builder = new NotificationCompat.Builder(context, NotificationsController.OTHER_NOTIFICATIONS_CHANNEL)
                    .setSmallIcon(R.drawable.notification)
                    .setContentTitle(name)
                    .setContentText(LocaleController.getString(bodyRes))
                    .setAutoCancel(true)
                    .setContentIntent(contentIntent);

            NotificationManagerCompat.from(context).notify(id, builder.build());
        } catch (Throwable ignore) {
        }
    }

    private static String resolveName(int account, long dialogId) {
        MessagesController controller = MessagesController.getInstance(account);
        if (dialogId > 0) {
            TLRPC.User user = controller.getUser(dialogId);
            if (user != null) return HideNameNotifications.name(account, dialogId, UserObject.getUserName(user));
        } else if (!DialogObject.isEncryptedDialog(dialogId)) {
            TLRPC.Chat chat = controller.getChat(-dialogId);
            if (chat != null) return HideNameNotifications.name(account, dialogId, chat.title);
        }
        return LocaleController.getString(R.string.NagramX);
    }
}
