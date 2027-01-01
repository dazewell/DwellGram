package com.dazewell.gram.headercollapse;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.lerp;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.text.Layout;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import com.dazewell.gram.chatmenu.ChatMenuController;
import com.dazewell.gram.chatmenu.ChatMenuLayout;
import com.dazewell.gram.helpers.InterfaceStyleController;

import org.telegram.messenger.Emoji;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenu;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.SimpleTextView;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.ChatAvatarContainer;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.PlayPauseDrawable;
import org.telegram.ui.recyclerview.ChatListItemAnimator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

import xyz.nextalone.nagram.NaConfig;

/**
 * The chat header while the input is fullscreen: a thinner bar with the name, its time zone pill (the unread count in
 * the scheduled view) and a shorter status on one line. The avatar fades out, the header's buttons slide into ⋮ and
 * become rows at the top of its menu, and the strips under the header go away: the pinned message becomes a menu row
 * too, and the player leaves its pause button beside ⋮.
 *
 * Only the drawing changes, and the pill's translation. The action bar and its children keep their layout, so nothing that measures against the
 * header moves; the one exception is the name, resized after each layout and on each frame, so that the shade at a long
 * name's end travels with it. The status keeps its full text, and the line shows a window on the part that matters. {@code progress} is 0 for the ordinary header and 1 for the collapsed one, and
 * everything here is a function of it, so the move can turn around at any point.
 *
 * The scheduled view has no buttons and no ⋮, so {@link #overflow} is null there and nothing moves into it.
 *
 * Null where the switch is off or the chat mode has no such header, so every hook costs a null check there.
 */
public final class HeaderCollapse {

    /** What only the chat screen knows. */
    public interface Host {
        void onHeaderCollapseProgress();

        boolean hasPinnedStrip();

        void shrinkInput();

        void openPinned();
    }

    /** {@link #beginChild}'s answer for a child that has faded out. */
    public static final int SKIP = -2;
    private static final int NOT_ACTIVE = -1;

    private static final int COLLAPSED_HEIGHT_DP = 40;
    private static final float COLLAPSED_TITLE_SCALE = 16 / 17.5f;
    private static final int MIN_STATUS_DP = 96;
    private static final int DOT_GAP_DP = 14;
    private static final int PILL_GAP_DP = 6;
    /** SimpleTextView's own. */
    private static final int SHADE_DP = 16;
    /** Header buttons sit 48dp wide with -5dp margins on both sides, see ActionBarMenu.onMeasure. */
    private static final int BUTTON_PITCH_DP = 38;
    /** Ids of this class's own menu rows, clear of ChatActivity's. A menu held open under the finger skips ids from 3000 up. */
    private static final int ROW_PINNED = 2200;
    private static final int ROW_BUTTONS = ROW_PINNED + 1;

    private final ActionBar actionBar;
    private final ChatAvatarContainer container;
    /** Null in the scheduled view. */
    private final ActionBarMenuItem overflow;
    private final Host host;
    private final int searchId;
    /** Ids of the header buttons that have a place in the menu; any other button stays in the header. */
    private final ArrayList<Integer> buttonIds = new ArrayList<>();
    private final ArrayList<Integer> rowButtonIds = new ArrayList<>();
    /** What the faded children had, to give back. */
    private final HashMap<View, Integer> accessibilityModes = new HashMap<>();
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final LinearGradient shade = new LinearGradient(0, 0, 1, 0, 0xffffffff, 0x00ffffff, Shader.TileMode.CLAMP);
    private final Matrix shadeMatrix = new Matrix();
    private final Paint shadePaint = new Paint();

    private boolean inputExpanded;
    /** The input is expanded and the header went along; it stays as it is when it can't, as during a search. */
    private boolean expanded;
    private boolean active;
    private boolean settled;
    private boolean centered;
    private float progress;
    private ValueAnimator animator;

    private PauseButton pauseButton;
    private boolean pauseShown;
    private float pauseProgress;
    private ValueAnimator pauseAnimator;

    /**
     * The texts at full length, their shares of the collapsed line, and where that starts in the container. The name's
     * widths end where its last icon visibly does; {@code nameSlack} is the empty rest of that icon's box.
     */
    private int fullName, nameWidth, nameSlack, statusWidth, lineLeft;
    /** The name's width in the ordinary header. */
    private int ordinaryName;
    /** The short status within the whole one, from where that visibly starts. */
    private int shortLeft, shortWidth;
    /** What the status shows in this frame, in the container, and how much of each end is shaded. */
    private float windowLeft, windowRight, shadeLeft, shadeRight;
    /** The pill with the gap before it, 0 without one. */
    private int pillSpace;

