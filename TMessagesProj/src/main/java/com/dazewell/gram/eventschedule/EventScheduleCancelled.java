package com.dazewell.gram.eventschedule;

import static org.telegram.messenger.LocaleController.formatString;

import android.content.SharedPreferences;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Scheduled messages that a reply cancelled. They are real scheduled messages, moved as far ahead as Telegram allows,
 * so the user can still read, copy, reschedule or delete them. This only remembers which ones they are. A mark holds
 * for the date the message was moved to: once it has another date, the user has rescheduled it.
 *
 * <p>Per account, never synced. Takes no other lock while holding its own.
 */
public final class EventScheduleCancelled {

    /** Telegram refuses a date more than a year ahead. */
    static final int MOVE_AHEAD_S = 364 * 24 * 60 * 60;

    static final class Mark {
        final long dialogId;
        final int messageId;
        /** the date it was moved to */
        final int date;
        /** the date it had before */
        final int was;
        /** when the reply cancelled it */
        final int at;

        Mark(long dialogId, int messageId, int date, int was, int at) {
            this.dialogId = dialogId;
            this.messageId = messageId;
            this.date = date;
            this.was = was;
            this.at = at;
        }
    }

    private static final HashMap<Integer, HashMap<String, Mark>> CACHE = new HashMap<>();

    private EventScheduleCancelled() {}

    private static SharedPreferences prefs(int account) {
        return ApplicationLoader.applicationContext.getSharedPreferences("eventschedule_cancelled_" + account, 0);
    }

    private static String key(long dialogId, int messageId) {
        return dialogId + "_" + messageId;
    }

    private static HashMap<String, Mark> marks(int account) {
        HashMap<String, Mark> marks = CACHE.get(account);
        if (marks != null) return marks;
        marks = new HashMap<>();
        for (Map.Entry<String, ?> e : prefs(account).getAll().entrySet()) {
            try {
                String[] id = e.getKey().split("_");
                String[] v = ((String) e.getValue()).split(",");
                marks.put(e.getKey(), new Mark(Long.parseLong(id[0]), Integer.parseInt(id[1]),
                        Integer.parseInt(v[0]), Integer.parseInt(v[1]), Integer.parseInt(v[2])));
            } catch (RuntimeException ignore) {
                // not something this build wrote
            }
        }
        CACHE.put(account, marks);
        return marks;
    }

    static synchronized void mark(int account, Mark mark) {
        String key = key(mark.dialogId, mark.messageId);
        marks(account).put(key, mark);
        prefs(account).edit().putString(key, mark.date + "," + mark.was + "," + mark.at).apply();
    }

    static synchronized void forget(int account, long dialogId, List<Integer> messageIds) {
        HashMap<String, Mark> marks = marks(account);
        if (marks.isEmpty()) return;
        for (int i = 0; i < messageIds.size(); i++) {
            String key = key(dialogId, messageIds.get(i));
            if (marks.remove(key) != null) prefs(account).edit().remove(key).apply();
        }
    }

    /** Scheduled messages as the server has them now: one with another date was rescheduled. */
    static void onScheduled(int account, long dialogId, List<MessageObject> messages) {
        ArrayList<Integer> moved = new ArrayList<>();
        for (int i = 0; i < messages.size(); i++) {
            MessageObject message = messages.get(i);
            if (find(account, dialogId, message.getId(), message.messageOwner.date) == null) moved.add(message.getId());
        }
        forget(account, dialogId, moved);
    }

    /** On logout. */
    static synchronized void clear(int account) {
        CACHE.remove(account);
        prefs(account).edit().clear().apply();
    }

    static synchronized ArrayList<Mark> all(int account) {
        return new ArrayList<>(marks(account).values());
    }

    private static synchronized Mark byId(int account, long dialogId, int messageId) {
        HashMap<String, Mark> marks = marks(account);
        return marks.isEmpty() ? null : marks.get(key(dialogId, messageId));
    }

    private static Mark find(int account, long dialogId, int messageId, int date) {
        Mark mark = byId(account, dialogId, messageId);
        return mark != null && mark.date == date ? mark : null;
    }

    private static Mark find(MessageObject message) {
        if (message == null || !message.scheduled || message.messageOwner == null) return null;
        return find(message.currentAccount, message.getDialogId(), message.getId(), message.messageOwner.date);
    }

    public static boolean isCancelled(int account, long dialogId, int messageId, int date) {
        return find(account, dialogId, messageId, date) != null;
    }

    public static boolean isCancelled(MessageObject message) {
        return find(message) != null;
    }

    /** Shown in the bubble instead of its time, or null. */
    public static CharSequence timeText(MessageObject message) {
        Mark mark = find(message);
        return mark == null ? null : formatString(R.string.FollowUpCancelledBubble, LocaleController.formatDateTime(mark.was, true));
    }

    /** The text over the day a cancelled message was moved to, or {@code text}. */
    public static String dayText(MessageObject message, String text) {
        if (find(message) == null) return text;
        return formatString(R.string.FollowUpCancelledDay, LocaleController.formatDateChat(message.messageOwner.date, true));
    }

    /** The date an edit of the text sends: an editor opened before the reply still holds the old one, which would undo the move. */
    public static int editDate(MessageObject message) {
        Mark mark = byId(message.currentAccount, message.getDialogId(), message.getId());
        return mark != null && mark.was == message.messageOwner.date ? mark.date : message.messageOwner.date;
    }

    /** The date the bubble shows. */
    public static int shownDate(MessageObject message) {
        Mark mark = find(message);
        return mark == null ? message.messageOwner.date : mark.was;
    }

    /** Whether a message with a mark has another date by now, so the mark no longer holds. */
    static boolean isOutdated(int account, long dialogId, int messageId, int date) {
        Mark mark = byId(account, dialogId, messageId);
        return mark != null && mark.date != date;
    }

    /** Where a schedule sheet opens for this message: the time it had, or the default once that has passed. */
    public static int sheetDate(MessageObject message) {
        Mark mark = find(message);
        if (mark == null) return message.messageOwner.date;
        return mark.was > EventScheduleFollowUp.now(message.currentAccount) + 60 ? mark.was : -1;
    }
}
