package com.dazewell.gram.selfdestruct;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatDateTime;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.dazewell.gram.chatlock.LockedChatDialogs;
import com.dazewell.gram.hidelastmessage.HideLastMessageDialog;
import com.dazewell.gram.privacyprofiles.PrivacyProfileDurationSheet;
import com.dazewell.gram.ui.CollapsibleFrame;
import com.dazewell.gram.ui.DelaySliderView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.SectionsScrollView;

import java.util.ArrayList;

import tw.nekomimi.nekogram.helpers.PopupHelper;

/** Arms, changes and disarms a message. Nothing applies until Arm or Save is pressed. */
public final class SelfDestructSheet {

    private static final int DEFAULT_SIDE = 800;

    private final ChatActivity fragment;
    private final Context context;
    private final Theme.ResourcesProvider rp;
    private final int account;
    private final int generation;
    private final MessageObject message;
    private final MessageObject.GroupedMessages group;
    private final Utilities.Callback<Utilities.CallbackReturn<MessageObject, Boolean>> onChanged;
    /** armed when the sheet opened, or null */
    private final SelfDestructEntry armed;
    private final boolean canReplace;
    private final boolean media;

    private boolean onReaction;
    private boolean onReply;
    /** epoch millis, 0 for no timeout */
    private long deadlineMs;
    private boolean untilMode;
    /** {@link #deadlineMs} of a message that was armed already, 0 for none */
    private long armedDeadlineMs;
    /** the timeout as it was picked on the For tab, 0 if it wasn't; kept while the timeout is off, to pick it again */
    private long durationMs;
    private int delay;
    private boolean replace;
    private String text;

    private BottomSheet sheet;

    private SelfDestructSheet(ChatActivity fragment, MessageObject message, MessageObject.GroupedMessages group, Utilities.Callback<Utilities.CallbackReturn<MessageObject, Boolean>> onChanged) {
        this.fragment = fragment;
        this.context = fragment.getParentActivity();
        this.rp = fragment.getResourceProvider();
        this.account = message.currentAccount;
        this.generation = SelfDestructStore.generation(account);
        this.message = message;
        this.group = group;
        this.onChanged = onChanged;
        this.armed = SelfDestructController.find(message);
        this.canReplace = canReplace(message, group);
        this.media = isReplaceableMedia(message);
        this.text = getString(R.string.SelfDestructPresetFire);
        if (armed != null) {
            onReaction = armed.onReaction;
            onReply = armed.onReply;
            delay = armed.delay;
            replace = armed.replace && canReplace;
            if (armed.replace) text = armed.text;
            if (armed.deadline > 0) deadlineMs = System.currentTimeMillis() + (armed.deadline - SelfDestructController.now(account)) * 1000L;
            armedDeadlineMs = deadlineMs;
            untilMode = true;
        } else {
            SelfDestructSetup last = SelfDestructStore.lastSetup(account);
            onReaction = last.onReaction;
            onReply = last.onReply;
            delay = last.delay;
            durationMs = last.durationMs;
            untilMode = durationMs <= 0;
            deadlineMs = last.deadlineMs(System.currentTimeMillis());
            replace = last.replace && canReplace;
            // no caption is fine under a photo, but a message can't be left without any text
            if (last.text != null && (media || !last.text.isEmpty())) text = last.text;
        }
    }

    /** Own messages that are on the server, in private chats and groups. */
    public static boolean canArm(MessageObject message) {
        if (message == null || message.messageOwner == null || !message.isOutOwner() || message.getId() <= 0 || !message.isSent()
                || message.scheduled || message.isQuickReply() || message.isEphemeral() || message.isAyuDeleted()
                || message.messageOwner instanceof TLRPC.TL_messageService) return false;
        long dialogId = message.getDialogId();
        MessagesController controller = MessagesController.getInstance(message.currentAccount);
        TLRPC.Chat chat = null;
        if (DialogObject.isUserDialog(dialogId)) {
            if (dialogId == UserConfig.getInstance(message.currentAccount).getClientUserId() || UserObject.isReplyUser(dialogId)) return false;
        } else if (DialogObject.isChatDialog(dialogId)) {
            chat = controller.getChat(-dialogId);
            if (chat == null || chat.deactivated || ChatObject.isChannelAndNotMegaGroup(chat) || ChatObject.isMonoForum(chat)) return false;
        } else {
            return false;
        }
        return message.canDeleteMessage(false, chat);
    }

