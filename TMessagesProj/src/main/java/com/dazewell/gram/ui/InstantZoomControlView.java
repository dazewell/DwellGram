package com.dazewell.gram.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.core.graphics.ColorUtils;

import com.dazewell.gram.videonote.CameraMemo;
import com.dazewell.gram.videonote.CameraMemoZoom;
import com.dazewell.gram.videonote.RecordControlsColumn;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.ChatActivityEnterView;
import org.telegram.ui.Components.InstantCameraView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundColorProvider;

/**
 * #video-zoom: the round video recorder's zoom, the camera memo's own (CameraMemoZoom): a row of stops under the
 * circle, tap one to jump, hold or slide to turn the row into a ruler. The camera flip is a button of its own, since
 * the hold's sideways swipe only works mid-recording and only with its gestures on; the recorder adds it
 * (flipButton) to the column of the composer's view-once and pause buttons, so the row stays centred. In a chat
 * that column places and scales it (RecordControlsColumn); elsewhere this view does, from setFlipLine and setFlipColumn.
 *
 * The view is the row's 56dp band. Only a stop or the open ruler take a touch; anything else falls through to the
 * recorder.
 */
@SuppressLint("ViewConstructor")
public class InstantZoomControlView extends FrameLayout {

    public static final int HEIGHT_DP = 56;
    private static final int FLIP_DP = 44;
    private static final int COLUMN_DP = 56; // the composer's view-once and pause buttons, centred 26dp in from the right edge
    private static final int COLUMN_GAP_DP = 24; // between those two, ChatActivityEnterView.ControlsView.onDraw

    private final CameraMemoZoom zoom;
    private final ImageView flip;
    private boolean glass;
    private boolean compact;
    private float leftReserve;
    private float rowCenterY;
    private float columnX = Float.NaN; // the composer's view-once column, from onceColumn
    private boolean inColumn; // RecordControlsColumn owns the flip's position, scale and alpha

    private boolean relayoutPending;
    private final RectF rect = new RectF();

    public InstantZoomControlView(Context context, InstantCameraView camera, int chipBackgroundColor, int glyphColor) {
        super(context);
        flip = new ImageView(context) {
            @Override
            public boolean onTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN && (!live() || !RecordControlsColumn.shown(this))) {
                    return false; // scaled away with the column, but a scale-0 view still takes a touch on its bounds
                }
                return super.onTouchEvent(event);
            }

