package tw.nekomimi.nekogram.settings;

import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextDetailCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.NumberPicker;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.URLSpanNoUnderline;
import org.telegram.ui.PasscodeActivity;
import org.telegram.ui.PrivacySettingsActivity;

import java.util.ArrayList;
import java.util.Locale;

import com.dazewell.gram.helpers.AutoLockHelper;
import tw.nekomimi.nekogram.helpers.PasscodeHelper;
import tw.nekomimi.nekogram.ui.cells.AccountCell;
import tw.nekomimi.nekogram.ui.cells.HeaderCell;
import xyz.nextalone.nagram.NaConfig;

public class NekoPasscodeSettingsActivity extends BaseNekoSettingsActivity implements NotificationCenter.NotificationCenterDelegate {

    private boolean passcodeSet;

    private int profilesHeaderRow;
    private int profilesStartRow;
    private int profilesEndRow;
    private int profilesAddRow;
    private int profilesShowOnTabRow;
    private int profilesShowOnTabFooterRow;
    private int profilesFooterRow;

    private int showInSettingsRow;
    private int showInSettings2Row;

    private int accountsStartRow;
    private int accountsEndRow;

    private int setPanicCodeRow;
    private int removePanicCodeRow;
    private int panicCode2Row;

    private int clearPasscodesRow;
    private int clearPasscodes2Row;

    private int showNotificationContentWhenLockedRow;
    private int showNotificationContentWhenLocked2Row;

    private final ArrayList<Integer> accounts = new ArrayList<>();
    private java.util.List<com.dazewell.gram.privacyprofiles.PrivacyProfile> profiles = new ArrayList<>();

