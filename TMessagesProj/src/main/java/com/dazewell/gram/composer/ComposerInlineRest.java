package com.dazewell.gram.composer;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.dazewell.gram.ui.ComposerToolbarLayout;
import com.dazewell.gram.helpers.InterfaceStyleController;

import org.telegram.ui.Components.ChatActivityEnterView;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.recyclerview.ChatListItemAnimator;

import me.vkryl.android.animator.FactorAnimator;

/**
 * The composer at rest: with the field empty and no keyboard or panel up, the field moves into the tools row
 * between the leading and trailing zones, so the island, or the docked panel, is one row. Under Liquid Glass the pill
 * narrows into the gap between the tool capsules instead of covering them. Opening the keyboard grows
 * it back to two rows, the field rising out of the row while the buttons stay put. The send column sits at the end
 * of the tools row in both states, so it never moves either; with Send beside the field (#composer-send-inline) it rises
 * with the field instead, and the trailing buttons slide out into the end of the row it leaves.
 * <p>
 * Nothing here runs a clock of its own. The flip changes the field's margins, the enter view's height animation
 * eases the island to its new height, and every offset below is that animation's remaining share, so the field,
 * the tools inset and the island top cannot drift apart.
 * <p>
 * Start is left and end is right in every locale. The manifest's supportsRtl="false" resolves every view left to right,
 * so nothing here may mirror by LocaleController.isRTL: the buttons and the field would stay where they are.
 */
public final class ComposerInlineRest {

    // The field never rests narrower than this; a row that would squeeze it further keeps two rows.
    private static final int MIN_FIELD = 96;
    // The text sits this far inside the field, measured from the button cell beside it.
    private static final int TEXT_INSET = 12;
    // Under Liquid Glass, measured from the pill's painted edge instead.
    private static final int GLASS_TEXT_INSET = 16;
    // The fold's own pace, close to the reference recording's: the stock 250ms that line wraps use was over before
    // the eye caught the field moving. Ease-out, so it starts with the keyboard and settles gently.
    private static final long FOLD_DURATION = 450;
    // A morph whose height never animated (nothing to animate between) still has to let go of its offsets.
    private static final long MORPH_TIMEOUT = FOLD_DURATION + 150;
    // The send disc's keyboard-open diameter, its slot less its inset each side. The resting field grows to it, so the
    // disc keeps its size and the row reads as one height.
    private static final int MD3_REST_HEIGHT = ComposerGeometry.FIELD_ROW - 2 * ComposerGeometry.SEND_INSET;

    /**
     * Moves the send column by {@code dx} and {@code dy} px from where it is laid out, 0 putting it back, and draws it at
     * {@code scale} of its laid-out size about its own square.
     */
    public interface ColumnMover {
        void moveColumn(float dx, float dy, float scale);
    }

    private final ComposerToolbarLayout toolbar;
    @Nullable
    private final ColumnMover columnMover;
    // The setting, read once: changing it rebuilds every chat's views on leaving the layout editor.
    private final boolean besideSetting = InterfaceStyleController.sendBesideField();
    // The Send size setting as a factor, read once for the same reason; it scales the column in both placements.
    private final float sizeScale = InterfaceStyleController.sendSizeScale();
    private boolean compact;
    private boolean held;
    private boolean morphing;
    private boolean pendingFinish;
    // A glass tools row too narrow for the send capsule: send sits beside the field and the composer never folds.
    private boolean crowded;
    // The send column's width as last published, which the tools row keeps clear while the column sits in it.
    private int fullReserve;
    // The column margin last handed to the enter view, in dp; -1 until the first layoutField.
    private int columnBottomDp = -1;
    private int columnSizeDp;
    // The column's laid-out move at the running flip, in px; drawn back by its remaining share, like the field's.
    private float columnDelta;
    private int foldId;
    private boolean awaitingTarget;
    private float staleTarget;
    private float morphFromHeight;
    private float morphFromProgress;
    private float progress = 1f;
    private float startDelta;
    private float bottomDelta;
    private float remaining;
    @Nullable
    private View morphView;
    private final Runnable morphTimeout = this::finishMorph;

