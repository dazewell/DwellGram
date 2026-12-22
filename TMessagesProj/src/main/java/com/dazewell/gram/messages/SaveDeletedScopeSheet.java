package com.dazewell.gram.messages;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.dazewell.gram.ui.CollapsibleFrame;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.CheckBoxCell;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Components.LayoutHelper;

import java.util.Locale;

/**
 * The Save Deleted Messages scope sheet: the five chat types, each expandable into the content
 * types it keeps. Nothing is written until Save.
 */
public final class SaveDeletedScopeSheet {

    // indexed like SaveScope's bucket constants
    private static final int[] BUCKET_LABELS = {
            R.string.MessageSavingSaveMediaInPrivateChats,
            R.string.MessageSavingSaveMediaInPublicChannels,
            R.string.MessageSavingSaveMediaInPrivateChannels,
            R.string.MessageSavingSaveMediaInPublicGroups,
            R.string.MessageSavingSaveMediaInPrivateGroups,
    };

    // indexed like SaveScope.TYPE_*
    private static final int[] TYPE_LABELS = {
            R.string.SaveDeletedTypeText,
            R.string.AttachPhoto,
            R.string.AttachVideo,
            R.string.AttachRound,
            R.string.AttachAudio,
            R.string.AttachMusic,
            R.string.AttachDocument,
            R.string.AttachSticker,
            R.string.AttachGif,
            R.string.Other,
    };

    private SaveDeletedScopeSheet() {}

    /**
     * Returns the sheet for BaseFragment.showDialog, so it is dismissed with the fragment; null without a context.
     */
    public static BottomSheet create(Context context) {
        if (context == null) {
            return null;
        }
        final int buckets = SaveScope.DELETED.length;
        final boolean[] on = new boolean[buckets];
        final int[] excluded = new int[buckets];
        for (int b = 0; b < buckets; b++) {
            on[b] = SaveScope.DELETED[b].Bool();
            excluded[b] = SaveScope.excludedTypes(b);
        }
        final int[] expanded = {-1};

        BottomSheet.Builder builder = new BottomSheet.Builder(context);
        builder.setApplyTopPadding(false);
        builder.setApplyBottomPadding(false);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        builder.setCustomView(root);

        // the weight lets the list shrink and scroll on a short screen while Save and Cancel stay below it
        ScrollView scrollView = new ScrollView(context);
        LinearLayout linearLayout = new LinearLayout(context);
        linearLayout.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(linearLayout, new ScrollView.LayoutParams(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        root.addView(scrollView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 1f));

        HeaderCell headerCell = new HeaderCell(context, Theme.key_dialogTextBlue2, 21, 15, false);
        headerCell.setText(getString(R.string.EnableSaveDeletedMessages).toUpperCase());
        linearLayout.addView(headerCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final CheckBoxCell[] bucketCells = new CheckBoxCell[buckets];
        final CollapsibleFrame[] typeFrames = new CollapsibleFrame[buckets];
        final CheckBoxCell[][] typeCells = new CheckBoxCell[buckets][SaveScope.TYPE_COUNT];
        final Runnable[] refresh = new Runnable[1];

        for (int b = 0; b < buckets; b++) {
            final int bucket = b;
            CheckBoxCell bucketCell = bucketCells[b] = newCell(context, CheckBoxCell.TYPE_CHECK_BOX_ROUND_GROUP);
            bucketCell.setText(getString(BUCKET_LABELS[b]), "", on[b], false, false);
            bucketCell.setOnClickListener(v -> {
                on[bucket] = !on[bucket];
                if (on[bucket] && excluded[bucket] == SaveScope.ALL_TYPES) {
                    // a chat type that is on always keeps something; see SaveScope.offersKeepLocally
                    excluded[bucket] = 0;
                }
                refresh[0].run();
            });
            bucketCell.setCollapseButton(true, "", v -> {
                expanded[0] = expanded[0] == bucket ? -1 : bucket;
                refresh[0].run();
            });
            linearLayout.addView(bucketCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50));

            LinearLayout typesLayout = new LinearLayout(context);
            typesLayout.setOrientation(LinearLayout.VERTICAL);
            for (int t = 0; t < SaveScope.TYPE_COUNT; t++) {
                final int bit = 1 << t;
                CheckBoxCell typeCell = typeCells[b][t] = newCell(context, CheckBoxCell.TYPE_CHECK_BOX_ROUND);
                typeCell.setPad(1);
                typeCell.setText(getString(TYPE_LABELS[t]), "", (excluded[b] & bit) == 0, false, false);
                typeCell.setOnClickListener(v -> {
                    if (!on[bucket]) {
                        return;
                    }
                    excluded[bucket] ^= bit;
                    if (excluded[bucket] == SaveScope.ALL_TYPES) {
                        // keeping no type at all is the same as unticking the chat type
                        on[bucket] = false;
                    }
                    refresh[0].run();
                });
                typesLayout.addView(typeCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50));
            }
            CollapsibleFrame typeFrame = typeFrames[b] = new CollapsibleFrame(context, typesLayout);
            linearLayout.addView(typeFrame, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            typeFrame.addOnLayoutChangeListener((v, l, top, r, bottom, ol, oldTop, or, oldBottom) -> {
                // keep the types in view as they unfold, and the chat-type row on screen; only on a
                // height change, so it never fights a scroll by hand afterwards
                if (expanded[0] != bucket || bottom - top == oldBottom - oldTop) {
                    return;
                }
                int target = Math.max(scrollView.getScrollY(), bottom - scrollView.getHeight());
                scrollView.scrollTo(0, Math.min(bucketCells[bucket].getTop(), target));
            });
        }

        refresh[0] = () -> {
            for (int b = 0; b < buckets; b++) {
                bucketCells[b].setChecked(on[b], true);
                int kept = SaveScope.TYPE_COUNT - Integer.bitCount(excluded[b]);
                CharSequence count = on[b] && kept < SaveScope.TYPE_COUNT ? String.format(Locale.US, "%d/%d", kept, SaveScope.TYPE_COUNT) : "";
                bucketCells[b].setCollapseButton(expanded[0] != b, count, null);
                typeFrames[b].setExpanded(expanded[0] == b, true);
                for (int t = 0; t < SaveScope.TYPE_COUNT; t++) {
                    CheckBoxCell typeCell = typeCells[b][t];
                    typeCell.setChecked((excluded[b] & (1 << t)) == 0, true);
                    typeCell.setEnabled(on[b]);
                }
            }
        };
        refresh[0].run();

        FrameLayout buttonsLayout = new FrameLayout(context);
        buttonsLayout.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(8), AndroidUtilities.dp(8), AndroidUtilities.dp(8));
        root.addView(buttonsLayout, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 52));

