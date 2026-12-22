package com.dazewell.gram.selfdestruct;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.text.SpannableStringBuilder;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;

import java.util.Calendar;
import java.util.Date;

/** The mark on an armed message, in front of its time. Only this phone shows it. */
public final class SelfDestructLabel {

    /** what the bubble's margins, the time, an "edited" and the ticks take from the width of the screen */
    private static final int TAKEN_DP = 180;

    private SelfDestructLabel() {}

    public static CharSequence decorate(MessageObject message, CharSequence time) {
        SelfDestructEntry entry = SelfDestructController.find(message);
        if (entry == null) return time;
        return new SpannableStringBuilder(text(message, entry)).append(" · ").append(time);
    }

    private static String text(MessageObject message, SelfDestructEntry entry) {
        String brief = getString(R.string.SelfDestruct);
        // the time sits on a picture that can be narrower than the bubble's limit
        if ((message.isPhoto() || message.isVideo() || message.isGif()) && message.caption == null || message.isAnyKindOfSticker() || message.isRoundVideo()) return brief;
        float room = Math.min(AndroidUtilities.displaySize.x, AndroidUtilities.displaySize.y) - dp(TAKEN_DP);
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
