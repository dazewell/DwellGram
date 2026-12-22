package com.dazewell.gram.chattimezone;

import android.content.SharedPreferences;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;

import java.util.HashMap;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads/writes a per-contact "chat time zone" embedded inside the existing
 * private Notes ({@link TLRPC.UserFull#note}). The marker is invisible to the
 * user when viewing the notes and consumes a minimal number of characters of
 * the server-imposed notes length budget.
 *
 * Marker format (stored at end of note): {@code U+200B} (ZWSP) followed by the
 * payload until end of text. Payload is one of:
 *   - {@code +HHMM} / {@code -HHMM} fixed offset (5 chars, e.g. {@code +0530})
 *   - {@code Z} / {@code UTC}
 *   - any IANA id (e.g. {@code Europe/Berlin})
 *
 * <p>Group chats (basic groups and megagroups) have no Notes, so their time
 * zone is stored locally only, in the same SharedPreferences store keyed by
 * dialog id (negative for groups, so the key spaces never collide). Broadcast
 * channels are not supported -- there is no single counterpart whose local
 * time would be meaningful.
 */
public final class ChatTimeZoneController {

    public static final char MARKER = '\u200B';
    /** Conservative reservation hint used by note-length budgeting when no TZ is set yet. */
    public static final int MARKER_RESERVED_BYTES = 1 + 32;

    private static final Pattern OFFSET_PATTERN = Pattern.compile("^([+\\-])(\\d{2}):?(\\d{2})?$");

    /** Lightweight per-account map of {@code dialogId -> payload}. Backed by
     *  SharedPreferences. For users (positive keys) this is a cache of the
     *  note-embedded payload so dialog-list pills can render before UserFull is
     *  loaded; for groups (negative keys) it is the source of truth. */
    private static final HashMap<Integer, HashMap<Long, String>> CACHE = new HashMap<>();
    private static final HashMap<Integer, Boolean> CACHE_LOADED = new HashMap<>();

    private ChatTimeZoneController() {}

    private static String prefsName(int account) {
        return "chattimezone_" + account;
    }

    private static synchronized HashMap<Long, String> cache(int account) {
        HashMap<Long, String> m = CACHE.get(account);
        if (m == null) {
            m = new HashMap<>();
            CACHE.put(account, m);
        }
        if (!Boolean.TRUE.equals(CACHE_LOADED.get(account))) {
            try {
                SharedPreferences sp = ApplicationLoader.applicationContext
                        .getSharedPreferences(prefsName(account), 0);
                for (java.util.Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                    Object v = e.getValue();
                    if (v instanceof String) {
                        try { m.put(Long.parseLong(e.getKey()), (String) v); } catch (NumberFormatException ignore) {}
                    }
                }
            } catch (Throwable ignore) {}
            CACHE_LOADED.put(account, Boolean.TRUE);
        }
        return m;
    }

    public static synchronized void warmCache(int account) {
        cache(account);
    }

    /** Every dialog with a stored setting, as a copy (#special-chats). */
    public static synchronized java.util.Set<Long> dialogs(int account) {
        return new java.util.HashSet<>(cache(account).keySet());
    }

    /**
     * The groups' stored payloads, for the settings export (#settings-backup). People are left out: theirs live in the
     * contact's note, which Telegram syncs. Told apart by id alone, as a group that isn't loaded yet still counts.
     */
    public static synchronized java.util.Map<Long, String> exportGroups(int account) {
        HashMap<Long, String> groups = new HashMap<>();
        for (java.util.Map.Entry<Long, String> e : cache(account).entrySet()) {
            if (org.telegram.messenger.DialogObject.isChatDialog(e.getKey()) && parsePayload(e.getValue()) != null) groups.put(e.getKey(), e.getValue());
        }
        return groups;
    }

    private static synchronized void putCache(int account, long dialogId, @Nullable String payload) {
        HashMap<Long, String> m = cache(account);
        SharedPreferences.Editor ed;
        try {
            ed = ApplicationLoader.applicationContext.getSharedPreferences(prefsName(account), 0).edit();
        } catch (Throwable t) { ed = null; }
        if (payload == null || payload.isEmpty()) {
            m.remove(dialogId);
            if (ed != null) ed.remove(Long.toString(dialogId));
        } else {
            m.put(dialogId, payload);
            if (ed != null) ed.putString(Long.toString(dialogId), payload);
        }
        if (ed != null) ed.apply();
    }

    /** Returns the persisted payload string for a user, or {@code null} if not configured. */
    @Nullable
    public static synchronized String getCachedPayload(int account, long userId) {
        if (userId <= 0) return null;
        return cache(account).get(userId);
    }

    /**
     * Locate the last U+200B in the note that is followed by a parseable timezone
     * payload AND nothing else (only trailing whitespace allowed). U+200B can
     * legitimately appear in user-pasted text, so we anchor on the LAST occurrence
     * and require the rest of the note to be just the payload -- otherwise stripping
     * the marker would silently truncate user content following it.
     * Returns the marker index, or -1 if no valid marker is found.
     */
    private static int findValidMarkerIndex(@Nullable CharSequence noteText) {
        if (noteText == null) return -1;
        int idx = TextUtils.lastIndexOf(noteText, MARKER);
        while (idx >= 0) {
            String tail = noteText.subSequence(idx + 1, noteText.length()).toString();
            // Reject when there is non-whitespace content after the payload line --
            // we never write such notes, so this protects against accidental truncation.
            String payload;
            int nl = tail.indexOf('\n');
            if (nl >= 0) {
                payload = tail.substring(0, nl);
                String rest = tail.substring(nl + 1);
                if (!rest.trim().isEmpty()) {
                    idx = idx > 0 ? TextUtils.lastIndexOf(noteText, MARKER, idx - 1) : -1;
                    continue;
                }
            } else {
                payload = tail;
            }
            payload = payload.trim();
            if (!payload.isEmpty() && parsePayload(payload) != null) {
                return idx;
            }
            // Try an earlier occurrence (rare: pasted ZWSP after a real marker).
            idx = idx > 0 ? TextUtils.lastIndexOf(noteText, MARKER, idx - 1) : -1;
        }
        return -1;
    }

    /** Strip the time-zone marker and payload from a note text for user display. */
    public static CharSequence stripMarker(@Nullable CharSequence noteText) {
        if (noteText == null) return null;
        int idx = findValidMarkerIndex(noteText);
        if (idx < 0) return noteText;
        // trim a leading newline before the marker if present
        int cut = idx;
        if (cut > 0 && noteText.charAt(cut - 1) == '\n') cut--;
        return noteText.subSequence(0, cut);
    }

    /** Extracts the raw payload after the marker; returns null if absent or invalid. */
    @Nullable
    public static String extractPayload(@Nullable CharSequence noteText) {
        if (noteText == null) return null;
        int idx = findValidMarkerIndex(noteText);
        if (idx < 0) return null;
        String payload = noteText.subSequence(idx + 1, noteText.length()).toString();
        int nl = payload.indexOf('\n');
        if (nl >= 0) payload = payload.substring(0, nl);
        payload = payload.trim();
        return payload.isEmpty() ? null : payload;
    }

    /**
     * Parse a payload to a {@link TimeZone}. Accepts IANA ids, {@code Z},
     * {@code UTC}, and {@code ±HHMM} / {@code ±HH:MM}.
     */
    @Nullable
    public static TimeZone parsePayload(@Nullable String payload) {
        if (payload == null) return null;
        payload = payload.trim();
        if (payload.isEmpty()) return null;
        if ("Z".equalsIgnoreCase(payload) || "UTC".equalsIgnoreCase(payload) || "GMT".equalsIgnoreCase(payload)) {
            return TimeZone.getTimeZone("UTC");
        }
        Matcher m = OFFSET_PATTERN.matcher(payload);
        if (m.matches()) {
            int sign = "-".equals(m.group(1)) ? -1 : 1;
            int hh = Integer.parseInt(m.group(2));
            int mm = m.group(3) != null ? Integer.parseInt(m.group(3)) : 0;
            // UTC offset range is ±14:00 exactly; +14:30 etc. don't exist.
            if (hh > 14 || (hh == 14 && mm > 0) || mm >= 60) return null;
            String id = String.format(Locale.US, "GMT%s%02d:%02d", sign < 0 ? "-" : "+", hh, mm);
            return TimeZone.getTimeZone(id);
        }
        // Try as IANA id; getTimeZone returns GMT if unknown -> reject that.
        TimeZone tz = TimeZone.getTimeZone(payload);
        if ("GMT".equals(tz.getID()) && !"GMT".equalsIgnoreCase(payload)) return null;
        return tz;
    }

    /**
     * Encodes a {@link TimeZone} for storage. Prefers fixed-offset form when
     * the zone has no DST, otherwise stores the full IANA id verbatim. Truncating
     * the id would yield an unparseable value, so length budgeting is left to the
     * caller via {@link #adjustedNoteLimit(int, long, int)}.
     */
    public static String encodePayload(TimeZone tz) {
        if (tz == null) return "";
        if (!tz.useDaylightTime()) {
            int offsetMinutes = tz.getRawOffset() / 60000;
            int sign = offsetMinutes < 0 ? -1 : 1;
            int abs = Math.abs(offsetMinutes);
            int hh = abs / 60;
            int mm = abs % 60;
            return String.format(Locale.US, "%s%02d%02d", sign < 0 ? "-" : "+", hh, mm);
        }
        return tz.getID();
    }

    /** Look up the TZ for a user dialog id (peer userId). */
    @Nullable
    public static TimeZone getForUser(int currentAccount, long userId) {
        if (userId <= 0) return null; // 1:1 only
        TLRPC.UserFull full = MessagesController.getInstance(currentAccount).getUserFull(userId);
        if (full != null && full.note != null) {
            String payload = extractPayload(full.note.text);
            // Opportunistically refresh the cache so cold-start renders without UserFull.
            String cached = cache(currentAccount).get(userId);
            if (!TextUtils.equals(payload, cached)) {
                putCache(currentAccount, userId, payload);
            }
            return parsePayload(payload);
        }
        // Fall back to the persisted cache while UserFull is not yet loaded.
        return parsePayload(cache(currentAccount).get(userId));
    }

    /**
     * True when the dialog is a group chat eligible for a (local-only) time
     * zone: a basic group or a megagroup. Broadcast channels and encrypted
     * chats (bit 62 set in their encoded dialog id) are rejected.
     */
    public static boolean isGroupDialog(int currentAccount, long dialogId) {
        if (dialogId >= 0 || org.telegram.messenger.DialogObject.isEncryptedDialog(dialogId)) return false;
        TLRPC.Chat chat = MessagesController.getInstance(currentAccount).getChat(-dialogId);
        return chat != null && !org.telegram.messenger.ChatObject.isChannelAndNotMegaGroup(chat);
    }

    @Nullable
    public static TimeZone getForDialog(int currentAccount, long dialogId) {
        if (org.telegram.messenger.DialogObject.isUserDialog(dialogId)) {
            // 1:1 user dialogs carry the payload inside the UserFull note.
            return getForUser(currentAccount, dialogId);
        }
        if (isGroupDialog(currentAccount, dialogId)) {
            // Groups have no Notes -- the local store is the source of truth.
            return parsePayload(cache(currentAccount).get(dialogId));
        }
        return null;
    }

    /**
     * Persists a group's time zone in the local store. Pass {@code null} to
     * remove. Unlike {@link #save}, nothing is synced to Telegram -- groups
     * have no Notes to embed the payload in.
     */
    public static void saveLocal(int currentAccount, long dialogId, @Nullable TimeZone tz) {
        putCache(currentAccount, dialogId, tz != null ? encodePayload(tz) : null);
        NotificationCenter.getInstance(currentAccount).postNotificationName(
                NotificationCenter.chatTimeZoneChanged, dialogId);
    }

    /**
     * Saves a time zone for any supported dialog, routing to the note-backed
     * store for users and the local store for groups. Returns false when the
     * dialog is unsupported or the user save could not be issued yet.
     */
    public static boolean saveForDialog(int currentAccount, long dialogId, @Nullable TimeZone tz) {
        if (org.telegram.messenger.DialogObject.isUserDialog(dialogId)) {
            return save(currentAccount, dialogId, tz);
        }
        if (isGroupDialog(currentAccount, dialogId)) {
            saveLocal(currentAccount, dialogId, tz);
            return true;
        }
        return false;
    }

    /** Display name of the dialog's counterpart: user first name or group title. */
    public static String getDialogName(int currentAccount, long dialogId) {
        if (dialogId > 0) {
            TLRPC.User user = MessagesController.getInstance(currentAccount).getUser(dialogId);
            if (user != null) return org.telegram.messenger.UserObject.getFirstName(user);
        } else {
            TLRPC.Chat chat = MessagesController.getInstance(currentAccount).getChat(-dialogId);
            if (chat != null && chat.title != null) return chat.title;
        }
        return "";
    }

    /**
     * Persists a time zone for the given user, rewriting the existing note's
     * marker. Pass {@code null} to remove. Returns true when a network request
     * was issued. The local userInfo is updated immediately.
     */
    public static boolean save(int currentAccount, long userId, @Nullable TimeZone tz) {
        TLRPC.UserFull full = MessagesController.getInstance(currentAccount).getUserFull(userId);
        if (full == null) return false;

        CharSequence existing = full.note != null && full.note.text != null ? full.note.text : "";
        CharSequence cleaned = stripMarker(existing);
        StringBuilder rebuilt = new StringBuilder(cleaned);
        if (tz != null) {
            if (rebuilt.length() > 0) rebuilt.append('\n');
            rebuilt.append(MARKER).append(encodePayload(tz));
        }

        TLRPC.TL_textWithEntities newNote;
        if (rebuilt.length() == 0) {
            newNote = null;
        } else {
            newNote = new TLRPC.TL_textWithEntities();
            newNote.text = rebuilt.toString();
            // entities of original note refer to original offsets; since we
            // only append/remove a trailing marker that has no entities of its
            // own, we keep the existing entities (offsets within cleaned text
            // are unchanged).
            if (full.note != null) {
                newNote.entities = full.note.entities;
            }
        }

        if (newNote != null) {
            full.flags2 |= TLObject.FLAG_22;
            full.note = newNote;
        } else {
            full.flags2 &= ~TLObject.FLAG_22;
            full.note = null;
        }
        MessagesStorage.getInstance(currentAccount).updateUserInfo(full, true);
        // Update the persistent payload cache so dialog cells render immediately
        // and survive an app restart even before UserFull is reloaded.
        putCache(currentAccount, userId, tz != null ? encodePayload(tz) : null);

        TLRPC.TL_updateContactNote req = new TLRPC.TL_updateContactNote();
        req.id = MessagesController.getInstance(currentAccount).getInputUser(userId);
        TLRPC.TL_textWithEntities sendNote = new TLRPC.TL_textWithEntities();
        if (newNote != null) {
            sendNote.text = newNote.text;
            sendNote.entities = newNote.entities != null ? newNote.entities : new java.util.ArrayList<>();
        }
        req.note = sendNote;
        org.telegram.tgnet.ConnectionsManager.getInstance(currentAccount).sendRequest(req, null);

        NotificationCenter.getInstance(currentAccount).postNotificationName(
                NotificationCenter.userInfoDidLoad, userId, full);
        return true;
    }

    /** Returns the number of characters (not bytes) the marker currently consumes for a given TZ. */
    public static int markerLength(@Nullable TimeZone tz) {
        if (tz == null) return 0;
        return 1 /* ZWSP */ + 1 /* preceding newline if note non-empty */ + encodePayload(tz).length();
    }

    /**
     * Returns the maximum length the user-visible portion of notes may take,
     * given the server limit and the currently saved TZ for the user.
     */
    public static int adjustedNoteLimit(int currentAccount, long userId, int serverLimit) {
        TimeZone tz = getForUser(currentAccount, userId);
        // When no TZ is set yet we still reserve MARKER_RESERVED_BYTES so the user
        // can always set a TZ later without the appended marker exceeding serverLimit.
        int reserved = tz != null ? markerLength(tz) : MARKER_RESERVED_BYTES;
        return Math.max(0, serverLimit - reserved);
    }
}
