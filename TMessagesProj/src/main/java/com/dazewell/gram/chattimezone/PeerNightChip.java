package com.dazewell.gram.chattimezone;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Canvas;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import com.dazewell.gram.ghosthold.GhostHoldController;
import com.dazewell.gram.hidename.HideNameController;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundColorProvider;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.TimeZone;

import me.vkryl.android.animator.BoolAnimator;
import xyz.nextalone.nagram.NaConfig;

/**
 * "03:12 for Anna · Send at 09:00": a pill above the message box while there is typed text and it
 * is night in the chat's configured time zone. A tap schedules the text for the peer's next 09:00.
 *
 * <p>One per open chat, UI thread only. Everything it depends on is re-read in {@link #update()};
 * callers only say that something may have changed. The pill floats over the messages, like the
 * page-down button, so showing it never moves the list.
 */
public final class PeerNightChip {

    private static final int MORNING_HOUR = 9;
    private static final int MAX_NAME_LENGTH = 16;
    private static final int TOUCH_INSET = 6;
    private static final int RADIUS = 16;
    // Clears the page-down button's 57dp column; the same on the left keeps the pill centred.
    private static final int SIDE_MARGIN = 57;

    public interface Host {
        /** Whether the chat is showing its message box with text that one tap may schedule. */
        boolean canScheduleDraft();
        void scheduleDraft(int date);
    }

    private final int account;
    private final long dialogId;
    private final ViewGroup parent;
    private final View above;
    private final BlurredBackgroundDrawableViewFactory glassFactory;
    private final BlurredBackgroundColorProvider colorProvider;
    private final Theme.ResourcesProvider resourcesProvider;
    private final Host host;

    private final Runnable updateRunnable = this::update;
    private final Runnable minuteRunnable = this::update;
    private final BoolAnimator visibility;
    private ChipView chip;
    private float translationY;
    private boolean resumed;
    private boolean updatePending;

    /** @param above the sibling the pill is drawn under, so the mention list can cover it */
    public PeerNightChip(int account, long dialogId, ViewGroup parent, View above,
                         BlurredBackgroundDrawableViewFactory glassFactory, BlurredBackgroundColorProvider colorProvider,
                         Theme.ResourcesProvider resourcesProvider, Host host) {
        this.account = account;
        this.dialogId = dialogId;
        this.parent = parent;
        this.above = above;
        this.glassFactory = glassFactory;
        this.colorProvider = colorProvider;
        this.resourcesProvider = resourcesProvider;
        this.host = host;
        visibility = new BoolAnimator(0, (id, factor, fraction, callee) -> applyVisibility(factor),
                CubicBezierInterpolator.EASE_OUT_QUINT, 320);
    }

    public void resume() {
        resumed = true;
        requestUpdate();
    }

    public void pause() {
        resumed = false;
        updatePending = false;
        AndroidUtilities.cancelRunOnUIThread(updateRunnable);
        AndroidUtilities.cancelRunOnUIThread(minuteRunnable);
    }

    /**
     * Posted, so a caller in the middle of a change (leaving edit mode, restoring a draft) is read
     * once it has settled, and a burst of calls costs one pass.
     */
    public void requestUpdate() {
        if (!resumed || updatePending) {
            return;
        }
        updatePending = true;
        AndroidUtilities.runOnUIThread(updateRunnable);
    }

    /** Follows the composer's top edge. Selection and search swap the composer through here too. */
    public void setTranslationY(float translationY) {
        this.translationY = translationY;
        if (chip != null) {
            chip.setTranslationY(translationY);
        }
        requestUpdate();
    }

    public void updateColors() {
        if (chip != null) {
            chip.updateColors();
        }
    }

    private void update() {
        updatePending = false;
        AndroidUtilities.cancelRunOnUIThread(minuteRunnable);
        if (!resumed) {
            return;
        }
        final TimeZone tz = peerZone();
        if (tz == null) {
            visibility.setValue(false, true);
            return;
        }
        final long nowMs = System.currentTimeMillis();
        AndroidUtilities.runOnUIThread(minuteRunnable, 60_000L - nowMs % 60_000L);
        final ZonedDateTime now = Instant.ofEpochMilli(nowMs).atZone(tz.toZoneId());
        if (!ChatTimeZoneRenderer.isNight(now.getHour())) {
            visibility.setValue(false, true);
            return;
        }
        if (chip == null) {
            chip = new ChipView(parent.getContext());
            chip.setTranslationY(translationY);
            applyVisibility(0);
            parent.addView(chip, parent.indexOfChild(above), LayoutHelper.createFrame(
                    LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM,
                    SIDE_MARGIN, 0, SIDE_MARGIN, 0));
        }
        final String text = LocaleController.formatString(R.string.SendInMorningChip,
                time(now), shortName(), time(nextMorning(now)));
        if (!TextUtils.equals(chip.getText(), text)) {
            chip.setText(text);
        }
        visibility.setValue(true, true);
    }

