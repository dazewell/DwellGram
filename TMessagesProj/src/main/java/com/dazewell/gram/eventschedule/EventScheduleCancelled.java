package com.dazewell.gram.eventschedule;

import android.content.SharedPreferences;
import android.text.TextUtils;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.SQLite.SQLiteCursor;
import org.telegram.SQLite.SQLiteDatabase;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/**
 * Local copies of the scheduled messages a reply cancelled, for the Message Triggers page. The server deletes the
 * message for good, so its serialized form is taken from the scheduled table before the deletion reaches it.
 * Per account, never synced, the newest {@link #MAX} only.
 */
final class EventScheduleCancelled {

    private static final int MAX = 50;

    static final class Item {
        final String key;
        final EventScheduleEntry entry;
        /** server time of the cancellation */
        final int at;
        /** the message that caused it */
        final int replyId;
        /** empty when the message was not in the local database */
        final ArrayList<MessageObject> messages = new ArrayList<>();
        /** what the message itself was a reply to, if it is known here */
        MessageObject replyTo;
        private final JSONArray data;

        private Item(String key, JSONObject o) throws Exception {
            this.key = key;
            entry = EventScheduleEntry.fromJson(o.getString("entry"));
            at = o.getInt("at");
            replyId = o.optInt("reply");
            data = o.getJSONArray("data");
        }

        /** The text to copy, or null. An album has its caption on one of its messages. */
        CharSequence text() {
            for (int i = 0; i < messages.size(); i++) {
                MessageObject message = messages.get(i);
                if (!TextUtils.isEmpty(message.messageOwner.message)) return message.messageOwner.message;
                if (message.messageOwner.rich_message != null && !TextUtils.isEmpty(message.messageText)) return message.messageText.toString();
            }
            return null;
        }
    }

    private EventScheduleCancelled() {}

    private static SharedPreferences prefs(int account) {
        return ApplicationLoader.applicationContext.getSharedPreferences("eventschedule_cancelled_" + account, 0);
    }

    static boolean hasAny(int account) {
        return !prefs(account).getAll().isEmpty();
    }

