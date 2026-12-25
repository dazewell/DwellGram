package com.dazewell.gram.selfdestruct;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.dazewell.gram.AppTest;

import org.junit.Test;
import org.telegram.messenger.ApplicationLoader;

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
        saved.durationMs = 3600_000;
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
        assertEquals(3600_000, read.durationMs);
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

    @Test
    public void theLastSetupIsOfferedAgainOnItsAccountOnly() throws Exception {
        SelfDestructSetup used = new SelfDestructSetup();
        used.onReaction = false;
        used.delay = 60;
        used.durationMs = 3600_000;
        used.replace = true;
        used.text = "";
        SelfDestructStore.putLastSetup(1, SelfDestructStore.generation(1), used);
        restart();
        // it shares a file with the armed messages, and is not one
        assertFalse(SelfDestructStore.hasAny(1));
        SelfDestructSetup read = SelfDestructStore.lastSetup(1);
        assertFalse(read.onReaction);
        assertTrue(read.onReply);
        assertEquals(60, read.delay);
        assertEquals(5000 + 3600_000, read.deadlineMs(5000));
        assertTrue(read.replace);
        assertEquals("", read.text);
        assertTrue(SelfDestructStore.lastSetup(2).onReaction);
        assertNull(SelfDestructStore.lastSetup(2).text);
    }

    @Test
    public void theSetupComesFromOneMessageExceptForWhatItDidNotOffer() {
        SelfDestructSetup last = new SelfDestructSetup();
        SelfDestructEntry first = entry(700, 11);
        first.delay = 60;
        first.durationMs = 3600_000;
        first.replace = true;
        first.text = "gone";
        last.take(first, 9000, true, true, false);
        assertEquals(3600_000, last.durationMs);
        assertEquals(0, last.untilMs);
        // an album until a date, which can only be deleted and has no delay
        SelfDestructEntry album = entry(700, 12, 13);
        album.onReply = false;
        last.take(album, 9000, false, true, false);
        assertFalse(last.onReply);
        assertEquals(60, last.delay);
        assertEquals(0, last.durationMs);
        assertEquals(9000, last.untilMs);
        assertTrue(last.replace);
        assertEquals("gone", last.text);
        // the first one is saved again
        last.take(first, 9000, true, true, false);
        assertTrue(last.onReply);
        assertEquals(3600_000, last.durationMs);
        assertEquals(0, last.untilMs);
        // armed in a locked chat
        first.text = "secret";
        last.take(first, 9000, true, true, true);
        assertEquals("gone", last.text);
    }

    @Test
    public void whoItIsDeletedForAndTheSignatureAreOfferedAgain() {
        SelfDestructSetup last = SelfDestructSetup.fromJson(null);
        assertTrue(last.forAll);
        assertFalse(last.sign);
        SelfDestructEntry signed = entry(700, 11);
        signed.signature = "!";
        last.take(signed, 0, true, true, false);
        assertTrue(last.sign);
        assertEquals("!", last.signature);
        // deleted only for the user, where no signature is offered
        SelfDestructEntry own = entry(700, 12);
        own.forAll = false;
        last.take(own, 0, true, true, false);
        last = SelfDestructSetup.fromJson(last.toJson());
        assertFalse(last.forAll);
        assertTrue(last.sign);
        // a supergroup has no say in it
        SelfDestructEntry group = entry(-700, 13);
        group.channel = true;
        last.take(group, 0, true, true, false);
        assertFalse(last.forAll);
        assertFalse(last.sign);
        assertEquals("!", last.signature);
        // armed by a version that didn't know either
        assertTrue(SelfDestructEntry.fromJson(entry(700, 14).toJson().replace("\"for_all\":true,", "")).forAll);
        assertFalse(SelfDestructEntry.fromJson(own.toJson()).forAll);
    }

    @Test
    public void aLogoutForgetsTheLastSetup() {
        int generation = SelfDestructStore.generation(1);
        SelfDestructSetup used = new SelfDestructSetup();
        used.replace = true;
        SelfDestructStore.putLastSetup(1, generation, used);
        SelfDestructStore.clear(1);
        assertFalse(SelfDestructStore.lastSetup(1).replace);
        // from a sheet that was still open
        SelfDestructStore.putLastSetup(1, generation, used);
        assertFalse(SelfDestructStore.lastSetup(1).replace);
    }

    @Test
    public void aDateIsOfferedOnlyUntilItPasses() {
        SelfDestructSetup used = new SelfDestructSetup();
        assertEquals(0, used.deadlineMs(5000));
        used.untilMs = 9000;
        assertEquals(9000, used.deadlineMs(5000));
        assertEquals(0, used.deadlineMs(9000));
    }

    @Test
    public void aLastSetupThatCanNotBeReadFallsBackToTheDefaults() {
        ApplicationLoader.applicationContext.getSharedPreferences("selfdestruct_1", 0).edit().putInt("last_setup", 5).commit();
        assertTrue(SelfDestructStore.lastSetup(1).onReaction);
        SelfDestructSetup read = SelfDestructSetup.fromJson("not json");
        assertTrue(read.onReaction && read.onReply);
        read = SelfDestructSetup.fromJson("{\"delay\":999999,\"duration\":-5}");
        assertTrue(read.delay < 999999);
        assertEquals(0, read.durationMs);
    }
}
