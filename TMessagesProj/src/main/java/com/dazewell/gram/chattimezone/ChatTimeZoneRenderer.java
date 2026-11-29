package com.dazewell.gram.chattimezone;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.TextPaint;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedEmojiDrawable;
import org.telegram.ui.Components.ColoredImageSpan;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Pure rendering helpers. All methods are no-ops when the peer has no time
 * zone configured or the configured zone equals the device's zone.
 */
public final class ChatTimeZoneRenderer {

    private static final String FALLBACK_DATE_PATTERN = "EEE MMM d";
    private static long lastCacheTimeMin = -1; // invalidated each minute
    private static final java.util.HashMap<TimeZone, String> NOW_CACHE = new java.util.HashMap<>();

    private ChatTimeZoneRenderer() {}

    /** Returns the current time in {@code HH:mm} (24h, peer locale-independent). */
    public static String formatNow(@NonNull TimeZone tz) {
        long minute = System.currentTimeMillis() / 60_000L;
        if (minute != lastCacheTimeMin) {
            NOW_CACHE.clear();
            lastCacheTimeMin = minute;
        }
        String cached = NOW_CACHE.get(tz);
        if (cached != null) return cached;
        Calendar c = Calendar.getInstance(tz);
        String s = hhmm(c);
        NOW_CACHE.put(tz, s);
        return s;
    }

    /** Format a unix-second timestamp in the given zone. */
    public static String formatAt(long unixSec, @NonNull TimeZone tz) {
        Calendar c = Calendar.getInstance(tz);
        c.setTimeInMillis(unixSec * 1000L);
        return hhmm(c);
    }

    /** "18:00" — the calendar's wall clock, 24h and locale-independent. */
    public static String hhmm(@NonNull Calendar c) {
        return String.format(Locale.US, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }

    /** Localized short weekday name ("Tue") of the calendar's current moment, in the app locale. */
    public static String weekday(@NonNull Calendar c) {
        return weekday(c, null);
    }

    /**
     * Localized short weekday name ("Tue") in the given locale, or the app locale
     * when {@code locale} is {@code null}. Lets the message-format editor render
     * weekday tokens in a language the user chooses, independent of the app UI
     * language (e.g. Russian output on an English phone).
     */
    public static String weekday(@NonNull Calendar c, @Nullable Locale locale) {
        Locale l = locale != null ? locale
                : org.telegram.messenger.LocaleController.getInstance().getCurrentLocale();
        String s = c.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.SHORT, l);
        return s != null ? s : "";
    }

    /** "Tue 18:00" in the given calendar's zone, weekday in the app locale. */
    public static String formatSide(@NonNull Calendar c) {
        return formatSide(c, null);
    }

    /** "Tue 18:00" in the given calendar's zone, weekday in the given locale (app locale when {@code null}). */
    public static String formatSide(@NonNull Calendar c, @Nullable Locale locale) {
        return weekday(c, locale) + " " + hhmm(c);
    }

    /**
     * Like {@link #formatSide(Calendar, Locale)}, but includes the localized
     * day-of-month ("Tue, Jul 24 18:00") when {@code withDate} is true. Callers pass
     * true when the counterparty day differs from the edited side's day, so a
     * weekday alone would be ambiguous. The date uses the schedule-day formatter and
     * reflects {@code c}'s own zone (FastDateFormat reads the calendar's fields).
     */
    public static String formatSide(@NonNull Calendar c, @Nullable Locale locale, boolean withDate) {
        if (!withDate) {
            return formatSide(c, locale);
        }
        Locale currentLocale = org.telegram.messenger.LocaleController.getInstance().getCurrentLocale();
        Locale outputLocale = locale != null ? locale
                : currentLocale != null ? currentLocale : Locale.getDefault();
        String pattern = android.text.format.DateFormat.getBestDateTimePattern(outputLocale, "EEE MMM d");
        if (pattern == null || pattern.isEmpty()) {
            pattern = FALLBACK_DATE_PATTERN;
        }
        String date = formatDate(pattern, c, outputLocale);
        return date + " " + hhmm(c);
    }

