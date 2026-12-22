package com.dazewell.gram.eventschedule;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.UserConfig;

/**
 * Wakes the phone for a follow-up's last check, and starts the app for armed triggers after a reboot or an update,
 * which drop both the process and its alarms.
 */
public class EventScheduleWakeReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            EventScheduleStore.ensureLoaded(a);
        }
        if (!EventScheduleBackground.anyArmed()) return;
        ApplicationLoader.postInitApplication();
        EventScheduleFollowUp.onAlarm();
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!EventScheduleStore.hasAny(a)) continue;
            EventScheduleController.ensureWarm(a);
            EventScheduleBackground.sync(a);
        }
    }
}
