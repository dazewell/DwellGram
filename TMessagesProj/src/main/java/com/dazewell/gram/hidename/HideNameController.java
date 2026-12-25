package com.dazewell.gram.hidename;

import android.content.SharedPreferences;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

/**
 * Local, per-dialog store for "hide name and photo": the chat's name is replaced by a label and its
 * photo by a plain stand-in, in the open chat's header, the chat list, or both, and always in its
 * notifications (HideNameNotifications). Never synced.
 *
 * <p>Storage is a {@code hidename_<account>} SharedPreferences file mapping {@code dialogId} to
 * {@code scope,photo,everyday name|mode|custom name}. Presence of a key means hidden; a part that is missing or
 * can't be read falls back to both places, letters, or initials.
 */
public final class HideNameController {

    public static final int SCOPE_CHAT = 0;
    public static final int SCOPE_LIST = 1;
    public static final int SCOPE_BOTH = 2;

    public static final int MODE_INITIALS = 0;
    public static final int MODE_TYPE = 1;
    public static final int MODE_EVERYDAY = 2;
    public static final int MODE_FIRST_NAME = 3;
    public static final int MODE_CUSTOM = 4;

    public static final int PHOTO_LETTERS = 0;
    public static final int PHOTO_GRAY = 1;
    public static final int PHOTO_ICON = 2;

    /** Picker labels and explanations, indexed by the constants above. */
    public static final int[] SCOPE_LABELS = {
            R.string.HideNameScopeChat, R.string.HideNameScopeList, R.string.HideNameScopeBoth
    };
    public static final int[] SCOPE_DESCRIPTIONS = {
            R.string.HideNameScopeChatInfo, R.string.HideNameScopeListInfo, R.string.HideNameScopeBothInfo
    };
    public static final int[] MODE_LABELS = {
            R.string.HideNameModeInitials, R.string.HideNameModeType, R.string.HideNameModeEveryday, R.string.HideNameModeFirst, R.string.HideNameModeCustom
    };
    public static final int[] MODE_DESCRIPTIONS = {
            R.string.HideNameModeInitialsInfo, R.string.HideNameModeTypeInfo, R.string.HideNameModeEverydayInfo, R.string.HideNameModeFirstInfo, R.string.HideNameModeCustomInfo
    };

    public static final int[] PHOTO_LABELS = {
            R.string.HideNamePhotoLetters, R.string.HideNamePhotoGray, R.string.HideNamePhotoIcon
    };
    public static final int[] PHOTO_DESCRIPTIONS = {
            R.string.HideNamePhotoLettersInfo, R.string.HideNamePhotoGrayInfo, R.string.HideNamePhotoIconInfo
    };

    private static final String[] PHOTO_NAMES = {"letters", "gray", "icon"};
    private static final String[] SCOPE_NAMES = {"chat", "list", "both"};
    private static final String[] MODE_NAMES = {"initials", "type", "everyday", "first", "custom"};

    // Names nobody looks at twice. No commas or bars: the chosen one is stored.
    private static final String[] PEOPLE = {
            "Alex", "Sam", "Chris", "Pat", "Robin", "Taylor", "Jamie", "Casey", "Jordan", "Morgan", "Lee", "Max",
            "Nick", "Kim", "Ben", "Kate", "Tom", "Anna", "Dan", "Emma", "Paul", "Laura", "Mark", "Julia"
    };
    private static final String[] GROUPS = {
            "Weekend plans", "Book club", "Neighbors", "Classmates", "Recipes", "Travel tips",
            "Movie night", "Work stuff", "Garden", "Running", "Music", "City news"
    };

    private static final class Entry {
        int scope = SCOPE_BOTH;
        int photo = PHOTO_LETTERS;
        int mode = MODE_INITIALS;
        String everyday = "";
        String custom = "";
    }

    private static final Map<Integer, HashMap<Long, Entry>> CACHE = new HashMap<>();

    private HideNameController() {}

    private static SharedPreferences prefs(int account) {
        return ApplicationLoader.applicationContext.getSharedPreferences("hidename_" + account, 0);
    }

