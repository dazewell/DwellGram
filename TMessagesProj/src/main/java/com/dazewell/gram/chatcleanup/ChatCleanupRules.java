package com.dazewell.gram.chatcleanup;

/** Which group of the clean-up page a private chat belongs to, and whether it starts out selected (#chat-cleanup). */
final class ChatCleanupRules {

    /** In the order the page shows them. */
    static final int NONE = 0;
    static final int DELETED = 1;
    static final int STRANGER = 2;
    static final int SPAM = 3;
    static final int BOT = 4;

    /** Did the user ever write there? Anything short of a proof is UNKNOWN, and nothing is offered on an UNKNOWN. */
    static final int UNKNOWN = 0;
    static final int WROTE = 1;
    static final int NEVER_WROTE = 2;
    /** Not an answer: the next page of the history is needed. */
    static final int ASK_MORE = 3;

    private ChatCleanupRules() {}

    static int group(boolean deleted, boolean contact, boolean spam, boolean bot, int wrote) {
        if (deleted) return DELETED;
        if (contact) return NONE;
        if (spam) return SPAM;
        if (bot) return BOT;
        return wrote == NEVER_WROTE ? STRANGER : NONE;
    }

    static boolean selectedAtFirst(int group, int wrote) {
        return group != NONE && group != BOT && wrote == NEVER_WROTE;
    }

    /**
     * What one more page of a chat's history says, newest messages first.
     *
     * @param own      something on the page is the user's: a message, an answered call, a reaction
     * @param gaps     messages may have been removed from the chat (auto-delete, cleared history), so that none of the
     *                 user's are left doesn't mean there were none
     * @param last     the history ends with this page
     * @param pagesLeft how many more pages may be asked for
     */
    static int afterPage(boolean own, boolean gaps, boolean last, int pagesLeft) {
        if (own) return WROTE;
        if (last) return gaps ? UNKNOWN : NEVER_WROTE;
        return pagesLeft > 0 ? ASK_MORE : UNKNOWN;
    }
}
