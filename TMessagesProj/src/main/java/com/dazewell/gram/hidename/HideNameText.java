package com.dazewell.gram.hidename;

/** Swaps a hidden chat's real name for its shown one in text that arrives already put together. Only whole words count. */
public final class HideNameText {

    private HideNameText() {}

    /**
     * For a push such as "Ann @ Book club: hi".
     *
     * @param sender skipped when the text opens with it: "Al @ Al's friends"
     * @param every  false when a message follows the name: then only the first mention is the chat's own
     * @param names  what the chat may be called, the likeliest first; blanks are ignored
     */
    public static String inPush(String text, String sender, String label, boolean every, String... names) {
        int from = sender != null && text.startsWith(sender) ? sender.length() : 0;
        for (String name : names) {
            if (find(text, name, from) >= 0) return swap(text, name, label, from, every);
        }
        return text;
    }

    /**
     * For Telegram's own wording, such as "Ann sent you a gift", which can mention the name more than once. The text
     * may hold the label already, so a name that is a part of the label is left alone: it gives nothing more away.
     */
    public static String inServiceText(String text, String label, String... names) {
        for (String name : names) {
            if (find(text, name, 0) >= 0 && !label.contains(name)) return swap(text, name, label, 0, true);
        }
        return text;
    }

    private static String swap(String text, String name, String label, int from, boolean every) {
        StringBuilder out = new StringBuilder();
        int copied = 0;
        for (int at = find(text, name, from); at >= 0; at = every ? find(text, name, copied) : -1) {
            out.append(text, copied, at).append(label);
            copied = at + name.length();
        }
        return out.append(text, copied, text.length()).toString();
    }

    /** Where {@code name} next stands on its own, so "Ann" is not found in "Annual"; -1 when nowhere. */
    private static int find(String text, String name, int from) {
        if (name == null || name.trim().isEmpty()) return -1;
        for (int at = text.indexOf(name, from); at >= 0; at = text.indexOf(name, at + 1)) {
            int end = at + name.length();
            boolean joinedBefore = at > 0 && joined(text.codePointBefore(at), name.codePointAt(0));
            boolean joinedAfter = end < text.length() && joined(name.codePointBefore(name.length()), text.codePointAt(end));
            if (!joinedBefore && !joinedAfter) return at;
        }
        return -1;
    }

    private static boolean joined(int left, int right) {
        return Character.isLetterOrDigit(left) && Character.isLetterOrDigit(right) && !runsOn(left) && !runsOn(right);
    }

    /** Scripts that put no space between words, or, in Korean, none before a particle. */
    private static boolean runsOn(int letter) {
        switch (Character.UnicodeScript.of(letter)) {
            case HAN:
            case HIRAGANA:
            case KATAKANA:
            case HANGUL:
            case THAI:
            case LAO:
            case KHMER:
            case MYANMAR:
                return true;
            default:
                return false;
        }
    }
}