    private ComposerInlineRest(ComposerToolbarLayout toolbar, Runnable onGeometryChanged, @Nullable ColumnMover columnMover) {
        this.toolbar = toolbar;
        this.columnMover = columnMover;
        toolbar.setOnRestGeometryChanged(onGeometryChanged);
    }

    /**
     * A composer with a tools row in a chat gets one, MD3 or Liquid Glass, floating or docked; the enter views outside
     * a chat keep their layout. The docked panel's top follows the island's, so it folds with it while its bottom stays put.
     */
    @Nullable
    public static ComposerInlineRest createIfEnabled(@Nullable ComposerToolbarLayout toolbar, boolean inChat, Runnable onGeometryChanged,
                                                     @Nullable ColumnMover columnMover) {
        if (toolbar == null || !inChat) {
            return null;
        }
        return new ComposerInlineRest(toolbar, onGeometryChanged, columnMover);
    }

    /**
     * The Liquid Glass pill's bounds for this frame, in container's coordinates. open holds the drawable's left, right,
     * top and bottom as laid out, and pad its padding; all four are rewritten, eased from the gap between the tool
     * capsules, at their height, at rest to open. Open, only the end moves, and only while the send column sits beside
     * the field, or while a recording's review panel holds the tools row. False, with open untouched, while the composer
     * is hidden or any other panel holds the tools row, or it is open with nothing to move.
     */
    public static boolean glassPillEdges(@Nullable ChatActivityEnterView enterView, View container, int pad, int[] open) {
        final ComposerInlineRest rest = enterView != null ? enterView.getComposerInlineRest() : null;
        if (rest == null) {
            return false;
        }
        // A paused recording's review panel takes the tools row, so the send disc drops into the field's row; the pill
        // has to stop short of it as it does beside the field, or the disc lands on the pill's rounded end.
        final boolean review = !rest.toolsRowShown()
                && enterView.recordedAudioPanel != null && enterView.recordedAudioPanel.getVisibility() == View.VISIBLE;
        if (!rest.toolsRowShown() && !review) {
            return false;
        }
        // In-chat search hides the composer but draws its bar on this same drawable, so the fold only shows as much
        // as the composer does, the way ComposerMd3Surface weighs its island.
        final float shown = enterView.getVisibility() == View.VISIBLE ? enterView.getAlpha() : 0f;
        if (shown <= 0f) {
            return false;
        }
        // Each capsule paints half the reserved gap past its zone, so a full gap from the zone leaves the other half
        // clear between the capsule and the pill.
        final int gap = rest.toolbar.bubbleGapPx() - pad;
        // Open, the pill is the field's row alone; with the send column beside it, it stops a gap short of the column
        // as the MD3 field does, weighed by the composer's fade like the rest ease below so search's bar never pops.
        boolean moved = false;
        final int column = review || rest.fieldStopsAtColumn() ? enterView.getComposerPrimaryEndInset() : 0;
        if (column > 0) {
            open[1] = Math.round(open[1] - Math.max(0, open[1] - (enterView.getRight() - column - gap)) * shown);
            moved = true;
        }
        if (review || rest.progress >= 1f || rest.crowded) {
            return moved;
        }
        final float t = 1f - (1f - rest.progress) * shown;
        final int restStart = rest.restFieldStart();
        final int restLeft = restStart > 0 ? enterView.getLeft() + restStart + gap : open[0];
        final int restRight = enterView.getRight() - rest.restFieldEnd() - gap;
        if (restRight - restLeft <= 2 * pad) {
            return moved;
        }
        open[0] = Math.round(restLeft + (open[0] - restLeft) * t);
        open[1] = Math.round(restRight + (open[1] - restRight) * t);
        // At rest the pill paints the capsules' band, so the row reads as one height.
        float y = 0;
        View view = rest.toolbar;
        while (view != container) {
            y += view.getTop() + view.getTranslationY();
            if (!(view.getParent() instanceof View)) {
                return true;
            }
            view = (View) view.getParent();
        }
        final int restTop = Math.round(y) + rest.toolbar.glassBandTop() - pad;
        final int restBottom = Math.round(y) + rest.toolbar.glassBandBottom() + pad;
        if (restBottom - restTop > 2 * pad) {
            open[2] = Math.round(restTop + (open[2] - restTop) * t);
            open[3] = Math.round(restBottom + (open[3] - restBottom) * t);
        }
        return true;
    }

