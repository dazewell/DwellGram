package com.dazewell.gram.seenat;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;

/**
 * Puts a compact relative age into the "seen ..." status: {@code seen 2h ago 14:05}.
 * The per-chat time zone globe is appended later by ChatTimeZoneRenderer.augmentLastSeen,
 * so with a zone set the header reads {@code seen 2h ago 14:05 <globe> 18:05}.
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
        String age = format(now - unixSec);
        return age == null ? "seen " + rest : "seen " + age + " " + rest;
    }

    /** "now", "5m ago", "2h ago", "3d ago", "2mo ago", "1y 3mo ago"; null for a future instant (clock skew). */
    static String format(long seconds) {
        if (seconds < 0) {
            return null;
        }
        // Each unit rounds to the nearest (1h 36m is "2h ago"). A value that rounds up to the next unit's
        // size falls through to that unit, so 59m 40s reads "1h ago" rather than "60m ago".
        long minutes = (seconds + 30) / 60;
        if (minutes < 1) {
            return "now";
        }
        if (minutes < 60) {
            return minutes + "m ago";
        }
        long hours = (seconds + HOUR / 2) / HOUR;
        if (hours < 24) {
            return hours + "h ago";
        }
        long days = (seconds + DAY / 2) / DAY;
        if (days < 30) {
            return days + "d ago";
        }
        long months = (seconds + MONTH / 2) / MONTH;
        if (months < 12) {
            return months + "mo ago";
        }
        long years = seconds / YEAR;
        months = (seconds - years * YEAR + MONTH / 2) / MONTH;
        if (months >= 12) {
            years++;
            months = 0;
        }
        return months == 0 ? years + "y ago" : years + "y " + months + "mo ago";
    }

    private static final long HOUR = 60 * 60;
    private static final long DAY = 24 * HOUR;
    private static final long MONTH = 30 * DAY;
    private static final long YEAR = 365 * DAY;
}
