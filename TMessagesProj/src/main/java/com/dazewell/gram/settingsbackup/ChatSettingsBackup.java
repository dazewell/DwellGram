package com.dazewell.gram.settingsbackup;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.util.TypedValue;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.dazewell.gram.chatlock.ChatLockController;
import com.dazewell.gram.chatprivacy.NotificationCoverController;
import com.dazewell.gram.chattimezone.ChatTimeZoneController;
import com.dazewell.gram.chattimezone.ChatTimeZoneTemplate;
import com.dazewell.gram.eventschedule.EventScheduleEntry;
import com.dazewell.gram.eventschedule.EventSchedulePresetStore;
import com.dazewell.gram.headerbg.HeaderBgSettings;
import com.dazewell.gram.helpers.WearBridgeHelper;
import com.dazewell.gram.hidelastmessage.HideLastMessageController;
import com.dazewell.gram.hidename.HideNameController;
import com.dazewell.gram.notifprofiles.NotificationProfiles;
import com.dazewell.gram.notifprofiles.NotificationSchedule;
import com.dazewell.gram.privacyprofiles.PrivacyProfile;
import com.dazewell.gram.privacyprofiles.PrivacyProfileColorRow;
import com.dazewell.gram.privacyprofiles.PrivacyProfilesController;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.CheckBoxCell;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import tw.nekomimi.nekogram.helpers.PasscodeHelper;

/**
 * This app's own per-chat and per-account settings in the settings export (#settings-backup), plus the device-wide
 * privacy profiles. A new store of such settings has to be added here, in both directions.
 *
 * <p>Everything sits in one section of the file. Accounts are named by Telegram user id, because the slot an account
 * has here can belong to another one on the next phone. Restoring goes through each store's own setters, so what they
 * hold in memory agrees with the file before the restart, and it only adds or overwrites: a chat the file doesn't
 * mention keeps its settings.
 *
 * <p>Left out on purpose: secret chats (their ids mean nothing on another phone), armed triggers, running timers, the
 * people whose online status is tracked, the memo recipient, and what self-destruct was last set to.
 */
public final class ChatSettingsBackup {

    private static final String SECTION = "dwellgram";
    private static final String ACCOUNTS = "accounts";
    private static final String PRIVACY_PROFILES = "privacyProfiles";
    private static final String PRIVACY_PROFILE_BADGE = "privacyProfileBadge";

    private static final String LOCKED = "locked";
    private static final String HIDDEN_LAST_MESSAGE = "hiddenLastMessage";
    private static final String HIDDEN_NAME = "hiddenName";
    private static final String DISGUISED = "disguised";
    private static final String NOTIFICATION_PROFILE = "notificationProfile";
    private static final String NOT_ON_WATCH = "notOnWatch";
    private static final String GROUP_TIME_ZONE = "groupTimeZone";
    private static final String HEADER_BACKGROUND = "headerBackground";
    private static final String TRIGGER_PRESETS = "triggerPresets";
    private static final String TIME_TEMPLATE = "timeTemplate";
    private static final String TIME_RANGE_TEMPLATE = "timeRangeTemplate";
    private static final String TIME_LANGUAGE = "timeLanguage";

    private interface ChatItem {
        void restore(long dialogId, JsonElement value);
    }

    private ChatSettingsBackup() {}

    // ---- export ----

