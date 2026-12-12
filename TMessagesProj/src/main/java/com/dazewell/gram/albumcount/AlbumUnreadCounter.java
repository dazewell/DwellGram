package com.dazewell.gram.albumcount;

import android.util.SparseArray;

import androidx.collection.LongSparseArray;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.SQLite.SQLiteDatabase;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.support.LongSparseIntArray;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import xyz.nextalone.nagram.NaConfig;

/**
 * Shows an unread album as one message instead of one per item.
 *
 * <p>The stored counts ({@code unread_count} of a dialog or topic) come from the server and are added to and subtracted
 * from all over the app, so they stay as they are. This keeps the unread album items of each chat, and the places that
 * print a number subtract the surplus: an album of five is five unread messages, four of them surplus.
 *
 * <p>One instance per account. Rows are read on the storage queue and only ever published on the UI thread. For new
 * messages and reads that is just ahead of the post that applies the matching stored count, so the two change together.
 * Loaded history, dialogs and topics have no such post and ask for a redraw instead. Any thread may read.
 *
 * <p>Only downloaded messages can be grouped. Albums in a backlog the phone hasn't loaded still count item by item.
 */
public final class AlbumUnreadCounter {

    // group_id isn't in the unread index, so each unread message costs a table read. Older ones count singly
    private static final int MAX_UNREAD_SCANNED = 2000;

    private static final AlbumUnreadCounter[] instances = new AlbumUnreadCounter[UserConfig.MAX_ACCOUNT_COUNT];

    static {
        for (int i = 0; i < instances.length; i++) {
            instances[i] = new AlbumUnreadCounter(i);
        }
    }

    private final int account;
    private volatile ConcurrentHashMap<Long, Rows> dialogs = new ConcurrentHashMap<>();

    private AlbumUnreadCounter(int account) {
        this.account = account;
    }

    public static AlbumUnreadCounter getInstance(int account) {
        return instances[account];
    }

    public static boolean enabled() {
        return NaConfig.INSTANCE.getCountAlbumAsOneMessage().Bool();
    }

    // ---- reading

    /** The number to show for a dialog whose stored count is {@code unread}. Never turns unread into read. */
    public static int count(int account, long dialogId, int unread) {
        if (unread <= 1 || !enabled()) return unread;
        Rows rows = instances[account].dialogs.get(dialogId);
        return rows == null ? unread : subtract(unread, rows.surplus);
    }

    /** Same for one topic. A direct messages topic is keyed by its peer, like in the messages_topics table. */
    public static int topicCount(int account, long dialogId, TLRPC.TL_forumTopic topic) {
        if (topic.unread_count <= 1 || !enabled()) return topic.unread_count;
        Rows rows = instances[account].dialogs.get(dialogId);
        if (rows == null) return topic.unread_count;
        long topicId = MessagesController.getInstance(account).isMonoForum(dialogId) ? DialogObject.getPeerDialogId(topic.from_id) : topic.id;
        Integer surplus = rows.surplusByTopic.get(topicId);
        return surplus == null ? topic.unread_count : subtract(topic.unread_count, surplus);
    }

    public static int subtract(int unread, int surplus) {
        return unread <= 1 ? unread : Math.max(1, unread - surplus);
    }

    /** Distinct messages in a chat's notification. */
    public static int size(List<MessageObject> messages) {
        if (!enabled()) return messages.size();
        HashSet<Long> groups = new HashSet<>();
        int size = 0;
        for (int i = 0; i < messages.size(); i++) {
            long groupId = messages.get(i).getGroupId();
            if (groupId == 0 || groups.add(groupId)) size++;
        }
        return size;
    }

    /**
     * The total to print in notifications and on the launcher icon. NotificationsController keeps its own total as is,
     * since a change in it is what makes a notification update or sound. Notifications queue.
     */
    public int notificationTotal(int total, LongSparseArray<Integer> pushDialogs, LongSparseArray<Integer> mentionOverrides) {
        if (!enabled()) return total;
        MessagesController controller = MessagesController.getInstance(account);
        for (int i = 0; i < pushDialogs.size(); i++) {
            long dialogId = pushDialogs.keyAt(i);
            int unread = pushDialogs.valueAt(i);
            // A forum adds one to the total and a community nothing; a muted chat's entry counts its mentions
            if (controller.isForum(dialogId) || controller.isCommunity(dialogId) || Integer.valueOf(unread).equals(mentionOverrides.get(dialogId)) && controller.isDialogMuted(dialogId, 0)) {
                continue;
            }
            total -= unread - count(account, dialogId, unread);
        }
        return total;
    }