    /** The zone to suggest a morning in, or null while there is nothing to suggest. */
    private TimeZone peerZone() {
        if (!NaConfig.INSTANCE.getSendInMorning().Bool() || !host.canScheduleDraft()) {
            return null;
        }
        // Held messages stay on the device until the hold ends, so a morning can't be promised.
        if (GhostHoldController.isHoldActive()) {
            return null;
        }
        final TimeZone tz = ChatTimeZoneController.getForDialog(account, dialogId);
        return ChatTimeZoneRenderer.sameAsLocal(tz) ? null : tz;
    }

    private void onClick() {
        final TimeZone tz = visibility.getValue() ? peerZone() : null;
        if (tz != null) {
            final ZonedDateTime now = Instant.ofEpochMilli(System.currentTimeMillis()).atZone(tz.toZoneId());
            // The pill may be a moment stale at 07:00; then it only goes away.
            if (ChatTimeZoneRenderer.isNight(now.getHour())) {
                host.scheduleDraft((int) nextMorning(now).toEpochSecond());
            }
        }
        requestUpdate();
    }

    private static ZonedDateTime nextMorning(ZonedDateTime now) {
        final ZoneId zone = now.getZone();
        final ZonedDateTime today = ZonedDateTime.of(now.toLocalDate().atTime(MORNING_HOUR, 0), zone);
        return today.isAfter(now) ? today : ZonedDateTime.of(now.toLocalDate().plusDays(1).atTime(MORNING_HOUR, 0), zone);
    }

    private static String time(ZonedDateTime t) {
        final Locale locale = LocaleController.getInstance().getCurrentLocale();
        return t.format(DateTimeFormatter.ofPattern(LocaleController.is24HourFormat ? "HH:mm" : "h:mm a",
                locale != null ? locale : Locale.getDefault()));
    }

    private String shortName() {
        final String name = HideNameController.chatName(account, dialogId, ChatTimeZoneController.getDialogName(account, dialogId));
        if (name.length() <= MAX_NAME_LENGTH) {
            return name;
        }
        // Never cut an emoji's surrogate pair in half.
        final int end = Character.isHighSurrogate(name.charAt(MAX_NAME_LENGTH - 1)) ? MAX_NAME_LENGTH - 1 : MAX_NAME_LENGTH;
        return name.substring(0, end).trim() + "\u2026";
    }

    private void applyVisibility(float factor) {
        if (chip == null) {
            return;
        }
        chip.setAlpha(factor);
        chip.setScaleX(AndroidUtilities.lerp(0.8f, 1f, factor));
        chip.setScaleY(AndroidUtilities.lerp(0.8f, 1f, factor));
        chip.setVisibility(factor > 0 ? View.VISIBLE : View.GONE);
    }

    private final class ChipView extends TextView {

        private final BlurredBackgroundDrawable glass;

        ChipView(Context context) {
            super(context);
            glass = glassFactory.create(this, colorProvider);
            glass.setPadding(dp(TOUCH_INSET));
            glass.setRadius(dp(RADIUS));
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            setSingleLine(true);
            setEllipsize(TextUtils.TruncateAt.END);
            setGravity(Gravity.CENTER);
            setMinHeight(dp(2 * (RADIUS + TOUCH_INSET)));
            setPadding(dp(TOUCH_INSET + 14), dp(TOUCH_INSET), dp(TOUCH_INSET + 14), dp(TOUCH_INSET));
            setOnClickListener(v -> onClick());
            updateColors();
        }

        void updateColors() {
            final int color = Theme.getColor(Theme.key_glass_defaultText, resourcesProvider);
            glass.updateColors();
            setTextColor(color);
            setBackground(Theme.createInsetRoundRectDrawable(Theme.multAlpha(color, .15f), dp(RADIUS), dp(TOUCH_INSET)));
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            glass.setBounds(0, 0, w, h);
        }

        @Override
        public void draw(Canvas canvas) {
            glass.draw(canvas);
            super.draw(canvas);
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.Button");
        }
    }
}