    /**
     * Formats {@code c}'s own date fields with a CLDR pattern. The pattern comes from
     * ICU, which speaks more of CLDR than {@link org.telegram.messenger.time.FastDateFormat}
     * does: several locales (ru, fi, ...) get the standalone weekday {@code ccc}, which
     * the printer rejects outright with an IllegalArgumentException. Standalone fields are
     * rewritten to their format-context equivalents, and anything else the printer still
     * dislikes (it signals a bad pattern with a runtime exception) falls back to the plain
     * pattern -- a wrong-for-the-locale word order beats taking the app down while someone
     * scrolls a strip across midnight.
     */
    private static String formatDate(String pattern, @NonNull Calendar c, @NonNull Locale locale) {
        try {
            return org.telegram.messenger.time.FastDateFormat
                    .getInstance(standaloneToFormatFields(pattern), c.getTimeZone(), locale).format(c);
        } catch (RuntimeException ignore) {
            return org.telegram.messenger.time.FastDateFormat
                    .getInstance(FALLBACK_DATE_PATTERN, c.getTimeZone(), locale).format(c);
        }
    }

    /**
     * Maps the standalone weekday field {@code c} onto {@code E} outside quoted literals
     * ({@code L} needs no mapping -- the printer already treats it as a month). Same field,
     * same width; only the grammatical case can differ, and not in the short forms used here.
     */
    private static String standaloneToFormatFields(String pattern) {
        if (pattern.indexOf('c') < 0) return pattern;
        StringBuilder sb = new StringBuilder(pattern.length());
        boolean inLiteral = false;
        for (int i = 0; i < pattern.length(); i++) {
            char ch = pattern.charAt(i);
            if (ch == '\'') {
                inLiteral = !inLiteral;
            }
            sb.append(!inLiteral && ch == 'c' ? 'E' : ch);
        }
        return sb.toString();
    }

    /** -1, 0 or +1: calendar-date difference of {@code a} relative to {@code b}. */
    public static int compareDay(@NonNull Calendar a, @NonNull Calendar b) {
        int byYear = Integer.compare(a.get(Calendar.YEAR), b.get(Calendar.YEAR));
        if (byYear != 0) return byYear;
        return Integer.compare(a.get(Calendar.DAY_OF_YEAR), b.get(Calendar.DAY_OF_YEAR));
    }

    /**
     * "Tue 13:00–15:00" for a range that stays inside one day, "Tue 23:00–Wed 01:00"
     * when it crosses midnight. The weekday is dropped from the end when it would only
     * repeat the start's -- the two sides of a range are compared often enough that the
     * repetition is noise, and its absence is itself the "same day" cue.
     */
    public static String formatRange(@NonNull Calendar start, @NonNull Calendar end,
                                     @Nullable Locale locale) {
        return formatRange(start, end, locale, true);
    }

    /**
     * Like {@link #formatRange(Calendar, Calendar, Locale)}, but drops the leading weekday
     * too when {@code withDay} is false, leaving a bare "13:00–15:00". Callers pass false
     * when the whole selection sits on one calendar day for both parties, so naming the day
     * adds nothing. The end's weekday still appears if the range itself crosses midnight --
     * that one carries information no matter what the other side is doing.
     */
    public static String formatRange(@NonNull Calendar start, @NonNull Calendar end,
                                     @Nullable Locale locale, boolean withDay) {
        String tail = compareDay(end, start) == 0 ? hhmm(end) : formatSide(end, locale);
        return (withDay ? formatSide(start, locale) : hhmm(start)) + "–" + tail;
    }

    /**
     * Elapsed length of a range: "45m", "2h", "1h 30m", "2d 3h". Measured from the two
     * instants rather than by subtracting the displayed clock faces, so a DST change
     * inside the range reports the time that actually passes.
     */
    public static String formatDuration(long ms) {
        long minutes = Math.max(0, ms / 60_000L);
        long hours = minutes / 60;
        minutes %= 60;
        long days = hours / 24;
        hours %= 24;
        if (days > 0) {
            return hours == 0 ? days + "d" : days + "d " + hours + "h";
        }
        if (hours == 0) return minutes + "m";
        return minutes == 0 ? hours + "h" : hours + "h " + minutes + "m";
    }

    /**
     * Returns true when the configured zone is operationally identical to the
     * device zone (same id, or fully equivalent rules across the year).
     * Single-instant offset compares would mis-classify zones that diverge under DST.
     */
    public static boolean sameAsLocal(@Nullable TimeZone tz) {
        if (tz == null) return true;
        TimeZone local = TimeZone.getDefault();
        if (tz.getID().equals(local.getID())) return true;
        return tz.hasSameRules(local);
    }

    // ---------- DialogCell pill ----------

    private static final RectF pillRect = new RectF();
    private static TextPaint pillPaint;
    private static Paint pillBgPaint;

