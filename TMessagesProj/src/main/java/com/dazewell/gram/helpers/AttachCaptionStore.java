package com.dazewell.gram.helpers;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Paint;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.util.Base64;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.MediaDataController;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.ChatActivityEnterView;

import java.util.ArrayList;

/**
 * Durable copy of the attach-sheet caption rescue (#attach-caption-guard).
 *
 * <p>The rescue used to live in a ChatActivity field, which a process kill wipes. ColorOS kills a cached app
 * within minutes of the screen locking, so on that phone the in-memory copy was gone before the passcode ever
 * came up. This keeps the same text in a per-account prefs file until the chat resumes.
 *
 * <p>One record per (dialog, thread, chat mode). Written only while the sheet is up; taken or dropped on the
 * next resume of that chat. A record older than a day is dropped on read. Main thread only.
 */
public final class AttachCaptionStore {

    private static final String PREFIX = "attachcaption_";
    private static final long EXPIRY_MS = 24L * 60 * 60 * 1000;
    // A sanity bound on a stored value, not a caption limit: several 4096-char captions plus entities fit well under it.
    private static final int MAX_ENCODED_LENGTH = 262144;
    private static final int MAX_ENTITIES = 4096;
    private static final int VERSION = 1;

    private AttachCaptionStore() {
    }

    private static SharedPreferences prefs(int account) {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFIX + account, Context.MODE_PRIVATE);
    }

    // dialogId and threadId are both 64-bit, so join them losslessly rather than hashing.
    private static String key(long dialogId, long threadId, int chatMode) {
        return dialogId + "_" + threadId + "_" + chatMode;
    }

    /** Stores the caption as text plus entities, the same pair a draft keeps. An empty caption stores nothing. */
    public static void save(int account, long dialogId, long threadId, int chatMode, CharSequence caption) {
        if (TextUtils.isEmpty(caption)) {
            return;
        }
        // Literal: the rescue puts back what was typed, so unfinished markdown such as a lone ``` must not be parsed
        // into an entity it can't be rebuilt from. Only the real formatting spans become entities. A copy goes in,
        // never the sheet's live Editable.
        final SpannableStringBuilder copy = new SpannableStringBuilder(caption);
        final ArrayList<TLRPC.MessageEntity> entities = MediaDataController.getInstance(account).getEntitiesForLiteralText(copy, true);
        final SerializedData data = new SerializedData();
        try {
            data.writeInt32(VERSION);
            data.writeInt64(System.currentTimeMillis());
            data.writeString(copy.toString());
            final int count = entities == null ? 0 : entities.size();
            data.writeInt32(count);
            for (int i = 0; i < count; i++) {
                entities.get(i).serializeToStream(data);
            }
            final String encoded = Base64.encodeToString(data.toByteArray(), Base64.NO_WRAP);
            if (encoded.length() <= MAX_ENCODED_LENGTH) {
                // commit(), as VideoDraftStore does: this runs from onPause, and a queued apply() can still be
                // pending when ColorOS kills the cached process, which is the case this store exists for.
                final boolean probeOk = prefs(account).edit().putString(key(dialogId, threadId, chatMode), encoded).commit();
                android.util.Log.i("NaxSmoke", "NAX_SMOKE_attach-caption-guard save textLen=" + copy.length() + " entities=" + count + " committed=" + probeOk); // NAX_SMOKE probe
            }
        } catch (Exception ignore) {
            // An entity that can't serialize is not worth losing the pause over; the old record, if any, stays.
        } finally {
            data.cleanup();
        }
    }

    /** Drops the record: the sheet survived, so it still holds the caption itself. */
    public static void clear(int account, long dialogId, long threadId, int chatMode) {
        final SharedPreferences p = prefs(account);
        final String k = key(dialogId, threadId, chatMode);
        if (p.contains(k)) {
            p.edit().remove(k).apply();
        }
    }

    /**
     * Removes and returns the stored caption with its formatting rebuilt as spans, or null. Anything expired,
     * truncated or unparseable reads as null and is removed, so a bad value never reaches the composer twice.
     */
    public static CharSequence take(int account, long dialogId, long threadId, int chatMode, Paint.FontMetricsInt metrics) {
        final SharedPreferences p = prefs(account);
        final String k = key(dialogId, threadId, chatMode);
        final String encoded = p.getString(k, null);
        android.util.Log.i("NaxSmoke", "NAX_SMOKE_attach-caption-guard take found=" + (encoded != null) + " keys=" + p.getAll().size()); // NAX_SMOKE probe
        if (encoded == null) {
            return null;
        }
        p.edit().remove(k).apply();
        if (encoded.length() > MAX_ENCODED_LENGTH) {
            return null;
        }
        SerializedData data = null;
        try {
            data = new SerializedData(Base64.decode(encoded, Base64.NO_WRAP));
            if (data.readInt32(true) != VERSION) {
                return null;
            }
            final long createdAt = data.readInt64(true);
            if (System.currentTimeMillis() - createdAt > EXPIRY_MS) {
                return null;
            }
            final String text = data.readString(true);
            if (TextUtils.isEmpty(text)) {
                return null;
            }
            // Formatting that won't decode is dropped, not the caption: plain text beats losing it.
            final ArrayList<TLRPC.MessageEntity> entities = new ArrayList<>();
            try {
                final int count = data.readInt32(true);
                for (int i = 0; i < count && i < MAX_ENTITIES; i++) {
                    final TLRPC.MessageEntity entity = TLRPC.MessageEntity.TLdeserialize(data, data.readInt32(true), true);
                    if (entity != null && entity.offset >= 0 && entity.length > 0 && entity.offset + entity.length <= text.length()) {
                        entities.add(entity);
                    }
                }
            } catch (Exception e) {
                entities.clear();
            }
            try {
                return ChatActivityEnterView.applyMessageEntities(entities, text, metrics);
            } catch (Exception e) {
                return text;
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (data != null) {
                data.cleanup();
            }
        }
    }
}
