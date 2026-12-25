package com.dazewell.gram.selfdestruct;

/** The line others see at the end of an armed message. */
final class SelfDestructSignature {

    private SelfDestructSignature() {}

    /** How much of the text is the user's own; all of it if they took the signature out themselves. */
    static int ownLength(String text, String signed) {
        if (signed.isEmpty() || !text.endsWith(signed)) return text.length();
        int own = text.length() - signed.length();
        if (own == 0) return 0;
        // without its line break it is the end of something they wrote
        return text.charAt(own - 1) == '\n' ? own - 1 : text.length();
    }

    static String apply(String text, String signed, String signature) {
        String own = text.substring(0, ownLength(text, signed));
        if (signature.isEmpty() || own.equals(signature) || own.endsWith("\n" + signature)) return own;
        return own.isEmpty() ? signature : own + "\n" + signature;
    }
}
