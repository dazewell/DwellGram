package com.dazewell.gram.statustrack;

import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.ActionBarMenuSubItem;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;

/** The profile ⋮ item (#status-track): starts tracking, then opens the history. */
public final class StatusTrackMenu {

    /** clear of ProfileActivity's own ids (up to 107), so hide/showSubItem can't hit another item */
    private static final int MENU_ID = 0x5354;

    private StatusTrackMenu() {
    }

    public static void addTo(BaseFragment fragment, ActionBarMenuItem menu, long userId) {
        if (fragment == null || menu == null || userId <= 0) return;
        int account = fragment.getCurrentAccount();
        TLRPC.User user = MessagesController.getInstance(account).getUser(userId);
        if (user == null || user.bot || user.self || UserObject.isDeleted(user) || UserObject.isService(userId)
                || MessagesController.isSupportUser(user) || userId == UserConfig.getInstance(account).getClientUserId()) {
            return;
        }
        // the stage-queue timer builds the tracker within a second of startup; a menu built before that
        // doesn't wait for the load: it says Start, and the tap (which may load) opens history if there is one
        StatusTrackController built = StatusTrackController.peek(account);
        // the item does what its label says, even if the history was cleared since the menu was built
        final boolean[] showsHistory = {built != null && built.hasEntry(userId)};
        ActionBarMenuSubItem item = menu.addSubItem(MENU_ID, R.drawable.msg_online,
                getString(showsHistory[0] ? R.string.StatusTrackHistory : R.string.StatusTrackStart));
        // the default listener is what dismisses the popup, so this one closes it itself
        item.setOnClickListener(v -> {
            menu.closeSubMenu();
            StatusTrackController c = StatusTrackController.getInstance(account);
            // a Start label built before the tracker loaded still starts (kept history included); only an
            // already-tracked person opens history
            if (showsHistory[0] || c.isTracking(userId)) {
                fragment.presentFragment(new StatusTrackActivity(userId));
                return;
            }
            c.setTracking(userId, true);
            item.setText(getString(R.string.StatusTrackHistory));
            showsHistory[0] = true;
            BulletinFactory.of(fragment).createSimpleBulletin(R.raw.contact_check,
                    formatString(R.string.StatusTrackStarted, UserObject.getFirstName(user)),
                    getString(R.string.StatusTrackView),
                    () -> fragment.presentFragment(new StatusTrackActivity(userId))).show();
        });
    }
}
