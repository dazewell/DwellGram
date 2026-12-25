package com.dazewell.gram.selfdestruct;

import static org.telegram.messenger.LocaleController.formatDateTime;
import static org.telegram.messenger.LocaleController.formatPluralString;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.DialogInterface;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;

import com.dazewell.gram.chatlock.ChatLockController;
import com.dazewell.gram.hidelastmessage.HideLastMessageController;
import com.dazewell.gram.hidename.HideNameController;
import com.dazewell.gram.hidename.HideNameHeader;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.UserCell;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.Forum.ForumUtilities;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.UniversalRecyclerView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import tw.nekomimi.nekogram.helpers.PasscodeHelper;

/**
 * This account's armed messages, chat by chat, to find, disarm or delete one that got lost in the history: while it waits
 * for a reaction or a reply, it holds the background connection.
 */
public class SelfDestructListActivity extends UniversalFragment {

    private static final int BUTTON_DISARM_ALL = 1;
    private static final int QUOTE_LENGTH = 120;

    private static final class Row {
        final SelfDestructEntry entry;
        final TLObject peer;
        final String chat;
        final CharSequence text;
        final String status;

        Row(SelfDestructEntry entry, TLObject peer, String chat, CharSequence text, String status) {
            this.entry = entry;
            this.peer = peer;
            this.chat = chat;
            this.text = text;
            this.status = status;
        }
    }

    private final ArrayList<Row> rows = new ArrayList<>();
    /** by the entry itself, whose key changes when the first message of an album is deleted */
    private final Map<SelfDestructEntry, MessageObject> messages = new IdentityHashMap<>();
    /** chats asked for since the page was opened or came back */
    private final Set<Long> requested = new HashSet<>();
    private final Set<Long> loading = new HashSet<>();
    private final Utilities.Callback<Integer> onArmedChanged = this::onArmedChanged;
    /** goes up each time the page comes back, so an answer from before can't put an old text over a new one */
    private int cycle;
    private boolean othersShown;
    private ItemOptions menu;

    /** The row in the Chats button's menu, while a message is armed in this account or in another one that isn't hidden. */
    public static void addTo(ItemOptions o, BaseFragment fragment) {
        int account = fragment.getCurrentAccount();
        if (!SelfDestructStore.hasAny(account) && !othersHaveAny(account)) return;
        o.add(R.drawable.msg_autodelete, getString(R.string.SelfDestructList), () -> fragment.presentFragment(new SelfDestructListActivity()));
    }

