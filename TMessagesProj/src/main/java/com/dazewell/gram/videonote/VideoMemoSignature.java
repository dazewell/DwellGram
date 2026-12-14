package com.dazewell.gram.videonote;

import android.os.SystemClock;
import android.text.TextUtils;

import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.VideoEditedInfo;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ChatActivity;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.HashSet;

import xyz.nextalone.nagram.NaConfig;

/**
 * #text-memo-signature: once a video memo has gone out, the text memo signature follows it as a message of its own. Under
 * Infinite Recording every 60-second segment is its own message, so the signature waits for the whole series.
 *
 * The signature is sent only after the server has taken every clip of the series. Sent any earlier it would overtake
 * them, since a round video is a message only once its upload ends. A series counts the clips it handed off (each
 * rollover, and the last clip or a cancel ending it) against the videos the server confirms in the memo's dialog,
 * by server id: SendMessagesHelper posts messageReceivedByServer twice for one send. Any outgoing round video there
 * counts, not only the memo's: SendMessagesHelper hands out no id at the handoff to match on, and another one sent there
 * in the same minutes is rare. A spoilered take goes out as a plain spoiler video, so those count too.
 *
 * A spoilered take is a plain video, which takes a caption, so the signature rides on it instead of following. Spoiler
 * and Infinite Recording exclude each other, so that take is the whole memo. Only when the series has nothing else still
 * uploading: a caption can't wait for an earlier memo's clips, so then the signature follows them as before.
 *
 * The signature replies to the series' first clip: the confirmed one with the lowest server id, which is the earliest in
 * the chat even when a later clip's upload finished first. By the time it goes out every clip is confirmed, so that id
 * is always known.
 *
 * Keyed by account and dialog. UI thread only: the recorder's states, the send and messageReceivedByServer all arrive
 * on it. Nothing is persisted, so a process death mid-upload loses the signature, never a clip.
 */
public final class VideoMemoSignature {

    // A series whose clips stop being confirmed this long (a failed or scheduled send) is dropped, rather than let a
    // later round video in the same chat set it off
    private static final long STALE_MS = 15 * 60_000L;

    private static final class Series {
        final int account;
        final long dialogId;
        final long userId; // the login that recorded it: an account slot can be signed into another user meanwhile
        int queued;
        final HashSet<Integer> confirmed = new HashSet<>();
        TLRPC.Message first; // the confirmed clip with the lowest server id, which the signature replies to
        boolean ended;
        // the signature already went out as the caption of the series' last clip; a later clip clears it, a memo that
        // joins and sends nothing doesn't
        boolean captioned;
        long touched;

        Series(int account, long dialogId) {
            this.account = account;
            this.dialogId = dialogId;
            this.userId = UserConfig.getInstance(account).getClientUserId();
        }
    }

    private static final HashMap<String, Series> series = new HashMap<>();
    private static final boolean[] observing = new boolean[UserConfig.MAX_ACCOUNT_COUNT];
    // The memo being recorded, and whether its own camera start has been seen: a second start in that chat is a new,
    // ordinary recording
    private static WeakReference<ChatActivity> recordingChat;
    private static Series recording;
    private static boolean startSeen;
    // The spoiler clip given the signature as its caption, until ChatActivity.sendMedia reports it sent: a paid-message
    // prompt can still cancel the send in between
    private static VideoEditedInfo captionedClip;

