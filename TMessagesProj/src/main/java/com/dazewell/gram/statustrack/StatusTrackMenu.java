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

/** The profile ⋮ item and its twin in other menus (#status-track): starts tracking, then opens the history. */
public final class StatusTrackMenu {

    /** clear of ProfileActivity's own ids (up to 107), so hide/showSubItem can't hit another item */
    private static final int MENU_ID = 0x5354;

    private StatusTrackMenu() {
    }

    public static void addTo(BaseFragment fragment, ActionBarMenuItem menu, long userId) {
        if (fragment == null || menu == null || userId <= 0) return;
        int account = fragment.getCurrentAccount();
        TLRPC.User user = MessagesController.getInstance(account).getUser(userId);
        if (!available(account, user)) return;
        // the stage-queue timer builds the tracker within a second of startup; a menu built before that
        // doesn't wait for the load: it says Start, and the tap (which may load) opens history if there is one
        // the item does what its label says, even if the history was cleared since the menu was built
        final boolean[] showsHistory = {hasHistory(account, userId)};
        ActionBarMenuSubItem item = menu.addSubItem(MENU_ID, R.drawable.msg_online, label(showsHistory[0]));
        // the default listener is what dismisses the popup, so this one closes it itself
        item.setOnClickListener(v -> {
            menu.closeSubMenu();
            if (open(fragment, userId, showsHistory[0])) {
                item.setText(label(true));
                showsHistory[0] = true;
            }
        });
    }

    /** Only other people have an online status worth tracking: no bots, service or deleted accounts, nor yourself. */
    public static boolean available(int account, TLRPC.User user) {
        return user != null && !user.bot && !user.self && !UserObject.isDeleted(user) && !UserObject.isService(user.id)
                && !MessagesController.isSupportUser(user) && user.id != UserConfig.getInstance(account).getClientUserId();
    }

    /** Never waits for the tracker to load: false until then. */
    public static boolean hasHistory(int account, long userId) {
        StatusTrackController built = StatusTrackController.peek(account);
        return built != null && built.hasEntry(userId);
    }

    public static String label(boolean showsHistory) {
        return getString(showsHistory ? R.string.StatusTrackHistory : R.string.StatusTrackStart);
    }

    /** Does what {@link #label} said for the same {@code showsHistory}. Returns whether it started tracking. */
    public static boolean open(BaseFragment fragment, long userId, boolean showsHistory) {
        StatusTrackController c = StatusTrackController.getInstance(fragment.getCurrentAccount());
        // a Start label built before the tracker loaded still starts (kept history included); only an
        // already-tracked person opens history
        boolean start = !showsHistory && !c.isTracking(userId);
        if (start) c.setTracking(userId, true);
        // straight to the page: its switches (alerts, active tracking) are what a new tracker wants next
        fragment.presentFragment(page(fragment, userId));
        return start;
    }

    /** chat headers whose last touch began on the last seen line: [down, up] uptime, up 0 until lifted */
    private static final java.util.WeakHashMap<org.telegram.ui.Components.ChatAvatarContainer, long[]> subtitleTap = new java.util.WeakHashMap<>();
    /** openProfile runs on the lift (or the click posted from it); anything later came from somewhere else */
    private static final long LIFT_MS = 500;

    /** the page, bound to the account the user is looking at in that fragment (a bubble may differ from the selected one) */
    private static StatusTrackActivity page(BaseFragment fragment, long userId) {
        StatusTrackActivity page = new StatusTrackActivity(userId);
        page.setCurrentAccount(fragment.getCurrentAccount());
        return page;
    }

    /**
     * Main thread, once per chat header that opens the profile on tap. Watches touches without consuming
     * them, so the header's own press, bounce and long-press search are untouched.
     */
    public static void watchHeader(org.telegram.ui.Components.ChatAvatarContainer header) {
        header.setOnTouchListener((v, ev) -> {
            int action = ev.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) {
                if (onLine(header.getSubtitleTextView(), ev.getX(), ev.getY())) subtitleTap.put(header, new long[]{android.os.SystemClock.uptimeMillis(), 0});
                else subtitleTap.remove(header);
            } else if (action == android.view.MotionEvent.ACTION_UP) {
                long[] tap = subtitleTap.get(header);
                long up = android.os.SystemClock.uptimeMillis();
                // held past the long-press timeout it opened search, not a click: forget it
                // and lifted on the text too: a drag away is no click
                if (tap != null && up - tap[0] < android.view.ViewConfiguration.getLongPressTimeout()
                        && onLine(header.getSubtitleTextView(), ev.getX(), ev.getY())) tap[1] = up;
                else subtitleTap.remove(header);
            } else if (action == android.view.MotionEvent.ACTION_CANCEL) {
                subtitleTap.remove(header);
            }
            return false;
        });
    }

    /** on the text itself: the view spans the header's width, and the empty part beside it still opens the profile */
    private static boolean onLine(android.view.View line, float x, float y) {
        if (line == null || line.getVisibility() != android.view.View.VISIBLE) return false;
        if (y < line.getY() || y > line.getY() + line.getHeight()) return false;
        float left = line.getX(), right = line.getX() + line.getWidth();
        if (line instanceof org.telegram.ui.ActionBar.SimpleTextView) {
            org.telegram.ui.ActionBar.SimpleTextView text = (org.telegram.ui.ActionBar.SimpleTextView) line;
            float l = text.getTextStartX(), r = l + text.getTextWidth();
            // an RTL layout's offset can put these outside the view: then the whole line counts, as before
            if (l >= left && r <= right) {
                left = l;
                right = r;
            }
        } else if (line instanceof org.telegram.ui.Components.AnimatedTextView) {
            org.telegram.ui.Components.AnimatedTextView text = (org.telegram.ui.Components.AnimatedTextView) line;
            float w = text.getDrawable().getCurrentWidth();
            boolean centred = (text.getDrawable().getGravity() & android.view.Gravity.HORIZONTAL_GRAVITY_MASK) == android.view.Gravity.CENTER_HORIZONTAL;
            float l = centred ? line.getX() + (line.getWidth() - w) / 2f : line.getX() + line.getPaddingLeft();
            left = l;
            right = l + w;
        }
        int slop = org.telegram.messenger.AndroidUtilities.dp(8);
        return x >= left - slop && x <= right + slop;
    }

    /**
     * Main thread, from the header's openProfile: a tap that began on a tracked person's last seen opens
     * their history instead of the profile. Anyone untracked, any group and any other path open the profile.
     */
    public static boolean openFromHeader(org.telegram.ui.Components.ChatAvatarContainer header, org.telegram.ui.ChatActivity fragment) {
        long[] tap = subtitleTap.remove(header);
        if (tap == null || tap[1] == 0 || fragment == null || android.os.SystemClock.uptimeMillis() - tap[1] > LIFT_MS) return false;
        TLRPC.User user = fragment.getCurrentUser();
        if (user == null || fragment.getCurrentChat() != null || fragment.getChatMode() != 0) return false;
        StatusTrackController c = StatusTrackController.peek(fragment.getCurrentAccount());
        if (c == null || !c.isTracking(user.id)) return false;
        fragment.presentFragment(page(fragment, user.id));
        return true;
    }
}
