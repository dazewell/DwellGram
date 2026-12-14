package com.dazewell.gram.connectionicon;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityEvent;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.ActionBar.SimpleTextView;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedTextView;

import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

import xyz.nextalone.nagram.NaConfig;

/**
 * Icon-only connection states: instead of swapping a header's title (chat list) or status line
 * (chat) for "Connecting…", "Updating…" and friends, keep the text and draw a small pulsing icon:
 * raised after the title in the chat list, as a timer-style badge on the avatar's top-left corner
 * in a chat.
 * Drawn in the host's overlay, so it takes no layout space and needs no slot on the title view,
 * whose right drawables are already taken by status, verified and mute icons. Main thread only.
 */
public final class ConnectionStateIcon extends Drawable {

    public interface Anchor {
        View get();
    }

    private static final long FADE_MS = 250;
    private static final long PULSE_MS = 1600;
    // Values are weak too: the icon holds its host, so a strong value would pin every key forever.
    // The host's overlay is what keeps the icon alive.
    private static final WeakHashMap<View, WeakReference<ConnectionStateIcon>> icons = new WeakHashMap<>();

    private final View host;
    private final Anchor anchor;
    private final boolean avatarBadge;
    private final Theme.ResourcesProvider resourcesProvider;
    private Drawable ring;
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    {
        ringPaint.setStyle(Paint.Style.STROKE);
    }

    private int state;
    private Drawable icon;
    private boolean shown;
    private float fadeFrom;
    private long fadeStart;
    private int lastColor;

    private ConnectionStateIcon(View host, Anchor anchor, boolean avatarBadge, Theme.ResourcesProvider resourcesProvider) {
        this.host = host;
        this.anchor = anchor;
        this.avatarBadge = avatarBadge;
        this.resourcesProvider = resourcesProvider;
    }

    public static boolean isEnabled() {
        return NaConfig.INSTANCE.getIconConnectionStates().Bool();
    }

    /**
     * For a title overlay keyed by its string id (ActionBar, stories header). Returns true when
     * the caller must drop the overlay text and keep its real title.
     */
    public static boolean interceptOverlay(View host, Anchor anchor, int titleId) {
        return intercept(host, anchor, stateForTitle(titleId), false, null);
    }

    /**
     * For a chat header: shows {@code connectionState} as a badge on the avatar {@code anchor}
     * yields. Returns false, so the caller shows the state as text, when no avatar is showing.
     * The badge sits on the top-left corner, mirroring the auto-delete timer on the top right.
     */
    public static boolean interceptAvatar(View host, Anchor avatar, int connectionState, Theme.ResourcesProvider resourcesProvider) {
        View a = avatar.get();
        if (a == null || a.getVisibility() != View.VISIBLE) {
            ConnectionStateIcon existing = find(host);
            if (existing != null) {
                existing.setState(0);
            }
            return false;
        }
        return intercept(host, avatar, connectionState, true, resourcesProvider);
    }

    /** Adds the state an icon on {@code host} stands for to an accessibility description. */
    public static void appendDescription(View host, StringBuilder sb) {
        ConnectionStateIcon icon = find(host);
        int res = icon != null && icon.shown ? descriptionFor(icon.state) : 0;
        if (res != 0) {
            sb.append(", ").append(LocaleController.getString(res));
        }
    }

    private static int descriptionFor(int state) {
        switch (state) {
            case ConnectionsManager.ConnectionStateWaitingForNetwork:
                return R.string.WaitingForNetwork;
            case ConnectionsManager.ConnectionStateConnecting:
                return R.string.Connecting;
            case ConnectionsManager.ConnectionStateConnectingToProxy:
                return R.string.ConnectingToProxy;
            case ConnectionsManager.ConnectionStateUpdating:
                return R.string.Updating;
            default:
                return 0;
        }
    }

    private static boolean intercept(View host, Anchor anchor, int connectionState, boolean avatarBadge, Theme.ResourcesProvider resourcesProvider) {
        boolean enabled = isEnabled();
        ConnectionStateIcon existing = find(host);
        if (!enabled || iconFor(connectionState) == 0) {
            if (existing != null) {
                existing.setState(0);
            }
            return enabled;
        }
        if (existing == null) {
            existing = new ConnectionStateIcon(host, anchor, avatarBadge, resourcesProvider);
            icons.put(host, new WeakReference<>(existing));
            host.getOverlay().add(existing);
        }
        existing.setState(connectionState);
        return true;
    }

    // The auto-delete timer is a 34dp item laid out 18.333dp right of the avatar's left edge and
    // 9dp above its top (ChatAvatarContainer.onLayout), drawn at 0.85 scale. Its centre is
    // mirrored here onto the avatar's left half, at the same height.
    private static final float TIMER_SCALE = 0.85f;