    private static boolean othersHaveAny(int account) {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (a != account && UserConfig.getInstance(a).isClientActivated() && !PasscodeHelper.isAccountHidden(a) && SelfDestructStore.hasAny(a)) return true;
        }
        return false;
    }

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        fragmentView = super.createView(context);
        listView.setSections();
        listView.setSectionsDrawBackground(true);
        return fragmentView;
    }

    @Override
    protected RecyclerListView getListViewForSimpleGlass() {
        return listView;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.SelfDestructList);
    }

    @Override
    public void onResume() {
        super.onResume();
        SelfDestructStore.listener = onArmedChanged;
        // the texts may have been edited meanwhile
        requested.clear();
        cycle++;
        reload();
    }

    @Override
    public void onPause() {
        super.onPause();
        if (SelfDestructStore.listener == onArmedChanged) SelfDestructStore.listener = null;
        dismissMenu();
    }

    private void dismissMenu() {
        if (menu != null) menu.dismiss();
        menu = null;
    }

    private void onArmedChanged(int account) {
        // of the others only the note about them is here
        if (account == currentAccount || othersHaveAny(currentAccount) != othersShown) reload();
    }

    // --- rows ---

    private void reload() {
        // it highlights a row's view, which may show another message once the rows move
        dismissMenu();
        rows.clear();
        Map<Long, List<SelfDestructEntry>> missing = new HashMap<>();
        for (SelfDestructEntry entry : SelfDestructStore.all(currentAccount)) {
            if (entry.ids.isEmpty()) continue;
            if (!requested.contains(entry.dialogId)) missing.computeIfAbsent(entry.dialogId, d -> new ArrayList<>()).add(entry);
        }
        requested.addAll(missing.keySet());
        loading.addAll(missing.keySet());
        for (List<SelfDestructEntry> entries : missing.values()) load(entries);
        for (SelfDestructEntry entry : SelfDestructStore.all(currentAccount)) {
            if (entry.ids.isEmpty()) continue;
            TLObject peer = entry.dialogId > 0 ? getMessagesController().getUser(entry.dialogId) : getMessagesController().getChat(-entry.dialogId);
            rows.add(new Row(entry, peer, chatName(entry.dialogId, peer), text(entry), status(entry)));
        }
        rows.sort((a, b) -> {
            int order = a.chat.compareToIgnoreCase(b.chat);
            if (order == 0) order = Long.compare(a.entry.dialogId, b.entry.dialogId);
            return order != 0 ? order : a.entry.key().compareTo(b.entry.key());
        });
        if (listView != null) listView.adapter.update(false);
    }

    /** The chat list's name for it, so a hidden name stays hidden here too. */
    private String chatName(long dialogId, TLObject peer) {
        String name;
        if (peer instanceof TLRPC.Chat) {
            name = ((TLRPC.Chat) peer).title;
        } else if (peer instanceof TLRPC.User) {
            name = UserObject.getUserName((TLRPC.User) peer);
        } else {
            name = getString(loading.contains(dialogId) ? R.string.Loading : R.string.SpecialChatsUnavailable);
        }
        name = HideNameController.listName(currentAccount, dialogId, name);
        return name == null ? "" : name;
    }

    private CharSequence text(SelfDestructEntry entry) {
        // nor does the chat list, or the lock, show what is written there
        if (HideLastMessageController.isHidden(currentAccount, entry.dialogId)
                || ChatLockController.isLocked(currentAccount, entry.dialogId) && !ChatLockController.isUnlocked(currentAccount, entry.dialogId)) {
            return getString(R.string.SelfDestructListHidden);
        }
        MessageObject message = messages.get(entry);
        CharSequence text = message == null ? null : TextUtils.isEmpty(message.caption) ? message.messageText : message.caption;
        if (TextUtils.isEmpty(text)) return getString(loading.contains(entry.dialogId) ? R.string.Loading : R.string.MessageTriggersUnavailable);
        return AndroidUtilities.replaceNewLines(text);
    }

    private static String status(SelfDestructEntry entry) {
        if (entry.fired) return getString(R.string.SelfDestructListNow);
        ArrayList<String> when = new ArrayList<>();
        if (entry.isMet()) {
            when.add(formatDateTime(entry.dueAt(), true));
        } else {
            if (entry.onReaction) when.add(getString(R.string.SelfDestructListReaction));
            if (entry.onReply) when.add(getString(R.string.SelfDestructListReply));
            if (entry.deadline > 0) when.add(formatDateTime(entry.deadline, true));
        }
        return getString(entry.replace ? R.string.SelfDestructReplace : R.string.Delete) + ": " + TextUtils.join(", ", when);
    }

    // --- loading ---

    /** The messages of one chat, from the local database, and from the server what isn't there any more. */
    private void load(List<SelfDestructEntry> entries) {
        final int account = currentAccount;
        final int generation = SelfDestructStore.generation(account);
        final int cycle = this.cycle;
        final long dialogId = entries.get(0).dialogId;
        final boolean channel = entries.get(0).channel;
        final Map<SelfDestructEntry, List<Integer>> wanted = new IdentityHashMap<>();
        for (SelfDestructEntry entry : entries) wanted.put(entry, new ArrayList<>(entry.ids));
        SelfDestructController.withPeer(account, entries.get(0), ready -> Utilities.globalQueue.postRunnable(() -> {
            MessagesStorage storage = MessagesStorage.getInstance(account);
            Map<Integer, TLRPC.Message> found = new HashMap<>();
            ArrayList<Integer> absent = new ArrayList<>();
            for (List<Integer> ids : wanted.values()) {
                for (Integer id : ids) {
                    TLRPC.Message message = storage.getMessage(dialogId, id);
                    if (message != null) found.put(id, message);
                    else absent.add(id);
                }
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (SelfDestructStore.generation(account) != generation || cycle != this.cycle) return;
                boolean ask = ready && !absent.isEmpty();
                // what is here already doesn't wait for a connection
                loaded(dialogId, wanted, found, !ask);
                if (!ask) return;
                SelfDestructController.getMessages(account, dialogId, channel, absent, false, answer -> {
                    if (cycle != this.cycle) return;
                    for (int i = 0; answer != null && i < answer.size(); i++) {
                        TLRPC.Message message = answer.get(i);
                        if (!(message instanceof TLRPC.TL_messageEmpty) && MessageObject.getDialogId(message) == dialogId) found.put(message.id, message);
                    }
                    loaded(dialogId, wanted, found, true);
                });
            });
        }));
    }

    private void loaded(long dialogId, Map<SelfDestructEntry, List<Integer>> wanted, Map<Integer, TLRPC.Message> found, boolean done) {
        if (done) loading.remove(dialogId);
        for (Map.Entry<SelfDestructEntry, List<Integer>> e : wanted.entrySet()) {
            MessageObject shown = null;
            for (Integer id : e.getValue()) {
                TLRPC.Message message = found.get(id);
                if (message == null) continue;
                MessageObject object = new MessageObject(currentAccount, message, false, false);
                // of an album the one with the caption
                if (shown == null || TextUtils.isEmpty(shown.caption) && !TextUtils.isEmpty(object.caption)) shown = object;
            }
            if (shown != null) messages.put(e.getKey(), shown);
        }
        reload();
    }

    // --- list ---

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        othersShown = othersHaveAny(currentAccount);
        String others = othersShown ? getString(R.string.SelfDestructListOtherAccounts) : null;
        if (rows.isEmpty()) {
            items.add(UItem.asCenterShadow(others != null ? others : getString(R.string.SelfDestructListEmpty)));
            return;
        }
        long dialogId = 0;
        for (Row row : rows) {
            if (row.entry.dialogId != dialogId) {
                if (dialogId != 0) items.add(UItem.asShadow(null));
                dialogId = row.entry.dialogId;
                items.add(UItem.asHeader(row.chat));
            }
            items.add(MessageRow.of(row));
        }
        String info = getString(R.string.SelfDestructListInfo);
        items.add(UItem.asShadow(others != null ? info + "\n\n" + others : info));
        if (waiting().size() > 1) {
            items.add(UItem.asButton(BUTTON_DISARM_ALL, R.drawable.msg_cancel, getString(R.string.SelfDestructListDisarmAll)).red());
            items.add(UItem.asShadow(null));
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == BUTTON_DISARM_ALL) {
            confirmDisarmAll();
            return;
        }
        if (!(item.object instanceof Row)) return;
        Row row = (Row) item.object;
        // gone from the chat, and leaves the list once the server confirms it
        if (row.entry.deleteSent) return;
        ItemOptions options = ItemOptions.makeOptions(this, view);
        options.setScrimViewBackground(listView.getClipBackground(view));
        if (row.peer != null) options.add(R.drawable.msg_message, getString(R.string.ShowInChat), () -> openChat(row.entry));
        options.add(R.drawable.msg_cancel, getString(R.string.SelfDestructDisarm), () -> {
            if (row.entry.deleteSent || !SelfDestructStore.holds(currentAccount, row.entry)) return;
            // its replacement may be with the server already, so nothing is promised
            boolean sure = !row.entry.fired;
            SelfDestructController.disarm(currentAccount, row.entry);
            if (sure) BulletinFactory.of(this).createSimpleBulletin(R.raw.fire_off, getString(R.string.SelfDestructDisarmed)).show();
        });
        // one that went off is on its way already
        if (!row.entry.fired) options.add(R.drawable.msg_delete, getString(R.string.SelfDestructListDelete), true, () -> confirmDelete(row));
        menu = options;
        options.show();
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }

    // --- actions ---

    /** What disarming still stops for certain. */
    private ArrayList<SelfDestructEntry> waiting() {
        ArrayList<SelfDestructEntry> entries = SelfDestructStore.all(currentAccount);
        entries.removeIf(entry -> entry.fired);
        return entries;
    }

    private void confirmDisarmAll() {
        if (getParentActivity() == null) return;
        // those that were counted in the question
        final ArrayList<SelfDestructEntry> entries = waiting();
        if (entries.isEmpty()) return;
        showDialog(new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(formatPluralString("SelfDestructListDisarmCount", entries.size()))
                .setMessage(getString(R.string.SelfDestructListDisarmConfirm))
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.SelfDestructDisarm), (dialog, which) -> {
                    int disarmed = 0;
                    for (SelfDestructEntry entry : entries) {
                        // it may have gone off behind the question
                        if (entry.fired || !SelfDestructStore.holds(currentAccount, entry)) continue;
                        SelfDestructController.disarm(currentAccount, entry);
                        disarmed++;
                    }
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.fire_off, disarmed == entries.size() ? getString(R.string.SelfDestructDisarmed)
                            : formatString(R.string.SelfDestructListDisarmedSome, disarmed, entries.size())).show();
                })
                .create());
    }

    private void confirmDelete(Row row) {
        if (getParentActivity() == null) return;
        SelfDestructEntry entry = row.entry;
        // the list may move behind the question, so it says which message it means
        String text = row.text.length() > QUOTE_LENGTH ? row.text.subSequence(0, QUOTE_LENGTH) + "…" : row.text.toString();
        showDialog(new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.DeleteSingleMessagesTitle))
                .setMessage(row.chat + ": " + text + "\n\n" + getString(entry.forAll ? R.string.SelfDestructListDeleteForAll : R.string.SelfDestructListDeleteForMe))
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.Delete), (dialog, which) -> SelfDestructController.deleteNow(currentAccount, entry))
                .makeRed(DialogInterface.BUTTON_POSITIVE)
                .create());
    }

    private void openChat(SelfDestructEntry entry) {
        MessageObject message = messages.get(entry);
        Bundle args = new Bundle();
        if (entry.dialogId > 0) args.putLong("user_id", entry.dialogId);
        else args.putLong("chat_id", -entry.dialogId);
        if (message != null) args.putInt("message_id", message.getId());
        else if (!entry.ids.isEmpty()) args.putInt("message_id", entry.ids.get(0));
        if (!getMessagesController().checkCanOpenChat(args, this)) return;
        ChatActivity chat = new ChatActivity(args);
        if (message != null) ForumUtilities.applyTopic(chat, MessagesStorage.TopicKey.of(entry.dialogId, message.getTopicId()));
        presentFragment(chat);
    }

    // --- cells ---

    /** UserCell with the chat's photo next to the message, without the badges that belong to the chat's name. */
    private static final class MessageCell extends UserCell {
        private final int account;
        private long rowDialogId;

        MessageCell(Context context, int account, Theme.ResourcesProvider resourcesProvider) {
            super(context, 6, 0, false, false, resourcesProvider);
            this.account = account;
        }

        void set(Row row, boolean divider) {
            rowDialogId = row.entry.dialogId;
            setData(row.peer, row.text, row.status, 0, divider);
        }

        /** Or a tap on the photo opens the chat's stories, with the name and the photo that may be hidden here. */
        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            return true;
        }

        @Override
        public void update(int mask) {
            super.update(mask);
            nameTextView.setLeftDrawable(null);
            nameTextView.setRightDrawable(null);
            if (HideNameController.inList(account, rowDialogId)) HideNameHeader.applyPhoto(avatarImageView, account, rowDialogId);
        }
    }

    public static final class MessageRow extends UItem.UItemFactory<MessageCell> {
        static { setup(new MessageRow()); }

        static UItem of(Row row) {
            UItem item = UItem.ofFactory(MessageRow.class);
            item.dialogId = row.entry.dialogId;
            item.object = row;
            return item;
        }

        @Override
        public MessageCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
            return new MessageCell(context, currentAccount, resourcesProvider);
        }

        @Override
        public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
            ((MessageCell) view).set((Row) item.object, divider);
        }
    }
}