    public static boolean morphing(@Nullable ChatActivityEnterView enterView) {
        final ComposerInlineRest rest = enterView != null ? enterView.getComposerInlineRest() : null;
        return rest != null && rest.morphing;
    }

    public boolean isCompact() {
        return compact;
    }

    /**
     * True while the send column sits beside the open field rather than at the tools row's end: always while a glass row
     * has no room for its capsule, and with Send beside the field set, whenever the composer is not folded.
     */
    public boolean sendBesideField() {
        return crowded || besideSetting && !compact;
    }

    /**
     * True when the open field stops short of the send column rather than running the whole row. Unlike
     * {@link #sendBesideField()} it holds through a fold, so the field's open edge never jumps at the flip.
     */
    public boolean fieldStopsAtColumn() {
        return crowded || besideSetting;
    }

    /**
     * The send column's bottom margin, in dp, for a column {@code columnDp} tall: centred on the field row beside it, or
     * on the tools row it sits in. The enter view lays the column out with it and the MD3 surface aims its slot by it.
     */
    public int columnBottomDp(int columnDp) {
        return sendBesideField() ? ComposerGeometry.fieldRowColumnBottomDp(columnDp) : Math.max(0, (toolbar.rowHeightDp() - columnDp) / 2);
    }

    /** How far the send column is drawn from its laid-out place while a fold carries it, in px. */
    public float columnOffsetY() {
        return morphing && besideSetting ? columnDelta * remaining : 0;
    }

    /*
     * The send column is laid out at the tool buttons' size (Glass) or 44dp (MD3) and never re-laid out by the fold.
     * Beside the field it is drawn at GLASS_BESIDE_DISC instead, scaled by besideScale and holding its end edge,
     * so everything that measures the column must read the drawn measures below, never the laid-out size: the open
     * field's end, the glass pill, the suggestion strip (through the enter view's public end inset), the reply close
     * control and the Done button. The Send size setting scales the column in both places on top of that, so the
     * tools row's send reserve takes the drawn width too (sizedReserve); a panel owning the row draws it full size.
     */

    // The scale a Glass column columnDp tall is drawn at while the field stops at it; 1 elsewhere. MD3 keeps its 44dp
    // slot and its own inset. A recording or review panel owning the row draws it full size (callers check that).
    private float besideScale(int columnDp) {
        return fieldStopsAtColumn() && columnDp > 0 && !InterfaceStyleController.isMaterialDesign3()
                ? (float) ComposerGeometry.GLASS_BESIDE_DISC / columnDp : 1f;
    }

    /**
     * How large the send column is drawn, of its laid-out size: {@link #besideScale} beside the field, eased there
     * with Send set beside it on the fold's own progress, and full size in the tools row; both times the Send size.
     */
    public float columnScale() {
        final float beside = crowded ? 1f : besideSetting ? progress : 0f;
        return toolsRowShown() ? sizeScale * (1f - (1f - besideScale(columnSizeDp)) * beside) : 1f;
    }

    /**
     * How far the send column is drawn along the row, in px, so that scaling about its own square keeps its end edge
     * on the tools row's end, where the capsules below it end.
     */
    public float columnOffsetX() {
        return (1f - columnScale()) * dp(columnSizeDp) / 2f;
    }

    /** The column's drawn width from the row's end, in px, for a laid-out end inset of {@code laidOutPx}. */
    public int drawnEndInset(int laidOutPx) {
        return toolsRowShown() ? Math.round(laidOutPx * besideScale(columnSizeDp) * sizeScale) : laidOutPx;
    }

    /**
     * The drawn size of a column laid out {@code columnDp} square, in dp. Takes the size rather than reading the last
     * layout's, so it holds before the first one.
     */
    public int drawnColumnDp(int columnDp) {
        return Math.round(columnDp * besideScale(columnDp) * sizeScale);
    }

    /** 1 with two rows, 0 with one, eased between them while the island morphs. */
    public float progress() {
        return progress;
    }

