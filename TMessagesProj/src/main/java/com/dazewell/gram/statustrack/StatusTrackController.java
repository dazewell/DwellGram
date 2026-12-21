package com.dazewell.gram.statustrack;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.LongSparseArray;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.LaunchActivity;

import java.util.ArrayList;
import java.util.Map;

/**
 * Records when a tracked person is online, per account (#status-track).
 *
 * It reads statuses Telegram already delivers (updateUserStatus, the in-memory user, and the client's own
 * onlinePrivacy guess for people who hide their last seen), and with active tracking (forced on while Ghost
 * Mode withholds online packets) and a tracked contact it also asks contacts.getStatuses once a minute: a
 * session that never sets itself online gets no status pushes. That is a read; nothing here ever sends
 * account.updateStatus, so the user's own online state and Ghost Mode are untouched.
 *
 * Threading: every field below except {@link #any}, {@link #dead} and {@link #lastTickMs} is read and
 * written on the main thread only. The constructor runs under the class lock before the instance is published, which
 * may happen on the stage queue (first timer tick); nothing mutates it before that publication.
 * {@link #onTimerTick()} runs on the stage queue and only reads {@link #any} and its own throttle field
 * before posting to the main thread. Prefs writes use apply().
 *
 * All times are server seconds (ConnectionsManager.getCurrentTime), the clock was_online and expires use.
 */
public final class StatusTrackController {

    static final int FLAG_APPROX = 1;
    /** opened from onlinePrivacy (a hidden-status person messaging or typing), not from a real status */
    static final int FLAG_PRIVACY = 2;

    private static final int KEEP_SECONDS = 30 * 86400;
    private static final long TICK_MS = 5000;
    /** ticks stop while tgnet's network sleeps; a longer silence than this was not observed */
    private static final int GAP_SECONDS = 15;
    private static final int HEARTBEAT_WRITE_SECONDS = 60;
    /** how long MessagesController keeps an onlinePrivacy entry (MessagesController.updateTimerProc) */
    private static final int PRIVACY_WINDOW = 30;
    /** an expired online status is given this long for a late refresh before the session is closed */
    private static final int EXPIRE_GRACE = 10;
    /** contacts.getStatuses interval while a tracked contact exists and the network is awake */
    private static final long POLL_MS = 60_000;
    private static final String CHANNEL_ID = "nax_status_track";
    private static final int NOTIFICATION_ID = 0x53540001;

    /** atomic elements: peek() and the getInstance fast path read without the lock, so publication must be safe */
    private static final java.util.concurrent.atomic.AtomicReferenceArray<StatusTrackController> instances = new java.util.concurrent.atomic.AtomicReferenceArray<>(UserConfig.MAX_ACCOUNT_COUNT);
    /** under the class lock: updates that came while the slot was still loading, replayed in order on the main thread */
    private static final ArrayList<Object[]>[] pending = new ArrayList[UserConfig.MAX_ACCOUNT_COUNT];
    private static final int PENDING_MAX = 256;
    /** under the class lock: bumped by a logout, so a load that began before it is never published */
    private static final int[] generation = new int[UserConfig.MAX_ACCOUNT_COUNT];
    private static final String KEY_OWNER = "owner";

    public static StatusTrackController getInstance(int account) {
        while (true) {
            StatusTrackController c = instances.get(account);
            if (c != null) return c;
            int gen;
            synchronized (StatusTrackController.class) {
                c = instances.get(account);
                if (c != null) return c;
                gen = generation[account];
            }
            // the prefs read runs outside the lock, so a main-thread status update queued meanwhile never
            // waits on it; a losing racer's load is dropped unwritten (see loadEdit)
            StatusTrackController built = new StatusTrackController(account);
            synchronized (StatusTrackController.class) {
                if (generation[account] != gen) continue; // a logout cleared the slot during the load
                StatusTrackController won = instances.get(account);
                if (won != null) return won;
                if (built.loadEdit != null) built.loadEdit.apply();
                built.loadEdit = null;
                // only the winning load cancels, or a losing one could cancel an alert the winner just posted
                for (int i = 0; i < built.loadCancels.size(); i++) built.cancelNotification(built.loadCancels.get(i));
                built.loadCancels.clear();
                instances.set(account, built);
                if (pending[account] != null) AndroidUtilities.runOnUIThread(built::replayPending);
                return built;
            }
        }
    }

    private void replayPending() {
        ArrayList<Object[]> list;
        synchronized (StatusTrackController.class) {
            if (instances.get(account) != this) return;
            list = pending[account];
            pending[account] = null;
        }
        if (list == null) return;
        for (Object[] u : list) onStatus((Long) u[0], (TLRPC.UserStatus) u[1]);
    }

    /** The instance if it exists; never builds one (that reads the prefs file), so draw and update paths stay cheap. */
    public static StatusTrackController peek(int account) {
        return instances.get(account);
    }

    /**
     * MessagesController, main thread, for every TL_updateUserStatus. The stage-queue timer builds the
     * tracker within a second of startup, off the main thread; an update before then (or before the
     * replay of earlier ones has run, so the order holds) is queued for it rather than lost.
     */
    public static void onStatusUpdate(int account, long uid, TLRPC.UserStatus status) {
        if (status == null) return;
        StatusTrackController c;
        synchronized (StatusTrackController.class) {
            c = instances.get(account);
            if (c == null || pending[account] != null) {
                ArrayList<Object[]> list = pending[account];
                if (list == null) pending[account] = list = new ArrayList<>();
                if (list.size() >= PENDING_MAX) list.remove(0);
                list.add(new Object[]{uid, status});
                return;
            }
        }
        c.onStatus(uid, status);
    }

