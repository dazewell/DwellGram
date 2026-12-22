package com.dazewell.gram.search;

import android.text.TextUtils;
import android.util.SparseArray;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessageCustomParamsHelper;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;

/**
 * Voice and round video messages whose stored transcript matches a search. The server never sees transcripts made on
 * this device, so they are looked up locally and slotted into the server's pages.
 *
 * Server paging continues from the last row of the list, so a match waits here until the pages have passed it. That
 * also means rows already on screen never move. UI thread only, apart from the scan itself.
 */
public final class TranscriptMatches {

    /** Newest matches kept per search; a one-letter query must not build a row for every voice message ever cached. */
    private static final int MAX_MATCHES = 500;

    /** Row for the results list only: its text is the transcript, so it must never stand in for the real message. */
    private static final class Match extends MessageObject {
        private boolean shown;

        private Match(int account, TLRPC.Message message, boolean saved) {
            // no media check: it touches the disk for every row and a results row never asks
            super(account, message, null, null, null, null, null, true, false, 0, false, false, saved);
        }
    }

    private static final class Request {
        long dialogId; // 0 searches every chat of the folder
        long mergeDialogId;
        long topicId;
        long sender;
        int minDate, maxDate;
        boolean voice = true, round = true;
        int folderId;
        int chatTypes; // DialogsSearchAdapter.Filter flags
        String[] words;
        String query;
    }

    private final int account;
    private final ArrayList<Match> matches = new ArrayList<>();
    private volatile int generation;
    private boolean scanning;
    private final ArrayList<Runnable> waiting = new ArrayList<>();

    public TranscriptMatches(int account) {
        this.account = account;
    }

    public static boolean isMatch(MessageObject message) {
        return message instanceof Match;
    }

    public void clear() {
        generation++;
        scanning = false;
        waiting.clear();
        matches.clear();
    }

    public void startChat(String query, long dialogId, long mergeDialogId, long topicId, long sender, int minDate, int maxDate, TLRPC.MessagesFilter filter) {
        final Request request = new Request();
        request.dialogId = dialogId;
        request.mergeDialogId = mergeDialogId;
        request.topicId = topicId;
        request.sender = sender;
        request.minDate = minDate;
        request.maxDate = maxDate;
        if (filter != null && !(filter instanceof TLRPC.TL_inputMessagesFilterEmpty) && !(filter instanceof TLRPC.TL_inputMessagesFilterRoundVoice)) {
            request.voice = filter instanceof TLRPC.TL_inputMessagesFilterVoice;
            request.round = filter instanceof TLRPC.TL_inputMessagesFilterRoundVideo;
        }
        start(query, request);
    }

    public void startGlobal(String query, int folderId, int chatTypes) {
        final Request request = new Request();
        request.folderId = folderId;
        request.chatTypes = chatTypes;
        start(query, request);
    }

    private void start(String query, Request request) {
        clear();
        request.query = query == null ? "" : query.trim();
        request.words = words(request.query);
        if (request.words.length == 0 || !request.voice && !request.round) return;
        scanning = true;
        final int token = generation;
        MessagesStorage.getInstance(account).getStorageQueue().postRunnable(() -> {
            final ArrayList<Match> found = new ArrayList<>();
            final ArrayList<TLRPC.User> users = new ArrayList<>();
            final ArrayList<TLRPC.Chat> chats = new ArrayList<>();
            try {
                scan(request, token, found, users, chats);
            } catch (Throwable e) {
                FileLog.e(e);
            }
            // Always reported back, failures too: the server's results are waiting for it.
            AndroidUtilities.runOnUIThread(() -> {
                if (token != generation) return;
                MessagesController.getInstance(account).putUsers(users, true);
                MessagesController.getInstance(account).putChats(chats, true);
                matches.addAll(found);
                scanning = false;
                final ArrayList<Runnable> pages = new ArrayList<>(waiting);
                waiting.clear();
                for (Runnable page : pages) page.run();
            });
        });
    }

