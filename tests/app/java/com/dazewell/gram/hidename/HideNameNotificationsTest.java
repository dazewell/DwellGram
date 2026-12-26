package com.dazewell.gram.hidename;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.service.notification.StatusBarNotification;

import androidx.collection.LongSparseArray;
import androidx.core.app.NotificationCompat;

import com.dazewell.gram.AppTest;

import org.junit.Before;
import org.junit.Test;
import org.robolectric.RuntimeEnvironment;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DispatchQueue2;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationsController;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.ForegroundDetector;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/** What the notification shade gets for a chat with a hidden name. */
public class HideNameNotificationsTest extends AppTest {

    private static final long ANN = 700;
    private static final long CLUB = 900;

    @Before
    public void people() throws Exception {
        // the passcode check behind every notification asks it
        new ForegroundDetector(RuntimeEnvironment.getApplication());
        signIn(0, 100);
        TLRPC.TL_user ann = new TLRPC.TL_user();
        ann.id = ANN;
        ann.first_name = "Ann";
        ann.last_name = "Smith";
        TLRPC.TL_chat club = new TLRPC.TL_chat();
        club.id = CLUB;
        club.title = "Secret club";
        MessagesController.getInstance(0).putUser(ann, false);
        MessagesController.getInstance(0).putChat(club, false);
        pushed().clear();
        dialogs().clear();
        manager().cancelAll();
    }

