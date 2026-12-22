package com.dazewell.gram.selfdestruct;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.FileLog;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** One armed message, or an album as a whole. Written on the main thread only; the bubble's label may read it anywhere. */
final class SelfDestructEntry {

    long dialogId;
    /** a supergroup: its message ids are its own, while private chats and basic groups share one id space */
    boolean channel;
    final List<Integer> ids = new CopyOnWriteArrayList<>();

    boolean onReaction;
    boolean onReply;
    /** server time in seconds, 0 for none */
    int deadline;
    /** server time each condition was turned on at: what happened before doesn't count */
    int sinceReaction, sinceReply;
    /** others' reactions by message id when armed, as the server had them; none until it was asked */
    final Map<Integer, Integer> baselines = new ConcurrentHashMap<>();

    /** false: delete for everyone */
    boolean replace;
    String text = "";
    /** size of the image to put in place of the media, 0 for a text message */
    int width, height;

    /** a condition was met. Stored before anything is sent, so a killed app finishes the job on its next start */
    boolean fired;
    /** the delete went out; the entry stays until the server confirms that the message is gone */
    boolean deleteSent;

    // --- this process only ---
    /** elapsedRealtime until which a request is taken to be under way */
    long busyUntil;
    long retryAt;
    int attempts;

    String key() {
        return key(dialogId, ids.isEmpty() ? 0 : ids.get(0));
    }

    static String key(long dialogId, int id) {
        return dialogId + "_" + id;
    }

    boolean onInteraction() {
        return onReaction || onReply;
    }

    boolean hasMedia() {
        return width > 0 && height > 0;
    }

    String toJson() {
        try {
            JSONObject o = new JSONObject();
            o.put("dialog", dialogId);
            o.put("channel", channel);
            JSONArray a = new JSONArray();
            for (Integer id : ids) a.put(id.intValue());
            o.put("ids", a);
            o.put("reaction", onReaction);
            o.put("reply", onReply);
            o.put("deadline", deadline);
            o.put("since_reaction", sinceReaction);
            o.put("since_reply", sinceReply);
            JSONObject b = new JSONObject();
            for (Map.Entry<Integer, Integer> e : baselines.entrySet()) b.put(String.valueOf(e.getKey()), e.getValue().intValue());
            o.put("baselines", b);
            o.put("replace", replace);
            o.put("text", text);
            o.put("w", width);
            o.put("h", height);
            o.put("fired", fired);
            o.put("delete_sent", deleteSent);
            return o.toString();
        } catch (Exception e) {
            FileLog.e(e);
            return null;
        }
    }

    /** Null for anything this build can't act on. */
    static SelfDestructEntry fromJson(String json) {
        try {
            JSONObject o = new JSONObject(json);
            SelfDestructEntry e = new SelfDestructEntry();
            e.dialogId = o.getLong("dialog");
            e.channel = o.getBoolean("channel");
            JSONArray a = o.getJSONArray("ids");
            for (int i = 0; i < a.length(); i++) {
                if (a.getInt(i) > 0) e.ids.add(a.getInt(i));
            }
            e.onReaction = o.optBoolean("reaction");
            e.onReply = o.optBoolean("reply");
            e.deadline = o.optInt("deadline");
            e.sinceReaction = o.getInt("since_reaction");
            e.sinceReply = o.getInt("since_reply");
            JSONObject b = o.optJSONObject("baselines");
            for (Integer id : e.ids) {
                if (b != null && b.has(String.valueOf(id))) e.baselines.put(id, b.getInt(String.valueOf(id)));
            }
            e.replace = o.optBoolean("replace");
            e.text = o.optString("text", "");
            e.width = o.optInt("w");
            e.height = o.optInt("h");
            e.fired = o.optBoolean("fired");
            e.deleteSent = o.optBoolean("delete_sent");
            if (e.dialogId == 0 || e.ids.isEmpty() || !e.fired && !e.onInteraction() && e.deadline <= 0) return null;
            return e;
        } catch (Exception ignore) {
            return null;
        }
    }
}
