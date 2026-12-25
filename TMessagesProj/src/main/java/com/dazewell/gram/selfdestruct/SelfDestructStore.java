package com.dazewell.gram.selfdestruct;

import android.content.SharedPreferences;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;

import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** Armed messages, per account and never synced. Changed on the main thread, except for {@link #clear}; read from any. */
final class SelfDestructStore {

    private static final AtomicReferenceArray<ConcurrentHashMap<String, SelfDestructEntry>> CACHE = new AtomicReferenceArray<>(UserConfig.MAX_ACCOUNT_COUNT);
    /** bumped on logout, so an answer or a sheet that outlived the account can't write into its slot */
    private static final AtomicIntegerArray GENERATION = new AtomicIntegerArray(UserConfig.MAX_ACCOUNT_COUNT);

    /** next to the armed messages, whose keys start with a dialog id; {@link #load} skips it as it names no message */
    private static final String LAST_SETUP = "last_setup";

    /** the page that lists them, while it is on the screen. Gets the account that changed */
    static volatile Utilities.Callback<Integer> listener;

    private SelfDestructStore() {}

    private static void changed(int account) {
        Utilities.Callback<Integer> page = listener;
        // later, so that it doesn't run in the middle of what changed them
        if (page != null) AndroidUtilities.runOnUIThread(() -> page.run(account));
    }

    private static SharedPreferences prefs(int account) {
        return ApplicationLoader.applicationContext.getSharedPreferences("selfdestruct_" + account, 0);
    }

    private static synchronized ConcurrentHashMap<String, SelfDestructEntry> load(int account) {
        ConcurrentHashMap<String, SelfDestructEntry> map = CACHE.get(account);
        if (map != null) return map;
        map = new ConcurrentHashMap<>();
        for (Map.Entry<String, ?> e : prefs(account).getAll().entrySet()) {
            SelfDestructEntry entry = e.getValue() instanceof String ? SelfDestructEntry.fromJson((String) e.getValue()) : null;
            if (entry != null) map.put(e.getKey(), entry);
        }
        CACHE.set(account, map);
        return map;
    }

    private static ConcurrentHashMap<String, SelfDestructEntry> map(int account) {
        ConcurrentHashMap<String, SelfDestructEntry> map = CACHE.get(account);
        return map != null ? map : load(account);
    }

    static boolean hasAny(int account) {
        return !map(account).isEmpty();
    }

    static ArrayList<SelfDestructEntry> all(int account) {
        return new ArrayList<>(map(account).values());
    }

    static SelfDestructEntry find(int account, long dialogId, int messageId) {
        ConcurrentHashMap<String, SelfDestructEntry> map = map(account);
        if (map.isEmpty()) return null;
        for (SelfDestructEntry e : map.values()) {
            if (e.dialogId == dialogId && e.ids.contains(messageId)) return e;
        }
        return null;
    }

    /** Whether this very entry is still armed: not removed, and not replaced by a new setup. */
    static boolean holds(int account, SelfDestructEntry entry) {
        for (SelfDestructEntry e : map(account).values()) {
            if (e == entry) return true;
        }
        return false;
    }

    static int generation(int account) {
        return GENERATION.get(account);
    }

    static synchronized void put(int account, SelfDestructEntry entry) {
        String json = entry.toJson();
        if (json == null) return;
        map(account).put(entry.key(), entry);
        prefs(account).edit().putString(entry.key(), json).apply();
        changed(account);
    }

    static synchronized void remove(int account, SelfDestructEntry entry) {
        SharedPreferences.Editor editor = prefs(account).edit();
        for (Map.Entry<String, SelfDestructEntry> e : map(account).entrySet()) {
            if (e.getValue() != entry) continue;
            map(account).remove(e.getKey());
            editor.remove(e.getKey());
        }
        editor.apply();
        changed(account);
    }

    static SelfDestructSetup lastSetup(int account) {
        Object json = prefs(account).getAll().get(LAST_SETUP);
        return SelfDestructSetup.fromJson(json instanceof String ? (String) json : null);
    }

    static synchronized void putLastSetup(int account, int generation, SelfDestructSetup setup) {
        String json = setup.toJson();
        if (json == null || generation(account) != generation) return;
        prefs(account).edit().putString(LAST_SETUP, json).apply();
    }

    /** On logout. */
    static synchronized void clear(int account) {
        GENERATION.incrementAndGet(account);
        CACHE.set(account, new ConcurrentHashMap<>());
        prefs(account).edit().clear().apply();
        changed(account);
    }
}
