package com.dazewell.gram.messagemenu;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Which message menu items show as icons at the bottom of the menu. Stored as comma-joined
 * {@link MessageMenuOrder} keys; an empty value means it was never edited, and then the old Group Message
 * Menu switch decides between its fixed group of icons and none.
 */
public final class MessageMenuIcons {

    private static final int ROW_MAX = 5;
    /** Edited down to no icons, which has to differ from never edited. */
    private static final String NONE = "-";

    /** What the fixed group can show, one message or another. */
    private static final List<String> FIXED_GROUP = Arrays.asList(MessageMenuOrder.REPLY, MessageMenuOrder.COPY,
            MessageMenuOrder.COPY_PHOTO, MessageMenuOrder.COPY_LINK, MessageMenuOrder.DELETE, MessageMenuOrder.EDIT, MessageMenuOrder.FORWARD);

    private MessageMenuIcons() {
    }

    public static boolean isEdited(String stored) {
        return stored != null && !stored.isEmpty();
    }

    /** The icon keys in order: known ones, once each. No limit, as most messages offer only some of them. */
    public static List<String> parse(String stored, boolean fixedGroup) {
        if (!isEdited(stored)) return new ArrayList<>(fixedGroup ? FIXED_GROUP : Collections.emptyList());
        List<String> icons = new ArrayList<>();
        for (String part : stored.split(",")) {
            String key = part.trim();
            if (MessageMenuOrder.isKey(key) && !icons.contains(key)) icons.add(key);
        }
        return icons;
    }

    public static String serialize(List<String> icons) {
        return icons.isEmpty() ? NONE : String.join(",", icons);
    }

    /** Indexes of the options that show as icons, in the icons' order. */
    public static List<Integer> pick(List<String> icons, List<Integer> options) {
        List<Integer> picked = new ArrayList<>();
        for (String key : icons) {
            for (int i = 0; i < options.size(); i++) {
                if (key.equals(MessageMenuOrder.keyOf(options.get(i)))) picked.add(i);
            }
        }
        return picked;
    }

    /** How many icons go in one row: as few rows as fit them, evenly filled, the last one taking what is left. */
    public static int perRow(int count) {
        int rows = Math.max(1, (count + ROW_MAX - 1) / ROW_MAX);
        return (count + rows - 1) / rows;
    }
}
