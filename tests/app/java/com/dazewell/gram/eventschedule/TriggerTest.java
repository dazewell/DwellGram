package com.dazewell.gram.eventschedule;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import com.dazewell.gram.AppTest;

import org.junit.Test;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.Utilities;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

public class TriggerTest extends AppTest {

    private static final long ANNA = 700, BORIS = 800;

    private static int now() {
        return (int) (System.currentTimeMillis() / 1000);
    }

    private static EventScheduleEntry trigger(long dialogId, int messageId, String... patterns) {
        EventScheduleEntry entry = new EventScheduleEntry();
        entry.dialogId = dialogId;
        entry.createdAt = messageId;
        entry.serverIds.add(messageId);
        entry.setPatterns(List.of(patterns));
        entry.fallbackDate = now() + 3600;
        return entry;
    }

    private static void receive(int account, long dialogId, MessageObject message) throws InterruptedException {
        EventScheduleController.onNewMessages(account, dialogId, new ArrayList<>(List.of(message)), false);
        settle(Utilities.globalQueue::postRunnable);
    }

    private static int match(boolean regex, String pattern, String text) {
        EventScheduleEntry entry = new EventScheduleEntry();
        entry.regex = regex;
        entry.setPatterns(List.of(pattern));
        return entry.matchPatternIndex(entry.capturePatternState(), text);
    }

    @Test
    public void aTriggerSurvivesARestart() throws Exception {
        EventScheduleEntry saved = trigger(ANNA, 11, "on my way", "here");
        saved.types = EventScheduleEntry.TYPE_VOICE;
        saved.delaySeconds = 5;
        EventScheduleStore.persist(1, saved);
        restart();
        List<EventScheduleEntry> read = EventScheduleStore.forDialog(1, ANNA);
        assertEquals(1, read.size());
        EventScheduleEntry entry = read.get(0);
        assertEquals(List.of("on my way", "here"), entry.patterns);
        assertEquals(EventScheduleEntry.TYPE_VOICE, entry.types);
        assertEquals(5, entry.delaySeconds);
        assertEquals(List.of(11), entry.serverIds);
        assertEquals(saved.fallbackDate, entry.fallbackDate);
        assertFalse(entry.cancel);
    }

    @Test
    public void aFollowUpStaysOneAfterARestart() throws Exception {
        EventScheduleEntry saved = trigger(ANNA, 11);
        saved.cancel = true;
        saved.since = now() - 60;
        EventScheduleStore.persist(1, saved);
        restart();
        EventScheduleEntry entry = EventScheduleStore.forDialog(1, ANNA).get(0);
        assertTrue(entry.cancel);
        assertEquals(saved.since, entry.since);
        assertEquals(saved.fallbackDate, entry.fallbackDate);
    }

    @Test
    public void aTriggerWhoseMessageAlreadyWentOutIsDropped() throws Exception {
        EventScheduleEntry saved = trigger(ANNA, 11, "hi");
        saved.fallbackDate = now() - 3600;
        EventScheduleStore.persist(1, saved);
        restart();
        assertTrue(EventScheduleStore.forAccount(1).isEmpty());
    }

    @Test
    public void theAwaitedTextSendsTheMessage() throws Exception {
        EventScheduleEntry entry = trigger(ANNA, 11, "on my way");
        EventScheduleStore.persist(1, entry);
        receive(1, ANNA, incoming(1, ANNA, 50, "hello"));
        assertEquals(EventScheduleEntry.STATE_ARMED, entry.state);
        receive(1, ANNA, incoming(1, ANNA, 51, "OK, on my way!"));
        assertEquals(EventScheduleEntry.STATE_SENDING, entry.state);
    }

    @Test
    public void itStillSendsAfterARestart() throws Exception {
        EventScheduleStore.persist(1, trigger(ANNA, 11, "on my way"));
        restart();
        receive(1, ANNA, incoming(1, ANNA, 50, "on my way"));
        assertEquals(EventScheduleEntry.STATE_SENDING, EventScheduleStore.forDialog(1, ANNA).get(0).state);
    }

