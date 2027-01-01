package com.dazewell.gram.seenat;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;

import java.time.LocalDate;
import java.time.ZoneId;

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

    /** The status for a line it shares with the name: {@code 1½h ago}. A status that isn't English stays as it is. */
    public static CharSequence shorten(CharSequence status) {
        return status == null ? null : SeenAge.shorten(status.toString());
    }

    /** {@code unixSec} is the last-seen moment the status was formatted from. */
    public static String append(String status, long unixSec) {
        if (status == null || "LOC_ERR".equals(status) || !applies()) {
            return status;
        }
        // Every account syncs to the same server time, so the selected one will do.
        int server = org.telegram.tgnet.ConnectionsManager.getInstance(org.telegram.messenger.UserConfig.selectedAccount).getCurrentTime();
        ZoneId zone = ZoneId.systemDefault();
        // The device's date, because formatDateOnlineNax picks "yesterday" by it
        LocalDate today = LocalDate.now(zone);
        return SeenAge.insert(status, unixSec, SeenAge.now(server, System.currentTimeMillis() / 1000), zone, today);
    }
}
