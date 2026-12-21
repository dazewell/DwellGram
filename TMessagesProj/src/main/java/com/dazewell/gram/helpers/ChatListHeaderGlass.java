package com.dazewell.gram.helpers;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Build;
import android.view.View;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LiteMode;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundColorProvider;

import xyz.nextalone.nagram.NaConfig;

/**
 * The chat-list header as one pane of the folder strip's glass. It replaces the frost and its scrim rather than
 * sitting on them: an earlier refracted strip laid over both left a heavy band along the edge.
 */
public final class ChatListHeaderGlass implements BlurredBackgroundColorProvider {
    // The strip's lens is a fifth of its 37dp pill; the taller header would get a wider one by default.
    private static final int LENS_DP = 7;
    // Pushes the lens of the other three sides past the screen, so only the bottom edge refracts.
    private static final int OVERSCAN_DP = 16;

    private final BlurredBackgroundDrawable glass;
    private int tint;

    public ChatListHeaderGlass(View view, BlurredBackgroundDrawableViewFactory factory) {
        glass = factory.create(view, this);
        glass.setRadius(0);
        glass.setThickness(AndroidUtilities.dp(LENS_DP));
    }

    /** False when the lens can't run here; the caller then draws the frosted header. */
    public boolean draw(Canvas canvas, Rect bounds, int surfaceColor) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || bounds.isEmpty()
                || !canvas.isHardwareAccelerated() || !LiteMode.isEnabled(LiteMode.FLAG_LIQUID_GLASS)) {
            return false;
        }
        final int newTint = ColorUtils.setAlphaComponent(surfaceColor, Math.round(255 * NaConfig.interfaceStyleBlurAlpha()));
        if (tint != newTint) {
            tint = newTint;
            glass.updateColors();
        }
        final int overscan = AndroidUtilities.dp(OVERSCAN_DP);
        glass.setBounds(bounds.left - overscan, bounds.top - overscan, bounds.right + overscan, bounds.bottom);
        canvas.save();
        canvas.clipRect(bounds);
        glass.draw(canvas);
        canvas.restore();
        return true;
    }

    @Override
    public int getBackgroundColor() {
        return tint;
    }

    @Override
    public int getShadowColor() {
        return 0;
    }

    @Override
    public int getStrokeColorTop() {
        return 0;
    }

    @Override
    public int getStrokeColorBottom() {
        return 0;
    }
}
