package com.dazewell.gram.specialchats;

import static org.telegram.messenger.LocaleController.getString;

import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;

import com.dazewell.gram.chatlock.ChatLockController;
import com.dazewell.gram.chatprivacy.ChatPrivacySheet;
import com.dazewell.gram.hidename.HideNameController;
import com.dazewell.gram.hidename.HideNameHeader;
import com.dazewell.gram.notifprofiles.NotificationProfilePicker;
import com.dazewell.gram.statustrack.StatusTrackMenu;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.UserCell;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.Forum.ForumUtilities;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.PasscodeView;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.UniversalRecyclerView;
import org.telegram.ui.LaunchActivity;
import org.telegram.ui.ProfileActivity;
import org.telegram.ui.TopicsFragment;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/**
 * This account's chats with a setting of their own (#special-chats). The list says which chats are locked or disguised,
 * so with an app passcode set it asks for it, once per time the app is in the foreground, like a locked chat.
 */
public class SpecialChatsActivity extends UniversalFragment {

    /** The page's own entry among the unlocked chats, which are dropped when the app leaves the screen. 0 is never a chat. */
    private static final long UNLOCK_KEY = 0;

    private static final class Row {
        final long dialogId;
        final TLObject peer;
        final String title;
        final String settings;

        Row(long dialogId, TLObject peer, String title, String settings) {
            this.dialogId = dialogId;
            this.peer = peer;
            this.title = title;
            this.settings = settings;
        }
    }

