package com.dazewell.gram.headertext;

import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.SimpleTextView;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.CubicBezierInterpolator;

/**
 * Plays a text change inside a view that otherwise draws its text itself: the changed characters roll over and the rest
 * slides to its new place, so a proportional font no longer makes the line hop. The view keeps holding the real text,
 * so everything that measures or reads it sees the new value at once. UI thread only, one instance per view.
 */
public final class HeaderTextTransition implements Drawable.Callback {

    private final AnimatedTextView.AnimatedTextDrawable drawable = new AnimatedTextView.AnimatedTextDrawable(false, false, false, false, true);
    private View view;
    private CharSequence target;
    private boolean centered;

    public HeaderTextTransition() {
        drawable.setAllowCancel(true);
        drawable.setIncludeFontPadding(false);
        drawable.centerY = false;
        // Its own bounds stay empty, see draw(), so the parts need a width to lay out in; what doesn't fit is never animated
        drawable.setOverrideFullWidth(AndroidUtilities.dp(2000));
        drawable.setAnimationProperties(.3f, 0, 320, CubicBezierInterpolator.EASE_OUT_QUINT);
        drawable.setCallback(this);
    }

    /** Sets the header's status line. It jumps as before when it can't be seen, carries an icon or is too long to fit. */
    public void setText(SimpleTextView line, CharSequence value, boolean animated, boolean centered) {
        Layout before = line.getLayout();
        animated = animated && before != null && canAnimate(line, line.getText(), value) && fits(line);
        if (line.setText(value) && animated && line.getLayout() != null && fits(line)) {
            // The layouts' own texts, because the line swaps emoji for images on the way there
            start(line, before.getText(), line.getLayout().getText(), value, line.getPaint(), centered);
        }
    }

    /** False when nothing is playing and the line has to draw itself. */
    public boolean draw(Canvas canvas, SimpleTextView line) {
        // getTextStartX() is in the parent's coordinates
        return isPlaying(line.getText()) && line.getSideDrawablesSize() == 0
                && draw(canvas, line.getTextStartX() - (int) line.getX(), line.getPaddingTop(), line.getPaint().getColor());
    }

    static boolean canAnimate(View view, CharSequence from, CharSequence to) {
        return view.isAttachedToWindow() && view.isLaidOut() && view.isShown()
                && !TextUtils.isEmpty(from) && !TextUtils.isEmpty(to)
                // Joined letters come apart where the text is split into parts
                && !AndroidUtilities.isRTL(from) && !AndroidUtilities.isRTL(to);
    }

    private static boolean fits(SimpleTextView line) {
        return line.getSideDrawablesSize() == 0 && line.getTextWidth() <= line.getMaxTextWidth() - line.getPaddingLeft() - line.getPaddingRight();
    }

    void start(View view, CharSequence from, CharSequence to, CharSequence target, TextPaint paint, boolean centered) {
        // The globe's span is new on every refresh, so the same characters come back as a change and would cut a running roll
        if (TextUtils.equals(from, to)) return;
        this.view = view;
        this.centered = centered;
        this.target = target;
        drawable.getPaint().set(paint);
        drawable.setGravity(centered ? Gravity.CENTER_HORIZONTAL : Gravity.LEFT);
        drawable.setText(from, false);
        drawable.setText(to, true);
        view.invalidate();
    }

    /** Compared by text, so a plain setText() on the view ends the transition without having to know about it. */
    boolean isPlaying(CharSequence current) {
        return drawable.isAnimating() && TextUtils.equals(target, current);
    }

    /** {@code left} and {@code top} are where the view itself would draw the new text, so handing back to it moves nothing. */
    boolean draw(Canvas canvas, float left, float top, int color) {
        drawable.setTextColor(color);
        canvas.save();
        // With empty bounds a centered drawable draws around x = 0
        canvas.translate(centered ? left + drawable.getAnimateToWidth() / 2f : left, top);
        drawable.draw(canvas);
        canvas.restore();
        return true;
    }

    @Override
    public void invalidateDrawable(@NonNull Drawable who) {
        if (view != null) view.invalidate();
    }

    @Override
    public void scheduleDrawable(@NonNull Drawable who, @NonNull Runnable what, long when) {
    }

    @Override
    public void unscheduleDrawable(@NonNull Drawable who, @NonNull Runnable what) {
    }
}
