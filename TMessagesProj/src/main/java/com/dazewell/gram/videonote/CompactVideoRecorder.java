package com.dazewell.gram.videonote;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;

/**
 * The round video recorder's compact presentation: the live circle shrunk to the saved size (COMPACT_DP until pinched) and docked in the saved
 * corner (bottom left until moved), with the chat behind it left touchable. A recording opens compact only when the
 * camera-choice popup started it with Compact Recording on; the host passes that in at the fresh open and this
 * keeps it until the recorder is hidden for good, so pause, resume and an infinite rollover all keep it. Any other
 * recording opens full and can be collapsed from the same toggle.
 *
 * The camera surface is never resized. The presentation is a factor, 1 compact and 0 full, folded into the
 * transforms the host already animates: scale() multiplies the open/close scale, offsetX() adds to its
 * translationX, and blendY() mixes the docked position into its translationY. visibleBounds() is the one place the
 * resulting on-screen circle is computed, for hit tests, the arc, the hint and the send transition.
 *
 * A 48dp button expands it to the stock recorder and collapses it back without touching the capture. It keeps one
 * place in both, in the composer's record column above the flip's slot (RecordControlsColumn), so it never moves
 * under the finger. Expanding changes this recording only, never the saved setting.
 *
 * A two-finger touch that starts on the docked circle either resizes it, its outer corner staying on the dock, or
 * moves it: dragged, it follows the fingers and snaps to the nearest corner on release. Which one is decided once
 * per touch, so a pinch never moves it and a drag never resizes it. Size and corner are saved for every later
 * compact recording. Docked, that touch replaces the stock one-off pinch zoom; expanded, pinch still zooms. UI
 * thread only.
 */
public final class CompactVideoRecorder {

    public interface Host {
        // the host's open animation has settled and its camera is still its own, so the transforms are ours to set
        boolean canChangePresentation();

        // apply scale(), offsetX() and blendY() to the circle now
        void applyPresentation();

        // compact on or off: drop any gesture in flight and tell the chat, which owns the scrim
        void onPresentationChanged();

        // the dock moved under a settled circle (bar, insets or rotation): drop any gesture in flight
        void onDockMoved();

        // the composer's record column centre in the host's x, which the right-hand corners keep clear of; NaN
        // while there's no laid-out composer to measure
        float columnX();

        // the composer's view-once line in the host's y, under which the record column is: the top-right corner
        // reaches the screen edge only above it; NaN, as columnX
        float onceLine();
    }

    public static final int COMPACT_DP = 112;
    // the pinch's range; the top end also gives way to the full circle and to the room beside and above the dock
    private static final int MIN_DP = 72;
    private static final int MAX_DP = 280;
    private static final int EDGE_DP = 12;
    // a 48dp target around a 44dp disc, the size of the flip button it stacks on
    private static final int TOGGLE_DP = 48;
    private static final int FLIP_DP = 44;
    private static final int INSET_DP = (TOGGLE_DP - FLIP_DP) / 2;
    private static final long TOGGLE_MS = 220;
    // the locked record column's slot pitch, ChatActivityEnterView.ControlsView: lockSize dp(44) plus the dpf2(24)
    // gap it passes to RecordControlsColumn.update; the toggle's highest slot is two above the view-once line
    private static final int COLUMN_STEP_DP = 44 + 24;
    // the saved corner's bits; NaConfig stores 0..3 and anything else reads as bottom left
    private static final int CORNER_BOTTOM_LEFT = 0, CORNER_RIGHT = 1, CORNER_TOP = 2;
    // how far the fingers go before a two-finger touch is called a resize or a move
    private static final int SLOP_DP = 10;
    private static final int GESTURE_NONE = 0, GESTURE_PENDING = 1, GESTURE_RESIZE = 2, GESTURE_MOVE = 3, GESTURE_SPENT = 4;

    private final FrameLayout host;
    private final View circle;
    private final Host callback;
    private final ImageView toggle;
    private View[] expandedOnly = new View[0];
    private boolean glass;

