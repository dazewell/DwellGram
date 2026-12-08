package tw.nekomimi.nekogram.helpers;

import org.telegram.ui.MainTabsActivity;

import xyz.nextalone.nagram.NaConfig;

public final class MainTabsHelper {
    public static final int MAIN_TABS_HEIGHT = 56;
    public static final int MAIN_TABS_MARGIN = 8;
    public static final int MAIN_TABS_MARGIN_COMPACT = 4;
    public static final int FILTER_TABS_HEIGHT = 36;
    public static final int TAB_WIDTH = 80;
    public static final int TAB_PADDING = 4;
    // MD3 navigation: a 64dp panel either way. With titles the 32dp indicator sits 8dp from the top with the label
    // 2dp under it; icon-only panels keep 16dp around it.
    public static final int MD3_NAVIGATION_HEIGHT = 64;
    public static final int MD3_NAVIGATION_HEIGHT_COMPACT = 64;
    public static final int MD3_NAVIGATION_INDICATOR_TOP = 8;
    public static final int MD3_NAVIGATION_INDICATOR_TOP_COMPACT = 16;
    // MD3 navigation floats this far above the nav inset. It is the outer margin every
    // consumer already reads, so lists, the Dialogs FAB and bulletins clear the panel through it.
    public static final int MD3_NAVIGATION_LIFT = 12;
    public static final int MD3_NAVIGATION_SIDE_GAP = 9;
    // The Liquid Glass pill's own cap.
    public static final int MD3_NAVIGATION_MAX_WIDTH = 328 + MAIN_TABS_MARGIN * 2;
    public static final int MD3_NAVIGATION_INDICATOR_WIDTH = 56;
    public static final int MD3_NAVIGATION_INDICATOR_WIDTH_COMPACT = 64;
    // Panel, long-press card and indicator are one family of rounded rectangles, each this inset inside the
    // one around it with its radius smaller by the same amount: 18, 14 and 10dp. With titles the edge
    // indicators sit two insets from the panel's top and side, so all three nest there exactly.
    // Rounded navigation instead makes the panel a stadium and the highlight, and the long-press card, a
    // stadium the size of the whole tab one inset inside it.
    public static final int MD3_NAVIGATION_RADIUS = 18;
    public static final int MD3_NAVIGATION_SCRIM_INSET = 4;
    public static final int MD3_NAVIGATION_SCRIM_RADIUS = MD3_NAVIGATION_RADIUS - MD3_NAVIGATION_SCRIM_INSET;
    public static final int MD3_NAVIGATION_INDICATOR_RADIUS = MD3_NAVIGATION_SCRIM_RADIUS - MD3_NAVIGATION_SCRIM_INSET;

    private MainTabsHelper() {
    }

    private static boolean isRoundedNavigation() {
        return com.dazewell.gram.helpers.InterfaceStyleController.roundedBottomNavigation();
    }

    /** The rounded navigation highlight: the panel's height less one inset top and bottom. */
    public static int getRoundedNavigationIndicatorHeight() {
        return getMainTabsHeight() - MD3_NAVIGATION_SCRIM_INSET * 2;
    }

    public static float getMd3NavigationRadius() {
        return isRoundedNavigation() ? getMainTabsHeight() / 2f : MD3_NAVIGATION_RADIUS;
    }

    /** Space between the panel's top and the tabs. Icon-only rounded tabs fill the highlight so all of it is tappable. */
    public static int getMd3NavigationTabTop() {
        if (!isMainTabsHideTitleStyle()) {
            return MD3_NAVIGATION_INDICATOR_TOP;
        }
        return isRoundedNavigation() ? MD3_NAVIGATION_SCRIM_INSET : MD3_NAVIGATION_INDICATOR_TOP_COMPACT;
    }

    // The first and last indicators sit as far from the panel's side as the indicator sits from its top.
    // Tabs share the width equally, so with few tabs the panel narrows until that edge gap still holds.
    private static float md3NavigationEdgeGap() {
        return isMainTabsHideTitleStyle() ? MD3_NAVIGATION_INDICATOR_TOP_COMPACT : MD3_NAVIGATION_INDICATOR_TOP;
    }

    public static int getMd3NavigationIndicatorWidth() {
        return isMainTabsHideTitleStyle() ? MD3_NAVIGATION_INDICATOR_WIDTH_COMPACT : MD3_NAVIGATION_INDICATOR_WIDTH;
    }

    public static float getMd3NavigationWidth() {
        return getMd3NavigationWidth(getFragmentsCount());
    }

