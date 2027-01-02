package com.dazewell.gram.selfupdate;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PorterDuff;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;

import com.dazewell.gram.exteratheme.ExteraMonet;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;

import kotlin.Unit;
import tw.nekomimi.nekogram.ui.BottomBuilder;

/**
 * Lets the user hide the update panel under the chat list for one build, for a while or for
 * good. The snooze names the build it was set on, so a newer build shows the panel again at once.
 * It also keeps the periodic "new version" popup quiet for that build. A manual Check for Updates
 * that finds the build ends the snooze, so the popup and the panel both return.
 *
 * State is one "build\nuntil" string in SharedConfig's mainconfig file, next to the pending update
 * it refers to: one write keeps build and deadline in step, and mainconfig's backup and cloud
 * sync take only whitelisted keys, so a snooze stays on this device. Main thread only.
 */
public final class UpdateSnooze {

    private UpdateSnooze() {
    }

    /** Snooze choices, in hours. */
    private static final int[] HOURS = {3, 24, 72, 168};
    private static final long FOREVER = Long.MAX_VALUE;

    private static final String PREF = "dwellUpdateSnooze";

    private static Runnable expiryRefresh;

    /** Whether the user snoozed this exact build and the snooze has not run out. */
    public static boolean isSnoozed(TLRPC.TL_help_appUpdate update) {
        return remainingMillis(update) > 0;
    }

    /** Whether the panel stays hidden for the pending update. */
    public static boolean hidesPanel() {
        long remaining = remainingMillis(SharedConfig.pendingAppUpdate);
        if (remaining <= 0) {
            return false;
        }
        scheduleExpiryRefresh(remaining);
        return true;
    }

    /**
     * Whether a check that found this build may show its popup. A manual check is the user asking
     * for the update, so it ends the snooze and the panel comes back with it.
     */
    public static boolean allowsPopup(TLRPC.TL_help_appUpdate update, boolean manual) {
        if (manual) {
            prefs().edit().remove(PREF).apply();
            return true;
        }
        return !isSnoozed(update);
    }

    /** Adds the close button to the panel; tapping it offers how long to hide it. */
    public static void addDismissButton(FrameLayout panel, Activity activity) {
        ImageView close = new ImageView(activity);
        close.setImageResource(R.drawable.ic_close_white);
        ThemeBind.colorFilter(close, Theme.key_featuredStickers_buttonText, ExteraMonet.ON_ACCENT, PorterDuff.Mode.SRC_IN);
        close.setScaleType(ImageView.ScaleType.CENTER);
        close.setBackground(Theme.createSelectorDrawable(0x40ffffff, Theme.RIPPLE_MASK_CIRCLE_20DP));
        close.setContentDescription(getString(R.string.UpdateSnoozeTitleNax));
        close.setOnClickListener(v -> showPicker(activity));
        panel.addView(close, LayoutHelper.createFrame(44, 44, Gravity.LEFT | Gravity.CENTER_VERTICAL, 4, 0, 0, 0));
    }

    private static void showPicker(Activity activity) {
        TLRPC.TL_help_appUpdate update = SharedConfig.pendingAppUpdate;
        if (update == null || activity == null || activity.isFinishing()) {
            return;
        }
        BottomBuilder picker = new BottomBuilder(activity);
        picker.addTitle(getString(R.string.UpdateSnoozeTitleNax));
        for (int hours : HOURS) {
            picker.addItem(LocaleController.formatString(R.string.UpdateSnoozeForNax, label(hours)), R.drawable.msg_mute_period, false, cell -> {
                snooze(update, System.currentTimeMillis() + hours * 3_600_000L);
                return Unit.INSTANCE;
            });
        }
        picker.addItem(getString(R.string.UpdateSnoozeSkipNax), R.drawable.msg_block, false, cell -> {
            snooze(update, FOREVER);
            return Unit.INSTANCE;
        });
        picker.show();
    }

    private static void snooze(TLRPC.TL_help_appUpdate update, long until) {
        prefs().edit().putString(PREF, key(update) + "\n" + until).apply();
        // The panel only redraws on this notification; MainTabsActivity re-reads hidesPanel.
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateAvailable);
        BulletinFactory.global().createSimpleBulletin(R.raw.info, getString(R.string.UpdateSnoozedNax)).show();
    }

    /** Brings the panel back when a timed snooze runs out while the app stays open. */
    private static void scheduleExpiryRefresh(long remaining) {
        if (expiryRefresh != null) {
            AndroidUtilities.cancelRunOnUIThread(expiryRefresh);
            expiryRefresh = null;
        }
        if (remaining == FOREVER) {
            return;
        }
        expiryRefresh = () -> {
            expiryRefresh = null;
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateAvailable);
        };
        AndroidUtilities.runOnUIThread(expiryRefresh, remaining + 1000);
    }

    /**
     * Millis left on this build's snooze, FOREVER for a skipped build, 0 when none applies. Any
     * stored value that does not parse reads as no snooze.
     */
    private static long remainingMillis(TLRPC.TL_help_appUpdate update) {
        if (update == null) {
            return 0;
        }
        String stored = prefs().getString(PREF, null);
        if (stored == null) {
            return 0;
        }
        int split = stored.lastIndexOf('\n');
        if (split < 0 || !stored.substring(0, split).equals(key(update))) {
            return 0;
        }
        long until;
        try {
            until = Long.parseLong(stored.substring(split + 1));
        } catch (NumberFormatException e) {
            return 0;
        }
        return until == FOREVER ? FOREVER : Math.max(0, until - System.currentTimeMillis());
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Context.MODE_PRIVATE);
    }

    /** The build's timestamp (SelfUpdate.isStale) plus its version name, which tells builds apart. */
    private static String key(TLRPC.TL_help_appUpdate update) {
        return update.id + "/" + update.version;
    }

    private static String label(int hours) {
        return hours < 24
                ? LocaleController.formatPluralString("Hours", hours)
                : LocaleController.formatPluralString("Days", hours / 24);
    }
}
