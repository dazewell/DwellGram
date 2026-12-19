package com.dazewell.gram.statustrack;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;

/**
 * The eye on a tracked person's avatar (#status-track), drawn at the avatar's top corner on the side
 * away from the online dot, which no other chat-list or contacts badge uses. Main thread only.
 */
public final class StatusTrackBadge {

    private static final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static Drawable eye;

    private StatusTrackBadge() {
    }

    public static boolean shows(int account, TLRPC.User user) {
        if (user == null || user.bot) return false;
        // never build the tracker from a draw: it reads the prefs file; the timer builds it at startup
        StatusTrackController c = StatusTrackController.peek(account);
        return c != null && c.isTracking(user.id);
    }

    /** Draws centred on (cx, cy) when the person is tracked. */
    public static void draw(Canvas canvas, int account, TLRPC.User user, float cx, float cy, float scale, Theme.ResourcesProvider rp) {
        if (scale <= 0 || !shows(account, user)) return;
        if (eye == null) {
            eye = ApplicationLoader.applicationContext.getResources().getDrawable(R.drawable.msg_views).mutate();
            eye.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
        }
        paint.setColor(Theme.getColor(Theme.key_windowBackgroundWhite, rp));
        canvas.drawCircle(cx, cy, dp(8.5f) * scale, paint);
        paint.setColor(Theme.getColor(Theme.key_chats_unreadCounter, rp));
        canvas.drawCircle(cx, cy, dp(7f) * scale, paint);
        int half = (int) (dp(5.5f) * scale);
        eye.setBounds((int) cx - half, (int) cy - half, (int) cx + half, (int) cy + half);
        eye.draw(canvas);
    }
}