    /**
     * The number on an open chat's scroll-down button. Messages the chat has loaded speak for themselves, because
     * scrolling marks them read before storage hears of it; stored rows fill in the part below that isn't loaded.
     */
    public int chatCount(int unread, long dialogId, long topicId, boolean comments, ArrayList<MessageObject> messages, SparseArray<MessageObject> loaded) {
        if (unread <= 1 || !enabled()) return unread;
        HashSet<Long> groups = new HashSet<>();
        int items = 0;
        int maxReadId = 0;
        for (int i = 0; i < messages.size(); i++) {
            MessageObject message = messages.get(i);
            if (message.isOut() || message.isAyuDeleted() || message.deleted) continue;
            if (!message.isUnread()) {
                maxReadId = Math.max(maxReadId, message.getId());
            } else if (message.getGroupId() != 0) {
                items++;
                groups.add(message.getGroupId());
            }
        }
        Rows rows = comments ? null : dialogs.get(dialogId);
        if (rows != null) {
            for (int i = 0; i < rows.mids.length; i++) {
                int mid = rows.mids[i];
                if (topicId != 0 && rows.topicIds[i] != topicId || mid > 0 && mid <= maxReadId || loaded.indexOfKey(mid) >= 0) continue;
                items++;
                groups.add(rows.groupIds[i]);
            }
        }
        return subtract(unread, items - groups.size());
    }

    // ---- updating, storage queue

    /** New stored counts are about to be posted to the UI. */
    public void onCountsChanged(MessagesStorage storage, LongSparseIntArray counts) {
        if (counts == null || !enabled()) return;
        for (int i = 0; i < counts.size(); i++) {
            if (counts.valueAt(i) == 0) {
                publish(counts.keyAt(i), Rows.EMPTY, false);
            } else {
                storage.refreshAlbumUnread(counts.keyAt(i), false);
            }
        }
    }

    /**
     * A secret chat's ids are negative and go down.
     *
     * @param topicId 0 is a chat without topics
     * @param allTopics the read covers every topic of the chat
     */
    public void onRead(long dialogId, long topicId, boolean allTopics, int maxId) {
        if (!enabled()) return;
        AndroidUtilities.runOnUIThread(() -> {
            Rows rows = dialogs.get(dialogId);
            if (rows != null) {
                dialogs.put(dialogId, rows.without(topicId, allTopics, maxId, DialogObject.isEncryptedDialog(dialogId)));
            }
        });
    }

    /**
     * Returns the surplus.
     *
     * @param rows null when the read failed
     * @param notify nothing else is about to redraw the counters
     */
    public int publish(long dialogId, Rows rows, boolean notify) {
        if (rows == null) return 0;
        AndroidUtilities.runOnUIThread(() -> {
            Rows old = rows.mids.length == 0 ? dialogs.remove(dialogId) : dialogs.put(dialogId, rows);
            if (notify && !(old == null ? Rows.EMPTY : old).surplusByTopic.equals(rows.surplusByTopic)) {
                redraw();
                NotificationsController.getInstance(account).updateBadge();
                MessagesStorage storage = MessagesStorage.getInstance(account);
                storage.getStorageQueue().postRunnable(() -> storage.updateWidgets(dialogId));
            }
        });
        return rows.surplus;
    }

    /** Starts over, when the database opens and when the setting changes. */
    public void publishAll(Map<Long, Rows> loaded, boolean settingChanged) {
        AndroidUtilities.runOnUIThread(() -> {
            dialogs = new ConcurrentHashMap<>(loaded);
            redraw();
            if (settingChanged) {
                NotificationsController.getInstance(account).showNotifications();
                NotificationsController.getInstance(account).updateBadge();
            }
        });
    }

