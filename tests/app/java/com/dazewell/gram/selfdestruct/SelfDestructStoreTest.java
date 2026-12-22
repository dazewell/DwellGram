package com.dazewell.gram.selfdestruct;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.dazewell.gram.AppTest;

import org.junit.Test;

import java.util.List;

public class SelfDestructStoreTest extends AppTest {

    private static SelfDestructEntry entry(long dialogId, Integer... ids) {
        SelfDestructEntry entry = new SelfDestructEntry();
        entry.dialogId = dialogId;
        entry.ids.addAll(List.of(ids));
        entry.onReply = true;
        entry.sinceReply = 1000;
        return entry;
    }

    @Test
    public void anArmedAlbumSurvivesARestart() throws Exception {
        SelfDestructEntry saved = entry(700, 11, 12);
        saved.delay = 60;
        saved.replace = true;
        saved.text = "gone";
        saved.baselines.put(12, 3);
        SelfDestructStore.put(1, saved);
        restart();
        SelfDestructEntry read = SelfDestructStore.find(1, 700, 12);
        assertNotNull(read);
        assertEquals(List.of(11, 12), read.ids);
        assertTrue(read.onReply);
        assertFalse(read.onReaction);
        assertEquals(1000, read.sinceReply);
        assertEquals(60, read.delay);
        assertTrue(read.replace);
        assertEquals("gone", read.text);
        assertEquals(Integer.valueOf(3), read.baselines.get(12));
    }

    @Test
    public void itStaysWithItsAccountAndChat() {
        SelfDestructStore.put(1, entry(700, 11));
        assertNull(SelfDestructStore.find(2, 700, 11));
        assertNull(SelfDestructStore.find(1, 701, 11));
    }

    @Test
    public void aStoredEntryThatCanNotBeReadIsSkipped() {
        assertNull(SelfDestructEntry.fromJson("not json"));
        assertNull(SelfDestructEntry.fromJson("{}"));
        // nothing would ever set it off
        SelfDestructEntry idle = entry(700, 11);
        idle.onReply = false;
        assertNull(SelfDestructEntry.fromJson(idle.toJson()));
    }

    @Test
    public void theEarliestConditionDecidesWhenItGoes() {
        SelfDestructEntry entry = entry(700, 11);
        assertEquals(0, entry.dueAt());
        entry.deadline = 5000;
        assertEquals(5000, entry.dueAt());
        entry.delay = 60;
        entry.metReply = 2000;
        assertEquals(2060, entry.dueAt());
        entry.metReaction = 1990;
        assertEquals(2050, entry.dueAt());
    }
}
