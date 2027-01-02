package com.dazewell.gram.settingssearch;

import static org.telegram.messenger.LocaleController.getString;

import android.text.TextUtils;

import com.dazewell.gram.chatcleanup.ChatCleanupActivity;
import com.dazewell.gram.composer.ComposerLayoutActivity;
import com.dazewell.gram.privacyprofiles.PrivacyProfilesController;
import com.dazewell.gram.specialchats.SpecialChatsActivity;
import com.dazewell.gram.helpers.InterfaceStyleController;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;

import java.util.ArrayList;
import java.util.function.Supplier;

import tw.nekomimi.nekogram.config.cell.AbstractConfigCell;
import tw.nekomimi.nekogram.config.cell.ConfigCellCheckBox;
import tw.nekomimi.nekogram.config.cell.ConfigCellTextCheck2;
import tw.nekomimi.nekogram.filters.RegexFiltersSettingActivity;
import tw.nekomimi.nekogram.helpers.PasscodeHelper;
import tw.nekomimi.nekogram.helpers.SettingsHelper;
import tw.nekomimi.nekogram.helpers.SettingsSearchResult;
import tw.nekomimi.nekogram.settings.BaseNekoSettingsActivity;
import tw.nekomimi.nekogram.settings.BaseNekoXSettingsActivity;
import tw.nekomimi.nekogram.settings.GhostModeActivity;
import tw.nekomimi.nekogram.settings.NekoAboutActivity;
import tw.nekomimi.nekogram.settings.NekoChatSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoEmojiSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoExperimentalSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoGeneralSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoPasscodeSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoTranslatorSettingsActivity;

/**
 * The N-Settings search entries that {@link SettingsHelper#onCreateSearchArray} can't collect by walking a screen's
 * cells: screens built by hand, whose rows are listed here by title. A screen tells its row for a title through
 * {@code BaseNekoSettingsActivity.nameRow}; an entry whose row isn't on the screen right now just opens the screen.
 *
 * <p>An entry's guid is what recent searches are stored by, so it is the block's base plus the position in the
 * block's list: add new titles at the end.
 */
public final class SettingsSearchIndex {

    private static final int SCREENS = 18000;
    private static final int ROOT = 18100;
    private static final int GHOST = 18200;
    private static final int FILTERS = 18300;
    private static final int EMOJI = 18400;
    private static final int ABOUT = 18500;
    private static final int COMPOSER = 18600;
    private static final int PASSCODE = 18700;
    /** Past every screen's own block, 20 for each row that has checkboxes under it. */
    private static final int NESTED = 1_000_000;

    private static final int[] ROOT_TITLES = {
            R.string.BackupSettings, R.string.ImportSettings, R.string.ResetSettings, R.string.RestartApp
    };
    private static final int[] GHOST_TITLES = {
            R.string.DontSendReadMessagePackets, R.string.DontReadStoriesPackets, R.string.DontSendOnlinePackets,
            R.string.DontSendUploadProgress, R.string.SendOfflinePacketAfterOnline, R.string.MarkReadAfterSend,
            R.string.GhostHoldSwitch, R.string.SilentMessageByDefault, R.string.GhostModeInDrawer,
            R.string.GhostModeOwnLastSeen, R.string.GhostModeStatusIndicator
    };
    private static final int[] FILTER_TITLES = {
            R.string.RegexFiltersEnableInChats, R.string.IgnoreBlocked, R.string.RegexFiltersSharedHeader,
            R.string.ShadowBan, R.string.RegexFiltersAdd
    };
    private static final int[] EMOJI_TITLES = {R.string.EmojiUseDefault, R.string.AddEmojiSet};
    private static final int[] ABOUT_TITLES = {
            R.string.SourceCode, R.string.TransSite, R.string.DatacenterStatus, R.string.Acknowledgments
    };
    private static final int[] COMPOSER_TITLES = {
            R.string.ComposerStyle, R.string.ComposerSendPlacement, R.string.ComposerSendSize, R.string.ComposerScale,
            R.string.ComposerRowGap, R.string.ComposerSwipeExpand, R.string.ComposerLists, R.string.ComposerCursorStep,
            R.string.ComposerCursorSensitivity
    };
    private static final int[] PASSCODE_TITLES = {
            R.string.PasscodeNeko, R.string.PrivacyProfiles, R.string.PrivacyProfileShowOnSettingsTab,
            R.string.PasscodeShowInSettings, R.string.PasscodeSet, R.string.PasscodePanicCodeSet,
            R.string.PasscodeShowMessagePreviewWhenLocked
    };

    private SettingsSearchIndex() {}

