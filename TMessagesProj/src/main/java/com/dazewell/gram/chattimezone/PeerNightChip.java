package com.dazewell.gram.chattimezone;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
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
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Locale;
import java.util.TimeZone;

import me.vkryl.android.animator.BoolAnimator;
import xyz.nextalone.nagram.NaConfig;

/**
 * "03:12 for Anna · Send at 09:00": a pill above the message box while there is typed text and it
 * is night in the chat's configured time zone. A tap schedules the text for the peer's next morning,
 * and a long tap picks what time the morning is, for every chat.
 *
 * <p>One per open chat, UI thread only. Everything it depends on is re-read in {@link #update()};
 * callers only say that something may have changed. The pill floats over the messages, like the
 * page-down button, so showing it never moves the list.
 */
public final class PeerNightChip {

    private static final int DEFAULT_MORNING = 9 * 60;
    private static final int LAST_MINUTE = 24 * 60 - 1;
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
                         Theme.ResourcesProvider resourcesProvider, Host host) {
        this.account = account;
        this.dialogId = dialogId;
        this.parent = parent;
        this.above = above;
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

    /** Follows the composer's top edge. Runs on every redraw of the chat, so it only moves the pill. */
    public void setTranslationY(float translationY) {
        this.translationY = translationY;
        if (chip != null) {
            chip.setTranslationY(translationY);
        }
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
        final LocalTime morning = LocalTime.ofSecondOfDay(morningMinute() * 60L);
        final ZonedDateTime today = ZonedDateTime.of(now.toLocalDate().atTime(morning), zone);
        return today.isAfter(now) ? today : ZonedDateTime.of(now.toLocalDate().plusDays(1).atTime(morning), zone);
    }

    /** Minutes since midnight in the peer's zone. */
    private static int morningMinute() {
        final int minute = NaConfig.INSTANCE.getSendInMorningTime().Int();
        return minute >= 0 && minute <= LAST_MINUTE ? minute : DEFAULT_MORNING;
    }

    private boolean onLongClick() {
        // the helper shows its own sheet and reports the wheels however that sheet is closed
        AlertsCreator.createTimePickerDialog(parent.getContext(), LocaleController.getString(R.string.SendInMorningTime),
                morningMinute(), 0, LAST_MINUTE, minute -> {
                    NaConfig.INSTANCE.getSendInMorningTime().setConfigInt(minute);
                    requestUpdate();
                });
        return true;
    }

    /** 24-hour like the header's clock pill, whose time this repeats. */
    private static String time(ZonedDateTime t) {
        return String.format(Locale.US, "%02d:%02d", t.getHour(), t.getMinute());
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

        ChipView(Context context) {
            super(context);
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            setTypeface(AndroidUtilities.bold());
            setSingleLine(true);
            setEllipsize(TextUtils.TruncateAt.END);
            setGravity(Gravity.CENTER);
            setMinHeight(dp(2 * (RADIUS + TOUCH_INSET)));
            setOnClickListener(v -> onClick());
            setOnLongClickListener(v -> onLongClick());
            updateColors();
        }

        /**
         * Solid accent, not glass: the chat's glass takes the bubble's own colour in many themes and vanishes over a
         * message. The Monet themes give one's own bubbles that same accent, so the text colour outlines the pill.
         */
        void updateColors() {
            final int textColor = Theme.getColor(Theme.key_featuredStickers_buttonText, resourcesProvider);
            final GradientDrawable shape = new GradientDrawable();
            shape.setCornerRadius(dp(RADIUS));
            shape.setColor(Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider));
            shape.setStroke(dp(1.5f), textColor);
            setTextColor(textColor);
            setBackground(new InsetDrawable(new RippleDrawable(
                    ColorStateList.valueOf(Theme.multAlpha(textColor, .15f)), shape, null), dp(TOUCH_INSET)));
            // after the background, whose inset replaces the view's padding
            setPadding(dp(TOUCH_INSET + 14), dp(TOUCH_INSET), dp(TOUCH_INSET + 14), dp(TOUCH_INSET));
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.Button");
        }
    }
}
