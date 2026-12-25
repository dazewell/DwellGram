package com.dazewell.gram.selfdestruct;

import com.dazewell.gram.ui.DelaySliderView;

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
    /** what the deadline was picked as, 0 for a date or none. Only for the sheet to offer again */
    long durationMs;
    /** server time each condition was turned on at: what happened before doesn't count */
    int sinceReaction, sinceReply;
    /** seconds between a reaction or a reply and the action. A deadline is exact */
    int delay;
    /** server time each condition was met at while the delay runs, 0 for not yet */
    int metReaction, metReply;
    /** others' reactions by message id when armed, as the server had them; none until it was asked */
    final Map<Integer, Integer> baselines = new ConcurrentHashMap<>();

    /** false: delete */
    boolean replace;
    /** false: delete only for the user. A supergroup knows no such thing, and what can't be replaced goes for everyone */
    boolean forAll = true;
    String text = "";
    /** size of the image to put in place of the media, 0 for a text message */
    int width, height;

    /** the line at the end of the message that tells others, empty for none */
    String signature = "";
    /** what {@link SelfDestructSigner} has put there, and in which message of an album */
    String signed = "";
    int signedId;

    /** a condition was met. Stored before anything is sent, so a killed app finishes the job on its next start */
    boolean fired;
    /** the delete went out; the entry stays until the server confirms that the message is gone */
    boolean deleteSent;

    // --- this process only ---
    boolean signOffTried;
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

    /** A condition was met and its delay runs. */
    boolean isMet() {
        return metReaction > 0 || metReply > 0;
    }

    /** Server time to act at as things stand, 0 while nothing is set to happen. */
    int dueAt() {
        int due = deadline;
        if (metReaction > 0) due = due > 0 ? Math.min(due, metReaction + delay) : metReaction + delay;
        if (metReply > 0) due = due > 0 ? Math.min(due, metReply + delay) : metReply + delay;
        return due;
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
            o.put("duration", durationMs);
            o.put("since_reaction", sinceReaction);
            o.put("since_reply", sinceReply);
            o.put("delay", delay);
            o.put("met_reaction", metReaction);
            o.put("met_reply", metReply);
            JSONObject b = new JSONObject();
            for (Map.Entry<Integer, Integer> e : baselines.entrySet()) b.put(String.valueOf(e.getKey()), e.getValue().intValue());
            o.put("baselines", b);
            o.put("replace", replace);
            o.put("for_all", forAll);
            o.put("text", text);
            o.put("w", width);
            o.put("h", height);
            o.put("signature", signature);
            o.put("signed", signed);
            o.put("signed_id", signedId);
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
            e.durationMs = Math.max(0, Math.min(o.optLong("duration"), SelfDestructSetup.MAX_DURATION_MS));
            e.sinceReaction = o.getInt("since_reaction");
            e.sinceReply = o.getInt("since_reply");
            e.delay = Math.max(0, Math.min(o.optInt("delay"), DelaySliderView.MAX_SECONDS));
            e.metReaction = o.optInt("met_reaction");
            e.metReply = o.optInt("met_reply");
            JSONObject b = o.optJSONObject("baselines");
            for (Integer id : e.ids) {
                if (b != null && b.has(String.valueOf(id))) e.baselines.put(id, b.getInt(String.valueOf(id)));
            }
            e.replace = o.optBoolean("replace");
            e.forAll = o.optBoolean("for_all", true);
            e.text = o.optString("text", "");
            e.width = o.optInt("w");
            e.height = o.optInt("h");
            e.signature = o.optString("signature", "");
            e.signed = o.optString("signed", "");
            e.signedId = o.optInt("signed_id");
            e.fired = o.optBoolean("fired");
            e.deleteSent = o.optBoolean("delete_sent");
            if (e.dialogId == 0 || e.ids.isEmpty() || !e.fired && !e.onInteraction() && e.dueAt() <= 0) return null;
            return e;
        } catch (Exception ignore) {
            return null;
        }
    }
}
