package com.dazewell.gram.helpers;

import android.graphics.Typeface;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;

/**
 * The typeface for inline code. Upstream uses Typeface.MONOSPACE, but phone font
 * themes can remap the system "monospace" family to a proportional font, and then
 * inline code looks like plain text. The bundled Roboto Mono is the same everywhere.
 */
public final class InlineMonoTypeface {

    private InlineMonoTypeface() {
    }

    // Holder idiom: message layouts are built off the main thread, so the load has to be thread-safe.
    private static final class Holder {
        static final Typeface TYPEFACE = load();
    }

    public static Typeface get() {
        return Holder.TYPEFACE;
    }

    private static Typeface load() {
        try {
            return new Typeface.Builder(ApplicationLoader.applicationContext.getAssets(), AndroidUtilities.TYPEFACE_ROBOTO_MONO)
                    .setFallback("monospace")
                    .build();
        } catch (Exception e) {
            return Typeface.MONOSPACE;
        }
    }
}