    /**
     * False while a record, review or bot panel has replaced the tools row's controls. Mirrors the enter view's
     * toolbarReplacementVisible: both are written only by its isRecordingStateChanged, in the same call.
     */
    public boolean toolsRowShown() {
        return toolbar.controlsVisible();
    }

    /** The field's start edge at rest, in px from the toolbar's start, or -1 when the leading zone is empty. */
    public int restFieldStart() {
        final int leading = toolbar.leadingExtent();
        return leading > 0 ? leading : -1;
    }

    /** The field's end edge at rest, in px from the toolbar's end. */
    public int restFieldEnd() {
        return Math.max(0, toolbar.trailingExtent(restReserve()));
    }

    // The tools row's send reserve at rest: the column's width, none while a crowded glass row keeps it beside the field.
    private int restReserve() {
        return crowded ? 0 : fullReserve;
    }

    // A laid-out reserve less what the Send size takes off the column, which is drawn holding its end edge.
    private int sizedReserve(int laidOutReserve, int columnDp) {
        return laidOutReserve > 0 ? Math.max(0, laidOutReserve - Math.round((1f - sizeScale) * dp(columnDp))) : laidOutReserve;
    }

    // With Send beside the field the reserve eases out as the column rises, so the trailing buttons follow it. The
    // toolbar scales the reserve as it applies it, so Glass's capsule gap eases out with the rest.
    private void applyReserve(boolean following) {
        final int full = restReserve();
        final float share = besideSetting ? 1f - progress : 1f;
        if (following) {
            toolbar.setSendReserveFollowing(full, share);
        } else {
            toolbar.setSendReserve(full, share);
        }
    }

    /** Re-applies the column's offset and scale, for the enter view after something else wrote them. */
    public void refreshColumn() {
        moveColumn();
    }

    private void moveColumn() {
        if (columnMover != null) {
            columnMover.moveColumn(columnOffsetX(), columnOffsetY(), columnScale());
        }
    }

    public int md3RestHeightPx(@Nullable TextView field) {
        return Math.max(dp(MD3_REST_HEIGHT), field != null ? field.getLineHeight() + dp(8) : 0);
    }

    public float md3RestFraction(@Nullable TextView field) {
        // Large input text keeps the original surfaces rather than spilling out of a compact field.
        return InterfaceStyleController.isMaterialDesign3() && toolsRowShown() && !crowded && field != null
                && md3RestHeightPx(field) <= dp(MD3_REST_HEIGHT) ? 1f - progress : 0f;
    }

    /**
     * Sets the enter view's height animation up for the change it is about to animate: the fold's pace while a fold is
     * under way, the stock one for everything else. Read at each animateTo, so a fold re-aimed midway keeps its pace.
     */
    public void tuneHeightAnimator(FactorAnimator animator) {
        animator.setDuration(morphing ? FOLD_DURATION : ChatListItemAnimator.DEFAULT_DURATION);
        animator.setInterpolator(morphing ? CubicBezierInterpolator.EASE_OUT : ChatListItemAnimator.DEFAULT_INTERPOLATOR);
    }

    public boolean isMorphing() {
        return morphing;
    }

    /** Counts flips, so a reader holding state for one fold can tell a reversal from the fold it started on. */
    public int foldId() {
        return foldId;
    }

    /** How far the running fold has got, 0 to 1; 1 while none runs. */
    public float foldFraction() {
        return morphing ? 1f - remaining : 1f;
    }

    public float fieldOffsetX() {
        return morphing ? startDelta * remaining : 0;
    }

    public float fieldOffsetY() {
        return morphing ? bottomDelta * remaining : 0;
    }