        TextView cancel = newButton(context, getString(R.string.Cancel));
        buttonsLayout.addView(cancel, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 36, Gravity.TOP | Gravity.LEFT));
        cancel.setOnClickListener(v -> builder.getDismissRunnable().run());

        TextView save = newButton(context, getString(R.string.Save));
        buttonsLayout.addView(save, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 36, Gravity.TOP | Gravity.RIGHT));
        save.setOnClickListener(v -> {
            for (int b = 0; b < buckets; b++) {
                SaveScope.DELETED[b].setConfigBool(on[b]);
                SaveScope.DELETED_TYPES_EXCLUDED[b].setConfigInt(excluded[b]);
            }
            builder.getDismissRunnable().run();
        });

        return builder.create();
    }

    private static CheckBoxCell newCell(Context context, int type) {
        CheckBoxCell cell = new CheckBoxCell(context, type, 21, true, null);
        cell.getCheckBoxRound().setColor(Theme.key_switch2TrackChecked, Theme.key_radioBackground, Theme.key_checkboxCheck);
        cell.setBackground(Theme.getSelectorDrawable(false));
        return cell;
    }

    private static TextView newButton(Context context, String text) {
        TextView textView = new TextView(context);
        textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        textView.setTextColor(Theme.getColor(Theme.key_dialogTextBlue2));
        textView.setGravity(Gravity.CENTER);
        textView.setTypeface(AndroidUtilities.getTypeface("fonts/rmedium.ttf"));
        textView.setText(text.toUpperCase());
        textView.setPadding(AndroidUtilities.dp(10), 0, AndroidUtilities.dp(10), 0);
        return textView;
    }
}
