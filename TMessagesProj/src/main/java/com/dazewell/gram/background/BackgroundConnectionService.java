package com.dazewell.gram.background;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;

import com.dazewell.gram.eventschedule.EventScheduleBackground;
import com.dazewell.gram.selfdestruct.SelfDestructController;
import com.dazewell.gram.statustrack.StatusTrackController;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;

/**
 * A foreground service that keeps the process running while any account holds a {@link BackgroundConnection}.
 * The connection itself is held awake there; this only stops Android from freezing or killing the process once
 * DwellGram leaves the screen.
 *
 * Threading: all state here is main thread only.
 */
public class BackgroundConnectionService extends Service {

    // one channel per feature, so hiding one feature's notification doesn't hide the other's
    private static final String CHANNEL_STATUS = "nax_status_track_bg";
    private static final String CHANNEL_TRIGGERS = "nax_triggers_bg";
    private static final int NOTIFICATION_ID = 0x53540002;

    private static boolean running;
    /** the created service; null until onCreate and once it was told to stop */
    private static BackgroundConnectionService instance;
    /** a sticky restart is waiting for contacts to load, so "nothing wanted" must not stop it yet */
    private static boolean restoring;
    private static final int RESTORE_TRIES = 15;
    private static final long RESTORE_STEP_MS = 2000;
    /** the first start in this process has been through onStartCommand */
    private static boolean started;
    private boolean destroyed;
    /** startForeground went through, so the notification is the service's own and goes away with it */
    private boolean foreground;
    private String shownChannel;

    /** Main thread. Starts the service when the first account needs it and stops it after the last. */
    static void update() {
        Context ctx = ApplicationLoader.applicationContext;
        boolean any = BackgroundConnection.all() != 0;
        try {
            if (any && !running) {
                // only allowed while DwellGram is in the foreground on Android 12+; a refused start is retried
                // by the next tick, so it lands as soon as the app is opened
                androidx.core.content.ContextCompat.startForegroundService(ctx, new Intent(ctx, BackgroundConnectionService.class));
                running = true;
            } else if (!any && running && !restoring && instance != null) {
                // not created yet: stopping it before startForeground crashes the app, so onStartCommand does it
                instance = null;
                running = false;
                ctx.stopService(new Intent(ctx, BackgroundConnectionService.class));
            } else if (any && instance != null && instance.foreground && !channel().equals(instance.shownChannel)) {
                NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                nm.notify(NOTIFICATION_ID, instance.buildNotification());
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    private static String channel() {
        int all = BackgroundConnection.all();
        // nothing held yet is a sticky restart: only triggers can be told apart before contacts load
        boolean triggers = all != 0 ? (all & BackgroundConnection.STATUS) == 0 : EventScheduleBackground.anyArmed() || SelfDestructController.anyArmed();
        return triggers ? CHANNEL_TRIGGERS : CHANNEL_STATUS;
    }

    private Notification buildNotification() {
        shownChannel = channel();
        boolean triggers = CHANNEL_TRIGGERS.equals(shownChannel);
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && nm.getNotificationChannel(shownChannel) == null) {
            nm.createNotificationChannel(new NotificationChannel(shownChannel, LocaleController.getString(triggers ? R.string.EventScheduleBackgroundChannel : R.string.StatusTrackBackgroundChannel), NotificationManager.IMPORTANCE_MIN));
        }
        // a tap opens this channel's own settings, where it can be turned off; the service keeps running
        Intent intent = new Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName())
                .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, shownChannel)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new NotificationCompat.Builder(this, shownChannel)
                .setContentTitle(LocaleController.getString(triggers ? R.string.EventScheduleBackgroundTitle : R.string.StatusTrackBackgroundTitle))
                .setContentText(LocaleController.getString(triggers ? R.string.EventScheduleBackgroundText : R.string.StatusTrackBackgroundText))
                .setSmallIcon(NotificationsController.getInstance(UserConfig.selectedAccount).getNotificationIconResId())
                .setOngoing(true)
                .setShowWhen(false)
                .setSilent(true)
                .setContentIntent(pi)
                .build();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        // before any posted update() can run: a second startForegroundService here would need its own startForeground
        running = true;
        ApplicationLoader.postInitApplication();
        try {
            Notification n = buildNotification();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING);
            } else {
                startForeground(NOTIFICATION_ID, n);
            }
            foreground = true;
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    /**
     * After a cold start contacts load from storage asynchronously, so "has a tracked contact" is false for a
     * while; stopping at once would end background tracking until the app is next opened, since Android 12+
     * refuses a background restart. So keep asking for a short while before giving up. Triggers are known at
     * once, but must not end the wait: if they cleared first, the service would stop before tracking is back.
     */
    private void restore(int attempt) {
        if (destroyed) return;
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!UserConfig.getInstance(a).isClientActivated()) continue;
            StatusTrackController.getInstance(a).syncBackground();
            EventScheduleBackground.sync(a);
            SelfDestructController.sync(a);
        }
        if ((BackgroundConnection.all() & BackgroundConnection.STATUS) == 0 && attempt < RESTORE_TRIES) {
            AndroidUtilities.runOnUIThread(() -> restore(attempt + 1), RESTORE_STEP_MS);
            return;
        }
        restoring = false;
        update();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // no intent: Android restarted the sticky service after killing the process. A trigger can also start it
        // first in a process a push brought up, with contacts just as missing
        boolean cold = intent == null || !started && ApplicationLoader.mainInterfacePaused;
        started = true;
        if (cold && !restoring && instance == this) {
            restoring = true;
            AndroidUtilities.runOnUIThread(() -> restore(0));
        }
        // released between the start request and now
        if (!restoring) update();
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        // a newer start may already own the flags
        if (instance == this) {
            instance = null;
            running = false;
            restoring = false;
        }
        super.onDestroy();
    }
}