    private static boolean isReplaceableMedia(MessageObject message) {
        TLRPC.MessageMedia media = MessageObject.getMedia(message.messageOwner);
        return media instanceof TLRPC.TL_messageMediaPhoto || media instanceof TLRPC.TL_messageMediaDocument;
    }

    private static boolean canReplace(MessageObject message, MessageObject.GroupedMessages group) {
        if (group != null && group.messages.size() > 1 || message.messageOwner.grouped_id != 0 || message.messageOwner.rich_message != null) return false;
        long dialogId = message.getDialogId();
        TLRPC.Chat chat = dialogId < 0 ? MessagesController.getInstance(message.currentAccount).getChat(-dialogId) : null;
        if (!message.canEditMessage(chat)) return false;
        TLRPC.MessageMedia media = MessageObject.getMedia(message.messageOwner);
        if (isReplaceableMedia(message)) return message.canEditMedia();
        return media == null || media instanceof TLRPC.TL_messageMediaEmpty || media instanceof TLRPC.TL_messageMediaWebPage;
    }

    /** {@code onChanged} lays out again the messages its test accepts. */
    public static void show(ChatActivity fragment, MessageObject message, MessageObject.GroupedMessages group, Utilities.Callback<Utilities.CallbackReturn<MessageObject, Boolean>> onChanged) {
        if (fragment == null || fragment.getParentActivity() == null || !canArm(message)) return;
        new SelfDestructSheet(fragment, message, group, onChanged).show();
    }

    private void show() {
        LinearLayout content = new SectionsScrollView.SectionsLinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);