    @Test
    public void anotherChatOrAccountDoesNotSendIt() throws Exception {
        EventScheduleEntry entry = trigger(ANNA, 11, "on my way");
        EventScheduleStore.persist(1, entry);
        receive(1, BORIS, incoming(1, BORIS, 50, "on my way"));
        receive(2, ANNA, incoming(2, ANNA, 51, "on my way"));
        assertEquals(EventScheduleEntry.STATE_ARMED, entry.state);
    }

    @Test
    public void theDelayIsWaitedOut() throws Exception {
        EventScheduleEntry entry = trigger(ANNA, 11, "on my way");
        entry.delaySeconds = 30;
        EventScheduleStore.persist(1, entry);
        receive(1, ANNA, incoming(1, ANNA, 50, "on my way"));
        pass(Duration.ofSeconds(29));
        assertEquals(EventScheduleEntry.STATE_WAITING, entry.state);
        pass(Duration.ofSeconds(2));
        assertEquals(EventScheduleEntry.STATE_SENDING, entry.state);
    }

    @Test
    public void aReplyMovesAFollowUpAwayInsteadOfSendingIt() throws Exception {
        EventScheduleEntry entry = trigger(ANNA, 11);
        entry.cancel = true;
        entry.since = now() - 60;
        EventScheduleStore.persist(1, entry);
        MessageObject older = incoming(1, ANNA, 49, "from before");
        older.messageOwner.date = entry.since - 1;
        receive(1, ANNA, older);
        assertEquals(0, entry.movingTo);
        receive(1, ANNA, incoming(1, ANNA, 50, "anything"));
        assertNotEquals(0, entry.movingTo);
    }

    @Test
    public void typesMatchTheKindOfMessage() {
        EventScheduleEntry entry = new EventScheduleEntry();
        MessageObject text = incoming(1, ANNA, 50, "hi");
        entry.types = EventScheduleEntry.TYPE_TEXT;
        assertTrue(entry.matchesType(text, "hi"));
        entry.types = EventScheduleEntry.TYPE_MASK & ~EventScheduleEntry.TYPE_TEXT;
        assertFalse(entry.matchesType(text, "hi"));
    }

    @Test
    public void wordsMatchAnywhereInAnyCase() {
        assertEquals(0, match(false, "way", "I'm on my WAY now"));
        assertEquals(0, match(false, "привет", "Ну ПРИВЕТ"));
        assertEquals(0, match(false, "on*way", "on my\nway"));
        assertEquals(0, match(false, "h?t", "hat"));
        assertEquals(-1, match(false, "a.b", "axb"));
        assertEquals(-1, match(false, "done", "not yet"));
    }

    @Test
    public void aRegexIsTakenAsWritten() {
        assertEquals(0, match(true, "^done$", "Done"));
        assertEquals(-1, match(true, "^done$", "all done"));
        // broken: never matches, never throws
        assertEquals(-1, match(true, "(", "("));
    }

    @Test
    public void presetsSurviveARestartAndKeepTheirAccount() throws Exception {
        int generation = EventSchedulePresetStore.currentGeneration(1);
        assertTrue(EventSchedulePresetStore.add(1, generation, "Taxi", EventScheduleEntry.TYPE_VOICE, List.of("here"), false, 5));
        restart();
        List<EventSchedulePresetStore.Preset> presets = EventSchedulePresetStore.getAll(1);
        assertEquals(1, presets.size());
        assertEquals("Taxi", presets.get(0).name);
        assertEquals(List.of("here"), presets.get(0).patterns);
        assertEquals(5, presets.get(0).delaySeconds);
        assertTrue(EventSchedulePresetStore.getAll(2).isEmpty());
    }
}
