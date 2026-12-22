package com.dazewell.gram.chatprivacy;

import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.dazewell.gram.chatlock.ChatLockController;
import com.dazewell.gram.chatlock.LockedChatDialogs;
import com.dazewell.gram.hidelastmessage.HideLastMessageController;
import com.dazewell.gram.hidelastmessage.HideLastMessageDialog;
import com.dazewell.gram.hidelastmessage.HideLastMessagePreview;
import com.dazewell.gram.hidename.HideNameController;
import com.dazewell.gram.ui.CollapsibleFrame;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.CollapseTextCell;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.SectionsScrollView;

import tw.nekomimi.nekogram.helpers.PopupHelper;

import java.util.ArrayList;

public final class ChatPrivacySheet {

    private ChatPrivacySheet() {}

    public static void show(BaseFragment fragment, long dialogId) {
        if (fragment == null || fragment.getParentActivity() == null || dialogId == 0) {
            return;
        }
        final int account = fragment.getCurrentAccount();
        final Context context = fragment.getParentActivity();
        final BottomSheet[] sheetRef = new BottomSheet[1];

        BottomSheet.Builder builder = new BottomSheet.Builder(context, false, fragment.getResourceProvider());

        LinearLayout content = new SectionsScrollView.SectionsLinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);

        TextView titleView = new TextView(context);
        titleView.setText(LocaleController.getString(R.string.ChatPrivacyTitle));
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, fragment.getResourceProvider()));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTag(RecyclerListView.TAG_NOT_SECTION);
        content.addView(titleView, LayoutHelper.createLinearRelatively(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.START | Gravity.TOP, 22, 12, 22, 8));

        final TextCheckCell hideCell = new TextCheckCell(context, 21, true, fragment.getResourceProvider());
        hideCell.setBackground(Theme.getSelectorDrawable(false, fragment.getResourceProvider()));
        content.addView(hideCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final TextSettingsCell placeholderCell = new TextSettingsCell(context, 21, fragment.getResourceProvider());
        placeholderCell.setBackground(Theme.getSelectorDrawable(false, fragment.getResourceProvider()));
        final CollapsibleFrame placeholderFrame = addDetails(content, placeholderCell);

        final TextCheckCell nameCell = new TextCheckCell(context, 21, true, fragment.getResourceProvider());
        nameCell.setBackground(Theme.getSelectorDrawable(false, fragment.getResourceProvider()));
        content.addView(nameCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final TextSettingsCell shownNameCell = new TextSettingsCell(context, 21, fragment.getResourceProvider());
        shownNameCell.setBackground(Theme.getSelectorDrawable(false, fragment.getResourceProvider()));

        final TextSettingsCell shownPhotoCell = new TextSettingsCell(context, 21, fragment.getResourceProvider());
        shownPhotoCell.setBackground(Theme.getSelectorDrawable(false, fragment.getResourceProvider()));

        final TextSettingsCell nameScopeCell = new TextSettingsCell(context, 21, fragment.getResourceProvider());
        nameScopeCell.setBackground(Theme.getSelectorDrawable(false, fragment.getResourceProvider()));
        final CollapsibleFrame nameFrame = addDetails(content, shownNameCell, shownPhotoCell, nameScopeCell);

        final TextCheckCell lockCell = new TextCheckCell(context, 21, true, fragment.getResourceProvider());
        lockCell.setBackground(Theme.getSelectorDrawable(false, fragment.getResourceProvider()));
        content.addView(lockCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final HeaderCell notificationsHeader = new HeaderCell(context, fragment.getResourceProvider());
        notificationsHeader.setText(LocaleController.getString(R.string.NaxCoverSectionTitle));
        notificationsHeader.setTag(RecyclerListView.TAG_NOT_SECTION);
        content.addView(notificationsHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final TextCheckCell disguiseCell = new TextCheckCell(context, 21, true, fragment.getResourceProvider());
        disguiseCell.setBackground(Theme.getSelectorDrawable(false, fragment.getResourceProvider()));
        // Set once here: this setter snaps the switch, so a refresh only calls setChecked, which slides it.
        disguiseCell.setTextAndValueAndCheck(
                LocaleController.getString(R.string.NaxCoverDisguiseTitle),
                LocaleController.getString(R.string.NaxCoverDisguiseSubtitle),
                NotificationCoverController.isCovered(account, dialogId),
                true,
                true
        );
        content.addView(disguiseCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final TextSettingsCell coverCell = new TextSettingsCell(context, 21, fragment.getResourceProvider());
        coverCell.setBackground(Theme.getSelectorDrawable(false, fragment.getResourceProvider()));

        final TextSettingsCell previewCell = new TextSettingsCell(context, 21, fragment.getResourceProvider());
        previewCell.setBackground(Theme.getSelectorDrawable(false, fragment.getResourceProvider()));
        final CollapsibleFrame coverFrame = addDetails(content, coverCell, previewCell);

        final boolean[] limitationsExpanded = {false};
        final CollapseTextCell limitationsHeader = new CollapseTextCell(context, fragment.getResourceProvider());
        limitationsHeader.setColor(Theme.key_windowBackgroundWhiteBlueText4);
        limitationsHeader.setBackground(Theme.createSelectorDrawable(
                Theme.getColor(Theme.key_dialogButtonSelector, fragment.getResourceProvider()), Theme.RIPPLE_MASK_ALL));
        limitationsHeader.setTag(RecyclerListView.TAG_NOT_SECTION);
        final Runnable updateLimitationsHeader = () -> {
            String label = LocaleController.getString(R.string.NaxCoverHowItWorks);
            limitationsHeader.set(label, !limitationsExpanded[0]);
            limitationsHeader.setContentDescription(label + ", " + LocaleController.getString(
                    limitationsExpanded[0] ? R.string.AccDescrExpanded : R.string.AccDescrCollapsed));
        };
        updateLimitationsHeader.run();
        content.addView(limitationsHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 0));

        final TextInfoPrivacyCell limitationsCell = new TextInfoPrivacyCell(context, 21, fragment.getResourceProvider());
        limitationsCell.setText(LocaleController.getString(R.string.NaxCoverLimitations));
        final CollapsibleFrame limitationsFrame = addDetails(content, limitationsCell);
        limitationsFrame.setTag(RecyclerListView.TAG_NOT_SECTION);

        final Runnable[] refreshRef = new Runnable[1];
        refreshRef[0] = () -> {
            boolean hidden = HideLastMessageController.isHidden(account, dialogId);
            hideCell.setTextAndCheck(LocaleController.getString(R.string.HideLastMessageTitle), hidden, true);

            placeholderFrame.setExpanded(hidden, true);
            if (hidden) {
                placeholderCell.setTextAndValue(
                        LocaleController.getString(R.string.ChatPrivacyPlaceholderText),
                        HideLastMessagePreview.describe(account, dialogId),
                        true
                );
            }

            // A topic's subtitle can name the chat, and nothing refreshes it there while the sheet is open.
            if (fragment instanceof ChatActivity && ((ChatActivity) fragment).isTopic && ((ChatActivity) fragment).getAvatarContainer() != null) {
                ((ChatActivity) fragment).getAvatarContainer().updateSubtitle();
            }

            boolean nameHidden = HideNameController.isHidden(account, dialogId);
            nameCell.setTextAndCheck(LocaleController.getString(R.string.HideNameTitle), nameHidden, true);
            nameFrame.setExpanded(nameHidden, true);
            if (nameHidden) {
                shownNameCell.setTextAndValue(LocaleController.getString(R.string.HideNameShownName), HideNameController.label(account, dialogId), true);
                shownPhotoCell.setTextAndValue(LocaleController.getString(R.string.HideNameShownPhoto),
                        LocaleController.getString(HideNameController.PHOTO_LABELS[HideNameController.getPhoto(account, dialogId)]), true);
                nameScopeCell.setTextAndValue(LocaleController.getString(R.string.HideNameApplyTo),
                        LocaleController.getString(HideNameController.SCOPE_LABELS[HideNameController.getScope(account, dialogId)]), true);
            }

            boolean hasPasscode = SharedConfig.passcodeHash.length() > 0;
            boolean flagged = ChatLockController.isFlagged(account, dialogId);
            if (hasPasscode) {
                lockCell.setTextAndCheck(LocaleController.getString(R.string.ChatPrivacyRequirePassword), flagged, false);
                lockCell.setEnabled(true);
            } else if (flagged) {
                lockCell.setTextAndValueAndCheck(
                        LocaleController.getString(R.string.ChatPrivacyRequirePassword),
                        LocaleController.getString(R.string.ChatPrivacyPasscodeMissingLocked),
                        true,
                        true,
                        false
                );
                lockCell.setEnabled(true);
            } else {
                lockCell.setTextAndValueAndCheck(
                        LocaleController.getString(R.string.ChatPrivacyRequirePassword),
                        LocaleController.getString(R.string.ChatPrivacyPasscodeRequired),
                        false,
                        true,
                        false
                );
                lockCell.setEnabled(false);
            }

            boolean disguised = NotificationCoverController.isCovered(account, dialogId);
            disguiseCell.setChecked(disguised);
            coverFrame.setExpanded(disguised, true);
            if (disguised) {
                coverCell.setTextAndValue(
                        LocaleController.getString(R.string.NaxCoverRowTitle),
                        NotificationCoverController.activePersonaLabel(account, dialogId),
                        true
                );
                previewCell.setText(
                        LocaleController.getString(R.string.NaxCoverPreviewTitle),
                        false
                );
            }
        };

        hideCell.setOnClickListener(v -> {
            boolean nowHidden = !HideLastMessageController.isHidden(account, dialogId);
            HideLastMessageController.setHidden(account, dialogId, nowHidden, null);
            refreshRef[0].run();
        });

        placeholderCell.setOnClickListener(v -> {
            if (!HideLastMessageController.isHidden(account, dialogId)) {
                return;
            }
            showModePicker(fragment, account, dialogId, refreshRef[0]);
        });

        nameCell.setOnClickListener(v -> {
            HideNameController.setHidden(account, dialogId, !HideNameController.isHidden(account, dialogId));
            refreshRef[0].run();
        });

        shownNameCell.setOnClickListener(v -> showOptions(fragment, R.string.HideNameShownName,
                HideNameController.MODE_LABELS, HideNameController.MODE_DESCRIPTIONS, HideNameController.getMode(account, dialogId), which -> {
                    if (which != HideNameController.MODE_CUSTOM) {
                        HideNameController.setMode(account, dialogId, which);
                        refreshRef[0].run();
                        return;
                    }
                    HideLastMessageDialog.showTextEditor(fragment, LocaleController.getString(R.string.HideNameModeCustom),
                            LocaleController.getString(R.string.HideNameModeCustomInfo), HideNameController.getCustomName(account, dialogId), text -> {
                                HideNameController.setCustomName(account, dialogId, text);
                                refreshRef[0].run();
                            });
                }));

        shownPhotoCell.setOnClickListener(v -> showOptions(fragment, R.string.HideNameShownPhoto,
                HideNameController.PHOTO_LABELS, HideNameController.PHOTO_DESCRIPTIONS, HideNameController.getPhoto(account, dialogId), which -> {
                    HideNameController.setPhoto(account, dialogId, which);
                    refreshRef[0].run();
                }));

        nameScopeCell.setOnClickListener(v -> showOptions(fragment, R.string.HideNameApplyTo,
                HideNameController.SCOPE_LABELS, HideNameController.SCOPE_DESCRIPTIONS, HideNameController.getScope(account, dialogId), which -> {
                    HideNameController.setScope(account, dialogId, which);
                    refreshRef[0].run();
                }));

        lockCell.setOnClickListener(v -> {
            boolean hasPasscode = SharedConfig.passcodeHash.length() > 0;
            boolean flagged = ChatLockController.isFlagged(account, dialogId);
            if (!hasPasscode && !flagged) {
                return;
            }
            boolean nowLocked = !flagged;
            if (!hasPasscode) {
                nowLocked = false;
            }
            ChatLockController.setLocked(account, dialogId, nowLocked);
            if (nowLocked) {
                if (!HideLastMessageController.isHidden(account, dialogId)) {
                    HideLastMessageController.setHidden(account, dialogId, true, null);
                }
                if (sheetRef[0] != null) {
                    BulletinFactory.of(sheetRef[0].container, fragment.getResourceProvider())
                            .createSimpleBulletin(R.raw.passcode_lock, LocaleController.getString(R.string.ChatLockEnabledHint))
                            .show();
                }
            }
            refreshRef[0].run();
        });

        disguiseCell.setOnClickListener(v -> {
            boolean nowDisguised = !NotificationCoverController.isCovered(account, dialogId);
            NotificationCoverController.setEnabled(account, dialogId, nowDisguised);
            NotificationsController.getInstance(account).showNotifications();
            if (sheetRef[0] != null) {
                BulletinFactory.of(sheetRef[0].container, fragment.getResourceProvider())
                        .createSimpleBulletin(
                                nowDisguised ? R.raw.silent_mute : R.raw.silent_unmute,
                                LocaleController.getString(nowDisguised ? R.string.NaxCoverEnabledHint : R.string.NaxCoverDisabledHint))
                        .show();
            }
            refreshRef[0].run();
        });

        coverCell.setOnClickListener(v -> {
            if (!NotificationCoverController.isCovered(account, dialogId)) {
                return;
            }
            showCoverPicker(fragment, account, dialogId, refreshRef[0]);
        });

        previewCell.setOnClickListener(v -> {
            if (!NotificationCoverController.isCovered(account, dialogId)) {
                return;
            }
            boolean posted = NotificationCoverController.postPreview(account, dialogId);
            if (sheetRef[0] != null) {
                BulletinFactory.of(sheetRef[0].container, fragment.getResourceProvider())
                        .createSimpleBulletin(
                                posted ? R.raw.silent_mute : R.raw.silent_unmute,
                                LocaleController.getString(posted ? R.string.NaxCoverPreviewPosted : R.string.NaxCoverPreviewUnavailable))
                        .show();
            }
        });

        limitationsHeader.setOnClickListener(v -> {
            limitationsExpanded[0] = !limitationsExpanded[0];
            limitationsFrame.setExpanded(limitationsExpanded[0], true);
            updateLimitationsHeader.run();
        });

        refreshRef[0].run();

        final SectionsScrollView scrollView = new SectionsScrollView(context, content, fragment.getResourceProvider(), true);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.addView(content, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.addView(scrollView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        builder.setCustomView(wrapper);
        sheetRef[0] = builder.create();
        int gray = Theme.getColor(Theme.key_windowBackgroundGray, fragment.getResourceProvider());
        sheetRef[0].setBackgroundColor(gray);
        sheetRef[0].fixNavigationBar(gray);
        fragment.showDialog(sheetRef[0]);
    }

    // Rows that belong to the switch above them: they unfold under it instead of popping in.
    private static CollapsibleFrame addDetails(LinearLayout content, View... rows) {
        LinearLayout body = new LinearLayout(content.getContext());
        body.setOrientation(LinearLayout.VERTICAL);
        for (View row : rows) {
            body.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }
        CollapsibleFrame frame = new CollapsibleFrame(content.getContext(), body);
        content.addView(frame, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return frame;
    }

    private static void showModePicker(BaseFragment fragment, int account, long dialogId, Runnable refresh) {
        showOptions(fragment, R.string.ChatPrivacyPlaceholderText, HideLastMessagePreview.MODE_LABELS, HideLastMessagePreview.MODE_DESCRIPTIONS,
                HideLastMessageController.getMode(account, dialogId), which -> {
                    HideLastMessageController.setMode(account, dialogId, which);
                    refresh.run();
                    if (which == HideLastMessageController.MODE_TEXT) {
                        HideLastMessageDialog.showPlaceholderEditor(fragment, dialogId, refresh);
                    }
                });
    }

    private static void showOptions(BaseFragment fragment, int title, int[] labels, int[] infos, int checked, PopupHelper.OnItemClickListener listener) {
        if (fragment.getParentActivity() == null) {
            return;
        }
        ArrayList<String> titles = new ArrayList<>(labels.length);
        ArrayList<String> descriptions = new ArrayList<>(labels.length);
        for (int i = 0; i < labels.length; i++) {
            titles.add(LocaleController.getString(labels[i]));
            descriptions.add(LocaleController.getString(infos[i]));
        }
        LockedChatDialogs.track(PopupHelper.show(LocaleController.getString(title), titles, descriptions, checked, fragment.getParentActivity(), listener, fragment.getResourceProvider()));
    }

    private static void showCoverPicker(BaseFragment fragment, int account, long dialogId, Runnable refresh) {
        if (fragment.getParentActivity() == null) {
            return;
        }
        int[] ids = NotificationCoverController.personaIds();
        int active = NotificationCoverController.resolvePersonaId(account, dialogId);
        ArrayList<String> entries = new ArrayList<>(ids.length);
        int checked = 0;
        for (int i = 0; i < ids.length; i++) {
            entries.add(NotificationCoverController.personaLabel(ids[i]));
            if (ids[i] == active) {
                checked = i;
            }
        }
        LockedChatDialogs.track(PopupHelper.show(
                entries,
                LocaleController.getString(R.string.NaxCoverSheetTitle),
                checked,
                fragment.getParentActivity(),
                which -> {
                    NotificationCoverController.setPersona(account, dialogId, ids[which]);
                    NotificationsController.getInstance(account).showNotifications();
                    refresh.run();
                },
                fragment.getResourceProvider()
        ));
    }

}