    public static void addTo(ArrayList<SettingsSearchResult> items, SettingsHelper.Callback callback) {
        addScreen(items, callback, 0, R.string.General, R.drawable.msg_theme, NekoGeneralSettingsActivity::new);
        addScreen(items, callback, 1, R.string.TranslatorSettings, R.drawable.ic_translate, NekoTranslatorSettingsActivity::new);
        addScreen(items, callback, 2, R.string.Chat, R.drawable.msg_discussion, NekoChatSettingsActivity::new);
        addScreen(items, callback, 3, R.string.Experimental, R.drawable.msg_fave, NekoExperimentalSettingsActivity::new);
        addScreen(items, callback, 4, R.string.About, R.drawable.msg_info, NekoAboutActivity::new);
        addScreen(items, callback, 5, R.string.SpecialChats, R.drawable.msg_customize, SpecialChatsActivity::new);
        addScreen(items, callback, 6, R.string.ChatCleanup, R.drawable.msg_clearcache, ChatCleanupActivity::new);

        addRows(items, callback, ROOT, ROOT_TITLES, 0, R.drawable.msg_settings, NekoSettingsActivity::new);
        addRows(items, callback, GHOST, GHOST_TITLES, R.string.GhostMode, R.drawable.ayu_ghost, GhostModeActivity::new);
        addRows(items, callback, FILTERS, FILTER_TITLES, R.string.RegexFilters, R.drawable.msg_fave, RegexFiltersSettingActivity::new);
        addRows(items, callback, EMOJI, EMOJI_TITLES, R.string.EmojiSets, R.drawable.menu_chats, NekoEmojiSettingsActivity::new);
        addRows(items, callback, ABOUT, ABOUT_TITLES, R.string.About, R.drawable.msg_info, NekoAboutActivity::new);
        for (int i = 0; i < COMPOSER_TITLES.length; i++) {
            int title = COMPOSER_TITLES[i];
            add(items, COMPOSER + i, title, R.string.ComposerLayoutTitle, R.drawable.msg_customize,
                    () -> callback.presentFragment(new ComposerLayoutActivity(title)));
        }
        addRows(items, callback, PASSCODE, PASSCODE_TITLES, R.string.PasscodeNeko, R.drawable.msg_permissions, NekoPasscodeSettingsActivity::new);
    }

    private static void addScreen(ArrayList<SettingsSearchResult> items, SettingsHelper.Callback callback, int index, int title, int icon, Supplier<BaseFragment> screen) {
        add(items, SCREENS + index, title, 0, icon, () -> callback.presentFragment(screen.get()));
    }

    private static void addRows(ArrayList<SettingsSearchResult> items, SettingsHelper.Callback callback, int base, int[] titles, int screenTitle, int icon, Supplier<BaseNekoSettingsActivity> screen) {
        for (int i = 0; i < titles.length; i++) {
            int title = titles[i];
            add(items, base + i, title, title == screenTitle ? 0 : screenTitle, icon, () -> {
                BaseNekoSettingsActivity fragment = screen.get();
                callback.presentFragment(fragment);
                // Both callers present from a posted runnable, so this one runs after the screen has its list.
                AndroidUtilities.runOnUIThread(() -> fragment.scrollToTitle(title));
            });
        }
    }

    private static void add(ArrayList<SettingsSearchResult> items, int guid, int title, int screenTitle, int icon, Runnable open) {
        items.add(new SettingsSearchResult(guid, getString(title), getString(R.string.NekoSettings),
                screenTitle == 0 ? null : getString(screenTitle), icon, open));
    }

    /** Entries for the checkboxes that unfold under a row, which are no rows of their own while it is folded. */
    public static void addNested(ArrayList<SettingsSearchResult> items, AbstractConfigCell cell, int rowGuid, String screenTitle, int icon, SettingsHelper.Callback callback, BaseNekoXSettingsActivity screen) {
        if (!(cell instanceof ConfigCellTextCheck2)) return;
        ConfigCellTextCheck2 group = (ConfigCellTextCheck2) cell;
        ArrayList<ConfigCellCheckBox> boxes = group.getCheckBox();
        for (int i = 0; i < boxes.size(); i++) {
            ConfigCellCheckBox box = boxes.get(i);
            items.add(new SettingsSearchResult(NESTED + rowGuid * 20 + i, box.getTitle(), screenTitle, group.getTitle(), icon, () -> {
                callback.presentFragment(screen);
                // posted for the same reason as in addRows
                AndroidUtilities.runOnUIThread(() -> {
                    if (group.isCollapsed()) group.onClick();
                    screen.scrollToCell(box);
                });
            }));
        }
    }

    /** The title a row shows, or null when it has none worth finding. */
    public static String title(AbstractConfigCell cell, String key) {
        CharSequence own = cell == null ? null : cell.getTitle();
        String title = LocaleController.nullable(own == null ? null : own.toString());
        if (!TextUtils.isEmpty(title)) return title;
        // These rows are drawn by their screen, and their key isn't the name of their title.
        if ("translationProvider".equals(key)) return getString(R.string.TranslationProvider);
        if (key.equals(getString(R.string.TranscribeProviderCfThreshold)) || key.equals(getString(R.string.LlmTemperature))) return key;
        return LocaleController.nullable(getString(key));
    }

    /**
     * Asked at search time, not when the list is built: the Settings tab builds its list once and keeps it, so a
     * passcode screen hidden from N-Settings after that would still be found.
     */
    public static boolean isAvailable(int guid) {
        if (isPasscode(guid)) {
            if (PasscodeHelper.isSettingsHidden()) return false;
            return PASSCODE_TITLES[guid - PASSCODE] != R.string.PrivacyProfileShowOnSettingsTab || PrivacyProfilesController.getProfileCount() > 0;
        }
        return guid != COMPOSER || InterfaceStyleController.isMaterialDesign3();
    }

    /** Passcode entries stay out of recent searches, where they would sit in plain view after being hidden. */
    public static boolean isPasscode(int guid) {
        return guid >= PASSCODE && guid < PASSCODE + PASSCODE_TITLES.length;
    }

    /** The title of a row on the N-Settings page itself, or 0. Its own search scrolls there instead of opening another copy. */
    public static int rootTitle(int guid) {
        return guid >= ROOT && guid < ROOT + ROOT_TITLES.length ? ROOT_TITLES[guid - ROOT] : 0;
    }
}