            @Override
            protected void onDraw(Canvas canvas) {
                canvas.save();
                RecordControlsColumn.sizeGlyph(canvas, this, RecordControlsColumn.FLIP_GLYPH_DP);
                super.onDraw(canvas);
                canvas.restore();
            }
        };
        flip.setScaleType(ImageView.ScaleType.CENTER);
        flip.setImageResource(R.drawable.camera_revert1);
        flip.setContentDescription(LocaleController.getString(R.string.AccDescrSwitchCamera));
        ScaleStateListAnimator.apply(flip);

        zoom = new CameraMemoZoom(context, new CameraMemoZoom.Host() {
            @Override
            public float[] zoom() {
                return camera.getCoverZoom();
            }

            @Override
            public float[] stops() {
                return camera.getCoverZoomStops();
            }

            @Override
            public void setZoom(float ratio, boolean animate) {
                camera.setCoverZoom(ratio, animate);
            }
        });
        zoom.setRowBand(AndroidUtilities.dp(HEIGHT_DP));
        zoom.setRulerMode(true);
        zoom.setPassOutsideDial(true);
        // a layout change asked for mid-gesture (the keyboard, recording starting) waits for the finger to lift,
        // so the stop under it doesn't slide away. The zoom read is re-done too: a tap's animation still running
        // when a hold took over was dropped while the finger was down
        zoom.setOnGestureEnd(() -> {
            zoom.sync(true);
            if (relayoutPending) {
                relayoutPending = false;
                layoutRow();
            }
        });
        addView(zoom, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        zoom.setRowSelectionInset(AndroidUtilities.dp(2));
        updateColors(chipBackgroundColor, glyphColor);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN && !live()) {
            return false;
        }
        return super.dispatchTouchEvent(ev);
    }

    // faded out for the paused preview or the close, but still laid out: an unseen stop or flip mustn't fire. Under the
    // camera memo's cover, whose crop forwards into the recorder, the cover's own zoom is the one
    private boolean live() {
        return getAlpha() >= 0.01f && !CameraMemo.covers(getParent() instanceof View ? (View) getParent() : null);
    }

    public void setOnSwitchCamera(Runnable onSwitch) {
        flip.setOnClickListener(v -> {
            if (!live() || !RecordControlsColumn.shown(flip)) {
                return;
            }
            if (zoom.isDialOpen()) {
                zoom.dismiss(); // a flip would rebuild the row from the other camera's range under the open ruler
                return;
            }
            onSwitch.run();
        });
        flip.setClickable(getAlpha() >= 0.01f);
    }

    /** The flip button, for the recorder to add beside this view; it fades and slides with it, unless a chat's record column has it. */
    public View flipButton() {
        return flip;
    }

    @Override
    public void setAlpha(float alpha) {
        super.setAlpha(alpha);
        if (flip == null || inColumn) {
            return; // the super constructor, before it exists; or the composer's record column shows it now
        }
        flip.setAlpha(alpha);
        flip.setClickable(alpha >= 0.01f); // a faded one lets the touch through, as this view does
        flip.setImportantForAccessibility(alpha >= 0.01f ? IMPORTANT_FOR_ACCESSIBILITY_AUTO : IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override
    public void setTranslationX(float translationX) {
        super.setTranslationX(translationX);
        if (flip != null && !inColumn && getWidth() > 0) {
            flip.setTranslationX(translationX + flipCenterOffset(getWidth()));
        }
    }

    /** Centres the flip on the view-once and pause column, one gap above the view-once line (in the recorder's centre-relative px). */
    public void setFlipLine(float onceLine) {
        if (inColumn) {
            return;
        }
        flip.setTranslationY(onceLine - AndroidUtilities.dp(FLIP_DP + COLUMN_GAP_DP));
    }

    // re-read the recorder's colors so the row follows a live theme flip; the recorder owns the glyph color so
    // these and its flash row always share one tint
    public void updateColors(int chipBackgroundColor, int glyphColor) {
        flip.setColorFilter(new PorterDuffColorFilter(glyphColor, PorterDuff.Mode.SRC_IN));
        zoom.setRowColors(ColorUtils.setAlphaComponent(glyphColor, 0x99), glyphColor, ColorUtils.setAlphaComponent(glyphColor, 0x2E), false);
        if (!glass) {
            // no glass to sit on: the flat message-panel color the flash button's background falls back to
            final int flat = ColorUtils.setAlphaComponent(chipBackgroundColor, 0xFF);
            flip.setBackground(Theme.createCircleDrawable(AndroidUtilities.dp(FLIP_DP), flat));
            zoom.setRowBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(20), flat));
        }
    }

    // the recorder's glass, the same the flash row sits on; called once, because every create() adds a position
    // subscription that can't be taken back
    public void setButtonsBackground(BlurredBackgroundDrawableViewFactory factory, BlurredBackgroundColorProvider colorProvider) {
        if (glass) {
            return;
        }
        glass = true;
        flip.setBackground(com.dazewell.gram.videonote.RecordControlsColumn.chipGlass(factory, flip, colorProvider));
        final BlurredBackgroundDrawable rowGlass = factory.create(zoom, colorProvider);
        rowGlass.setRadius(AndroidUtilities.dp(20));
        zoom.setRowBackground(rowGlass);
    }

    /** Re-reads the camera's zoom. Camera1 (wholeSteps) turns the dial by whole x, as dazewell chose for it. */
    public void sync(boolean wholeSteps) {
        zoom.setWholeSteps(wholeSteps);
        zoom.sync(true);
    }

    public boolean hasRow() {
        return zoom.hasRow();
    }

    public boolean isDialOpen() {
        return zoom.isDialOpen();
    }

    public boolean isTouching() {
        return zoom.isTouching();
    }

    /** Observe before sibling controls can consume a touch outside the ruler. */
    public void onRecorderTouch(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN && zoom.isDialOpen()
                && !zoom.isInDial(event.getX() - getX() - zoom.getX(), event.getY() - getY() - zoom.getY())
                && (inColumn || !contains(flip, event.getX(), event.getY()))) { // in the column its touches never come here
            zoom.dismiss();
        }
    }

    private static boolean contains(View view, float x, float y) {
        return x >= view.getX() && x < view.getX() + view.getWidth()
                && y >= view.getY() && y < view.getY() + view.getHeight();
    }

    /** Pinch, a close or a pause has the zoom now: the dial goes and the gesture on it is dropped. */
    public void dismiss() {
        zoom.dismiss();
    }

    public boolean isCompact() {
        return compact;
    }

    /**
     * Roomy puts the row above the recorder's flash row; compact, when the keyboard leaves no room for that, puts
     * it on the flash row's own line, between the flash buttons (leftReserve, px from the left edge) and the
     * view-once column on the right.
     */
    public void setPlacement(boolean compact, float leftReserve, float rowCenterY) {
        if (this.compact == compact && this.leftReserve == leftReserve && this.rowCenterY == rowCenterY) {
            return;
        }
        this.compact = compact;
        this.leftReserve = leftReserve;
        this.rowCenterY = rowCenterY;
        layoutRow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        layoutRow();
    }

    private void layoutRow() {
        if (zoom.isTouching()) {
            relayoutPending = true;
            return;
        }
        final int w = getMeasuredWidth();
        if (w <= 0) {
            return;
        }
        // centred, clear of the view-once column on the right and as far from the left edge; compact also clears the
        // flash buttons on the left, so it sits off centre there
        final float side = AndroidUtilities.dp(COLUMN_DP + 8);
        zoom.setRowBounds(compact ? Math.max(side, leftReserve + AndroidUtilities.dp(8)) : side, side);
        setTranslationY(rowCenterY);
        if (!inColumn) {
            flip.setTranslationX(getTranslationX() + flipCenterOffset(w));
        }
    }

    /**
     * The composer's view-once "(1)" centre line once a recording is locked, in host's coordinates, for the row to share.
     * startLockTransition restores lockAnimatedTranslation to startTranslation (:5172), so yAdd = 0 and
     * moveProgress = 1 (:1554-1563). lockY = 72dp + (height - 194dp) + 14dp (:1577), and the once centre is
     * 24dp + 22dp above it (:1843-1852): 154dp up from the controls' bottom. Re-check on an upstream merge.
     * Use the same line without view-once, so the row doesn't move from chat to chat. NaN with no composer
     * to measure (a story reply, or before its controls are laid out).
     */
    public static float onceLine(View host, Object delegate) {
        if (!(delegate instanceof ChatActivity)) {
            return Float.NaN;
        }
        final ChatActivityEnterView enter = ((ChatActivity) delegate).getChatActivityEnterView();
        final View controls = enter != null ? enter.controlsView : null;
        if (controls == null || controls.getHeight() == 0 || !controls.isAttachedToWindow()) {
            return Float.NaN;
        }
        final int[] at = new int[2];
        controls.getLocationInWindow(at);
        final float bottom = at[1] + controls.getHeight();
        host.getLocationInWindow(at);
        return bottom - AndroidUtilities.dp(154) - at[1];
    }

    /**
     * The composer's view-once and pause column centre, in host's x. ControlsView centres them 26dp in from its own
     * right edge (ChatActivityEnterView.ControlsView.onDraw, cx), and that view stops short of the screen's edge, so
     * 26dp from the host's edge sat the flip a few dp right of them. NaN when there's no composer to measure.
     */
    public static float onceColumn(View host, Object delegate) {
        if (!(delegate instanceof ChatActivity)) {
            return Float.NaN;
        }
        final ChatActivityEnterView enter = ((ChatActivity) delegate).getChatActivityEnterView();
        final View controls = enter != null ? enter.controlsView : null;
        if (controls == null || controls.getWidth() == 0 || !controls.isAttachedToWindow()) {
            return Float.NaN;
        }
        final int[] at = new int[2];
        controls.getLocationInWindow(at);
        final float right = at[0] + controls.getWidth();
        host.getLocationInWindow(at);
        return right - AndroidUtilities.dp2(26) - at[0];
    }

    /** Centres the flip on the view-once column at x (host's px), or 26dp from the right edge when that's NaN. */
    public void setFlipColumn(float x) {
        if (Float.compare(columnX, x) == 0) {
            return;
        }
        columnX = x;
        if (!inColumn && getWidth() > 0) {
            flip.setTranslationX(getTranslationX() + flipCenterOffset(getWidth()));
        }
    }

    /** True while the composer's column places the flip; false hands it back here at full size, for setFlipLine to place. */
    public void setFlipInColumn(boolean inColumn) {
        if (this.inColumn == inColumn) {
            return;
        }
        this.inColumn = inColumn;
        if (inColumn) {
            // a faded row left it unclickable; the column's scale decides from here
            flip.setClickable(true);
            flip.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        } else {
            setAlpha(getAlpha());
            flip.setScaleX(1f);
            flip.setScaleY(1f);
            if (getWidth() > 0) {
                flip.setTranslationX(getTranslationX() + flipCenterOffset(getWidth()));
            }
        }
    }

    private float flipCenterOffset(int w) {
        return (Float.isNaN(columnX) ? w - AndroidUtilities.dp(26) : columnX) - w / 2f;
    }

    // The lowest point, in this view's own coordinates, that the row takes up left of x, so the
    // front flash brightness arm in the bottom-left corner can stop short of it. Negative when nothing reaches that far.
    // getRowRect also includes the open ruler's wider capsule.
    public float occupiedBottomLeftOf(float x) {
        float bottom = -1;
        if (zoom.getRowRect(rect) && rect.left < x) {
            bottom = rect.bottom;
        }
        return bottom;
    }

    @Override
    public boolean hasOverlappingRendering() {
        return false;
    }
}