    private static final NotificationCenter.NotificationCenterDelegate observer = (id, account, args) -> {
        if (id == NotificationCenter.audioRecordTooShort) {
            // A take under 800 ms is dropped with no send and no cancel state, which would leave the series open. Only
            // the memo chat's own camera (true marks a video, the guid its chat), never a voice message's drop.
            ChatActivity chat = recordingChat != null ? recordingChat.get() : null;
            if (recording != null && recording.account == account && chat != null && args.length > 1
                    && args[0] instanceof Integer && Boolean.TRUE.equals(args[1]) && (Integer) args[0] == chat.getClassGuid()) {
                endRecording();
            }
            return;
        }
        if (id != NotificationCenter.messageReceivedByServer) {
            return;
        }
        boolean scheduled = args.length > 6 && args[6] instanceof Boolean && (Boolean) args[6];
        long dialogId = args.length > 3 && args[3] instanceof Long ? (Long) args[3] : 0L;
        int serverId = args.length > 1 && args[1] instanceof Integer ? (Integer) args[1] : 0;
        TLRPC.Message message = args.length > 2 && args[2] instanceof TLRPC.Message ? (TLRPC.Message) args[2] : null;
        if (scheduled || dialogId == 0 || serverId == 0 || message == null
                || !MessageObject.isRoundVideoMessage(message) && !isSpoilerVideo(message)) {
            return;
        }
        Series s = series.get(key(account, dialogId));
        if (s == null) {
            return;
        }
        if (s != recording && isStale(s)) {
            remove(s);
            return;
        }
        if (!s.confirmed.add(serverId)) {
            return; // the second post for the same send
        }
        if (s.first == null || serverId < s.first.id) {
            s.first = message;
        }
        s.touched = SystemClock.elapsedRealtime();
        check(s);
    };

    private VideoMemoSignature() {
    }

    // RoundSpoiler.asVideo's take: a plain video, marked as a spoiler
    private static boolean isSpoilerVideo(TLRPC.Message message) {
        TLRPC.MessageMedia media = MessageObject.getMedia(message);
        return media != null && media.spoiler && MessageObject.isVideoMessage(message);
    }

    public static boolean isEnabled() {
        return NaConfig.INSTANCE.getVideoMemoSignature().Bool();
    }

    private static String key(int account, long dialogId) {
        return account + ":" + dialogId;
    }

    private static boolean isStale(Series s) {
        return SystemClock.elapsedRealtime() - s.touched > STALE_MS;
    }

    private static boolean isRecordingChat(ChatActivity chat) {
        return recording != null && recordingChat != null && recordingChat.get() == chat;
    }

    /** VideoNoteShortcut.onChatOpened, just before the shortcut starts the camera in this chat. */
    static void onMemoStarting(ChatActivity chat) {
        endRecording(true); // whatever the last memo left open has ended
        if (!isEnabled()) {
            return;
        }
        int account = chat.getCurrentAccount();
        String key = key(account, chat.getDialogId());
        Series s = series.get(key);
        if (s != null && (isStale(s) || s.userId != UserConfig.getInstance(account).getClientUserId())) {
            remove(s);
            s = null;
        }
        if (s == null) {
            s = new Series(account, chat.getDialogId());
            series.put(key, s);
        }
        // A memo started while the last one's clips still upload joins its series: one signature after both
        s.ended = false;
        s.touched = SystemClock.elapsedRealtime();
        recording = s;
        recordingChat = new WeakReference<>(chat);
        startSeen = false;
        observe(account);
    }

    /** VideoNoteShortcut.onChatOpened, when the camera didn't start after all. */
    static void onMemoFailed(ChatActivity chat) {
        if (isRecordingChat(chat)) {
            endRecording();
        }
    }

    /** VideoNoteShortcut.onRecordVideoState, for every chat, locked or not. */
    static void onRecordVideoState(ChatActivity chat, int state) {
        if (!isRecordingChat(chat)) {
            return;
        }
        if (state == 0) {
            if (startSeen) {
                // The memo's clip never reached a send by any path seen here, and this is a new recording
                endRecording(true);
            } else {
                startSeen = true;
            }
        } else if (state == 6) {
            // An Infinite Recording rollover hands the finished segment to sendMediaKeepRecording
            recording.queued++;
            recording.captioned = false;
            recording.touched = SystemClock.elapsedRealtime();
        } else if (state == 2 || state == 5) {
            // Discarded: whatever segments already went out still make a series
            endRecording();
        }
    }

