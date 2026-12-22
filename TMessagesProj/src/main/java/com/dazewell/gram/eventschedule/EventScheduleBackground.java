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
    /** elapsedRealtime deadlines, one per reason, so one ending never cuts another */
    private static long sendUntilMs, matchUntilMs, cancelUntilMs, followUpUntilMs;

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
        com.dazewell.gram.selfdestruct.SelfDestructController.onTimerTick(account); // the same clock, without a second hook upstream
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
        sendUntilMs = Math.max(sendUntilMs, SystemClock.elapsedRealtime() + waitMs + SEND_MARGIN_MS);
        apply();
    }

    /** Main thread. A follow-up's message is to be moved in this long. */
    static void awakeForCancel(long waitMs) {
        cancelUntilMs = Math.max(cancelUntilMs, SystemClock.elapsedRealtime() + waitMs + SEND_MARGIN_MS);
        apply();
    }

    /** Main thread. */
    static void awakeForMatch() {
        matchUntilMs = SystemClock.elapsedRealtime() + MATCH_MS;
        apply();
    }

    /**
     * Main thread. No send is due any more, for any account. Stays up long enough for the offline packet that follows a
     * send (BackgroundSendOffline).
     */
    static void settle() {
        if (sendUntilMs <= SystemClock.elapsedRealtime()) return;
        sendUntilMs = 0;
        awakeForMatch();
    }

    /** Main thread, every few seconds. Until the date of the follow-ups that are close, 0 when none is. */
    static void holdForFollowUp(long ms) {
        long until = ms <= 0 ? 0 : SystemClock.elapsedRealtime() + ms;
        // server time is in whole seconds, so the same date moves a little on every call
        if (until == followUpUntilMs || until != 0 && Math.abs(until - followUpUntilMs) < 2000) return;
        followUpUntilMs = until;
        apply();
    }

    private static void apply() {
        long left = Math.max(Math.max(sendUntilMs, matchUntilMs), Math.max(cancelUntilMs, followUpUntilMs)) - SystemClock.elapsedRealtime();
        try {
            if (left <= 0) {
                if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
                return;
            }
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) ApplicationLoader.applicationContext.getSystemService(Context.POWER_SERVICE);
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "telegram:event_schedule_lock");
                wakeLock.setReferenceCounted(false);
            }
            // a second acquire replaces the first one's timeout
            wakeLock.acquire(left);
        } catch (Exception e) {
            FileLog.e(e);
        }
    }
}
