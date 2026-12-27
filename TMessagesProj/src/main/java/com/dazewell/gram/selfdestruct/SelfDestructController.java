package com.dazewell.gram.selfdestruct;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;

import com.dazewell.gram.background.BackgroundConnection;
import com.dazewell.gram.eventschedule.EventScheduleNotifier;
import com.dazewell.gram.eventschedule.EventScheduleWakeReceiver;
import com.radolyn.ayugram.AyuConstants;
import com.radolyn.ayugram.messages.AyuMessagesController;
import com.radolyn.ayugram.messages.AyuSavePreferences;
import com.radolyn.ayugram.utils.AyuState;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.Reactions.ReactionsUtils;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import tw.nekomimi.nekogram.helpers.MessageHelper;
import xyz.nextalone.nagram.NaConfig;

/**
 * Self-destruct on interaction: deletes or replaces an own message once someone else reacts to it, replies to it, or a
 * time runs out. This phone does it, not Telegram, so it happens when the app is running and connected.
 *
 * <p>A wrong hit destroys a message, so every signal has to prove that it is someone else's and newer than the arming;
 * one that can't be told apart only asks the server for the message ({@link #poll}).
 *
 * <p>Main thread only, unless said otherwise.
 */
public final class SelfDestructController {

    public static final String ACTION_WAKE = "com.dazewell.gram.selfdestruct.WAKE";

    private static final long TICK_MS = 5000;
    /** live updates bring reactions only if the user's own reaction notifications are on, so the server is asked too */
    private static final long POLL_MS = 5 * 60_000;
    private static final long POLL_MIN_GAP_MS = 3000;
    private static final int REPLIES_PAGE = 100;
    private static final long BUSY_MS = 2 * 60_000;
    private static final long BUSY_MEDIA_MS = 5 * 60_000;
    private static final long CONFIRM_AFTER_MS = 5000;
    private static final long WAKE_LOCK_MS = 60_000;
    private static final long SETTLE_MS = 10_000;
    private static final int MAX_ATTEMPTS = 8;
    private static final long RETRY_ALARM_MS = 2 * 60_000;
    private static final long RETRY_ALARM_MAX_MS = 15 * 60_000;

    private static final int ACCOUNTS = UserConfig.MAX_ACCOUNT_COUNT;
    private static final boolean[] observed = new boolean[ACCOUNTS];
    /** stage queue only */
    private static final long[] lastTickMs = new long[ACCOUNTS];
    /** elapsedRealtime of the last time the server was asked, 0 for "ask as soon as possible" */
    private static final long[] polledAtMs = new long[ACCOUNTS];
    private static final long[] pollStartedMs = new long[ACCOUNTS];
    private static long alarmAtMs;
    private static int retryAlarms;
    private static long awakeUntilMs;
    private static PowerManager.WakeLock wakeLock;

    private SelfDestructController() {}

    // --- arming ---

    /** Any thread. */
    public static boolean isArmed(MessageObject message) {
        return find(message) != null;
    }

    /** Any thread. */
    static SelfDestructEntry find(MessageObject message) {
        if (message == null || message.scheduled || message.messageOwner == null || message.getId() <= 0) return null;
        // the copy that stays in the chat has nothing left to go off
        if (message.isAyuDeleted()) return null;
        return SelfDestructStore.find(message.currentAccount, message.getDialogId(), message.getId());
    }

    /** False when the account logged out while the sheet was open. */
    static boolean arm(int account, int generation, SelfDestructEntry entry) {
        if (SelfDestructStore.generation(account) != generation) return false;
        SelfDestructEntry was = SelfDestructStore.find(account, entry.dialogId, entry.ids.get(0));
        // whole seconds: what came within this one may be older than the arming, so only a later second counts
        entry.sinceReaction = entry.sinceReply = now(account);
        if (was != null) {
            // a condition that was already on keeps what it has seen; one turned on now starts now
            if (was.onReaction && entry.onReaction) {
                entry.sinceReaction = was.sinceReaction;
                entry.baselines.putAll(was.baselines);
                entry.metReaction = was.metReaction;
            }
            if (was.onReply && entry.onReply) {
                entry.sinceReply = was.sinceReply;
                entry.metReply = was.metReply;
            }
            if (!was.signed.isEmpty()) {
                entry.signed = was.signed;
                entry.signedId = was.signedId;
            }
            SelfDestructStore.remove(account, was);
        }
        SelfDestructStore.put(account, entry);
        SelfDestructSigner.update(account, entry, false);
        // the delay may be longer than the one that was running
        if (entry.isMet()) stayAwake(entry.delay * 1000L + WAKE_LOCK_MS);
        polledAtMs[account] = 0;
        sync(account);
        return true;
    }

