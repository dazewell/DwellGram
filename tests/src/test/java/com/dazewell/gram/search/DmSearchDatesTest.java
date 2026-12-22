package com.dazewell.gram.search;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.time.Instant;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.TimeZone;

public class DmSearchDatesTest {

    private static int boundary(String zone, int year, int month, int day, boolean end) {
        Calendar date = new GregorianCalendar(TimeZone.getTimeZone(zone));
        date.clear();
        date.set(year, month, day, 15, 30);
        return DmSearchDates.boundary(date, end);
    }

    private static long utc(String instant) {
        return Instant.parse(instant).getEpochSecond();
    }

    // messages.search leaves out messages sent exactly at either bound, so "inside" is strict.
    private static void assertCovers(String zone, int year, int month, int day, String firstSecond, String lastSecond) {
        int min = boundary(zone, year, month, day, false), max = boundary(zone, year, month, day, true);
        assertEquals("first second", utc(firstSecond), min + 1L);
        assertEquals("last second", utc(lastSecond), max - 1L);
    }

    @Test
    public void aDayCoversItsFirstAndLastSecond() {
        assertCovers("UTC", 2026, Calendar.JUNE, 10, "2026-06-10T00:00:00Z", "2026-06-10T23:59:59Z");
        assertCovers("Asia/Tokyo", 2026, Calendar.DECEMBER, 31, "2026-12-30T15:00:00Z", "2026-12-31T14:59:59Z");
    }

    @Test
    public void clockChangeDaysAreCoveredWhole() {
        assertCovers("Europe/Berlin", 2026, Calendar.MARCH, 29, "2026-03-28T23:00:00Z", "2026-03-29T21:59:59Z");
        // no midnight on this day
        assertCovers("America/Sao_Paulo", 2018, Calendar.NOVEMBER, 4, "2018-11-04T03:00:00Z", "2018-11-05T01:59:59Z");
        // midnight twice on this one
        assertCovers("America/Havana", 2025, Calendar.NOVEMBER, 2, "2025-11-02T04:00:00Z", "2025-11-03T04:59:59Z");
    }

    @Test
    public void noDateAndDatesOutOfRangeAreSafe() {
        assertEquals(0, DmSearchDates.boundary(null, false));
        assertEquals(0, boundary("UTC", 1960, Calendar.JANUARY, 1, false));
        assertEquals(Integer.MAX_VALUE, boundary("UTC", 2100, Calendar.JANUARY, 1, true));
    }

    @Test
    public void monthLengthsAndLeapYears() {
        assertEquals(29, DmSearchDates.daysInMonth(2028, Calendar.FEBRUARY));
        assertEquals(28, DmSearchDates.daysInMonth(2026, Calendar.FEBRUARY));
        assertEquals(0, DmSearchDates.daysInMonth(2026, 12));
        assertTrue(DmSearchDates.isValidDate(2028, Calendar.FEBRUARY, 29));
        assertFalse(DmSearchDates.isValidDate(2026, Calendar.FEBRUARY, 29));
        assertFalse(DmSearchDates.isValidDate(2026, Calendar.APRIL, 0));
    }

    @Test
    public void criteriaRejectOnlyAnInvertedRange() {
        assertEquals(5, new DmSearchCriteria(5, 0).minDate);
        assertEquals(0, new DmSearchCriteria(-5, 10).minDate);
        assertThrows(IllegalArgumentException.class, () -> new DmSearchCriteria(11, 10));
    }
}