    public static HeaderCollapse install(ActionBar actionBar, ChatAvatarContainer container, ActionBarMenuItem overflow, ChatMenuController chatMenu, int searchId, Host host) {
        if (!NaConfig.INSTANCE.getCollapseChatHeader().Bool() || container == null || !(container.getSubtitleTextView() instanceof SimpleTextView)) {
            return null;
        }
        final HeaderCollapse collapse = new HeaderCollapse(actionBar, container, overflow, chatMenu, searchId, host);
        actionBar.naxHeaderCollapse = collapse;
        container.naxHeaderCollapse = collapse;
        return collapse;
    }

    /** Called before the chat adds its own rows, which is what puts these at the top of the menu. */
    private HeaderCollapse(ActionBar actionBar, ChatAvatarContainer container, ActionBarMenuItem overflow, ChatMenuController chatMenu, int searchId, Host host) {
        this.actionBar = actionBar;
        this.container = container;
        this.overflow = overflow;
        this.host = host;
        this.searchId = searchId;
        shadePaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        // the pill is moved for real rather than only drawn elsewhere, so that it takes its taps where it is seen
        container.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            sizeName();
            if (active) placePill();
        });
        if (overflow == null) return;
        addRow(ROW_PINNED, R.drawable.msg_pin, R.string.PinnedMessage);
        for (String key : chatMenu.headerKeys()) {
            final int id = chatMenu.headerId(key);
            buttonIds.add(id);
            // the Alerts row is always registered, with the current profile in it, and stands in by itself
            if (!ChatMenuLayout.ALERTS.equals(key)) {
                addButtonRow(id, ChatMenuLayout.menuIcon(key), ChatMenuLayout.titleRes(key));
            }
        }
        buttonIds.add(searchId);
        addButtonRow(searchId, R.drawable.msg_search, R.string.Search);
    }

    private void addButtonRow(int buttonId, int icon, int title) {
        addRow(ROW_BUTTONS + rowButtonIds.size(), icon, title);
        rowButtonIds.add(buttonId);
    }

    private void addRow(int rowId, int icon, int title) {
        overflow.lazilyAddSubItem(rowId, icon, LocaleController.getString(title)).setVisibility(View.GONE);
    }

    /** True when the row was one of this class's. */
    public boolean onRowClick(int id) {
        if (id == ROW_PINNED) {
            host.shrinkInput();
            host.openPinned();
            return true;
        }
        final int index = id - ROW_BUTTONS;
        if (index < 0 || index >= rowButtonIds.size()) return false;
        final View button = findButton(rowButtonIds.get(index));
        // the search field needs the whole header, and the input would only shrink once it lost the focus
        if (rowButtonIds.get(index) == searchId) host.shrinkInput();
        if (button != null) button.callOnClick();
        return true;
    }

    private View findButton(int id) {
        final ActionBarMenu menu = actionBar.menu;
        for (int i = 0; menu != null && i < menu.getChildCount(); i++) {
            final View child = menu.getChildAt(i);
            if (child instanceof ActionBarMenuItem && child.getVisibility() == View.VISIBLE && child.getTag() instanceof Integer && (Integer) child.getTag() == id) {
                return child;
            }
        }
        return null;
    }

    private boolean movesToMenu(View button) {
        return button.getTag() instanceof Integer && buttonIds.contains((Integer) button.getTag());
    }

    /** Collapsed, or on the way there. */
    public boolean collapsed() {
        return expanded;
    }

    /** Collapsed or moving either way, so the header isn't in its ordinary state. */
    public boolean active() {
        return active;
    }

    public void setExpanded(boolean inputExpanded) {
        this.inputExpanded = inputExpanded;
        final boolean value = inputExpanded && allowed();
        if (expanded == value) return;
        expanded = value;
        if (value && !active) begin();
        setSettled(false);
        if (animator != null) animator.cancel();
        animator = ValueAnimator.ofFloat(progress, value ? 1f : 0f);
        animator.setDuration(ChatListItemAnimator.DEFAULT_DURATION); // in step with the field
        animator.setInterpolator(ChatListItemAnimator.DEFAULT_INTERPOLATOR);
        animator.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            apply();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (cancelled) return;
                progress = expanded ? 1f : 0f;
                if (expanded) {
                    setSettled(true);
                    apply();
                } else {
                    finish();
                }
            }
        });
        animator.start();
    }

    private boolean allowed() {
        return actionBar.getVisibility() == View.VISIBLE && actionBar.getWidth() > 0
                && !actionBar.isSearchFieldVisible() && !actionBar.isActionModeShowed()
                // the topics sidebar keeps the chat's menu in the sidebar and leaves ⋮ here with no width
                && (overflow == null || overflow.getLayoutParams().width != 0);
    }

    private void begin() {
        active = true;
        centered = container.isCenteredTitle();
        if (centered && overflow != null) {
            // the avatar is the menu button here, and it is leaving; a centered menu makes its buttons disabled
            overflow.setForceHidden(false);
            overflow.setEnabled(true);
            overflow.setVisibility(View.VISIBLE);
        }
        if (pauseButton == null) pauseButton = new PauseButton(actionBar.getContext());
        pauseShown = playing() != null;
        pauseProgress = pauseShown ? 1f : 0f;
        // attached last, so it sits over the buttons that slid away; it listens to the player while attached
        actionBar.addView(pauseButton, LayoutHelper.createFrame(BUTTON_PITCH_DP, BUTTON_PITCH_DP));
        hideFadedFromAccessibility();
        container.requestLayout(); // shares out the line, once ⋮ has a size too
    }

    /** The avatar and its badges are only left undrawn, so a screen reader would still find them. */
    private void hideFadedFromAccessibility() {
        for (int i = 0; i < container.getChildCount(); i++) {
            final View child = container.getChildAt(i);
            if (child == title() || child == status() || child == container.naxTitlePill()) continue;
            accessibilityModes.put(child, child.getImportantForAccessibility());
            child.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
    }

    private void finish() {
        active = false;
        for (Map.Entry<View, Integer> mode : accessibilityModes.entrySet()) {
            mode.getKey().setImportantForAccessibility(mode.getValue());
        }
        accessibilityModes.clear();
        apply();
        if (pauseAnimator != null) pauseAnimator.cancel();
        actionBar.removeView(pauseButton);
        if (centered && overflow != null) {
            overflow.setForceHidden(true);
            overflow.setEnabled(false);
        }
        actionBar.checkMenuItemsWidth();
        if (!centered) title().setEllipsizeByGradient(SHADE_DP);
        container.requestLayout();
    }

    /** How much the bar gives up at its thinnest. */
    private int shrink() {
        return Math.max(0, ActionBar.getCurrentActionBarHeight() - dp(COLLAPSED_HEIGHT_DP));
    }

    /** What the bar has given up so far, for what hangs under it. */
    public float shrunk() {
        return active ? shrink() * progress : 0;
    }

    /** Extra height for the fullscreen field. Asked before the field grows too, so it goes by what will happen. */
    public int heightGain() {
        return expanded || !inputExpanded && allowed() ? shrink() : 0;
    }

    /** The strips under the header fade out as one. */
    public float stripsAlpha() {
        return active ? 1f - HeaderCollapseMath.part(progress, 0f, .6f) : 1f;
    }

    // The action bar

    /** The bar's own content is moved up with the bar's new middle. */
    public int contentShift() {
        return Math.round(shrunk() / 2f);
    }

    /** What each glass pill gives up at the top and at the bottom: from 46dp tall to 34dp in the 40dp bar. */
    public int pillInset() {
        return active ? Math.round(dp(6) * progress) : 0;
    }

    public float progress() {
        return progress;
    }

    /** The menu pill's width; only while {@link #active}. */
    public int menuWidth() {
        if (overflow == null) return Math.round(dp(46) * pauseProgress * progress);
        final MenuBounds bounds = menuBounds();
        final int open = centered ? 0 : Math.max(0, bounds.right - bounds.left - dp(2));
        final int collapsed = Math.max(0, bounds.right - bounds.left - bounds.leaving - dp(2)) + Math.round(dp(BUTTON_PITCH_DP) * pauseProgress);
        return lerp(open, collapsed, progress);
    }

    /** How much of a pill's place is taken right of the title's. Without ⋮ the avatar's, if it has one, goes to the pause button or away. */
    public float rightPill(float ordinary) {
        return overflow != null ? ordinary : lerp(ordinary, pauseProgress, progress);
    }

    public int menuPillAlpha(float ordinary) {
        return overflow != null ? 255 : Math.round(255 * rightPill(ordinary));
    }

    /** The collapsed line is one button, except for a pill that is one itself. */
    public boolean interceptsTouch(MotionEvent event) {
        if (!expanded) return false;
        final View pill = container.naxTitlePill();
        return !(pillShown() && pill.isClickable() && event.getX() >= pill.getX() && event.getX() < pill.getX() + pill.getWidth()
                && event.getY() >= pill.getY() && event.getY() < pill.getY() + pill.getHeight());
    }

    /** Whether a touch falls under the thinner bar, where the field now is. */
    public boolean isBelowBar(MotionEvent event) {
        return active && event.getActionMasked() == MotionEvent.ACTION_DOWN && event.getY() > actionBar.getHeight() - shrunk();
    }

    /** The bar was laid out: its measure pass puts every button back in its place. */
    public void onBarLayout() {
        if (active && actionBar.menu != null) applyButtons(actionBar.menu);
    }

    private static final class MenuBounds {
        /** In the menu's coordinates, before any of the moves made here. */
        int left = Integer.MAX_VALUE, right;
        /** Width of the buttons that slide into ⋮. */
        int leaving;
        /** The rightmost button that stays: ⋮, or the ⋮ with a clip that replaces it while there is text. */
        View anchor;
    }

    private MenuBounds menuBounds() {
        final MenuBounds bounds = new MenuBounds();
        final ActionBarMenu menu = actionBar.menu;
        for (int i = 0; menu != null && i < menu.getChildCount(); i++) {
            final View child = menu.getChildAt(i);
            if (!(child instanceof ActionBarMenuItem) || child.getVisibility() != View.VISIBLE) continue;
            bounds.left = Math.min(bounds.left, child.getLeft());
            bounds.right = Math.max(bounds.right, child.getRight());
            if (movesToMenu(child)) {
                bounds.leaving += pitch(child);
            } else {
                bounds.anchor = child;
            }
        }
        // no buttons: where the one at the edge would end, its margin included
        if (bounds.left > bounds.right) bounds.left = bounds.right = -dp(5);
        return bounds;
    }

    private static int pitch(View button) {
        int width = button.getMeasuredWidth();
        if (button.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            final ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) button.getLayoutParams();
            width += lp.leftMargin + lp.rightMargin;
        }
        return width;
    }

    private void apply() {
        final int shift = contentShift();
        container.setTranslationY(-shift);
        if (actionBar.backButtonImageView != null) actionBar.backButtonImageView.setTranslationY(-shift);
        final ActionBarMenu menu = actionBar.menu;
        if (menu != null) {
            menu.setTranslationY(-shift);
            applyButtons(menu);
        }
        sizeName();
        placePill();
        actionBar.naxSetPillRadius(dp(23) - pillInset());
        actionBar.invalidate();
        container.invalidate();
        host.onHeaderCollapseProgress();
    }

    private void applyButtons(ActionBarMenu menu) {
        final MenuBounds bounds = menuBounds();
        int leavingOnTheRight = 0;
        int order = 0;
        for (int i = menu.getChildCount() - 1; i >= 0; i--) {
            final View child = menu.getChildAt(i);
            if (!(child instanceof ActionBarMenuItem)) continue;
            if (!movesToMenu(child)) {
                child.setTranslationX(active ? leavingOnTheRight * progress : 0);
                continue;
            }
            // Slid under ⋮ rather than hidden: ⋮ takes its touches there, and whoever owns the button's visibility keeps it.
            float moved = 0;
            if (active && bounds.anchor != null && child.getVisibility() == View.VISIBLE) {
                moved = HeaderCollapseMath.part(progress, .1f * order, .7f + .1f * order);
                order = Math.min(order + 1, 3);
                leavingOnTheRight += pitch(child);
                child.setTranslationX((bounds.anchor.getLeft() - child.getLeft()) * moved);
            } else {
                child.setTranslationX(0);
            }
            child.setAlpha(1f - moved);
            child.setScaleX(1f - .4f * moved);
            child.setScaleY(1f - .4f * moved);
        }
        if (centered && overflow != null) {
            overflow.setAlpha(active ? HeaderCollapseMath.part(progress, .4f, .9f) : 0f);
        } else if (bounds.anchor != null && bounds.leaving > 0) {
            // a small nod as the buttons arrive
            final float arrive = active ? HeaderCollapseMath.part(progress, .35f, 1f) : 0;
            final float scale = 1f + .12f * (float) Math.sin(Math.PI * arrive);
            bounds.anchor.setScaleX(scale);
            bounds.anchor.setScaleY(scale);
        }
        if (pauseButton != null) {
            final float shown = HeaderCollapseMath.part(progress, .4f, 1f) * pauseProgress;
            final float firstLeft = menu.getX() + bounds.left + bounds.leaving;
            pauseButton.setTranslationX(firstLeft + dp(5) - dp(BUTTON_PITCH_DP));
            pauseButton.setTranslationY(barMiddle(actionBar) - contentShift() - dp(BUTTON_PITCH_DP) / 2f);
            pauseButton.setAlpha(shown);
            pauseButton.setScaleX(.6f + .4f * shown);
            pauseButton.setScaleY(.6f + .4f * shown);
            pauseButton.setVisibility(shown > 0 ? View.VISIBLE : View.INVISIBLE);
            pauseButton.updateColor();
        }
    }

    /** The middle of the bar under the status bar, before it moves. The title container is as tall as the bar, so it holds there too. */
    private static float barMiddle(View bar) {
        return bar.getHeight() - ActionBar.getCurrentActionBarHeight() / 2f;
    }

    // The menu

    /** ⋮ is about to open: the rows that stand in for what the collapsed header doesn't show. */
    public void onShowMenu() {
        overflow.setSubItemShown(ROW_PINNED, expanded && host.hasPinnedStrip());
        for (int i = 0; i < rowButtonIds.size(); i++) {
            overflow.setSubItemShown(ROW_BUTTONS + i, expanded && findButton(rowButtonIds.get(i)) != null);
        }
    }

    // The name and the status

    private SimpleTextView title() {
        return container.getTitleTextView();
    }

    private SimpleTextView status() {
        return (SimpleTextView) container.getSubtitleTextView();
    }

    private boolean hasStatus() {
        return status().getVisibility() == View.VISIBLE && status().getText() != null && status().getText().length() > 0;
    }

    private boolean pillShown() {
        final View pill = container.naxTitlePill();
        return pill != null && pill.getVisibility() == View.VISIBLE;
    }

    /** Whoever is online is what changes; how many there are in all can wait for the ordinary header. */
    public static CharSequence shortChatStatus(CharSequence status, int online) {
        // ChatAvatarContainer.getChatSubtitle joins the two with this comma, in every language
        final int comma = online > 1 && status != null ? status.toString().lastIndexOf(", ") : -1;
        return comma < 0 ? status : status.subSequence(comma + 2, status.length());
    }

    /** The whole text's width, however much of it the view shows now. */
    private static int naturalWidth(SimpleTextView view) {
        return view.getText() == null ? 0 : (int) Math.ceil(Layout.getDesiredWidth(drawnText(view), view.getTextPaint())) + 1;
    }

    private static CharSequence drawnText(SimpleTextView view) {
        return Emoji.replaceEmoji(view.getText(), view.getTextPaint().getFontMetricsInt(), false);
    }

    private void measureLine() {
        // Runs in the container's measure pass, after the menu's own and before either is laid out, so only measured sizes are current.
        final ActionBarMenu menu = actionBar.menu;
        float menuLeft = actionBar.getMeasuredWidth();
        if (menu != null) {
            menuLeft += menu.getTranslationX() - dp(5);
            for (int i = 0; i < menu.getChildCount(); i++) {
                final View child = menu.getChildAt(i);
                if (child instanceof ActionBarMenuItem && child.getVisibility() == View.VISIBLE && !movesToMenu(child)) menuLeft -= pitch(child);
            }
        }
        if (pauseShown) {
            menuLeft -= dp(BUTTON_PITCH_DP);
        } else if (overflow == null && InterfaceStyleController.isMaterialDesign3()) {
            menuLeft -= dp(11); // nothing but the screen's edge to keep clear of
        }
        // the glass pills keep a gap between them and the text keeps clear of its pill's round end
        final int right = (int) menuLeft - container.getLeft() - (InterfaceStyleController.isMaterialDesign3() ? 0 : dp(16));
        // The line starts where the avatar was on a flat bar, and near the pill's round end on a glass one. A centered
        // line there keeps its old start, which is what centers it in the pill.
        lineLeft = InterfaceStyleController.isMaterialDesign3() ? dp(ChatMenuController.FLAT_CONTENT_LEFT_DP) - container.getLeft() : container.getLeftPadding() + dp(centered ? 13 : 8);
        pillSpace = pillShown() ? dp(PILL_GAP_DP) + container.naxTitlePill().getMeasuredWidth() : 0;
        final int available = right - lineLeft - pillSpace;
        nameSlack = container.naxTitleSlack();
        final int icons = title().getSideDrawablesSize() - nameSlack;
        fullName = naturalWidth(title()) + icons;
        measureStatus();
        final int[] widths = HeaderCollapseMath.share(available, Math.round(fullName * COLLAPSED_TITLE_SCALE), shortWidth, dp(DOT_GAP_DP), dp(MIN_STATUS_DP));
        nameWidth = widths[0];
        statusWidth = widths[1];
        if (centered && nameWidth < Math.round(fullName * COLLAPSED_TITLE_SCALE)) {
            // an ellipsis cuts at a whole letter; the rest of that letter's room goes to the status, not in front of it
            final float room = Math.max(0, nameWidth / COLLAPSED_TITLE_SCALE - icons);
            final CharSequence cut = TextUtils.ellipsize(drawnText(title()), title().getTextPaint(), room, TextUtils.TruncateAt.END);
            final int cutWidth = Math.min(nameWidth, (int) Math.ceil((Layout.getDesiredWidth(cut, title().getTextPaint()) + icons) * COLLAPSED_TITLE_SCALE));
            statusWidth = Math.min(shortWidth, statusWidth + nameWidth - cutWidth);
            nameWidth = cutWidth;
        }
        if (centered) {
            // the pill's space is already out of what is available
            final int group = nameWidth + (statusWidth > 0 ? dp(DOT_GAP_DP) + statusWidth : 0);
            lineLeft += Math.max(0, (available - group) / 2);
        }
    }

    /** Finds the short status in what the status line draws, which may have lost its middle. All of it where it isn't there. */
    private void measureStatus() {
        shortLeft = shortWidth = 0;
        final Layout layout = status().getLayout();
        if (!hasStatus() || layout == null || layout.getLineCount() == 0) return;
        shortWidth = shownStatus();
        final CharSequence part = container.naxShortStatus;
        final int from = TextUtils.isEmpty(part) ? -1 : layout.getText().toString().indexOf(part.toString());
        if (from < 0 || status().getSideDrawablesSize() > 0) return;
        final float a = layout.getPrimaryHorizontal(from) - layout.getLineLeft(0);
        final float b = layout.getPrimaryHorizontal(from + part.length()) - layout.getLineLeft(0);
        final int left = (int) Math.min(a, b), right = (int) Math.ceil(Math.max(a, b));
        if (left < 0 || right > shortWidth) return; // faded out at the ordinary header's end
        shortLeft = left;
        shortWidth = right - left;
    }

    /** The ordinary status line's visible width. */
    private int shownStatus() {
        return Math.max(0, Math.min(status().getTextWidth() + status().getSideDrawablesSize(), status().getMeasuredWidth() - status().getPaddingRight()));
    }

    /**
     * A centered name scrolls when it is too long; a collapsed one ends in an ellipsis. SimpleTextView refuses to change
     * the fade while scrolling is set to the same value, hence the order here.
     */
    private void setSettled(boolean value) {
        if (settled == value) return;
        settled = value;
        if (!centered) return;
        title().setScrollNonFitText(value);
        title().setEllipsizeByGradient(!value);
        title().setScrollNonFitText(!value);
        container.requestLayout();
    }

    /** After the container measured its lines the ordinary way. */
    public void onContainerMeasured() {
        if (!active) return;
        ordinaryName = title().getMeasuredWidth();
        measureLine();
        if (settled && centered) measureTo(title(), Math.round(nameWidth / COLLAPSED_TITLE_SCALE) + 1 + nameSlack);
    }

    /**
     * Gives the name its width for this frame. The container lays everything out by the ordinary width first, which the
     * pill starts from. The shade grows or goes with the move where only one of the two headers cuts the name.
     */
    private void sizeName() {
        if (!active || centered || ordinaryName == 0) return;
        final int whole = fullName + nameSlack;
        final int width = lerp(Math.min(ordinaryName, whole), Math.round(nameWidth / COLLAPSED_TITLE_SCALE) + 1 + nameSlack, progress);
        final int shade = lerp(whole > ordinaryName ? SHADE_DP : 0, nameWidth < Math.round(fullName * COLLAPSED_TITLE_SCALE) ? SHADE_DP : 0, progress);
        final SimpleTextView view = title();
        view.setEllipsizeByGradient(Math.max(1, shade));
        if (view.getWidth() != width || view.getMeasuredWidth() != width) {
            measureTo(view, width);
            view.layout(view.getLeft(), view.getTop(), view.getLeft() + width, view.getBottom());
        }
        view.invalidate();
    }

    private static void measureTo(View view, int width) {
        view.measure(View.MeasureSpec.makeMeasureSpec(Math.max(0, width), View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(view.getMeasuredHeight(), View.MeasureSpec.EXACTLY));
    }

    /** SimpleTextView re-cuts a new text to its old width without asking for a layout, and the line has to be shared again. */
    public void onTextChanged() {
        if (active) container.requestLayout();
    }

    /**
     * Before the container draws a child: moves the name and the status, fades everything else. Returns the canvas save
     * to restore after the child is drawn, -1 for none, or {@link #SKIP} when there is nothing left to draw.
     */
    public int beginChild(Canvas canvas, View child) {
        if (!active || child == container.naxTitlePill()) return NOT_ACTIVE; // placePill() moves that one
        if (child != title() && child != status()) {
            final float left = 1f - HeaderCollapseMath.part(progress, 0f, .42f);
            if (left <= 0) return SKIP;
            final int pad = dp(12);
            final int save = canvas.saveLayerAlpha(child.getX() - pad, child.getY() - pad, child.getX() + child.getWidth() + pad, child.getY() + child.getHeight() + pad, (int) (255 * left));
            final float scale = .5f + .5f * left;
            canvas.scale(scale, scale, child.getX() + child.getWidth() / 2f, child.getY() + child.getHeight() / 2f);
            return save;
        }
        return child == title() ? beginName(canvas) : beginStatus(canvas);
    }

    private int beginName(Canvas canvas) {
        final SimpleTextView view = title();
        // a centered name's own start counts in how its icons sit
        final float fromX = centered ? Math.max(view.getX(), view.getTextStartX()) : view.getX();
        final float fromY = view.getY() + view.getPaddingTop() + view.getTextHeight() / 2f;
        final float scale = lerp(1f, COLLAPSED_TITLE_SCALE, progress);
        final int save = canvas.save();
        canvas.translate((lineLeft - fromX) * progress, (barMiddle(container) - fromY) * progress);
        canvas.scale(scale, scale, fromX, fromY);
        if (centered && !settled) {
            final int width = Math.round(nameWidth / COLLAPSED_TITLE_SCALE);
            final int shown = Math.min(fullName, view.getMeasuredWidth() - view.getPaddingRight() - nameSlack);
            if (width < shown) {
                canvas.clipRect(fromX - dp(4), -container.getHeight(), fromX + lerp((float) shown, width, progress), container.getHeight() * 2);
            }
        }
        return save;
    }

    /** The window closes around the short status on the way in and opens up again on the way out. */
    private int beginStatus(Canvas canvas) {
        if (statusWidth <= 0) return SKIP;
        final SimpleTextView view = status();
        final int shown = shownStatus();
        final float fromX = view.getX() + (centered ? Math.max(0, (view.getMeasuredWidth() - shown) / 2f) : 0);
        final float fromY = view.getY() + view.getPaddingTop() + view.getTextHeight() / 2f;
        final float toX = lineLeft + nameWidth + pillSpace + dp(DOT_GAP_DP);
        final float toY = barMiddle(container) + dp(1); // the smaller text shares the name's baseline
        // it goes right first and up after, so it doesn't cross the name
        final float moveX = HeaderCollapseMath.part(progress, 0f, .62f);
        final float moveY = HeaderCollapseMath.part(progress, .38f, 1f);
        drawDot(canvas, toX - dp(DOT_GAP_DP) / 2f, toY);

        // in step with the way right, or its end would run over the menu button
        windowLeft = fromX + shortLeft * moveX;
        windowRight = windowLeft + lerp((float) shown, statusWidth, moveX);
        // soft edges while the window moves, and a shaded end where even the short status doesn't fit
        final float soft = dp(10) * 4 * moveX * (1f - moveX);
        shadeLeft = Math.min(soft, windowLeft - fromX);
        shadeRight = Math.max(Math.min(soft, fromX + shown - windowRight), statusWidth < shortWidth ? dp(SHADE_DP) * moveX : 0);

        final int save = canvas.save();
        canvas.translate(lerp(fromX, toX, moveX) - windowLeft, (toY - fromY) * moveY);
        // a pixel or so wider than the text, for letters that lean out of their box
        canvas.clipRect(windowLeft - dp(1), -container.getHeight(), windowRight + dp(1), container.getHeight() * 2);
        if (shadeLeft >= 1 || shadeRight >= 1) {
            canvas.saveLayer(windowLeft - dp(1), view.getY(), windowRight + dp(1), view.getY() + view.getHeight(), null);
        }
        return save;
    }

    /** After the container drew a child that {@link #beginChild} gave a save for. */
    public void endChild(Canvas canvas, View child, int save) {
        if (child == status()) {
            shadeEdge(canvas, windowLeft - dp(1), shadeLeft);
            shadeEdge(canvas, windowRight + dp(1), -shadeRight);
        }
        canvas.restoreToCount(save);
    }

    /** Fades out what is drawn from {@code edge} on, over {@code width} to the right, or to the left where it is negative. */
    private void shadeEdge(Canvas canvas, float edge, float width) {
        if (Math.abs(width) < 1) return;
        shadeMatrix.setScale(width, 1);
        shadeMatrix.postTranslate(edge, 0);
        shade.setLocalMatrix(shadeMatrix);
        shadePaint.setShader(shade);
        canvas.drawRect(Math.min(edge, edge + width), -container.getHeight(), Math.max(edge, edge + width), container.getHeight() * 2, shadePaint);
    }

    /** The pill travels with the name's end. */
    private void placePill() {
        final View pill = container.naxTitlePill();
        if (pill == null) return;
        final float x = lineLeft + nameWidth + dp(PILL_GAP_DP) - pill.getLeft();
        final float y = barMiddle(container) - (pill.getTop() + pill.getBottom()) / 2f;
        pill.setTranslationX(active ? x * progress : 0);
        pill.setTranslationY(active ? y * progress : 0);
    }

    private void drawDot(Canvas canvas, float x, float y) {
        final float alpha = HeaderCollapseMath.part(progress, .7f, 1f);
        if (alpha <= 0) return;
        dotPaint.setColor(Theme.multAlpha(status().getTextPaint().getColor(), alpha));
        canvas.drawCircle(x, y, dp(1.5f), dotPaint);
    }

    // The player

    /** The message the player strip would show: a video plays without a strip. */
    private static MessageObject playing() {
        final MessageObject message = MediaController.getInstance().getPlayingMessageObject();
        return message == null || message.getId() == 0 || message.isVideo() ? null : message;
    }

    private void setPauseShown(boolean value) {
        if (pauseShown == value) return;
        pauseShown = value;
        if (pauseAnimator != null) pauseAnimator.cancel();
        pauseAnimator = ValueAnimator.ofFloat(pauseProgress, value ? 1f : 0f);
        pauseAnimator.setDuration(200);
        pauseAnimator.addUpdateListener(a -> {
            pauseProgress = (float) a.getAnimatedValue();
            if (active) apply();
        });
        pauseAnimator.start();
        container.requestLayout();
    }

    private final class PauseButton extends ImageView implements NotificationCenter.NotificationCenterDelegate {

        private final PlayPauseDrawable icon = new PlayPauseDrawable(16);
        private final int[] events = {NotificationCenter.messagePlayingDidStart, NotificationCenter.messagePlayingPlayStateChanged, NotificationCenter.messagePlayingDidReset};
        private int color;

        PauseButton(Context context) {
            super(context);
            setScaleType(ScaleType.CENTER);
            icon.setParent(this);
            setImageDrawable(icon);
            setOnClickListener(v -> {
                final MessageObject message = playing();
                if (message == null) return;
                if (MediaController.getInstance().isMessagePaused()) {
                    MediaController.getInstance().playMessage(message);
                } else {
                    MediaController.getInstance().pauseMessage(message);
                }
            });
        }

        void updateColor() {
            final int value = title().getTextPaint().getColor();
            if (color == value) return;
            color = value;
            icon.setColor(value);
            setBackground(Theme.createSelectorDrawable(Theme.multAlpha(value, .1f), 1, dp(17)));
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            // the player is shared by all accounts, and reports to the one whose message it plays
            for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
                for (int event : events) NotificationCenter.getInstance(account).addObserver(this, event);
            }
            update(false);
        }

        @Override
        protected void onDetachedFromWindow() {
            for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
                for (int event : events) NotificationCenter.getInstance(account).removeObserver(this, event);
            }
            super.onDetachedFromWindow();
        }

        @Override
        public void didReceivedNotification(int id, int account, Object... args) {
            update(true);
        }

        private void update(boolean animated) {
            final boolean shown = playing() != null;
            if (shown) {
                final boolean paused = MediaController.getInstance().isMessagePaused();
                icon.setPause(!paused, animated);
                setContentDescription(LocaleController.getString(paused ? R.string.AccActionPlay : R.string.AccActionPause));
            }
            setPauseShown(shown);
        }
    }
}