    static void disarm(int account, SelfDestructEntry entry) {
        SelfDestructStore.remove(account, entry);
        // unless its replacement is on the way, which an edit of the old text could undo
        if (!entry.fired) SelfDestructSigner.update(account, entry, true);
        sync(account);
    }

    /** Deletes the message without waiting for its condition, for whom it was set up. Offline, once connected again. */
    static void deleteNow(int account, SelfDestructEntry entry) {
        // its replacement may be on the way
        if (entry.fired || !SelfDestructStore.holds(account, entry)) return;
        entry.replace = false;
        fire(account, entry);
    }

    static int now(int account) {
        return ConnectionsManager.getInstance(account).getCurrentTime();
    }

    // --- signals ---

    private static final NotificationCenter.NotificationCenterDelegate OBSERVER = (id, account, args) -> {
        if (!SelfDestructStore.hasAny(account)) return;
        if (id == NotificationCenter.didUpdateReactions) {
            SelfDestructEntry entry = SelfDestructStore.find(account, (Long) args[0], (Integer) args[1]);
            if (entry != null) onReactions(account, entry, (Integer) args[1], (TLRPC.MessageReactions) args[2], false);
        } else if (id == NotificationCenter.replaceMessagesObjects) {
            // a private message that was edited before gets its reactions as another edit
            ArrayList<?> messages = (ArrayList<?>) args[1];
            for (int i = 0; i < messages.size(); i++) {
                SelfDestructEntry entry = find((MessageObject) messages.get(i));
                TLRPC.Message m = entry == null ? null : ((MessageObject) messages.get(i)).messageOwner;
                if (m != null && m.reactions != null) onReactions(account, entry, m.id, m.reactions, false);
            }
        } else if (id == NotificationCenter.messagesDeleted) {
            if ((Boolean) args[2]) return;
            ArrayList<?> ids = (ArrayList<?>) args[0];
            for (SelfDestructEntry entry : SelfDestructStore.all(account)) {
                for (Integer own : entry.ids) {
                    if (!ids.contains(own)) continue;
                    // names no chat for a private one, and quick replies come the same way, so let the server tell
                    AndroidUtilities.runOnUIThread(() -> requestPoll(account), POLL_MIN_GAP_MS);
                    return;
                }
            }
        }
    };

    private static void warm(int account) {
        if (observed[account] || !SelfDestructStore.hasAny(account)) return;
        observed[account] = true;
        NotificationCenter nc = NotificationCenter.getInstance(account);
        nc.addObserver(OBSERVER, NotificationCenter.didUpdateReactions);
        nc.addObserver(OBSERVER, NotificationCenter.replaceMessagesObjects);
        nc.addObserver(OBSERVER, NotificationCenter.messagesDeleted);
    }

    /** From EventScheduleController.onNewMessages, for every message that arrives. */
    public static void onNewMessages(int account, long dialogId, ArrayList<MessageObject> messages) {
        if (!SelfDestructStore.hasAny(account)) return;
        warm(account);
        for (int i = 0; i < messages.size(); i++) {
            if (messages.get(i).messageOwner != null) onMessage(account, dialogId, messages.get(i).messageOwner);
        }
    }

    private static void onMessage(int account, long dialogId, TLRPC.Message m) {
        TLRPC.MessageReplyHeader to = m.reply_to;
        if (to == null || to.reply_to_msg_id <= 0 || m.id <= 0 || m.out || m instanceof TLRPC.TL_messageService) return;
        // the id belongs to another chat, or to ephemeral messages, which count on their own; and an automatic away or
        // greeting message is nobody's reply
        if (to.reply_to_ephemeral || to.reply_to_peer_id != null && DialogObject.getPeerDialogId(to.reply_to_peer_id) != dialogId || m.offline) return;
        if (isSelf(account, m.from_id)) return;
        SelfDestructEntry entry = SelfDestructStore.find(account, dialogId, to.reply_to_msg_id);
        if (entry != null && entry.onReply && m.date > entry.sinceReply) met(account, entry, false);
    }

    private static boolean isSelf(int account, TLRPC.Peer peer) {
        return peer != null && DialogObject.getPeerDialogId(peer) == UserConfig.getInstance(account).getClientUserId();
    }

