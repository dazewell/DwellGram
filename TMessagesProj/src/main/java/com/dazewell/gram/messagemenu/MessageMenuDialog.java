package com.dazewell.gram.messagemenu;

import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCell;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import tw.nekomimi.nekogram.NekoConfig;
import tw.nekomimi.nekogram.config.ConfigItem;
import xyz.nextalone.nagram.NaConfig;

/**
 * Message Menu settings: tap an item to show or hide it, hold and drag it to move it, like the Text
 * style list. Items above the Menu title show as icons at the bottom of the menu. Items without a switch
 * are always in the menu and can only be moved. Everything saves at once.
 */
public final class MessageMenuDialog {

    /** @param toggle null for an item that can't be hidden */
    private record Row(String title, int icon, ConfigItem toggle) {
    }

    private MessageMenuDialog() {
    }

    private static Map<String, Row> rows() {
        NaConfig config = NaConfig.INSTANCE;
        Map<String, Row> rows = new HashMap<>();
        rows.put(MessageMenuOrder.REPLY, new Row(getString(R.string.Reply), R.drawable.menu_reply, null));
        rows.put(MessageMenuOrder.REPLY_PRIVATE, named(config.getShowReplyInPrivate(), R.drawable.menu_reply));
        rows.put(MessageMenuOrder.COPY, new Row(getString(R.string.Copy), R.drawable.msg_copy, null));
        rows.put(MessageMenuOrder.VIEW_THREAD, new Row(getString(R.string.ViewThread), R.drawable.msg_viewreplies, null));
        rows.put(MessageMenuOrder.COPY_LINK, named(config.getShowCopyLink(), R.drawable.msg_link));
        rows.put(MessageMenuOrder.COPY_FRAME, new Row(getString(R.string.CopyVideoFrame), R.drawable.msg_copy_photo, config.getShowCopyFrame()));
        rows.put(MessageMenuOrder.SAVE_GALLERY, new Row(getString(R.string.SaveToGallery), R.drawable.msg_gallery, null));
        rows.put(MessageMenuOrder.COPY_PHOTO, named(config.getShowCopyPhoto(), R.drawable.msg_copy_photo));
        rows.put(MessageMenuOrder.COPY_STICKER, named(config.getShowCopyAsSticker(), R.drawable.msg_copy_photo));
        rows.put(MessageMenuOrder.SAVE_DOWNLOADS, new Row(getString(R.string.SaveToDownloads), R.drawable.msg_download, null));
        rows.put(MessageMenuOrder.SHARE_FILE, new Row(getString(R.string.ShareFile), R.drawable.msg_shareout, null));
        rows.put(MessageMenuOrder.ADD_STICKER, named(config.getShowAddToStickers(), R.drawable.msg_sticker));
        rows.put(MessageMenuOrder.FAVORITE, named(config.getShowAddToFavorites(), R.drawable.msg_fave));
        rows.put(MessageMenuOrder.FORWARD, new Row(getString(R.string.Forward), R.drawable.msg_forward, config.getShowForward()));
        rows.put(MessageMenuOrder.FORWARD_NOQUOTE, named(config.getShowNoQuoteForward(), R.drawable.msg_forward_noquote));
        rows.put(MessageMenuOrder.REMINDER, named(config.getShowSetReminder(), R.drawable.msg_calendar2));
        rows.put(MessageMenuOrder.SAVE_MESSAGE, new Row(getString(R.string.AddToSavedMessages), R.drawable.msg_saved, NekoConfig.showAddToSavedMessages));
        rows.put(MessageMenuOrder.BOOKMARK, new Row(getString(R.string.AddBookmark), R.drawable.msg_fave, config.getShowAddToBookmark()));
        rows.put(MessageMenuOrder.REPEAT, new Row(getString(R.string.Repeat), R.drawable.msg_repeat, NekoConfig.showRepeat));
        rows.put(MessageMenuOrder.REPEAT_COPY, named(config.getShowRepeatAsCopy(), R.drawable.msg_repeat));
        rows.put(MessageMenuOrder.STASH, named(config.getShowStash(), R.drawable.msg_archive));
        rows.put(MessageMenuOrder.SELF_DESTRUCT, new Row(getString(R.string.SelfDestruct), R.drawable.msg_autodelete, config.getShowSelfDestruct()));
        rows.put(MessageMenuOrder.IMAGE, named(config.getShowShareAsImage(), R.drawable.msg_gallery));
        rows.put(MessageMenuOrder.DELETE_FILE, new Row(getString(R.string.DeleteDownloadedFile), R.drawable.msg_clear, NekoConfig.showDeleteDownloadedFile));
        rows.put(MessageMenuOrder.VIEW_HISTORY, new Row(getString(R.string.ViewHistory), R.drawable.menu_recent, NekoConfig.showViewHistory));
        rows.put(MessageMenuOrder.TRANSLATE, new Row(getString(R.string.Translate), R.drawable.msg_translate, NekoConfig.showTranslate));
        rows.put(MessageMenuOrder.TRANSLATE_LLM, named(config.getShowTranslateMessageLLM(), R.drawable.magic_stick_solar));
        rows.put(MessageMenuOrder.SHARE_MESSAGES, new Row(getString(R.string.ShareMessages), R.drawable.msg_shareout, NekoConfig.showShareMessages));
        rows.put(MessageMenuOrder.HIDE, new Row(getString(R.string.Hide), R.drawable.msg_disable, NekoConfig.showMessageHide));
        rows.put(MessageMenuOrder.STATISTICS, new Row(getString(R.string.ViewStatistics), R.drawable.msg_stats, config.getShowViewStatistics()));
        rows.put(MessageMenuOrder.PIN, new Row(getString(R.string.PinMessage), R.drawable.msg_pin, null));
        rows.put(MessageMenuOrder.EDIT, new Row(getString(R.string.Edit), R.drawable.msg_edit, null));
        rows.put(MessageMenuOrder.REPORT, new Row(getString(R.string.ReportChat), R.drawable.msg_report, NekoConfig.showReport));
        rows.put(MessageMenuOrder.EDITS_HISTORY, new Row(getString(R.string.EditsHistoryMenuText), R.drawable.msg_log, null));
        rows.put(MessageMenuOrder.READ_MESSAGE, new Row(getString(R.string.GhostReadMessage), R.drawable.msg_view_file, null));
        rows.put(MessageMenuOrder.DELETE, new Row(getString(R.string.Delete), R.drawable.msg_delete, null));
        rows.put(MessageMenuOrder.ADMIN, new Row(getString(R.string.EditAdminRights), R.drawable.profile_admin, NekoConfig.showAdminActions));
        rows.put(MessageMenuOrder.PERMISSIONS, new Row(getString(R.string.ChangePermissions), R.drawable.msg_permissions, NekoConfig.showChangePermissions));
        rows.put(MessageMenuOrder.DETAILS, new Row(getString(R.string.MessageDetails), R.drawable.msg_info, NekoConfig.showMessageDetails));
        return rows;
    }

