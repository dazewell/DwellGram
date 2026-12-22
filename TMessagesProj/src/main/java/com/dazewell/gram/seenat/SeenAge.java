package com.dazewell.gram.seenat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/** The text and date maths behind {@link SeenRelative}. No Android or Telegram imports, so tests/ can run it without a phone. */
final class SeenAge {

    private SeenAge() {
    }

    /** {@code today} is passed in because the caller's day comes from the device clock while {@code now} is server time. */
    static String insert(String status, long unixSec, long now, ZoneId zone, LocalDate today) {
        // The age goes right after "seen", so a status without that prefix has nowhere to put it.
        if (!status.startsWith("seen ")) {
            return status;
        }
        // "seen at 14:05" / "seen Oct 03 at 14:05" lose the "at" to make room for the age, which already
        // says it is a past moment.
        String rest = status.substring("seen ".length()).replace(" at ", " ");
        if (rest.startsWith("at ")) {
            rest = rest.substring("at ".length());
        }
        LocalDate seenDay = Instant.ofEpochSecond(unixSec).atZone(zone).toLocalDate();
        String age = format(now - unixSec, seenDay, today);
        // "1d ago yesterday" says the same thing twice
        if (age == null || "1d ago".equals(age) && rest.startsWith("yesterday")) {
            return "seen " + rest;
        }
        return "seen " + age + " " + rest;
    }

    /**
     * "now", "36m ago", "1½h ago", "3d ago", "2mo ago", "1y 3mo ago"; null for a future instant (clock skew).
     * The exact time is printed next to the age, so the two must not disagree: hours go to the nearest half,
     * and from 24 hours on the age counts calendar days and whole calendar months instead of rounding.
     */
    static String format(long seconds, LocalDate seenDay, LocalDate today) {
        if (seconds < 0) {
            return null;
        }
        long minutes = seconds / 60;
        if (minutes < 1) {
            return "now";
        }
        if (minutes < 60) {
            return minutes + "m ago";
        }
        long days = ChronoUnit.DAYS.between(seenDay, today);
        // A day that gains an hour for DST can be over 24 hours long, so the same date stays in hours too.
        if (minutes < 24 * 60 || days < 1) {
            long halves = (minutes + 15) / 30;
            return halves / 2 + (halves % 2 == 0 ? "" : "½") + "h ago";
        }
        Period period = Period.between(seenDay, today);
        long months = period.toTotalMonths();
        if (months < 1) {
            return days + "d ago";
        }
        if (months < 12) {
            return months + "mo ago";
        }
        return months % 12 == 0 ? months / 12 + "y ago" : months / 12 + "y " + months % 12 + "mo ago";
    }
}
