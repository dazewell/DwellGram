package com.dazewell.gram.eventschedule;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.ItemOptions;

/**
 * The Message Triggers menu row, and the one for armed self-destruct messages after it, shared by both places the Chats nav button's long-press menu is
 * built (MainTabsActivity when the bottom nav is visible, DialogsActivity's own overflow menu when
 * it is hidden). Lives here rather than duplicated in each base file, same reasoning as
 * PrivacyProfileQuickSwitch: one two-line hook per call site instead of copying this block twice.
 */
public final class MessageTriggersMenu {

    private MessageTriggersMenu() {}

    /**
     * Appends each row, or nothing at all. hasAny() alone is not a valid gate before the account's
     * store has loaded at least once (it starts false), so ensureWarm() runs first -- usually a
     * no-op, since the new-message funnel already calls it for any account with traffic. Beyond
     * that, hasAny() reports store membership, not liveness: the store now persists arms before
     * their send completes, so an account can have entries while every one of them is still
     * binding or already dead. Gating on that would show the row and land on an empty page --
     * exactly the kind of confident-looking dead end this page exists to avoid. So the gate walks
     * the same forAccount() list the page itself renders and applies the page's own isLiveArm()
     * predicate, accepting the same one-time full-store read the trade-off budget already covers.
     */
    public static void addTo(ItemOptions o, BaseFragment fragment) {
        int account = fragment.getCurrentAccount();
        EventScheduleController.ensureWarm(account);
        // messages a reply cancelled are listed there too
        boolean hasLiveArm = !EventScheduleCancelled.all(account).isEmpty();
        for (EventScheduleEntry entry : EventScheduleStore.forAccount(account)) {
            if (MessageTriggersActivity.isLiveArm(entry)) {
                hasLiveArm = true;
                break;
            }
        }
        if (hasLiveArm) {
            o.add(R.drawable.msg_calendar2, LocaleController.getString(R.string.MessageTriggersTitle), () ->
                    fragment.presentFragment(new MessageTriggersActivity()));
        }
        // the same place in both menus, without a second hook upstream
        com.dazewell.gram.selfdestruct.SelfDestructListActivity.addTo(o, fragment);
    }
}
