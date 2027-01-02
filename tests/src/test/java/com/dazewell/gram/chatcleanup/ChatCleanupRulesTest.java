package com.dazewell.gram.chatcleanup;

import static com.dazewell.gram.chatcleanup.ChatCleanupRules.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ChatCleanupRulesTest {

    private static final int[] ANSWERS = {UNKNOWN, WROTE, NEVER_WROTE};

    @Test
    public void aContactIsNeverListedUnlessDeleted() {
        for (int wrote : ANSWERS) {
            assertEquals(NONE, group(false, true, true, false, wrote));
            assertEquals(NONE, group(false, true, false, true, wrote));
            assertEquals(NONE, group(false, true, false, false, wrote));
            assertEquals(DELETED, group(true, true, false, false, wrote));
        }
    }

    @Test
    public void aStrangerIsOnlySomeoneProvablyNeverWrittenTo() {
        assertEquals(STRANGER, group(false, false, false, false, NEVER_WROTE));
        assertEquals(NONE, group(false, false, false, false, WROTE));
        assertEquals(NONE, group(false, false, false, false, UNKNOWN));
    }

    @Test
    public void deletedThenSpamThenBot() {
        for (int wrote : ANSWERS) {
            assertEquals(DELETED, group(true, false, true, true, wrote));
            assertEquals(SPAM, group(false, false, true, true, wrote));
            assertEquals(SPAM, group(false, false, true, false, wrote));
            assertEquals(BOT, group(false, false, false, true, wrote));
        }
    }

    @Test
    public void onlyProvablyUnansweredChatsStartSelectedAndNeverBots() {
        for (int group : new int[]{DELETED, STRANGER, SPAM}) {
            assertTrue(selectedAtFirst(group, NEVER_WROTE));
            assertFalse(selectedAtFirst(group, UNKNOWN));
            assertFalse(selectedAtFirst(group, WROTE));
        }
        for (int wrote : ANSWERS) {
            assertFalse(selectedAtFirst(BOT, wrote));
            assertFalse(selectedAtFirst(NONE, wrote));
        }
    }

    @Test
    public void oneOwnMessageSettlesIt() {
        assertEquals(WROTE, afterPage(true, true, true, 0));
        assertEquals(WROTE, afterPage(true, false, false, 2));
    }

    @Test
    public void onlyAWholeHistoryProvesNothingWasWritten() {
        assertEquals(NEVER_WROTE, afterPage(false, false, true, 0));
        assertEquals(ASK_MORE, afterPage(false, false, false, 1));
        assertEquals(UNKNOWN, afterPage(false, false, false, 0));
    }

    @Test
    public void aHistoryWithGapsProvesNothing() {
        assertEquals(UNKNOWN, afterPage(false, true, true, 2));
        assertEquals(ASK_MORE, afterPage(false, true, false, 2));
    }
}