    /**
     * Decides between one row and two and lays the field out for it. {@code openStart} is the field's start inset
     * with two rows, which is also its end inset there unless the send column sits beside the field, when it adds
     * {@code sendReserve}. {@code openBottom} is its bottom margin with two rows, the tools row's height plus its gap.
     * {@code columnDp} is the send column's height. Returns true when {@link #columnBottomDp(int)} changed, so the enter
     * view can move the send column.
     */
    public boolean layoutField(View field, @Nullable View richPreview, boolean wantsRest, int openStart, int sendReserve,
                               int openBottom, int columnDp, float currentHeight, float currentTarget) {
        // A glass row too crowded for the send circle's capsule gap keeps two rows, the circle beside the field as
        // before. The slots are measured without the reserve, so dropping it can't flip this back.
        final int fixed = toolbar.fixedSlotsWidth();
        final int rowReserve = sizedReserve(sendReserve, columnDp);
        crowded = toolbar.hasGlassCapsules() && rowReserve > 0 && fixed >= 0
                && fixed + rowReserve + toolbar.bubbleGapPx() > toolbar.rowWidth();
        fullReserve = rowReserve;
        columnSizeDp = columnDp;
        final boolean over = crowded;
        // While a panel replaces the tools row the field is GONE, so a flip would change no height and only run a
        // phantom morph on the timeout. Hold the fold; the enter view asks again once the row comes back, and that
        // first answer snaps, since the field was never drawn where a morph would start it.
        final boolean shown = toolsRowShown();
        final boolean resumed = held && shown;
        if (!shown && !held) {
            // A fold still running when the row goes would keep easing a row nobody sees; land it now.
            finishMorph();
            // And a return fade still running would fight the panel's own fade of the field.
            field.animate().cancel();
        } else if (resumed) {
            // The field comes back with the tools row and the tone, not a frame ahead of them.
            field.animate().cancel();
            field.setAlpha(0f);
            field.animate().alpha(1f).setDuration(ComposerMd3Surface.ROW_RETURN_DURATION)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT).start();
        }
        held = !shown;
        final boolean rest = shown ? wantsRest && !over && fits(field) && !toolbar.hasMiddleLeading() : compact;
        final ViewGroup.LayoutParams params = field.getLayoutParams();
        boolean flipped = false;
        float fromStart = 0, fromBottom = 0, fromColumn = 0;
        if (rest != compact) {
            compact = rest;
            toolbar.setRestCompact(rest);
            if (params instanceof ViewGroup.MarginLayoutParams && currentHeight > 0 && !resumed) {
                // Where the field is drawn right now, so a flip that reverses a running morph starts from there.
                final ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
                fromStart = margins.getMarginStart() + (morphing ? startDelta * remaining : 0);
                fromBottom = margins.bottomMargin - (morphing ? bottomDelta * remaining : 0);
                // The column too, measured up from the bottom like its margin; a margin not yet handed out has no
                // place to start from, so the column lands without a move.
                fromColumn = columnBottomDp < 0 ? -1 : dp(columnBottomDp) - columnOffsetY();
                flipped = true;
            } else {
                finishMorph();
            }
        }

