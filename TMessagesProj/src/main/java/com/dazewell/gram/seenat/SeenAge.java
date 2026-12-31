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

    /**
     * The device clock, which the header's time zone pill shows, so both change in the same moment. A device clock
     * that is a minute or more off would skew the age, so then it is server time, which the last seen comes from.
     */
    static long now(long server, long device) {
        return Math.abs(server - device) < 60 ? device : server;
    }

    /** {@code today} is passed in because the caller's day always comes from the device clock while {@code now} can be server time. */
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
        String age = format(Math.floorDiv(now, 60L) - Math.floorDiv(unixSec, 60L), seenDay, today);
        // "1d ago yesterday" says the same thing twice
        if (age == null || "1d ago".equals(age) && rest.startsWith("yesterday")) {
            return "seen " + rest;
        }
        return "seen " + age + " " + rest;
    }

    /** Only the age, or whatever stands in for it: "1½h ago", "yesterday", "recently". */
    static String shorten(String status) {
        if (status.startsWith("last seen ")) {
            return status.substring("last seen ".length());
        }
        if (!status.startsWith("seen ")) {
            return status;
        }
        String rest = status.substring("seen ".length());
        if (rest.startsWith("now ")) {
            return "seen now"; // a bare "now" could pass for being online
        }
        if (rest.startsWith("yesterday ")) {
            return "yesterday";
        }
        int ago = rest.indexOf(" ago ");
        return ago < 0 ? status : rest.substring(0, ago + " ago".length());
    }

    /**
     * "now", "36m ago", "1½h ago", "3d ago", "2mo ago", "1y 3mo ago"; null for a future instant (clock skew).
     * {@code minutes} counts clock minutes, not full 60 seconds: 14:05:40 to 14:07:00 is 2, as the printed times say.
     * One minute ahead is still "now", as the device clock may run just behind the server.
     * The exact time is printed next to the age, so the two must not disagree: hours go to the nearest half,
     * and from 24 hours on the age counts calendar days and whole calendar months instead of rounding.
     */
    static String format(long minutes, LocalDate seenDay, LocalDate today) {
        if (minutes < -1) {
            return null;
        }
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
