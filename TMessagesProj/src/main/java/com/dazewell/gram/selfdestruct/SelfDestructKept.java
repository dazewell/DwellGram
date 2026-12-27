package com.dazewell.gram.selfdestruct;

import android.content.SharedPreferences;
import android.text.TextUtils;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.UserConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which copies among the saved deleted messages are there because the message self-destructed. Those stay in sight whatever
 * Save Deleted Messages says, while the others hide once it is off. By user and not by account slot, as the copies
 * themselves are, so both outlive a logout. An id whose copy is gone does no harm: nothing is found for it. Any thread.
 */
public final class SelfDestructKept {

    /** what SQLite takes in one question, with room to spare */
    private static final int MAX_IDS = 200;

    private static final Map<String, Set<Integer>> CACHE = new ConcurrentHashMap<>();

    private SelfDestructKept() {}

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("selfdestruct_kept", 0);
    }

    private static String key(long userId, long dialogId) {
        return userId + "_" + dialogId;
    }

    /** Never changed once it is in the cache, only replaced. */
    private static Set<Integer> ids(long userId, long dialogId) {
        return CACHE.computeIfAbsent(key(userId, dialogId), key -> {
            TreeSet<Integer> ids = new TreeSet<>();
            Object saved = prefs().getAll().get(key);
            if (saved instanceof String) {
                for (String id : ((String) saved).split(",")) {
                    try {
                        ids.add(Integer.parseInt(id));
                    } catch (NumberFormatException ignore) {
                    }
                }
            }
            return ids;
        });
    }

    static void add(long userId, long dialogId, List<Integer> added) {
        change(userId, dialogId, added, true);
    }

    static void remove(long userId, long dialogId, List<Integer> removed) {
        change(userId, dialogId, removed, false);
    }

    private static synchronized void change(long userId, long dialogId, List<Integer> changed, boolean add) {
        TreeSet<Integer> ids = new TreeSet<>(ids(userId, dialogId));
        if (!(add ? ids.addAll(changed) : ids.removeAll(changed))) return;
        String key = key(userId, dialogId);
        CACHE.put(key, ids);
        SharedPreferences.Editor editor = prefs().edit();
        if (ids.isEmpty()) editor.remove(key);
        else editor.putString(key, TextUtils.join(",", ids));
        editor.apply();
    }

    public static boolean hasAny(int account, long dialogId) {
        return !ids(UserConfig.getInstance(account).getClientUserId(), dialogId).isEmpty();
    }

    public static boolean contains(int account, long dialogId, int messageId) {
        return ids(UserConfig.getInstance(account).getClientUserId(), dialogId).contains(messageId);
    }

    /** The newest ones between two ids, both included. */
    public static List<Integer> between(int account, long dialogId, long startId, long endId) {
        ArrayList<Integer> found = new ArrayList<>();
        for (Integer id : ids(UserConfig.getInstance(account).getClientUserId(), dialogId)) {
            if (id >= startId && id <= endId) found.add(id);
        }
        return found.size() <= MAX_IDS ? found : found.subList(found.size() - MAX_IDS, found.size());
    }

    /**
     * A message of this chat is being deleted, so its files have to stay for the row that is still on the screen. The copy
     * has its own, which the row only gets once the chat is opened again.
     */
    public static boolean isKeepingFiles(int account, long dialogId) {
        for (SelfDestructEntry entry : SelfDestructStore.all(account)) {
            if (entry.dialogId == dialogId && entry.fired && !entry.replace && entry.forAll) return true;
        }
        return false;
    }
}