    private static float badgeCenterX(View avatar) {
        return avatar.getWidth() - AndroidUtilities.dpf2(18.333f + 17f);
    }

    private static float badgeCenterY() {
        return AndroidUtilities.dpf2(8f);
    }

    /**
     * True while {@code host} shows an avatar badge, so ChatAvatarContainer cuts the avatar out
     * beneath it the way it does for the timer.
     */
    public static boolean hasAvatarBadge(View host) {
        ConnectionStateIcon icon = find(host);
        return icon != null && icon.avatarBadge && icon.icon != null && icon.fade(SystemClock.elapsedRealtime()) > 0f;
    }

    /** Clears the badge's circle out of the avatar layer; radius as the timer's cutout. */
    public static void clearAvatarBadge(View host, Canvas canvas, View avatar) {
        ConnectionStateIcon icon = find(host);
        if (icon == null || !icon.avatarBadge) {
            return;
        }
        float fade = icon.fade(SystemClock.elapsedRealtime());
        if (fade <= 0f) {
            return;
        }
        // Centred on the ring itself, so the gap around it is even all the way round.
        float dx = 0, dy = 0;
        if (icon.ring != null) {
            dx = (icon.ring.getIntrinsicWidth() / 2f - AndroidUtilities.dpf2(10.5f)) * TIMER_SCALE;
            dy = (icon.ring.getIntrinsicHeight() / 2f - AndroidUtilities.dpf2(10.5f)) * TIMER_SCALE;
        }
        float r = (AndroidUtilities.dpf2(9.5f) + AndroidUtilities.dpf2(2f)) * TIMER_SCALE * fade;
        canvas.drawCircle(avatar.getX() + badgeCenterX(avatar) - dx, avatar.getY() + badgeCenterY() + dy, r, Theme.PAINT_CLEAR);
    }

    private static ConnectionStateIcon find(View host) {
        WeakReference<ConnectionStateIcon> ref = icons.get(host);
        return ref != null ? ref.get() : null;
    }

    private static int stateForTitle(int titleId) {
        if (titleId == R.string.WaitingForNetwork) {
            return ConnectionsManager.ConnectionStateWaitingForNetwork;
        } else if (titleId == R.string.Updating) {
            return ConnectionsManager.ConnectionStateUpdating;
        } else if (titleId == R.string.ConnectingToProxyWithDots || titleId == R.string.ConnectingToProxy) {
            return ConnectionsManager.ConnectionStateConnectingToProxy;
        } else if (titleId == R.string.Connecting) {
            return ConnectionsManager.ConnectionStateConnecting;
        }
        return 0;
    }

    private static int iconFor(int state) {
        switch (state) {
            case ConnectionsManager.ConnectionStateWaitingForNetwork:
                return R.drawable.baseline_wifi_24;
            case ConnectionsManager.ConnectionStateConnecting:
                return R.drawable.baseline_link_24;
            case ConnectionsManager.ConnectionStateConnectingToProxy:
                return R.drawable.outline_shield_check;
            case ConnectionsManager.ConnectionStateUpdating:
                return R.drawable.baseline_cloud_download_24;
            default:
                return 0;
        }
    }

    private void setState(int newState) {
        int res = iconFor(newState);
        if (newState == state && (res != 0) == shown) {
            return;
        }
        float current = fade(SystemClock.elapsedRealtime());
        state = newState;
        if (res != 0) {
            Drawable d = ContextCompat.getDrawable(host.getContext(), res);
            if (d != null) {
                icon = d.mutate();
                lastColor = 0;
            }
        }
        boolean show = res != 0 && icon != null;
        if (show != shown) {
            fadeFrom = current;
            fadeStart = SystemClock.elapsedRealtime();
            shown = show;
        }
        host.invalidate();
        // The host's description carries the state (appendDescription); tell TalkBack it changed.
        host.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
    }

