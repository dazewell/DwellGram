package com.dazewell.gram.eventschedule;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;

/**
 * "Cancel on reply": the reverse of Send on event. The matcher is shared; a hit moves the scheduled message far ahead
 * instead of sending it, where {@link EventScheduleCancelled} marks it. Telegram's server sends it at its date whatever
 * this phone does, so a reply the phone missed is looked for once more in the last minute. That check is best effort: a
 * phone that is off, offline or kept asleep still lets the message go out.
 *
 * <p>Main thread only.
 */
public final class EventScheduleFollowUp {

    /** the date Telegram stores for "send when online"; it has no last minute, and their reply sends it first */
    static final int WHEN_ONLINE = 0x7ffffffe;

    private static final int CHECK_LEAD_S = 60;
    private static final int EXACT_WAKE_LEAD_S = 70;
    /** an inexact alarm can be this late, so it is set early and the CPU held until the date */
    private static final int INEXACT_WAKE_LEAD_S = 15 * 60;
    private static final int PAGE = 100;
    private static final int MAX_PAGES = 5;
    private static final int ATTEMPTS = 3;
    /** already sent, or deleted elsewhere */
    private static final String GONE = "MESSAGE_ID_INVALID";
    private static final int RETRY_S = 5;
    private static final int MAX_FLOOD_WAIT_S = 60;

    /** elapsedRealtime of the alarm that is set, 0 for none */
    private static long alarmAtMs;

    private EventScheduleFollowUp() {}

    static int now(int account) {
        return ConnectionsManager.getInstance(account).getCurrentTime();
    }

    /** Whether a message is an answer at all, before the trigger's own conditions. */
    static boolean counts(EventScheduleEntry entry, MessageObject message) {
        TLRPC.Message m = message.messageOwner;
        if (m == null || m.out || message.isOutOwner() || message.getId() <= 0) return false;
        // offline: an automatic away or greeting message
        if (m instanceof TLRPC.TL_messageService || m.offline) return false;
        // from the date on it answers the message that went out
        if (m.date < entry.since || m.date >= entry.fallbackDate) return false;
        // a busy group would cancel at once; the server sets mentioned for replies to the user as well
        return !DialogObject.isChatDialog(entry.dialogId) || m.mentioned;
    }

    // --- cancelling ---

    /** The reply came: move the scheduled message out of the way. The entry must be ARMED. */
    static void cancel(int account, EventScheduleEntry entry) {
        entry.state = EventScheduleEntry.STATE_SENDING;
        entry.moved = false;
        entry.movingTo = (now(account) + EventScheduleCancelled.MOVE_AHEAD_S) / 60 * 60; // a full minute, like the picker's dates
        move(account, entry, entry.revision, EventScheduleStore.currentGeneration(account), ATTEMPTS);
    }

    private static boolean owns(int account, EventScheduleEntry entry, long revision, int generation) {
        return EventScheduleStore.currentGeneration(account) == generation && entry.revision == revision
                && entry.state == EventScheduleEntry.STATE_SENDING && EventScheduleStore.contains(account, entry.key());
    }

    private static void finish(int account, EventScheduleEntry entry) {
        EventScheduleStore.remove(account, entry);
        EventScheduleNotifier.notifyCancelled(account, entry.dialogId);
    }

