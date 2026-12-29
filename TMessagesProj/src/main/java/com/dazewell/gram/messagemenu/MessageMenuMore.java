package com.dazewell.gram.messagemenu;

import static org.telegram.messenger.LocaleController.getString;

import android.view.View;
import android.view.ViewGroup;

import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.ActionBarMenuSubItem;
import org.telegram.ui.ActionBar.ActionBarPopupWindow;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;

import java.util.ArrayList;
import java.util.List;

import xyz.nextalone.nagram.NaConfig;

/** Keeps a long message menu short: the first rows stay, the rest move to a page behind a More row. */
public final class MessageMenuMore {

    /** How many rows stay beside More. */
    public static final int ROWS = 5;

    private MessageMenuMore() {
    }

    /**
     * The rows themselves move, so their taps, long-presses and submenus stay as ChatActivity set them up.
     * Runs right after the last row is added, before anything else that goes under them.
     *
     * @param cells the menu's rows, matching options by index; null where ChatActivity skipped one
     * @param last  whether the rows end the menu, with no grouped icons under them
     */
    public static void move(ChatActivity chat, ActionBarPopupWindow.ActionBarPopupWindowLayout popup,
                            ActionBarMenuSubItem[] cells, List<Integer> options, boolean last) {
        if (!NaConfig.INSTANCE.getMessageMenuMore().Bool() || popup.getSwipeBack() == null) return; // ChatActivity gives every menu longer than ROWS one
        List<ActionBarMenuSubItem> rows = new ArrayList<>();
        List<Integer> rowOptions = new ArrayList<>();
        for (int i = 0; i < cells.length; i++) {
            if (cells[i] == null) continue;
            rows.add(cells[i]);
            rowOptions.add(options.get(i));
        }
        List<Integer> moved = MessageMenuOrder.overflow(rowOptions, ROWS);
        if (moved.isEmpty()) return;

        Theme.ResourcesProvider resourcesProvider = chat.getResourceProvider();
        ActionBarPopupWindow.ActionBarPopupWindowLayout page = new ActionBarPopupWindow.ActionBarPopupWindowLayout(popup.getContext(), 0, resourcesProvider);
        page.setFitItems(true);
        ActionBarMenuItem.addItem(true, false, page, R.drawable.msg_arrow_back, getString(R.string.Back), false, resourcesProvider)
                .setOnClickListener(v -> popup.getSwipeBack().closeForeground());
        ActionBarMenuItem.addColoredGap(page, resourcesProvider);
        for (int i : moved) {
            ActionBarMenuSubItem row = rows.get(i);
            ((ViewGroup) row.getParent()).removeView(row);
            row.updateSelectorBackground(false, i == moved.get(moved.size() - 1));
            page.addView(row);
        }
        int index = popup.addViewToSwipeBack(page);

        ActionBarMenuSubItem more = new ActionBarMenuSubItem(popup.getContext(), false, last, resourcesProvider);
        more.setMinimumWidth(rows.get(0).getMinimumWidth());
        more.setTextAndIcon(getString(R.string.More), R.drawable.iv_media_dots);
        more.setRightIcon(R.drawable.msg_arrowright);
        more.setOnClickListener(v -> popup.getSwipeBack().openForeground(index));
        more.setOnLongClickListener(v -> chat.openMessageMenuSettings());

        // The first and last rows may have changed, and those round their corners.
        for (int i = 0; i < popup.getItemsCount(); i++) {
            View child = popup.getItemAt(i);
            if (child instanceof ActionBarMenuSubItem) ((ActionBarMenuSubItem) child).updateSelectorBackground(i == 0, false);
        }
        popup.addView(more);

        // ChatActivity gives TalkBack's focus to the first cell, which has to be one on the first page.
        for (int i = 0; i < rows.size(); i++) {
            if (moved.contains(i)) continue;
            cells[0] = rows.get(i);
            break;
        }
    }
}
