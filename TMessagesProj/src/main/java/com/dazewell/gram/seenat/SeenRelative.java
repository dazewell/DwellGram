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
        long minutes = seconds / 60;
        if (minutes < 1) {
            return "now";
        }
        if (minutes < 60) {
            return minutes + "m ago";
        }
        long hours = minutes / 60;
        if (hours < 24) {
            return hours + "h ago";
        }
        long days = hours / 24;
        if (days < 30) {
            return days + "d ago";
        }
        if (days < 365) {
            return (days / 30) + "mo ago";
        }
        long years = days / 365;
        long months = (days % 365) / 30;
        return months == 0 ? years + "y ago" : years + "y " + months + "mo ago";
    }
}
