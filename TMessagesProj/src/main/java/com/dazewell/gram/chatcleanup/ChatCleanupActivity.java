package com.dazewell.gram.chatcleanup;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatPluralString;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.DialogInterface;
import android.graphics.PorterDuff;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.SimpleTextView;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.UserCell;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.Bulletin;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.UniversalRecyclerView;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;
import org.telegram.utils.glass.BaseFragmentSimpleGlass;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Private chats that are likely junk, to archive, delete or block many at once (#chat-cleanup). The main list and the
 * Archive are shown one at a time, and a button only ever acts on the one shown.
 *
 * <p>Nothing is listed until {@link ChatCleanupScan} is done, and the selection it starts with is made once, then. From
 * there a chat is only ever selected by hand. The rows are made anew from the app's current state on every change and
 * once more before an action, so a chat that stopped qualifying is left alone.
 */
public class ChatCleanupActivity extends UniversalFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int BUTTON_SKIP = 1;
    private static final int RADIO_MAIN = 2;
    private static final int RADIO_ARCHIVE = 3;
    private static final int[] GROUPS = {ChatCleanupRules.DELETED, ChatCleanupRules.STRANGER, ChatCleanupRules.SPAM, ChatCleanupRules.BOT};
    private static final int BOTTOM_HEIGHT = 68;
    private static final int PREVIEW_LENGTH = 100;
    private static final long REFRESH_DELAY_MS = 300;
    /** By then the server is likely making the app wait, or a page of the list failed. */
    private static final long SKIP_DELAY_MS = 10_000;

    private static final class Row {
        final TLRPC.User user;
        final int group;
        final int date;
        final String status;

        Row(TLRPC.User user, int group, int date, String status) {
            this.user = user;
            this.group = group;
            this.date = date;
            this.status = status;
        }
    }

    /** Of the shown place only, while the selection is kept for both. */
    private final ArrayList<Row> rows = new ArrayList<>();
    private boolean inArchive;
    private int countMain;
    private int countArchive;
    private boolean archiveUnchecked;
    private final Set<Long> selected = new HashSet<>();
    /** Dealt with here, though the app may still hold the chat for a moment. */
    private final Set<Long> gone = new HashSet<>();
    private int unchecked;
    private ChatCleanupScan scan;
    private boolean selectionMade;
    private boolean canSkip;
    /** Archiving waits for the undo bar to close: a request already on its way can't be reliably taken back. */
    private Runnable pendingArchive;
    private Bulletin pendingBulletin;

    private FrameLayout bottom;
    private ButtonWithCounterView mainButton;
    private ImageView removeButton;
    private ItemOptions menu;

    private final Runnable refresh = this::refreshRows;
    private final Runnable offerSkip = () -> {
        canSkip = true;
        updateList(false);
    };

    @Override
    public boolean onFragmentCreate() {
        getNotificationCenter().addObserver(this, NotificationCenter.dialogsNeedReload);
        getNotificationCenter().addObserver(this, NotificationCenter.contactsDidLoad);
        scan = new ChatCleanupScan(currentAccount, getClassGuid(), this::onScanChanged);
        scan.start();
        AndroidUtilities.runOnUIThread(offerSkip, SKIP_DELAY_MS);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        getNotificationCenter().removeObserver(this, NotificationCenter.dialogsNeedReload);
        getNotificationCenter().removeObserver(this, NotificationCenter.contactsDidLoad);
        AndroidUtilities.cancelRunOnUIThread(offerSkip);
        AndroidUtilities.cancelRunOnUIThread(refresh);
        scan.stop();
        commitArchive();
        super.onFragmentDestroy();
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshRows();
    }

    @Override
    public void onPause() {
        super.onPause();
        // the app may not come back from the background, and the bar must not offer what can't be undone any more
        commitArchive();
        if (pendingBulletin != null) pendingBulletin.hide(false, 0);
        pendingBulletin = null;
        if (menu != null) menu.dismiss(); // a popup window of its own, which would stay on top
        menu = null;
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (!scan.isDone()) return;
        AndroidUtilities.cancelRunOnUIThread(refresh);
        AndroidUtilities.runOnUIThread(refresh, REFRESH_DELAY_MS);
    }

    private void onScanChanged() {
        if (scan.isDone()) {
            AndroidUtilities.cancelRunOnUIThread(offerSkip);
            refreshRows();
        } else {
            updateList(false);
        }
    }

    // --- rows ---

    private void refreshRows() {
        AndroidUtilities.cancelRunOnUIThread(refresh);
        if (!scan.isDone()) return;
        rows.clear();
        unchecked = countMain = countArchive = 0;
        archiveUnchecked = false;
        Set<Long> listed = new HashSet<>();
        for (Map.Entry<Long, TLRPC.User> chat : ChatCleanupChats.eligible(currentAccount).entrySet()) {
            long id = chat.getKey();
            if (gone.contains(id)) continue;
            if (scan.wrote(id) != ChatCleanupRules.WROTE && ChatCleanupChats.wroteInMemory(currentAccount, id)) {
                scan.markWrote(id);
                selected.remove(id); // answered since it was selected
            }
            TLRPC.Dialog dialog = getMessagesController().dialogs_dict.get(id);
            boolean archived = dialog != null && dialog.folder_id != 0;
            int wrote = scan.wrote(id);
            int group = ChatCleanupChats.group(currentAccount, chat.getValue(), wrote);
            if (group == ChatCleanupRules.NONE) {
                if (wrote == ChatCleanupRules.UNKNOWN && ChatCleanupChats.group(currentAccount, chat.getValue(), ChatCleanupRules.NEVER_WROTE) != ChatCleanupRules.NONE) {
                    if (archived == inArchive) unchecked++;
                    archiveUnchecked |= archived;
                }
                continue;
            }
            listed.add(id);
            if (!selectionMade && scan.areContactsKnown() && ChatCleanupRules.selectedAtFirst(group, wrote)) selected.add(id);
            if (archived) countArchive++;
            else countMain++;
            if (archived != inArchive) continue;
            int date = dialog == null ? 0 : dialog.last_message_date;
            rows.add(new Row(chat.getValue(), group, date, status(id, date)));
        }
        selected.retainAll(listed);
        boolean first = !selectionMade;
        selectionMade = true;
        if (first && countMain == 0 && countArchive > 0) {
            inArchive = true;
            refreshRows();
            return;
        }
        // the list's own order, newest first, except for the bots: the silent ones are the likely junk
        rows.sort((a, b) -> a.group != b.group ? Integer.compare(a.group, b.group)
                : a.group == ChatCleanupRules.BOT ? Integer.compare(a.date, b.date) : 0);
        updateList(true);
    }

    /** "12 Mar · Hi, want to earn…" */
    private String status(long dialogId, int date) {
        String when = date == 0 ? "" : LocaleController.stringForMessageListDate(date);
        ArrayList<MessageObject> messages = getMessagesController().dialogMessage.get(dialogId);
        MessageObject message = messages == null || messages.isEmpty() ? null : messages.get(0);
        if (message == null) return when;
        CharSequence text = TextUtils.isEmpty(message.caption) ? message.messageText : message.caption;
        if (TextUtils.isEmpty(text)) return when;
        String preview = text.subSequence(0, Math.min(text.length(), PREVIEW_LENGTH)).toString().replace('\n', ' ').trim();
        return when.isEmpty() ? preview : when + " · " + preview;
    }

    /** The selected chats that still qualify right now. */
    private ArrayList<Long> selection() {
        refreshRows();
        ArrayList<Long> ids = new ArrayList<>();
        for (Row row : rows) {
            if (selected.contains(row.user.id)) ids.add(row.user.id);
        }
        return ids;
    }

    private int countSelected() {
        int count = 0;
        for (int group : GROUPS) count += countSelected(group);
        return count;
    }

    private int countSelected(int group) {
        int count = 0;
        for (Row row : rows) {
            if (row.group == group && selected.contains(row.user.id)) count++;
        }
        return count;
    }

    private int countAll(int group) {
        int count = 0;
        for (Row row : rows) {
            if (row.group == group) count++;
        }
        return count;
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        if (!scan.isDone()) {
            items.add(UItem.asCenterShadow(scan.total() == 0 ? getString(R.string.ChatCleanupLoading)
                    : formatString(R.string.ChatCleanupChecking, scan.checked(), scan.total())));
            if (canSkip) {
                items.add(UItem.asButton(BUTTON_SKIP, getString(R.string.ChatCleanupSkip)).accent());
                items.add(UItem.asShadow(getString(R.string.ChatCleanupSkipInfo)));
            }
            return;
        }
        if (inArchive || countArchive > 0 || archiveUnchecked) {
            items.add(UItem.asRadio(RADIO_MAIN, getString(R.string.ChatCleanupMainList), String.valueOf(countMain)).setChecked(!inArchive));
            items.add(UItem.asRadio(RADIO_ARCHIVE, getString(R.string.ChatCleanupInArchive), String.valueOf(countArchive)).setChecked(inArchive));
            items.add(UItem.asShadow(null));
        }
        for (int group : GROUPS) {
            int count = countAll(group);
            if (count == 0) continue;
            items.add(GroupHeader.of(group, getString(title(group)) + " · " + count,
                    getString(countSelected(group) == count ? R.string.DeselectAll : R.string.SelectAll), v -> toggleGroup(group)));
            for (Row row : rows) {
                if (row.group == group) items.add(ChatRow.of(row, selected.contains(row.user.id)));
            }
            items.add(UItem.asShadow(getString(info(group))));
        }
        if (rows.isEmpty()) items.add(UItem.asCenterShadow(getString(R.string.ChatCleanupEmpty)));
        if (unchecked > 0) items.add(UItem.asShadow(formatPluralString("ChatCleanupUnchecked", unchecked)));
        if (scan.isListCut()) items.add(UItem.asShadow(getString(R.string.ChatCleanupListCut)));
    }

    private static int title(int group) {
        switch (group) {
            case ChatCleanupRules.DELETED: return R.string.ChatCleanupDeleted;
            case ChatCleanupRules.STRANGER: return R.string.ChatCleanupStrangers;
            case ChatCleanupRules.SPAM: return R.string.ChatCleanupSpam;
            default: return R.string.ChatCleanupBots;
        }
    }

    private static int info(int group) {
        switch (group) {
            case ChatCleanupRules.DELETED: return R.string.ChatCleanupDeletedInfo;
            case ChatCleanupRules.STRANGER: return R.string.ChatCleanupStrangersInfo;
            case ChatCleanupRules.SPAM: return R.string.ChatCleanupSpamInfo;
            default: return R.string.ChatCleanupBotsInfo;
        }
    }

    private void toggleGroup(int group) {
        boolean select = countSelected(group) < countAll(group);
        for (Row row : rows) {
            if (row.group != group) continue;
            if (select) selected.add(row.user.id);
            else selected.remove(row.user.id);
        }
        updateList(true);
    }

    private void updateList(boolean animated) {
        if (listView == null) return;
        listView.adapter.update(animated);
        int count = countSelected();
        mainButton.setText(getString(inArchive ? R.string.Delete : R.string.ChatCleanupArchive), false);
        mainButton.setCount(count, animated);
        mainButton.setEnabled(count > 0);
        // the main button deletes in the Archive, so the other one only blocks there
        removeButton.setImageResource(inArchive ? R.drawable.msg_block : R.drawable.msg_delete);
        removeButton.setContentDescription(getString(inArchive ? R.string.BlockUser : R.string.ChatCleanupRemove));
        boolean canRemove = inArchive ? countSelected(ChatCleanupRules.DELETED) < count : count > 0;
        removeButton.setEnabled(canRemove);
        removeButton.setAlpha(canRemove ? 1f : 0.5f);
        int visibility = rows.isEmpty() ? View.GONE : View.VISIBLE;
        if (bottom.getVisibility() != visibility) {
            bottom.setVisibility(visibility);
            applyInsets();
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == BUTTON_SKIP && !scan.isDone()) {
            scan.skip();
        } else if (item.id == RADIO_MAIN || item.id == RADIO_ARCHIVE) {
            inArchive = item.id == RADIO_ARCHIVE;
            refreshRows();
        } else if (item.object instanceof Row) {
            long id = ((Row) item.object).user.id;
            if (!selected.remove(id)) selected.add(id);
            // here and not through the list's update, which would bind the row again and skip the animation
            item.checked = selected.contains(id);
            ((ChatCell) view).setChecked(item.checked, true);
            updateList(true);
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (!(item.object instanceof Row)) return false;
        Bundle args = new Bundle();
        args.putLong("user_id", ((Row) item.object).user.id);
        if (getMessagesController().checkCanOpenChat(args, this)) presentFragment(new ChatActivity(args));
        return true;
    }

    // --- actions ---

    private void archive() {
        ArrayList<Long> ids = selection();
        if (ids.isEmpty()) return;
        commitArchive(); // the previous one, whose bar this one's replaces
        ChatCleanupChats.Choice choice = new ChatCleanupChats.Choice(currentAccount, ids);
        Runnable commit = () -> {
            ChatCleanupActions.archiveAndMute(currentAccount, choice);
            gone.removeAll(ids); // they are listed in the Archive now
        };
        hideRows(ids);
        if (!BulletinFactory.canShowBulletin(this)) {
            commit.run();
            return;
        }
        pendingArchive = commit;
        pendingBulletin = BulletinFactory.of(this).createUndoBulletin(formatPluralString("ChatCleanupArchived", ids.size()), () -> {
            if (pendingArchive != commit) return;
            pendingArchive = null;
            gone.removeAll(ids);
            selected.addAll(ids);
            refreshRows();
        }, () -> {
            if (pendingArchive != commit) return;
            commitArchive();
            refreshRows(); // the app says nothing when every one of them was let go
        }).show();
    }

    private void commitArchive() {
        Runnable archive = pendingArchive;
        pendingArchive = null;
        if (archive != null) archive.run();
    }

    private void hideRows(List<Long> ids) {
        gone.addAll(ids);
        selected.removeAll(new HashSet<>(ids));
        refreshRows();
    }

    private void showRemoveMenu() {
        int all = selection().size();
        if (all == 0) return;
        ItemOptions options = ItemOptions.makeOptions(this, removeButton);
        options.add(R.drawable.msg_delete, formatString(R.string.ChatCleanupDelete, all), true, this::confirmDelete);
        int people = blockable().size();
        if (people > 0) options.add(R.drawable.msg_block, formatString(R.string.ChatCleanupBlock, people), true, this::confirmBlock);
        menu = options;
        options.show();
    }

    /** There is no one left behind a deleted account to block or to report. */
    private ArrayList<Long> blockable() {
        ArrayList<Long> ids = selection();
        ids.removeIf(id -> {
            TLRPC.User user = getMessagesController().getUser(id);
            return user == null || user.deleted;
        });
        return ids;
    }

    private void confirmDelete() {
        ArrayList<Long> asked = selection();
        int count = asked.size();
        if (count == 0 || getParentActivity() == null) return;
        // most of them were selected by the page and not by hand, so say what is among them
        StringBuilder message = new StringBuilder();
        for (int group : GROUPS) {
            int inGroup = countSelected(group);
            if (inGroup > 0) message.append(getString(title(group))).append(": ").append(inGroup).append('\n');
        }
        message.append('\n').append(getString(R.string.ChatCleanupDeleteInfo));
        AlertDialog dialog = new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(formatPluralString("ChatCleanupDeleteTitle", count))
                .setMessage(message)
                .setPositiveButton(getString(R.string.Delete), (d, which) -> {
                    ArrayList<Long> ids = selection();
                    ids.retainAll(asked); // a selected chat may have been archived on another device meanwhile
                    hideRows(ids);
                    ChatCleanupActions.delete(currentAccount, ids);
                })
                .setNegativeButton(getString(R.string.Cancel), null)
                .create();
        showDialog(dialog);
        View button = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
        if (button instanceof TextView) ThemeBind.textColor((TextView) button, Theme.key_text_RedBold);
    }

    private void confirmBlock() {
        ArrayList<Long> people = blockable();
        if (people.isEmpty()) return;
        TLRPC.User only = people.size() == 1 ? getMessagesController().getUser(people.get(0)) : null;
        AlertsCreator.createBlockDialogAlert(this, people.size(), true, only, (report, delete) -> {
            ArrayList<Long> ids = blockable();
            ids.retainAll(people); // the same as in confirmDelete
            if (ids.isEmpty()) return;
            WeakReference<ChatCleanupActivity> page = new WeakReference<>(this); // the blocks go on without it
            ChatCleanupActions.block(currentAccount, new ChatCleanupChats.Choice(currentAccount, ids), report, delete, id -> {
                ChatCleanupActivity shown = page.get();
                if (shown != null) shown.onBlockSkipped(id);
            });
            if (delete) {
                hideRows(ids);
            } else {
                selected.removeAll(new HashSet<>(ids));
                updateList(true);
            }
            BulletinFactory.of(this).createSimpleBulletin(R.raw.ic_ban, formatPluralString("ChatCleanupBlocking", ids.size())).show();
        });
    }

    private void onBlockSkipped(long id) {
        if (gone.remove(id) && !isFinished) refreshRows();
    }

    // --- views ---

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.ChatCleanup);
    }

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    @Override
    protected RecyclerListView getListViewForSimpleGlass() {
        return listView;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        fragmentView = super.createView(context);
        listView.setSections();
        listView.setSectionsDrawBackground(true);

        mainButton = new ButtonWithCounterView(context, getResourceProvider()).setRound();
        mainButton.setOnClickListener(v -> {
            if (inArchive) confirmDelete();
            else archive();
        });

        removeButton = new ImageView(context);
        removeButton.setScaleType(ImageView.ScaleType.CENTER);
        ThemeBind.colorFilter(removeButton, Theme.key_text_RedBold, getResourceProvider(), PorterDuff.Mode.SRC_IN);
        ThemeBind.selectorBackground(removeButton,
                Theme.createSimpleSelectorRoundRectDrawable(dp(24), getThemedColor(Theme.key_windowBackgroundWhite), getThemedColor(Theme.key_listSelector)),
                ThemeBind.of(Theme.key_windowBackgroundWhite), ThemeBind.of(Theme.key_listSelector), getResourceProvider());
        removeButton.setOnClickListener(v -> {
            if (inArchive) confirmBlock();
            else showRemoveMenu();
        });

        // the bottom button of ChannelColorActivity, with a second one beside it
        boolean rtl = LocaleController.isRTL;
        bottom = new FrameLayout(context);
        bottom.setBackground(getBaseSimpleGlass().createNavigationBarFadeDrawable(bottom));
        bottom.addView(mainButton, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 48, Gravity.BOTTOM, rtl ? 66 : 10, 10, rtl ? 10 : 66, 10));
        bottom.addView(removeButton, LayoutHelper.createFrame(48, 48, Gravity.BOTTOM | (rtl ? Gravity.LEFT : Gravity.RIGHT), 10, 10, 10, 10));
        bottom.setVisibility(View.GONE);
        contentView.addView(bottom, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, BOTTOM_HEIGHT, Gravity.BOTTOM));
        Bulletin.addDelegate(this, new Bulletin.Delegate() {
            @Override
            public int getBottomOffset(int tag) {
                return bottom.getVisibility() == View.VISIBLE ? bottom.getMeasuredHeight() : mSystemInsets.bottom;
            }
        });
        updateList(false);
        return fragmentView;
    }

    @Override
    protected void onViewCreated(View view) {
        super.onViewCreated(view);
        applyInsets();
    }

    @Override
    public void onInsets(int left, int top, int right, int bottom) {
        applyInsets();
    }

    private void applyInsets() {
        if (bottom == null) return;
        ViewGroup.LayoutParams params = bottom.getLayoutParams();
        params.height = dp(BOTTOM_HEIGHT) + mSystemInsets.bottom;
        bottom.setLayoutParams(params);
        bottom.setPadding(mSystemInsets.left, 0, mSystemInsets.right, mSystemInsets.bottom);
        int top = simpleActionBar != null && simpleActionBar.getOccupyStatusBar() ? Math.max(mSystemInsets.top, AndroidUtilities.statusBarHeight) : mSystemInsets.top;
        BaseFragmentSimpleGlass.setListViewParams(listView, top, mSystemInsets.bottom,
                ActionBar.getCurrentActionBarHeight(), bottom.getVisibility() == View.VISIBLE ? dp(BOTTOM_HEIGHT) : 0);
    }

    private static final class ChatCell extends UserCell {
        ChatCell(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context, 6, 2, false, false, resourcesProvider);
            setRightPadding(dp(12), false, true); // the second line would run under the checkbox
        }
    }

    public static final class ChatRow extends UItem.UItemFactory<ChatCell> {
        static { setup(new ChatRow()); }

        static UItem of(Row row, boolean checked) {
            UItem item = UItem.ofFactory(ChatRow.class);
            item.dialogId = row.user.id;
            item.object = row;
            item.checked = checked;
            return item;
        }

        @Override
        public ChatCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
            return new ChatCell(context, resourcesProvider);
        }

        @Override
        public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
            Row row = (Row) item.object;
            ChatCell cell = (ChatCell) view;
            cell.setData(row.user, UserObject.getUserName(row.user), row.status, 0, divider);
            cell.setChecked(item.checked, false);
        }

        @Override
        public boolean equals(UItem a, UItem b) {
            return a.dialogId == b.dialogId;
        }

        @Override
        public boolean contentsEquals(UItem a, UItem b) {
            return a.checked == b.checked && ((Row) a.object).user == ((Row) b.object).user
                    && TextUtils.equals(((Row) a.object).status, ((Row) b.object).status);
        }
    }

    /** The group's name and size, with a button for the whole group at the other end. */
    public static final class GroupHeader extends UItem.UItemFactory<HeaderCell> {
        static { setup(new GroupHeader()); }

        static UItem of(int group, String title, String button, View.OnClickListener onClick) {
            UItem item = UItem.ofFactory(GroupHeader.class);
            item.id = group;
            item.text = title;
            item.subtext = button;
            item.clickCallback = onClick;
            return item;
        }

        @Override
        public boolean isClickable() {
            return false;
        }

        @Override
        public HeaderCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
            HeaderCell cell = new HeaderCell(context, Theme.key_windowBackgroundWhiteBlueHeader, 20, 7, true, resourcesProvider);
            SimpleTextView button = cell.getTextView2();
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) button.getLayoutParams();
            params.width = LayoutHelper.WRAP_CONTENT; // the rest of the header isn't the button
            params.topMargin = dp(7); // level with the title
            params.leftMargin = params.rightMargin = dp(12);
            button.setWidthWrapContent(true);
            button.setPadding(dp(8), 0, dp(8), 0);
            button.setGravity(Gravity.CENTER_VERTICAL | (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT));
            ThemeBind.textColor(button, Theme.key_windowBackgroundWhiteBlueText2, resourcesProvider);
            return cell;
        }

        @Override
        public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
            HeaderCell cell = (HeaderCell) view;
            cell.setText(item.text);
            cell.setText2(item.subtext);
            cell.getTextView2().requestLayout(); // it keeps the old text's width otherwise
            cell.getTextView2().setOnClickListener(item.clickCallback);
        }

        @Override
        public boolean equals(UItem a, UItem b) {
            return a.id == b.id;
        }

        @Override
        public boolean contentsEquals(UItem a, UItem b) {
            return TextUtils.equals(a.text, b.text) && TextUtils.equals(a.subtext, b.subtext);
        }
    }
}