        // Under Liquid Glass the pill's painted edge sits a capsule gap past the zone, so the text is inset from that.
        final int restInset = toolbar.hasGlassCapsules() ? toolbar.bubbleGapPx() + dp(GLASS_TEXT_INSET) : dp(TEXT_INSET);
        final int start = rest && restFieldStart() > 0 ? restFieldStart() + restInset : openStart;
        final int end = rest ? restFieldEnd() + restInset : fieldStopsAtColumn() ? drawnEndInset(sendReserve) + openStart : openStart;
        final int bottom = rest ? restBottom(field) : openBottom;
        final int column = columnBottomDp(columnDp);
        if (flipped) {
            foldId++;
            startDelta = fromStart - start;
            bottomDelta = bottom - fromBottom;
            columnDelta = fromColumn < 0 ? 0 : dp(column) - fromColumn;
            morphFromHeight = currentHeight;
            staleTarget = currentTarget;
            awaitingTarget = true;
            morphFromProgress = progress;
            morphing = true;
            remaining = 1f;
            setMorphView(field);
            // The enter view moves the column to its new margin as soon as this returns, and the height animation may
            // not tick for a few frames yet, so hold it where it was drawn from now.
            moveColumn();
        }
        applyMargins(field, start, end, bottom);
        if (richPreview != null) {
            applyMargins(richPreview, start, end, -1);
        }
        if (!morphing) {
            progress = compact ? 0f : 1f;
            toolbar.setMiddleAlpha(compact ? 0f : 1f);
            toolbar.setRestWeight(1f - progress);
        }
        // Last, once the fold has its progress: a chat that opens folded keeps the column's room in the row.
        applyReserve(false);
        // And the column's size, which a crowded flip or a panel taking the row changes without a fold.
        moveColumn();
        final boolean columnChanged = column != columnBottomDp;
        columnBottomDp = column;
        return columnChanged;
    }

    /**
     * Called from the enter view's height animation. The field was laid out at its new place the moment the flip
     * landed; this walks it there from the old one by the share of the height change still to come.
     */
    public void onHeightFactor(float factor, float toFactor) {
        if (!morphing) {
            return;
        }
        // Until the flip's re-measure aims the animation at the new height, its target is the old one; measuring
        // against that would step the field the wrong way for a tick. The timeout covers a target that never moves.
        if (awaitingTarget) {
            if (toFactor == staleTarget) {
                return;
            }
            awaitingTarget = false;
        }
        final float span = toFactor - morphFromHeight;
        remaining = span == 0 ? 0 : Math.max(0, Math.min(1, (toFactor - factor) / span));
        final float target = compact ? 0f : 1f;
        progress = target - (target - morphFromProgress) * remaining;
        // The scrolling zone comes back in the second half, once the field has left the row it reappears in.
        toolbar.setMiddleAlpha(compact ? 0f : Math.max(0, (progress - 0.5f) * 2f));
        toolbar.setRestWeight(1f - progress);
        applyReserve(true);
        moveColumn();
        if (remaining <= 0) {
            // Not finished yet: this frame's island height still has to go out, and the history pin reads morphing()
            // while it does. settleIfDone() lets go once it has.
            pendingFinish = true;
        }
    }

    /** Called once the frame's island height has gone out; ends a morph whose last frame that was. */
    public void settleIfDone() {
        if (pendingFinish) {
            finishMorph();
        }
    }

    private void finishMorph() {
        final boolean wasMorphing = morphing;
        morphing = false;
        pendingFinish = false;
        remaining = 0;
        startDelta = bottomDelta = columnDelta = 0;
        progress = compact ? 0f : 1f;
        toolbar.setMiddleAlpha(compact ? 0f : 1f);
        toolbar.setRestWeight(1f - progress);
        applyReserve(true);
        moveColumn();
        setMorphView(null);
        if (wasMorphing) {
            toolbar.invalidate();
            final View parent = toolbar.getParent() instanceof View ? (View) toolbar.getParent() : null;
            if (parent != null) {
                parent.invalidate();
            }
        }
    }

    private void setMorphView(@Nullable View view) {
        if (morphView != null) {
            morphView.removeCallbacks(morphTimeout);
        }
        morphView = view;
        if (view != null) {
            view.postDelayed(morphTimeout, MORPH_TIMEOUT);
        }
    }

    // Until the toolbar has been laid out there is nothing to measure against, so assume the row fits: a chat then
    // opens already in one row, and only a row that turns out too narrow pays for a visible morph.
    private boolean fits(View field) {
        final View row = field.getParent() instanceof View ? (View) field.getParent() : null;
        final int leading = toolbar.leadingExtent();
        final int trailing = toolbar.trailingExtent(restReserve());
        if (row == null || row.getWidth() <= 0 || leading < 0 || trailing < 0) {
            return true;
        }
        return row.getWidth() - leading - trailing >= dp(MIN_FIELD);
    }

    // Centred on the tools row the field shares; the field is only ever one line here.
    private int restBottom(View field) {
        final int fieldHeight = field.getMeasuredHeight() > 0 ? field.getMeasuredHeight() : dp(ChatActivityEnterView.DEFAULT_HEIGHT);
        return Math.max(0, (dp(toolbar.rowHeightDp()) - fieldHeight) / 2);
    }

    private static void applyMargins(View view, int start, int end, int bottom) {
        if (!(view.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) {
            return;
        }
        final ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
        if (params.getMarginStart() != start || params.getMarginEnd() != end || bottom >= 0 && params.bottomMargin != bottom) {
            params.setMarginStart(start);
            params.setMarginEnd(end);
            if (bottom >= 0) {
                params.bottomMargin = bottom;
            }
            view.setLayoutParams(params);
        }
    }
}
