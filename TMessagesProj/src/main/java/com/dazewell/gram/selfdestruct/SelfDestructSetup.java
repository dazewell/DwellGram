package com.dazewell.gram.selfdestruct;

import com.dazewell.gram.ui.DelaySliderView;

import org.json.JSONObject;
import org.telegram.messenger.FileLog;

/** What the user armed a message with last, offered again for the next one. Each account has its own. */
final class SelfDestructSetup {

    static final long MAX_DURATION_MS = 7 * 24 * 3600_000L;

    boolean onReaction = true;
    boolean onReply = true;
    int delay;
    /** a timeout set as a duration starts over for each message; 0 for none */
    long durationMs;
    /** one set as a date, in epoch millis, is only good until it passes; 0 for none */
    long untilMs;
    boolean replace;
    boolean forAll = true;
    /** null until one was used; empty for a photo left without a caption */
    String text;
    boolean sign;
    /** null until one was used */
    String signature;

    /**
     * Takes over what a message was just armed with. A choice that message didn't offer stays as it was, and so do the
     * texts if its chat is {@code locked}: they must not show up in another one.
     */
    void take(SelfDestructEntry entry, long deadlineMs, boolean canReplace, boolean canSign, boolean locked) {
        onReaction = entry.onReaction;
        onReply = entry.onReply;
        if (entry.onInteraction()) delay = entry.delay;
        durationMs = entry.durationMs;
        untilMs = durationMs > 0 ? 0 : deadlineMs;
        if (canReplace) replace = entry.replace;
        if (entry.replace && !locked) text = entry.text;
        if (!entry.replace && !entry.channel) forAll = entry.forAll;
        if (canSign && (entry.replace || entry.forAll)) {
            sign = !entry.signature.isEmpty();
            if (sign && !locked) signature = entry.signature;
        }
    }

    String toJson() {
        try {
            JSONObject o = new JSONObject();
            o.put("reaction", onReaction);
            o.put("reply", onReply);
            o.put("delay", delay);
            o.put("duration", durationMs);
            o.put("until", untilMs);
            o.put("replace", replace);
            o.put("for_all", forAll);
            if (text != null) o.put("text", text);
            o.put("sign", sign);
            if (signature != null) o.put("signature", signature);
            return o.toString();
        } catch (Exception e) {
            FileLog.e(e);
            return null;
        }
    }

    /** The defaults for anything absent or unreadable. */
    static SelfDestructSetup fromJson(String json) {
        SelfDestructSetup setup = new SelfDestructSetup();
        if (json == null) return setup;
        try {
            JSONObject o = new JSONObject(json);
            setup.onReaction = o.optBoolean("reaction", true);
            setup.onReply = o.optBoolean("reply", true);
            setup.delay = Math.max(0, Math.min(o.optInt("delay"), DelaySliderView.MAX_SECONDS));
            setup.durationMs = Math.max(0, Math.min(o.optLong("duration"), MAX_DURATION_MS));
            setup.untilMs = Math.max(0, o.optLong("until"));
            setup.replace = o.optBoolean("replace");
            setup.forAll = o.optBoolean("for_all", true);
            setup.text = o.has("text") ? o.optString("text") : null;
            setup.sign = o.optBoolean("sign");
            setup.signature = o.has("signature") ? o.optString("signature") : null;
        } catch (Exception e) {
            FileLog.e(e);
        }
        return setup;
    }

    /** Epoch millis to offer as the timeout, 0 for none. */
    long deadlineMs(long nowMs) {
        if (durationMs > 0) return nowMs + durationMs;
        return untilMs > nowMs && untilMs - nowMs <= MAX_DURATION_MS ? untilMs : 0;
    }
}
