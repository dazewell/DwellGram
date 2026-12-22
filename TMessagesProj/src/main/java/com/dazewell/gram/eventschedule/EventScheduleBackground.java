package com.dazewell.gram.eventschedule;

import android.content.Context;
import android.os.PowerManager;
import android.os.SystemClock;

import com.dazewell.gram.background.BackgroundConnection;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.UserConfig;

/**
 * Lets triggers fire with DwellGram off screen. While an account has an armed trigger it holds a
 * {@link BackgroundConnection}, so the message that should fire it is received. While a send is due, a wake lock
 * keeps the CPU up: the delay runs on a Handler, whose clock stops while the phone sleeps (issue 265).
 */
public final class EventScheduleBackground {

    private static final long TICK_MS = 5000;
    /** on top of a known wait, for the send request and its answer */
    private static final long SEND_MARGIN_MS = 60_000;
    /** from an incoming message to its match, which may cross to a background queue and back */
    private static final long MATCH_MS = 10_000;

    /** stage queue only */
    private static final long[] lastTickMs = new long[UserConfig.MAX_ACCOUNT_COUNT];
    /** main thread only */
    private static PowerManager.WakeLock wakeLock;
    private static long awakeUntilMs;
    /** a follow-up's last check is this close; a send finishing must not cut it */
    private static long followUpUntilMs;

    private EventScheduleBackground() {}

    /** Main thread. */
    public static void sync(int account) {
        BackgroundConnection.set(account, BackgroundConnection.TRIGGERS, EventScheduleStore.hasLive(account));
        EventScheduleFollowUp.sync(account);
    }

    /** Any thread. */
    static void requestSync(int account) {
        AndroidUtilities.runOnUIThread(() -> sync(account));
    }

    /**
     * MessagesController.updateTimerProc, stage queue, about once a second while the network is awake. Lets go of
     * triggers whose time has passed, and retries a service start Android refused in the background.
     */
    public static void onTimerTick(int account) {
        if (!EventScheduleStore.hasAny(account) && !BackgroundConnection.holds(account, BackgroundConnection.TRIGGERS)) return;
        long now = SystemClock.elapsedRealtime();
        if (lastTickMs[account] != 0 && now - lastTickMs[account] < TICK_MS) return;
        lastTickMs[account] = now;
        requestSync(account);
    }

    /** Any thread. */
    public static boolean anyArmed() {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (EventScheduleStore.hasAny(a)) return true;
        }
        return false;
    }

    /** Main thread. A send is due in this long. */
    static void awakeForSend(long waitMs) {
        extend(waitMs + SEND_MARGIN_MS);
    }

    /** Main thread. */
    static void awakeForMatch() {
        extend(MATCH_MS);
    }

    /**
     * Main thread. No send is due any more, for any account. Stays up long enough for a match still being checked and
     * for the offline packet that follows a send (BackgroundSendOffline).
     */
    static void settle() {
        if (awakeUntilMs <= SystemClock.elapsedRealtime()) return;
        awakeUntilMs = followUpUntilMs;
        extend(MATCH_MS);
    }

    /** Main thread. Until the date of the nearest follow-ups, 0 when none is close. */
    static void holdForFollowUp(long ms) {
        if (ms <= 0) {
            followUpUntilMs = 0;
            return;
        }
        long until = SystemClock.elapsedRealtime() + ms;
        // called every few seconds; only a date further out needs a new acquire
        if (until > followUpUntilMs + 2000) extend(ms);
        followUpUntilMs = until;
    }

    private static void extend(long ms) {
        // a second acquire replaces the first one's timeout, so a short wait must not cut a longer one
        long now = SystemClock.elapsedRealtime();
        awakeUntilMs = Math.max(awakeUntilMs, now + ms);
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) ApplicationLoader.applicationContext.getSystemService(Context.POWER_SERVICE);
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "telegram:event_schedule_lock");
                wakeLock.setReferenceCounted(false);
            }
            wakeLock.acquire(awakeUntilMs - now);
        } catch (Exception e) {
            FileLog.e(e);
        }
    }
}
