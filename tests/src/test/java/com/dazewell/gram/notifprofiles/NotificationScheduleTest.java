package com.dazewell.gram.notifprofiles;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.TimeZone;

public class NotificationScheduleTest {

    private static final int MON = 1, FRI = 1 << 4, SUN = 1 << 6, WEEKDAYS = 0x1F;
    private static final TimeZone BERLIN = TimeZone.getTimeZone("Europe/Berlin");

    private static NotificationSchedule.Rule rule(int days, int startHour, int endHour) {
        return new NotificationSchedule.Rule(days, startHour * 60, endHour * 60, NotificationProfileIds.PASSIVE);
    }

    private static long at(String local) {
        return LocalDateTime.parse(local).atZone(ZoneId.of("Europe/Berlin")).toInstant().toEpochMilli();
    }

    private static int active(String local, NotificationSchedule.Rule... rules) {
        return NotificationSchedule.activeRule(List.of(rules), at(local), BERLIN);
    }

    private static long next(String local, NotificationSchedule.Rule... rules) {
        return NotificationSchedule.nextBoundaryAfter(List.of(rules), at(local), BERLIN);
    }

    // 2026-06-08 is a Monday
    @Test
    public void aWindowIncludesItsStartAndNotItsEnd() {
        NotificationSchedule.Rule work = rule(WEEKDAYS, 9, 18);
        assertEquals(-1, active("2026-06-08T08:59:59", work));
        assertEquals(0, active("2026-06-08T09:00", work));
        assertEquals(0, active("2026-06-08T17:59:59", work));
        assertEquals(-1, active("2026-06-08T18:00", work));
        assertEquals(-1, active("2026-06-13T12:00", work));
    }

    @Test
    public void aWindowPastMidnightBelongsToItsStartDay() {
        NotificationSchedule.Rule night = rule(FRI, 22, 7);
        assertEquals(-1, active("2026-06-12T06:00", night));
        assertEquals(0, active("2026-06-12T23:00", night));
        assertEquals(0, active("2026-06-13T06:59", night));
        assertEquals(-1, active("2026-06-13T07:00", night));
        assertEquals(-1, active("2026-06-13T23:00", night));
    }

    @Test
    public void sundayNightRunsIntoMonday() {
        assertEquals(0, active("2026-06-15T03:00", rule(SUN, 22, 7)));
        assertEquals(-1, active("2026-06-15T03:00", rule(MON, 22, 7)));
    }

    @Test
    public void equalStartAndEndIsAFullDay() {
        NotificationSchedule.Rule day = rule(MON, 9, 9);
        assertEquals(0, active("2026-06-08T09:00", day));
        assertEquals(0, active("2026-06-09T08:59", day));
        assertEquals(-1, active("2026-06-09T09:00", day));
    }

    @Test
    public void theLatestStartWinsAndATieGoesToTheLaterRule() {
        assertEquals(1, active("2026-06-08T13:00", rule(MON, 9, 18), rule(MON, 12, 14)));
        assertEquals(0, active("2026-06-08T13:00", rule(MON, 12, 14), rule(MON, 9, 18)));
        assertEquals(1, active("2026-06-08T13:00", rule(MON, 9, 18), rule(MON, 9, 14)));
    }

    @Test
    public void theNextChangeIsAStartOrAnEndAndSkipsOffDays() {
        NotificationSchedule.Rule work = rule(WEEKDAYS, 9, 18);
        assertEquals(at("2026-06-12T09:00"), next("2026-06-12T08:00", work));
        assertEquals(at("2026-06-12T18:00"), next("2026-06-12T09:00", work));
        assertEquals(at("2026-06-15T09:00"), next("2026-06-12T18:00", work));
        assertEquals(at("2026-06-09T09:00"), next("2026-06-08T09:00", rule(MON, 9, 9)));
        assertEquals(Long.MAX_VALUE, next("2026-06-12T08:00"));
    }

    @Test
    public void wallClockTimesHoldWhenTheClockChanges() {
        NotificationSchedule.Rule night = rule(NotificationSchedule.ALL_DAYS, 22, 7);
        // an hour shorter, then an hour longer than the usual nine
        assertEquals(at("2026-03-29T07:00"), next("2026-03-28T22:00", night));
        assertEquals(8 * 60 * 60 * 1000L, next("2026-03-28T22:00", night) - at("2026-03-28T22:00"));
        assertEquals(at("2026-10-25T07:00"), next("2026-10-24T22:00", night));
        assertEquals(10 * 60 * 60 * 1000L, next("2026-10-24T22:00", night) - at("2026-10-24T22:00"));
        assertEquals(0, active("2026-10-25T06:59", night));
        assertEquals(-1, active("2026-10-25T07:00", night));
    }

    @Test
    public void rulesSurviveSaving() {
        String saved = "31,540,1080,1;64,1320,420,0";
        assertEquals(saved, NotificationSchedule.serialize(NotificationSchedule.parse(saved)));
    }

    @Test
    public void brokenRulesAreDroppedAndGoodOnesKept() {
        assertTrue(NotificationSchedule.parse(null).isEmpty());
        assertTrue(NotificationSchedule.parse("").isEmpty());
        assertEquals("31,540,1080,1", NotificationSchedule.serialize(NotificationSchedule.parse(
                "x;1,2,3;0,540,1080,1;128,540,1080,1;1,-1,1080,1;1,540,1440,1;1,540,1080,2;1,540,1080,-1;1,a,1080,1;31,540,1080,1")));
    }

    @Test
    public void theListStopsAtItsLimit() {
        assertEquals(NotificationSchedule.MAX_RULES,
                NotificationSchedule.parse("1,540,1080,1;".repeat(NotificationSchedule.MAX_RULES + 5)).size());
    }
}