    /** Must run before the deletion is processed: the storage queue keeps the read ahead of it. */
    static void save(int account, EventScheduleEntry entry) {
        final int generation = EventScheduleStore.currentGeneration(account);
        final int at = EventScheduleFollowUp.now(account);
        final String key = entry.key();
        final String entryJson = entry.toJson();
        final long dialogId = entry.dialogId;
        final int replyId = entry.replyId;
        final ArrayList<Integer> ids = new ArrayList<>(entry.serverIds);
        MessagesStorage storage = MessagesStorage.getInstance(account);
        storage.getStorageQueue().postRunnable(() -> {
            try {
                JSONArray data = new JSONArray();
                SQLiteDatabase database = storage.getDatabase();
                SQLiteCursor cursor = null;
                try {
                    cursor = database.queryFinalized("SELECT data, mid, date FROM scheduled_messages_v2 WHERE uid = " + dialogId
                            + " AND mid IN (" + TextUtils.join(",", ids) + ") ORDER BY mid");
                    while (cursor.next()) {
                        byte[] bytes = cursor.byteArrayValue(0);
                        if (bytes == null) continue;
                        data.put(new JSONObject().put("id", cursor.intValue(1)).put("date", cursor.intValue(2))
                                .put("tl", Base64.encodeToString(bytes, Base64.NO_WRAP)));
                    }
                } catch (Exception e) {
                    FileLog.e(e); // still listed, just without its content
                } finally {
                    if (cursor != null) cursor.dispose();
                }
                String json = new JSONObject().put("entry", entryJson).put("at", at).put("reply", replyId).put("data", data).toString();
                // the store's lock is the one a logout clears both files under
                synchronized (EventScheduleStore.class) {
                    if (EventScheduleStore.currentGeneration(account) != generation) return;
                    prefs(account).edit().putString(key, json).apply();
                }
                ArrayList<Item> items = list(account);
                for (int i = MAX; i < items.size(); i++) {
                    remove(account, items.get(i).key);
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    static void remove(int account, String key) {
        prefs(account).edit().remove(key).apply();
    }

    /** Called under the store's lock on logout. */
    static void clear(int account) {
        prefs(account).edit().clear().apply();
    }

    /** Newest first, without the messages; see {@link #loadMessages}. */
    static ArrayList<Item> list(int account) {
        ArrayList<Item> items = new ArrayList<>();
        for (Map.Entry<String, ?> e : prefs(account).getAll().entrySet()) {
            try {
                Item item = new Item(e.getKey(), new JSONObject((String) e.getValue()));
                if (item.entry != null) {
                    items.add(item);
                    continue;
                }
            } catch (Exception ex) {
                FileLog.e(ex);
            }
            remove(account, e.getKey());
        }
        items.sort((a, b) -> Integer.compare(b.at, a.at));
        return items;
    }

    /** On the storage queue. */
    static void loadMessages(int account, Item item) {
        long selfId = UserConfig.getInstance(account).getClientUserId();
        for (int i = 0; i < item.data.length(); i++) {
            NativeByteBuffer buffer = null;
            try {
                JSONObject o = item.data.getJSONObject(i);
                byte[] bytes = Base64.decode(o.getString("tl"), Base64.NO_WRAP);
                buffer = new NativeByteBuffer(bytes.length);
                buffer.writeBytes(bytes);
                buffer.rewind();
                MessageObject message = read(account, buffer, selfId, item.entry.dialogId, o.getInt("id"), o.getInt("date"));
                if (message == null) continue;
                message.scheduled = true;
                item.messages.add(message);
            } catch (Exception e) {
                FileLog.e(e);
            } finally {
                if (buffer != null) buffer.reuse();
            }
        }
        int replyToId = item.messages.isEmpty() ? 0 : replyToId(item.messages.get(0).messageOwner.reply_to);
        if (replyToId == 0) return;
        SQLiteCursor cursor = null;
        try {
            cursor = MessagesStorage.getInstance(account).getDatabase().queryFinalized("SELECT data, date FROM messages_v2 WHERE uid = "
                    + item.entry.dialogId + " AND mid = " + replyToId + " LIMIT 1");
            if (cursor.next()) {
                NativeByteBuffer buffer = cursor.byteBufferValue(0);
                if (buffer != null) {
                    item.replyTo = read(account, buffer, selfId, item.entry.dialogId, replyToId, cursor.intValue(1));
                    buffer.reuse();
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
        } finally {
            if (cursor != null) cursor.dispose();
        }
    }

    private static MessageObject read(int account, NativeByteBuffer buffer, long selfId, long dialogId, int id, int date) {
        TLRPC.Message message = TLRPC.Message.TLdeserialize(buffer, buffer.readInt32(false), false);
        if (message == null) return null;
        message.readAttachPath(buffer, selfId);
        message.id = id;
        message.date = date;
        message.dialog_id = dialogId;
        return new MessageObject(account, message, false, false);
    }

    // --- scheduling again ---

    /** The message in the same chat this one replied to, 0 for none. In a topic the header alone is not a reply. */
    private static int replyToId(TLRPC.MessageReplyHeader reply) {
        if (reply == null || reply.reply_to_peer_id != null || reply.reply_to_msg_id <= 0) return 0;
        return reply.forum_topic && reply.reply_to_top_id == 0 ? 0 : reply.reply_to_msg_id;
    }

    /** Polls, forwards and the like can't be rebuilt from a copy as they were. */
    static boolean canSchedule(Item item) {
        if (item.messages.isEmpty() || item.messages.size() != item.entry.serverIds.size()) return false;
        for (int i = 0; i < item.messages.size(); i++) {
            TLRPC.Message m = item.messages.get(i).messageOwner;
            if (m.fwd_from != null || m.via_bot_id != 0 || m.rich_message != null) return false;
            boolean media = isPhoto(m.media) || isDocument(m.media);
            if (!media && (!isText(m) || item.messages.size() > 1)) return false;
        }
        return true;
    }

    private static boolean isText(TLRPC.Message m) {
        return (m.media == null || m.media instanceof TLRPC.TL_messageMediaEmpty || m.media instanceof TLRPC.TL_messageMediaWebPage)
                && !TextUtils.isEmpty(m.message);
    }

    private static boolean isPhoto(TLRPC.MessageMedia media) {
        return media instanceof TLRPC.TL_messageMediaPhoto && media.photo instanceof TLRPC.TL_photo;
    }

    private static boolean isDocument(TLRPC.MessageMedia media) {
        return media instanceof TLRPC.TL_messageMediaDocument && media.document instanceof TLRPC.TL_document;
    }

    static void schedule(int account, Item item, boolean notify, int date, int repeatPeriod, long payStars) {
        final long dialogId = item.entry.dialogId;
        final TLRPC.MessageReplyHeader header = item.messages.get(0).messageOwner.reply_to;
        int topicId = 0;
        if (header != null && header.forum_topic) {
            topicId = header.reply_to_top_id != 0 ? header.reply_to_top_id : header.reply_to_msg_id;
        }
        MessageObject replyTo = item.replyTo;
        MessageObject topic = null;
        if (topicId != 0) {
            topic = topicStart(account, item, topicId);
            if (replyTo == null) replyTo = topic;
        } else if (replyTo != null && ChatObject.isForum(MessagesController.getInstance(account).getChat(-dialogId))) {
            topic = topicStart(account, item, 1); // the sender needs a topic for any reply in a forum
        }

        // sending clears the chat's draft, which here is some other text
        MediaDataController media = MediaDataController.getInstance(account);
        TLRPC.DraftMessage draft = media.getDraft(dialogId, topicId);

        int count = item.messages.size();
        long groupId = count > 1 ? Utilities.random.nextLong() : 0;
        for (int i = 0; i < count; i++) {
            MessageObject message = item.messages.get(i);
            TLRPC.Message m = message.messageOwner;
            HashMap<String, String> params = null;
            if (count > 1) {
                params = new HashMap<>();
                params.put("groupId", "" + groupId);
                if (i == count - 1) params.put("final", "1");
            }
            ArrayList<TLRPC.MessageEntity> entities = entities(account, m.entities);
            SendMessagesHelper.SendMessageParams p;
            if (isPhoto(m.media)) {
                p = SendMessagesHelper.SendMessageParams.of((TLRPC.TL_photo) m.media.photo, null, dialogId, replyTo, topic, m.message, entities,
                        null, params, notify, date, repeatPeriod, m.media.ttl_seconds, message, false, m.media.spoiler);
            } else if (isDocument(m.media)) {
                p = SendMessagesHelper.SendMessageParams.of((TLRPC.TL_document) m.media.document, null, m.attachPath, dialogId, replyTo, topic, m.message, entities,
                        null, params, notify, date, repeatPeriod, m.media.ttl_seconds, message, null, false, m.media.spoiler);
            } else {
                TLRPC.WebPage webPage = m.media instanceof TLRPC.TL_messageMediaWebPage ? m.media.webpage : null;
                // without a preview it stays without one
                p = SendMessagesHelper.SendMessageParams.of(m.message, dialogId, replyTo, topic, webPage, webPage != null, entities,
                        null, params, notify, date, repeatPeriod, null, false);
            }
            p.invert_media = m.invert_media;
            p.effect_id = m.effect;
            p.payStars = payStars;
            SendMessagesHelper.getInstance(account).sendMessage(p);
        }

        if (draft != null && !TextUtils.isEmpty(draft.message)) {
            media.saveDraft(dialogId, topicId, draft.message, draft.entities, null, null, null, draft.effect, draft.no_webpage, false);
        }
    }

    private static MessageObject topicStart(int account, Item item, int topicId) {
        TLRPC.TL_message m = new TLRPC.TL_message();
        m.id = topicId;
        m.message = "";
        m.dialog_id = item.entry.dialogId;
        m.peer_id = item.messages.get(0).messageOwner.peer_id;
        m.from_id = item.messages.get(0).messageOwner.from_id;
        MessageObject topic = new MessageObject(account, m, false, false);
        topic.isTopicMainMessage = true;
        return topic;
    }

    /** What the user formatted. Links, hashtags and the like are found again by the server. */
    private static ArrayList<TLRPC.MessageEntity> entities(int account, ArrayList<TLRPC.MessageEntity> from) {
        if (from == null || from.isEmpty()) return null;
        ArrayList<TLRPC.MessageEntity> out = new ArrayList<>();
        for (int i = 0; i < from.size(); i++) {
            TLRPC.MessageEntity e = from.get(i);
            if (e instanceof TLRPC.TL_messageEntityMentionName) {
                TLRPC.TL_inputMessageEntityMentionName mention = new TLRPC.TL_inputMessageEntityMentionName();
                mention.offset = e.offset;
                mention.length = e.length;
                mention.user_id = MessagesController.getInstance(account).getInputUser(((TLRPC.TL_messageEntityMentionName) e).user_id);
                if (mention.user_id instanceof TLRPC.TL_inputUserEmpty) continue;
                out.add(mention);
            } else if (!(e instanceof TLRPC.TL_messageEntityUrl || e instanceof TLRPC.TL_messageEntityEmail || e instanceof TLRPC.TL_messageEntityMention
                    || e instanceof TLRPC.TL_messageEntityHashtag || e instanceof TLRPC.TL_messageEntityCashtag || e instanceof TLRPC.TL_messageEntityBotCommand
                    || e instanceof TLRPC.TL_messageEntityPhone || e instanceof TLRPC.TL_messageEntityBankCard || e instanceof TLRPC.TL_messageEntityTonAddress
                    || e instanceof TLRPC.TL_messageEntityUnknown)) {
                out.add(e);
            }
        }
        return out;
    }
}
