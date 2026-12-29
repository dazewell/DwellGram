package com.dazewell.gram.messagemenu;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.HapticFeedbackConstants;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import tw.nekomimi.nekogram.NekoConfig;
import tw.nekomimi.nekogram.config.ConfigItem;
import xyz.nextalone.nagram.NaConfig;

/**
 * Message Menu settings: tap an item to show or hide it, hold and drag it to move it, like the Text
 * style list. Both save at once.
 */
public final class MessageMenuDialog {

    /** @param toggle null for an item without a setting of its own, hidden through NaConfig.messageMenuHidden */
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
        rows.put(MessageMenuOrder.SHARE, new Row(getString(R.string.ShareFile), R.drawable.msg_shareout, null));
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

    private static boolean isShown(String key, Row row) {
        return row.toggle != null ? row.toggle.Bool() : !MessageMenuOrder.keys(NaConfig.INSTANCE.getMessageMenuHidden().String()).contains(key);
    }

    private static void toggle(String key, Row row) {
        if (row.toggle != null) {
            row.toggle.toggleConfigBool();
            return;
        }
        List<String> hidden = MessageMenuOrder.keys(NaConfig.INSTANCE.getMessageMenuHidden().String());
        if (!hidden.remove(key)) hidden.add(key);
        NaConfig.INSTANCE.getMessageMenuHidden().setConfigString(String.join(",", hidden));
    }

    public static AlertDialog create(BaseFragment fragment) {
        Context context = fragment.getContext();
        Map<String, Row> byKey = rows();
        List<String> order = MessageMenuOrder.parse(NaConfig.INSTANCE.getMessageMenuOrder().String());
        // The reactions bar sits above the menu, so its switch stays first and out of the order.
        Row reactions = named(NaConfig.INSTANCE.getShowReactions(), R.drawable.msg_reactions2);

        RecyclerView listView = new RecyclerView(context);
        listView.setLayoutManager(new LinearLayoutManager(context));
        listView.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                TextCell cell = new TextCell(context, 23, false, true, fragment.getResourceProvider());
                cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                cell.setBackground(Theme.getSelectorDrawable(false));
                return new RecyclerView.ViewHolder(cell) {
                };
            }

            @Override
            public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
                String key = position == 0 ? null : order.get(position - 1);
                Row row = position == 0 ? reactions : byKey.get(key);
                TextCell cell = (TextCell) holder.itemView;
                cell.setTextAndCheckAndIcon(row.title, isShown(key, row), row.icon, false);
                cell.setOnClickListener(v -> {
                    toggle(key, row);
                    cell.setChecked(isShown(key, row));
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                });
            }

            @Override
            public int getItemCount() {
                return order.size() + 1;
            }
        });

        new ItemTouchHelper(new ItemTouchHelper.Callback() {
            @Override
            public int getMovementFlags(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
                return viewHolder.getAdapterPosition() > 0 ? makeMovementFlags(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) : 0;
            }

            @Override
            public boolean canDropOver(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder current, @NonNull RecyclerView.ViewHolder target) {
                return target.getAdapterPosition() > 0;
            }

            @Override
            public boolean onMove(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder source, @NonNull RecyclerView.ViewHolder target) {
                int from = source.getAdapterPosition();
                int to = target.getAdapterPosition();
                if (from <= 0 || to <= 0) return false;
                order.add(to - 1, order.remove(from - 1));
                recyclerView.getAdapter().notifyItemMoved(from, to);
                // Saved on every step, not on the drop: closing the dialog mid-drag never reports one.
                NaConfig.INSTANCE.getMessageMenuOrder().setConfigString(String.join(",", order));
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
        }).attachToRecyclerView(listView);

        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(getString(R.string.MessageMenu));
        builder.setMessage(NaConfig.INSTANCE.getMessageMenuMore().Bool()
                ? LocaleController.formatString(R.string.MessageMenuOrderHintMore, MessageMenuMore.ROWS) : getString(R.string.MessageMenuOrderHint));
        // A fixed height, so the list scrolls itself and a drag to its edge can carry on; the dialog's own
        // scroll view would lay every row out and never scroll under a drag.
        builder.setView(listView, (int) (AndroidUtilities.displaySize.y * 0.6f / AndroidUtilities.density));
        builder.setPositiveButton(getString(R.string.OK), null);
        builder.setNeutralButton(getString(R.string.MessageMenuOrderReset), (dialog, which) ->
                NaConfig.INSTANCE.getMessageMenuOrder().setConfigString(""));
        return builder.create();
    }
}
