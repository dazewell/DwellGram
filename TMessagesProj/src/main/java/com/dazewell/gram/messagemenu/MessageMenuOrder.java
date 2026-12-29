package com.dazewell.gram.messagemenu;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The order of the message menu's items. Stored as comma-joined keys; an empty value means the order
 * was never edited, and then the menu is left exactly as ChatActivity built it.
 */
public final class MessageMenuOrder {

    public static final String REPLY = "reply";
    public static final String REPLY_PRIVATE = "reply_private";
    public static final String COPY = "copy";
    public static final String VIEW_THREAD = "view_thread";
    public static final String COPY_LINK = "copy_link";
    public static final String COPY_FRAME = "copy_frame";
    public static final String SAVE_GALLERY = "save_gallery";
    public static final String COPY_PHOTO = "copy_photo";
    public static final String COPY_STICKER = "copy_sticker";
    public static final String SAVE_DOWNLOADS = "save_downloads";
    public static final String SHARE = "share_file"; // the stored name, from when sharing text was an item of its own
    public static final String ADD_STICKER = "add_sticker";
    public static final String FAVORITE = "favorite";
    public static final String FORWARD = "forward";
    public static final String FORWARD_NOQUOTE = "forward_noquote";
    public static final String REMINDER = "reminder";
    public static final String SAVE_MESSAGE = "save_message";
    public static final String BOOKMARK = "bookmark";
    public static final String REPEAT = "repeat";
    public static final String REPEAT_COPY = "repeat_copy";
    public static final String STASH = "stash";
    public static final String SELF_DESTRUCT = "self_destruct";
    public static final String IMAGE = "image";
    public static final String DELETE_FILE = "delete_file";
    public static final String VIEW_HISTORY = "view_history";
    public static final String TRANSLATE = "translate";
    public static final String TRANSLATE_LLM = "translate_llm";
    public static final String HIDE = "hide";
    public static final String STATISTICS = "statistics";
    public static final String PIN = "pin";
    public static final String EDIT = "edit";
    public static final String REPORT = "report";
    public static final String EDITS_HISTORY = "edits_history";
    public static final String READ_MESSAGE = "read_message";
    public static final String DELETE = "delete";
    public static final String ADMIN = "admin";
    public static final String PERMISSIONS = "permissions";
    public static final String DETAILS = "details";

    private static final int OPTION_RETRY = 0;
    private static final Map<Integer, String> KEY_OF = new HashMap<>();
    /** Every key, in the order the menu of an ordinary message shows them. */
    private static final List<String> DEFAULT = new ArrayList<>();

    // The ids are ChatActivity's OPTION_* / nkbtn_* and AyuConstants.OPTION_*; most are private there.
    // An id that is missing here just keeps its place in the menu.
    static {
        item(REPLY, 8);
        item(REPLY_PRIVATE, 2033);
        item(COPY, 3);
        item(VIEW_THREAD, 27, 2018, 2104); // replies or thread, view in chat, the one-to-one thread
        item(COPY_LINK, 22, 2025);
        item(COPY_FRAME, 152);
        item(SAVE_GALLERY, 4, 7, 2016); // photo or cached video, any other media, sticker
        item(COPY_PHOTO, 150);
        item(COPY_STICKER, 151);
        item(SAVE_DOWNLOADS, 10);
        item(SHARE, 6, 2030); // the file, or the text of a message without one
        item(ADD_STICKER, 9);
        item(FAVORITE, 20, 21); // add, remove
        item(FORWARD, 2);
        item(FORWARD_NOQUOTE, 2011);
        item(REMINDER, 2029);
        item(SAVE_MESSAGE, 2010);
        item(BOOKMARK, 2039);
        item(REPEAT, 2015);
        item(REPEAT_COPY, 2028);
        item(STASH, 2107);
        item(SELF_DESTRUCT, 2111);
        item(IMAGE, 2110);
        item(DELETE_FILE, 2013);
        item(VIEW_HISTORY, 2014);
        item(TRANSLATE, 2008);
        item(TRANSLATE_LLM, 2034);
        item(HIDE, 2009);
        item(STATISTICS, 28);
        item(PIN, 13, 14); // pin, unpin
        item(EDIT, 12);
        item(REPORT, 23);
        item(DELETE, 1);
        item(ADMIN, 2019);
        item(PERMISSIONS, 2020);
        // ChatActivity puts these two just before the last row, which is Details unless it is turned off
        item(EDITS_HISTORY, 133801);
        item(READ_MESSAGE, 133803);
        item(DETAILS, 2012);
    }