        TextView title = new TextView(context);
        title.setText(getString(R.string.SelfDestruct));
        title.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, rp));
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        title.setTypeface(AndroidUtilities.bold());
        title.setTag(RecyclerListView.TAG_NOT_SECTION);
        content.addView(title, LayoutHelper.createLinearRelatively(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.START | Gravity.TOP, 22, 12, 22, 4));

        addHeader(content, R.string.SelfDestructWhen);
        // Texts are set once: that setter snaps the switch, while setChecked slides it.
        TextCheckCell reactionCell = addSwitch(content);
        reactionCell.setTextAndCheck(getString(R.string.SelfDestructOnReaction), onReaction, true);
        TextCheckCell replyCell = addSwitch(content);
        replyCell.setTextAndValueAndCheck(getString(R.string.SelfDestructOnReply), getString(R.string.SelfDestructOnReplyInfo), onReply, true, true);
        TextCheckCell timeCell = addSwitch(content);
        timeCell.setTextAndCheck(getString(R.string.SelfDestructOnTime), deadlineMs > 0, true);
        TextSettingsCell deadlineCell = newRow();
        CollapsibleFrame deadlineFrame = addFolded(content, deadlineCell);

        addHeader(content, R.string.SelfDestructThen);
        DelaySliderView delaySlider = new DelaySliderView(context, getString(R.string.SelfDestructDelay), delay, null, rp);
        CollapsibleFrame delayFrame = addFolded(content, delaySlider);
        TextSettingsCell actionCell = newRow();
        content.addView(actionCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        TextSettingsCell textCell = newRow();
        CollapsibleFrame textFrame = addFolded(content, textCell);
        CollapsibleFrame limitFrame = addFolded(content, newInfo(R.string.SelfDestructReplaceLimit));
        limitFrame.setTag(RecyclerListView.TAG_NOT_SECTION);
        if (!canReplace) addInfo(content, R.string.SelfDestructDeleteOnly);
        addInfo(content, R.string.SelfDestructInfo);

        Runnable refresh = () -> {
            reactionCell.setChecked(onReaction);
            replyCell.setChecked(onReply);
            timeCell.setChecked(deadlineMs > 0);
            // the time stays readable while its row folds away
            if (deadlineMs > 0) deadlineCell.setTextAndValue(getString(R.string.SelfDestructTime), formatDateTime(deadlineMs / 1000, true), false);
            deadlineFrame.setExpanded(deadlineMs > 0, true);
            // a time is exact
            delayFrame.setExpanded(onReaction || onReply, true);
            actionCell.setTextAndValue(getString(R.string.SelfDestructAction), getString(replace ? R.string.SelfDestructReplace : R.string.SelfDestructDelete), replace);
            textCell.setTextAndValue(getString(media ? R.string.SelfDestructCaption : R.string.SelfDestructText),
                    TextUtils.isEmpty(text) ? getString(R.string.SelfDestructNoCaption) : text, false);
            textFrame.setExpanded(replace, true);
            limitFrame.setExpanded(replace, true);
        };

        reactionCell.setOnClickListener(v -> {
            onReaction = !onReaction;
            refresh.run();
        });
        replyCell.setOnClickListener(v -> {
            onReply = !onReply;
            refresh.run();
        });
        timeCell.setOnClickListener(v -> {
            if (deadlineMs > 0) {
                deadlineMs = 0;
                refresh.run();
            } else {
                // turns on once a time is picked
                pickTime(refresh);
            }
        });
        deadlineCell.setOnClickListener(v -> {
            if (deadlineMs > 0) pickTime(refresh);
        });
        actionCell.setEnabled(canReplace);
        actionCell.setOnClickListener(v -> pickAction(refresh));
        textCell.setOnClickListener(v -> {
            if (replace) pickText(refresh);
        });
        refresh.run();

        TextView arm = new TextView(context);
        arm.setText(getString(armed != null ? R.string.Save : R.string.SelfDestructArm));
        arm.setGravity(Gravity.CENTER);
        arm.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        arm.setTypeface(AndroidUtilities.bold());
        arm.setTextColor(Theme.getColor(Theme.key_featuredStickers_buttonText, rp));
        arm.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(8), Theme.getColor(Theme.key_featuredStickers_addButton, rp),
                Theme.getColor(Theme.key_featuredStickers_addButtonPressed, rp)));
        arm.setTag(RecyclerListView.TAG_NOT_SECTION);
        arm.setOnClickListener(v -> {
            delay = delaySlider.getSeconds();
            arm();
        });
        content.addView(arm, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 16, 8, 16, armed != null ? 0 : 16));

        if (armed != null) {
            TextView disarm = new TextView(context);
            disarm.setText(getString(R.string.SelfDestructDisarm));
            disarm.setGravity(Gravity.CENTER);
            disarm.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            disarm.setTypeface(AndroidUtilities.bold());
            disarm.setTextColor(Theme.getColor(Theme.key_text_RedBold, rp));
            disarm.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_dialogButtonSelector, rp), 2));
            disarm.setTag(RecyclerListView.TAG_NOT_SECTION);
            disarm.setOnClickListener(v -> {
                // whatever is armed by now: it may have been set up again from another screen
                SelfDestructEntry entry = SelfDestructController.find(message);
                if (entry != null) SelfDestructController.disarm(account, entry);
                done(R.raw.fire_off, R.string.SelfDestructDisarmed);
            });
            content.addView(disarm, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 16, 4, 16, 8));
        }

        SectionsScrollView scrollView = new SectionsScrollView(context, content, rp, true);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.addView(content, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.addView(scrollView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        BottomSheet.Builder builder = new BottomSheet.Builder(context, false, rp);
        builder.setCustomView(wrapper);
        sheet = builder.create();
        int gray = Theme.getColor(Theme.key_windowBackgroundGray, rp);
        sheet.setBackgroundColor(gray);
        sheet.fixNavigationBar(gray);
        fragment.showDialog(sheet);
    }

    // --- choices ---

    private void pickTime(Runnable refresh) {
        LockedChatDialogs.track(PrivacyProfileDurationSheet.show(fragment, new PrivacyProfileDurationSheet.Host() {
            @Override
            public Long deadline() {
                return deadlineMs > System.currentTimeMillis() ? deadlineMs : null;
            }

            @Override
            public boolean untilMode() {
                return untilMode;
            }

            @Override
            public long lastDurationMs() {
                return durationMs > 0 ? durationMs : -1;
            }

            @Override
            public String title() {
                return getString(R.string.SelfDestructOnTime);
            }

            @Override
            public String forButton(String duration) {
                return formatString(R.string.SelfDestructSetFor, duration);
            }

            @Override
            public String untilButton(String date) {
                return formatString(R.string.SelfDestructSetUntil, date);
            }

            @Override
            public boolean pick(boolean until, boolean preset, long millis) {
                untilMode = until;
                durationMs = until ? 0 : millis;
                deadlineMs = until ? millis : System.currentTimeMillis() + millis;
                refresh.run();
                return true;
            }
        }));
    }

    private void pickAction(Runnable refresh) {
        ArrayList<String> titles = new ArrayList<>();
        ArrayList<String> infos = new ArrayList<>();
        titles.add(getString(R.string.SelfDestructDelete));
        infos.add(getString(R.string.SelfDestructDeleteInfo));
        titles.add(getString(R.string.SelfDestructReplace));
        infos.add(getString(media ? R.string.SelfDestructReplaceMediaInfo : R.string.SelfDestructReplaceTextInfo));
        LockedChatDialogs.track(PopupHelper.show(getString(R.string.SelfDestructThen), titles, infos, replace ? 1 : 0, context, which -> {
            replace = which == 1;
            refresh.run();
        }, rp));
    }

    private void pickText(Runnable refresh) {
        ArrayList<String> options = new ArrayList<>();
        options.add(getString(R.string.SelfDestructPresetFire));
        options.add(getString(R.string.SelfDestructPresetRemoved));
        options.add(getString(R.string.SelfDestructPresetDots));
        if (media) options.add(getString(R.string.SelfDestructNoCaption));
        final int custom = options.size();
        options.add(getString(R.string.SelfDestructCustom));
        int checked = media && TextUtils.isEmpty(text) ? custom - 1 : options.subList(0, 3).indexOf(text);
        String title = getString(media ? R.string.SelfDestructCaption : R.string.SelfDestructText);
        LockedChatDialogs.track(PopupHelper.show(options, title, checked < 0 ? custom : checked, context, which -> {
            if (which == custom) {
                HideLastMessageDialog.showTextEditor(fragment, title, title, checked < 0 ? text : "", value -> {
                    String trimmed = value.trim();
                    // a message can't be left without any text
                    if (trimmed.isEmpty() && !media) return;
                    text = trimmed;
                    refresh.run();
                });
                return;
            }
            text = which < 3 ? options.get(which) : "";
            refresh.run();
        }, rp));
    }

    // --- applying ---

    private void arm() {
        if (!onReaction && !onReply && deadlineMs <= 0) {
            error(R.string.SelfDestructNeedsCondition);
            return;
        }
        long left = deadlineMs - System.currentTimeMillis();
        if (deadlineMs > 0 && left <= 0) {
            error(R.string.SelfDestructTimePassed);
            return;
        }
        // it may have gone off while the sheet was open
        if (armed != null && !SelfDestructStore.holds(account, armed) || armed != null && armed.fired) {
            sheet.dismiss();
            return;
        }
        SelfDestructEntry entry = new SelfDestructEntry();
        entry.dialogId = message.getDialogId();
        entry.channel = entry.dialogId < 0 && ChatObject.isChannel(MessagesController.getInstance(account).getChat(-entry.dialogId));
        if (group != null && group.messages.size() > 1) {
            for (int i = 0; i < group.messages.size(); i++) entry.ids.add(group.messages.get(i).getId());
        } else {
            entry.ids.add(message.getId());
        }
        entry.onReaction = onReaction;
        entry.onReply = onReply;
        entry.delay = onReaction || onReply ? delay : 0;
        entry.deadline = deadlineMs > 0 ? SelfDestructController.now(account) + (int) (left / 1000) : 0;
        entry.replace = replace;
        if (replace) {
            entry.text = text;
            if (media) {
                TLRPC.PhotoSize size = FileLoader.getClosestPhotoSizeWithSize(message.photoThumbs, DEFAULT_SIDE);
                entry.width = size != null && size.w > 0 ? size.w : DEFAULT_SIDE;
                entry.height = size != null && size.h > 0 ? size.h : DEFAULT_SIDE * 3 / 4;
            }
        }
        if (SelfDestructController.arm(account, generation, entry)) {
            remember();
            done(R.raw.fire_on, R.string.SelfDestructArmed);
        } else {
            sheet.dismiss();
        }
    }

    /** For the next message. A choice this message didn't offer stays as it was. */
    private void remember() {
        SelfDestructSetup last = SelfDestructStore.lastSetup(account);
        last.onReaction = onReaction;
        last.onReply = onReply;
        if (onReaction || onReply) last.delay = delay;
        // what an armed message has left of its time isn't what was picked for it
        if (deadlineMs == 0 || deadlineMs != armedDeadlineMs) {
            last.durationMs = deadlineMs > 0 && !untilMode ? durationMs : 0;
            last.untilMs = deadlineMs > 0 && untilMode ? deadlineMs : 0;
        }
        if (canReplace) last.replace = replace;
        if (replace) last.text = text;
        SelfDestructStore.putLastSetup(account, generation, last);
    }

    private void done(int icon, int text) {
        sheet.dismiss();
        long album = message.messageOwner.grouped_id;
        onChanged.run(m -> m != null && m.getDialogId() == message.getDialogId()
                && (m.getId() == message.getId() || album != 0 && m.messageOwner != null && m.messageOwner.grouped_id == album));
        BulletinFactory.of(fragment).createSimpleBulletin(icon, getString(text)).show();
    }

    private void error(int text) {
        BulletinFactory.of(sheet.container, rp).createErrorBulletin(getString(text)).show();
    }

    // --- rows ---

    private void addHeader(LinearLayout content, int text) {
        HeaderCell header = new HeaderCell(context, rp);
        header.setText(getString(text));
        header.setTag(RecyclerListView.TAG_NOT_SECTION);
        content.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private TextCheckCell addSwitch(LinearLayout content) {
        TextCheckCell cell = new TextCheckCell(context, 21, true, rp);
        cell.setBackground(Theme.getSelectorDrawable(false, rp));
        content.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return cell;
    }

    private TextSettingsCell newRow() {
        TextSettingsCell cell = new TextSettingsCell(context, 21, rp);
        cell.setBackground(Theme.getSelectorDrawable(false, rp));
        return cell;
    }

    private TextInfoPrivacyCell newInfo(int text) {
        TextInfoPrivacyCell cell = new TextInfoPrivacyCell(context, 21, rp);
        cell.setText(getString(text));
        return cell;
    }

    private void addInfo(LinearLayout content, int text) {
        content.addView(newInfo(text), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    /** A row that belongs to the one above it: it unfolds there instead of popping in and making the sheet jump. */
    private CollapsibleFrame addFolded(LinearLayout content, View row) {
        CollapsibleFrame frame = new CollapsibleFrame(context, row);
        content.addView(frame, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return frame;
    }
}
