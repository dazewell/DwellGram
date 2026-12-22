package com.dazewell.gram.search;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DmSearchSessionTest {

    private final DmSearchSession session = new DmSearchSession();
    private final DmSearchCriteria june = new DmSearchCriteria(100, 200);

    @Test
    public void aNewSearchMakesTheOldAnswerStale() {
        session.configure(1, 10, june, null, null);
        DmSearchSession.Snapshot first = session.begin(1, 10);
        assertTrue(session.isCurrent(first));
        DmSearchSession.Snapshot second = session.begin(1, 10);
        assertFalse(session.isCurrent(first));
        assertTrue(session.isCurrent(second));
        assertSame(june, second.criteria);
    }

    @Test
    public void lookingAtASearchKeepsItCurrent() {
        session.configure(1, 10, june, null, null);
        DmSearchSession.Snapshot running = session.begin(1, 10);
        session.peek(1, 10);
        session.enter(1, 10);
        assertTrue(session.isCurrent(running));
    }

    @Test
    public void datesDoNotLeakIntoAnotherChatOrScreen() {
        session.configure(1, 10, june, null, null);
        assertNull(session.peek(1, 11));
        assertNull(session.peek(2, 10));
        assertSame(DmSearchCriteria.EMPTY, session.begin(1, 11).criteria);
    }

    @Test
    public void closingDropsTheDatesAndTheRunningSearch() {
        session.configure(1, 10, june, null, null);
        DmSearchSession.Snapshot running = session.begin(1, 10);
        session.close();
        assertFalse(session.isCurrent(running));
        assertNull(session.peek(1, 10));
    }
}
