package com.dazewell.gram.specialchats;

import android.text.TextUtils;

import com.dazewell.gram.chatlock.ChatLockController;
import com.dazewell.gram.chatprivacy.NotificationCoverController;
import com.dazewell.gram.chattimezone.ChatTimeZoneController;
import com.dazewell.gram.hidelastmessage.HideLastMessageController;
import com.dazewell.gram.hidename.HideNameController;
import com.dazewell.gram.notifprofiles.NotificationProfiles;

import org.telegram.messenger.DialogObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeSet;

/** Which chats carry a per-chat setting of this app, and what to call each setting (#special-chats). Stores nothing itself. */
public final class SpecialChats {

    private SpecialChats() {}

    /** Every dialog any of the stores names. Some may turn out to have nothing in force, see {@link #describe}. */
    public static Set<Long> dialogs(int account) {
        Set<Long> ids = new TreeSet<>();
        ids.addAll(ChatLockController.dialogs(account));
        ids.addAll(HideNameController.dialogs(account));
        ids.addAll(HideLastMessageController.dialogs(account));
        ids.addAll(NotificationCoverController.dialogs(account));
        ids.addAll(NotificationProfiles.dialogs(account));
        ids.addAll(ChatTimeZoneController.dialogs(account));
        ids.remove(0L);
        return ids;
    }

    /** "Password · Name hidden · GMT+3"; empty when nothing is in force, such as after a timed profile ran out. */
    static String describe(int account, long dialogId) {
        ArrayList<String> parts = new ArrayList<>();
        if (ChatLockController.isFlagged(account, dialogId)) {
            // the flag outlives the app passcode but does nothing without one
            parts.add(LocaleController.getString(ChatLockController.isLocked(account, dialogId) ? R.string.SpecialChatsPassword : R.string.SpecialChatsPasswordOff));
        }
        if (HideNameController.isHidden(account, dialogId)) parts.add(LocaleController.getString(R.string.SpecialChatsName));
        if (HideLastMessageController.isHidden(account, dialogId)) parts.add(LocaleController.getString(R.string.SpecialChatsLastMessage));
        if (NotificationCoverController.isCovered(account, dialogId)) parts.add(LocaleController.getString(R.string.SpecialChatsDisguised));
        String profile = NotificationProfiles.describeOwn(account, dialogId);
        if (profile != null) parts.add(profile);
        TimeZone zone = ChatTimeZoneController.getForDialog(account, dialogId);
        if (zone != null) parts.add(offset(zone));
        // told apart from the ordinary chat with the same person, but only next to a setting: on its own it isn't one
        if (!parts.isEmpty() && DialogObject.isEncryptedDialog(dialogId)) parts.add(0, LocaleController.getString(R.string.AccDescrSecretChat));
        return TextUtils.join(" · ", parts);
    }

    private static String offset(TimeZone zone) {
        int minutes = zone.getOffset(System.currentTimeMillis()) / 60000;
        int abs = Math.abs(minutes);
        String hours = "GMT" + (minutes < 0 ? "-" : "+") + abs / 60;
        return abs % 60 == 0 ? hours : hours + String.format(Locale.US, ":%02d", abs % 60);
    }
}