    /** {@code asked}: straight from the server's answer to {@link #poll}, rather than an update or a local change. */
    private static void onReactions(int account, SelfDestructEntry entry, int messageId, TLRPC.MessageReactions reactions, boolean asked) {
        if (!entry.onReaction || entry.fired || entry.metReaction > 0) return;
        if (reactions != null && reactions.min) {
            // doesn't say which ones are the user's own
            if (!asked) requestPoll(account);
            return;
        }
        if (reactions != null && !reactions.recent_reactions.isEmpty()) {
            for (int i = 0; i < reactions.recent_reactions.size(); i++) {
                TLRPC.MessagePeerReaction recent = reactions.recent_reactions.get(i);
                if (recent.date <= entry.sinceReaction || recent.dateIsSeen || recent.peer_id == null || isSelf(account, recent.peer_id)) continue;
                TLRPC.ReactionCount count = countOf(reactions, recent.reaction);
                if (count == null || others(count) <= 0) continue;
                // from a channel: may be the user reacting under another name
                if (count.chosen && !(recent.peer_id instanceof TLRPC.TL_peerUser)) continue;
                met(account, entry, true);
                return;
            }
            return;
        }
        // a big group doesn't say who reacted: only the number can grow
        int others = 0;
        if (reactions != null) {
            for (int i = 0; i < reactions.results.size(); i++) others += others(reactions.results.get(i));
        }
        Integer baseline = entry.baselines.get(messageId);
        if (baseline != null && baseline == others) return;
        if (!asked) {
            requestPoll(account);
        } else if (baseline != null && others > baseline) {
            met(account, entry, true);
        } else {
            entry.baselines.put(messageId, others);
            SelfDestructStore.put(account, entry);
        }
    }

    private static TLRPC.ReactionCount countOf(TLRPC.MessageReactions reactions, TLRPC.Reaction reaction) {
        for (int i = 0; i < reactions.results.size(); i++) {
            if (ReactionsUtils.compare(reactions.results.get(i).reaction, reaction)) return reactions.results.get(i);
        }
        return null;
    }

    private static int others(TLRPC.ReactionCount count) {
        // a paid one counts stars, not people, so the user's own can't be told apart
        if (count.reaction instanceof TLRPC.TL_reactionPaid) return 0;
        return count.count - (count.chosen ? 1 : 0);
    }

    // --- asking the server ---

    private static void requestPoll(int account) {
        polledAtMs[account] = 0;
        sync(account);
    }

    private static void poll(int account) {
        HashSet<Long> dialogs = new HashSet<>();
        for (SelfDestructEntry entry : SelfDestructStore.all(account)) {
            if (!entry.fired && dialogs.add(entry.dialogId)) {
                withPeer(account, entry, ready -> {
                    if (!ready) {
                        // a failed read of the storage looks the same as an unknown chat
                        if (++entry.attempts >= MAX_ATTEMPTS) giveUp(account, entry.dialogId);
                        return;
                    }
                    entry.attempts = 0;
                    if (isOut(account, entry.dialogId)) {
                        giveUp(account, entry.dialogId);
                    } else if (isUpgraded(account, entry.dialogId)) {
                        keepTimers(account, entry.dialogId);
                    } else {
                        pollDialog(account, entry.dialogId, entry.channel);
                    }
                });
            }
        }
    }

    private static void pollDialog(int account, long dialogId, boolean channel) {
        ArrayList<Integer> ids = new ArrayList<>();
        for (SelfDestructEntry entry : SelfDestructStore.all(account)) {
            if (entry.dialogId == dialogId && !entry.fired) ids.addAll(entry.ids);
        }
        if (ids.isEmpty()) return;
        final int generation = SelfDestructStore.generation(account);
        getMessages(account, dialogId, channel, ids, messages -> {
            if (messages == null) return;
            boolean changed = false;
            for (int i = 0; i < messages.size(); i++) {
                TLRPC.Message m = messages.get(i);
                SelfDestructEntry entry = SelfDestructStore.find(account, dialogId, m.id);
                if (entry == null || entry.fired) continue;
                if (m instanceof TLRPC.TL_messageEmpty) {
                    // deleted by hand, here or elsewhere
                    changed = true;
                    SelfDestructStore.remove(account, entry);
                    entry.ids.remove((Integer) m.id);
                    if (!entry.ids.isEmpty()) SelfDestructStore.put(account, entry);
                    continue;
                }
                if (MessageObject.getDialogId(m) != dialogId) continue;
                onReactions(account, entry, m.id, m.reactions, true);
                if (channel && entry.onReply && !entry.fired && entry.metReply == 0 && m.replies != null && m.replies.replies > 0) {
                    // a busy group skips messages after a long time offline
                    pollReplies(account, entry, m.id, generation);
                }
            }
            if (changed) sync(account);
        });
    }