    private static void move(int account, EventScheduleEntry entry, long revision, int generation, int attemptsLeft) {
        EventScheduleBackground.awakeForCancel(0);
        withPeer(account, entry.dialogId, () -> {
            if (!owns(account, entry, revision, generation)) return;
            final int date = entry.movingTo;
            final int was = entry.fallbackDate;
            final ArrayList<Integer> ids = new ArrayList<>(entry.serverIds);
            final int[] left = {ids.size()};
            final String[] failed = {null};
            entry.moveRequests.clear();
            // Every message of an album: the server moves them together and answers the rest with "not modified",
            // and one left behind would be sent.
            for (int i = 0; i < ids.size(); i++) {
                TLRPC.TL_messages_editMessage req = new TLRPC.TL_messages_editMessage();
                req.peer = MessagesController.getInstance(account).getInputPeer(entry.dialogId);
                req.id = ids.get(i);
                req.schedule_date = date;
                req.flags |= 32768;
                entry.moveRequests.add(ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                    if (EventScheduleStore.currentGeneration(account) != generation) return;
                    if (error == null || "MESSAGE_NOT_MODIFIED".equals(error.text)) {
                        entry.moved = true;
                        // Before the update, which redraws the messages and is checked against the marks. All of them:
                        // one update can bring the whole album, and a mark on one that did not move matches nothing.
                        for (int j = 0; j < ids.size(); j++) {
                            EventScheduleCancelled.mark(account, new EventScheduleCancelled.Mark(entry.dialogId, ids.get(j), date, was, now(account)));
                        }
                        if (response instanceof TLRPC.Updates) {
                            Utilities.stageQueue.postRunnable(() -> MessagesController.getInstance(account).processUpdates((TLRPC.Updates) response, false));
                        }
                    } else if (failed[0] == null || !GONE.equals(error.text)) { // one deleted elsewhere says nothing about the rest
                        failed[0] = error.text != null ? error.text : "";
                    }
                    if (--left[0] > 0) return;
                    if (entry.revision == revision) entry.moveRequests.clear();
                    if (failed[0] != null) {
                        onMoveError(account, entry, revision, generation, attemptsLeft - 1, failed[0]);
                    } else if (owns(account, entry, revision, generation)) {
                        finish(account, entry);
                    }
                }), ConnectionsManager.RequestFlagFailOnServerErrors)); // or a flood wait is retried out of sight, maybe too late
            }
        });
    }

    /**
     * The trigger was removed or changed while its message was being moved. Offline the requests are still waiting
     * here, so they are withdrawn; online they may have reached the server, and their answers are needed to update the
     * chat.
     */
    static void abandon(int account, EventScheduleEntry entry) {
        if (entry.moveRequests.isEmpty()) return;
        ConnectionsManager cm = ConnectionsManager.getInstance(account);
        int state = cm.getConnectionState();
        if (state != ConnectionsManager.ConnectionStateConnected && state != ConnectionsManager.ConnectionStateUpdating) {
            for (int i = 0; i < entry.moveRequests.size(); i++) {
                cm.cancelRequest(entry.moveRequests.get(i), false);
            }
        }
        entry.moveRequests.clear();
    }

    private static void onMoveError(int account, EventScheduleEntry entry, long revision, int generation, int attemptsLeft, String error) {
        if (!owns(account, entry, revision, generation)) return;
        if (GONE.equals(error)) {
            if (entry.moved) {
                finish(account, entry);
            } else {
                EventScheduleStore.remove(account, entry);
            }
            return;
        }
        int wait = RETRY_S;
        if (error.startsWith("FLOOD_WAIT_")) wait = Utilities.parseInt(error) + 1;
        if (attemptsLeft > 0 && wait <= MAX_FLOOD_WAIT_S && now(account) + wait < entry.fallbackDate) {
            EventScheduleBackground.awakeForCancel(wait * 1000L);
            AndroidUtilities.runOnUIThread(() -> {
                if (owns(account, entry, revision, generation)) move(account, entry, revision, generation, attemptsLeft);
            }, wait * 1000L);
            return;
        }
        if (entry.moved) {
            // the server moves an album as a whole, so the ones that kept failing are out of the way too
            finish(account, entry);
            return;
        }
        entry.state = EventScheduleEntry.STATE_ARMED;
        EventScheduleNotifier.notifyCancelFailed(account, entry.dialogId);
    }

    // --- the last check ---

    /** From EventScheduleBackground.sync: every few seconds while the network is held, and after each change. */
    static void sync(int account) {
        ArrayList<EventScheduleEntry> entries = EventScheduleStore.forAccount(account);
        int now = now(account);
        for (int i = 0; i < entries.size(); i++) {
            EventScheduleEntry entry = entries.get(i);
            if (!entry.cancel || entry.state != EventScheduleEntry.STATE_ARMED || entry.serverIds.isEmpty()
                    || entry.fallbackDate == WHEN_ONLINE || entry.checkedFor == entry.fallbackDate
                    || now >= entry.fallbackDate || now < entry.fallbackDate - CHECK_LEAD_S
                    || EventScheduleController.isSuppressed(account, entry.key())) continue;
            entry.checkedFor = entry.fallbackDate;
            final int generation = EventScheduleStore.currentGeneration(account);
            withPeer(account, entry.dialogId, () -> check(account, entry, entry.revision, generation, 0, MAX_PAGES));
        }
        updateWake();
    }

    private static void check(int account, EventScheduleEntry entry, long revision, int generation, int offsetId, int pagesLeft) {
        if (!canCheck(account, entry, revision, generation)) return;
        TLRPC.TL_messages_getHistory req = new TLRPC.TL_messages_getHistory();
        req.peer = MessagesController.getInstance(account).getInputPeer(entry.dialogId);
        req.offset_id = offsetId;
        req.limit = PAGE;
        ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (!canCheck(account, entry, revision, generation)) return;
            if (!(response instanceof TLRPC.messages_Messages)) {
                entry.checkedFor = 0; // the next tick tries again
                return;
            }
            TLRPC.messages_Messages res = (TLRPC.messages_Messages) response;
            MessagesController.getInstance(account).putUsers(res.users, false);
            MessagesController.getInstance(account).putChats(res.chats, false);
            int lastId = 0;
            boolean reachedArm = res.messages.size() < PAGE;
            for (int i = 0; i < res.messages.size(); i++) {
                TLRPC.Message m = res.messages.get(i);
                lastId = m.id;
                if (m instanceof TLRPC.TL_messageEmpty) continue;
                if (m.date < entry.since) {
                    reachedArm = true;
                    break;
                }
                EventScheduleController.match(account, entry, new MessageObject(account, m, false, false));
                if (entry.state != EventScheduleEntry.STATE_ARMED) return;
            }
            if (!reachedArm && lastId > 0 && pagesLeft > 1) {
                check(account, entry, revision, generation, lastId, pagesLeft - 1);
            }
        }));
    }

    private static boolean canCheck(int account, EventScheduleEntry entry, long revision, int generation) {
        return EventScheduleStore.currentGeneration(account) == generation && entry.revision == revision
                && entry.state == EventScheduleEntry.STATE_ARMED && EventScheduleStore.contains(account, entry.key());
    }

    /** After a restart only the user's own account is loaded, and a request to an unknown peer fails. */
    private static void withPeer(int account, long dialogId, Runnable run) {
        MessagesController controller = MessagesController.getInstance(account);
        boolean chat = DialogObject.isChatDialog(dialogId);
        if (chat ? controller.getChat(-dialogId) != null : controller.getUser(dialogId) != null) {
            run.run();
            return;
        }
        MessagesStorage storage = MessagesStorage.getInstance(account);
        storage.getStorageQueue().postRunnable(() -> {
            TLRPC.Chat loadedChat = chat ? storage.getChat(-dialogId) : null;
            TLRPC.User loadedUser = chat ? null : storage.getUser(dialogId);
            AndroidUtilities.runOnUIThread(() -> {
                if (loadedChat != null) controller.putChat(loadedChat, true);
                if (loadedUser != null) controller.putUser(loadedUser, true);
                run.run();
            });
        });
    }

    // --- being awake for it ---

    /** Keeps the CPU up for a check that is close and sets one alarm for the next one, over all accounts. */
    static void updateWake() {
        if (!anyDated()) {
            EventScheduleBackground.holdForFollowUp(0);
            if (alarmAtMs != 0) setAlarm(alarmManager(), false, Long.MAX_VALUE);
            return;
        }
        AlarmManager am = alarmManager();
        // no permission is asked for: an app exempt from battery optimization may set exact alarms without it
        boolean exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
        int lead = exact ? EXACT_WAKE_LEAD_S : INEXACT_WAKE_LEAD_S;
        long holdS = 0;
        long wakeInS = Long.MAX_VALUE;
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!EventScheduleStore.hasAny(a)) continue;
            ArrayList<EventScheduleEntry> entries = EventScheduleStore.forAccount(a);
            int now = now(a);
            for (int i = 0; i < entries.size(); i++) {
                EventScheduleEntry entry = entries.get(i);
                if (!entry.cancel || entry.fallbackDate == WHEN_ONLINE || entry.fallbackDate <= now) continue;
                long left = (long) entry.fallbackDate - now;
                if (left <= lead) {
                    holdS = Math.max(holdS, left);
                } else {
                    wakeInS = Math.min(wakeInS, left - lead);
                }
            }
        }
        EventScheduleBackground.holdForFollowUp(holdS * 1000L);
        setAlarm(am, exact, wakeInS);
    }

    private static AlarmManager alarmManager() {
        return (AlarmManager) ApplicationLoader.applicationContext.getSystemService(Context.ALARM_SERVICE);
    }

    private static boolean anyDated() {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!EventScheduleStore.hasAny(a)) continue;
            ArrayList<EventScheduleEntry> entries = EventScheduleStore.forAccount(a);
            for (int i = 0; i < entries.size(); i++) {
                if (entries.get(i).cancel && entries.get(i).fallbackDate != WHEN_ONLINE) return true;
            }
        }
        return false;
    }

    private static void setAlarm(AlarmManager am, boolean exact, long inSeconds) {
        long at = inSeconds == Long.MAX_VALUE ? 0 : SystemClock.elapsedRealtime() + inSeconds * 1000L;
        // server time is in whole seconds, so the same date lands within a second or so on every tick
        if (at == alarmAtMs || at != 0 && alarmAtMs != 0 && Math.abs(at - alarmAtMs) < 3000) return;
        try {
            Context context = ApplicationLoader.applicationContext;
            PendingIntent pi = PendingIntent.getBroadcast(context, 0, new Intent(context, EventScheduleWakeReceiver.class),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            if (at == 0) {
                am.cancel(pi);
            } else if (exact) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
            } else {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
            }
            alarmAtMs = at;
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    static void onAlarm() {
        alarmAtMs = 0;
        updateWake();
    }
}
