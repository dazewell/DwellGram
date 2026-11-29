package com.dazewell.gram.composer;

import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.Layout;
import android.widget.TextView;

import java.util.WeakHashMap;

/**
 * Hides a selection or cursor handle whose line has scrolled into the message field's padding.
 *
 * Android only hides a handle once its line leaves the view's bounds, but the composer field keeps
 * 10dp of bottom padding where the text is already clipped. A scrolled selection could end on a line
 * nobody can see while its handle still hung over the tools row below. There is no public way to hide
 * one handle, so the hidden one gets an invisible copy of its drawable and the original comes back once
 * the line is in view again. Main thread only, like the field's own callbacks.
 */
public final class ComposerSelectionHandles {

    private static final WeakHashMap<TextView, State> states = new WeakHashMap<>();

    private ComposerSelectionHandles() {
    }

    private static final class State {
        final Drawable left;
        final Drawable right;
        final Drawable center;
        Drawable hiddenLeft;
        Drawable hiddenRight;
        Drawable hiddenCenter;
        boolean leftHidden;
        boolean rightHidden;
        boolean centerHidden;

        State(TextView field) {
            left = field.getTextSelectHandleLeft();
            right = field.getTextSelectHandleRight();
            center = field.getTextSelectHandle();
        }
    }

    public static void update(TextView field) {
        // setTextSelectHandle* is API 29; older devices keep the stock behaviour.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || field == null) {
            return;
        }
        Layout layout = field.getLayout();
        int start = field.getSelectionStart();
        int end = field.getSelectionEnd();
        State state = states.get(field);
        if (layout == null || start < 0 || end < 0) {
            if (state != null) {
                apply(field, state, false, false, false);
            }
            return;
        }
        if (state == null) {
            state = new State(field);
            states.put(field, state);
        }
        if (start > end) {
            int t = start;
            start = end;
            end = t;
        }
        boolean hideLeft = false;
        boolean hideRight = false;
        boolean hideCenter = false;
        if (start == end) {
            hideCenter = !lineVisible(field, layout, start);
        } else {
            // Mirrors Editor's choice: the start handle wears the left drawable unless it sits in an RTL run,
            // the end handle the right one, and the end handle reads the character before its offset.
            boolean startHidden = !lineVisible(field, layout, start);
            boolean endHidden = !lineVisible(field, layout, end);
            boolean startRtl = layout.isRtlCharAt(start);
            boolean endRtl = layout.isRtlCharAt(Math.max(end - 1, 0));
            boolean leftUsed = false;
            boolean rightUsed = false;
            boolean leftVisible = false;
            boolean rightVisible = false;
            if (startRtl) {
                rightUsed = true;
                rightVisible = !startHidden;
            } else {
                leftUsed = true;
                leftVisible = !startHidden;
            }
            if (endRtl) {
                leftUsed = true;
                leftVisible |= !endHidden;
            } else {
                rightUsed = true;
                rightVisible |= !endHidden;
            }
            // When both handles share a drawable, a visible one wins.
            hideLeft = leftUsed && !leftVisible;
            hideRight = rightUsed && !rightVisible;
        }
        probe(field, layout, start, end, hideLeft, hideRight, hideCenter);
        apply(field, state, hideLeft, hideRight, hideCenter);
    }

    // TEMP probe (#composer-handle-fix): logs geometry only, never text, and only when the decision changes.
    private static String lastProbe;
    private static boolean probeBegun;
    private static void probe(TextView field, Layout layout, int start, int end, boolean hl, boolean hr, boolean hc) {
        if (!probeBegun) {
            probeBegun = true;
            android.util.Log.i("NAX_SMOKE_composer-handle-fix", "NAX_SMOKE_composer-handle-fix BEGIN build=" + org.telegram.messenger.BuildVars.BUILD_VERSION_STRING + " sdk=" + Build.VERSION.SDK_INT);
        }
        int endLine = layout.getLineForOffset(Math.min(end, layout.getText().length()));
        String s = "NAX_SMOKE_composer-handle-fix sel=" + (end - start) + " lines=" + layout.getLineCount() + " endLine=" + endLine
                + " endBottom=" + layout.getLineBottom(endLine) + " totalPadTop=" + field.getTotalPaddingTop() + " scrollY=" + field.getScrollY()
                + " h=" + field.getHeight() + " padTop=" + field.getPaddingTop() + " padBottom=" + field.getPaddingBottom()
                + " transY=" + field.getTranslationY() + " hideL=" + hl + " hideR=" + hr + " hideC=" + hc;
        String key = s.substring(0, s.indexOf(" scrollY=")) + " hideL=" + hl + " hideR=" + hr + " hideC=" + hc;
        if (!key.equals(lastProbe)) {
            lastProbe = key;
            android.util.Log.i("NAX_SMOKE_composer-handle-fix", s);
        }
    }

    /** True while the bottom of the offset's line, where its handle points, is inside the field's text area. */
    private static boolean lineVisible(TextView field, Layout layout, int offset) {
        int line = layout.getLineForOffset(Math.min(offset, layout.getText().length()));
        int bottom = layout.getLineBottom(line) + field.getTotalPaddingTop() - field.getScrollY();
        int slop = org.telegram.messenger.AndroidUtilities.dp(2);
        return bottom > field.getPaddingTop() && bottom <= field.getHeight() - field.getPaddingBottom() + slop;
    }

    private static void apply(TextView field, State state, boolean hideLeft, boolean hideRight, boolean hideCenter) {
        if (hideLeft != state.leftHidden) {
            Drawable d = hideLeft ? (state.hiddenLeft = invisible(state.hiddenLeft, state.left)) : state.left;
            if (d != null) {
                field.setTextSelectHandleLeft(d);
                state.leftHidden = hideLeft;
            }
        }
        if (hideRight != state.rightHidden) {
            Drawable d = hideRight ? (state.hiddenRight = invisible(state.hiddenRight, state.right)) : state.right;
            if (d != null) {
                field.setTextSelectHandleRight(d);
                state.rightHidden = hideRight;
            }
            android.util.Log.i("NAX_SMOKE_composer-handle-fix", "NAX_SMOKE_composer-handle-fix applyR hide=" + hideRight + " set=" + (d != null)
                    + " readBack=" + (field.getTextSelectHandleRight() == d));
        }
        if (hideCenter != state.centerHidden) {
            Drawable d = hideCenter ? (state.hiddenCenter = invisible(state.hiddenCenter, state.center)) : state.center;
            if (d != null) {
                field.setTextSelectHandle(d);
                state.centerHidden = hideCenter;
            }
        }
    }

    /** A same-size drawable that draws nothing, so the handle keeps its hotspot while it is hidden. */
    private static Drawable invisible(Drawable cached, Drawable original) {
        if (cached != null) {
            return cached;
        }
        if (original == null) {
            return null;
        }
        return new Blank(original.getIntrinsicWidth(), original.getIntrinsicHeight());
    }

    // An alpha-0 copy of the real handle still drew on device: the handle view resets the alpha it draws with.
    // This one has nothing to draw, whatever alpha or tint it is given.
    private static final class Blank extends Drawable {
        private final int width;
        private final int height;

        Blank(int width, int height) {
            this.width = width;
            this.height = height;
        }

        @Override public void draw(@androidx.annotation.NonNull android.graphics.Canvas canvas) {
        }

        @Override public int getIntrinsicWidth() {
            return width;
        }

        @Override public int getIntrinsicHeight() {
            return height;
        }

        @Override public void setAlpha(int alpha) {
        }

        @Override public void setColorFilter(@androidx.annotation.Nullable android.graphics.ColorFilter colorFilter) {
        }

        @Override public int getOpacity() {
            return android.graphics.PixelFormat.TRANSPARENT;
        }
    }
}
