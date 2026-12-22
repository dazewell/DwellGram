package com.dazewell.gram;

import static org.junit.Assert.assertEquals;

import com.dazewell.gram.eventschedule.EventScheduleEntry;
import com.dazewell.gram.eventschedule.EventScheduleLastSetup;
import com.dazewell.gram.eventschedule.EventSchedulePresetStore;
import com.dazewell.gram.eventschedule.EventScheduleStore;
import com.dazewell.gram.helpers.RememberedSendAction;
import com.dazewell.gram.statustrack.StatusTrackController;
import com.dazewell.gram.videonote.VideoNoteTarget;

import org.junit.Test;
import org.telegram.messenger.DispatchQueue2;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationsController;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Set;

public class AccountSettingsTest extends AppTest {

    private static final long FRIEND = 700;
    // the lock, hidden last message, time zone and header background stay behind today
    private static final Set<String> CLEARED = Set.of("name", "disguise", "profile", "watch");

    private static void setAccountState(int account) {
        EventScheduleEntry trigger = new EventScheduleEntry();
        trigger.dialogId = FRIEND;
        trigger.createdAt = 1;
        trigger.serverIds.add(11);
        trigger.setPatterns(List.of("hi"));
        trigger.fallbackDate = (int) (System.currentTimeMillis() / 1000) + 3600;
        EventScheduleStore.persist(account, trigger);
        EventSchedulePresetStore.add(account, EventSchedulePresetStore.currentGeneration(account), "Taxi", 0, List.of("here"), false, 0);
        EventScheduleLastSetup.put(account, EventScheduleLastSetup.currentGeneration(account), 0, List.of("here"), false, 5);
        RememberedSendAction.arm(account, RememberedSendAction.SILENT, FRIEND);
        VideoNoteTarget.set(account, FRIEND);
        StatusTrackController.getInstance(account).setTracking(FRIEND, true);
        ChatSettings.setAll(account);
    }

    private static void assertAccountState(int account, boolean kept) {
        assertEquals("triggers", kept, !EventScheduleStore.forAccount(account).isEmpty());
        assertEquals("trigger presets", kept, !EventSchedulePresetStore.getAll(account).isEmpty());
        assertEquals("last trigger setup", kept, EventScheduleLastSetup.get(account) != null);
        assertEquals("video memo recipient", kept ? FRIEND : 0, VideoNoteTarget.get(account));
        assertEquals("online tracking", kept, StatusTrackController.getInstance(account).isTracking(FRIEND));
    }

    private static DispatchQueue2 notificationsQueue() throws Exception {
        Field queue = NotificationsController.class.getDeclaredField("notificationsQueue");
        queue.setAccessible(true);
        return (DispatchQueue2) queue.get(null);
    }

    @Test
    public void everySettingStaysWithItsAccount() throws Exception {
        signIn(1, 100);
        signIn(2, 200);
        setAccountState(1);
        restart();
        assertAccountState(1, true);
        ChatSettings.assertAll(1);
        assertAccountState(2, false);
        ChatSettings.assertNone(2);
    }

    @Test
    public void loggingOutClearsThatAccountOnly() throws Exception {
        signIn(1, 100);
        signIn(2, 200);
        setAccountState(1);
        setAccountState(2);
        MessagesController.getInstance(1).performLogout(0);
        settle(notificationsQueue()::postRunnable);
        // in memory, for the next login into this slot
        assertAccountState(1, false);
        ChatSettings.assertOff(1, CLEARED);
        assertEquals(RememberedSendAction.NONE, RememberedSendAction.getArmedAction(1));
        assertEquals(RememberedSendAction.SILENT, RememberedSendAction.getArmedAction(2));
        // and on disk
        restart();
        assertAccountState(1, false);
        ChatSettings.assertOff(1, CLEARED);
        assertAccountState(2, true);
        ChatSettings.assertAll(2);
    }
}