    /** Called from MessagesController.performLogout so a reused account slot doesn't inherit the tracked people. */
    public static void clearAccountState(int account) {
        synchronized (StatusTrackController.class) {
            StatusTrackController c = instances.get(account);
            if (c != null) {
                c.any = false;
                c.dead = true;
                // dead now, so this releases the connection hold and the service
                AndroidUtilities.runOnUIThread(c::syncBackground);
            }
            instances.set(account, null);
            pending[account] = null;
            generation[account]++;
            // still under the lock: a timer tick's getInstance must not rebuild the slot from the old prefs
            try {
                SharedPreferences p = ApplicationLoader.applicationContext.getSharedPreferences(prefsName(account), Context.MODE_PRIVATE);
                NotificationManagerCompat nm = NotificationManagerCompat.from(ApplicationLoader.applicationContext);
                for (String key : p.getAll().keySet()) {
                    if (key.length() > 2 && key.charAt(1) == '_') nm.cancel("statustrack_" + account + "_" + key.substring(2), NOTIFICATION_ID);
                }
                p.edit().clear().apply();
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
    }

    static final class Session {
        int start;
        /** end of a closed session; for the open one, when its status expires */
        int end;
        int flags;
        /** in memory only: when a status last confirmed this open session (load closes every open one) */
        int seen;

        Session(int start, int end, int flags) {
            this.start = start;
            this.end = end;
            this.flags = flags;
            this.seen = start;
        }
    }

    static final class Tracked {
        final long uid;
        /** 0 when not tracking (history kept) */
        int startedAt;
        boolean notify;
        final ArrayList<Session> sessions = new ArrayList<>();
        Session open;
        /** in memory only: an "is online" alert for the open session is showing */
        boolean alerted;

        Tracked(long uid) {
            this.uid = uid;
        }
    }

    private final int account;
    private final SharedPreferences prefs;
    /** load()'s cleanup, written only once this instance is published, so a discarded load can't resurrect a logged-out store */
    private SharedPreferences.Editor loadEdit;
    /** load()'s notification cancels, likewise run only on publish */
    private final java.util.ArrayList<Long> loadCancels = new java.util.ArrayList<>();
    private final LongSparseArray<Tracked> people = new LongSparseArray<>();
    /** in memory only, kept even when the person's entry goes: a typing guess from before Clear history is not a new session */
    private final LongSparseArray<Integer> clearedAt = new LongSparseArray<>();
    /** in memory only: the expiry of the online status cached at Clear history, so the next tick doesn't alert on it again */
    private final LongSparseArray<Integer> clearedExpires = new LongSparseArray<>();
    /** closed observed intervals, pairs of start/end, oldest first */
    private final ArrayList<int[]> coverage = new ArrayList<>();
    private int covStart;
    private int covLast;
    private int covWritten;
    private final ArrayList<Runnable> listeners = new ArrayList<>();
    private volatile boolean any;
    /** anything kept (a person, tracked or not, or coverage), so retention still runs with nobody tracked */
    private volatile boolean anyEntry;
    /** retention throttle; a race between the stage queue and main thread only runs one extra prune */
    private volatile long lastPruneMs = NEVER;
    private volatile boolean dead;
    /** the tick throttle; written on the stage queue, reset from the main thread when tracking starts (a lost race only delays one tick) */
    private volatile long lastTickMs = NEVER;
    /** the store's owner was checked against a signed-in account (main thread writes; the timer reads) */
    private volatile boolean ownerChecked;
    private volatile boolean ownerCheckPosted;
    /** throttles run on elapsedRealtime (a wall-clock step back must not stall ticks); this is "long ago" even right after boot */
    private static final long NEVER = Long.MIN_VALUE / 2;
    /** main thread only: elapsedRealtime of the last contacts.getStatuses, so a wall-clock change can't stall it */
    private long lastPollMs;
    /** main thread only: bumped by every tracking start or stop, so a poll sent before one is not applied after it */
    private int pollGen;
    /** written on the main thread, read by the stage-queue timer: this account holds the connection awake */
    private volatile boolean netHeld;

    private static String prefsName(int account) {
        return "statustrack_" + account;
    }

    private StatusTrackController(int account) {
        this.account = account;
        prefs = ApplicationLoader.applicationContext.getSharedPreferences(prefsName(account), Context.MODE_PRIVATE);
        load();
    }

    // ---- storage ----

    private void load() {
        try {
            Map<String, ?> all = prefs.getAll();
            // another account's store left in this slot is never published: wiped with the publish (loadEdit)
            long self = UserConfig.getInstance(account).getClientUserId();
            long owner = prefs.getLong(KEY_OWNER, 0);
            ownerChecked = self != 0 && owner == self;
            if (self != 0 && owner != 0 && owner != self) {
                FileLog.e("statustrack: slot " + account + " held another account's history, cleared");
                for (String key : all.keySet()) {
                    if (key.length() > 2 && key.charAt(1) == '_') {
                        try {
                            loadCancels.add(Long.parseLong(key.substring(2)));
                        } catch (NumberFormatException ignore) {
                        }
                    }
                }
                loadEdit = prefs.edit().clear().putLong(KEY_OWNER, self);
                return;
            }
            for (Map.Entry<String, ?> e : all.entrySet()) {
                String key = e.getKey();
                if (key.length() < 3 || key.charAt(1) != '_') continue;
                long uid;
                try {
                    uid = Long.parseLong(key.substring(2));
                } catch (NumberFormatException ex) {
                    continue;
                }
                if (uid <= 0) continue;
                Tracked t = people.get(uid);
                if (t == null) {
                    t = new Tracked(uid);
                    people.put(uid, t);
                }
                Object v = e.getValue();
                switch (key.charAt(0)) {
                    case 't':
                        t.startedAt = v instanceof Integer ? Math.max(0, (Integer) v) : 0;
                        break;
                    case 'n':
                        t.notify = v instanceof Boolean && (Boolean) v;
                        break;
                    case 's':
                        if (v instanceof String) parseSessions((String) v, t.sessions);
                        break;
                    case 'o':
                        if (v instanceof String) {
                            ArrayList<Session> one = new ArrayList<>(1);
                            parseSessions((String) v, one);
                            if (!one.isEmpty()) t.open = one.get(0);
                        }
                        break;
                }
            }
            String cov = prefs.getString("cov", null);
            if (cov != null) {
                ArrayList<Session> tmp = new ArrayList<>();
                parseSessions(cov, tmp);
                for (Session s : tmp) coverage.add(new int[]{s.start, s.end});
            }
            // the previous process died while observing: it saw up to its last heartbeat
            int deadStart = prefs.getInt("covStart", 0);
            int deadLast = prefs.getInt("covLast", 0);
            if (deadStart > 0 && deadLast >= deadStart) {
                coverage.add(new int[]{deadStart, deadLast});
            }
            int seenUntil = deadLast > 0 ? deadLast : lastCoverageEnd();
            SharedPreferences.Editor ed = prefs.edit();
            ed.remove("covStart").remove("covLast");
            for (int i = people.size() - 1; i >= 0; i--) {
                Tracked t = people.valueAt(i);
                if (t.open != null) {
                    loadCancels.add(t.uid);
                    // nobody watched after the process died; end it where observation ended
                    int end = seenUntil > 0 ? Math.min(t.open.end, seenUntil) : t.open.end;
                    t.open.end = Math.max(t.open.start, end);
                    t.open.flags |= FLAG_APPROX;
                    t.sessions.add(t.open);
                    t.open = null;
                }
                // prunes history past 30 days even for people no longer tracked
                writePerson(ed, t);
                if (t.startedAt <= 0 && t.sessions.isEmpty()) {
                    // a kept "was online" alert would outlive the record logout cancels it by
                    loadCancels.add(t.uid);
                    removePerson(ed, t.uid);
                    people.removeAt(i);
                }
            }
            ed.putString("cov", formatCoverage());
            loadEdit = ed;
        } catch (Exception e) {
            FileLog.e(e);
        }
        any = hasTracking();
        refreshAnyEntry();
    }

    private void refreshAnyEntry() {
        anyEntry = people.size() > 0 || !coverage.isEmpty();
    }

    private int lastCoverageEnd() {
        return coverage.isEmpty() ? 0 : coverage.get(coverage.size() - 1)[1];
    }

    private static void parseSessions(String s, ArrayList<Session> out) {
        if (s == null || s.isEmpty()) return;
        for (String part : s.split(";")) {
            String[] f = part.split(",");
            if (f.length < 2) continue;
            try {
                int start = Integer.parseInt(f[0]);
                int end = Integer.parseInt(f[1]);
                int flags = f.length > 2 ? Integer.parseInt(f[2]) : 0;
                if (start <= 0 || end < start) continue;
                out.add(new Session(start, end, flags & (FLAG_APPROX | FLAG_PRIVACY)));
            } catch (NumberFormatException ignore) {
            }
        }
    }

    private static void appendSession(StringBuilder b, Session s) {
        if (b.length() > 0) b.append(';');
        b.append(s.start).append(',').append(s.end).append(',').append(s.flags);
    }

    private void writePerson(SharedPreferences.Editor ed, Tracked t) {
        String id = Long.toString(t.uid);
        if (t.startedAt > 0) ed.putInt("t_" + id, t.startedAt); else ed.remove("t_" + id);
        if (t.notify) ed.putBoolean("n_" + id, true); else ed.remove("n_" + id);
        int cutoff = now() - KEEP_SECONDS;
        StringBuilder b = new StringBuilder();
        for (int i = t.sessions.size() - 1; i >= 0; i--) {
            if (t.sessions.get(i).end < cutoff) t.sessions.remove(i);
        }
        for (Session s : t.sessions) appendSession(b, s);
        if (b.length() > 0) ed.putString("s_" + id, b.toString()); else ed.remove("s_" + id);
        if (t.open != null) {
            StringBuilder o = new StringBuilder();
            appendSession(o, t.open);
            ed.putString("o_" + id, o.toString());
        } else {
            ed.remove("o_" + id);
        }
    }

    private static void removePerson(SharedPreferences.Editor ed, long uid) {
        String id = Long.toString(uid);
        ed.remove("t_" + id).remove("n_" + id).remove("s_" + id).remove("o_" + id);
    }

    private void save(Tracked t) {
        if (dead) return;
        SharedPreferences.Editor ed = prefs.edit();
        writePerson(ed, t);
        ed.apply();
    }

    private String formatCoverage() {
        int cutoff = now() - KEEP_SECONDS;
        StringBuilder b = new StringBuilder();
        for (int i = coverage.size() - 1; i >= 0; i--) {
            if (coverage.get(i)[1] < cutoff) coverage.remove(i);
        }
        for (int[] c : coverage) appendSession(b, new Session(c[0], c[1], 0));
        return b.toString();
    }

    private boolean hasTracking() {
        for (int i = 0; i < people.size(); i++) {
            if (people.valueAt(i).startedAt > 0) return true;
        }
        return false;
    }

    private int now() {
        return ConnectionsManager.getInstance(account).getCurrentTime();
    }

    // ---- hooks ----

    /** MessagesController, main thread, for every TL_updateUserStatus: gives exact start and end times. */
    public void onStatus(long uid, TLRPC.UserStatus status) {
        if (!any || status == null) return;
        ensureOwner();
        Tracked t = people.get(uid);
        if (t == null || t.startedAt <= 0) return;
        int now = now();
        boolean ch = closeAcrossGap(t, now);
        if (apply(t, status, now, true) || ch) changed(t);
    }

    /**
     * An open session that outlived what we observed (the ticks stopped, or the connection dropped)
     * ends where observation ended, approx; a later status starts a new one instead of extending it.
     */
    /**
     * The store is keyed by a reusable account slot; if a logout's clear never reached disk (process
     * killed in between, or a downgrade that didn't know this store), the next login here must not
     * inherit it. Checked once the account is signed in, when ticks run.
     */
    private boolean verifyOwner() {
        long self = UserConfig.getInstance(account).getClientUserId();
        if (self == 0) return true;
        ownerChecked = true;
        long owner = prefs.getLong(KEY_OWNER, 0);
        if (owner == self) return true;
        if (owner != 0) {
            FileLog.e("statustrack: slot " + account + " held another account's history, cleared");
            for (int i = 0; i < people.size(); i++) cancelNotification(people.keyAt(i));
            people.clear();
            coverage.clear();
            covStart = covLast = 0;
            any = false;
            anyEntry = false;
            prefs.edit().clear().putLong(KEY_OWNER, self).apply();
            // posted: this can run from a getter inside a draw
            AndroidUtilities.runOnUIThread(this::fireListeners);
            return false;
        }
        prefs.edit().putLong(KEY_OWNER, self).apply();
        return true;
    }

    private boolean closeAcrossGap(Tracked t, int now) {
        if (t.open == null) return false;
        // the last moment we saw anything: the window's last tick, or a status confirming this session
        // (which can come between ticks, so a session opened after the last tick still counts as seen)
        int seenUntil = Math.max(covStart > 0 ? covLast : lastCoverageEnd(), t.open.seen);
        // within a tick gap (or a reconnect blip shorter than one) it is one continuous observation
        if (now - seenUntil <= GAP_SECONDS) return false;
        close(t, Math.max(t.open.start, Math.min(t.open.end, seenUntil)), true);
        return true;
    }

    /** MessagesController.updateTimerProc, stage queue, about once a second while the network is awake. */
    public void onTimerTick() {
        // a tracker built before login took the store unchecked; check it once the account is known,
        // even with nobody tracked (then tick() never runs)
        if (!ownerChecked && !ownerCheckPosted && UserConfig.getInstance(account).getClientUserId() != 0) {
            ownerCheckPosted = true;
            AndroidUtilities.runOnUIThread(() -> {
                ownerCheckPosted = false;
                ensureOwner();
            });
        }
        if (!any) {
            // tracking ended (stopped, logout or a wiped store) without a tick to let the connection sleep again
            if (netHeld) AndroidUtilities.runOnUIThread(this::syncBackground);
            long ms = android.os.SystemClock.elapsedRealtime();
            if (anyEntry && ms - lastPruneMs > 3600_000L) {
                lastPruneMs = ms;
                AndroidUtilities.runOnUIThread(this::prune);
            }
            return;
        }
        long ms = android.os.SystemClock.elapsedRealtime();
        if (ms - lastTickMs < TICK_MS) return;
        lastTickMs = ms;
        AndroidUtilities.runOnUIThread(this::tick);
    }

    /** retention: drops sessions past 30 days, and people left with nothing, while the process runs */
    private void prune() {
        if (dead) return;
        int cutoff = now() - KEEP_SECONDS;
        SharedPreferences.Editor ed = null;
        for (int i = people.size() - 1; i >= 0; i--) {
            Tracked t = people.valueAt(i);
            boolean expired = false;
            for (Session s : t.sessions) {
                if (s.end < cutoff) {
                    expired = true;
                    break;
                }
            }
            if (!expired) continue;
            if (ed == null) ed = prefs.edit();
            writePerson(ed, t);
            if (t.startedAt <= 0 && t.sessions.isEmpty() && t.open == null) {
                // a kept "was online" alert would outlive the record logout cancels it by
                cancelNotification(t.uid);
                removePerson(ed, t.uid);
                people.removeAt(i);
            }
        }
        int covBefore = coverage.size();
        String cov = formatCoverage();
        if (ed != null || coverage.size() != covBefore) {
            if (ed == null) ed = prefs.edit();
            ed.putString("cov", cov);
            ed.apply();
            refreshAnyEntry();
            fireListeners();
        }
    }

    private void tick() {
        if (!any || dead) return;
        if (!verifyOwner()) return;
        int now = now();
        // the window was already open before this tick: an online status the in-memory user now shows
        // arrived while we watched, so it is as live as an update (and alerts like one)
        boolean continuous = covStart > 0 && now - covLast <= GAP_SECONDS;
        long ms = android.os.SystemClock.elapsedRealtime();
        if (ms - lastPruneMs > 3600_000L) {
            lastPruneMs = ms;
            prune();
        }
        // before the window is updated, so an unobserved stretch still shows as one
        boolean gapClosed = false;
        for (int i = 0; i < people.size(); i++) {
            Tracked t = people.valueAt(i);
            if (t.startedAt > 0 && closeAcrossGap(t, now)) {
                save(t);
                gapClosed = true;
            }
        }
        ConnectionsManager cm = ConnectionsManager.getInstance(account);
        int state = cm.getConnectionState();
        boolean connected = state == ConnectionsManager.ConnectionStateConnected || state == ConnectionsManager.ConnectionStateUpdating;
        boolean covChanged = false;
        if (covStart > 0 && now - covLast > GAP_SECONDS) {
            // the ticks stopped (network asleep or process frozen): observation ended at the last tick
            closeCoverage();
            covChanged = true;
        }
        if (connected) {
            if (covStart <= 0) {
                covStart = now;
                covChanged = true;
            }
            covLast = now;
        } else if (covStart > 0) {
            closeCoverage();
            covChanged = true;
        }
        if (covChanged || covStart > 0 && now - covWritten >= HEARTBEAT_WRITE_SECONDS) {
            covWritten = now;
            SharedPreferences.Editor ed = prefs.edit();
            ed.putString("cov", formatCoverage());
            if (covStart > 0) ed.putInt("covStart", covStart).putInt("covLast", covLast);
            else ed.remove("covStart").remove("covLast");
            ed.apply();
        }

        MessagesController mc = MessagesController.getInstance(account);
        boolean notifyUi = covChanged || gapClosed;
        for (int i = 0; i < people.size(); i++) {
            Tracked t = people.valueAt(i);
            if (t.startedAt <= 0) continue;
            boolean ch = false;
            if (connected) {
                // statuses that arrived inside User objects (getStatuses, getDifference, full user) or
                // during a gap are never replayed as updates; the in-memory user has them
                TLRPC.User u = mc.getUser(t.uid);
                if (u != null && u.status != null) {
                    // the online status already cached at Clear history is not a new transition
                    boolean fresh = !(u.status instanceof TLRPC.TL_userStatusOnline) || u.status.expires > clearedExpires.get(t.uid, 0);
                    // a cached offline from before this session began is stale, not its end: when no status push
                    // arrives it sits there while a typing guess opens a session, and used to close that session
                    // at its start (a zero-length "seen online")
                    boolean staleOffline = u.status instanceof TLRPC.TL_userStatusOffline && t.open != null && u.status.expires < t.open.start;
                    if (!staleOffline) ch = apply(t, u.status, now, fresh && continuous && now - t.startedAt > GAP_SECONDS);
                }
                Integer seen = mc.onlinePrivacy.get(t.uid);
                // an entry from before the last session ended (typing just before going offline) is not a new session
                // nor is one from before tracking started
                int lastEnd = Math.max(Math.max(clearedAt.get(t.uid, 0), t.startedAt), t.sessions.isEmpty() ? 0 : t.sessions.get(t.sessions.size() - 1).end);
                if (seen != null && seen > now - PRIVACY_WINDOW - EXPIRE_GRACE && (t.open != null || seen > lastEnd)) {
                    int until = seen + PRIVACY_WINDOW;
                    if (t.open == null) {
                        t.open = new Session(Math.min(seen, now), until, FLAG_APPROX | FLAG_PRIVACY);
                        notifyOnline(t);
                        ch = true;
                    } else if (until > t.open.end && (t.open.flags & FLAG_PRIVACY) != 0) {
                        t.open.end = until;
                        t.open.seen = Math.max(t.open.seen, Math.min(seen, now));
                        ch = true;
                    }
                }
            }
            if (t.open != null && t.open.end + expireGrace(t) < now) {
                close(t, t.open.end, true);
                ch = true;
            }
            if (ch) {
                save(t);
                notifyUi = true;
            }
            // the history screen shows the open session's length up to now
            if (t.open != null) notifyUi = true;
        }
        if (connected) maybePoll(mc);
        syncBackground();
        if (notifyUi) fireListeners();
    }

    /**
     * Active tracking, for every tracked person on every account. Forced on by the same test AyuGhostUtils
     * uses to withhold online packets, which is what stops the pushes.
     */
    static boolean isActive() {
        return isActiveForced() || xyz.nextalone.nagram.NaConfig.INSTANCE.getStatusTrackActive().Bool();
    }

    static boolean isActiveForced() {
        return !tw.nekomimi.nekogram.NekoConfig.sendOnlinePackets.Bool() || com.dazewell.gram.ghosthold.GhostHoldController.isGhostOffPending();
    }

    private boolean hasTrackedContact(MessagesController mc) {
        for (int i = 0; i < people.size(); i++) {
            Tracked t = people.valueAt(i);
            TLRPC.User u = t.startedAt > 0 ? mc.getUser(t.uid) : null;
            if (u != null && u.contact) return true;
        }
        return false;
    }

    /**
     * Main thread. Background tracking: whenever this account polls (active tracking and a tracked contact),
     * hold a ConnectionsManager resume reference so tgnet doesn't sleep when DwellGram leaves the screen, and
     * keep {@link StatusTrackService} running so the process isn't frozen. The hold is the same counter
     * LaunchActivity's pause and resume move, so it only keeps the network from pausing; it sends nothing,
     * and Ghost Mode still forces every updateStatus offline.
     */
    void syncBackground() {
        boolean want = !dead && any && isActive() && hasTrackedContact(MessagesController.getInstance(account));
        if (want != netHeld) {
            netHeld = want;
            ConnectionsManager cm = ConnectionsManager.getInstance(account);
            cm.setAppPaused(!want, false);
            // the counter is shared, so a ref someone else took too few of may have been ours: give a visible
            // account its foreground ref back rather than pause the screen the user is looking at
            if (!want && account == UserConfig.selectedAccount && !ApplicationLoader.mainInterfacePaused && cm.getPauseTime() != 0) {
                cm.setAppPaused(false, false);
            }
        } else if (want && ConnectionsManager.getInstance(account).getPauseTime() != 0) {
            // paused with our ref held means someone released it: LaunchActivity.switchToAccount from a paused
            // activity (a notification tap) drops one more than it took. Take it back so tracking keeps running.
            ConnectionsManager.getInstance(account).setAppPaused(false, false);
        }
        StatusTrackService.update(account, want);
    }

    /**
     * Any thread (ConnectionsManager.sendRequestInternal). The resume ref held for tracking lets this account's
     * status timer think it is on screen while another account is selected; it must not report it online.
     * The Ayu Mode row's user-tapped pulse is left alone, as Ghost Mode leaves it.
     */
    /** bumped on every Active tracking switch, so an answer from before an off-then-on is still dropped */
    private static volatile int activeGen;

    /** Main thread, from the Active tracking switch. */
    static void onActiveToggled() {
        activeGen++;
    }

    /** Any thread. Whether only the tracker keeps this account's network awake: it is not the one on screen. */
    public static boolean holdsUnselected(int account) {
        StatusTrackController c = instances.get(account);
        return c != null && c.netHeld && account != UserConfig.selectedAccount;
    }

    public static void keepOffline(int account, org.telegram.tgnet.TLObject req) {
        if (!holdsUnselected(account)) return;
        if (req instanceof org.telegram.tgnet.tl.TL_account.updateStatus u && !u.offline
                && !(req instanceof com.dazewell.gram.ownlastseen.StatusRefresh.OnlinePulse)) {
            u.offline = true;
        }
    }

    /** Main thread. Contacts only: getStatuses returns nothing for anyone else. */
    private void maybePoll(MessagesController mc) {
        if (!isActive()) return;
        long ms = android.os.SystemClock.elapsedRealtime();
        if (lastPollMs != 0 && ms - lastPollMs < POLL_MS) return;
        if (!hasTrackedContact(mc)) return;
        ConnectionsManager cm = ConnectionsManager.getInstance(account);
        // a tick queued just before tgnet paused must not open a connection; the same guard updateTimerProc uses
        if (cm.getPauseTime() != 0) return;
        lastPollMs = ms;
        int gen = pollGen;
        int active = activeGen;
        int sentAt = now();
        cm.sendRequest(new TLRPC.TL_contacts_getStatuses(), (response, error) -> {
            if (!(response instanceof org.telegram.tgnet.Vector)) return;
            ArrayList<Object> list = ((org.telegram.tgnet.Vector) response).objects;
            AndroidUtilities.runOnUIThread(() -> onPolled(list, gen, sentAt, active));
        });
    }

    private void onPolled(ArrayList<Object> list, int gen, int sentAt, int active) {
        // a logout (or a rebuilt slot) since the request: these statuses belong to nobody here now; a tracking
        // start or stop since then: they were read before it, so they must not open (and alert) the new interval
        // Active tracking turned off since the request: the user stopped polling, so its answer must not record
        if (dead || instances.get(account) != this || !any || gen != pollGen || !isActive() || active != activeGen) {
            return;
        }
        MessagesController mc = MessagesController.getInstance(account);
        int now = now();
        boolean notifyUi = false;
        for (Object o : list) {
            if (!(o instanceof TLRPC.TL_contactStatus)) continue;
            TLRPC.TL_contactStatus cs = (TLRPC.TL_contactStatus) o;
            Tracked t = people.get(cs.user_id);
            if (t == null || t.startedAt <= 0 || cs.status == null) continue;
            TLRPC.UserStatus st = cs.status;
            // the same placeholder expiries ContactsController.reloadContactsStatuses gives these, for the UI's sorting
            if (st instanceof TLRPC.TL_userStatusRecently) st.expires = st.by_me ? -1000 : -100;
            else if (st instanceof TLRPC.TL_userStatusLastWeek) st.expires = st.by_me ? -1001 : -101;
            else if (st instanceof TLRPC.TL_userStatusLastMonth) st.expires = st.by_me ? -1002 : -102;
            TLRPC.User u = mc.getUser(cs.user_id);
            // a push that saw them go offline after this request left is newer: this snapshot must not reopen
            // (and re-alert) a session that already ended
            if (u != null && u.status instanceof TLRPC.TL_userStatusOffline && u.status.expires >= sentAt
                    && !(st instanceof TLRPC.TL_userStatusOffline)) continue;
            // both offline: keep whichever went offline later
            if (u != null && u.status instanceof TLRPC.TL_userStatusOffline && st instanceof TLRPC.TL_userStatusOffline
                    && u.status.expires > st.expires) continue;
            if (u != null) u.status = st;
            boolean ch = closeAcrossGap(t, now);
            Session before = t.open;
            // not live: an online seen here began up to a minute ago (approx), and an offline older than the
            // open session's start is stale rather than its end
            if (apply(t, st, now, false)) ch = true;
            // a new session alerts, including one that replaced an expired session inside apply
            if (t.open != null && t.open != before && st.expires > clearedExpires.get(t.uid, 0)) notifyOnline(t);
            if (ch) {
                save(t);
                notifyUi = true;
            }
        }
        if (notifyUi) {
            refreshAnyEntry();
            fireListeners();
        }
        org.telegram.messenger.NotificationCenter.getInstance(account).postNotificationName(org.telegram.messenger.NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_STATUS);
    }

    private void closeCoverage() {
        if (covStart > 0 && covLast >= covStart) {
            int[] last = coverage.isEmpty() ? null : coverage.get(coverage.size() - 1);
            if (last != null && covStart - last[1] <= GAP_SECONDS) {
                last[1] = Math.max(last[1], covLast);
            } else {
                coverage.add(new int[]{covStart, covLast});
            }
        }
        covStart = 0;
        covLast = 0;
    }

    /**
     * How long past its expiry an open session waits for a refresh. Without pushes the next refresh is the
     * next poll, up to a minute away, and an online status often expires sooner, so a 10 s grace split one
     * online stretch into a run of short "seen online" rows. A typing guess (FLAG_PRIVACY) has no poll behind it.
     */
    private int expireGrace(Tracked t) {
        // only a contact is polled; anyone else gets no refresh to wait for
        TLRPC.User u = MessagesController.getInstance(account).getUser(t.uid);
        boolean polled = isActive() && u != null && u.contact;
        return (t.open.flags & FLAG_PRIVACY) == 0 && polled ? (int) (POLL_MS / 1000) + EXPIRE_GRACE : EXPIRE_GRACE;
    }

    /** @return whether the person's state changed */
    private boolean apply(Tracked t, TLRPC.UserStatus status, int now, boolean live) {
        if (status instanceof TLRPC.TL_userStatusOnline) {
            int expires = status.expires;
            if (expires <= now) return false;
            boolean split = false;
            if (t.open != null && t.open.end + expireGrace(t) < now) {
                // it expired unrefreshed (we weren't watching): that session ended, this is a new one
                close(t, t.open.end, true);
                split = true;
            }
            if (t.open == null) {
                // the in-memory user only tells us they are online now, not since when
                t.open = new Session(now, expires, live && !split ? 0 : FLAG_APPROX);
                if (live) notifyOnline(t);
                return true;
            }
            boolean ch = false;
            t.open.seen = Math.max(t.open.seen, now);
            if ((t.open.flags & FLAG_PRIVACY) != 0) {
                t.open.flags &= ~FLAG_PRIVACY;
                ch = true;
            }
            if (expires > t.open.end) {
                t.open.end = expires;
                ch = true;
            }
            return ch;
        } else if (status instanceof TLRPC.TL_userStatusOffline) {
            if (t.open == null) return false;
            int wasOnline = status.expires;
            if (wasOnline <= 0) return false;
            // an older offline in memory than this session's start is stale, not its end
            if (!live && wasOnline < t.open.start) return false;
            close(t, Math.max(t.open.start, Math.min(wasOnline, now)), false);
            return true;
        } else {
            // recently / last week / last month / empty: no exact end, and an onlinePrivacy session
            // is left to expire on its own or the next tick would reopen and split it
            if (t.open == null || (t.open.flags & FLAG_PRIVACY) != 0) return false;
            close(t, now, true);
            return true;
        }
    }

    private void close(Tracked t, int end, boolean approx) {
        Session s = t.open;
        t.open = null;
        s.end = Math.max(s.start, end);
        if (approx) s.flags |= FLAG_APPROX;
        s.flags &= ~FLAG_PRIVACY;
        t.sessions.add(s);
        // a short session (a night check) used to vanish with its alert before anyone looked; say it happened
        if (t.alerted && t.notify && isShowing(t.uid)) postOnline(t, s, false);
        else cancelNotification(t.uid);
        t.alerted = false;
    }

    private void changed(Tracked t) {
        save(t);
        refreshAnyEntry();
        fireListeners();
    }

    // ---- notification ----

    private void notifyOnline(Tracked t) {
        if (!t.notify) return;
        t.alerted = true;
        postOnline(t, null, true);
    }

    /** ended null: "is online", with sound; else the same alert rewritten silently to the session's times */
    private void postOnline(Tracked t, Session ended, boolean alert) {
        try {
            Context ctx = ApplicationLoader.applicationContext;
            ensureChannel(ctx);
            TLRPC.User user = MessagesController.getInstance(account).getUser(t.uid);
            String name = user != null ? UserObject.getUserName(user) : Long.toString(t.uid);
            // the same preview policy as message notifications while the passcode is up
            boolean waitingForPasscode = AndroidUtilities.needShowPasscode() || org.telegram.messenger.SharedConfig.isWaitingForPasscodeEnter;
            String text = ended == null ? LocaleController.getString(R.string.StatusTrackIsOnline)
                    : LocaleController.formatString(R.string.StatusTrackWasOnline,
                    LocaleController.getInstance().getFormatterDay().format(ended.start * 1000L),
                    LocaleController.getInstance().getFormatterDay().format(ended.end * 1000L));
            if (waitingForPasscode && !xyz.nextalone.nagram.NaConfig.INSTANCE.getShowNotificationPreviewWhenLocked().Bool()) {
                name = LocaleController.getString(R.string.NotificationHiddenName);
                text = LocaleController.getString(R.string.StatusTrackHiddenText);
            }
            // the online history, not the chat: opening the chat would read its unread messages
            Intent intent = new Intent(ctx, LaunchActivity.class);
            intent.setAction(ACTION_OPEN);
            // extras don't make PendingIntents distinct; the data does, one per account and person
            intent.setData(android.net.Uri.parse("dwellgram-statustrack://" + account + "/" + t.uid));
            intent.putExtra("userId", t.uid);
            intent.putExtra("currentAccount", account);
            intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(ctx, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL_ID)
                    .setContentTitle(name)
                    .setContentText(text)
                    .setSmallIcon(NotificationsController.getInstance(account).getNotificationIconResId())
                    .setColor(tw.nekomimi.nekogram.NekoXConfig.getNotificationColor())
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .setCategory(NotificationCompat.CATEGORY_STATUS)
                    .setWhen(ended == null ? System.currentTimeMillis() : ended.start * 1000L)
                    .setSilent(!alert);
            NotificationManagerCompat.from(ctx).notify(notificationTag(t.uid), NOTIFICATION_ID, b.build());
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    /** whether the alert is still in the shade; a swiped-away one must not come back */
    private boolean isShowing(long uid) {
        try {
            NotificationManager nm = (NotificationManager) ApplicationLoader.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return false;
            String tag = notificationTag(uid);
            for (android.service.notification.StatusBarNotification n : nm.getActiveNotifications()) {
                if (n.getId() == NOTIFICATION_ID && tag.equals(n.getTag())) return true;
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return false;
    }

    private void cancelNotification(long uid) {
        try {
            NotificationManagerCompat.from(ApplicationLoader.applicationContext).cancel(notificationTag(uid), NOTIFICATION_ID);
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    private String notificationTag(long uid) {
        return "statustrack_" + account + "_" + uid;
    }

    /** One app-wide channel; sound and importance are the user's to change in Android's settings. */
    /** LaunchActivity's intent action for the "is online" alert; handled by {@link #openFromIntent} */
    public static final String ACTION_OPEN = "com.dazewell.gram.statustrack.OPEN";

    /**
     * LaunchActivity.handleIntent, main thread, after it has switched to the intent's account and passed the
     * passcode. Opens only the online history: no chat, no read, no dialog list change.
     */
    public static void openFromIntent(LaunchActivity activity, Intent intent) {
        long uid = intent.getLongExtra("userId", 0);
        // a refused switch (inactive slot) leaves another account selected: never show its history for this uid
        if (uid == 0 || intent.getIntExtra("currentAccount", -1) != UserConfig.selectedAccount) return;
        // the launcher activity is exported: open only someone this account tracks or has history for, as the
        // genuine alert always is, never a fresh start page for whoever a caller names
        StatusTrackController c = getInstance(UserConfig.selectedAccount);
        if (!c.isTracking(uid) && !c.hasEntry(uid)) return;
        // built now, while the intent's account is selected: the fragment binds its account at construction
        StatusTrackActivity fragment = new StatusTrackActivity(uid);
        // after handleIntent has finished building the stack, or the history would sit under the restored screens
        AndroidUtilities.runOnUIThread(() -> present(activity, fragment, 0));
    }

    /**
     * presentFragment refuses during a transition; the alert is already gone, so wait it out briefly. Only the
     * transition is retried: a false return can also mean the tablet delegate presented it elsewhere.
     */
    private static void present(LaunchActivity activity, StatusTrackActivity fragment, int tries) {
        // another alert switched accounts while this one waited: its history must not land in that stack
        if (activity.isFinishing() || fragment.getCurrentAccount() != UserConfig.selectedAccount) return;
        // a tablet presents it in the layers layout instead, so that one's transition counts too
        org.telegram.ui.ActionBar.INavigationLayout layers = activity.getLayersActionBarLayout();
        if (tries < 5 && (activity.getActionBarLayout().checkTransitionAnimation() || layers != null && layers.checkTransitionAnimation())) {
            AndroidUtilities.runOnUIThread(() -> present(activity, fragment, tries + 1), 300);
            return;
        }
        activity.presentFragment(fragment);
    }

    static String ensureChannel(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
            try {
                nm.createNotificationChannel(new NotificationChannel(CHANNEL_ID, LocaleController.getString(R.string.StatusTrackChannel), NotificationManager.IMPORTANCE_DEFAULT));
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
        return CHANNEL_ID;
    }

    // ---- UI surface (main thread) ----

    public void addListener(Runnable r) {
        if (!listeners.contains(r)) listeners.add(r);
    }

    public void removeListener(Runnable r) {
        listeners.remove(r);
    }

    private void fireListeners() {
        for (Runnable r : new ArrayList<>(listeners)) r.run();
    }

    /** main thread; every read below calls it, so no history is shown before the owner is checked */
    private void ensureOwner() {
        if (!ownerChecked && !dead) verifyOwner();
    }

    public boolean isTracking(long uid) {
        ensureOwner();
        Tracked t = people.get(uid);
        return t != null && t.startedAt > 0;
    }

    /** tracking, or history kept from earlier tracking */
    public boolean hasEntry(long uid) {
        ensureOwner();
        return people.get(uid) != null;
    }

    public boolean isNotify(long uid) {
        ensureOwner();
        Tracked t = people.get(uid);
        return t != null && t.notify;
    }

    public int getStartedAt(long uid) {
        ensureOwner();
        Tracked t = people.get(uid);
        return t == null ? 0 : t.startedAt;
    }

    public void setTracking(long uid, boolean on) {
        if (dead) return;
        pollGen++;
        Tracked t = people.get(uid);
        if (on) {
            // claims the store for this account, or wipes another account's first, before anything is written
            if (!verifyOwner()) t = null;
            if (t == null) {
                t = new Tracked(uid);
                people.put(uid, t);
            }
            if (t.startedAt > 0) return;
            t.startedAt = now();
            any = true;
            lastTickMs = NEVER;
            TLRPC.User u = MessagesController.getInstance(account).getUser(uid);
            if (u != null && u.status != null) apply(t, u.status, now(), false);
        } else {
            if (t == null || t.startedAt <= 0) return;
            if (t.open != null) close(t, now(), true);
            t.startedAt = 0;
            any = hasTracking();
        }
        changed(t);
        // while the screen is up, so the service may start
        syncBackground();
    }

    public void setNotify(long uid, boolean on) {
        ensureOwner();
        Tracked t = people.get(uid);
        if (t == null || t.notify == on) return;
        t.notify = on;
        if (!on) cancelNotification(uid);
        changed(t);
    }

    public void clearHistory(long uid) {
        ensureOwner();
        Tracked t = people.get(uid);
        if (t == null) return;
        t.sessions.clear();
        t.open = null;
        clearedAt.put(uid, now());
        TLRPC.User u = MessagesController.getInstance(account).getUser(uid);
        if (u != null && u.status instanceof TLRPC.TL_userStatusOnline) clearedExpires.put(uid, u.status.expires);
        cancelNotification(uid);
        // a poll already in flight read the history the user just deleted: it must not refill it
        pollGen++;
        if (t.startedAt <= 0) {
            people.remove(uid);
            refreshAnyEntry();
            if (!dead) {
                SharedPreferences.Editor ed = prefs.edit();
                removePerson(ed, uid);
                ed.apply();
            }
            fireListeners();
        } else {
            changed(t);
        }
    }

    /** Closed sessions oldest first, plus the open one last (its end is the expiry; show it as "now"). */
    public ArrayList<Session> getSessions(long uid) {
        ensureOwner();
        ArrayList<Session> out = new ArrayList<>();
        Tracked t = people.get(uid);
        if (t == null) return out;
        int cutoff = now() - KEEP_SECONDS;
        for (Session s : t.sessions) {
            if (s.end >= cutoff) out.add(new Session(s.start, s.end, s.flags));
        }
        return out;
    }

    public Session getOpen(long uid) {
        ensureOwner();
        Tracked t = people.get(uid);
        return t == null || t.open == null ? null : new Session(t.open.start, t.open.end, t.open.flags);
    }

    /** Observed intervals, oldest first, the current one ending now. */
    public ArrayList<int[]> getCoverage() {
        ensureOwner();
        ArrayList<int[]> out = new ArrayList<>();
        for (int[] c : coverage) out.add(new int[]{c[0], c[1]});
        if (covStart > 0) {
            int now = now();
            // a stale heartbeat means the ticks stopped: observation ended there, not now
            out.add(new int[]{covStart, now - covLast > GAP_SECONDS ? covLast : Math.max(covLast, now)});
        }
        return out;
    }

    public int getNow() {
        return now();
    }
}
