package com.dazewell.gram.webmessages;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;

import xyz.nextalone.nagram.NaConfig;

/**
 * The local switch for upstream's HTML widgets in messages ("web messages"): code a bot sends, run on this device.
 * Off unless the user turns it on, and refused in two places that do not depend on each other:
 *
 * <ul>
 * <li>The OS. {@code WidgetEngineService} and its zygote-forked {@code Forked} variant, the isolated processes every widget script runs in, ship disabled in the
 * manifest. Android will not bind or start a disabled component, so with the switch off no widget code can run
 * even if a Java path forgets to check.
 * <li>Upstream's own kill switch. {@code WidgetSandboxSession.disabledByConfig()} reads true while this is off, so
 * no session is made, the engine is never prewarmed, and a widget message shows {@link #drawOffPlaceholder}
 * without its payload being unpacked. A widget or wallet request already on its way when the switch goes off is
 * dropped where it would be sent, except the outcome of a transfer already sent, which the bot must still get.
 * </ul>
 *
 * App-wide, not per account: it decides whether this install runs widget code at all.
 */
public final class WebMessagesGate {

    private WebMessagesGate() {
    }

    /** Any thread. An absent or unreadable setting reads as off. */
    public static boolean enabled() {
        try {
            return NaConfig.INSTANCE.getWebMessages().Bool();
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * Brings the engine service's enabled state in line with the switch. The package manager keeps that state on
     * its own, so it can disagree with the setting after a settings reset or a restored backup: checked at every
     * start (background thread) and on a toggle (UI thread). Any thread.
     */
    public static void syncEngineComponent() {
        Context context = ApplicationLoader.applicationContext;
        if (context == null) return;
        try {
            PackageManager pm = context.getPackageManager();
            int wanted = enabled() ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
            // Both engine services: upstream 13.4.4 added a variant forked from the app zygote, and either can run a script.
            for (Class<?> service : new Class<?>[]{org.telegram.utils.twidget.WidgetEngineService.class, org.telegram.utils.twidget.WidgetEngineService.Forked.class}) {
                ComponentName engine = new ComponentName(context, service);
                if (pm.getComponentEnabledSetting(engine) != wanted) {
                    pm.setComponentEnabledSetting(engine, wanted, PackageManager.DONT_KILL_APP);
                }
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    /** The error a widget request gets instead of going out while the switch is off. */
    public static TLRPC.TL_error refused() {
        TLRPC.TL_error error = new TLRPC.TL_error();
        error.code = 403;
        error.text = "WEB_MESSAGES_DISABLED";
        return error;
    }

    private static TextPaint placeholderPaint;
    private static StaticLayout placeholderLayout;
    private static String placeholderText;

    /**
     * What a widget message shows while the switch is off: a static note, nothing of the widget's own, within
     * `width` x `height` (the content box). UI thread.
     */
    public static void drawOffPlaceholder(Canvas canvas, int width, int height, boolean out, Theme.ResourcesProvider resourcesProvider) {
        int textWidth = width - AndroidUtilities.dp(24);
        if (textWidth <= 0 || height <= 0) return;
        if (placeholderPaint == null) {
            placeholderPaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
            placeholderPaint.setTextSize(AndroidUtilities.dp(14));
        }
        placeholderPaint.setColor(Theme.getColor(out ? Theme.key_chat_outTimeText : Theme.key_chat_inTimeText, resourcesProvider));
        // The hint is built from the labels the user sees on the way there, so it follows a rename or the language.
        String text = LocaleController.getString(R.string.WebMessagesOff) + '\n' + LocaleController.getString(R.string.NekoSettings)
                + " › " + LocaleController.getString(R.string.Chat) + " › " + LocaleController.getString(R.string.WebMessages);
        if (placeholderLayout == null || placeholderLayout.getWidth() != textWidth || !text.equals(placeholderText)) {
            placeholderLayout = new StaticLayout(text, placeholderPaint, textWidth, Layout.Alignment.ALIGN_CENTER, 1f, 0f, false);
            placeholderText = text;
        }
        canvas.save();
        canvas.clipRect(0, 0, width, height);
        canvas.translate((width - textWidth) / 2f, Math.max(0, (height - placeholderLayout.getHeight()) / 2f));
        placeholderLayout.draw(canvas);
        canvas.restore();
    }

    /** The user flipped the switch. UI thread. */
    public static void onToggled() {
        // Turning it off unloads every running widget now, and no new session can start.
        if (!enabled()) org.telegram.utils.twidget.WidgetMedia.onKillSwitch();
        // Here rather than queued: the setting already reads on, so a widget shown before a queued enable ran would
        // find the engine disabled and stay blank. One package-manager call, as the app icon picker makes on a tap.
        syncEngineComponent();
    }
}