    // the toggle is offered: every recording from its fresh open until end()
    private boolean available;
    // this recording has been compact, opened so or collapsed since; it fades on send. Cleared only by end()
    private boolean session;
    private boolean expanded;
    private float factor;
    private ValueAnimator animator;
    // the dock relative to the circle's layout centre, which a width-only relayout moves while the dock stays put
    private float lastOffsetX = Float.NaN, lastOffsetY = Float.NaN;
    private int lastSize = -1;
    // the docked diameter: the saved size, read at each fresh open, then the live one while a pinch runs
    private float sizePx = dp(COMPACT_DP);
    // the docked corner: the saved one, read at each fresh open, then wherever a move snapped it
    private int corner;
    // A two-finger touch on the docked circle stays PENDING until its fingers travel SLOP_DP, then locks to RESIZE
    // or MOVE by whichever of spread and travel was larger. SPENT holds the rest of a touch whose gesture is over
    // until the last finger lifts, so a finger left down can't go on to start a zoom or a hold.
    private int gesture = GESTURE_NONE;
    private int resizeId1 = -1, resizeId2 = -1;
    private float startX1, startY1, startX2, startY2;
    private float resizeStartDistance, resizeStartPx;
    private boolean resizeMoved;
    // the circle's centre less its dock's, factored in like the dock; nonzero only during a move and its snap
    private float dragX, dragY;
    private float moveStartX, moveStartY, moveStartCentroidX, moveStartCentroidY;
    private int moveTarget;
    private ValueAnimator snapAnimator;

    public CompactVideoRecorder(FrameLayout host, View circle, Host callback) {
        this.host = host;
        this.circle = circle;
        this.callback = callback;

        toggle = new ImageView(host.getContext()) {
            @Override
            public boolean onTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN && !RecordControlsColumn.shown(this)) {
                    return false; // scaled away with the column, but a scale-0 view still takes a touch on its bounds
                }
                return super.onTouchEvent(event);
            }