    /** Holds a page of server results back until the scan is done. A late page of an older search may wait too; it rejects itself. */
    public Runnable gate(Runnable page) {
        return () -> {
            if (scanning) {
                waiting.add(page);
            } else {
                page.run();
            }
        };
    }

    /** Matches the server did not return itself. */
    public int count() {
        return matches.size();
    }

    public boolean hasShown() {
        for (Match match : matches) {
            if (match.shown) return true;
        }
        return false;
    }

    public boolean contains(int id, boolean mergeDialog, long mergeDialogId) {
        for (Match match : matches) {
            if (match.getId() == id && (mergeDialogId != 0 && match.getDialogId() == mergeDialogId) == mergeDialog) return true;
        }
        return false;
    }

    public void remove(int id) {
        for (int i = matches.size() - 1; i >= 0; i--) {
            if (matches.get(i).getId() == id) matches.remove(i);
        }
    }

    /**
     * Adds every match the loaded pages have reached to a list just rebuilt from the server's results.
     * A migrated group's old chat follows the current one and pages on its own. Returns whether new rows appeared.
     */
    public boolean mergeIntoChat(ArrayList<MessageObject> results, SparseArray<MessageObject> server, SparseArray<MessageObject> mergeServer,
                                 long mergeDialogId, boolean ended, boolean mergeEnded) {
        final HashSet<Integer> ids = new HashSet<>();
        for (MessageObject message : results) ids.add(message.getId());
        boolean added = false;
        for (int i = 0; i < matches.size(); i++) {
            final Match match = matches.get(i);
            final int id = match.getId();
            // the list tells rows apart by id alone, so this has to as well
            if (!ids.add(id)) {
                matches.remove(i--);
                continue;
            }
            final boolean merge = mergeDialogId != 0 && match.getDialogId() == mergeDialogId;
            final boolean reached = merge
                    ? ended && (mergeEnded || mergeServer.size() > 0 && id > mergeServer.keyAt(0))
                    : ended || server.size() > 0 && id > server.keyAt(0);
            if (!reached) continue;
            int index = results.size();
            while (index > 0) {
                final MessageObject previous = results.get(index - 1);
                final boolean previousMerge = mergeDialogId != 0 && previous.getDialogId() == mergeDialogId;
                if (previousMerge == merge ? previous.getId() > id : merge) break;
                index--;
            }
            match.isSavedFiltered = true;
            results.add(index, match);
            added |= !match.shown;
            match.shown = true;
        }
        return added;
    }

    /** The same for the chat list's results, which are ordered by date and keep their earlier rows between pages. */
    public void mergeIntoGlobal(ArrayList<MessageObject> results, boolean ended) {
        final HashSet<String> server = new HashSet<>();
        for (MessageObject message : results) {
            if (!isMatch(message)) server.add(message.getDialogId() + "_" + message.getId());
        }
        final int lastDate = results.isEmpty() ? Integer.MAX_VALUE : results.get(results.size() - 1).messageOwner.date;
        for (int i = 0; i < matches.size(); i++) {
            final Match match = matches.get(i);
            final int deletedTo = MessagesController.getInstance(account).deletedHistory.get(match.getDialogId());
            if (server.contains(match.getDialogId() + "_" + match.getId()) || deletedTo != 0 && match.getId() <= deletedTo) {
                results.remove(match);
                matches.remove(i--);
                continue;
            }
            if (match.shown || !ended && match.messageOwner.date <= lastDate) continue;
            int index = results.size();
            while (index > 0 && results.get(index - 1).messageOwner.date < match.messageOwner.date) index--;
            results.add(index, match);
            match.shown = true;
        }
    }

    /** Takes the matches with ids from {@code minId} up, newest first. */
    public ArrayList<MessageObject> takeFrom(int minId) {
        final ArrayList<MessageObject> taken = new ArrayList<>();
        for (int i = 0; i < matches.size(); i++) {
            if (matches.get(i).getId() >= minId) taken.add(matches.remove(i--));
        }
        return taken;
    }

