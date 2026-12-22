package com.dazewell.gram.settingsbackup;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dazewell.gram.AppTest;
import com.dazewell.gram.ChatSettings;
import com.dazewell.gram.chatlock.ChatLockController;
import com.dazewell.gram.eventschedule.EventSchedulePresetStore;
import com.dazewell.gram.hidelastmessage.HideLastMessageController;
import com.dazewell.gram.notifprofiles.NotificationProfiles;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.json.JSONObject;
import org.junit.Test;

import java.util.List;
import java.util.Set;

public class ChatSettingsBackupTest extends AppTest {

    private static final long ME = 100, OTHER = 200, STRANGER = 300;

    private static JsonObject export() throws Exception {
        JSONObject file = new JSONObject();
        ChatSettingsBackup.addTo(file);
        return JsonParser.parseString(file.toString()).getAsJsonObject();
    }

    @Test
    public void everySettingComesBackToItsUserInAnotherSlot() throws Exception {
        signIn(0, OTHER);
        signIn(1, ME);
        ChatSettings.setAll(1);
        EventSchedulePresetStore.add(1, EventSchedulePresetStore.currentGeneration(1), "Taxi", 0, List.of("here"), true, 5);
        JsonObject file = export();
        wipe();
        ChatSettings.assertNone(1);
        signIn(0, ME);
        signIn(1, OTHER);
        ChatSettingsBackup.restore(file);
        restart();
        ChatSettings.assertAll(0);
        ChatSettings.assertNone(1);
        EventSchedulePresetStore.Preset preset = EventSchedulePresetStore.getAll(0).get(0);
        assertEquals("Taxi", preset.name);
        assertEquals(List.of("here"), preset.patterns);
        assertTrue(preset.regex);
        assertEquals(5, preset.delaySeconds);
        assertTrue(EventSchedulePresetStore.getAll(1).isEmpty());
    }

    @Test
    public void restoringKeepsChatsTheFileDoesNotMention() throws Exception {
        signIn(1, ME);
        ChatLockController.setLocked(1, 41, true);
        JsonObject file = export();
        ChatLockController.setLocked(1, 41, false);
        ChatLockController.setLocked(1, 42, true);
        ChatSettingsBackup.restore(file);
        assertTrue(ChatLockController.isFlagged(1, 41));
        assertTrue(ChatLockController.isFlagged(1, 42));
    }

    @Test
    public void anAccountThatIsNotSignedInGivesItsSettingsToNoOne() throws Exception {
        signIn(1, ME);
        ChatSettings.setAll(1);
        JsonObject file = export();
        wipe();
        signIn(1, STRANGER);
        assertFalse(ChatSettingsBackup.restore(file).isEmpty());
        ChatSettings.assertNone(1);
    }

    @Test
    public void damagedValuesAreSkippedAndTheRestIsRestored() {
        signIn(1, ME);
        ChatSettingsBackup.restore(JsonParser.parseString("{\"dwellgram\":{\"accounts\":{\"100\":{"
                + "\"hiddenLastMessage\":{\"41\":5,\"x\":{}},\"notificationProfile\":{\"41\":{}},\"groupTimeZone\":[],"
                + "\"locked\":{\"41\":true,\"y\":true}},\"200\":7}}}").getAsJsonObject());
        assertEquals(Set.of(41L), ChatLockController.dialogs(1));
        assertFalse(HideLastMessageController.isHidden(1, 41));
        assertTrue(NotificationProfiles.dialogs(1).isEmpty());
    }
}
