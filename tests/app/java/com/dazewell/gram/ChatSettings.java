package com.dazewell.gram;

import static org.junit.Assert.assertEquals;

import com.dazewell.gram.chatlock.ChatLockController;
import com.dazewell.gram.chatprivacy.NotificationCoverController;
import com.dazewell.gram.chattimezone.ChatTimeZoneController;
import com.dazewell.gram.headerbg.HeaderBgSettings;
import com.dazewell.gram.helpers.WearBridgeHelper;
import com.dazewell.gram.hidelastmessage.HideLastMessageController;
import com.dazewell.gram.hidename.HideNameController;
import com.dazewell.gram.notifprofiles.NotificationProfiles;
import com.dazewell.gram.notifprofiles.NotificationSchedule;

import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;

/** One chat with every per-chat setting on, and what the stores say about an account. */
public final class ChatSettings {

    public static final long GROUP = -900;
    private static final int PERSONA = NotificationCoverController.personaIds()[1];

    private ChatSettings() {
    }

    public static void setAll(int account) {
        ChatLockController.setLocked(account, GROUP, true);
        HideLastMessageController.setHidden(account, GROUP, true, "nothing here");
        HideLastMessageController.setMode(account, GROUP, HideLastMessageController.MODE_UNREAD);
        HideNameController.setHidden(account, GROUP, true);
        HideNameController.setMode(account, GROUP, HideNameController.MODE_CUSTOM);
        HideNameController.setCustomName(account, GROUP, "Book club");
        NotificationCoverController.setPersona(account, GROUP, PERSONA);
        NotificationCoverController.setEnabled(account, GROUP, true);
        NotificationProfiles.setBase(account, GROUP, NotificationProfiles.PASSIVE);
        NotificationProfiles.setRules(account, GROUP, NotificationSchedule.parse("31,540,1080,0"));
        WearBridgeHelper.disableWatch(account, GROUP);
        ChatTimeZoneController.saveLocal(account, GROUP, TimeZone.getTimeZone("Europe/Berlin"));
        HeaderBgSettings.importLook(account, GROUP, "1,2,3");
    }

    /** Read through each store, by setting. A setting that is off is left out. */
    public static Map<String, String> read(int account) {
        Map<String, String> found = new TreeMap<>();
        if (ChatLockController.isFlagged(account, GROUP)) found.put("lock", "on");
        if (HideLastMessageController.isHidden(account, GROUP)) {
            found.put("last message", HideLastMessageController.getPlaceholder(account, GROUP) + " " + HideLastMessageController.getMode(account, GROUP));
        }
        if (HideNameController.dialogs(account).contains(GROUP)) {
            found.put("name", HideNameController.getMode(account, GROUP) + " " + HideNameController.getCustomName(account, GROUP));
        }
        if (NotificationCoverController.isCovered(account, GROUP)) found.put("disguise", "" + NotificationCoverController.resolvePersonaId(account, GROUP));
        if (NotificationProfiles.dialogs(account).contains(GROUP)) {
            found.put("profile", NotificationProfiles.get(account, GROUP) + " " + NotificationSchedule.serialize(NotificationProfiles.rules(account, GROUP)));
        }
        if (!WearBridgeHelper.isWatchEnabled(account, GROUP)) found.put("watch", "off");
        String zone = ChatTimeZoneController.exportGroups(account).get(GROUP);
        if (zone != null) found.put("time zone", ChatTimeZoneController.parsePayload(zone).getID());
        String look = HeaderBgSettings.exportAll(account).get(GROUP);
        if (look != null) found.put("header", look);
        return found;
    }

    public static void assertAll(int account) {
        assertEquals(Map.of(
                "lock", "on",
                "last message", "nothing here " + HideLastMessageController.MODE_UNREAD,
                "name", HideNameController.MODE_CUSTOM + " Book club",
                "disguise", "" + PERSONA,
                "profile", NotificationProfiles.PASSIVE + " 31,540,1080,0",
                "watch", "off",
                "time zone", "Europe/Berlin",
                "header", "1,2,3"), read(account));
    }

    public static void assertNone(int account) {
        assertEquals(Map.of(), read(account));
    }

    public static void assertOff(int account, Set<String> settings) {
        Map<String, String> found = read(account);
        found.keySet().retainAll(settings);
        assertEquals(Map.of(), found);
    }
}