    /** These switches have a string under their own config key. */
    private static Row named(ConfigItem toggle, int icon) {
        return new Row(getString(toggle.getKey()), icon, toggle);
    }

    private static List<String> storedIcons() {
        return MessageMenuIcons.parse(NaConfig.INSTANCE.getMessageMenuIcons().String(), NaConfig.INSTANCE.getGroupedMessageMenu().Bool());
    }

    public static AlertDialog create(BaseFragment fragment) {
        Context context = fragment.getContext();
        RecyclerView listView = new RecyclerView(context);
        listView.setLayoutManager(new LinearLayoutManager(context));
        ListAdapter adapter = new ListAdapter(fragment);
        listView.setAdapter(adapter);
        new ItemTouchHelper(new DragCallback(adapter)).attachToRecyclerView(listView);

        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(getString(R.string.MessageMenu));
        builder.setMessage(getString(R.string.MessageMenuOrderHint));
        // A fixed height, so the list scrolls itself and a drag to its edge can carry on; the dialog's own
        // scroll view would lay every row out and never scroll under a drag.
        builder.setView(listView, (int) (AndroidUtilities.displaySize.y * 0.6f / AndroidUtilities.density));
        builder.setPositiveButton(getString(R.string.OK), null);
        builder.setNeutralButton(getString(R.string.MessageMenuOrderReset), (dialog, which) -> {
            NaConfig.INSTANCE.getMessageMenuOrder().setConfigString("");
            NaConfig.INSTANCE.getMessageMenuIcons().setConfigString("");
        });
        return builder.create();
    }