    private void scan(Request request, int token, ArrayList<Match> found, ArrayList<TLRPC.User> users, ArrayList<TLRPC.Chat> chats) throws Exception {
        final MessagesStorage storage = MessagesStorage.getInstance(account);
        final String dialogs = request.dialogId == 0
                ? "SELECT did FROM dialogs WHERE folder_id = " + request.folderId
                : request.dialogId + (request.mergeDialogId != 0 ? "," + request.mergeDialogId : "");
        // Voice and round rows come from the media indexes; a topic's history is only listed in media_topics.
        // The unary plus keeps the planner on media_v4's (uid, type) index instead of walking all media of a chat.
        final String media = " WHERE uid IN (" + dialogs + ") AND type = " + MediaDataController.MEDIA_AUDIO + " AND +mid > 0";
        final String sql = "SELECT m.data, m.mid, m.uid, m.date, m.read_state, m.custom_params FROM ("
                + "SELECT mid, uid FROM media_v4" + media + " UNION SELECT mid, uid FROM media_topics" + media
                + ") v CROSS JOIN messages_v2 m ON m.mid = v.mid AND m.uid = v.uid WHERE m.custom_params IS NOT NULL";
        final ArrayList<TLRPC.Message> messages = new ArrayList<>();
        SQLiteCursor cursor = null;
        try {
            cursor = storage.getDatabase().queryFinalized(sql);
            while (cursor.next()) {
                if (token != generation) return;
                final String transcript = transcript(cursor.byteBufferValue(5));
                if (TextUtils.isEmpty(transcript) || !matches(transcript, request.words)) continue;
                final NativeByteBuffer data = cursor.byteBufferValue(0);
                if (data == null) continue;
                TLRPC.Message message = null;
                try {
                    message = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                    if (message != null) message.readAttachPath(data, UserConfig.getInstance(account).getClientUserId());
                } catch (Exception e) {
                    FileLog.e(e); // one unreadable row must not cost the others
                    message = null;
                } finally {
                    data.reuse();
                }
                if (message == null) continue;
                message.id = cursor.intValue(1);
                message.dialog_id = cursor.longValue(2);
                message.date = cursor.intValue(3);
                MessageObject.setUnreadFlags(message, cursor.intValue(4));
                if (!accepts(request, message)) continue;
                message.message = transcript;
                message.entities = new ArrayList<>();
                // a quoted text with the same word would be shown instead of the transcript
                if (message.reply_to != null) message.reply_to.quote_text = null;
                messages.add(message);
            }
        } finally {
            if (cursor != null) cursor.dispose();
        }

        Collections.sort(messages, (a, b) -> {
            if (request.dialogId == 0) return Integer.compare(b.date, a.date);
            if (a.dialog_id != b.dialog_id) return a.dialog_id == request.dialogId ? -1 : 1;
            return Integer.compare(b.id, a.id);
        });
        final ArrayList<Long> userIds = new ArrayList<>();
        final ArrayList<Long> chatIds = new ArrayList<>();
        final ArrayList<Long> emojiIds = new ArrayList<>();
        for (int i = 0, count = Math.min(messages.size(), MAX_MATCHES); i < count; i++) {
            if (token != generation) return;
            final TLRPC.Message message = messages.get(i);
            MessagesStorage.addUsersAndChatsFromMessage(message, userIds, chatIds, emojiIds);
            MessagesStorage.addLoadPeerInfo(message.peer_id, userIds, chatIds);
            final Match match = new Match(account, message, message.dialog_id == UserConfig.getInstance(account).getClientUserId());
            match.caption = message.message; // round videos never get one of their own
            match.setQuery(request.query);
            if (!match.hasHighlightedWords()) {
                String longest = "";
                for (String word : request.words) {
                    if (word.length() > longest.length()) longest = word;
                }
                match.setQuery(asWritten(message.message, longest));
            }
            found.add(match);
        }
        if (!userIds.isEmpty()) storage.getUsersInternal(userIds, users);
        if (!chatIds.isEmpty()) storage.getChatsInternal(TextUtils.join(",", chatIds), chats);
    }

