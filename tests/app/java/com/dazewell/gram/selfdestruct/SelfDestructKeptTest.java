package com.dazewell.gram.selfdestruct;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dazewell.gram.AppTest;

import org.junit.Test;
import org.telegram.messenger.ApplicationLoader;

import java.util.List;

public class SelfDestructKeptTest extends AppTest {

    @Test
    public void whatWasKeptSurvivesARestart() throws Exception {
        signIn(0, 100);
        SelfDestructKept.add(100, 700, List.of(11, 12, 30));
        SelfDestructKept.remove(100, 700, List.of(12));
        restart();
        assertTrue(SelfDestructKept.contains(0, 700, 11));
        assertFalse(SelfDestructKept.contains(0, 700, 12));
        assertEquals(List.of(11, 30), SelfDestructKept.between(0, 700, 0, Integer.MAX_VALUE));
        assertEquals(List.of(30), SelfDestructKept.between(0, 700, 12, 30));
    }

    @Test
    public void itStaysWithItsUserAndChat() {
        signIn(0, 100);
        signIn(1, 200);
        SelfDestructKept.add(100, 700, List.of(11));
        assertFalse(SelfDestructKept.hasAny(1, 700));
        assertFalse(SelfDestructKept.hasAny(0, 701));
        SelfDestructKept.remove(100, 700, List.of(11));
        assertFalse(SelfDestructKept.hasAny(0, 700));
    }

    @Test
    public void anUnreadableValueCountsAsNothing() {
        signIn(0, 100);
        ApplicationLoader.applicationContext.getSharedPreferences("selfdestruct_kept", 0).edit()
                .putInt("100_700", 5).putString("100_701", "x,,8").commit();
        assertFalse(SelfDestructKept.hasAny(0, 700));
        assertEquals(List.of(8), SelfDestructKept.between(0, 701, 0, 100));
    }
}
