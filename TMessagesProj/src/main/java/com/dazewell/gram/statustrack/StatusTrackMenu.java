package com.dazewell.gram.statustrack;

import static org.telegram.messenger.LocaleController.getString;

import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.ActionBarMenuSubItem;
import org.telegram.ui.ActionBar.BaseFragment;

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
            // straight to the page: its switches (alerts, active tracking) are what a new tracker wants next
            fragment.presentFragment(new StatusTrackActivity(userId));
        });
    }

    /** chat headers whose current touch began on the last seen line, with when it did */
    private static final java.util.WeakHashMap<org.telegram.ui.Components.ChatAvatarContainer, Long> subtitleDown = new java.util.WeakHashMap<>();
    /** a tap is down and up within this; anything older is a drag or cancel that never became a tap */
    private static final long TAP_MS = 1500;

    /**
     * Main thread, once per chat header that opens the profile on tap. Watches touches without consuming
     * them, so the header's own press, bounce and long-press search are untouched.
     */
    public static void watchHeader(org.telegram.ui.Components.ChatAvatarContainer header) {
        header.setOnTouchListener((v, ev) -> {
            if (ev.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                android.view.View line = header.getSubtitleTextView();
                boolean hit = line != null && line.getVisibility() == android.view.View.VISIBLE
                        && ev.getX() >= line.getX() && ev.getX() <= line.getX() + line.getWidth()
                        && ev.getY() >= line.getY() && ev.getY() <= line.getY() + line.getHeight();
                if (hit) subtitleDown.put(header, android.os.SystemClock.uptimeMillis());
                else subtitleDown.remove(header);
            }
            return false;
        });
    }

    /**
     * Main thread, from the header's openProfile: a tap that began on a tracked person's last seen opens
     * their history instead of the profile. Anyone untracked, any group and any other path open the profile.
     */
    public static boolean openFromHeader(org.telegram.ui.Components.ChatAvatarContainer header, org.telegram.ui.ChatActivity fragment) {
        Long down = subtitleDown.remove(header);
        if (down == null || fragment == null || android.os.SystemClock.uptimeMillis() - down > TAP_MS) return false;
        TLRPC.User user = fragment.getCurrentUser();
        if (user == null || fragment.getCurrentChat() != null || fragment.getChatMode() != 0) return false;
        StatusTrackController c = StatusTrackController.peek(fragment.getCurrentAccount());
        if (c == null || !c.isTracking(user.id)) return false;
        fragment.presentFragment(new StatusTrackActivity(user.id));
        return true;
    }

    /**
     * Main thread, after the profile sets a person's status line: while they are tracked a tap on it opens
     * their history. Only this binds a listener on a person's line, so clearing it touches nothing else.
     */
    public static void bindStatusTap(BaseFragment fragment, android.view.View line, long userId) {
        if (fragment == null || line == null) return;
        // peek: the profile must not build the tracker (it reads prefs); the timer has it built by now
        StatusTrackController c = userId > 0 ? StatusTrackController.peek(fragment.getCurrentAccount()) : null;
        if (c != null && c.isTracking(userId)) {
            line.setOnClickListener(v -> fragment.presentFragment(new StatusTrackActivity(userId)));
        } else if (line.hasOnClickListeners()) {
            line.setOnClickListener(null);
            line.setClickable(false);
        }
    }
}