    private static String transcript(NativeByteBuffer params) {
        if (params == null) return null;
        final TLRPC.Message holder = new TLRPC.TL_message();
        try {
            MessageCustomParamsHelper.readLocalParams(holder, params);
        } catch (Exception e) {
            FileLog.e(e);
            return null;
        } finally {
            params.reuse();
        }
        return holder.voiceTranscription;
    }

    private boolean accepts(Request request, TLRPC.Message message) {
        final boolean round = MessageObject.isRoundVideoMessage(message);
        if (round ? !request.round : !request.voice) return false;
        // Search date bounds are exclusive, see DmSearchDates.
        if (request.minDate != 0 && message.date <= request.minDate || request.maxDate != 0 && message.date >= request.maxDate) return false;
        final long selfId = UserConfig.getInstance(account).getClientUserId();
        if (request.sender != 0) {
            long from = MessageObject.getFromChatId(message);
            if (from == 0) from = message.out ? selfId : message.dialog_id;
            if (from != request.sender) return false;
        }
        if (request.chatTypes != 0) {
            final int type = message.dialog_id > 0 ? 8 : message.post ? 2 : 4;
            if ((request.chatTypes & type) == 0) return false;
        }
        return request.topicId == 0 || inTopic(request.topicId, message, selfId);
    }

    /** A "topic" is a Saved Messages chat, a channel's direct chat, a forum topic or the root of a comment thread. */
    private boolean inTopic(long topicId, TLRPC.Message message, long selfId) {
        if (message.dialog_id == selfId) return MessageObject.getSavedDialogId(selfId, message) == topicId;
        final TLRPC.Chat chat = DialogObject.isChatDialog(message.dialog_id) ? MessagesController.getInstance(account).getChat(-message.dialog_id) : null;
        if (ChatObject.isMonoForum(chat)) return MessageObject.getMonoForumTopicId(message) == topicId;
        if (ChatObject.isForum(chat)) return MessageObject.getTopicId(account, message, true) == topicId;
        if (message.reply_to == null) return false;
        return (message.reply_to.reply_to_top_id != 0 ? message.reply_to.reply_to_top_id : message.reply_to.reply_to_msg_id) == topicId;
    }

    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    /** The word as the transcript spells it, so a row found as "елка" still highlights "ёлка". */
    private static String asWritten(String transcript, String word) {
        final String text = normalize(transcript);
        final int at = find(text, word);
        return at < 0 || text.length() != transcript.length() ? word : transcript.substring(at, at + word.length());
    }

    private static String[] words(String query) {
        // hashtags and usernames are looked up as such, nobody says them out loud
        if (query.isEmpty() || "#$@".indexOf(query.charAt(0)) >= 0) return new String[0];
        final ArrayList<String> words = new ArrayList<>();
        for (String word : normalize(query).split("[^\\p{L}\\p{N}\\p{M}]+")) {
            if (!word.isEmpty()) words.add(word);
        }
        return words.toArray(new String[0]);
    }

    /** Every word has to start a word of the transcript, in any order, which is how the server matches text. */
    private static boolean matches(String transcript, String[] words) {
        final String text = normalize(transcript);
        for (String word : words) {
            if (find(text, word) < 0) return false;
        }
        return true;
    }

    private static int find(String text, String word) {
        final boolean anywhere = !separatesWords(word.codePointAt(0));
        int at = text.indexOf(word);
        while (at > 0 && !anywhere && isWordPart(text.codePointBefore(at))) at = text.indexOf(word, at + 1);
        return at;
    }

    private static boolean isWordPart(int codePoint) {
        if (Character.isLetterOrDigit(codePoint)) return separatesWords(codePoint);
        final int type = Character.getType(codePoint);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK;
    }

    private static boolean separatesWords(int codePoint) {
        switch (Character.UnicodeScript.of(codePoint)) {
            case HAN:
            case HIRAGANA:
            case KATAKANA:
            case THAI:
            case LAO:
            case KHMER:
            case MYANMAR:
                return false;
            default:
                return true;
        }
    }
}
