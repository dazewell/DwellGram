package com.dazewell.gram.seenat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

public class SeenAgeTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final LocalDate DAY = LocalDate.of(2026, 6, 10);

    private static String sameDay(long minutes) {
        return SeenAge.format(minutes, DAY, DAY);
    }

    private static String age(String seen, String now) {
        LocalDateTime from = LocalDateTime.parse(seen), to = LocalDateTime.parse(now);
        return SeenAge.format((to.atZone(BERLIN).toEpochSecond() - from.atZone(BERLIN).toEpochSecond()) / 60,
                from.toLocalDate(), to.toLocalDate());
    }

    private static String insert(String status, String seen, String now) {
        LocalDateTime to = LocalDateTime.parse(now);
        return SeenAge.insert(status, LocalDateTime.parse(seen).atZone(BERLIN).toEpochSecond(),
                to.atZone(BERLIN).toEpochSecond(), BERLIN, to.toLocalDate());
    }

    @Test
    public void theFirstHourIsInMinutes() {
        assertEquals("now", sameDay(0));
        assertEquals("1m ago", sameDay(1));
        assertEquals("59m ago", sameDay(59));
    }

    @Test
    public void theAgeChangesWithTheClockMinute() {
        String status = "seen at 14:05", seen = "2026-06-10T14:05:40";
        assertEquals("seen now 14:05", insert(status, seen, "2026-06-10T14:05:59"));
        assertEquals("seen 1m ago 14:05", insert(status, seen, "2026-06-10T14:06:00"));
        assertEquals("seen 1m ago 14:05", insert(status, seen, "2026-06-10T14:06:59"));
        assertEquals("seen 2m ago 14:05", insert(status, seen, "2026-06-10T14:07:00"));
    }

    @Test
    public void theDeviceClockCountsUnlessItIsWrong() {
        assertEquals(1000, SeenAge.now(1000, 1000));
        assertEquals(1059, SeenAge.now(1000, 1059));
        assertEquals(941, SeenAge.now(1000, 941));
        assertEquals(1000, SeenAge.now(1000, 1060));
        assertEquals(1000, SeenAge.now(1000, 940));
    }

    @Test
    public void hoursGoToTheNearestHalf() {
        assertEquals("1h ago", sameDay(60));
        assertEquals("1h ago", sameDay(74));
        assertEquals("1½h ago", sameDay(75));
        assertEquals("1½h ago", sameDay(104));
        assertEquals("2h ago", sameDay(105));
    }

    @Test
    public void aFutureMomentHasNoAge() {
        assertEquals("now", sameDay(-1));
        assertNull(sameDay(-2));
    }

    @Test
    public void midnightAloneDoesNotMakeItADay() {
        assertEquals("30m ago", age("2026-06-09T23:50", "2026-06-10T00:20"));
        assertEquals("23h ago", age("2026-06-09T14:00", "2026-06-10T13:00"));
    }

    @Test
    public void fromADayOnCalendarDaysCount() {
        assertEquals("1d ago", age("2026-06-09T13:00", "2026-06-10T13:00"));
        assertEquals("1d ago", age("2026-06-09T00:10", "2026-06-10T23:50"));
        // 25 hours, but two dates back
        assertEquals("2d ago", age("2026-06-08T23:30", "2026-06-10T00:30"));
    }

    @Test
    public void theLongDayOfAClockChangeStaysInHours() {
        assertEquals("25h ago", age("2026-10-25T00:00", "2026-10-25T23:59"));
    }

    @Test
    public void monthsAndYearsAreWholeCalendarOnes() {
        assertEquals("30d ago", age("2026-05-11T12:00", "2026-06-10T12:00"));
        assertEquals("1mo ago", age("2026-05-10T12:00", "2026-06-10T12:00"));
        assertEquals("11mo ago", age("2025-06-11T12:00", "2026-06-10T12:00"));
        assertEquals("1y ago", age("2025-06-10T12:00", "2026-06-10T12:00"));
        assertEquals("1y 3mo ago", age("2025-03-10T12:00", "2026-06-10T12:00"));
    }

    @Test
    public void theAgeReplacesAt() {
        assertEquals("seen 1½h ago 14:05", insert("seen at 14:05", "2026-06-10T14:05", "2026-06-10T15:35"));
        assertEquals("seen 8mo ago Oct 03 14:05", insert("seen Oct 03 at 14:05", "2025-10-03T14:05", "2026-06-10T15:35"));
    }

    @Test
    public void yesterdayIsNotSaidTwice() {
        assertEquals("seen yesterday 13:00", insert("seen yesterday at 13:00", "2026-06-09T13:00", "2026-06-10T15:00"));
        assertEquals("seen 2h ago yesterday 23:00", insert("seen yesterday at 23:00", "2026-06-09T23:00", "2026-06-10T01:00"));
        assertEquals("seen 1d ago Jun 09 13:00", insert("seen Jun 09 at 13:00", "2026-06-09T13:00", "2026-06-10T15:00"));
    }

    @Test
    public void aStatusWithNoPlaceForTheAgeKeepsItsText() {
        assertEquals("online", insert("online", "2026-06-10T14:05", "2026-06-10T15:35"));
        assertEquals("seen 14:05", insert("seen at 14:05", "2026-06-10T14:05", "2026-06-10T14:00"));
    }

    @Test
    public void theShortStatusKeepsOnlyTheAge() {
        assertEquals("1½h ago", SeenAge.shorten("seen 1½h ago 14:05"));
        assertEquals("2h ago", SeenAge.shorten("seen 2h ago yesterday 23:00"));
        assertEquals("1y 3mo ago", SeenAge.shorten("seen 1y 3mo ago 10.03.25 12:00"));
        assertEquals("yesterday", SeenAge.shorten("seen yesterday 13:00"));
        assertEquals("seen now", SeenAge.shorten("seen now 14:05"));
        assertEquals("recently", SeenAge.shorten("last seen recently"));
        assertEquals("a long time ago", SeenAge.shorten("last seen a long time ago"));
    }

    @Test
    public void aStatusWithNoAgeIsNotShortened() {
        assertEquals("online", SeenAge.shorten("online"));
        assertEquals("seen 14:05", SeenAge.shorten("seen 14:05"));
        assertEquals("был(а) в 14:05", SeenAge.shorten("был(а) в 14:05"));
    }
}
