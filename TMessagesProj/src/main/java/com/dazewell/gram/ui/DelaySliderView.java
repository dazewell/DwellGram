package com.dazewell.gram.ui;

import static org.telegram.messenger.LocaleController.formatPluralString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.SeekBarView;

/**
 * "No delay" to 5 minutes, in steps. {@link #getSeconds} returns what was set until the slider is dragged, even when that
 * is not one of the steps. A FrameLayout so that a sectioned sheet draws it as one card.
 */
public final class DelaySliderView extends FrameLayout {

    public static final int MAX_SECONDS = 300;
    private static final int[] STEPS = {0, 2, 5, 10, 15, 20, 25, 30, 60, MAX_SECONDS};

    private final TextView value;
    private final SeekBarView seekBar;
    private int seconds;

    /** {@code onDrag} runs on every step the user drags to, not on {@link #setSeconds}. */
    public DelaySliderView(Context context, CharSequence title, int seconds, Runnable onDrag, Theme.ResourcesProvider rp) {
        super(context);
        this.seconds = seconds;

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        addView(content, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 21, 8, 21, 0));

        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, rp));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        titleView.setGravity(Gravity.CENTER_VERTICAL);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        value = new TextView(context);
        value.setText(label(seconds));
        value.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, rp));
        value.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        value.setGravity(Gravity.CENTER_VERTICAL | (LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT));
        header.addView(value, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        seekBar = new SeekBarView(context, rp);
        seekBar.setReportChanges(true);
        seekBar.setSeparatorsCount(STEPS.length);
        seekBar.setDelegate(new SeekBarView.SeekBarViewDelegate() {
            @Override
            public void onSeekBarDrag(boolean stop, float progress) {
                DelaySliderView.this.seconds = STEPS[Math.round(progress * (STEPS.length - 1))];
                value.setText(label(DelaySliderView.this.seconds));
                if (onDrag != null) onDrag.run();
                if (stop) seekBar.setProgress(progressOf(DelaySliderView.this.seconds), true);
            }

            @Override
            public CharSequence getContentDescription() {
                return title + ", " + value.getText();
            }

            @Override
            public int getStepsCount() {
                return STEPS.length - 1;
            }
        });
        // 38dp elsewhere in the app; 48dp here clears the touch-target minimum
        content.addView(seekBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 13, 0, 13, 0));
        AndroidUtilities.doOnLayout(seekBar, () -> seekBar.setProgress(progressOf(this.seconds)));
    }

    public int getSeconds() {
        return seconds;
    }

    public void setSeconds(int seconds) {
        this.seconds = seconds;
        value.setText(label(seconds));
        seekBar.setProgress(progressOf(seconds), true);
    }

    private static float progressOf(int seconds) {
        int step = 0;
        for (int i = 0; i < STEPS.length; i++) {
            if (STEPS[i] <= seconds) step = i;
        }
        return step / (float) (STEPS.length - 1);
    }

    private static String label(int seconds) {
        if (seconds <= 0) return getString(R.string.EventScheduleNoDelay);
        if (seconds < 60 || seconds % 60 != 0) return formatPluralString("Seconds", seconds);
        return formatPluralString("Minutes", seconds / 60);
    }
}