    /** {@code done} gets null when the server didn't answer. Not called at all once the chat is closed to the user. */
    static void getMessages(int account, long dialogId, boolean channel, ArrayList<Integer> ids, Utilities.Callback<ArrayList<TLRPC.Message>> done) {
        getMessages(account, dialogId, channel, ids, true, done);
    }

    /** Without {@code giveUp} a closed chat is only another missing answer, and what is armed there stays armed. */
    static void getMessages(int account, long dialogId, boolean channel, ArrayList<Integer> ids, boolean giveUp, Utilities.Callback<ArrayList<TLRPC.Message>> done) {
        TLObject req;
        if (channel) {
            TLRPC.TL_channels_getMessages r = new TLRPC.TL_channels_getMessages();
            r.channel = MessagesController.getInstance(account).getInputChannel(-dialogId);
            r.id = ids;
            req = r;
        } else {
            TLRPC.TL_messages_getMessages r = new TLRPC.TL_messages_getMessages();
            r.id = ids;
            req = r;
        }
        final int generation = SelfDestructStore.generation(account);
        ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (SelfDestructStore.generation(account) != generation) return;
            if (giveUp && error != null && ("CHANNEL_PRIVATE".equals(error.text) || "CHANNEL_INVALID".equals(error.text))) {
                giveUp(account, dialogId);
                return;
            }
            done.run(response instanceof TLRPC.messages_Messages ? ((TLRPC.messages_Messages) response).messages : null);
        }));
    }

    /** The user was removed from the group, so nothing there can be watched or deleted any more. */
    private static void giveUp(int account, long dialogId) {
        boolean any = false;
        for (SelfDestructEntry entry : SelfDestructStore.all(account)) {
            if (entry.dialogId != dialogId) continue;
            SelfDestructStore.remove(account, entry);
            any = true;
        }
        if (any) EventScheduleNotifier.notifySelfDestructFailed(account, dialogId);
        sync(account);
    }

    /** The group became a supergroup: nobody can react or reply in the old one, but its messages can still be deleted. */
    private static boolean isUpgraded(int account, long dialogId) {
        TLRPC.Chat chat = dialogId < 0 ? MessagesController.getInstance(account).getChat(-dialogId) : null;
        return chat != null && chat.deactivated;
    }

    private static void keepTimers(int account, long dialogId) {
        boolean changed = false;
        for (SelfDestructEntry entry : SelfDestructStore.all(account)) {
            if (entry.dialogId != dialogId || entry.fired || !entry.onInteraction()) continue;
            changed = true;
            if (entry.dueAt() > 0) {
                entry.onReaction = entry.onReply = false;
                SelfDestructStore.put(account, entry);
            } else {
                SelfDestructStore.remove(account, entry);
                EventScheduleNotifier.notifySelfDestructFailed(account, dialogId);
            }
        }
        if (changed) sync(account);
    }

    private static boolean isOut(int account, long dialogId) {
        TLRPC.Chat chat = dialogId < 0 ? MessagesController.getInstance(account).getChat(-dialogId) : null;
        // left alone is fine in a supergroup: some let people write without joining
        return chat != null && (chat.kicked || chat instanceof TLRPC.TL_channelForbidden || chat instanceof TLRPC.TL_chatForbidden
                || chat.left && !chat.deactivated && !ChatObject.isChannel(chat));
    }

    private static void pollReplies(int account, SelfDestructEntry entry, int messageId, int generation) {
        TLRPC.TL_messages_getReplies req = new TLRPC.TL_messages_getReplies();
        req.peer = MessagesController.getInstance(account).getInputPeer(entry.dialogId);
        req.msg_id = messageId;
        req.limit = REPLIES_PAGE;
        ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (SelfDestructStore.generation(account) != generation || !(response instanceof TLRPC.messages_Messages)) return;
            ArrayList<TLRPC.Message> messages = ((TLRPC.messages_Messages) response).messages;
            for (int i = 0; i < messages.size(); i++) onMessage(account, entry.dialogId, messages.get(i));
        }));
    }

    // --- doing it ---

    /** Someone reacted or replied. Taking it back during the delay changes nothing, disarming does. */
    private static void met(int account, SelfDestructEntry entry, boolean reaction) {
        if (entry.delay <= 0) {
            fire(account, entry);
            return;
        }
        if (entry.fired || (reaction ? entry.metReaction : entry.metReply) > 0 || !SelfDestructStore.holds(account, entry)) return;
        if (reaction) {
            entry.metReaction = now(account);
        } else {
            entry.metReply = now(account);
        }
        SelfDestructStore.put(account, entry);
        // the clock of a Handler stops while the phone sleeps, and the alarm may not be an exact one
        stayAwake(entry.delay * 1000L + WAKE_LOCK_MS);
        AndroidUtilities.runOnUIThread(() -> sync(account));
    }

    private static void fire(int account, SelfDestructEntry entry) {
        if (entry.fired || !SelfDestructStore.holds(account, entry)) return;
        entry.fired = true;
        SelfDestructStore.put(account, entry);
        stayAwake(WAKE_LOCK_MS);
        // not from inside the update that brought it, which still has to reach the storage and the chat
        AndroidUtilities.runOnUIThread(() -> sync(account));
    }

    private static boolean current(int account, SelfDestructEntry entry, int generation) {
        return SelfDestructStore.generation(account) == generation && SelfDestructStore.holds(account, entry);
    }

    private static void execute(int account, SelfDestructEntry entry) {
        final int generation = SelfDestructStore.generation(account);
        final boolean media = entry.replace && entry.hasMedia() && !entry.deleteSent;
        entry.busyUntil = SystemClock.elapsedRealtime() + (media ? BUSY_MEDIA_MS : BUSY_MS);
        withPeer(account, entry, ready -> {
            if (!current(account, entry, generation)) return;
            if (!ready) {
                retry(account, entry, 0);
            } else if (entry.deleteSent) {
                confirmDelete(account, entry, generation);
            } else if (!entry.replace) {
                delete(account, entry);
            } else if (media) {
                Utilities.globalQueue.postRunnable(() -> {
                    File image = BrokenImage.create(entry.width, entry.height);
                    AndroidUtilities.runOnUIThread(() -> {
                        if (!current(account, entry, generation)) {
                            if (image != null) image.delete();
                        } else if (image == null) {
                            retry(account, entry, 0);
                        } else {
                            FileLoader.getInstance(account).uploadFile(image.getAbsolutePath(), file -> {
                                image.delete();
                                if (!current(account, entry, generation)) return;
                                if (file == null) {
                                    retry(account, entry, 0);
                                } else {
                                    edit(account, entry, generation, file);
                                }
                            });
                        }
                    });
                });
            } else {
                edit(account, entry, generation, null);
            }
        });
    }

    /** Save Deleted Messages keeps it as it does one that someone else deleted. Deleted only for the user, it really goes. */
    private static void delete(int account, SelfDestructEntry entry) {
        if (!entry.forAll || !NaConfig.INSTANCE.getEnableSaveDeletedMessages().Bool()) {
            sendDelete(account, entry, Collections.emptyList());
            return;
        }
        final int generation = SelfDestructStore.generation(account);
        final long userId = UserConfig.getInstance(account).getClientUserId();
        final long dialogId = entry.dialogId;
        final ArrayList<Integer> ids = new ArrayList<>(entry.ids);
        final MessageHelper helper = MessageHelper.getInstance(account);
        MessagesStorage.getInstance(account).getStorageQueue().postRunnable(() -> {
            ArrayList<TLRPC.Message> messages = helper.getMessagesStorageMessages(dialogId, ids);
            // before the delete goes out, which takes the message and its files off this phone
            Utilities.globalQueue.postRunnable(() -> {
                final AyuMessagesController saved = AyuMessagesController.getInstance();
                List<Integer> kept = Collections.emptyList();
                try {
                    for (int i = 0; messages != null && i < messages.size(); i++) {
                        AyuSavePreferences prefs = new AyuSavePreferences(messages.get(i), account);
                        prefs.setDialogId(dialogId);
                        saved.onMessageDeleted(prefs, false);
                    }
                    // not what was asked for but what is there: a chat or a type may be left out, and an earlier try may have saved it
                    kept = saved.getExistingMessageIds(userId, dialogId, ids);
                } catch (Exception e) {
                    FileLog.e(e);
                }
                final List<Integer> keptIds = kept;
                AndroidUtilities.runOnUIThread(() -> {
                    if (!current(account, entry, generation)) {
                        // disarmed meanwhile: the message stays, so its copy has to go
                        Utilities.globalQueue.postRunnable(() -> saved.deleteMessages(userId, dialogId, keptIds));
                    } else if (!entry.deleteSent) {
                        sendDelete(account, entry, keptIds);
                    }
                });
            });
        });
    }

    private static void sendDelete(int account, SelfDestructEntry entry, List<Integer> kept) {
        ArrayList<Integer> ids = new ArrayList<>(entry.ids);
        for (int i = 0; i < ids.size(); i++) {
            // takes it off the screen, and drops its copy if there is one
            if (!kept.contains(ids.get(i))) AyuState.permitDeleteMessage(account, entry.dialogId, ids.get(i));
        }
        if (!kept.isEmpty()) {
            NotificationCenter.getInstance(account).postNotificationName(AyuConstants.MESSAGES_DELETED_NOTIFICATION, entry.dialogId, new ArrayList<>(kept));
        }
        entry.deleteSent = true;
        entry.busyUntil = 0;
        entry.retryAt = SystemClock.elapsedRealtime() + CONFIRM_AFTER_MS;
        SelfDestructStore.put(account, entry);
        // takes it off the screen at once and drops the server's refusal, hence the check that follows
        MessagesController.getInstance(account).deleteMessages(ids, null, null, entry.dialogId, 0, entry.forAll, 0);
        sync(account);
    }

    private static void confirmDelete(int account, SelfDestructEntry entry, int generation) {
        getMessages(account, entry.dialogId, entry.channel, new ArrayList<>(entry.ids), messages -> {
            if (!current(account, entry, generation)) return;
            boolean left = messages == null;
            for (int i = 0; messages != null && i < messages.size(); i++) {
                TLRPC.Message m = messages.get(i);
                if (!(m instanceof TLRPC.TL_messageEmpty) && entry.ids.contains(m.id) && MessageObject.getDialogId(m) == entry.dialogId) left = true;
            }
            if (!left) {
                SelfDestructStore.remove(account, entry);
                sync(account);
                return;
            }
            // still there: delete again, unless it wasn't the server that said so
            if (messages != null) entry.deleteSent = false;
            SelfDestructStore.put(account, entry);
            retry(account, entry, 0);
        });
    }

    private static void edit(int account, SelfDestructEntry entry, int generation, TLRPC.InputFile file) {
        TLRPC.TL_messages_editMessage req = new TLRPC.TL_messages_editMessage();
        req.peer = MessagesController.getInstance(account).getInputPeer(entry.dialogId);
        req.id = entry.ids.get(0);
        req.message = entry.text;
        req.flags |= 2048;
        req.no_webpage = true;
        if (file != null) {
            TLRPC.TL_inputMediaUploadedPhoto photo = new TLRPC.TL_inputMediaUploadedPhoto();
            photo.file = file;
            req.media = photo;
            req.flags |= 16384;
        }
        ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (SelfDestructStore.generation(account) != generation) return;
            if (response instanceof TLRPC.Updates) {
                // disarmed meanwhile or not, the server has changed it. First the mark, then the update that redraws it
                SelfDestructStore.remove(account, entry);
                Utilities.stageQueue.postRunnable(() -> MessagesController.getInstance(account).processUpdates((TLRPC.Updates) response, false));
                sync(account);
                return;
            }
            if (!current(account, entry, generation)) return;
            String text = error != null && error.text != null ? error.text : "";
            if ("MESSAGE_NOT_MODIFIED".equals(text) || "MESSAGE_ID_INVALID".equals(text)) {
                // an earlier try got through, or it is gone
                SelfDestructStore.remove(account, entry);
                sync(account);
            } else if (cannotReplace(text)) {
                entry.replace = false;
                SelfDestructStore.put(account, entry);
                delete(account, entry);
            } else {
                retry(account, entry, text.startsWith("FLOOD_WAIT_") ? Utilities.parseInt(text) + 1 : 0);
            }
        }), ConnectionsManager.RequestFlagFailOnServerErrors); // or a flood wait is retried out of sight
    }

    /** Refused for good, so it is deleted instead, as the sheet says. Anything else leaves the message alone. */
    private static boolean cannotReplace(String error) {
        return "MESSAGE_EDIT_TIME_EXPIRED".equals(error) || "MESSAGE_TOO_LONG".equals(error) || "MEDIA_CAPTION_TOO_LONG".equals(error)
                || "MEDIA_NEW_INVALID".equals(error) || "MEDIA_PREV_INVALID".equals(error) || "MEDIA_GROUPED_INVALID".equals(error)
                || "CHAT_WRITE_FORBIDDEN".equals(error) || error.startsWith("CHAT_SEND_");
    }

    private static void retry(int account, SelfDestructEntry entry, int floodWaitS) {
        entry.busyUntil = 0;
        if (floodWaitS > 0) {
            entry.retryAt = SystemClock.elapsedRealtime() + floodWaitS * 1000L;
        } else {
            // offline says nothing about the request
            if (connected(account)) entry.attempts++;
            if (entry.attempts >= MAX_ATTEMPTS) {
                SelfDestructStore.remove(account, entry);
                SelfDestructSigner.update(account, entry, true);
                EventScheduleNotifier.notifySelfDestructFailed(account, entry.dialogId);
            } else {
                entry.retryAt = SystemClock.elapsedRealtime() + (5000L << entry.attempts);
            }
        }
        sync(account);
    }

    /**
     * {@code run} gets false when the chat isn't known, and nothing may be sent then: without it a supergroup reads as
     * a basic group, and its message ids would hit other chats' messages.
     */
    static void withPeer(int account, SelfDestructEntry entry, Utilities.Callback<Boolean> run) {
        if (hasPeer(account, entry)) {
            run.run(true);
            return;
        }
        final MessagesController controller = MessagesController.getInstance(account);
        final MessagesStorage storage = MessagesStorage.getInstance(account);
        final long dialogId = entry.dialogId;
        storage.getStorageQueue().postRunnable(() -> {
            TLRPC.Chat chat = dialogId < 0 ? storage.getChat(-dialogId) : null;
            TLRPC.User user = dialogId > 0 ? storage.getUser(dialogId) : null;
            AndroidUtilities.runOnUIThread(() -> {
                if (chat != null) controller.putChat(chat, true);
                if (user != null) controller.putUser(user, true);
                run.run(hasPeer(account, entry));
            });
        });
    }

    private static boolean hasPeer(int account, SelfDestructEntry entry) {
        MessagesController controller = MessagesController.getInstance(account);
        if (entry.dialogId > 0) return controller.getUser(entry.dialogId) != null;
        TLRPC.Chat chat = controller.getChat(-entry.dialogId);
        return chat != null && ChatObject.isChannel(chat) == entry.channel;
    }

    private static boolean connected(int account) {
        int state = ConnectionsManager.getInstance(account).getConnectionState();
        return state == ConnectionsManager.ConnectionStateConnected || state == ConnectionsManager.ConnectionStateUpdating;
    }

    // --- staying alive ---

    /** Whether any account has an armed message. */
    public static boolean anyArmed() {
        for (int a = 0; a < ACCOUNTS; a++) {
            if (SelfDestructStore.hasAny(a)) return true;
        }
        return false;
    }

    /** On logout, any thread. */
    public static void clearAccountState(int account) {
        SelfDestructStore.clear(account);
        AndroidUtilities.runOnUIThread(() -> sync(account));
    }

    /** MessagesController.updateTimerProc by way of EventScheduleBackground, stage queue, about once a second. */
    public static void onTimerTick(int account) {
        if (!SelfDestructStore.hasAny(account) && !BackgroundConnection.holds(account, BackgroundConnection.SELF_DESTRUCT)) return;
        long now = SystemClock.elapsedRealtime();
        if (lastTickMs[account] != 0 && now - lastTickMs[account] < TICK_MS) return;
        lastTickMs[account] = now;
        AndroidUtilities.runOnUIThread(() -> sync(account));
    }

    /** Does what is due and holds the connection for as long as something can still happen. Safe to call at any time. */
    public static void sync(int account) {
        if (!UserConfig.getInstance(account).isClientActivated()) {
            BackgroundConnection.set(account, BackgroundConnection.SELF_DESTRUCT, false);
            schedule();
            return;
        }
        warm(account);
        final long now = SystemClock.elapsedRealtime();
        // also makes sure of the time: it comes from the server, and the phone's clock alone may be wrong
        final boolean connected = connected(account);
        boolean hold = false;
        boolean ask = false;
        ArrayList<SelfDestructEntry> entries = SelfDestructStore.all(account);
        for (int i = 0; i < entries.size(); i++) {
            SelfDestructEntry entry = entries.get(i);
            int time = now(account);
            if (entry.metReaction > time || entry.metReply > time) {
                // the phone's clock was ahead until the server corrected it
                entry.metReaction = Math.min(entry.metReaction, time);
                entry.metReply = Math.min(entry.metReply, time);
                SelfDestructStore.put(account, entry);
            }
            if (isDue(account, entry)) {
                hold = true;
                if (connected) fire(account, entry);
            } else if (entry.fired) {
                hold = true;
                if (connected && entry.busyUntil <= now && entry.retryAt <= now
                        && !(entry.replace ? SelfDestructSigner.isEditing(account, entry)
                        : !entry.forAll && !entry.deleteSent && SelfDestructSigner.isSigningOff(account, entry))) execute(account, entry);
            } else if (entry.onInteraction()) {
                hold = true;
                ask = true;
            }
        }
        if (hold || BackgroundConnection.holds(account, BackgroundConnection.SELF_DESTRUCT)) {
            BackgroundConnection.set(account, BackgroundConnection.SELF_DESTRUCT, hold);
        }
        boolean asked = polledAtMs[account] == 0 && !entries.isEmpty();
        if (connected && (asked || ask && now - polledAtMs[account] >= POLL_MS)
                && (pollStartedMs[account] == 0 || now - pollStartedMs[account] >= POLL_MIN_GAP_MS)) {
            polledAtMs[account] = pollStartedMs[account] = now;
            poll(account);
        }
        schedule();
    }

    private static boolean isDue(int account, SelfDestructEntry entry) {
        int due = entry.dueAt();
        return !entry.fired && due > 0 && now(account) >= due;
    }

    private static final Runnable RECHECK = () -> {
        for (int a = 0; a < ACCOUNTS; a++) {
            if (SelfDestructStore.hasAny(a)) sync(a);
        }
    };

    /** One runnable for while the phone is awake and one alarm for while it isn't, over all accounts. */
    private static void schedule() {
        long left = Long.MAX_VALUE;
        boolean unfinished = false;
        boolean met = false;
        for (int a = 0; a < ACCOUNTS; a++) {
            if (!SelfDestructStore.hasAny(a) || !UserConfig.getInstance(a).isClientActivated()) continue;
            int now = now(a);
            for (SelfDestructEntry entry : SelfDestructStore.all(a)) {
                int due = entry.dueAt();
                met |= entry.isMet();
                if (entry.fired || due > 0 && due <= now) {
                    unfinished = true;
                } else if (due > 0) {
                    left = Math.min(left, (due - now) * 1000L);
                }
            }
        }
        if (!unfinished && !met) settle();
        AndroidUtilities.cancelRunOnUIThread(RECHECK);
        if (unfinished) {
            AndroidUtilities.runOnUIThread(RECHECK, TICK_MS);
        } else if (left != Long.MAX_VALUE) {
            AndroidUtilities.runOnUIThread(RECHECK, left);
        }
        if (unfinished) {
            // the process may be gone before it is done, and Android may refuse the service that would keep it
            long next = Math.min(left, Math.min(RETRY_ALARM_MAX_MS, RETRY_ALARM_MS << Math.min(retryAlarms, 3)));
            if (alarmAtMs == 0 || alarmAtMs - SystemClock.elapsedRealtime() > next || alarmAtMs <= SystemClock.elapsedRealtime()) setAlarm(next);
        } else {
            retryAlarms = 0;
            setAlarm(left);
        }
    }

    private static void setAlarm(long inMs) {
        long at = inMs == Long.MAX_VALUE ? 0 : SystemClock.elapsedRealtime() + inMs;
        // server time is in whole seconds, so the same date lands within a second or so on every tick
        if (at == alarmAtMs || at != 0 && alarmAtMs != 0 && Math.abs(at - alarmAtMs) < 3000) return;
        try {
            Context context = ApplicationLoader.applicationContext;
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            // the receiver's own alarm has no action, so the two never replace each other
            PendingIntent pi = PendingIntent.getBroadcast(context, 0, new Intent(context, EventScheduleWakeReceiver.class).setAction(ACTION_WAKE),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            if (at == 0) {
                am.cancel(pi);
            } else if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
            } else {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
            }
            alarmAtMs = at;
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    /** EventScheduleWakeReceiver: the alarm, a reboot or an update. */
    public static void onWake(boolean alarm) {
        if (!anyArmed()) return;
        if (alarm) {
            alarmAtMs = 0;
            retryAlarms++;
            stayAwake(WAKE_LOCK_MS);
        }
        ApplicationLoader.postInitApplication();
        for (int a = 0; a < ACCOUNTS; a++) {
            if (SelfDestructStore.hasAny(a)) sync(a);
        }
    }

    /** Nothing is under way any more. Stays up just long enough for the offline packet that follows a request. */
    private static void settle() {
        if (awakeUntilMs - SystemClock.elapsedRealtime() <= SETTLE_MS) return;
        awakeUntilMs = 0;
        stayAwake(SETTLE_MS);
    }

    private static void stayAwake(long ms) {
        // a shorter hold would cut the running one
        long until = SystemClock.elapsedRealtime() + ms;
        if (until <= awakeUntilMs) return;
        awakeUntilMs = until;
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) ApplicationLoader.applicationContext.getSystemService(Context.POWER_SERVICE);
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "telegram:self_destruct_lock");
                wakeLock.setReferenceCounted(false);
            }
            wakeLock.acquire(ms);
        } catch (Exception e) {
            FileLog.e(e);
        }
    }
}
