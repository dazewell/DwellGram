package com.dazewell.gram.composer;

import android.view.Gravity;
import android.widget.TextView;

import com.dazewell.gram.ui.ComposerToolbarLayout;

import org.telegram.ui.Components.ChatActivityEnterView;

/**
 * The composer's shared measurements, in dp: the field row, the tools row under it and the send column beside or in
 * them. The enter view, the fold, the MD3 surface and the layout editor's preview all read these, so a change here moves
 * all of them together. Measurements only one of them uses stay with it.
 */
public final class ComposerGeometry {

    /** The field row's height with one line of text, which is also the send column's square slot. */
    public static final int FIELD_ROW = ChatActivityEnterView.DEFAULT_HEIGHT;
    /**
     * The Glass send disc's diameter while it sits beside the field: the field row less 1dp each side, so the pill's
     * outline stands just proud of it rather than the disc reading a hair larger than the pill.
     */
    public static final int GLASS_BESIDE_DISC = FIELD_ROW - 2;
    /** How far the MD3 send and mic disc is drawn inside its slot, so a ring of the field shows round it. */
    public static final int SEND_INSET = 3;
    /** The row gap slider's range and default, in dp. */
    public static final int ROW_GAP_MAX = 12;
    public static final int ROW_GAP_DEFAULT = 2;
    /** The text's inset from the enter view's edge with two rows. */
    public static final int TEXT_INSET = 16;
    /** How much higher the live-transcription field floats above the record bar than the stock frame puts it. */
    public static final int VOICE_FIELD_LIFT = 8;

    private ComposerGeometry() {
    }

    /** The gap between the field row and the tools row below it, clamped to the slider's range. Read per call: it is a setting. */
    public static int rowGapDp() {
        return Math.max(0, Math.min(ROW_GAP_MAX, xyz.nextalone.nagram.NaConfig.INSTANCE.getComposerRowGap().Int()));
    }

    /**
     * How much taller the field row is with Send above 100% set beside it, so the drawn disc fits the row with the
     * ring it has round it at 100%: MD3's send inset, Glass's 1dp. The enter view adds it to the field's minimum height.
     */
    public static int fieldRowGrowthDp() {
        return fieldRowGrowthDp(com.dazewell.gram.helpers.InterfaceStyleController.sendBesideField());
    }

    /** As {@link #fieldRowGrowthDp()}, for a composer that knows where Send really sits (a crowded Glass row moves it). */
    public static int fieldRowGrowthDp(boolean besideField) {
        final float size = com.dazewell.gram.helpers.InterfaceStyleController.sendSizeScale();
        if (size <= 1f || !besideField) {
            return 0;
        }
        final int disc = com.dazewell.gram.helpers.InterfaceStyleController.isMaterialDesign3() ? FIELD_ROW - 2 * SEND_INSET : GLASS_BESIDE_DISC;
        return Math.max(0, (int) Math.ceil(disc * size + (FIELD_ROW - disc)) - FIELD_ROW);
    }

    /** How far below its top padding the field's text starts, in px, when the field is taller than the text: its minimum height does that. */
    public static int textTopSlackPx(TextView field) {
        if (field.getLayout() == null) {
            return 0;
        }
        final int slack = Math.max(0, field.getHeight() - field.getPaddingTop() - field.getPaddingBottom() - field.getLayout().getHeight());
        switch (field.getGravity() & Gravity.VERTICAL_GRAVITY_MASK) {
            case Gravity.TOP:
                return 0;
            case Gravity.BOTTOM:
                return slack;
            default:
                return slack / 2;
        }
    }

    /** The field row's height with one line of text, grown by {@link #fieldRowGrowthDp()}. */
    public static int fieldRowDp() {
        return FIELD_ROW + fieldRowGrowthDp();
    }

    /** The field row's bottom with two rows, above the tools row and its gap. Read per call: the scale and gap are settings. */
    public static int fieldBottomDp() {
        return ComposerToolbarLayout.height() + rowGapDp();
    }

    /**
     * The send column's bottom margin while it sits beside the field, centred on the field row's single line. A column
     * taller than the row (Glass above 100%) hangs evenly over both of its edges rather than sitting high.
     */
    public static int fieldRowColumnBottomDp(int columnDp, boolean besideField) {
        return Math.max(0, fieldBottomDp() + (FIELD_ROW + fieldRowGrowthDp(besideField) - columnDp) / 2);
    }
}
