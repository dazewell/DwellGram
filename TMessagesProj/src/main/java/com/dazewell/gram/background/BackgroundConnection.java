package com.dazewell.gram.background;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;

import java.util.concurrent.atomic.AtomicIntegerArray;

/**
 * Keeps an account's connection awake while DwellGram is off screen, for as long as any feature needs it. Each
 * account takes one ConnectionsManager resume reference however many reasons it has. That is the same counter
 * LaunchActivity's pause and resume move, so the hold only keeps the network from pausing; it sends nothing, and
 * Ghost Mode still forces every updateStatus offline. {@link BackgroundConnectionService} keeps the process alive.
 */
public final class BackgroundConnection {

    /** #status-track: active tracking with a tracked contact */
    public static final int STATUS = 1;
    /** #eventschedule: an armed message trigger */
    public static final int TRIGGERS = 2;
    /** #self-destruct: a message armed for a reaction or a reply, or one being deleted or replaced */
    public static final int SELF_DESTRUCT = 4;

    /** written on the main thread only, read from any */
    private static final AtomicIntegerArray reasons = new AtomicIntegerArray(UserConfig.MAX_ACCOUNT_COUNT);

    private BackgroundConnection() {}

    /** Main thread. Call it again while still wanted: that also takes back a lost reference and retries the service. */
    public static void set(int account, int reason, boolean want) {
        int was = reasons.get(account);
        int now = want ? was | reason : was & ~reason;
        // on release, only once paused: until then holdsUnselected must keep the account from reading as on screen
        if (now != 0) reasons.set(account, now);
        ConnectionsManager cm = ConnectionsManager.getInstance(account);
        if ((was != 0) != (now != 0)) {
            cm.setAppPaused(now == 0, false);
            reasons.set(account, now);
            // the counter is shared, so a ref someone else took too few of may have been ours: give a visible
            // account its foreground ref back rather than pause the screen the user is looking at
            if (now == 0 && account == UserConfig.selectedAccount && !ApplicationLoader.mainInterfacePaused && cm.getPauseTime() != 0) {
                cm.setAppPaused(false, false);
            }
        } else if (now != 0 && cm.getPauseTime() != 0) {
            // paused with our ref held means someone released it: LaunchActivity.switchToAccount from a paused
            // activity (a notification tap) drops one more than it took. Take it back so the hold keeps working.
            cm.setAppPaused(false, false);
        }
        BackgroundConnectionService.update();
    }

    /** Any thread. */
    public static boolean holds(int account, int reason) {
        return (reasons.get(account) & reason) != 0;
    }

    /** Any thread. Whether only a hold keeps this account's network awake: it is not the one on screen. */
    public static boolean holdsUnselected(int account) {
        return reasons.get(account) != 0 && account != UserConfig.selectedAccount;
    }

    /** Any thread. Every reason held by any account. */
    static int all() {
        int all = 0;
        for (int a = 0; a < reasons.length(); a++) all |= reasons.get(a);
        return all;
    }
}