    private final ArrayList<Row> rows = new ArrayList<>();
    /** peers already looked up on disk, so one that isn't there is not asked for again */
    private final Set<Long> requested = new HashSet<>();
    private boolean loading;
    private PasscodeView passcodeView;
    private ItemOptions menu;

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
        return getString(R.string.SpecialChats);
    }

    @Override
    public void onResume() {
        super.onResume();
        reload();
        if (isLocked()) showPasscode();
        if (passcodeView != null) passcodeView.onResume();
    }

    @Override
    public void onPause() {
        super.onPause();
        // a popup window of its own, which would otherwise stay usable on top of the cover
        if (menu != null) menu.dismiss();
        menu = null;
        if (passcodeView == null) return;
        passcodeView.onPause();
        // The cover is on the window, so it must not outlive the page's turn on screen: a cancelled swipe back, or a chat
        // opened from a notification. Kept on any other pause, or a fingerprint prompt that pauses the app would lose its view.
        if (getParentLayout() == null || getParentLayout().getLastFragment() != this) removePasscode();
    }

    @Override
    public void onFragmentDestroy() {
        removePasscode();
        super.onFragmentDestroy();
    }

    /** Every setting opened from here is a dialog, so its closing is when a row may have changed. */
    @Override
    protected void onDialogDismiss(Dialog dialog) {
        super.onDialogDismiss(dialog);
        reload();
    }

    private boolean isLocked() {
        return SharedConfig.passcodeHash.length() > 0 && !ChatLockController.isUnlocked(currentAccount, UNLOCK_KEY);
    }

    // The same cover, at the same window level, as a chat that requires the password (ChatActivity.showChatLockPasscodeView).
    private void showPasscode() {
        Context context = getContext();
        if (passcodeView != null || context == null || fragmentView == null) return;
        passcodeView = new PasscodeView(context);
        passcodeView.verifyOnly = true;
        ViewGroup parent = LaunchActivity.instance != null && LaunchActivity.instance.drawerLayoutContainer != null
                ? LaunchActivity.instance.drawerLayoutContainer : contentView;
        parent.addView(passcodeView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        passcodeView.setDelegate(view -> {
            ChatLockController.markUnlocked(currentAccount, UNLOCK_KEY);
            removePasscode();
            reload();
        });
        passcodeView.onShow(true, false);
    }

    private void removePasscode() {
        if (passcodeView == null) return;
        if (passcodeView.getParent() instanceof ViewGroup) ((ViewGroup) passcodeView.getParent()).removeView(passcodeView);
        passcodeView = null;
    }

    private void reload() {
        rows.clear();
        // left empty while locked, so nothing shows behind the cover or while the page slides in
        if (!isLocked()) {
            ArrayList<Long> missing = new ArrayList<>();
            for (long dialogId : SpecialChats.dialogs(currentAccount)) {
                TLObject peer = peer(dialogId);
                if (peer == null && requested.add(dialogId)) missing.add(dialogId);
                String settings = SpecialChats.describe(currentAccount, dialogId);
                if (!settings.isEmpty()) rows.add(new Row(dialogId, peer, title(dialogId, peer), settings));
            }
            if (!missing.isEmpty()) {
                loading = true;
                loadPeers(missing);
            }
            rows.sort((a, b) -> a.title.compareToIgnoreCase(b.title));
        }
        if (listView != null) listView.adapter.update(false);
    }

    private TLObject peer(long dialogId) {
        if (DialogObject.isEncryptedDialog(dialogId)) {
            TLRPC.EncryptedChat chat = getMessagesController().getEncryptedChat(DialogObject.getEncryptedChatId(dialogId));
            return chat == null ? null : getMessagesController().getUser(chat.user_id);
        }
        return DialogObject.isUserDialog(dialogId) ? getMessagesController().getUser(dialogId) : getMessagesController().getChat(-dialogId);
    }

    /** The chat list's name for it, so a hidden name stays hidden here too. */
    private String title(long dialogId, TLObject peer) {
        String name;
        if (peer instanceof TLRPC.Chat) {
            name = ((TLRPC.Chat) peer).title;
        } else if (peer instanceof TLRPC.User) {
            name = UserObject.isUserSelf((TLRPC.User) peer) ? getString(R.string.SavedMessages) : UserObject.getUserName((TLRPC.User) peer);
        } else {
            name = getString(R.string.SpecialChatsUnavailable);
        }
        name = HideNameController.listName(currentAccount, dialogId, name);
        return name == null ? "" : name;
    }

    /** Only recent chats are in memory; the rest come from the local database, never from the network. */
    private void loadPeers(ArrayList<Long> dialogIds) {
        MessagesStorage storage = getMessagesStorage();
        storage.getStorageQueue().postRunnable(() -> {
            ArrayList<Long> userIds = new ArrayList<>();
            ArrayList<Long> chatIds = new ArrayList<>();
            ArrayList<Integer> secretIds = new ArrayList<>();
            for (long dialogId : dialogIds) {
                if (DialogObject.isEncryptedDialog(dialogId)) secretIds.add(DialogObject.getEncryptedChatId(dialogId));
                else if (DialogObject.isUserDialog(dialogId)) userIds.add(dialogId);
                else chatIds.add(-dialogId);
            }
            ArrayList<TLRPC.User> users = new ArrayList<>();
            ArrayList<TLRPC.Chat> chats = new ArrayList<>();
            ArrayList<TLRPC.EncryptedChat> secrets = new ArrayList<>();
            // apart, so one failed lookup doesn't lose the others
            try {
                if (!secretIds.isEmpty()) storage.getEncryptedChatsInternal(TextUtils.join(",", secretIds), secrets, userIds);
            } catch (Exception e) {
                FileLog.e(e);
            }
            try {
                if (!userIds.isEmpty()) storage.getUsersInternal(userIds, users);
            } catch (Exception e) {
                FileLog.e(e);
            }
            try {
                if (!chatIds.isEmpty()) storage.getChatsInternal(TextUtils.join(",", chatIds), chats);
            } catch (Exception e) {
                FileLog.e(e);
            }
            AndroidUtilities.runOnUIThread(() -> {
                getMessagesController().putUsers(users, true);
                getMessagesController().putChats(chats, true);
                getMessagesController().putEncryptedChats(secrets, true);
                loading = false;
                reload();
            });
        });
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        if (loading || isLocked()) return;
        for (Row row : rows) items.add(ChatRow.of(row));
        items.add(rows.isEmpty() ? UItem.asCenterShadow(getString(R.string.SpecialChatsEmpty)) : UItem.asShadow(getString(R.string.SpecialChatsInfo)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (!(item.object instanceof Row)) return;
        Row row = (Row) item.object;
        ItemOptions options = ItemOptions.makeOptions(this, view);
        options.setScrimViewBackground(listView.getClipBackground(view));
        if (row.peer != null) options.add(R.drawable.msg_discussion, getString(R.string.SpecialChatsOpen), whileUnlocked(() -> openChat(row)));
        options.add(R.drawable.outline_header_lock_24, getString(R.string.ChatPrivacy), whileUnlocked(() -> ChatPrivacySheet.show(this, row.dialogId)));
        options.add(R.drawable.msg_notifications, getString(R.string.NaxNotifProfile), whileUnlocked(() -> {
            if (getParentActivity() == null) return;
            showDialog(NotificationProfilePicker.create(getParentActivity(), currentAccount, row.dialogId, getResourceProvider(), this::reload));
        }));
        TLRPC.User user = row.peer instanceof TLRPC.User ? (TLRPC.User) row.peer : null;
        if (StatusTrackMenu.available(currentAccount, user)) {
            boolean history = StatusTrackMenu.hasHistory(currentAccount, user.id);
            options.add(R.drawable.msg_online, StatusTrackMenu.label(history), whileUnlocked(() -> StatusTrackMenu.open(this, user.id, history)));
        }
        // the time zone is set on the profile, which saves it to the contact's note; channels can't have one
        boolean channel = row.peer instanceof TLRPC.Chat && ChatObject.isChannelAndNotMegaGroup((TLRPC.Chat) row.peer);
        if (row.peer != null && !DialogObject.isEncryptedDialog(row.dialogId)) {
            options.add(R.drawable.msg_openprofile, getString(channel ? R.string.SpecialChatsProfileOnly : R.string.SpecialChatsProfile),
                    whileUnlocked(() -> presentFragment(ProfileActivity.of(row.dialogId))));
        }
        menu = options;
        options.show();
    }

    /** The menu fades out after a pause rather than vanishing, so a tap can still land once the page has locked. */
    private Runnable whileUnlocked(Runnable action) {
        return () -> {
            if (!isLocked()) action.run();
        };
    }

    private void openChat(Row row) {
        Bundle args = new Bundle();
        if (DialogObject.isEncryptedDialog(row.dialogId)) args.putInt("enc_id", DialogObject.getEncryptedChatId(row.dialogId));
        else if (DialogObject.isUserDialog(row.dialogId)) args.putLong("user_id", row.dialogId);
        else args.putLong("chat_id", -row.dialogId);
        if (!getMessagesController().checkCanOpenChat(args, this)) return;
        TLRPC.Chat chat = row.peer instanceof TLRPC.Chat ? (TLRPC.Chat) row.peer : null;
        // the same screens the chat list opens for these (DialogsActivity's row click)
        if (chat != null && chat.monoforum) {
            args.putInt("chatMode", ChatActivity.MODE_SUGGESTIONS);
            args.putBoolean("isSubscriberSuggestions", !ChatObject.canManageMonoForum(currentAccount, chat));
        } else if (chat != null && chat.forum) {
            if (!ChatObject.areTabsEnabled(chat)) {
                presentFragment(new TopicsFragment(args));
                return;
            }
            ChatActivity activity = new ChatActivity(args);
            ForumUtilities.applyTopic(activity, MessagesStorage.TopicKey.of(-chat.id, getMessagesController().getForumLastTopicId(chat.id)));
            presentFragment(activity);
            return;
        }
        presentFragment(new ChatActivity(args));
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }

    /** UserCell with the chat list's hidden photo, and without the badges that would give a hidden chat away. */
    private static final class ChatCell extends UserCell {
        private final int account;
        private long rowDialogId;

        ChatCell(Context context, int account, Theme.ResourcesProvider resourcesProvider) {
            super(context, 6, 0, false, false, resourcesProvider);
            this.account = account;
        }

        void set(Row row, boolean divider) {
            rowDialogId = row.dialogId;
            setData(row.peer, row.title, row.settings, 0, divider);
        }

        @Override
        public void update(int mask) {
            super.update(mask);
            if (HideNameController.inList(account, rowDialogId)) {
                nameTextView.setLeftDrawable(null);
                nameTextView.setRightDrawable(null);
                HideNameHeader.applyPhoto(avatarImageView, account, rowDialogId);
            } else if (getCurrentObject() instanceof TLRPC.User && UserObject.isUserSelf((TLRPC.User) getCurrentObject())) {
                avatarDrawable.setAvatarType(AvatarDrawable.AVATAR_TYPE_SAVED);
                avatarImageView.setImage(null, "50_50", avatarDrawable, getCurrentObject());
            }
        }
    }

    public static final class ChatRow extends UItem.UItemFactory<ChatCell> {
        static { setup(new ChatRow()); }

        static UItem of(Row row) {
            UItem item = UItem.ofFactory(ChatRow.class);
            item.dialogId = row.dialogId;
            item.object = row;
            return item;
        }

        @Override
        public ChatCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
            return new ChatCell(context, currentAccount, resourcesProvider);
        }

        @Override
        public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
            ((ChatCell) view).set((Row) item.object, divider);
        }
    }
}
