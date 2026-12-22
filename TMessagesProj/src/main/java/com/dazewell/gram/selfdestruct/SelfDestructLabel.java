package com.dazewell.gram.selfdestruct;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.text.SpannableStringBuilder;

import com.dazewell.gram.chattimezone.ChatTimeZoneRenderer;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;

import java.util.Calendar;
import java.util.Date;

/** The mark on an armed message, in front of its time. Only this phone shows it. */
public final class SelfDestructLabel {

    /** what a text's bubble leaves of the screen at its widest, and what its padding and the ticks take of it */
    private static final int TAKEN_DP = 100;
    /** the narrowest of the fixed bubbles: files, music, places, polls */
    private static final int FIXED_DP = 270;
    private static final int FIXED_TAKEN_DP = 52;
    private static final String SEPARATOR = " · ";

    private SelfDestructLabel() {}

    public static CharSequence decorate(MessageObject message, CharSequence time) {
        SelfDestructEntry entry = SelfDestructController.find(message);
        if (entry == null) return time;
        return new SpannableStringBuilder(text(message, entry, time)).append(SEPARATOR).append(time);
    }

    /**
     * What a text's bubble needs on top when the time row is its widest line. The cell leaves 9.5dp in front of that row and
     * 11dp plus {@code extraTextX} in front of the text.
     */
    public static int inset(MessageObject message, int extraTextX) {
        return SelfDestructController.isArmed(message) ? dp(1.5f) + extraTextX : 0;
    }

    private static String text(MessageObject message, SelfDestructEntry entry, CharSequence time) {
        String brief = getString(R.string.SelfDestruct);
        // the time sits on a picture that can be narrower than the bubble's limit
        boolean picture = message.isPhoto() || message.isVideo() || message.isGif();
        if (picture && message.caption == null || message.isAnyKindOfSticker() || message.isRoundVideo() || message.isVoice() || message.hasValidGroupId()) return brief;
        boolean grows = picture || message.type == MessageObject.TYPE_TEXT || message.type == MessageObject.TYPE_ARTICLE;
        int screen = Math.min(AndroidUtilities.displaySize.x, AndroidUtilities.displaySize.y);
        float room = (grows ? screen - dp(TAKEN_DP) : Math.min(screen - dp(60), dp(FIXED_DP)) - dp(FIXED_TAKEN_DP))
                - Theme.chat_timePaint.measureText(SEPARATOR) - Theme.chat_timePaint.measureText(time, 0, time.length())
                - ChatTimeZoneRenderer.peerTimeGlyphReserve(message.currentAccount, message.getDialogId());
        String full;
        if (!entry.onInteraction()) {
            full = formatString(R.string.SelfDestructLabelTime, shortDate(entry.deadline));
        } else if (entry.deadline > 0) {
            full = formatString(R.string.SelfDestructLabelInteractionOrTime, shortDate(entry.deadline));
            if (!fits(full, room)) full = getString(R.string.SelfDestructLabelInteraction);
        } else {
            full = getString(R.string.SelfDestructLabelInteraction);
        }
        return fits(full, room) ? full : brief;
    }

    private static boolean fits(String text, float room) {
        return Theme.chat_timePaint.measureText(text) <= room;
    }

    /** The time when it is today, otherwise the day. */
    private static String shortDate(int date) {
        Calendar now = Calendar.getInstance();
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(date * 1000L);
        boolean today = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR);
        LocaleController locale = LocaleController.getInstance();
        return (today ? locale.getFormatterDay() : locale.getFormatterDayMonth()).format(new Date(date * 1000L));
    }
}