    private float fade(long now) {
        if (fadeStart == 0) {
            return shown ? 1f : 0f;
        }
        float t = Math.min(1f, (now - fadeStart) / (float) FADE_MS);
        return fadeFrom + ((shown ? 1f : 0f) - fadeFrom) * t;
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        long now = SystemClock.elapsedRealtime();
        float fade = fade(now);
        if (icon == null || fade <= 0f) {
            return;
        }
        View text = anchor.get();
        // A hidden anchor needs no frames: showing it again invalidates the host, which redraws us.
        if (text == null || text.getVisibility() != View.VISIBLE || text.getWidth() == 0) {
            return;
        }
        float alpha = text.getAlpha();
        float x = 0, y = 0;
        View v = text;
        while (v != null && v != host) {
            x += v.getX();
            y += v.getY();
            ViewParent p = v.getParent();
            v = p instanceof View ? (View) p : null;
            if (v != null && v != host) {
                if (v.getVisibility() != View.VISIBLE) {
                    return;
                }
                alpha *= v.getAlpha();
            }
        }
        if (v != host || alpha <= 0f) {
            return;
        }

        if (avatarBadge) {
            // Styled as the auto-delete timer's twin: its ring's size and colours, on the
            // mirrored corner, with ChatAvatarContainer cutting the avatar out beneath it.
            int color = Theme.getColor(Theme.key_actionBarDefaultTitle, resourcesProvider);
            if (ring == null) {
                Drawable d = ContextCompat.getDrawable(host.getContext(), R.drawable.msg_autodelete_badge2);
                ring = d != null ? d.mutate() : null;
            }
            if (ring == null) {
                return;
            }
            // TimerDrawable draws the ring from (centre - 10.5dp) at its intrinsic size, so its
            // ring sits (size / 2 - 10.5dp) right of and below the item's centre. Mirror the
            // ring's own centre, not the item's, or the pair ends up lopsided.
            float scale = TIMER_SCALE;
            float dx = (ring.getIntrinsicWidth() / 2f - AndroidUtilities.dpf2(10.5f)) * scale;
            float dy = (ring.getIntrinsicHeight() / 2f - AndroidUtilities.dpf2(10.5f)) * scale;
            float cx = x + badgeCenterX(text) - dx;
            float cy = y + badgeCenterY() + dy;
            canvas.save();
            canvas.scale(scale, scale, cx, cy);
            // A closed ring the timer ring's size: the timer's half-dashed ring stands for a
            // countdown, which a connection state isn't. The asset above only gives the geometry.
            float stroke = AndroidUtilities.dpf2(1.5f);
            ringPaint.setStrokeWidth(stroke);
            ringPaint.setColor(color);
            ringPaint.setAlpha((int) (Color.alpha(color) * alpha * fade));
            canvas.drawCircle(cx, cy, AndroidUtilities.dpf2(9.5f) - stroke / 2f, ringPaint);
            if (color != lastColor) {
                icon.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
                lastColor = color;
            }
            int size = AndroidUtilities.dp(10);
            drawIcon(canvas, now, alpha * fade, Math.round(cx - size / 2f), Math.round(cy - size / 2f), size);
            canvas.restore();
            host.invalidate();
            return;
        }

        int textEnd;
        int textHeight;
        int color;
        if (text instanceof SimpleTextView) {
            SimpleTextView s = (SimpleTextView) text;
            textEnd = s.getTextStartX() - (int) s.getX() + s.getTextWidth() + s.getRightDrawableWidth();
            Drawable right2 = s.getRightDrawable2();
            if (right2 != null) {
                textEnd += AndroidUtilities.dp(4) + right2.getIntrinsicWidth();
            }
            textHeight = s.getTextHeight();
            color = s.getTextColor();
        } else if (text instanceof AnimatedTextView) {
            AnimatedTextView a = (AnimatedTextView) text;
            textEnd = a.getPaddingLeft() + (int) Math.ceil(a.getDrawable().getCurrentWidth());
            textHeight = a.getTextHeight();
            color = a.getTextColor();
        } else {
            return;
        }

        // Superscript: just past the title's end, raised to its cap line.
        int size = AndroidUtilities.dp(12);
        int left = textEnd + AndroidUtilities.dp(2);
        left = Math.max(0, Math.min(left, text.getWidth() - size));
        int top = (text.getHeight() - textHeight) / 2 - AndroidUtilities.dp(2);
        if (color != lastColor) {
            icon.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
            lastColor = color;
        }
        drawIcon(canvas, now, alpha * fade, (int) x + left, (int) y + top, size);
        // Pulse and fade both run off the clock, so keep frames coming while anything is drawn.
        // The overlay draws inside the host's own draw(), so invalidating the host redraws us.
        host.invalidate();
    }

    private void drawIcon(Canvas canvas, long now, float alpha, int l, int t, int size) {
        float phase = (now % PULSE_MS) / (float) PULSE_MS;
        float pulse = 0.4f + 0.6f * (0.5f + 0.5f * (float) Math.cos(phase * 2 * Math.PI));
        icon.setAlpha((int) (255 * alpha * pulse));
        icon.setBounds(l, t, l + size, t + size);
        icon.draw(canvas);
    }

    @Override
    public void setAlpha(int alpha) {
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
