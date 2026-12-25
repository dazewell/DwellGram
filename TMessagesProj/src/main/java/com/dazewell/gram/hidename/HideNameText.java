package com.dazewell.gram.hidename;

/** Swaps a hidden chat's real name for its shown one in text that arrives already put together. */
public final class HideNameText {

    private HideNameText() {}

    /**
     * For a push such as "Ann @ Book club: hi". Only the first mention is the chat's own name, what follows may be
     * the message itself. {@code sender} is skipped when the text opens with it: "Al @ Al's friends".
     *
     * @param names what the chat may be called, the likeliest first; blanks are ignored
     */
    public static String inPush(String text, String sender, String label, String... names) {
        int from = sender != null && text.startsWith(sender) ? sender.length() : 0;
        for (String name : names) {
            int at = isBlank(name) ? -1 : text.indexOf(name, from);
            if (at >= 0) return text.substring(0, at) + label + text.substring(at + name.length());
        }
        return text;
    }

    /**
     * For Telegram's own wording, such as "Ann sent you a gift", which can mention the name more than once. The text
     * may hold the label already, so a name that is a part of the label is left alone: it gives nothing more away.
     */
    public static String inServiceText(String text, String label, String... names) {
        for (String name : names) {
            if (!isBlank(name) && !label.contains(name) && text.contains(name)) return text.replace(name, label);
        }
        return text;
    }

    private static boolean isBlank(String name) {
        return name == null || name.trim().isEmpty();
    }
}
