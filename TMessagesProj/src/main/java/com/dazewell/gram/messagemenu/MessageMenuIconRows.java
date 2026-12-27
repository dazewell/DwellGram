package com.dazewell.gram.messagemenu;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Space;

import org.telegram.ui.ActionBar.ActionBarMenuSubItem;
import org.telegram.ui.ActionBar.ActionBarPopupWindow;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.ScaleStateListAnimator;

import java.util.List;

import xyz.nextalone.nagram.NaConfig;

/** Turns the message menu rows picked in Message Menu settings into icons at the bottom of the menu. */
public final class MessageMenuIconRows {

    private MessageMenuIconRows() {
    }

    /**
     * The row itself moves, stripped to its icon, so its taps, long-presses and submenus stay as ChatActivity
     * set them up.
     *
     * @param cells the menu's rows, matching options by index; null where ChatActivity skipped one
     */
    public static void move(ActionBarPopupWindow.ActionBarPopupWindowLayout popup, ActionBarMenuSubItem[] cells,
                            List<Integer> options, Theme.ResourcesProvider resourcesProvider) {
        String stored = NaConfig.INSTANCE.getMessageMenuIcons().String();
        if (!MessageMenuIcons.isEdited(stored)) return;
        List<Integer> picked = MessageMenuIcons.pick(MessageMenuIcons.parse(stored, false), options);
        picked.removeIf(i -> i >= cells.length || cells[i] == null);
        if (picked.isEmpty()) return;

        // The rows live in a layout inside the popup, which its own removeView doesn't reach.
        for (int i : picked) ((ViewGroup) cells[i].getParent()).removeView(cells[i]);
        for (int i = 0; i < popup.getItemsCount(); i++) {
            View child = popup.getItemAt(i);
            if (child instanceof ActionBarMenuSubItem) ((ActionBarMenuSubItem) child).updateSelectorBackground(i == 0, false);
        }

        Context context = popup.getContext();
        int left = popup.getItemsCount();
        // With every row gone, a header above them has left its own gap at the end.
        if (left > 0 && !(popup.getItemAt(left - 1) instanceof ActionBarPopupWindow.GapView)) {
            popup.addView(new ActionBarPopupWindow.GapView(context, resourcesProvider), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 8));
        }
        int perRow = MessageMenuIcons.perRow(picked.size());
        for (int start = 0; start < picked.size(); start += perRow) {
            LinearLayout row = new LinearLayout(context);
            row.setMinimumWidth(dp(200));
            row.setPadding(dp(6), 0, dp(6), 0);
            for (int i = start; i < start + perRow; i++) {
                // An empty place keeps the second row's icons under the first row's.
                View view = i < picked.size() ? strip(cells[picked.get(i)], resourcesProvider) : new Space(context);
                row.addView(view, LayoutHelper.createLinear(0, 48, 1f));
            }
            popup.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }
        // ChatActivity gives TalkBack's focus to the first cell: that has to be the top one still.
        if (picked.contains(0)) {
            ActionBarMenuSubItem top = cells[picked.get(0)];
            for (int i = 0; i < cells.length; i++) {
                if (cells[i] == null || picked.contains(i)) continue;
                top = cells[i];
                break;
            }
            cells[0] = top;
        }
    }

    private static View strip(ActionBarMenuSubItem cell, Theme.ResourcesProvider resourcesProvider) {
        cell.setContentDescription(cell.getTextView().getText());
        // Removed, not hidden: the auto-delete countdown makes its line visible again every second.
        cell.removeView(cell.getTextView());
        if (cell.getSubtextView() != null) cell.removeView(cell.getSubtextView());
        if (cell.getRightIcon() != null) cell.removeView(cell.getRightIcon());
        cell.setPadding(0, 0, 0, 0);
        cell.setMinimumWidth(dp(38));
        cell.getImageView().setLayoutParams(new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, dp(40), Gravity.CENTER));
        cell.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector, resourcesProvider), Theme.RIPPLE_MASK_CIRCLE_20DP));
        ScaleStateListAnimator.apply(cell, .1f, 1.5f);
        return cell;
    }
}