    private static HashMap<Long, Entry> cache(int account) {
        HashMap<Long, Entry> map = CACHE.get(account);
        if (map != null) return map;
        map = new HashMap<>();
        for (Map.Entry<String, ?> stored : prefs(account).getAll().entrySet()) {
            if (!(stored.getValue() instanceof String)) continue;
            try {
                map.put(Long.parseLong(stored.getKey()), parse((String) stored.getValue()));
            } catch (NumberFormatException ignore) {
            }
        }
        CACHE.put(account, map);
        return map;
    }

    private static Entry parse(String raw) {
        Entry entry = new Entry();
        String[] parts = raw.split("\\|", 3);
        String[] look = parts[0].split(",", 3);
        entry.scope = indexOf(SCOPE_NAMES, look[0], SCOPE_BOTH);
        if (look.length > 1) entry.photo = indexOf(PHOTO_NAMES, look[1], PHOTO_LETTERS);
        if (look.length > 2) entry.everyday = look[2];
        if (parts.length > 1) entry.mode = indexOf(MODE_NAMES, parts[1], MODE_INITIALS);
        if (parts.length > 2) entry.custom = parts[2];
        return entry;
    }

    private static int indexOf(String[] names, String name, int fallback) {
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(name)) return i;
        }
        return fallback;
    }

    @Nullable
    private static synchronized Entry entry(int account, long dialogId) {
        return dialogId == 0 ? null : cache(account).get(dialogId);
    }

    /** Every dialog with a stored setting, as a copy (#special-chats). */
    public static synchronized java.util.Set<Long> dialogs(int account) {
        return new HashSet<>(cache(account).keySet());
    }

    public static boolean isHidden(int account, long dialogId) {
        return entry(account, dialogId) != null;
    }

    /** True when the open chat's header should hide this dialog. */
    public static boolean inChat(int account, long dialogId) {
        Entry entry = entry(account, dialogId);
        return entry != null && entry.scope != SCOPE_LIST;
    }

    /** True when the chat list should hide this dialog. */
    public static boolean inList(int account, long dialogId) {
        Entry entry = entry(account, dialogId);
        return entry != null && entry.scope != SCOPE_CHAT;
    }

    /** {@code name}, or the shown name when the chat list hides this dialog. */
    public static String listName(int account, long dialogId, String name) {
        return inList(account, dialogId) ? label(account, dialogId) : name;
    }

    /** {@code name}, or the shown name when the chat header hides this dialog. */
    public static String chatName(int account, long dialogId, String name) {
        return inChat(account, dialogId) ? label(account, dialogId) : name;
    }

    /** Folded into DialogCell's redraw key, which knows nothing of this setting. 0 when the row isn't hidden. */
    public static long drawnHash(int account, long dialogId) {
        if (!inList(account, dialogId)) return 0;
        String label = label(account, dialogId);
        // Not String.hashCode(): "FB" and "Ea" share one, and a rename between two such names would never be drawn.
        long hash = 1;
        for (int i = 0; i < label.length(); i++) hash = hash * 1_000_003L + label.charAt(i);
        return hash;
    }

    public static int getScope(int account, long dialogId) {
        Entry entry = entry(account, dialogId);
        return entry == null ? SCOPE_BOTH : entry.scope;
    }

    public static int getPhoto(int account, long dialogId) {
        Entry entry = entry(account, dialogId);
        return entry == null ? PHOTO_LETTERS : entry.photo;
    }

    public static int getMode(int account, long dialogId) {
        Entry entry = entry(account, dialogId);
        return entry == null ? MODE_INITIALS : entry.mode;
    }

    @NonNull
    public static String getCustomName(int account, long dialogId) {
        Entry entry = entry(account, dialogId);
        return entry == null ? "" : entry.custom;
    }

    /** The name shown instead of the real one. */
    @NonNull
    public static String label(int account, long dialogId) {
        String text;
        switch (getMode(account, dialogId)) {
            case MODE_TYPE:
                text = type(account, dialogId);
                break;
            case MODE_EVERYDAY:
                text = getEverydayName(account, dialogId);
                break;
            case MODE_FIRST_NAME:
                text = firstName(account, dialogId);
                break;
            case MODE_CUSTOM:
                text = getCustomName(account, dialogId);
                break;
            default:
                text = initials(account, dialogId);
                break;
        }
        return TextUtils.isEmpty(text) ? type(account, dialogId) : text;
    }

    public static void setHidden(int account, long dialogId, boolean hidden) {
        if (dialogId == 0 || hidden == isHidden(account, dialogId)) return;
        store(account, dialogId, hidden ? new Entry() : null);
    }

    public static void setScope(int account, long dialogId, int scope) {
        Entry entry = entry(account, dialogId);
        if (entry == null) return;
        entry.scope = scope;
        store(account, dialogId, entry);
    }

    public static void setPhoto(int account, long dialogId, int photo) {
        Entry entry = entry(account, dialogId);
        if (entry == null) return;
        entry.photo = photo;
        store(account, dialogId, entry);
    }

    /** Switching away from a custom name keeps it, so switching back restores what was typed. */
    public static void setMode(int account, long dialogId, int mode) {
        Entry entry = entry(account, dialogId);
        if (entry == null) return;
        entry.mode = mode;
        if (mode == MODE_EVERYDAY && entry.everyday.isEmpty()) entry.everyday = pickEverydayName(account, dialogId);
        store(account, dialogId, entry);
    }

    /** A blank name goes back to initials. */
    public static void setCustomName(int account, long dialogId, String name) {
        Entry entry = entry(account, dialogId);
        if (entry == null) return;
        entry.custom = name == null ? "" : name.trim();
        entry.mode = entry.custom.isEmpty() ? MODE_INITIALS : MODE_CUSTOM;
        store(account, dialogId, entry);
    }

    /** Called from MessagesController.performLogout, so the next login into this slot doesn't inherit the shown names. */
    public static synchronized void clearAccountState(int account) {
        CACHE.remove(account);
        prefs(account).edit().clear().apply();
    }

    private static void store(int account, long dialogId, @Nullable Entry entry) {
        synchronized (HideNameController.class) {
            SharedPreferences.Editor editor = prefs(account).edit();
            String key = Long.toString(dialogId);
            if (entry == null) {
                cache(account).remove(dialogId);
                editor.remove(key);
            } else {
                cache(account).put(dialogId, entry);
                editor.putString(key, serialize(entry));
            }
            editor.apply();
        }
        notifyChanged(account);
        HideNameNotifications.refresh(account, java.util.Collections.singleton(dialogId));
    }

    private static String serialize(Entry entry) {
        return SCOPE_NAMES[entry.scope] + "," + PHOTO_NAMES[entry.photo] + "," + entry.everyday + "|" + MODE_NAMES[entry.mode] + "|" + entry.custom;
    }

    /** Every hidden dialog with its stored value, for the settings export (#settings-backup). */
    public static synchronized Map<Long, String> exportAll(int account) {
        Map<Long, String> values = new HashMap<>();
        for (Map.Entry<Long, Entry> stored : cache(account).entrySet()) values.put(stored.getKey(), serialize(stored.getValue()));
        return values;
    }

    /** Takes values from {@link #exportAll}; dialogs that aren't in it keep what they have. */
    public static void importAll(int account, Map<Long, String> values) {
        if (values.isEmpty()) return;
        synchronized (HideNameController.class) {
            SharedPreferences.Editor editor = prefs(account).edit();
            for (Map.Entry<Long, String> value : values.entrySet()) {
                Entry entry = parse(value.getValue());
                cache(account).put(value.getKey(), entry);
                editor.putString(Long.toString(value.getKey()), serialize(entry));
            }
            editor.apply();
        }
        notifyChanged(account);
        HideNameNotifications.refresh(account, values.keySet());
    }

    private static void notifyChanged(int account) {
        // The same signals a real rename and photo change send, so every header and row on screen rebinds itself.
        NotificationCenter center = NotificationCenter.getInstance(account);
        center.postNotificationName(NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_NAME | MessagesController.UPDATE_MASK_CHAT_NAME
                | MessagesController.UPDATE_MASK_AVATAR | MessagesController.UPDATE_MASK_CHAT_AVATAR);
        // TopicsFragment refreshes its header only on exactly this mask.
        center.postNotificationName(NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_CHAT);
        center.postNotificationName(NotificationCenter.dialogsNeedReload);
    }

    static TLRPC.User user(int account, long dialogId) {
        MessagesController controller = MessagesController.getInstance(account);
        if (DialogObject.isEncryptedDialog(dialogId)) {
            TLRPC.EncryptedChat encryptedChat = controller.getEncryptedChat(DialogObject.getEncryptedChatId(dialogId));
            return encryptedChat == null ? null : controller.getUser(encryptedChat.user_id);
        }
        return DialogObject.isUserDialog(dialogId) ? controller.getUser(dialogId) : null;
    }

    private static String type(int account, long dialogId) {
        if (DialogObject.isChatDialog(dialogId)) {
            TLRPC.Chat chat = MessagesController.getInstance(account).getChat(-dialogId);
            return LocaleController.getString(ChatObject.isChannelAndNotMegaGroup(chat) ? R.string.AccDescrChannel : R.string.AccDescrGroup);
        }
        return LocaleController.getString(UserObject.isBot(user(account, dialogId)) ? R.string.HideNameTypeBot : R.string.HideNameTypeChat);
    }

    private static String getEverydayName(int account, long dialogId) {
        Entry entry = entry(account, dialogId);
        return entry == null ? null : entry.everyday;
    }

    /** Picked once and stored, so it never changes. Skips names already given to a hidden chat or worn by a contact, which would read as that person. */
    private static String pickEverydayName(int account, long dialogId) {
        HashSet<String> taken = new HashSet<>();
        synchronized (HideNameController.class) {
            for (Entry other : cache(account).values()) taken.add(other.everyday);
        }
        for (Long userId : ContactsController.getInstance(account).contactsDict.keySet()) {
            TLRPC.User contact = MessagesController.getInstance(account).getUser(userId);
            if (contact != null && contact.first_name != null) taken.add(contact.first_name.trim());
        }
        String[] names = DialogObject.isChatDialog(dialogId) ? GROUPS : PEOPLE;
        int start = (int) (Math.abs(dialogId % names.length));
        for (int i = 0; i < names.length; i++) {
            String name = names[(start + i) % names.length];
            if (!taken.contains(name)) return name;
        }
        return names[start];
    }

    /** The first word of a person's first name, or of a group's or channel's title. */
    @Nullable
    private static String firstName(int account, long dialogId) {
        String name;
        if (DialogObject.isChatDialog(dialogId)) {
            TLRPC.Chat chat = MessagesController.getInstance(account).getChat(-dialogId);
            name = chat == null ? null : chat.title;
        } else {
            TLRPC.User user = user(account, dialogId);
            name = user == null ? null : user.first_name;
        }
        return name == null ? null : name.trim().split("\\s+")[0];
    }

    /** "A. K.", from the first two words that start with a letter or digit; null when there are none. */
    @Nullable
    private static String initials(int account, long dialogId) {
        String name;
        if (DialogObject.isChatDialog(dialogId)) {
            TLRPC.Chat chat = MessagesController.getInstance(account).getChat(-dialogId);
            name = chat == null ? null : chat.title;
        } else {
            name = UserObject.getUserName(user(account, dialogId));
        }
        if (TextUtils.isEmpty(name)) return null;
        StringBuilder out = new StringBuilder();
        int taken = 0;
        for (String word : name.trim().split("\\s+")) {
            if (word.isEmpty() || !Character.isLetterOrDigit(word.codePointAt(0))) continue;
            if (taken > 0) out.append(' ');
            out.appendCodePoint(Character.toUpperCase(word.codePointAt(0))).append('.');
            if (++taken == 2) break;
        }
        return out.toString();
    }
}
