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
            float len = Math.max(1, end - day);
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
                float x1 = left + width * (a - day) / len, x2 = left + width * (b - day) / len;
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
            // the rest of today has not happened yet
            if (now > day && now < end) {
                float xn = left + width * (now - day) / len;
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
        // positions from the clock of the last row's day, so a 23- or 25-hour day still puts 6 at 06:00
        int labelDay = days.length > 0 ? days[days.length - 1] : 0;
        int labelEnd = days.length > 0 ? dayEnds[days.length - 1] : 86400;
        float labelLen = Math.max(1, labelEnd - labelDay);
        java.util.Calendar cal = java.util.Calendar.getInstance();
        for (int i = 0; i < marks.length; i++) {
            float f;
            if (i == 0) {
                f = 0;
            } else if (i == marks.length - 1) {
                f = 1;
            } else {
                cal.setTimeInMillis(labelDay * 1000L);
                cal.set(java.util.Calendar.HOUR_OF_DAY, i * 6);
                f = (cal.getTimeInMillis() / 1000L - labelDay) / labelLen;
            }
            float x = rtl ? right - width * f : left + width * f;
            float tw = text.measureText(marks[i]);
            float tx = Math.max(dp(4), Math.min(getMeasuredWidth() - dp(4) - tw, x - tw / 2f));
            canvas.drawText(marks[i], tx, y, text);
        }
    }

    private static String weekday(int day) {
        return LocaleController.getInstance().getFormatterWeek().format(day * 1000L);
    }
}