    private static final class ListAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        private static final int TYPE_PLAIN = 0;
        private static final int TYPE_SWITCH = 1;
        private static final int TYPE_TITLE = 2;

        // Not order keys, but they sit in the same list.
        private static final String REACTIONS = "#reactions";
        private static final String ICONS_TITLE = "#icons";
        private static final String MENU_TITLE = "#menu";
        /** The first position an item can take: the reactions switch and the Icons title stay put. */
        private static final int FIRST = 2;

        private final BaseFragment fragment;
        private final Context context;
        private final Map<String, Row> byKey = rows();
        /** The reactions switch, the Icons title, the icons, the Menu title, the menu. */
        private final List<String> list = new ArrayList<>();

        ListAdapter(BaseFragment fragment) {
            this.fragment = fragment;
            this.context = fragment.getContext();
            // The reactions bar sits above the menu, so its switch stays first and out of the order.
            byKey.put(REACTIONS, named(NaConfig.INSTANCE.getShowReactions(), R.drawable.msg_reactions2));
            List<String> icons = storedIcons();
            list.add(REACTIONS);
            list.add(ICONS_TITLE);
            list.addAll(icons);
            list.add(MENU_TITLE);
            list.addAll(storedMenu(icons));
        }

        private static List<String> storedMenu(List<String> icons) {
            List<String> menu = MessageMenuOrder.parse(NaConfig.INSTANCE.getMessageMenuOrder().String());
            menu.removeAll(icons);
            return menu;
        }

        private List<String> icons() {
            return new ArrayList<>(list.subList(FIRST, list.indexOf(MENU_TITLE)));
        }

        boolean canDrag(int position) {
            return position >= FIRST && !MENU_TITLE.equals(list.get(position));
        }

        /** Past the Menu title is into the other section, so the title is a target too, unless the icons are full. */
        boolean canMove(int from, int to) {
            if (from < FIRST || to < FIRST) return false;
            int title = list.indexOf(MENU_TITLE);
            return from < title || to > title || title - FIRST < MessageMenuIcons.MAX;
        }

        void move(int from, int to) {
            list.add(to, list.remove(from));
            notifyItemMoved(from, to);
            // Saved on every step, not on the drop: closing the dialog mid-drag never reports one.
            List<String> icons = icons();
            if (!icons.equals(storedIcons())) saveIcons(icons);
            List<String> menu = new ArrayList<>(list.subList(list.indexOf(MENU_TITLE) + 1, list.size()));
            // Icons aren't in it; one dragged back is saved with the place it was dropped at.
            if (!menu.equals(storedMenu(icons))) NaConfig.INSTANCE.getMessageMenuOrder().setConfigString(String.join(",", menu));
        }

        /**
         * Turns on the switch of an item just dragged here. The first edit does it for the whole fixed group,
         * which showed its icons whatever their switches said.
         */
        private void saveIcons(List<String> icons) {
            String stored = NaConfig.INSTANCE.getMessageMenuIcons().String();
            List<String> before = storedIcons();
            List<String> wanted = new ArrayList<>(icons);
            if (MessageMenuIcons.isEdited(stored)) wanted.removeAll(before);
            else wanted.addAll(before);
            NaConfig.INSTANCE.getMessageMenuIcons().setConfigString(MessageMenuIcons.serialize(icons));
            for (String key : wanted) {
                ConfigItem toggle = byKey.get(key).toggle;
                if (toggle == null || toggle.Bool()) continue;
                toggle.setConfigBool(true);
                notifyItemChanged(list.indexOf(key), key);
            }
            notifyItemChanged(FIRST - 1, ICONS_TITLE);
        }

