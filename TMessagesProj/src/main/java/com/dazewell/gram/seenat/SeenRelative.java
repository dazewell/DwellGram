package com.dazewell.gram.seenat;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;

import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/**
 * Puts a compact relative age into the "seen ..." status: {@code seen 1½h ago 14:05}.
 * The per-chat time zone globe is appended later by ChatTimeZoneRenderer.augmentLastSeen,
 * so with a zone set the header reads {@code seen 1½h ago 14:05 <globe> 18:05}.
 */
public final class SeenRelative {

    private SeenRelative() {
    }

    /**
     * True while the "seen" swap in LocaleController.formatDateOnline is in effect. The unit letters are
     * English and have no translations, so another language keeps upstream's text as it was.
     */
    public static boolean applies() {
        return "last seen %1$s".equals(LocaleController.getString(R.string.LastSeenFormatted));
    }

    /** {@code unixSec} is the last-seen moment the status was formatted from. */
    public static String append(String status, long unixSec) {
        if (status == null || "LOC_ERR".equals(status) || !applies()) {
            return status;
        }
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
        // Server-synced time, the clock formatUserStatus judges online/offline by, so a wrong device clock
        // can't skew the age. Every account syncs to the same server time, so the selected one will do.
        int now = org.telegram.tgnet.ConnectionsManager.getInstance(org.telegram.messenger.UserConfig.selectedAccount).getCurrentTime();
        ZoneId zone = ZoneId.systemDefault();
        LocalDate seenDay = Instant.ofEpochSecond(unixSec).atZone(zone).toLocalDate();
        // The device's date, because formatDateOnlineNax picks "yesterday" by it
        LocalDate today = LocalDate.now(zone);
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
