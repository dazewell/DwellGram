package com.dazewell.gram.helpers;

import android.graphics.ColorFilter;

import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.CombinedDrawable;

/**
 * The verified badge for an animated status slot. The slot clears its drawable's colour filter on every draw, and a
 * plain CombinedDrawable passes that on to the check every chat row shares, which then stays white until the next
 * theme change. The badge is tinted by the theme, so it takes no filter from outside.
 */
public final class VerifiedBadge {

    private VerifiedBadge() {
    }

    public static CombinedDrawable create() {
        return new CombinedDrawable(Theme.dialogs_verifiedDrawable, Theme.dialogs_verifiedCheckDrawable) {
            @Override
            public void setColorFilter(ColorFilter colorFilter) {
            }
        };
    }
}