        private boolean isOn(String key) {
            ConfigItem toggle = byKey.get(key).toggle;
            return toggle != null && (toggle.Bool()
                    || !MessageMenuIcons.isEdited(NaConfig.INSTANCE.getMessageMenuIcons().String()) && icons().contains(key));
        }

        private void toggle(String key, TextCell cell) {
            List<String> icons = icons();
            // The fixed group ignores the switches, so switching one of its icons makes the group the user's own.
            if (icons.contains(key) && !MessageMenuIcons.isEdited(NaConfig.INSTANCE.getMessageMenuIcons().String())) saveIcons(icons);
            cell.setChecked(byKey.get(key).toggle.toggleConfigBool());
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
        }

        // A plain row has no switch at all: a hidden one would still be read out by TalkBack.
        @Override
        public int getItemViewType(int position) {
            Row row = byKey.get(list.get(position));
            return row == null ? TYPE_TITLE : row.toggle != null ? TYPE_SWITCH : TYPE_PLAIN;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View cell;
            if (viewType == TYPE_TITLE) {
                cell = new HeaderCell(context, 23, fragment.getResourceProvider());
            } else {
                cell = new TextCell(context, 23, false, viewType == TYPE_SWITCH, fragment.getResourceProvider());
                cell.setBackground(Theme.getSelectorDrawable(false));
            }
            cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerView.ViewHolder(cell) {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            String key = list.get(position);
            Row row = byKey.get(key);
            if (row == null) {
                ((HeaderCell) holder.itemView).setText(ICONS_TITLE.equals(key)
                        ? formatString(R.string.MessageMenuIconsSection, list.indexOf(MENU_TITLE) - FIRST, MessageMenuIcons.MAX)
                        : getString(R.string.MessageMenuRowsSection));
                return;
            }
            TextCell cell = (TextCell) holder.itemView;
            cell.setTextAndCheckAndIcon(row.title, isOn(key), row.icon, false);
            if (row.toggle != null) cell.setOnClickListener(v -> toggle(key, cell));
        }

        @Override
        public int getItemCount() {
            return list.size();
        }
    }

    private static final class DragCallback extends ItemTouchHelper.Callback {

        private final ListAdapter adapter;

        DragCallback(ListAdapter adapter) {
            this.adapter = adapter;
        }

        @Override
        public int getMovementFlags(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
            int position = viewHolder.getAdapterPosition();
            return position >= 0 && adapter.canDrag(position) ? makeMovementFlags(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) : 0;
        }

        @Override
        public boolean canDropOver(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder current, @NonNull RecyclerView.ViewHolder target) {
            return adapter.canMove(current.getAdapterPosition(), target.getAdapterPosition());
        }

        @Override
        public boolean onMove(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder source, @NonNull RecyclerView.ViewHolder target) {
            int from = source.getAdapterPosition();
            int to = target.getAdapterPosition();
            if (!adapter.canMove(from, to)) return false;
            adapter.move(from, to);
            return true;
        }

        @Override
        public void onSelectedChanged(RecyclerView.ViewHolder viewHolder, int actionState) {
            super.onSelectedChanged(viewHolder, actionState);
            if (viewHolder != null && actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                // Rows are see-through, so the lifted one gets the dialog's colour to cover those it passes.
                viewHolder.itemView.setBackgroundColor(Theme.getColor(Theme.key_dialogBackground));
                viewHolder.itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }
        }

        @Override
        public void clearView(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
            super.clearView(recyclerView, viewHolder);
            viewHolder.itemView.setBackground(Theme.getSelectorDrawable(false));
        }

        @Override
        public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
        }
    }
}