    private static TextPaint pillPaint() {
        if (pillPaint == null) {
            pillPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            pillPaint.setTextSize(dp(11));
            pillPaint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        }
        return pillPaint;
    }

    private static Paint pillBgPaint() {
        if (pillBgPaint == null) {
            pillBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        }
        return pillBgPaint;
    }

    /**
     * Worst-case width of an "HH:mm" string with the current pill paint. Cached so we
     * don't re-measure on every draw, and re-derived when the cached text size changes
     * (defensive -- normally constant). Using a fixed sample ("00:00") keeps the
     * reserved layout width stable as minutes tick over -- proportional digits would
     * otherwise cause the pill to shift width and overlap the title.
     */
    private static int cachedPillTextWidth = -1;
    private static float cachedPillTextSize = -1f;
    private static int pillTextWidth() {
        TextPaint p = pillPaint();
        if (cachedPillTextWidth < 0 || cachedPillTextSize != p.getTextSize()) {
            cachedPillTextWidth = (int) Math.ceil(p.measureText("00:00"));
            cachedPillTextSize = p.getTextSize();
        }
        return cachedPillTextWidth;
    }

    /**
     * Draws a small rounded "HH:mm" pill at the given anchor.
     * @param leftPx left edge of the pill
     * @param centerYPx vertical center the pill should align to (typically the
     *                  vertical center of the rendered name text)
     * @return the width consumed (including margin) so callers can adjust layout. 0 if not drawn.
     */
    public static int drawPillForDialog(@NonNull Canvas canvas,
                                        int currentAccount,
                                        long dialogId,
                                        int leftPx,
                                        int centerYPx,
                                        @Nullable Theme.ResourcesProvider rp) {
        TimeZone tz = ChatTimeZoneController.getForDialog(currentAccount, dialogId);
        if (tz == null || sameAsLocal(tz)) return 0;
        String text = formatNow(tz);
        TextPaint p = pillPaint();
        int textW = pillTextWidth(); // fixed worst-case width to keep layout stable
        int actualW = (int) Math.ceil(p.measureText(text));
        int padH = dp(5);
        int padV = dp(2);
        int pillW = textW + padH * 2;
        int textH = (int) Math.ceil(p.descent() - p.ascent());
        int pillH = textH + padV * 2;
        int top = centerYPx - pillH / 2;
        int textBaselinePx = top + padV + (int) (-p.ascent());
        pillRect.set(leftPx, top, leftPx + pillW, top + pillH);
        Paint bg = pillBgPaint();
        bg.setColor(Theme.getColor(Theme.key_chats_unreadCounterMuted, rp));
        canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, bg);
        p.setColor(Theme.getColor(Theme.key_chats_unreadCounterText, rp));
        // Center the (possibly narrower) text within the fixed pill box.
        canvas.drawText(text, leftPx + padH + (textW - actualW) / 2f, textBaselinePx, p);
        return pillW + dp(6);
    }

    /**
     * Visual width of an emoji-status right-drawable, measured from the box's left edge to the
     * glyph's real right edge. A custom emoji status fills the whole fixed box, but the default
     * premium star (msg_premium_liststar, ~14dp) is a small static bitmap pinned to the left of a
     * dp(22)/dp(24) box, so anchoring the pill to the box's right edge leaves an ~8-10dp gap.
     * Mirrors AnimatedEmojiDrawable.SwapAnimatedEmojiDrawable.draw() -- re-check if that changes.
     */
    public static int emojiStatusGlyphWidth(@Nullable AnimatedEmojiDrawable.SwapAnimatedEmojiDrawable d) {
        if (d == null) return 0;
        int box = d.getIntrinsicWidth();
        Drawable inner = d.getDrawable();
        if (inner == null || inner instanceof AnimatedEmojiDrawable) return box; // empty or full-bleed emoji
        int iw = inner.getIntrinsicWidth();
        if (iw < 0 || iw >= box) return box;
        return d.center ? (box + iw) / 2 : iw; // static glyph centered or left-pinned inside the box
    }

    /** Width the pill would consume (used for layout reservations). Stable across minutes. */
    public static int measurePillForDialog(int currentAccount, long dialogId) {
        TimeZone tz = ChatTimeZoneController.getForDialog(currentAccount, dialogId);
        if (tz == null || sameAsLocal(tz)) return 0;
        return pillTextWidth() + dp(5) * 2 + dp(6);
    }

    // ---------- shared peer-time glyph ----------

    private static final int GLOBE_SIZE = dp(12);

    /**
     * Appends {@code \u2219 <globe> HH:mm} to a base time/status string when the globe drawable
     * resolves: the mid-dot separator, a small globe, then the peer's local time. If the drawable
     * is unavailable, returns the base unchanged. The globe is a ColoredImageSpan with the default
     * usePaintColor, so it tints to whatever colour the surrounding text is drawn in (subtitle
     * grey, incoming-time grey, outgoing-time green, selected, ...). Each span gets its OWN
     * drawable: ColoredImageSpan only re-applies its colour filter when its own cached colour
     * changes, so a single shared drawable would get its filter stomped by another surface's span
     * and draw the wrong colour.
     */
    private static CharSequence withPeerTime(@NonNull CharSequence base, @NonNull String peerTime) {
        return withPeerTime(base, peerTime, " \u2219 ");
    }

    private static CharSequence withPeerTime(@NonNull CharSequence base, @NonNull String peerTime, @NonNull String separator) {
        Drawable globe = ContextCompat.getDrawable(ApplicationLoader.applicationContext, R.drawable.baseline_language_24);
        if (globe == null) {
            return base;
        }
        globe = globe.mutate();
        SpannableStringBuilder ssb = new SpannableStringBuilder(base);
        ssb.append(separator);
        int start = ssb.length();
        ssb.append("\u200B");
        ColoredImageSpan span = new ColoredImageSpan(globe);
        span.setSize(GLOBE_SIZE);
        ssb.setSpan(span, start, ssb.length(), 0);
        ssb.append(" ").append(peerTime);
        return ssb;
    }

    /**
     * Extra width the inline globe adds to a peer-time string. The globe rides on a zero-width
     * anchor char, so Paint.measureText (used by ChatMessageCell to size the time slot and the
     * status ticks after it) doesn't count it; callers that measure that way must add this so the
     * ticks don't collide with the globe and the time doesn't overflow the bubble. 0 when the
     * dialog has no distinct zone (matching augmentMessageTime, which then adds no globe). Layouts
     * built via StaticLayout (the subtitle, the message time layout itself) already account for
     * the span and don't need this.
     */
    public static int peerTimeGlyphReserve(int currentAccount, long dialogId) {
        TimeZone tz = ChatTimeZoneController.getForDialog(currentAccount, dialogId);
        return (tz == null || sameAsLocal(tz)) ? 0 : GLOBE_SIZE;
    }

    // ---------- ChatMessageCell time ----------

    /**
     * Augments the per-message time string with the peer's local time.
     * Format: {@code HH:mm \u2219 <globe> HH:mm} (left = device-local, right = peer).
     */
    public static CharSequence augmentMessageTime(@NonNull CharSequence local,
                                                  int currentAccount,
                                                  long dialogId,
                                                  int unixSec) {
        TimeZone tz = ChatTimeZoneController.getForDialog(currentAccount, dialogId);
        if (tz == null || sameAsLocal(tz)) return local;
        return withPeerTime(local, formatAt(unixSec, tz));
    }

    // ---------- "last seen" subtitle ----------

    /**
     * Augments the "last seen" subtitle with the peer's local time of the moment
     * they were last online, mirroring {@link #augmentMessageTime}.
     * Format: {@code seen ... <globe> HH:mm} (right = peer-local time of last seen).
     *
     * <p>Only a concrete offline timestamp carries a meaningful instant; "online",
     * "recently", "last week/month" and "invisible" statuses are left untouched.
     */
    public static CharSequence augmentLastSeen(@NonNull CharSequence status,
                                               int currentAccount,
                                               @Nullable org.telegram.tgnet.TLRPC.User user) {
        if (user == null || user.status == null || user.id <= 0) return status;
        TimeZone tz = ChatTimeZoneController.getForUser(currentAccount, user.id);
        if (tz == null || sameAsLocal(tz)) return status;
        // user.status.expires holds the last-seen unix time for a concrete offline status.
        // Sentinel/relative values (online, recently, week, month, invisible) are <= 0 here.
        int expires = user.status.expires;
        if (expires <= 0) return status;
        int currentTime = org.telegram.tgnet.ConnectionsManager.getInstance(currentAccount).getCurrentTime();
        if (expires > currentTime) return status; // currently online -> no past instant to show
        // The globe already reads as a divider, and the header subtitle has no width to spare for a second one.
        return withPeerTime(status, formatAt(expires, tz), " ");
    }
}