    @Override
    public boolean onFragmentCreate() {
        // NagramX: repairs installs that logged an account out before deactivation cleared its
        // passcode state, so a stale record from a departed account can't reject a Panic Code as
        // "already used" once this screen -- the only place that check runs -- becomes reachable.
        PasscodeHelper.clearInactiveAccountState();
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            var u = AccountInstance.getInstance(a).getUserConfig().getCurrentUser();
            if (u != null) {
                accounts.add(a);
            }
        }
        // NagramX: a profile can also be switched from a home-screen shortcut or by its timer
        // expiring while this screen is open, so the rows follow the same notification the tab
        // badge does rather than only refreshing on our own taps.
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.privacyProfileActiveStateChanged);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.privacyProfileActiveStateChanged);
        super.onFragmentDestroy();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.privacyProfileActiveStateChanged) {
            refreshProfileRows();
        }
    }

    @Override
    protected void onItemClick(View view, int position, float x, float y) {
        if (!passcodeSet) {
            showBulletin();
            return;
        }
        if (position == profilesAddRow) {
            if (com.dazewell.gram.privacyprofiles.PrivacyProfilesController.getProfileCount() >= com.dazewell.gram.privacyprofiles.PrivacyProfilesController.MAX_PROFILES) {
                BulletinFactory.of(this).createErrorBulletin(getString(R.string.PrivacyProfileMaxCount)).show();
                return;
            }
            showAddEditProfileDialog(null);
            return;
        }
        if (position >= profilesStartRow && position < profilesEndRow) {
            showProfileActions(profiles.get(position - profilesStartRow), view);
            return;
        }
        if (position > accountsStartRow && position < accountsEndRow) {
            var account = accounts.get(position - accountsStartRow - 1);
            var builder = new AlertDialog.Builder(getParentActivity());

            var linearLayout = new LinearLayout(getParentActivity());
            linearLayout.setOrientation(LinearLayout.VERTICAL);

            if (PasscodeHelper.hasPasscodeForAccount(account)) {
                TextCheckCell hideAccount = new TextCheckCell(getParentActivity(), 23, true);
                hideAccount.setTextAndCheck(getString(R.string.PasscodeHideAccount), PasscodeHelper.isAccountHidden(account), false);
                hideAccount.setOnClickListener(view13 -> {
                    boolean hide = !hideAccount.isChecked();
                    PasscodeHelper.setHideAccount(account, hide);
                    hideAccount.setChecked(hide);
                    getNotificationCenter().postNotificationName(NotificationCenter.mainUserInfoChanged);
                });
                hideAccount.setBackground(Theme.getSelectorDrawable(false));
                linearLayout.addView(hideAccount, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            }

            TextCheckCell allowPanic = new TextCheckCell(getParentActivity(), 23, true);
            allowPanic.setTextAndCheck(getString(R.string.PasscodeAllowPanic), PasscodeHelper.isAccountAllowPanic(account), false);
            allowPanic.setOnClickListener(view13 -> {
                boolean hide = !allowPanic.isChecked();
                PasscodeHelper.setAccountAllowPanic(account, hide);
                allowPanic.setChecked(hide);
            });
            allowPanic.setBackground(Theme.getSelectorDrawable(false));
            linearLayout.addView(allowPanic, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            AlertDialog.AlertDialogCell editPasscode = new AlertDialog.AlertDialogCell(getParentActivity(), null);
            editPasscode.setTextAndIcon(PasscodeHelper.hasPasscodeForAccount(account) ? getString(R.string.PasscodeEdit) : getString(R.string.PasscodeSet), 0);
            editPasscode.setOnClickListener(view1 -> {
                builder.getDismissRunnable().run();
                presentFragment(new PasscodeActivity(PasscodeActivity.TYPE_SETUP_CODE, account));
            });
            editPasscode.setBackground(Theme.getSelectorDrawable(false));
            linearLayout.addView(editPasscode, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            if (PasscodeHelper.hasPasscodeForAccount(account)) {
                AlertDialog.AlertDialogCell removePasscode = new AlertDialog.AlertDialogCell(getParentActivity(), null);
                removePasscode.setTextAndIcon(getString(R.string.PasscodeRemove), 0);
                removePasscode.setOnClickListener(view12 -> {
                    AlertDialog alertDialog = new AlertDialog.Builder(getParentActivity())
                            .setTitle(getString(R.string.PasscodeRemove))
                            .setMessage(getString(R.string.PasscodeRemoveConfirmMessage))
                            .setNegativeButton(getString(R.string.Cancel), null)
                            .setPositiveButton(getString(R.string.DisablePasscodeTurnOff), (dialog, which) -> {
                                var hidden = PasscodeHelper.isAccountHidden(account);
                                PasscodeHelper.removePasscodeForAccount(account);
                                listAdapter.notifyItemChanged(position);
                                if (hidden) {
                                    getNotificationCenter().postNotificationName(NotificationCenter.mainUserInfoChanged);
                                }
                            }).create();
                    showDialog(alertDialog);
                    ((TextView) alertDialog.getButton(Dialog.BUTTON_POSITIVE)).setTextColor(Theme.getColor(Theme.key_dialogTextRed));
                });
                removePasscode.setBackground(Theme.getSelectorDrawable(false));
                linearLayout.addView(removePasscode, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            }

            builder.setView(linearLayout);
            showDialog(builder.create());
        } else if (position == clearPasscodesRow) {
            PasscodeHelper.clearAll();
            finishFragment();
        } else if (position == setPanicCodeRow) {
            presentFragment(new PasscodeActivity(PasscodeActivity.TYPE_SETUP_CODE, Integer.MAX_VALUE));
        } else if (position == removePanicCodeRow) {
            AlertDialog alertDialog = new AlertDialog.Builder(getParentActivity())
                    .setTitle(getString(R.string.PasscodePanicCodeRemove))
                    .setMessage(getString(R.string.PasscodePanicCodeRemoveConfirmMessage))
                    .setNegativeButton(getString(R.string.Cancel), null)
                    .setPositiveButton(getString(R.string.DisablePasscodeTurnOff), (dialog, which) -> {
                        PasscodeHelper.removePasscodeForAccount(Integer.MAX_VALUE);
                        // NagramX: recompute the row map before notifying, so the adapter's
                        // notifications describe the rows updateRows() actually produced rather than
                        // the stale indices captured when this dialog was built.
                        int removedRow = removePanicCodeRow;
                        updateRows();
                        listAdapter.notifyItemChanged(setPanicCodeRow);
                        listAdapter.notifyItemRemoved(removedRow);
                    }).create();
            showDialog(alertDialog);
            ((TextView) alertDialog.getButton(Dialog.BUTTON_POSITIVE)).setTextColor(Theme.getColor(Theme.key_dialogTextRed));
        } else if (position == profilesShowOnTabRow) {
            boolean value = !com.dazewell.gram.privacyprofiles.PrivacyProfilesController.showActiveOnSettingsTab();
            com.dazewell.gram.privacyprofiles.PrivacyProfilesController.setShowActiveOnSettingsTab(value);
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(value);
            }
        } else if (position == showInSettingsRow) {
            PasscodeHelper.setHideSettings(!PasscodeHelper.isSettingsHidden());
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(!PasscodeHelper.isSettingsHidden());
            }
        } else if (position == showNotificationContentWhenLockedRow) {
            boolean value = NaConfig.INSTANCE.getShowNotificationPreviewWhenLocked().toggleConfigBool();
            if (view instanceof TextCheckCell textCheckCell) {
                textCheckCell.setChecked(value);
            }
        }
    }

    @Override
    protected BaseListAdapter createAdapter(Context context) {
        return new ListAdapter(context);
    }

    @Override
    protected String getActionBarTitle() {
        return getString(R.string.PasscodeNeko);
    }

    @Override
    protected String getKey() {
        return PasscodeHelper.getSettingsKey();
    }

    @Override
    public void onResume() {
        passcodeSet = SharedConfig.passcodeHash.length() > 0;
        if (!passcodeSet) {
            showBulletin();
        }
        updateRows();
        super.onResume();
    }

    @Override
    protected void updateRows() {
        super.updateRows();

        profiles = com.dazewell.gram.privacyprofiles.PrivacyProfilesController.getProfiles();
        profilesHeaderRow = rowCount++;
        // Add sits above the list it fills, matching how "Add Chats"/"Add Member" behave
        // elsewhere; the hairline under it is the same one drawn between profile rows.
        profilesAddRow = rowCount++;
        profilesStartRow = rowCount;
        rowCount += profiles.size();
        profilesEndRow = rowCount;
        profilesFooterRow = rowCount++;
        // The tab toggle is about the Settings tab, not about any one profile, so it gets its own
        // group with its own caption instead of borrowing the list's.
        profilesShowOnTabRow = profiles.isEmpty() ? -1 : rowCount++;
        profilesShowOnTabFooterRow = profiles.isEmpty() ? -1 : rowCount++;

        showInSettingsRow = rowCount++;
        showInSettings2Row = rowCount++;

        accountsStartRow = rowCount++;
        rowCount += accounts.size();
        accountsEndRow = rowCount++;

        setPanicCodeRow = rowCount++;
        if (!PasscodeHelper.hasPanicCode()) {
            removePanicCodeRow = -1;
        } else {
            removePanicCodeRow = rowCount++;
        }
        panicCode2Row = rowCount++;

        if (BuildConfig.DEBUG) {
            clearPasscodesRow = rowCount++;
            clearPasscodes2Row = rowCount++;
        } else {
            clearPasscodesRow = -1;
            clearPasscodes2Row = -1;
        }

        showNotificationContentWhenLockedRow = rowCount++;
        showNotificationContentWhenLocked2Row = rowCount++;

        nameRow(R.string.PrivacyProfiles, profilesAddRow);
        nameRow(R.string.PrivacyProfileShowOnSettingsTab, profilesShowOnTabRow);
        nameRow(R.string.PasscodeShowInSettings, showInSettingsRow);
        nameRow(R.string.PasscodeSet, accountsStartRow + 1);
        nameRow(R.string.PasscodePanicCodeSet, setPanicCodeRow);
        nameRow(R.string.PasscodeShowMessagePreviewWhenLocked, showNotificationContentWhenLockedRow);
    }

    private class ListAdapter extends BaseListAdapter {

        public ListAdapter(Context context) {
            super(context);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, @SuppressLint("RecyclerView") int position) {
            switch (holder.getItemViewType()) {
                case 1: {
                    if (position == clearPasscodes2Row) {
                        holder.itemView.setBackground(Theme.getThemedDrawable(mContext, R.drawable.greydivider_bottom, Theme.key_windowBackgroundGrayShadow));
                    } else {
                        holder.itemView.setBackground(Theme.getThemedDrawable(mContext, R.drawable.greydivider, Theme.key_windowBackgroundGrayShadow));
                    }
                    break;
                }
                case 2: {
                    TextSettingsCell textCell = (TextSettingsCell) holder.itemView;
                    textCell.setCanDisable(true);
                    textCell.setEnabled(passcodeSet, null);
                    textCell.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
                    if (position == setPanicCodeRow) {
                        textCell.setText(PasscodeHelper.hasPanicCode() ? getString(R.string.PasscodePanicCodeEdit) : getString(R.string.PasscodePanicCodeSet), removePanicCodeRow != -1);
                    } else if (position == clearPasscodesRow) {
                        textCell.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteRedText3));
                        textCell.setText("Clear passcodes", false);
                    } else if (position == removePanicCodeRow) {
                        textCell.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteRedText3));
                        textCell.setText(getString(R.string.PasscodePanicCodeRemove), false);
                    } else if (position == profilesAddRow) {
                        // Hairline only when the list it sits above is non-empty.
                        textCell.setText(getString(R.string.PrivacyProfilesAdd), !profiles.isEmpty());
                    }
                    break;
                }
                case 3: {
                    TextCheckCell textCell = (TextCheckCell) holder.itemView;
                    textCell.setEnabled(passcodeSet, null);
                    if (position == showInSettingsRow) {
                        textCell.setTextAndCheck(getString(R.string.PasscodeShowInSettings), !PasscodeHelper.isSettingsHidden(), false);
                    } else if (position == profilesShowOnTabRow) {
                        textCell.setTextAndCheck(getString(R.string.PrivacyProfileShowOnSettingsTab), com.dazewell.gram.privacyprofiles.PrivacyProfilesController.showActiveOnSettingsTab(), false);
                    } else if (position == showNotificationContentWhenLockedRow) {
                        textCell.setTextAndCheck(getString(R.string.PasscodeShowMessagePreviewWhenLocked), NaConfig.INSTANCE.getShowNotificationPreviewWhenLocked().Bool(), false);
                    }
                    break;
                }
                case 4: {
                    HeaderCell cell = (HeaderCell) holder.itemView;
                    cell.setEnabled(passcodeSet, null);
                    if (position == accountsStartRow) {
                        cell.setText(getString(R.string.Account));
                    } else if (position == profilesHeaderRow) {
                        cell.setText(getString(R.string.PrivacyProfiles));
                    }
                    break;
                }
                case 7: {
                    TextInfoPrivacyCell cell = (TextInfoPrivacyCell) holder.itemView;
                    cell.setEnabled(passcodeSet, null);
                    cell.setBackground(Theme.getThemedDrawable(mContext, R.drawable.greydivider, Theme.key_windowBackgroundGrayShadow));
                    if (position == accountsEndRow) {
                        cell.setText(getString(R.string.PasscodeAbout));
                    } else if (position == panicCode2Row) {
                        // NagramX: once a Panic Code exists, remind that it must differ from the app
                        // and every account code. Old installs can't be checked for an existing clash
                        // (independently salted hashes aren't comparable without the plaintext), so
                        // this is a static nudge to re-set if unsure -- no stored flag or state.
                        if (PasscodeHelper.hasPanicCode()) {
                            cell.setText(getString(R.string.PasscodePanicCodeAbout) + "\n\n" + getString(R.string.PasscodePanicCodeUniqueHint));
                        } else {
                            cell.setText(getString(R.string.PasscodePanicCodeAbout));
                        }
                    } else if (position == showInSettings2Row) {
                        var link = String.format(Locale.ENGLISH, "https://t.me/nasettings/%s", PasscodeHelper.getSettingsKey());
                        var stringBuilder = new SpannableStringBuilder(AndroidUtilities.replaceTags(getString(R.string.PasscodeShowInSettingsAbout)));
                        stringBuilder.append("\n").append(link);
                        stringBuilder.setSpan(new URLSpanNoUnderline(null) {
                            @Override
                            public void onClick(@NonNull View view) {
                                android.content.ClipboardManager clipboard = (android.content.ClipboardManager) ApplicationLoader.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE);
                                android.content.ClipData clip = android.content.ClipData.newPlainText("label", link);
                                clipboard.setPrimaryClip(clip);
                                BulletinFactory.of(NekoPasscodeSettingsActivity.this).createCopyLinkBulletin().show();
                            }
                        }, stringBuilder.length() - link.length(), stringBuilder.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        cell.setText(stringBuilder);
                    } else if (position == showNotificationContentWhenLocked2Row) {
                        cell.setText(getString(R.string.PasscodeShowMessagePreviewWhenLockedAbout));
                        cell.setBackground(Theme.getThemedDrawable(mContext, R.drawable.greydivider_bottom, Theme.key_windowBackgroundGrayShadow));
                    } else if (position == profilesFooterRow) {
                        // No background override: case 7 already applied plain greydivider above,
                        // which is correct here -- more sections follow this one.
                        cell.setText(getString(R.string.PrivacyProfilesAbout));
                    } else if (position == profilesShowOnTabFooterRow) {
                        cell.setText(getString(R.string.PrivacyProfileShowOnSettingsTabAbout));
                    }
                    break;
                }
                case 11: {
                    AccountCell cell = (AccountCell) holder.itemView;
                    cell.setEnabled(passcodeSet);
                    int account = accounts.get(position - accountsStartRow - 1);
                    cell.setAccount(account, PasscodeHelper.hasPasscodeForAccount(account), position + 1 != accountsEndRow);
                    break;
                }
                case 20: {
                    TextDetailCell cell = (TextDetailCell) holder.itemView;
                    cell.setAlpha(passcodeSet ? 1f : 0.5f);
                    com.dazewell.gram.privacyprofiles.PrivacyProfile profile = profiles.get(position - profilesStartRow);
                    com.dazewell.gram.privacyprofiles.PrivacyProfile active = com.dazewell.gram.privacyprofiles.PrivacyProfilesController.getActiveProfile();
                    // Configured auto-lock value is always shown, on its own line -- the active/timed
                    // status (when this profile happens to be the active one) is a second line below
                    // it rather than replacing it, so the two never blend into one ambiguous string.
                    String configured = autoLockValueVerbose(profile.timeout);
                    CharSequence value;
                    if (active != null && active.id == profile.id) {
                        Long deadline = com.dazewell.gram.privacyprofiles.PrivacyProfilesController.getActiveDeadline();
                        String status = deadline != null
                                ? LocaleController.formatString(R.string.PrivacyProfileActiveUntil, LocaleController.formatDateTime(deadline / 1000, true))
                                : getString(R.string.PrivacyProfileActive);
                        value = configured + "\n" + status;
                    } else {
                        value = configured;
                    }
                    cell.setTextAndValue(profile.name, value, position + 1 != profilesEndRow);
                    cell.setImage(com.dazewell.gram.privacyprofiles.PrivacyProfileIcons.circleDrawable(mContext, profile, 36), getString(R.string.PrivacyProfileIconContentDescription));
                    break;
                }
            }
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull android.view.ViewGroup parent, int viewType) {
            if (viewType == 20) {
                TextDetailCell cell = new TextDetailCell(mContext, resourcesProvider, false, true);
                cell.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
                cell.setLayoutParams(new RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT));
                return new RecyclerListView.Holder(cell);
            }
            return super.onCreateViewHolder(parent, viewType);
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return passcodeSet && (holder.getItemViewType() == 20 || super.isEnabled(holder));
        }

        @Override
        public int getItemViewType(int position) {
            if (position == clearPasscodes2Row) {
                return 1;
            } else if (position == clearPasscodesRow || position == setPanicCodeRow || position == removePanicCodeRow || position == profilesAddRow) {
                return 2;
            } else if (position == showInSettingsRow || position == showNotificationContentWhenLockedRow || position == profilesShowOnTabRow) {
                return 3;
            } else if (position == accountsStartRow || position == profilesHeaderRow) {
                return 4;
            } else if (position == showInSettings2Row || position == accountsEndRow || position == panicCode2Row || position == showNotificationContentWhenLocked2Row || position == profilesFooterRow || position == profilesShowOnTabFooterRow) {
                return 7;
            } else if (position > accountsStartRow && position < accountsEndRow) {
                return 11;
            } else if (position >= profilesStartRow && position < profilesEndRow) {
                return 20;
            }
            return 2;
        }
    }

    private void showBulletin() {
        BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, getString(R.string.PasscodeNeeded), getString(R.string.Settings), () -> {
            presentFragment(new PrivacySettingsActivity());
            AndroidUtilities.scrollToFragmentRow(parentLayout, "passcodeRow");
        }).show();
    }

    /** Verbose form, used only by the profile row (item 6) and the add/edit dialog caption --
     * full sentences, never the fragment-style "in 5 min" the wheel itself shows. */
    private String autoLockValueVerbose(int value) {
        if (value == 0) {
            return getString(R.string.PrivacyProfileLockNever);
        } else if (value == 1) {
            return getString(R.string.PrivacyProfileLockImmediately);
        } else if (value == 60) {
            return getString(R.string.PrivacyProfileLockAfter1Minute);
        } else if (value == 60 * 5) {
            return getString(R.string.PrivacyProfileLockAfter5Minutes);
        } else if (value == 60 * 60) {
            return getString(R.string.PrivacyProfileLockAfter1Hour);
        } else if (value == 60 * 60 * 5) {
            return getString(R.string.PrivacyProfileLockAfter5Hours);
        }
        return LocaleController.formatString(R.string.PrivacyProfileLockAfterTime, AutoLockHelper.duration(value));
    }

    /**
     * Add/edit dialog: a leading round icon button (tap opens the existing folder-icon-grid
     * picker), the name field, then an "Auto-lock" label over the stock short-form picker.
     */
    private void showAddEditProfileDialog(@Nullable com.dazewell.gram.privacyprofiles.PrivacyProfile existing) {
        if (getParentActivity() == null) return;
        Context context = getParentActivity();
        LinearLayout linearLayout = new LinearLayout(context);
        linearLayout.setOrientation(LinearLayout.VERTICAL);
        int pad = AndroidUtilities.dp(17);
        linearLayout.setPadding(pad, AndroidUtilities.dp(20), pad, 0);

        final String[] selectedIcon = {existing != null ? existing.icon : com.dazewell.gram.privacyprofiles.PrivacyProfile.DEFAULT_ICON};
        // A new profile opens on a random swatch rather than always defaulting to the first one.
        // Palette index, not a raw seed: an existing profile's seed is a random long, so it has to
        // be reduced the way AvatarDrawable does rather than with a bare modulo, which would hand
        // back a negative index for roughly half of them.
        final int[] selectedColor = {existing != null
                ? com.dazewell.gram.privacyprofiles.PrivacyProfileColorRow.indexOf(existing.colorSeed)
                : com.dazewell.gram.privacyprofiles.PrivacyProfileColorRow.randomIndex()};
        // A new profile starts on the light row; an existing one opens on the tone it is actually
        // being drawn as (PrivacyProfileColorRow.create clamps it if this theme can't show deep).
        final int[] selectedTone = {existing != null
                ? existing.tone
                : com.dazewell.gram.privacyprofiles.PrivacyProfileColorRow.TONE_LIGHT};
        // Only used to render the live icon-preview button; the profile itself (existing or new)
        // is never mutated directly here -- addProfile/editProfile take the final values explicitly.
        final com.dazewell.gram.privacyprofiles.PrivacyProfile previewSeed = existing != null ? existing
                : new com.dazewell.gram.privacyprofiles.PrivacyProfile(0, "", 0, selectedColor[0], 0, selectedIcon[0]);

        LinearLayout nameRow = new LinearLayout(context);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);

        android.widget.ImageView iconButton = new android.widget.ImageView(context);
        iconButton.setContentDescription(getString(R.string.PrivacyProfileIconContentDescription));
        iconButton.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector), Theme.RIPPLE_MASK_CIRCLE_20DP));
        nameRow.addView(iconButton, LayoutHelper.createLinear(48, 48, 0, 0, 0, 12, 0));
        // One render path for both selections: rendering icon and colour from separate callbacks
        // would let picking a colour and then an icon silently revert the colour.
        final Runnable updatePreview = () -> iconButton.setImageDrawable(
                com.dazewell.gram.privacyprofiles.PrivacyProfileIcons.circleDrawable(context,
                        previewSeed.withIcon(selectedIcon[0]).withColorSeed(selectedColor[0]).withTone(selectedTone[0]), 40));
        updatePreview.run();

        EditTextBoldCursor editText = new EditTextBoldCursor(context);
        editText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 16);
        editText.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        editText.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        editText.setSingleLine(true);
        editText.setMaxLines(1);
        editText.setLines(1);
        editText.setHint(getString(R.string.PrivacyProfileNamePlaceholder));
        editText.setPadding(0, AndroidUtilities.dp(8), 0, AndroidUtilities.dp(8));
        editText.setBackgroundDrawable(Theme.createEditTextDrawable(context, true));
        editText.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(24)});
        if (existing != null) {
            editText.setText(existing.name);
            editText.setSelection(editText.getText().length());
        }
        nameRow.addView(editText, LayoutHelper.createLinear(0, 48, 1f));
        linearLayout.addView(nameRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Kept as a Dialog[] holder (not a local var) so the form's own dismiss listener below can
        // close it too, if the form goes away for some other reason while the grid is still open.
        final Dialog[] iconPickerDialog = {null};
        iconButton.setOnClickListener(v -> iconPickerDialog[0] = tw.nekomimi.nekogram.folder.IconSelectorAlert.show(context,
                com.dazewell.gram.privacyprofiles.PrivacyProfileIcons.pickerKeys(),
                new tw.nekomimi.nekogram.folder.IconSelectorAlert.IconResolver() {
                    @Override
                    public int drawableFor(String key) {
                        return com.dazewell.gram.privacyprofiles.PrivacyProfileIcons.drawableFor(key);
                    }

                    @Override
                    public CharSequence nameFor(String key) {
                        return com.dazewell.gram.privacyprofiles.PrivacyProfileIcons.nameFor(key);
                    }
                }, emoticon -> {
                    selectedIcon[0] = emoticon;
                    updatePreview.run();
                }));

        TextView colorLabel = new TextView(context);
        colorLabel.setText(getString(R.string.PrivacyProfileColorLabel));
        colorLabel.setTextColor(Theme.getColor(Theme.key_dialogTextGray2));
        colorLabel.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 14);
        linearLayout.addView(colorLabel, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 28, 0, 0));
        linearLayout.addView(com.dazewell.gram.privacyprofiles.PrivacyProfileColorRow.create(context, selectedColor, selectedTone, updatePreview),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 0));

        TextView autoLockLabel = new TextView(context);
        autoLockLabel.setText(getString(R.string.PrivacyProfileAutoLockLabel));
        autoLockLabel.setTextColor(Theme.getColor(Theme.key_dialogTextGray2));
        autoLockLabel.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 14);
        linearLayout.addView(autoLockLabel, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 28, 0, 0));

        NumberPicker numberPicker = new NumberPicker(context);
        numberPicker.setMinValue(0);
        numberPicker.setMaxValue(AutoLockHelper.count() - 1);
        numberPicker.setValue(AutoLockHelper.index(existing != null ? existing.timeout : SharedConfig.autoLockIn));
        numberPicker.setFormatter(v -> AutoLockHelper.label(AutoLockHelper.valueAt(v)));
        // Explicit 3 visible rows: the default item count leaves the wheel taller than this
        // dialog needs and pushes the caption below the fold on short screens.
        numberPicker.setItemCount(3);
        linearLayout.addView(numberPicker, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, NumberPicker.DEFAULT_SIZE_PER_COUNT * 3, 0, 4, 0, 0));

        TextView caption = new TextView(context);
        caption.setText(autoLockValueVerbose(AutoLockHelper.valueAt(numberPicker.getValue())));
        caption.setTextColor(Theme.getColor(Theme.key_dialogTextGray2));
        caption.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 13);
        caption.setGravity(Gravity.CENTER);
        linearLayout.addView(caption, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 8));
        // The caption states what the *currently selected* value actually does, so it has to
        // track the wheel rather than describing the control in the abstract.
        numberPicker.setOnValueChangedListener((picker, oldVal, newVal) ->
                caption.setText(autoLockValueVerbose(AutoLockHelper.valueAt(newVal))));

        android.widget.ScrollView scrollView = new android.widget.ScrollView(context);
        scrollView.setFillViewport(true);
        scrollView.addView(linearLayout, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT));

        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(getString(existing == null ? R.string.PrivacyProfileAdd : R.string.PrivacyProfileEdit));
        builder.setView(scrollView);
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.setPositiveButton(getString(R.string.PrivacyProfileSave), (dialog, which) -> {
            String name = editText.getText() != null ? editText.getText().toString() : "";
            int timeout = AutoLockHelper.valueAt(numberPicker.getValue());
            if (existing == null) {
                if (com.dazewell.gram.privacyprofiles.PrivacyProfilesController.getProfileCount() >= com.dazewell.gram.privacyprofiles.PrivacyProfilesController.MAX_PROFILES) {
                    BulletinFactory.of(this).createErrorBulletin(getString(R.string.PrivacyProfileMaxCount)).show();
                    return;
                }
                com.dazewell.gram.privacyprofiles.PrivacyProfile created =
                        com.dazewell.gram.privacyprofiles.PrivacyProfilesController.addProfile(name, timeout, selectedIcon[0], selectedColor[0], selectedTone[0]);
                if (created != null) {
                    showProfileSavedBulletin(created);
                }
            } else {
                // Only update the pinned shortcut's label/icon if the edit actually took (editProfile
                // rejects e.g. an empty trimmed name) -- otherwise the shortcut would drift from the
                // persisted profile. withColorSeed matters here: the shortcut bitmap is re-rendered
                // from this object, so dropping it would leave a pinned shortcut on the old colour.
                if (com.dazewell.gram.privacyprofiles.PrivacyProfilesController.editProfile(existing.id, name, timeout, selectedIcon[0], selectedColor[0], selectedTone[0])) {
                    com.dazewell.gram.privacyprofiles.PrivacyProfileShortcuts.updateLabel(
                            existing.withName(name.trim()).withTimeout(timeout).withIcon(selectedIcon[0]).withColorSeed(selectedColor[0]).withTone(selectedTone[0]));
                }
            }
            updateRows();
            listAdapter.notifyDataSetChanged();
        });
        AlertDialog dialog = builder.create();
        showDialog(dialog, d -> {
            if (iconPickerDialog[0] != null && iconPickerDialog[0].isShowing()) {
                iconPickerDialog[0].dismiss();
            }
        });
        // Save stays dimmed until there's a real name to save. Wired after create() because the
        // button view only exists once the dialog is built.
        View saveButton = dialog.getButton(Dialog.BUTTON_POSITIVE);
        if (saveButton != null) {
            Runnable updateSaveEnabled = () -> {
                boolean enabled = editText.getText() != null && editText.getText().toString().trim().length() > 0;
                saveButton.setEnabled(enabled);
                saveButton.setAlpha(enabled ? 1f : 0.5f);
            };
            updateSaveEnabled.run();
            editText.addTextChangedListener(new android.text.TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {}

                @Override
                public void afterTextChanged(android.text.Editable s) {
                    updateSaveEnabled.run();
                }
            });
        }
    }

    /** First successful profile CREATE: an inline shortcut nudge, not shown on edits. Uses
     * DURATION_LONG explicitly (not the 4-arg overload's text-length heuristic, which would pick
     * DURATION_SHORT for a string this short) since this bulletin's only purpose is its action button. */
    private void showProfileSavedBulletin(com.dazewell.gram.privacyprofiles.PrivacyProfile profile) {
        BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, getString(R.string.PrivacyProfileSavedBulletin), getString(R.string.PrivacyProfileAddToHomeScreen), org.telegram.ui.Components.Bulletin.DURATION_LONG, () -> requestPinWithFallback(profile)).show();
    }

    /** Shared by both "Add to home screen" entry points (the saved-bulletin action and the
     * per-profile action menu) so an unsupported launcher is never a silent no-op in either place. */
    private void requestPinWithFallback(com.dazewell.gram.privacyprofiles.PrivacyProfile profile) {
        if (!com.dazewell.gram.privacyprofiles.PrivacyProfileShortcuts.requestPin(profile)) {
            BulletinFactory.of(this).createErrorBulletin(getString(R.string.PrivacyProfileShortcutsUnsupported)).show();
        }
    }

    private void refreshProfileRows() {
        updateRows();
        if (listAdapter != null) {
            listAdapter.notifyDataSetChanged();
        }
    }

    private void showProfileActions(com.dazewell.gram.privacyprofiles.PrivacyProfile profile, View anchor) {
        if (getParentActivity() == null) return;
        com.dazewell.gram.privacyprofiles.PrivacyProfile active = com.dazewell.gram.privacyprofiles.PrivacyProfilesController.getActiveProfile();
        boolean isActive = active != null && active.id == profile.id;
        boolean isTimed = isActive && com.dazewell.gram.privacyprofiles.PrivacyProfilesController.getActiveDeadline() != null;

        ItemOptions o = ItemOptions.makeOptions(this, anchor);
        if (!isActive) {
            o.add(R.drawable.msg_permissions, getString(R.string.PrivacyProfileTurnOn), () -> {
                com.dazewell.gram.privacyprofiles.PrivacyProfilesController.activate(profile.id, com.dazewell.gram.privacyprofiles.PrivacyProfilesController.ActivationMode.NOW, 0);
                refreshProfileRows();
            });
        } else {
            o.add(R.drawable.msg_permissions, getString(R.string.PrivacyProfileTurnOff), () -> {
                com.dazewell.gram.privacyprofiles.PrivacyProfilesController.deactivate();
                refreshProfileRows();
            });
            if (isTimed) {
                o.add(R.drawable.msg_mute_period, getString(R.string.PrivacyProfileCancelTimer), () -> {
                    com.dazewell.gram.privacyprofiles.PrivacyProfilesController.cancelTimer();
                    refreshProfileRows();
                });
            }
        }
        // Every timed activation -- duration or deadline -- now lives behind one sheet, so this
        // single row replaces the preset/custom/until rows that used to sit here. Reachable on an
        // active profile too, matching what the quick-switch row's clock already allowed.
        o.add(R.drawable.msg_mute_period, getString(R.string.PrivacyProfileSetTimer), () ->
            com.dazewell.gram.privacyprofiles.PrivacyProfileDurationSheet.show(this, profile, this::refreshProfileRows));
        o.addGap();
        o.add(R.drawable.msg_edit, getString(R.string.Edit), () -> showAddEditProfileDialog(profile));
        o.add(R.drawable.msg_home, getString(R.string.PrivacyProfileAddToHomeScreen), () -> requestPinWithFallback(profile));
        o.add(R.drawable.msg_delete, getString(R.string.PrivacyProfileDelete), true, () -> {
            AlertDialog alertDialog = new AlertDialog.Builder(getParentActivity())
                    .setTitle(getString(R.string.PrivacyProfileDeleteConfirmTitle))
                    .setMessage(getString(R.string.PrivacyProfileDeleteConfirmMessage))
                    .setNegativeButton(getString(R.string.Cancel), null)
                    .setPositiveButton(getString(R.string.PrivacyProfileDelete), (dialog, which) -> {
                        com.dazewell.gram.privacyprofiles.PrivacyProfilesController.deleteProfile(profile.id);
                        refreshProfileRows();
                    }).create();
            showDialog(alertDialog);
            ((TextView) alertDialog.getButton(Dialog.BUTTON_POSITIVE)).setTextColor(Theme.getColor(Theme.key_dialogTextRed));
        });
        o.show();
    }
}
