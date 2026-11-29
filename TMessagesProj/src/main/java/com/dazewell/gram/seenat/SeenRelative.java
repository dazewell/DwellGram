package com.dazewell.gram.seenat;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;

/**
 * Appends a compact relative age to the "seen ..." status: {@code seen 14:05 (2h)}.
 * The per-chat time zone globe is appended later by ChatTimeZoneRenderer.augmentLastSeen,
 * so with a zone set the header reads {@code seen 14:05 (2h) <globe> 18:05}.
 */
public final class SeenRelative {

    private SeenRelative() {
    }

    /**
     * {@code unixSec} is the last-seen moment the status was formatted from. {@code madeShorter} is a flag
     * fresh for this call, set when formatDateOnline cut the status down to "yesterday at 14:05" for a
     * narrow header; the age would undo that, so that case is left as it is.
     */
    public static String append(String status, long unixSec, boolean[] madeShorter) {
        if (madeShorter != null && madeShorter[0]) {
            return status;
        }
        // Same gate as the "seen" swap in LocaleController.formatDateOnline: the unit letters are English
        // and have no translations, so another language keeps upstream's text as it was.
        if (status == null || "LOC_ERR".equals(status)
                || !"last seen %1$s".equals(LocaleController.getString(R.string.LastSeenFormatted))) {
            return status;
        }
        // "seen at 14:05" / "seen Oct 03 at 14:05" lose the "at" to make room for the age. Only the English
        // "seen" status reaches this, and the age already says it is a past moment.
        if (status.startsWith("seen ")) {
            status = status.replace(" at ", " ");
        }
        // Server-synced time, the clock formatUserStatus judges online/offline by, so a wrong device clock
        // can't skew the age. Every account syncs to the same server time, so the selected one will do.
        int now = org.telegram.tgnet.ConnectionsManager.getInstance(org.telegram.messenger.UserConfig.selectedAccount).getCurrentTime();
        String age = format(now - unixSec);
        return age == null ? status : status + " (" + age + ")";
    }

    /** "now", "5m", "2h", "3d", "2mo", "1y 3mo"; null for a future instant (clock skew). */
    static String format(long seconds) {
        if (seconds < 0) {
            return null;
        }
        long minutes = seconds / 60;
        if (minutes < 1) {
            return "now";
        }
        if (minutes < 60) {
            return minutes + "m";
        }
        long hours = minutes / 60;
        if (hours < 24) {
            return hours + "h";
        }
        long days = hours / 24;
        if (days < 30) {
            return days + "d";
        }
        if (days < 365) {
            return (days / 30) + "mo";
        }
        long years = days / 365;
        long months = (days % 365) / 30;
        return months == 0 ? years + "y" : years + "y " + months + "mo";
    }
}
