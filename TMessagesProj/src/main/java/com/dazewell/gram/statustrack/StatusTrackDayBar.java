package com.dazewell.gram.statustrack;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

/**
 * The day switcher over the tracking page's summary (#status-track): ‹ day ›. An arrow fades and stops
 * responding when there is no tracked day that way. Main thread only.
 */
public class StatusTrackDayBar extends FrameLayout {

    private final Theme.ResourcesProvider rp;
    private final ImageView prev;
    private final ImageView next;
    private final TextView label;
    private Runnable onPrev, onNext;

    public StatusTrackDayBar(Context context, Theme.ResourcesProvider rp) {
        super(context);
        this.rp = rp;
        prev = arrow(context, false);
        next = arrow(context, true);
        prev.setContentDescription(LocaleController.getString(R.string.StatusTrackPrevDay));
        next.setContentDescription(LocaleController.getString(R.string.StatusTrackNextDay));
        prev.setOnClickListener(v -> { if (onPrev != null) onPrev.run(); });
        next.setOnClickListener(v -> { if (onNext != null) onNext.run(); });
        label = new TextView(context);
        label.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        label.setTypeface(AndroidUtilities.bold());
        label.setGravity(Gravity.CENTER);
        label.setSingleLine(true);
        addView(prev, LayoutHelper.createFrame(48, 48, Gravity.LEFT | Gravity.CENTER_VERTICAL, 8, 0, 0, 0));
        addView(label, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER, 64, 0, 64, 0));
        addView(next, LayoutHelper.createFrame(48, 48, Gravity.RIGHT | Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
    }

    private ImageView arrow(Context context, boolean forward) {
        ImageView v = new ImageView(context);
        v.setImageResource(R.drawable.ic_ab_back);
        v.setScaleType(ImageView.ScaleType.CENTER);
        // the back arrow, mirrored, is the forward one
        if (forward) v.setRotation(180);
        v.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector, rp), Theme.RIPPLE_MASK_CIRCLE_20DP));
        return v;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(dp(56), MeasureSpec.EXACTLY));
    }

    /** null for a side with no tracked day */
    public void set(CharSequence day, Runnable onPrev, Runnable onNext) {
        this.onPrev = onPrev;
        this.onNext = onNext;
        label.setText(day);
        label.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, rp));
        int color = Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon, rp);
        for (ImageView v : new ImageView[]{prev, next}) v.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
        prev.setEnabled(onPrev != null);
        next.setEnabled(onNext != null);
        prev.setAlpha(onPrev != null ? 1f : 0.3f);
        next.setAlpha(onNext != null ? 1f : 0.3f);
    }
}
