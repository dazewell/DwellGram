package com.dazewell.gram.statustrack;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.View;

import org.telegram.messenger.LocaleController;
import org.telegram.ui.ActionBar.Theme;

import java.util.ArrayList;

/**
 * 24-hour availability bars (#status-track): one row per day, midnight to midnight, online time in the
 * accent colour, approximate time lighter, unobserved time grey. One row under a day header, or seven
 * stacked with weekday labels for the week card.
 */
public class StatusTrackStrips extends View {

    static final int KIND_EXACT = 0;
    static final int KIND_APPROX = 1;
    static final int KIND_GAP = 2;

    private static final int ROW_DP = 10;
    private static final int ROW_GAP_DP = 6;

    private final Theme.ResourcesProvider rp;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    /** local midnights, top row first; each row ends at the next midnight */
    private int[] days = new int[0];
    private int[] dayEnds = new int[0];
    private boolean labels;
    /** start, end, kind triples */
    private ArrayList<int[]> segs = new ArrayList<>();
    private int now;

    public StatusTrackStrips(Context context, Theme.ResourcesProvider rp) {
        super(context);
        this.rp = rp;
        text.setTextSize(dp(11));
    }

    /** @param dayEnds the next local midnight for each day (DST makes days 23 or 25 hours) */
    public void set(int[] days, int[] dayEnds, boolean labels, ArrayList<int[]> segs, int now) {
        boolean relayout = this.days.length != days.length || this.labels != labels;
        this.days = days;
        this.dayEnds = dayEnds;
        this.labels = labels;
        this.segs = segs;
        this.now = now;
        if (relayout) requestLayout();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int rows = Math.max(1, days.length);
        int h = dp(10) + rows * dp(ROW_DP) + (rows - 1) * dp(ROW_GAP_DP) + dp(6) + dp(14) + dp(6);
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        // the device zone can change while the screen is open; the day bounds are recomputed in it
        cal.setTimeZone(java.util.TimeZone.getDefault());
        int accent = Theme.getColor(Theme.key_chats_unreadCounter, rp);
        int grey = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, rp);
        text.setColor(grey);
        float labelW = 0;
        if (labels) {
            for (int day : days) labelW = Math.max(labelW, text.measureText(weekday(day)));
            labelW += dp(8);
        }
        boolean rtl = LocaleController.isRTL;
        float left = dp(21) + (rtl ? 0 : labelW);
        float right = getMeasuredWidth() - dp(21) - (rtl ? labelW : 0);
        float width = right - left;
        if (width <= 0) return;
        float r = dp(ROW_DP) / 2f;
        float y = dp(10);
        for (int i = 0; i < days.length; i++) {
            int day = days[i];
            int end = dayEnds[i];
            if (labels) {
                String w = weekday(day);
                float tx = rtl ? right + dp(8) : dp(21);
                canvas.drawText(w, tx, y + dp(ROW_DP) / 2f + dp(4), text);
            }
            // the track
            paint.setColor(Theme.multAlpha(grey, .15f));
            rect.set(left, y, right, y + dp(ROW_DP));
            canvas.drawRoundRect(rect, r, r, paint);
            canvas.save();
            canvas.clipRect(rect);
            for (int[] s : segs) {
                int a = Math.max(s[0], day), b = Math.min(s[1], end);
                if (b <= a) continue;
                if (s[2] == KIND_GAP) paint.setColor(Theme.multAlpha(grey, .35f));
                else if (s[2] == KIND_APPROX) paint.setColor(Theme.multAlpha(accent, .45f));
                else paint.setColor(accent);
                // a span across a clock change is drawn as two pieces: after a fall-back the wall clock
                // runs backwards, so one piece would come out reversed (and shrink to a sliver)
                int cut = clockChange(a, b);
                if (cut > a && cut <= b) {
                    // the first piece ends on the old offset's last second, the second starts on the new one
                    if (cut - 1 >= a) drawPiece(canvas, a, cut - 1, end, left, right, width, y, rtl);
                    if (b > cut) drawPiece(canvas, cut, b, end, left, right, width, y, rtl);
                } else {
                    drawPiece(canvas, a, b, end, left, right, width, y, rtl);
                }
            }
            // the rest of today has not happened yet
            if (now > day && now < end) {
                float xn = left + width * clockFraction(now, end);
                if (rtl) xn = right - (xn - left);
                paint.setColor(grey);
                canvas.drawRect(xn - dp(0.75f), y, xn + dp(0.75f), y + dp(ROW_DP), paint);
            }
            canvas.restore();
            y += dp(ROW_DP) + dp(ROW_GAP_DP);
        }
        // hour marks under the last row
        y += dp(14) - dp(ROW_GAP_DP);
        String[] marks = {"0", "6", "12", "18", "24"};
        // every row is on the local-clock scale (see clockFraction), so fixed quarters are 0/6/12/18/24
        for (int i = 0; i < marks.length; i++) {
            float f = i / 4f;
            float x = rtl ? right - width * f : left + width * f;
            float tw = text.measureText(marks[i]);
            float tx = Math.max(dp(4), Math.min(getMeasuredWidth() - dp(4) - tw, x - tw / 2f));
            canvas.drawText(marks[i], tx, y, text);
        }
    }

    private void drawPiece(Canvas canvas, int a, int b, int end, float left, float right, float width, float y, boolean rtl) {
        float x1 = left + width * clockFraction(a, end), x2 = left + width * clockFraction(b, end);
        // at least a sliver, so a one-minute session is still visible; widened inward, before mirroring
        if (x2 - x1 < dp(1.5f)) {
            x2 = Math.min(right, x1 + dp(1.5f));
            x1 = x2 - dp(1.5f);
        }
        if (rtl) {
            float t1 = right - (x2 - left), t2 = right - (x1 - left);
            x1 = t1;
            x2 = t2;
        }
        canvas.drawRect(x1, y, x2, y + dp(ROW_DP), paint);
    }

    /** The first second on the new offset if the zone's offset changes between a and b, else 0. */
    private static int clockChange(int a, int b) {
        java.util.TimeZone tz = java.util.TimeZone.getDefault();
        int before = tz.getOffset(a * 1000L);
        if (tz.getOffset(b * 1000L) == before) return 0;
        // a bar spans at most a day, which holds at most one change
        int lo = a, hi = b;
        while (hi - lo > 1) {
            int mid = lo + (hi - lo) / 2;
            if (tz.getOffset(mid * 1000L) == before) lo = mid; else hi = mid;
        }
        return hi;
    }

    private final java.util.Calendar cal = java.util.Calendar.getInstance();

    /**
     * Where a moment sits on its day's bar by the wall clock (06:00 is always a quarter), so every row
     * shares one scale and the hour marks, even on a 23- or 25-hour DST day. The next midnight is 1.
     */
    private float clockFraction(int t, int dayEnd) {
        if (t >= dayEnd) return 1f;
        cal.setTimeInMillis(t * 1000L);
        int sec = cal.get(java.util.Calendar.HOUR_OF_DAY) * 3600 + cal.get(java.util.Calendar.MINUTE) * 60 + cal.get(java.util.Calendar.SECOND);
        return sec / 86400f;
    }

    private static String weekday(int day) {
        return LocaleController.getInstance().getFormatterWeek().format(day * 1000L);
    }
}