    private void redraw() {
        NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_READ_DIALOG_MESSAGE);
        // The topic list and tabs only listen for this one. Separate, because the chat list skips its update when this bit is set
        NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_SELECT_DIALOG);
    }

    public static void onSettingChanged() {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (UserConfig.getInstance(a).isClientActivated()) {
                MessagesStorage.getInstance(a).refreshAllAlbumUnread(true);
            }
        }
    }

    /**
     * Null when the read failed; what was known before then stays.
     *
     * @param readCoversTopics reading the chat itself also reads its topics
     */
    public static Rows load(SQLiteDatabase database, long dialogId, boolean topics, boolean readCoversTopics, String indexedBy) {
        if (!enabled()) return Rows.EMPTY;
        SQLiteCursor cursor = null;
        try {
            // read_state alone isn't enough. A read on another device moves inbox_max first and read_state only after the
            // new count is out, and topic history from the server is stored as unread whether it was read or not
            String dialogRead = " AND mid > COALESCE((SELECT inbox_max FROM dialogs WHERE did = %1$d), 0)";
            String sql;
            if (topics) {
                String topicRead = " AND mid > COALESCE((SELECT max_read_id FROM topics WHERE did = messages_topics.uid AND topic_id = messages_topics.topic_id), 0)";
                sql = "SELECT t.mid, m.group_id, t.topic_id FROM (SELECT mid, uid, topic_id FROM messages_topics" + indexedBy
                        + " WHERE uid = %1$d" + topicRead + (readCoversTopics ? dialogRead : "") + " AND out = 0 AND read_state IN(0,2) ORDER BY mid DESC LIMIT %2$d) AS t"
                        + " INNER JOIN messages_v2 AS m ON m.mid = t.mid AND m.uid = t.uid WHERE m.group_id != 0";
            } else {
                sql = "SELECT mid, group_id, 0 FROM (SELECT mid, group_id FROM messages_v2" + indexedBy
                        + " WHERE uid = %1$d" + (DialogObject.isEncryptedDialog(dialogId) ? "" : dialogRead) + " AND out = 0 AND read_state IN(0,2) ORDER BY mid " + (DialogObject.isEncryptedDialog(dialogId) ? "ASC" : "DESC") + " LIMIT %2$d) WHERE group_id != 0";
            }
            cursor = database.queryFinalized(String.format(Locale.US, sql, dialogId, MAX_UNREAD_SCANNED));
            ArrayList<long[]> found = new ArrayList<>();
            while (cursor.next()) {
                found.add(new long[]{cursor.intValue(0), cursor.longValue(1), cursor.longValue(2)});
            }
            return found.isEmpty() ? Rows.EMPTY : new Rows(found);
        } catch (Throwable e) {
            FileLog.e(e);
            return null;
        } finally {
            if (cursor != null) {
                cursor.dispose();
            }
        }
    }

    /** The unread album items of one dialog. Immutable. */
    public static final class Rows {

        static final Rows EMPTY = new Rows(new ArrayList<>());

        final int[] mids;
        final long[] groupIds;
        final long[] topicIds;
        final int surplus;
        final HashMap<Long, Integer> surplusByTopic = new HashMap<>();

        Rows(ArrayList<long[]> found) {
            int size = found.size();
            mids = new int[size];
            groupIds = new long[size];
            topicIds = new long[size];
            HashSet<Long> groups = new HashSet<>();
            for (int i = 0; i < size; i++) {
                long[] row = found.get(i);
                mids[i] = (int) row[0];
                groupIds[i] = row[1];
                topicIds[i] = row[2];
                if (!groups.add(groupIds[i])) {
                    Integer topic = surplusByTopic.get(topicIds[i]);
                    surplusByTopic.put(topicIds[i], topic == null ? 1 : topic + 1);
                }
            }
            surplus = size - groups.size();
        }

        Rows without(long topicId, boolean allTopics, int maxId, boolean encrypted) {
            ArrayList<long[]> left = new ArrayList<>();
            for (int i = 0; i < mids.length; i++) {
                if (!allTopics && topicIds[i] != topicId || (encrypted ? mids[i] < maxId : mids[i] > maxId)) {
                    left.add(new long[]{mids[i], groupIds[i], topicIds[i]});
                }
            }
            return left.size() == mids.length ? this : new Rows(left);
        }
    }
}
