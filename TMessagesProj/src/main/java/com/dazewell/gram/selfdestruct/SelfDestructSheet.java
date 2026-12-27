package com.dazewell.gram.selfdestruct;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatDateTime;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Point;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.dazewell.gram.chatlock.ChatLockController;
import com.dazewell.gram.chatlock.LockedChatDialogs;
import com.dazewell.gram.hidelastmessage.HideLastMessageDialog;
import com.dazewell.gram.privacyprofiles.PrivacyProfileDurationSheet;
import com.dazewell.gram.ui.CollapsibleFrame;
import com.dazewell.gram.ui.DelaySliderView;
import com.radolyn.ayugram.messages.AyuSavePreferences;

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
    /** of the screen, for the options. The buttons come on top */
    private static final float MAX_HEIGHT = 0.6f;
    private static final String BOMB = "\uD83D\uDCA3";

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
    /** the message the signature goes into, or null when it can't be edited */
    private final MessageObject signable;
    /** a supergroup deletes for everyone, always */
    private final boolean channel;

    private boolean onReaction;
    private boolean onReply;
    /** epoch millis, 0 for no timeout */
    private long deadlineMs;
    private boolean untilMode;
    /** the timeout as it was picked on the For tab, 0 if it wasn't; kept while the timeout is off, to pick it again */
    private long durationMs;
    private int delay;
    private boolean replace;
    private boolean forAll = true;
    private boolean sign;
    private String signature = BOMB;
    private String text;
    /** the remembered text doesn't fit this message, and nothing was picked instead */
    private boolean textSubstituted;
    /** the options below the main ones are unfolded */
    private boolean more;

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
        this.signable = signable(message, group);
        long dialogId = message.getDialogId();
        this.channel = dialogId < 0 && ChatObject.isChannel(MessagesController.getInstance(account).getChat(-dialogId));
        this.text = getString(R.string.SelfDestructPresetFire);
        if (armed != null) {
            onReaction = armed.onReaction;
            onReply = armed.onReply;
            delay = armed.delay;
            replace = armed.replace && canReplace;
            if (armed.replace) text = armed.text;
            forAll = armed.forAll;
            sign = !armed.signature.isEmpty();
            if (sign) signature = armed.signature;
            if (armed.deadline > 0) deadlineMs = System.currentTimeMillis() + (armed.deadline - SelfDestructController.now(account)) * 1000L;
            durationMs = armed.durationMs;
            untilMode = durationMs <= 0;
        } else {
            SelfDestructSetup last = SelfDestructStore.lastSetup(account);
            onReaction = last.onReaction;
            onReply = last.onReply;
            delay = last.delay;
            durationMs = last.durationMs;
            untilMode = durationMs <= 0;
            deadlineMs = last.deadlineMs(System.currentTimeMillis());
            // only a date was set, and it has passed
            if (!onReaction && !onReply && deadlineMs <= 0) onReaction = onReply = true;
            replace = last.replace && canReplace;
            forAll = last.forAll || channel;
            sign = last.sign;
            if (!TextUtils.isEmpty(last.signature)) signature = last.signature;
            // no caption is fine under a photo, but a message can't be left without any text
            textSubstituted = !media && last.text != null && last.text.isEmpty();
            if (last.text != null && !textSubstituted) text = last.text;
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

    /** Of an album the message with the caption, so that it stays the only one with a text. */
    private static MessageObject signable(MessageObject message, MessageObject.GroupedMessages group) {
        MessageObject target = message;
        if (group != null && group.messages.size() > 1) {
            target = group.messages.get(0);
            for (int i = 0; i < group.messages.size(); i++) {
                if (!TextUtils.isEmpty(group.messages.get(i).messageOwner.message)) {
                    target = group.messages.get(i);
                    break;
                }
            }
        } else if (message.messageOwner.grouped_id != 0) {
            return null;
        }
        if (target.messageOwner.rich_message != null) return null;
        long dialogId = target.getDialogId();
        if (!target.canEditMessage(dialogId < 0 ? MessagesController.getInstance(target.currentAccount).getChat(-dialogId) : null)) return null;
        TLRPC.MessageMedia media = MessageObject.getMedia(target.messageOwner);
        return isReplaceableMedia(target) || media == null || media instanceof TLRPC.TL_messageMediaEmpty || media instanceof TLRPC.TL_messageMediaWebPage ? target : null;
    }

    /** Whoever keeps the message would keep a line that says it goes away. */
    private boolean offersSignature() {
        return signable != null && (replace || forAll);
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
        replyCell.setTextAndCheck(getString(R.string.SelfDestructOnReply), onReply, true);
        TextCheckCell timeCell = addSwitch(content);
        timeCell.setTextAndCheck(getString(R.string.SelfDestructOnTime), deadlineMs > 0, true);
        TextSettingsCell deadlineCell = newRow();
        CollapsibleFrame deadlineFrame = addFolded(content, deadlineCell);

        addHeader(content, R.string.SelfDestructThen);
        TextSettingsCell actionCell = newRow();
        content.addView(actionCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        TextSettingsCell textCell = newRow();
        CollapsibleFrame textFrame = addFolded(content, textCell);
        TextCheckCell bothCell = newSwitch();
        bothCell.setTextAndCheck(getString(message.getDialogId() > 0 ? R.string.SelfDestructForBoth : R.string.SelfDestructDelete), forAll, true);
        CollapsibleFrame bothFrame = addFolded(content, bothCell);
        TextSettingsCell moreCell = newRow();
        CollapsibleFrame moreFrame = addFolded(content, moreCell);
        DelaySliderView delaySlider = new DelaySliderView(context, getString(R.string.SelfDestructDelay), delay, null, rp);
        CollapsibleFrame delayFrame = addFolded(content, delaySlider);
        TextCheckCell signCell = newSwitch();
        signCell.setTextAndValueAndCheck(getString(R.string.SelfDestructSign), getString(R.string.SelfDestructSignInfo), sign, true, true);
        CollapsibleFrame signFrame = addFolded(content, signCell);
        TextSettingsCell signatureCell = newRow();
        CollapsibleFrame signatureFrame = addFolded(content, signatureCell);
        CollapsibleFrame deleteOnlyFrame = addFoldedInfo(content, R.string.SelfDestructDeleteOnly);
        CollapsibleFrame limitFrame = addFoldedInfo(content, R.string.SelfDestructReplaceLimit);
        CollapsibleFrame infoFrame = addFoldedInfo(content, R.string.SelfDestructInfo);

        Runnable refresh = () -> {
            reactionCell.setChecked(onReaction);
            replyCell.setChecked(onReply);
            timeCell.setChecked(deadlineMs > 0);
            // the time stays readable while its row folds away
            if (deadlineMs > 0) deadlineCell.setTextAndValue(getString(R.string.SelfDestructTime), formatDateTime(deadlineMs / 1000, true), false);
            deadlineFrame.setExpanded(deadlineMs > 0, true);
            // a time is exact
            delayFrame.setExpanded(more && (onReaction || onReply), true);
            actionCell.setTextAndValue(getString(R.string.SelfDestructAction), getString(replace ? R.string.SelfDestructReplace : deleteTitle()), true);
            textCell.setTextAndValue(getString(media ? R.string.SelfDestructCaption : R.string.SelfDestructText),
                    TextUtils.isEmpty(text) ? getString(R.string.SelfDestructNoCaption) : text, true);
            textFrame.setExpanded(replace, true);
            limitFrame.setExpanded(more && replace, true);
            deleteOnlyFrame.setExpanded(more && !canReplace, true);
            infoFrame.setExpanded(more, true);
            bothCell.setChecked(forAll);
            bothFrame.setExpanded(!replace && !channel, true);
            boolean offersSignature = offersSignature();
            signCell.setChecked(sign);
            signFrame.setExpanded(more && offersSignature, true);
            signatureCell.setTextAndValue(getString(R.string.SelfDestructSignature), signature, false);
            signatureFrame.setExpanded(more && offersSignature && sign, true);
            if (!more) {
                // what is set there has to be seen before arming
                ArrayList<String> set = new ArrayList<>();
                if ((onReaction || onReply) && delay > 0) set.add(DelaySliderView.label(delay));
                if (offersSignature && sign) set.add(signature);
                moreCell.setTextAndValue(getString(R.string.AccDescrMoreOptions), set.isEmpty() ? null : TextUtils.join(" · ", set), false);
            }
            moreFrame.setExpanded(!more, true);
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
        moreCell.setOnClickListener(v -> {
            if (more) return;
            more = true;
            refresh.run();
        });
        bothCell.setOnClickListener(v -> {
            if (replace) return;
            forAll = !forAll;
            refresh.run();
        });
        signCell.setOnClickListener(v -> {
            if (!offersSignature()) return;
            sign = !sign;
            refresh.run();
        });
        signatureCell.setOnClickListener(v -> {
            if (sign && offersSignature()) pickSignature(refresh);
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
        arm.setOnClickListener(v -> {
            delay = delaySlider.getSeconds();
            arm();
        });
        LinearLayout buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.VERTICAL);
        buttons.addView(arm, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 16, 8, 16, armed != null ? 0 : 16));

        if (armed != null) {
            TextView disarm = new TextView(context);
            disarm.setText(getString(R.string.SelfDestructDisarm));
            disarm.setGravity(Gravity.CENTER);
            disarm.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            disarm.setTypeface(AndroidUtilities.bold());
            disarm.setTextColor(Theme.getColor(Theme.key_text_RedBold, rp));
            disarm.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_dialogButtonSelector, rp), 2));
            disarm.setOnClickListener(v -> {
                // whatever is armed by now: it may have been set up again from another screen
                SelfDestructEntry entry = SelfDestructController.find(message);
                if (entry != null) SelfDestructController.disarm(account, entry);
                done(R.raw.fire_off, R.string.SelfDestructDisarmed);
            });
            buttons.addView(disarm, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 16, 4, 16, 8));
        }

        SectionsScrollView scrollView = new SectionsScrollView(context, content, rp, true) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                Point screen = AndroidUtilities.displaySize;
                int height = MeasureSpec.getSize(heightMeasureSpec);
                // the chat stays in sight above the sheet; on its side a phone has no room to spare
                int limit = screen.y > screen.x ? (int) (screen.y * MAX_HEIGHT) : height;
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(
                        MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED ? limit : Math.min(height, limit), MeasureSpec.AT_MOST));
            }

            @Override
            public boolean dispatchTouchEvent(MotionEvent ev) {
                // or a drag back to the top would pull the sheet down
                if (ev.getAction() == MotionEvent.ACTION_DOWN && canScrollVertically(-1)) getParent().requestDisallowInterceptTouchEvent(true);
                return super.dispatchTouchEvent(ev);
            }
        };
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.addView(content, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        // the weight only shrinks it, when the buttons need the room
        wrapper.addView(scrollView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 1f));
        wrapper.addView(buttons, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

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
        titles.add(getString(deleteTitle()));
        infos.add(getString(forAll && AyuSavePreferences.saveDeletedMessageFor(account, message.getDialogId(), message)
                ? R.string.SelfDestructDeleteKeptInfo : R.string.SelfDestructDeleteInfo));
        titles.add(getString(R.string.SelfDestructReplace));
        infos.add(getString(media ? R.string.SelfDestructReplaceMediaInfo : R.string.SelfDestructReplaceTextInfo));
        LockedChatDialogs.track(PopupHelper.show(getString(R.string.SelfDestructThen), titles, infos, replace ? 1 : 0, context, which -> {
            replace = which == 1;
            refresh.run();
        }, rp));
    }

    private int deleteTitle() {
        return channel ? R.string.SelfDestructDelete : R.string.Delete;
    }

    private void pickSignature(Runnable refresh) {
        ArrayList<String> options = new ArrayList<>();
        options.add(BOMB);
        options.add(getString(R.string.SelfDestructSignaturePreset));
        final int custom = options.size();
        options.add(getString(R.string.SelfDestructCustom));
        int checked = options.subList(0, custom).indexOf(signature);
        String title = getString(R.string.SelfDestructSignature);
        LockedChatDialogs.track(PopupHelper.show(options, title, checked < 0 ? custom : checked, context, which -> {
            if (which == custom) {
                HideLastMessageDialog.showTextEditor(fragment, title, title, checked < 0 ? signature : "", value -> {
                    if (value.trim().isEmpty()) return;
                    signature = value.trim();
                    refresh.run();
                });
                return;
            }
            signature = options.get(which);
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
                    textSubstituted = false;
                    refresh.run();
                });
                return;
            }
            text = which < 3 ? options.get(which) : "";
            textSubstituted = false;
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
        entry.channel = channel;
        if (group != null && group.messages.size() > 1) {
            for (int i = 0; i < group.messages.size(); i++) entry.ids.add(group.messages.get(i).getId());
        } else {
            entry.ids.add(message.getId());
        }
        entry.onReaction = onReaction;
        entry.onReply = onReply;
        entry.delay = onReaction || onReply ? delay : 0;
        entry.deadline = deadlineMs > 0 ? SelfDestructController.now(account) + (int) (left / 1000) : 0;
        entry.durationMs = deadlineMs > 0 && !untilMode ? durationMs : 0;
        entry.replace = replace;
        entry.forAll = replace || forAll || channel;
        if (signable != null) {
            entry.signature = sign && offersSignature() ? signature : "";
            entry.signedId = signable.getId();
        } else if (armed != null) {
            // too late to change
            entry.signature = armed.signature;
            entry.signedId = armed.signedId;
        }
        if (replace) {
            entry.text = text;
            if (media) {
                TLRPC.PhotoSize size = FileLoader.getClosestPhotoSizeWithSize(message.photoThumbs, DEFAULT_SIDE);
                entry.width = size != null && size.w > 0 ? size.w : DEFAULT_SIDE;
                entry.height = size != null && size.h > 0 ? size.h : DEFAULT_SIDE * 3 / 4;
            }
        }
        if (SelfDestructController.arm(account, generation, entry)) {
            SelfDestructSetup last = SelfDestructStore.lastSetup(account);
            String lastText = last.text;
            last.take(entry, deadlineMs, canReplace, signable != null, ChatLockController.isFlagged(account, entry.dialogId));
            if (textSubstituted) last.text = lastText;
            SelfDestructStore.putLastSetup(account, generation, last);
            done(R.raw.fire_on, R.string.SelfDestructArmed);
        } else {
            sheet.dismiss();
        }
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

    private TextCheckCell newSwitch() {
        TextCheckCell cell = new TextCheckCell(context, 21, true, rp);
        cell.setBackground(Theme.getSelectorDrawable(false, rp));
        return cell;
    }

    private TextCheckCell addSwitch(LinearLayout content) {
        TextCheckCell cell = newSwitch();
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

    private CollapsibleFrame addFoldedInfo(LinearLayout content, int text) {
        CollapsibleFrame frame = addFolded(content, newInfo(text));
        frame.setTag(RecyclerListView.TAG_NOT_SECTION);
        return frame;
    }

    /** A row that belongs to the one above it: it unfolds there instead of popping in and making the sheet jump. */
    private CollapsibleFrame addFolded(LinearLayout content, View row) {
        CollapsibleFrame frame = new CollapsibleFrame(context, row);
        content.addView(frame, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return frame;
    }
}