    public static void addTo(JSONObject config) throws JSONException {
        JSONObject accounts = new JSONObject();
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            UserConfig user = UserConfig.getInstance(account);
            if (!user.isClientActivated()) continue;
            // the file would give a hidden account away; from inside that account, it is the one being backed up
            if (account != UserConfig.selectedAccount && PasscodeHelper.isAccountHidden(account)) continue;
            JSONObject settings = exportAccount(account);
            if (settings.length() > 0) accounts.put(Long.toString(user.getClientUserId()), settings);
        }
        JSONArray profiles = new JSONArray();
        for (PrivacyProfile profile : PrivacyProfilesController.getProfiles()) {
            profiles.put(new JSONObject()
                    .put("name", profile.name)
                    .put("timeout", profile.timeout)
                    .put("icon", profile.icon)
                    .put("color", profile.colorSeed)
                    .put("tone", profile.tone));
        }
        config.put(SECTION, new JSONObject()
                .put(ACCOUNTS, accounts)
                .put(PRIVACY_PROFILES, profiles)
                .put(PRIVACY_PROFILE_BADGE, PrivacyProfilesController.showActiveOnSettingsTab()));
    }

    private static JSONObject exportAccount(int account) throws JSONException {
        JSONObject out = new JSONObject();

        Map<Long, Object> locked = new HashMap<>();
        for (long id : ChatLockController.dialogs(account)) locked.put(id, true);
        putChats(out, LOCKED, locked);

        Map<Long, Object> lastMessage = new HashMap<>();
        for (long id : HideLastMessageController.dialogs(account)) {
            lastMessage.put(id, new JSONObject()
                    .put("text", HideLastMessageController.getPlaceholder(account, id))
                    .put("mode", HideLastMessageController.getMode(account, id)));
        }
        putChats(out, HIDDEN_LAST_MESSAGE, lastMessage);

        putChats(out, HIDDEN_NAME, HideNameController.exportAll(account));

        Map<Long, Object> disguised = new HashMap<>();
        for (long id : NotificationCoverController.dialogs(account)) disguised.put(id, NotificationCoverController.resolvePersonaId(account, id));
        putChats(out, DISGUISED, disguised);

        Map<Long, Object> profiles = new HashMap<>();
        for (long id : NotificationProfiles.dialogs(account)) {
            int profile = NotificationProfiles.get(account, id);
            List<NotificationSchedule.Rule> rules = NotificationProfiles.rules(account, id);
            // only a timer, which doesn't travel; written out, it would reset the chat on the other phone
            if (profile == NotificationProfiles.LOUD && rules.isEmpty()) continue;
            profiles.put(id, new JSONObject().put("profile", profile).put("schedule", NotificationSchedule.serialize(rules)));
        }
        putChats(out, NOTIFICATION_PROFILE, profiles);

        Map<Long, Object> notOnWatch = new HashMap<>();
        for (long id : WearBridgeHelper.watchDisabled(account)) notOnWatch.put(id, true);
        putChats(out, NOT_ON_WATCH, notOnWatch);

        putChats(out, GROUP_TIME_ZONE, ChatTimeZoneController.exportGroups(account));
        putChats(out, HEADER_BACKGROUND, HeaderBgSettings.exportAll(account));

        JSONArray presets = new JSONArray();
        for (EventSchedulePresetStore.Preset preset : EventSchedulePresetStore.getAll(account)) {
            presets.put(new JSONObject()
                    .put("name", preset.name)
                    .put("types", preset.types)
                    .put("patterns", new JSONArray(preset.patterns))
                    .put("regex", preset.regex)
                    .put("delay", preset.delaySeconds));
        }
        if (presets.length() > 0) out.put(TRIGGER_PRESETS, presets);

        // putOpt: nothing is written for an account that follows the global choice
        out.putOpt(TIME_TEMPLATE, ChatTimeZoneTemplate.getAccountOverride(account, false));
        out.putOpt(TIME_RANGE_TEMPLATE, ChatTimeZoneTemplate.getAccountOverride(account, true));
        out.putOpt(TIME_LANGUAGE, ChatTimeZoneTemplate.getAccountLanguage(account));
        return out;
    }

    private static void putChats(JSONObject out, String key, Map<Long, ?> values) throws JSONException {
        JSONObject chats = new JSONObject();
        for (Map.Entry<Long, ?> value : values.entrySet()) {
            if (isPortable(value.getKey())) chats.put(Long.toString(value.getKey()), value.getValue());
        }
        if (chats.length() > 0) out.put(key, chats);
    }

    private static boolean isPortable(long dialogId) {
        return dialogId != 0 && !DialogObject.isEncryptedDialog(dialogId);
    }

    // ---- import ----

    /**
     * Applies this section and takes it out of {@code config}. Anything in it that can't be read is skipped. Returns what
     * the user should know, to go after the restart message; empty when there is nothing to say.
     */
    public static String restore(JsonObject config) {
        JsonElement section = config.remove(SECTION);
        if (section == null || !section.isJsonObject()) return "";
        JsonObject root = section.getAsJsonObject();

        boolean full = restorePrivacyProfiles(root);
        boolean signedOut = false;
        boolean locks = false;
        if (root.get(ACCOUNTS) instanceof JsonObject) {
            for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject(ACCOUNTS).entrySet()) {
                if (!(entry.getValue() instanceof JsonObject)) continue;
                int account = slotOf(entry.getKey());
                if (account < 0) {
                    signedOut = true;
                    continue;
                }
                JsonObject settings = (JsonObject) entry.getValue();
                full |= restoreAccount(account, settings);
                locks |= settings.has(LOCKED);
            }
        }

        StringBuilder note = new StringBuilder();
        if (signedOut) note.append("\n\n").append(getString(R.string.SettingsBackupSignIn));
        if (locks && SharedConfig.passcodeHash.length() == 0) note.append("\n\n").append(getString(R.string.SettingsBackupPasscode));
        if (full) note.append("\n\n").append(getString(R.string.SettingsBackupFull));
        return note.toString();
    }

    private static int slotOf(String userId) {
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            UserConfig user = UserConfig.getInstance(account);
            if (user.isClientActivated() && Long.toString(user.getClientUserId()).equals(userId)) return account;
        }
        return -1;
    }

    /** True when a trigger preset had no room. */
    private static boolean restoreAccount(int account, JsonObject settings) {
        forEachChat(settings, LOCKED, (id, value) -> ChatLockController.setLocked(account, id, true));
        forEachChat(settings, HIDDEN_LAST_MESSAGE, (id, value) -> {
            JsonObject hidden = value.getAsJsonObject();
            String text = hidden.get("text").getAsString();
            int mode = hidden.get("mode").getAsInt();
            HideLastMessageController.setHidden(account, id, true, text);
            HideLastMessageController.setMode(account, id, mode);
        });
        Map<Long, String> names = new HashMap<>();
        forEachChat(settings, HIDDEN_NAME, (id, value) -> names.put(id, value.getAsString()));
        HideNameController.importAll(account, names);
        forEachChat(settings, DISGUISED, (id, value) -> {
            NotificationCoverController.setPersona(account, id, value.getAsInt());
            NotificationCoverController.setEnabled(account, id, true);
        });
        forEachChat(settings, NOTIFICATION_PROFILE, (id, value) -> {
            JsonObject stored = value.getAsJsonObject();
            int profile = stored.get("profile").getAsInt();
            List<NotificationSchedule.Rule> rules = NotificationSchedule.parse(stored.get("schedule").getAsString());
            // unreadable, or from a version with more profiles: leave the chat as it is rather than reset it
            if (profile != NotificationProfiles.PASSIVE && rules.isEmpty()) return;
            NotificationProfiles.setBase(account, id, profile);
            NotificationProfiles.setRules(account, id, rules);
        });
        forEachChat(settings, NOT_ON_WATCH, (id, value) -> WearBridgeHelper.disableWatch(account, id));
        forEachChat(settings, GROUP_TIME_ZONE, (id, value) -> {
            java.util.TimeZone zone = ChatTimeZoneController.parsePayload(value.getAsString());
            if (zone != null && DialogObject.isChatDialog(id)) ChatTimeZoneController.saveLocal(account, id, zone);
        });
        forEachChat(settings, HEADER_BACKGROUND, (id, value) -> HeaderBgSettings.importLook(account, id, value.getAsString()));

        String template = string(settings, TIME_TEMPLATE);
        if (template != null) ChatTimeZoneTemplate.setAccountOverride(account, false, template);
        String rangeTemplate = string(settings, TIME_RANGE_TEMPLATE);
        if (rangeTemplate != null) ChatTimeZoneTemplate.setAccountOverride(account, true, rangeTemplate);
        String language = string(settings, TIME_LANGUAGE);
        if (language != null) ChatTimeZoneTemplate.setAccountLanguage(account, language);

        return restoreTriggerPresets(account, settings);
    }

    private static void forEachChat(JsonObject settings, String key, ChatItem item) {
        if (!(settings.get(key) instanceof JsonObject)) return;
        for (Map.Entry<String, JsonElement> entry : settings.getAsJsonObject(key).entrySet()) {
            try {
                long dialogId = Long.parseLong(entry.getKey());
                if (isPortable(dialogId)) item.restore(dialogId, entry.getValue());
            } catch (RuntimeException e) {
                FileLog.e(e);
            }
        }
    }

    private static String string(JsonObject settings, String key) {
        JsonElement value = settings.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
    }

    private static boolean restoreTriggerPresets(int account, JsonObject settings) {
        if (!(settings.get(TRIGGER_PRESETS) instanceof JsonArray)) return false;
        boolean full = false;
        int generation = EventSchedulePresetStore.currentGeneration(account);
        for (JsonElement element : settings.getAsJsonArray(TRIGGER_PRESETS)) {
            try {
                JsonObject preset = element.getAsJsonObject();
                String name = preset.get("name").getAsString();
                int types = preset.get("types").getAsInt();
                boolean regex = preset.get("regex").getAsBoolean();
                int delay = preset.get("delay").getAsInt();
                ArrayList<String> patterns = new ArrayList<>();
                for (JsonElement pattern : preset.getAsJsonArray("patterns")) patterns.add(pattern.getAsString());
                // add refuses a name that is taken, replace one that isn't; both refuse a preset with nothing to match
                if (!EventSchedulePresetStore.add(account, generation, name, types, patterns, regex, delay)
                        && !EventSchedulePresetStore.replace(account, generation, name, types, patterns, regex, delay)
                        && EventSchedulePresetStore.getAll(account).size() >= EventScheduleEntry.MAX_PRESET_COUNT) {
                    full = true;
                }
            } catch (RuntimeException e) {
                FileLog.e(e);
            }
        }
        return full;
    }

    /** Matched by name, so importing a file twice doesn't double the list. True when a profile had no room. */
    private static boolean restorePrivacyProfiles(JsonObject root) {
        JsonElement badge = root.get(PRIVACY_PROFILE_BADGE);
        if (badge != null && badge.isJsonPrimitive()) PrivacyProfilesController.setShowActiveOnSettingsTab(badge.getAsBoolean());
        if (!(root.get(PRIVACY_PROFILES) instanceof JsonArray)) return false;
        boolean full = false;
        // names may repeat, so each one already here is matched once
        Set<Long> matched = new HashSet<>();
        for (JsonElement element : root.getAsJsonArray(PRIVACY_PROFILES)) {
            try {
                JsonObject stored = element.getAsJsonObject();
                String name = stored.get("name").getAsString();
                int timeout = stored.get("timeout").getAsInt();
                String icon = stored.get("icon").getAsString();
                long color = stored.get("color").getAsLong();
                int tone = stored.get("tone").getAsInt() == PrivacyProfileColorRow.TONE_DEEP ? PrivacyProfileColorRow.TONE_DEEP : PrivacyProfileColorRow.TONE_LIGHT;
                PrivacyProfile existing = null;
                for (PrivacyProfile profile : PrivacyProfilesController.getProfiles()) {
                    if (!matched.contains(profile.id) && profile.name.equals(name)) {
                        existing = profile;
                        break;
                    }
                }
                if (existing != null) {
                    matched.add(existing.id);
                    PrivacyProfilesController.editProfile(existing.id, name, timeout, icon, color, tone);
                    continue;
                }
                PrivacyProfile added = PrivacyProfilesController.addProfile(name, timeout, icon, color, tone);
                if (added != null) matched.add(added.id);
                else if (PrivacyProfilesController.getProfileCount() >= PrivacyProfilesController.MAX_PROFILES) full = true;
            } catch (RuntimeException e) {
                FileLog.e(e);
            }
        }
        return full;
    }

    // ---- export dialog ----

    /** The export dialog's checkbox for this section, on by default, with a line on what the file then gives away. */
    public static CheckBoxCell addCheckBox(LinearLayout layout, Theme.ResourcesProvider resourcesProvider) {
        Context context = layout.getContext();
        CheckBoxCell cell = new CheckBoxCell(context, CheckBoxCell.TYPE_CHECK_BOX_DEFAULT, resourcesProvider);
        cell.setBackground(Theme.getSelectorDrawable(false));
        cell.setText(getString(R.string.SettingsBackupChats), "", true, false);
        cell.setPadding(LocaleController.isRTL ? dp(16) : dp(8), 0, LocaleController.isRTL ? dp(8) : dp(16), 0);
        cell.setOnClickListener(v -> cell.setChecked(!cell.isChecked(), true));
        layout.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        TextView info = new TextView(context);
        info.setText(getString(R.string.SettingsBackupChatsInfo));
        info.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        info.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        layout.addView(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 4, 24, 8));
        return cell;
    }
}
