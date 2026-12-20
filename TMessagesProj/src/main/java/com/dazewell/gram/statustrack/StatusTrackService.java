package com.dazewell.gram.statustrack;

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

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;

/**
 * Background tracking (#status-track): a foreground service that keeps the process running while any account
 * has active tracking with a tracked contact. The connection itself is held awake by
 * {@link StatusTrackController} (a ConnectionsManager resume reference); this only stops Android from freezing
 * or killing the process once DwellGram leaves the screen.
 *
 * Threading: {@link #update} runs on the main thread only.
 */
public class StatusTrackService extends Service {

    private static final String CHANNEL_ID = "nax_status_track_bg";
    private static final int NOTIFICATION_ID = 0x53540002;

    /** main thread only: which accounts want the service */
    private static final boolean[] wanted = new boolean[UserConfig.MAX_ACCOUNT_COUNT];
    private static boolean running;
    /** main thread: a sticky restart is waiting for contacts to load, so a "not wanted" must not stop it yet */
    private static boolean restoring;
    private static final int RESTORE_TRIES = 15;
    private static final long RESTORE_STEP_MS = 2000;
    private boolean destroyed;

    /** Main thread. Starts the service when the first account wants it and stops it after the last. */
    static void update(int account, boolean want) {
        wanted[account] = want;
        Context ctx = ApplicationLoader.applicationContext;
        boolean any = anyWanted();
        try {
            if (any && !running) {
                // only allowed while DwellGram is in the foreground on Android 12+; a refused start is retried
                // by the next tick, so it lands as soon as the app is opened
                androidx.core.content.ContextCompat.startForegroundService(ctx, new Intent(ctx, StatusTrackService.class));
                running = true;
            } else if (!any && running && !restoring) {
                ctx.stopService(new Intent(ctx, StatusTrackService.class));
                running = false;
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    private static boolean anyWanted() {
        for (boolean w : wanted) if (w) return true;
        return false;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ApplicationLoader.postInitApplication();
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(new NotificationChannel(CHANNEL_ID, LocaleController.getString(R.string.StatusTrackBackgroundChannel), NotificationManager.IMPORTANCE_MIN));
            }
            // a tap opens this channel's own settings, where it can be turned off; the service keeps running
            Intent intent = new Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName())
                    .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, CHANNEL_ID)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = new NotificationCompat.Builder(this, CHANNEL_ID)
                    .setContentTitle(LocaleController.getString(R.string.StatusTrackBackgroundTitle))
                    .setContentText(LocaleController.getString(R.string.StatusTrackBackgroundText))
                    .setSmallIcon(NotificationsController.getInstance(UserConfig.selectedAccount).getNotificationIconResId())
                    .setOngoing(true)
                    .setShowWhen(false)
                    .setSilent(true)
                    .setContentIntent(pi)
                    .build();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING);
            } else {
                startForeground(NOTIFICATION_ID, n);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    /**
     * Main thread. After a cold start contacts load from storage asynchronously, so "has a tracked contact" is
     * false for a while; stopping at once would end background tracking until the app is next opened, since
     * Android 12+ refuses a background restart. So keep asking for a short while before giving up.
     */
    private void restore(int attempt) {
        if (destroyed) return;
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (UserConfig.getInstance(a).isClientActivated()) StatusTrackController.getInstance(a).syncBackground();
        }
        if (anyWanted()) {
            restoring = false;
            return;
        }
        if (attempt < RESTORE_TRIES) {
            AndroidUtilities.runOnUIThread(() -> restore(attempt + 1), RESTORE_STEP_MS);
            return;
        }
        restoring = false;
        running = false;
        stopSelf();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        running = true;
        // no intent: Android restarted the sticky service after killing the process; the controllers
        // re-take their connection holds once their tracked contacts are back in memory
        if (intent == null && !restoring) {
            restoring = true;
            AndroidUtilities.runOnUIThread(() -> restore(0));
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        restoring = false;
        running = false;
        super.onDestroy();
    }
}
