package com.dazewell.gram.headertext;

import android.content.Context;
import android.graphics.Canvas;
import android.text.Layout;
import android.widget.TextView;

/** The pill after the chat title. Its background and size stay a plain TextView's; only the text can roll over. */
public final class HeaderPillView extends TextView {

    private final HeaderTextTransition transition = new HeaderTextTransition();

    public HeaderPillView(Context context) {
        super(context);
    }

    public void setTextAnimated(CharSequence value) {
        CharSequence from = getText();
        boolean animated = HeaderTextTransition.canAnimate(this, from, value);
        setText(value);
        if (animated) transition.start(this, from, value, value, getPaint(), true);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        Layout layout = getLayout();
        if (layout == null || !transition.isPlaying(getText())) {
            super.onDraw(canvas);
            return;
        }
        transition.draw(canvas, getCompoundPaddingLeft() + layout.getLineLeft(0), getBaseline() - layout.getLineBaseline(0), getCurrentTextColor());
    }
}