    // The count is a parameter so the settings preview can size the bar its settings describe, not the live one.
    public static float getMd3NavigationWidth(int count) {
        // A narrow screen can hold less than the cap; the padding is derived from this width, so it must be the
        // width the panel really gets.
        final float screen = org.telegram.messenger.AndroidUtilities.displaySize.x / org.telegram.messenger.AndroidUtilities.density - 2 * MD3_NAVIGATION_SIDE_GAP;
        if (isRoundedNavigation()) {
            // Rounded highlights fill their tabs, which abut, so the panel is the Liquid Glass tabs plus one inset each side.
            return Math.min(Math.min(MD3_NAVIGATION_MAX_WIDTH, screen), TAB_WIDTH * count + 2 * MD3_NAVIGATION_SCRIM_INSET);
        }
        final float tab = 2 * md3NavigationEdgeGap() + getMd3NavigationIndicatorWidth();
        return Math.min(Math.min(MD3_NAVIGATION_MAX_WIDTH, screen), tab * count);
    }

    /** Side padding inside the panel: the edge indicators {@link #md3NavigationEdgeGap()} from its side, or one inset for rounded tabs. */
    public static float getMd3NavigationContentPadding() {
        return getMd3NavigationContentPadding(getFragmentsCount());
    }

    public static float getMd3NavigationContentPadding(int count) {
        if (isRoundedNavigation()) {
            return MD3_NAVIGATION_SCRIM_INSET;
        }
        if (count < 2) {
            return 0;
        }
        final float gap = md3NavigationEdgeGap();
        final int indicator = getMd3NavigationIndicatorWidth();
        final float tab = (getMd3NavigationWidth(count) - 2 * gap - indicator) / (count - 1);
        return Math.max(0, gap + indicator / 2f - tab / 2f);
    }

    public static boolean isMainTabsHideTitleStyle() {
        return NaConfig.INSTANCE.getMainTabsHideTitles().Bool();
    }

    public static int getMainTabsHeight() {
        if (com.dazewell.gram.helpers.InterfaceStyleController.isMaterialDesign3()) {
            return isMainTabsHideTitleStyle() ? MD3_NAVIGATION_HEIGHT_COMPACT : MD3_NAVIGATION_HEIGHT;
        }
        return isMainTabsHideTitleStyle() ? FILTER_TABS_HEIGHT : MAIN_TABS_HEIGHT;
    }

    public static int getMainTabsMargin() {
        if (com.dazewell.gram.helpers.InterfaceStyleController.isMaterialDesign3()) {
            return MD3_NAVIGATION_LIFT;
        }
        return isMainTabsHideTitleStyle() ? MAIN_TABS_MARGIN_COMPACT : MAIN_TABS_MARGIN;
    }

    public static int getMainTabsHeightWithMargins() {
        return getMainTabsHeight() + getMainTabsMargin() * 2;
    }

    public static boolean isContactsTabHidden() {
        return NaConfig.INSTANCE.getMainTabsHideContacts().Bool();
    }

    // News takes Contacts' slot when Show News Tab is on and the server offers it to the account. Read once per tab
    // bar, so a Premium or app-config change mid-session cannot move positions under pages already built.
    private static boolean newsTabShown;

    public static void refreshNewsTab(int account) {
        newsTabShown = org.telegram.messenger.MessagesController.getInstance(account).newsFeedAllowed();
    }

    public static boolean isNewsTabShown() {
        return newsTabShown;
    }

    public static boolean isContactsTabShown() {
        return !isContactsTabHidden() && !newsTabShown;
    }

    // Slot 1 holds Contacts or News; only Hide Contacts without News leaves it out.
    private static boolean isSecondSlotHidden() {
        return isContactsTabHidden() && !newsTabShown;
    }

    public static int getChatsPosition() {
        return 0;
    }

    public static int getContactsPosition() {
        return 1;
    }

    public static int getCallsOrSettingsPosition() {
        return isSecondSlotHidden() ? 1 : 2;
    }

    public static int getProfilePosition() {
        return isSecondSlotHidden() ? 2 : 3;
    }

    public static int getFragmentsCount() {
        return isSecondSlotHidden() ? 3 : MainTabsActivity.TABS_COUNT;
    }

    public static int getTabsViewWidth() {
        return getTabsViewWidth(getFragmentsCount());
    }

    public static int getTabsViewWidth(int count) {
        if (com.dazewell.gram.helpers.InterfaceStyleController.isMaterialDesign3()) {
            return -1;
        }
        return TAB_WIDTH * count + (getMainTabsMargin() + TAB_PADDING) * 2;
    }
}
