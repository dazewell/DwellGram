package com.dazewell.gram.chatsmenu;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.ActionBarMenuSubItem;
import org.telegram.ui.ActionBar.ActionBarPopupWindow;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;

import java.util.List;

/**
 * The Chats button's folder menu: the folders scroll, the actions under them stay in place. The scrolling part fades
 * out at an edge that has more behind it and ends in the middle of a row, so it doesn't look complete when it isn't.
 */
public final class FolderMenuPinning {

    private static final int FADE_DP = 14; // short, so the half-cut row stays readable
    // below this the folders get no useful room (a phone on its side), so the actions scroll with them
    private static final int MIN_FOLDERS_DP = 120;

    private FolderMenuPinning() {}

    /**
     * Call once the menu has all its items: everything before the first gap is a folder. The menu must be made without
     * its own scroll view, which would give the inner one all the height it wants.
     */
    public static void apply(ItemOptions o, int maxHeight) {
        final ViewGroup menu = o.getLayout();
        if (menu == null) {
            return;
        }
        final List<View> items = o.takeItems();
        int split = 0;
        while (split < items.size() && !(items.get(split) instanceof ActionBarPopupWindow.GapView)) {
            split++;
        }
        final int room = maxHeight - menu.getPaddingTop() - menu.getPaddingBottom();
        int pinnedHeight = height(items.subList(split, items.size()));
        final int foldersHeight = height(items.subList(0, split));
        if (foldersHeight > room - pinnedHeight && room - pinnedHeight < dp(MIN_FOLDERS_DP)) {
            split = items.size();
            pinnedHeight = 0;
        }

        final List<View> scrolling = items.subList(0, split);
        final int[] heights = new int[split];
        final boolean[] isRow = new boolean[split];
        for (int i = 0; i < split; i++) {
            heights[i] = height(scrolling.get(i));
            isRow[i] = !(scrolling.get(i) instanceof ActionBarPopupWindow.GapView);
        }
        final int scrollHeight = ScrollCut.height(heights, isRow, room - pinnedHeight);

        // the weight makes this the part that gives way when the window is shorter than the menu
        o.addView(scroller(menu.getContext(), scrolling, split == items.size()),
                new LinearLayout.LayoutParams(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 1f));
        for (View item : items.subList(split, items.size())) {
            o.addView(item, (LinearLayout.LayoutParams) item.getLayoutParams());
        }
        o.setMaxHeight(maxHeight - room + pinnedHeight + scrollHeight);
    }

    private static ScrollView scroller(Context context, List<View> items, boolean endsMenu) {
        final LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        for (View item : items) {
            list.addView(item, item.getLayoutParams());
        }
        // ItemOptions styles its own direct items only: it rounds the first and last ripple, and on glass tints the gaps
        for (int i = 0; i < items.size(); i++) {
            final View item = items.get(i);
            if (item instanceof ActionBarMenuSubItem) {
                ((ActionBarMenuSubItem) item).updateSelectorBackground(i == 0, endsMenu && i == items.size() - 1, 12);
            } else if (item instanceof ActionBarPopupWindow.GapView && SharedConfig.chatBlurEnabled()) {
                ThemeBind.backgroundColor(item, ThemeBind.multAlpha(Theme.key_actionBarDefaultSubmenuItem, 0.06f), null);
            }
        }
        final ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(dp(FADE_DP));
        scroll.addView(list, new ScrollView.LayoutParams(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return scroll;
    }

    private static int height(List<View> items) {
        int sum = 0;
        for (View item : items) {
            sum += height(item);
        }
        return sum;
    }

    private static int height(View item) {
        final int fixed = item.getLayoutParams().height;
        if (fixed >= 0) {
            return fixed;
        }
        final int unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        item.measure(unspecified, unspecified);
        return item.getMeasuredHeight();
    }
}