    private static NotificationManager manager() {
        return (NotificationManager) ApplicationLoader.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    private static Object field(String name) throws Exception {
        Field field = NotificationsController.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(NotificationsController.getInstance(0));
    }

    @SuppressWarnings("unchecked")
    private static List<MessageObject> pushed() throws Exception {
        return (List<MessageObject>) field("pushMessages");
    }

    @SuppressWarnings("unchecked")
    private static LongSparseArray<Integer> dialogs() throws Exception {
        return (LongSparseArray<Integer>) field("pushDialogs");
    }

    /** Posts notifications for these messages and returns all the words and people in them. */
    private static String shade(MessageObject... messages) throws Exception {
        // changing the setting redraws the shade on that queue; let it finish first
        settle(((DispatchQueue2) field("notificationsQueue"))::postRunnable);
        for (MessageObject message : messages) {
            pushed().add(message);
            dialogs().put(message.getDialogId(), 1);
        }
        Method show = NotificationsController.class.getDeclaredMethod("showOrUpdateNotification", boolean.class);
        show.setAccessible(true);
        show.invoke(NotificationsController.getInstance(0), true);
        StringBuilder words = new StringBuilder();
        for (StatusBarNotification posted : manager().getActiveNotifications()) {
            Notification notification = posted.getNotification();
            words.append(notification.extras.getCharSequence(Notification.EXTRA_TITLE)).append('|');
            words.append(notification.extras.getCharSequence(Notification.EXTRA_TEXT)).append('|');
            words.append(notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)).append('|');
            CharSequence[] lines = notification.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null) for (CharSequence line : lines) words.append(line).append('|');
            NotificationCompat.MessagingStyle style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification);
            if (style != null) {
                words.append(style.getConversationTitle()).append('|');
                for (NotificationCompat.MessagingStyle.Message line : style.getMessages()) {
                    words.append(line.getPerson().getName()).append(line.getPerson().getIcon() != null ? "+photo" : "").append(": ").append(line.getText()).append('|');
                }
            }
            if (notification.actions != null) for (Notification.Action action : notification.actions) words.append(action.title).append('|');
            words.append('\n');
        }
        return words.toString();
    }

    private static MessageObject inClub(int id, String text) {
        MessageObject message = incoming(0, ANN, id, text);
        message.messageOwner.peer_id = new TLRPC.TL_peerChat();
        message.messageOwner.peer_id.chat_id = CLUB;
        message.messageOwner.dialog_id = -CLUB;
        return message;
    }

    @Test
    public void anOpenChatShowsItsName() throws Exception {
        String shade = shade(incoming(0, ANN, 1, "hi"));
        assertTrue(shade, shade.contains("Ann Smith: hi"));
    }

    @Test
    public void aHiddenChatShowsItsStandIn() throws Exception {
        for (int scope : new int[]{HideNameController.SCOPE_CHAT, HideNameController.SCOPE_LIST, HideNameController.SCOPE_BOTH}) {
            HideNameController.setHidden(0, ANN, true);
            HideNameController.setScope(0, ANN, scope);
            String shade = shade(incoming(0, ANN, 1, "hi"));
            assertTrue(shade, shade.contains("A. S.+photo: hi"));
            assertFalse(shade, shade.contains("Ann") || shade.contains("Smith"));
        }
    }

    @Test
    public void aMemberKeepsTheirNameInAHiddenGroupAndTheGroupDoesNot() throws Exception {
        HideNameController.setHidden(0, -CLUB, true);
        HideNameController.setHidden(0, ANN, true);
        String shade = shade(inClub(2, "hello"), incoming(0, ANN, 1, "hi"));
        assertTrue(shade, shade.contains("S. C."));
        assertFalse(shade, shade.contains("Secret club"));
        assertTrue(shade, shade.contains("Ann Smith: hello"));
        assertTrue(shade, shade.contains("A. S.+photo: hi"));
        assertFalse(shade, shade.contains("Ann Smith: hi"));
    }

    @Test
    public void aPushBroughtByTheSystemIsCoveredToo() throws Exception {
        HideNameController.setHidden(0, ANN, true);
        TLRPC.Message owner = incoming(0, ANN, 1, "Ann is here").messageOwner;
        owner.dialog_id = ANN;
        MessageObject push = new MessageObject(0, owner, "Ann Smith: Ann is here", "Ann Smith", null, false, false, false, false);
        String[] sender = new String[1];
        assertEquals("Ann is here", NotificationsController.getInstance(0).getShortStringForMessage(push, sender, new boolean[1]));
        assertEquals("A. S.", sender[0]);
        String shade = shade(push);
        assertFalse(shade, shade.contains("Smith"));
    }

    private static MessageObject pin(boolean inChannel, String text, String firstName) {
        TLRPC.Message owner = incoming(0, ANN, 1, text).messageOwner;
        owner.dialog_id = -CLUB;
        owner.peer_id = new TLRPC.TL_peerChannel();
        owner.peer_id.channel_id = CLUB;
        if (inChannel) owner.from_id = owner.peer_id;
        owner.action = new TLRPC.TL_messageActionPinMessage();
        return new MessageObject(0, owner, text, firstName, null, false, false, !inChannel, false);
    }

    @Test
    public void aPinnedMessagePushHidesTheTitle() throws Exception {
        HideNameController.setHidden(0, -CLUB, true);
        NotificationsController controller = NotificationsController.getInstance(0);
        assertEquals("S. C. pinned a message", controller.getShortStringForMessage(
                pin(true, "Secret club pinned a message", "Secret club"), new String[1], new boolean[1]));
        assertEquals("Ann pinned a message in the group S. C.", controller.getShortStringForMessage(
                pin(false, "Ann pinned a message in the group Secret club", "Ann"), new String[1], new boolean[1]));
    }

    @Test
    public void aReactionKeepsWhatItQuotes() throws Exception {
        HideNameController.setHidden(0, ANN, true);
        TLRPC.Message owner = incoming(0, ANN, 1, "\u2764 to your \"Ann, dinner?\"").messageOwner;
        owner.dialog_id = ANN;
        MessageObject push = new MessageObject(0, owner, owner.message, "Ann Smith", null, false, false, false, false);
        push.isReactionPush = true;
        String[] sender = new String[1];
        assertEquals(owner.message, NotificationsController.getInstance(0).getShortStringForMessage(push, sender, new boolean[1]));
        assertEquals("A. S.", sender[0]);
        MessagesController.getNotificationsSettings(0).edit().putBoolean("content_preview_" + ANN, false).commit();
        String shade = shade(push);
        assertFalse(shade, shade.contains("Ann"));
    }

    /** With "First name" a contact saved in one word has the same shown and real name, so only the photo tells them apart. */
    @Test
    public void theStandInPhotoStaysOutOfASharedGroup() throws Exception {
        MessagesController.getInstance(0).getUser(ANN).last_name = null;
        HideNameController.setHidden(0, ANN, true);
        HideNameController.setMode(0, ANN, HideNameController.MODE_FIRST_NAME);
        for (int groupFirst = 0; groupFirst < 2; groupFirst++) {
            pushed().clear();
            MessageObject inGroup = inClub(2, "hello"), inPrivate = incoming(0, ANN, 1, "hi");
            String shade = groupFirst == 1 ? shade(inGroup, inPrivate) : shade(inPrivate, inGroup);
            assertTrue(shade, shade.contains("Ann: hello") && shade.contains("Ann+photo: hi"));
        }
    }

    @Test
    public void onlyAHiddenChatHasAStandInPhoto() {
        HideNameController.setHidden(0, ANN, true);
        for (int photo : new int[]{HideNameController.PHOTO_LETTERS, HideNameController.PHOTO_GRAY, HideNameController.PHOTO_ICON}) {
            HideNameController.setPhoto(0, ANN, photo);
            assertNotNull(HideNameNotifications.photo(0, ANN));
        }
        assertEquals(null, HideNameNotifications.photo(0, -CLUB));
        assertEquals(null, HideNameNotifications.photo(1, ANN));
    }
}