            @Override
            protected void onDraw(Canvas canvas) {
                canvas.save();
                RecordControlsColumn.sizeGlyph(canvas, this, RecordControlsColumn.TOGGLE_GLYPH_DP);
                super.onDraw(canvas);
                canvas.restore();
            }
        };
        toggle.setScaleType(ImageView.ScaleType.CENTER);
        toggle.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
        toggle.setVisibility(View.GONE);
        toggle.setOnClickListener(v -> {
            if (RecordControlsColumn.shown(toggle)) {
                setExpanded(!expanded);
            }
        });
        host.addView(toggle, LayoutHelper.createFrame(TOGGLE_DP, TOGGLE_DP, Gravity.LEFT | Gravity.TOP));
        updateToggleIcon();

        // padding (the recording bar), insets and the host re-picking the circle's size all arrive as relayouts,
        // which don't otherwise reach the transforms. Again once the pass is over: the composer's record column, which
        // the right-hand corners measure, is laid out after this view, so a width change reads its old place first
        host.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            refresh();
            host.post(this::refresh);
        });
    }

    // Re-applies the presentation if the dock or the circle's size moved under a settled circle. The host also
    // calls it once its open animation ends, since that animation's end values were fixed when it started.
    public void refresh() {
        if (!available || factor == 0f || !callback.canChangePresentation()) {
            return;
        }
        final float x = dockCenterX() - layoutCenterX(), y = dockCenterY() - layoutCenterY();
        final int size = circle.getLayoutParams() != null ? circle.getLayoutParams().width : 0;
        if (x != lastOffsetX || y != lastOffsetY || size != lastSize) {
            lastOffsetX = x;
            lastOffsetY = y;
            lastSize = size;
            if (gesture == GESTURE_MOVE) {
                // the drag was measured against the old dock: drop it back onto its corner, unsaved
                gesture = GESTURE_SPENT;
                dragX = dragY = 0f;
            }
            callback.onDockMoved();
            callback.applyPresentation();
        }
    }

    // For the host's open animation: settle on the current dock and size once it is done. A toggle that finished
    // during that animation could not apply its last frame, so an expanded end (factor 0) is applied here too.
    public Animator.AnimatorListener settleAfterOpen() {
        return new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                lastSize = -1;
                host.post(() -> {
                    if (session && factor == 0f && animator == null && callback.canChangePresentation()) {
                        callback.applyPresentation();
                    } else {
                        refresh();
                    }
                });
            }
        };
    }

    // For the host to put in the composer's record column, which places and scales it in both presentations.
    public View toggleButton() {
        return toggle;
    }

    // The same look as the flip button: its glyph tint, and its flat circle until the glass arrives.
    public void updateColors(int panelColor, int glyphColor) {
        toggle.setColorFilter(new PorterDuffColorFilter(glyphColor, PorterDuff.Mode.SRC_IN));
        if (!glass) {
            final android.graphics.drawable.ShapeDrawable flat = new android.graphics.drawable.ShapeDrawable(new android.graphics.drawable.shapes.OvalShape());
            flat.getPaint().setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(panelColor, 0xFF));
            toggle.setBackground(new android.graphics.drawable.InsetDrawable(flat, dp(INSET_DP)));
        }
    }

    // The recorder's glass, as the flip button and the flash row wear it. Once: every create() subscribes for good.
    public void setGlass(org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory factory,
                         org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundColorProvider colorProvider) {
        if (glass) {
            return;
        }
        glass = true;
        final org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable drawable = RecordControlsColumn.chipGlass(factory, toggle, colorProvider);
        drawable.setPadding(dp(INSET_DP));
        toggle.setBackground(drawable);
    }

    // The camera controls that only the full recorder shows: flash, zoom, infinite and the brightness arm.
    public void hideWhenCompact(View... views) {
        expandedOnly = views;
        updateControls();
    }

    // A fresh camera open. compact is the composer's snapshot of the popup choice; anything else opens full,
    // and can still be collapsed from its toggle, as infinite recording can be turned on mid-recording. offered is
    // false for a host without the chat's dock padding and guards (a story reply): the recorder stays stock there.
    public void begin(boolean compact, boolean offered) {
        cancelAnimator();
        cancelSnap();
        compact &= offered;
        available = offered;
        session = compact;
        expanded = !compact;
        factor = compact ? 1f : 0f;
        lastOffsetX = lastOffsetY = Float.NaN;
        lastSize = -1;
        gesture = GESTURE_NONE;
        resizeId1 = resizeId2 = -1;
        dragX = dragY = 0f;
        final int savedDp = xyz.nextalone.nagram.NaConfig.INSTANCE.getCompactVideoRecordingSize().Int();
        sizePx = dp(Math.max(MIN_DP, Math.min(MAX_DP, savedDp)));
        final int savedCorner = xyz.nextalone.nagram.NaConfig.INSTANCE.getCompactVideoRecordingCorner().Int();
        corner = savedCorner >= 0 && savedCorner <= (CORNER_RIGHT | CORNER_TOP) ? savedCorner : CORNER_BOTTOM_LEFT;
        toggle.setVisibility(offered ? View.VISIBLE : View.GONE);
        if (!RecordControlsColumn.owns(toggle)) {
            toggle.setAlpha(0f);
        }
        updateToggleIcon();
        updateControls();
    }

    // The recorder is hidden for good: sent, discarded or torn down.
    public void end() {
        if (!available && factor == 0f) {
            return;
        }
        cancelAnimator();
        cancelSnap();
        finishGesture(false); // hidden mid-pinch (the recording limit): keep the size it reached; a move is dropped
        gesture = GESTURE_NONE;
        dragX = dragY = 0f;
        available = false;
        session = false;
        expanded = false;
        factor = 0f;
        if (!RecordControlsColumn.owns(toggle)) {
            toggle.setVisibility(View.GONE); // in the record column it leaves with the composer's stack, not now
        }
        updateControls();
    }

    public boolean isSession() {
        return session;
    }

    public boolean isCompact() {
        return available && !expanded;
    }

    public float scale() {
        final int size = circle.getLayoutParams() != null ? circle.getLayoutParams().width : 0;
        if (factor == 0f || size <= 0) {
            return 1f;
        }
        final float target = Math.min(1f, compactPx() / (float) size);
        return 1f + (target - 1f) * factor;
    }

    public float offsetX() {
        if (factor == 0f) {
            return 0f;
        }
        return factor * (dockCenterX() + dragX - layoutCenterX());
    }

    // stockY is the host's own translationY for the circle; animY its open/close slide, which the dock keeps
    public float blendY(float stockY, float animY) {
        if (factor == 0f) {
            return stockY;
        }
        final float docked = dockCenterY() + dragY - layoutCenterY() + animY;
        return stockY + (docked - stockY) * factor;
    }

    // Where the circle really is on screen, in the host's coordinates, with every transform the host and this
    // apply, whatever the pivot. The host keeps it at the centre while docked (setVisibility, then
    // applyPresentation after a size change); the stock send transition moves it, and never runs for a compact
    // recording.
    public static void visibleBounds(View circle, RectF out) {
        final float w = circle.getMeasuredWidth(), h = circle.getMeasuredHeight();
        final float px = circle.getPivotX(), py = circle.getPivotY();
        final float sx = circle.getScaleX(), sy = circle.getScaleY();
        final float left = circle.getX() + px - px * sx;
        final float top = circle.getY() + py - py * sy;
        out.set(left, top, left + w * sx, top + h * sy);
    }

    // The host's dispatchTouchEvent asks this first. While compact, a touch that starts away from the circle and
    // the toggle is refused before the host can claim it, so the chat behind gets it whole. Once accepted, the
    // rest of that touch is the host's as usual.
    public boolean acceptsDown(MotionEvent ev) {
        if (ev.getActionMasked() != MotionEvent.ACTION_DOWN || !isCompact()) {
            return true;
        }
        visibleBounds(circle, AndroidUtilities.rectTmp);
        // the recording arc's 8dp ring is part of the target
        AndroidUtilities.rectTmp.inset(-dp(8), -dp(8));
        if (AndroidUtilities.rectTmp.contains(ev.getX(), ev.getY())) {
            return true;
        }
        // in the record column the toggle is above this view and takes its own touches first
        if (toggle.getVisibility() == View.VISIBLE && !RecordControlsColumn.owns(toggle)) {
            final float x = toggle.getX(), y = toggle.getY();
            return ev.getX() >= x && ev.getX() < x + toggle.getWidth() && ev.getY() >= y && ev.getY() < y + toggle.getHeight();
        }
        return false;
    }

    // The host's onTouchEvent asks this before its own pinch zoom. A second finger landing while docked starts a
    // resize or a move instead (the first finger's DOWN already had to land on the circle, per acceptsDown), and
    // every event of it is consumed here. Returns false for anything else, which the host handles as before.
    public boolean onResizeTouch(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_POINTER_DOWN:
                if (gesture == GESTURE_NONE && ev.getPointerCount() == 2 && isCompact() && animator == null && callback.canChangePresentation()) {
                    // a grab mid-snap takes the circle from where it is; finishGesture settles whatever is left
                    cancelSnap();
                    resizeId1 = ev.getPointerId(0);
                    resizeId2 = ev.getPointerId(1);
                    startX1 = ev.getX(0);
                    startY1 = ev.getY(0);
                    startX2 = ev.getX(1);
                    startY2 = ev.getY(1);
                    resizeStartDistance = Math.max(1f, (float) Math.hypot(startX2 - startX1, startY2 - startY1));
                    resizeStartPx = compactPx();
                    resizeMoved = false;
                    gesture = GESTURE_PENDING;
                }
                return gesture != GESTURE_NONE;
            case MotionEvent.ACTION_MOVE: {
                if (gesture == GESTURE_NONE || resizeId1 < 0) {
                    return gesture != GESTURE_NONE;
                }
                final int i1 = ev.findPointerIndex(resizeId1), i2 = ev.findPointerIndex(resizeId2);
                if (i1 < 0 || i2 < 0 || !isCompact() || !callback.canChangePresentation()) {
                    finishGesture(false);
                    return true;
                }
                final float x1 = ev.getX(i1), y1 = ev.getY(i1), x2 = ev.getX(i2), y2 = ev.getY(i2);
                if (gesture == GESTURE_PENDING) {
                    // travel is how far the fingers' midpoint went, spread how far they went apart (or turned). A
                    // pinch with one thumb still moves the midpoint exactly as far as the spread, so a tie is a pinch,
                    // and a move needs the fingers clearly going together. Biased to resize on purpose: a drag taken
                    // for a resize does nothing under the 5% filter, while a pinch taken for a move slides the circle.
                    final float travel = (float) Math.hypot((x1 + x2 - startX1 - startX2) / 2f, (y1 + y2 - startY1 - startY2) / 2f);
                    final float spread = (float) Math.hypot(x2 - x1 - (startX2 - startX1), y2 - y1 - (startY2 - startY1)) / 2f;
                    if (Math.max(travel, spread) < dp(SLOP_DP)) {
                        return true;
                    }
                    if (travel > 2f * spread) {
                        gesture = GESTURE_MOVE;
                        // from here, so the circle doesn't jump by the slop
                        moveStartX = dockCenterX() + dragX;
                        moveStartY = dockCenterY() + dragY;
                        moveStartCentroidX = (x1 + x2) / 2f;
                        moveStartCentroidY = (y1 + y2) / 2f;
                        moveTarget = corner;
                    } else {
                        gesture = GESTURE_RESIZE;
                    }
                }
                if (gesture == GESTURE_MOVE) {
                    moveTo(moveStartX + (x1 + x2) / 2f - moveStartCentroidX, moveStartY + (y1 + y2) / 2f - moveStartCentroidY);
                    return true;
                }
                if (gesture != GESTURE_RESIZE) {
                    return true;
                }
                final float ratio = (float) Math.hypot(x2 - x1, y2 - y1) / resizeStartDistance;
                // two fingers resting on the circle aren't a resize, and mustn't save a size clamped to today's room
                resizeMoved |= Math.abs(ratio - 1f) > 0.05f;
                if (!resizeMoved) {
                    return true;
                }
                final float next = clampSize(resizeStartPx * ratio);
                if (next != sizePx) {
                    sizePx = next;
                    callback.applyPresentation();
                    // the dock moved with the size; keep refresh() from reading that as a relayout
                    lastOffsetX = dockCenterX() - layoutCenterX();
                    lastOffsetY = dockCenterY() - layoutCenterY();
                }
                return true;
            }
            case MotionEvent.ACTION_POINTER_UP:
                if (gesture != GESTURE_NONE) {
                    final int id = ev.getPointerId(ev.getActionIndex());
                    if (id == resizeId1 || id == resizeId2) {
                        finishGesture(true);
                    }
                }
                return gesture != GESTURE_NONE;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (gesture != GESTURE_NONE) {
                    finishGesture(true);
                    gesture = GESTURE_NONE;
                    return true;
                }
                return false;
            default:
                return gesture != GESTURE_NONE;
        }
    }

    // The touch's gesture is over. A resize saves the size it reached; a move snaps to the corner it was nearest
    // and saves that. Without snap (hidden, or no longer docked) a move just drops back onto its corner. The
    // gesture stays SPENT until the last finger lifts.
    private void finishGesture(boolean snap) {
        if (resizeId1 < 0) {
            return;
        }
        resizeId1 = resizeId2 = -1;
        final int was = gesture;
        gesture = GESTURE_SPENT;
        snap &= isCompact() && callback.canChangePresentation();
        if (was == GESTURE_MOVE || dragX != 0f || dragY != 0f) {
            // also a resize or a rest that grabbed the circle mid-snap: it finishes the trip
            if (snap) {
                snapTo(was == GESTURE_MOVE ? moveTarget : corner);
            } else {
                dragX = dragY = 0f;
                if (callback.canChangePresentation()) {
                    callback.applyPresentation();
                }
            }
        }
        if (was != GESTURE_RESIZE || !resizeMoved) {
            return;
        }
        sizePx = compactPx();
        final int sizeDp = Math.round(sizePx / AndroidUtilities.density);
        if (sizeDp != xyz.nextalone.nagram.NaConfig.INSTANCE.getCompactVideoRecordingSize().Int()) {
            xyz.nextalone.nagram.NaConfig.INSTANCE.getCompactVideoRecordingSize().setConfigInt(sizeDp);
        }
    }

    // Puts the circle's centre at x, y, kept within the four docks and off the record column, and notes the corner
    // it would snap to. The column is an obstacle, not a wall: above it the circle reaches the screen edge.
    private void moveTo(float x, float y) {
        final float minX = dockCenterX(CORNER_BOTTOM_LEFT), wallX = wallX(), maxX = edgeX();
        final float minY = dockCenterY(CORNER_TOP), maxY = dockCenterY(CORNER_BOTTOM_LEFT), freeY = freeY();
        float cx = Math.max(minX, Math.min(maxX, x)), cy = Math.max(minY, Math.min(maxY, y));
        if (cx > wallX && cy > freeY) {
            // into the column: it stops on the side it came from, on top if it was above, else beside it
            if (dockCenterX() + dragX > wallX && freeY >= minY) {
                cy = freeY;
            } else {
                cx = wallX;
            }
        }
        dragX = cx - dockCenterX();
        dragY = cy - dockCenterY();
        final int target = (cx > (minX + wallX) / 2f ? CORNER_RIGHT : 0) | (cy < (minY + maxY) / 2f ? CORNER_TOP : 0);
        if (target != moveTarget) {
            moveTarget = target;
            // the one sign the snap target changed; follows the system's touch feedback setting
            host.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        }
        callback.applyPresentation();
    }

    // Docks at target, saved, and glides there from wherever the circle is now.
    private void snapTo(int target) {
        final float x = dockCenterX() + dragX, y = dockCenterY() + dragY;
        if (target != corner) {
            corner = target;
            if (target != xyz.nextalone.nagram.NaConfig.INSTANCE.getCompactVideoRecordingCorner().Int()) {
                xyz.nextalone.nagram.NaConfig.INSTANCE.getCompactVideoRecordingCorner().setConfigInt(target);
            }
        }
        final float fromX = x - dockCenterX(), fromY = y - dockCenterY();
        // the dock moved with the corner; keep refresh() from reading that as a relayout
        lastOffsetX = dockCenterX() - layoutCenterX();
        lastOffsetY = dockCenterY() - layoutCenterY();
        dragX = fromX;
        dragY = fromY;
        if (fromX == 0f && fromY == 0f) {
            callback.applyPresentation();
            return;
        }
        final ValueAnimator snap = ValueAnimator.ofFloat(1f, 0f);
        snapAnimator = snap;
        snap.addUpdateListener(a -> {
            final float f = (float) a.getAnimatedValue();
            dragX = fromX * f;
            dragY = fromY * f;
            if (callback.canChangePresentation()) {
                callback.applyPresentation();
            }
        });
        snap.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (animation == snapAnimator) {
                    snapAnimator = null;
                }
            }
        });
        snap.setDuration(TOGGLE_MS);
        snap.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        snap.start();
    }

    // Stops a snap where it is; the caller decides what becomes of the drag it left.
    private void cancelSnap() {
        if (snapAnimator != null) {
            final ValueAnimator a = snapAnimator;
            snapAnimator = null;
            a.cancel();
        }
    }

    // Where the hold-to-send label goes: under a circle docked at the top, and nowhere while it is being moved.
    public int labelSide() {
        if (!isCompact()) {
            return VideoHoldToSend.LABEL_ABOVE;
        }
        if (gesture == GESTURE_MOVE) {
            return VideoHoldToSend.LABEL_HIDDEN;
        }
        return (corner & CORNER_TOP) != 0 ? VideoHoldToSend.LABEL_BELOW : VideoHoldToSend.LABEL_ABOVE;
    }

    // Follows the circle's fades, which the host and the chat animate on it directly.
    public void onCircleAlpha(float alpha) {
        if (available && !RecordControlsColumn.owns(toggle)) {
            toggle.setAlpha(alpha);
        }
    }

    private void setExpanded(boolean expand) {
        if (!available || expanded == expand || !callback.canChangePresentation()) {
            return;
        }
        expanded = expand;
        if (!expand) {
            session = true;
        }
        // a move or its snap ends here; collapsing again lands on the saved corner
        cancelSnap();
        dragX = dragY = 0f;
        if (gesture == GESTURE_MOVE) {
            gesture = GESTURE_SPENT;
        }
        updateToggleIcon();
        updateControls();
        callback.onPresentationChanged();
        cancelAnimator();
        animator = ValueAnimator.ofFloat(factor, expand ? 0f : 1f);
        animator.addUpdateListener(a -> {
            factor = (float) a.getAnimatedValue();
            if (callback.canChangePresentation()) {
                callback.applyPresentation();
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (animation == animator) {
                    animator = null;
                }
            }
        });
        animator.setDuration(TOGGLE_MS);
        animator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        animator.start();
    }

    private void cancelAnimator() {
        if (animator != null) {
            final ValueAnimator a = animator;
            animator = null;
            a.cancel();
        }
    }

    private void updateControls() {
        final int visibility = isCompact() ? View.INVISIBLE : View.VISIBLE;
        for (View v : expandedOnly) {
            if (v != null) {
                v.setVisibility(visibility);
            }
        }
    }

    private void updateToggleIcon() {
        toggle.setImageResource(expanded ? R.drawable.baseline_fullscreen_exit_24 : R.drawable.baseline_fullscreen_24);
        toggle.setContentDescription(LocaleController.getString(expanded ? R.string.AccDescrCompactRecordingCollapse : R.string.AccDescrCompactRecordingExpand));
    }

    // The docked diameter as it can be drawn now: the saved or pinched size, within MIN_DP and the room the dock has.
    private float compactPx() {
        return clampSize(sizePx);
    }

    private float clampSize(float px) {
        float max = dp(MAX_DP);
        final int full = circle.getLayoutParams() != null ? circle.getLayoutParams().width : 0;
        if (full > 0) {
            max = Math.min(max, full);
        }
        if (host.getMeasuredWidth() > 0) {
            final androidx.core.graphics.Insets safe = safeInsets();
            // beside it: the edge gap, and a toggle's width with a gap either side, which keeps it clear of the record
            // column on the right; above it: up to the action bar,
            // less the hold-to-send label's room over the circle, or under it in a top corner
            final float width = host.getMeasuredWidth() - safe.left - safe.right - dp(EDGE_DP * 3 + TOGGLE_DP);
            final float height = host.getMeasuredHeight() - host.getPaddingBottom() - dockTop() - dp(64);
            max = Math.min(max, Math.min(width, height));
        }
        return Math.max(dp(MIN_DP), Math.min(max, px));
    }

    private float layoutCenterX() {
        return circle.getWidth() > 0 ? circle.getLeft() + circle.getWidth() / 2f : host.getMeasuredWidth() / 2f;
    }

    private float layoutCenterY() {
        return circle.getHeight() > 0 ? circle.getTop() + circle.getHeight() / 2f : (host.getMeasuredHeight() - host.getPaddingBottom()) / 2f;
    }

    private float dockCenterX() {
        return dockCenterX(corner);
    }

    private float dockCenterY() {
        return dockCenterY(corner);
    }

    // Left: EDGE_DP in from the edge. Right: EDGE_DP in from the screen edge where the circle clears the top of the
    // record column, else EDGE_DP short of the column's 48dp target. Kept clear of the system bars and a cutout.
    private float dockCenterX(int at) {
        if ((at & CORNER_RIGHT) == 0) {
            return leftX();
        }
        return dockCenterY(at) <= freeY() ? edgeX() : wallX();
    }

    private float leftX() {
        final float half = compactPx() / 2f;
        return Math.min(safeInsets().left + dp(EDGE_DP) + half, Math.max(half, host.getMeasuredWidth() - half));
    }

    // The furthest right beside the record column; never left of the left dock.
    private float wallX() {
        final float half = compactPx() / 2f;
        float column = callback.columnX();
        if (Float.isNaN(column)) {
            // the flip's own fallback, so a first recording, whose column isn't laid out yet, doesn't step
            column = host.getMeasuredWidth() - AndroidUtilities.dp2(26);
        }
        final float x = Math.max(safeInsets().left + dp(EDGE_DP) + half, column - dp(TOGGLE_DP / 2f + EDGE_DP) - half);
        return Math.min(x, Math.max(half, host.getMeasuredWidth() - half));
    }

    // The furthest right above the record column.
    private float edgeX() {
        final float half = compactPx() / 2f;
        final float x = host.getMeasuredWidth() - safeInsets().right - dp(EDGE_DP) - half;
        return Math.max(wallX(), Math.min(x, Math.max(half, host.getMeasuredWidth() - half)));
    }

    // The lowest the circle's centre goes and still clears the top of the record column, with the toggle at its
    // highest slot; -inf with no composer to measure, so the column then walls off the whole right side.
    private float freeY() {
        final float once = callback.onceLine();
        if (Float.isNaN(once)) {
            return Float.NEGATIVE_INFINITY;
        }
        return once - dp(2 * COLUMN_STEP_DP + TOGGLE_DP / 2f + EDGE_DP) - compactPx() / 2f;
    }

    // Bottom: above the recording bar, which the host keeps as its bottom padding (that padding already ends 12dp
    // above the bar). Top: under the action bar, per dockTop().
    private float dockCenterY(int at) {
        final float half = compactPx() / 2f;
        final float top = dockTop();
        final float y = (at & CORNER_TOP) != 0 ? top + half : host.getMeasuredHeight() - host.getPaddingBottom() - half;
        return Math.min(Math.max(y, top + half), Math.max(top + half, host.getMeasuredHeight() - half));
    }

    // the highest the docked circle may reach, in the host's coordinates: 8dp under the action bar
    private float dockTop() {
        final int[] location = new int[2];
        host.getLocationInWindow(location);
        return Math.max(safeInsets().top, AndroidUtilities.statusBarHeight) + ActionBar.getCurrentActionBarHeight() - location[1] + dp(8);
    }

    private androidx.core.graphics.Insets safeInsets() {
        final WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(host);
        if (insets == null) {
            return androidx.core.graphics.Insets.NONE;
        }
        return insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
    }
}