    private MessageMenuOrder() {
    }

    private static void item(String key, int... options) {
        DEFAULT.add(key);
        for (int option : options) KEY_OF.put(option, key);
    }

    /** The known keys of a stored list, once each. */
    static List<String> keys(String stored) {
        List<String> keys = new ArrayList<>();
        if (stored == null) return keys;
        for (String part : stored.split(",")) {
            String key = part.trim();
            if (DEFAULT.contains(key) && !keys.contains(key)) keys.add(key);
        }
        return keys;
    }

    /**
     * Every key once, in the stored order. Unknown and repeated keys are dropped, and a key the value
     * never mentions (an item added since) goes right after the one it follows by default.
     */
    public static List<String> parse(String stored) {
        List<String> order = keys(stored);
        if (order.isEmpty()) return new ArrayList<>(DEFAULT);
        for (int i = 0; i < DEFAULT.size(); i++) {
            String key = DEFAULT.get(i);
            if (!order.contains(key)) order.add(i == 0 ? 0 : order.indexOf(DEFAULT.get(i - 1)) + 1, key);
        }
        return order;
    }

    /**
     * Takes the hidden items out of the menu's three parallel lists and sorts the rest in place.
     * Only items the editor lists are hidden or trade places; anything else (Retry, poll actions, Send
     * now...) stays in the slot the menu gave it.
     */
    public static void apply(String stored, String hidden, List<Integer> icons, List<CharSequence> items, List<Integer> options) {
        hide(keys(hidden), icons, items, options);
        if (stored == null || stored.isEmpty()) return;
        List<String> order = parse(stored);
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < options.size(); i++) {
            if (KEY_OF.containsKey(options.get(i))) slots.add(i);
        }
        List<Integer> sorted = new ArrayList<>(slots);
        sorted.sort((a, b) -> Integer.compare(order.indexOf(KEY_OF.get(options.get(a))), order.indexOf(KEY_OF.get(options.get(b)))));
        permute(icons, slots, sorted);
        permute(items, slots, sorted);
        permute(options, slots, sorted);
    }

    /** Whether an option is among the hidden items, for the grouped icons, which aren't in those lists. */
    public static boolean isHidden(String hidden, int option, boolean failed) {
        return isHidden(keys(hidden), option, failed);
    }

    // A message that failed to send can only be retried or deleted, so Delete stays there.
    private static boolean isHidden(List<String> hidden, int option, boolean failed) {
        String key = KEY_OF.get(option);
        return hidden.contains(key) && !(failed && DELETE.equals(key));
    }

    private static void hide(List<String> hidden, List<Integer> icons, List<CharSequence> items, List<Integer> options) {
        boolean failed = options.contains(OPTION_RETRY);
        for (int i = options.size() - 1; i >= 0; i--) {
            if (!isHidden(hidden, options.get(i), failed)) continue;
            icons.remove(i);
            items.remove(i);
            options.remove(i);
        }
    }

    /**
     * Indexes of the options that don't fit when a menu shows only so many. The ones the editor doesn't list
     * always fit, as nobody could move them up. A single one left over fits too: More would take its place.
     */
    static List<Integer> overflow(List<Integer> options, int max) {
        List<Integer> over = new ArrayList<>();
        int room = max;
        for (int option : options) {
            if (!KEY_OF.containsKey(option)) room--;
        }
        for (int i = 0; i < options.size(); i++) {
            if (KEY_OF.containsKey(options.get(i)) && room-- <= 0) over.add(i);
        }
        if (over.size() == 1) over.clear();
        return over;
    }

    private static <T> void permute(List<T> list, List<Integer> slots, List<Integer> sorted) {
        List<T> before = new ArrayList<>(list);
        for (int i = 0; i < slots.size(); i++) {
            list.set(slots.get(i), before.get(sorted.get(i)));
        }
    }
}