    /**
     * InstantCameraView.send(4), just before a spoilered take goes to ChatActivity.sendMedia: the memo's signature
     * becomes the take's caption, when this is the memo's own chat and nothing earlier in its series still uploads.
     */
    public static void captionSpoiler(Object delegate, MediaController.PhotoEntry entry, VideoEditedInfo info) {
        if (!(delegate instanceof ChatActivity) || !isRecordingChat((ChatActivity) delegate)) {
            return; // another chat's send leaves the memo's pending clip alone
        }
        captionedClip = null;
        if (!isEnabled() || entry == null || info == null || !TextUtils.isEmpty(entry.caption)) {
            return;
        }
        Series s = recording;
        if (s.confirmed.size() < s.queued || UserConfig.getInstance(s.account).getClientUserId() != s.userId) {
            return; // an earlier memo's clips still upload: the signature follows them as a message
        }
        TextMemoSignature signature = TextMemoSignature.load();
        if (signature.text.isEmpty()
                || signature.text.length() > MessagesController.getInstance(s.account).getCaptionMaxLengthLimit()) {
            return;
        }
        entry.caption = signature.text;
        entry.entities = signature.addEntities(s.account, 0, null);
        captionedClip = info;
    }

    /** VideoNoteShortcut.onMediaSent: ChatActivity.sendMedia has handed a clip to SendMessagesHelper. */
    static void onMediaSent(ChatActivity chat, VideoEditedInfo info, int scheduleDate) {
        // Not only roundVideo: RoundSpoiler.asVideo sends a spoilered take as a plain video
        if (info == null || !isRecordingChat(chat)) {
            return; // another chat's send, which a paid-message prompt can let land in between, leaves the marker alone
        }
        boolean captioned = info == captionedClip;
        captionedClip = null;
        if (captioned) {
            recording.captioned = true;
        } else if (scheduleDate == 0) {
            recording.captioned = false; // an uncaptioned clip ends the series now, so the signature follows it
        }
        if (scheduleDate == 0) {
            recording.queued++;
        }
        // A scheduled clip is confirmed only as a scheduled message, so it isn't counted. The series still ends: clips
        // already uploading, this memo's or one it joined, keep their signature.
        endRecording();
    }

    private static void endRecording() {
        endRecording(false);
    }

    // Abandoned: noticed only once something else started, so the memo may have stopped long ago. A series idle past
    // STALE_MS is dropped then, rather than sent at the start of an unrelated recording.
    private static void endRecording(boolean abandoned) {
        Series s = recording;
        recording = null;
        recordingChat = null;
        captionedClip = null;
        if (s != null && abandoned && isStale(s)) {
            remove(s);
        } else if (s != null) {
            s.ended = true;
            s.touched = SystemClock.elapsedRealtime();
            check(s);
        }
    }

    private static void check(Series s) {
        if (s == recording || !s.ended) {
            return;
        }
        if (s.queued == 0) {
            remove(s); // nothing went out
        } else if (s.confirmed.size() >= s.queued) {
            remove(s);
            if (!s.captioned) {
                send(s);
            }
        }
    }

    private static void send(Series s) {
        int account = s.account;
        long dialogId = s.dialogId;
        if (!isEnabled() || !UserConfig.getInstance(account).isClientActivated()
                || UserConfig.getInstance(account).getClientUserId() != s.userId) {
            return;
        }
        TextMemoSignature signature = TextMemoSignature.load();
        if (signature.text.isEmpty()) {
            return;
        }
        MessageObject replyTo = s.first != null ? new MessageObject(account, s.first, false, false) : null;
        TextMemoPhotos.sendPart(AccountInstance.getInstance(account), signature.text,
                signature.addEntities(account, 0, null), dialogId, replyTo);
    }

    private static void observe(int account) {
        if (!observing[account]) {
            observing[account] = true;
            NotificationCenter.getInstance(account).addObserver(observer, NotificationCenter.messageReceivedByServer);
            NotificationCenter.getInstance(account).addObserver(observer, NotificationCenter.audioRecordTooShort);
        }
    }

    private static void remove(Series s) {
        series.remove(key(s.account, s.dialogId));
        for (Series other : series.values()) {
            if (other.account == s.account) {
                return;
            }
        }
        if (observing[s.account]) {
            observing[s.account] = false;
            NotificationCenter.getInstance(s.account).removeObserver(observer, NotificationCenter.messageReceivedByServer);
            NotificationCenter.getInstance(s.account).removeObserver(observer, NotificationCenter.audioRecordTooShort);
        }
    }
}
