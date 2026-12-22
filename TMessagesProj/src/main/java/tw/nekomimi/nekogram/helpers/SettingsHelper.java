package tw.nekomimi.nekogram.helpers;

import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.ui.ProfileActivity.sendLogs;

import android.app.Activity;
import android.net.Uri;
import android.text.TextUtils;

import com.dazewell.gram.settingssearch.SettingsSearchIndex;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;

import java.util.ArrayList;
import java.util.Map;

import tw.nekomimi.nekogram.settings.BaseNekoSettingsActivity;
import tw.nekomimi.nekogram.settings.BaseNekoXSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoAboutActivity;
import com.dazewell.gram.videonote.VideoMessagesSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoChatSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoEmojiSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoExperimentalSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoGeneralSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoPasscodeSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoTranslatorSettingsActivity;

public class SettingsHelper {

    public static void processDeepLink(Activity activity, Uri uri, Callback callback, Runnable unknown) {
        if (uri == null) {
            unknown.run();
            return;
        }
        var segments = uri.getPathSegments();
        if (segments.isEmpty() || segments.size() > 2 || !"nasettings".equals(segments.get(0))) {
            unknown.run();
            return;
        }
        BaseFragment fragment;
        BaseNekoSettingsActivity neko_fragment = null;
        BaseNekoXSettingsActivity nekox_fragment = null;
        var row = uri.getQueryParameter("r");
        if (TextUtils.isEmpty(row)) {
            row = uri.getQueryParameter("row");
        }
        if (segments.size() == 1) {
            fragment = new NekoSettingsActivity();
        } else if (PasscodeHelper.getSettingsKey().equals(segments.get(1))) {
            fragment = neko_fragment = new NekoPasscodeSettingsActivity();
        } else {
            switch (segments.get(1)) {
                case "about":
                    fragment = new NekoAboutActivity();
                    break;
                case "chat":
                case "chats":
                case "c":
                    // Keep chat links and pins for rows now grouped under Video Messages.
                    if ("RoundVideoSettings".equals(row)) row = "VideoMessagesSettings";
                    var video = TextUtils.isEmpty(row) || TextUtils.isDigitsOnly(row) ? null : new VideoMessagesSettingsActivity();
                    fragment = nekox_fragment = video != null && video.getRowMapReverse().containsValue(row)
                            ? video : new NekoChatSettingsActivity();
                    break;
                case "experimental":
                case "e":
                    fragment = nekox_fragment = new NekoExperimentalSettingsActivity();
                    break;
                case "emoji":
                    fragment = neko_fragment = new NekoEmojiSettingsActivity();
                    break;
                case "general":
                case "g":
                    var general = new NekoGeneralSettingsActivity();
                    // NagramX: the look-and-feel rows moved to Interface Style, and a link made before that still says general
                    var interfaceStyle = TextUtils.isEmpty(row) || general.getRowMapReverse().containsValue(row)
                            ? null : new com.dazewell.gram.ui.InterfaceStyleActivity();
                    fragment = nekox_fragment = interfaceStyle != null && interfaceStyle.ownsRow(row)
                            ? interfaceStyle : general;
                    break;
                case com.dazewell.gram.ui.InterfaceStyleActivity.SETTINGS_KEY:
                    fragment = nekox_fragment = new com.dazewell.gram.ui.InterfaceStyleActivity();
                    break;
                case com.dazewell.gram.shortcuts.LauncherShortcutsActivity.SETTINGS_KEY:
                    fragment = nekox_fragment = new com.dazewell.gram.shortcuts.LauncherShortcutsActivity();
                    break;
                case "translator":
                case "translate":
                case "t":
                    fragment = nekox_fragment = new NekoTranslatorSettingsActivity();
                    break;
                case "send_logs":
                    sendLogs(activity, false);
                    return;
                default:
                    unknown.run();
                    return;
            }
        }
        callback.presentFragment(fragment);
        var value = uri.getQueryParameter("v");
        if (TextUtils.isEmpty(value)) {
            value = uri.getQueryParameter("value");
        }
        if (!TextUtils.isEmpty(row)) {
            var rowFinal = row;
            if (neko_fragment != null) {
                BaseNekoSettingsActivity finalNeko_fragment = neko_fragment;
                AndroidUtilities.runOnUIThread(() -> finalNeko_fragment.scrollToRow(rowFinal, unknown));
            } else if (nekox_fragment != null) {
                BaseNekoXSettingsActivity finalNekoX_fragment = nekox_fragment;
                if (!TextUtils.isEmpty(value)) {
                    String finalValue = value;
                    AndroidUtilities.runOnUIThread(() -> finalNekoX_fragment.importToRow(rowFinal, finalValue, unknown));
                } else {
                    AndroidUtilities.runOnUIThread(() -> finalNekoX_fragment.scrollToRow(rowFinal, unknown));
                }
            }
        }
    }

    public interface Callback {
        void presentFragment(BaseFragment fragment);
    }

    public static ArrayList<SettingsSearchResult> onCreateSearchArray(Callback callback) {
        ArrayList<SettingsSearchResult> items = new ArrayList<>();
        ArrayList<BaseNekoXSettingsActivity> fragments = new ArrayList<>();
        fragments.add(new NekoGeneralSettingsActivity());
        fragments.add(new com.dazewell.gram.ui.InterfaceStyleActivity());
        fragments.add(new NekoChatSettingsActivity());
        fragments.add(new VideoMessagesSettingsActivity());
        fragments.add(new NekoExperimentalSettingsActivity());
        fragments.add(new NekoTranslatorSettingsActivity());
        fragments.add(new com.dazewell.gram.shortcuts.LauncherShortcutsActivity());
        fragments.add(new com.dazewell.gram.ui.RememberedSendActionSettingsActivity());

        String n_title = getString(R.string.NekoSettings);
        for (BaseNekoXSettingsActivity fragment: fragments) {
            int uid = fragment.getBaseGuid();
            int drawable = fragment.getDrawable();
            String f_title = fragment.getTitle();
            for (Map.Entry<Integer, String> entry : fragment.getRowMapReverse().entrySet()) {
                Integer i = entry.getKey();
                String key = entry.getValue();
                if (key.equals(String.valueOf(i))) {
                    continue;
                }
                int guid = uid + i;
                // NagramX: a row's own title first, its key can name no string at all (Interface Style's "Style" has neither)
                var cell = fragment.getCell(i);
                String title = SettingsSearchIndex.title(cell, key);
                if (title == null || title.isEmpty()) {
                    continue;
                }
                Runnable open = () -> {
                    callback.presentFragment(fragment);
                    AndroidUtilities.runOnUIThread(() -> fragment.scrollToRow(key, null));
                };
                SettingsSearchResult result = new SettingsSearchResult(
                        guid, title, n_title, f_title, drawable, open
                );
                items.add(result);
                SettingsSearchIndex.addNested(items, cell, guid, f_title, drawable, callback, fragment);
            }
        }
        SettingsSearchIndex.addTo(items, callback);
        // NagramX (#input-text-size): this slider lives on the Composer Toolbar screen, which the row
        // walk above can't see, so it gets its own entry to stay findable. 14000 is
        // taken by this one entry; SettingsSearchIndex lists the other blocks.
        items.add(new SettingsSearchResult(14000, getString(R.string.InputTextSize), n_title,
                getString(R.string.ComposerLayoutTitle), R.drawable.msg_customize,
                () -> callback.presentFragment(new com.dazewell.gram.composer.ComposerLayoutActivity(R.string.InputTextSize))));
        return items;
    }
}
