package com.dazewell.gram.messageimage;

import android.text.TextUtils;

import org.telegram.messenger.MessageObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * What the picture binds: the selected messages with the unchecked photos taken out, and an album grid worked out
 * afresh for the photos that stay. Built anew for every change of the options.
 */
final class MessageImageContent {

    /** Oldest first, an album's messages next to each other in album order. */
    final ArrayList<MessageObject> messages = new ArrayList<>();
    private final Map<MessageObject, MessageObject.GroupedMessages> groups = new HashMap<>();

    /** selected: oldest first. */
    MessageImageContent(ArrayList<MessageObject> selected, MessageImageOptions options) {
        Set<Long> done = new HashSet<>();
        for (MessageObject message : selected) {
            long groupId = message.getGroupId();
            if (groupId != 0 && !done.add(groupId)) {
                continue;
            }
            ArrayList<MessageObject> album = new ArrayList<>();
            for (MessageObject m : selected) {
                if (m == message || groupId != 0 && m.getGroupId() == groupId) {
                    album.add(m);
                }
            }
            add(album, options);
        }
    }

    /** The album's grid, null for a message on its own: a grid of one draws like any single photo. */
    MessageObject.GroupedMessages group(MessageObject bound) {
        return groups.get(bound);
    }

    static boolean hasText(MessageObject message) {
        return !TextUtils.isEmpty(message.messageOwner.message);
    }

    /** album: the selected messages of one album, or a single message. */
    private void add(ArrayList<MessageObject> album, MessageImageOptions options) {
        ArrayList<MessageObject> kept = new ArrayList<>(), captioned = new ArrayList<>();
        for (MessageObject m : album) {
            if (!options.unchecked.contains(m)) {
                kept.add(m);
            }
            if (hasText(m)) {
                captioned.add(m);
            }
        }
        // An album keeps its reactions on its first message.
        MessageObject first = album.get(0);
        if (kept.isEmpty()) {
            // No photo left: the caption stays, as a plain text bubble.
            for (int i = 0; i < captioned.size(); i++) {
                messages.add(options.bindable(captioned.get(i), null, i == 0 ? first : null, true));
            }
            return;
        }
        // A lone caption belongs to the whole album, so it outlives the photo that carries it.
        MessageObject caption = captioned.size() == 1 && !kept.contains(captioned.get(0)) ? captioned.get(0) : null;
        MessageObject.GroupedMessages group = kept.size() > 1 ? new MessageObject.GroupedMessages() : null;
        for (int i = 0; i < kept.size(); i++) {
            MessageObject bound = options.bindable(kept.get(i), i == 0 ? caption : null, i == 0 ? first : null, false);
            messages.add(bound);
            if (group != null) {
                group.messages.add(bound);
                groups.put(bound, group);
            }
        }
        if (group != null) {
            group.groupId = first.getGroupId();
            group.calculate();
        }
    }
}
