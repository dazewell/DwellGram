/*

 This is the source code of exteraGram for Android.

 We do not and cannot prevent the use of our code,
 but be respectful and credit the original author.

 Copyright @exteraGram, 2022-2026

 Licensed under the GNU GPL v. 3 or later, with the additional terms
 in ADDITIONAL_TERMS.md at the root of the repository.
 (here: docs/licenses/exteraGram-ADDITIONAL_TERMS.md)

 Modified for DwellGram, 2027: the color lookup of exteraGram's MonetUtils.kt, ported to Java. The
 dark brightness setting, the roles no theme uses and the process-wide cache are left out.
 https://github.com/exteraSquad/exteraGram

*/

package com.dazewell.gram.exteratheme;

import android.graphics.Color;
import android.os.Build;
import android.util.SparseIntArray;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeColors;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import tw.nekomimi.nekogram.helpers.MonetHelper;

/**
 * Resolves the colors of exteraGram's Monet themes: Material 3 roles such as {@code surfaceContainer}, system
 * palette tones and references to other keys. One instance reads one theme file, on whichever thread loads it, and
 * shares nothing with other instances; the static maps are never written after class init.
 */
public final class ExteraMonet {
    /** First line of these theme files. Only a file that has it is read with this grammar. */
    private static final String SCHEME = "monetScheme=";

    private static final Map<String, Integer> PALETTE = new HashMap<>();
    private static final Map<String, Integer> FIXED = new HashMap<>();
    private static final Map<String, Role> ROLES = new HashMap<>();

    private final boolean dark;
    private final HashMap<String, Integer> cache = new HashMap<>();
    private final HashMap<String, ExteraToken> references = new HashMap<>();

    private ExteraMonet(boolean dark) {
        this.dark = dark;
    }

    /** A reader for the rest of the file when this line declares a scheme, otherwise null. */
    public static ExteraMonet fromSchemeLine(String line) {
        return line.startsWith(SCHEME) ? new ExteraMonet("dark".equals(line.substring(SCHEME.length()).trim())) : null;
    }

    public static int getColor(String value, boolean dark) {
        return new ExteraMonet(dark).read(null, value);
    }

    /** The color of one {@code key=value} line. A reference reads as 0 until {@link #resolveReferences}. */
    public int read(String key, String value) {
        references.remove(key); // the last line for a key wins
        final Integer cached = cache.get(value);
        if (cached != null) {
            return cached;
        }
        final ExteraToken token = ExteraToken.parse(value);
        if (token.reference) {
            references.put(key, token);
            return 0;
        }
        int color;
        try {
            color = resolve(token);
        } catch (Exception e) {
            FileLog.e("Error loading color " + value, e);
            color = 0;
        }
        cache.put(value, color);
        return color;
    }

    /** Fills in the keys that take another key's color. Call once the whole file is read, since a target may come later. */
    public void resolveReferences(SparseIntArray colors) {
        final HashMap<String, Integer> resolved = new HashMap<>();
        for (String key : references.keySet()) {
            resolveReference(key, colors, resolved, new HashSet<>());
        }
    }

    private int resolveReference(String key, SparseIntArray colors, Map<String, Integer> resolved, Set<String> visiting) {
        final Integer done = resolved.get(key);
        if (done != null) {
            return done;
        }
        final int keyId = ThemeColors.stringKeyToInt(key);
        final ExteraToken token = references.get(key);
        if (token == null) {
            if (keyId < 0) {
                return 0;
            }
            return colors.indexOfKey(keyId) >= 0 ? colors.get(keyId) : Theme.getDefaultColor(keyId);
        }
        if (!visiting.add(key)) {
            FileLog.e("theme reference cycle at " + key);
            return 0;
        }
        final int color = applyModifiers(resolveReference(token.name, colors, resolved, visiting), token);
        visiting.remove(key);
        resolved.put(key, color);
        if (keyId >= 0) {
            colors.put(keyId, color);
        }
        return color;
    }

    private int resolve(ExteraToken token) {
        final char first = token.name.isEmpty() ? 0 : token.name.charAt(0);
        int color;
        boolean harmonize = token.harmonized;
        if (first == '#') {
            color = Color.parseColor(token.name);
        } else if (!Character.isLetter(first)) {
            color = Utilities.parseInt(token.name);
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return 0;
        } else {
            final Role role = ROLES.get(token.name);
            color = role != null ? role.resolve(dark) : named(token.name);
            harmonize |= token.name.startsWith("mR") || token.name.startsWith("mG");
        }
        color = applyModifiers(color, token);
        if (harmonize && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            color = ColorUtils.setAlphaComponent(MonetHelper.harmonizeColor(color), Color.alpha(color));
        }
        return color;
    }

    private static int named(String name) {
        final Integer fixed = FIXED.get(name);
        if (fixed != null) {
            return fixed;
        }
        final Integer id = PALETTE.get(name);
        // The Gboard themes' keyboard tones live in MonetHelper, which the composer also asks for them.
        return id != null ? ApplicationLoader.applicationContext.getColor(id) : MonetHelper.getColor(name);
    }

    private static int applyModifiers(int color, ExteraToken token) {
        if (token.tone >= 0) {
            final float[] hct = new float[3];
            ColorUtils.colorToM3HCT(color, hct);
            color = ColorUtils.setAlphaComponent(ColorUtils.M3HCTToColor(hct[0], hct[1], token.tone), Color.alpha(color));
        }
        if (token.saturation != 100) {
            color = ColorUtils.blendARGB(Color.WHITE, color, token.saturation / 100f);
        }
        if (token.lightness != 100) {
            color = ColorUtils.blendARGB(Color.BLACK, color, token.lightness / 100f);
        }
        if (token.alpha != 100) {
            color = ColorUtils.setAlphaComponent(color, (int) (token.alpha * 2.55f));
        }
        return color;
    }

    /**
     * Extera Dark's page tone is windowBackgroundGray and windowBackgroundWhite is the brighter card on it. Chat
     * lists paint themselves with the card key, so under that theme they take the page key instead.
     */
    public static int chatListKey(int key) {
        if (key != Theme.key_windowBackgroundWhite && key != Theme.key_actionBarDefault) {
            return key;
        }
        final Theme.ThemeInfo theme = Theme.getActiveTheme();
        return theme != null && theme.isExteraFamily() && theme.isMonetDark() ? Theme.key_windowBackgroundGray : key;
    }

    /** For surfaces that are also drawn inside a chat, which may have its own theme. */
    public static int chatListKey(int key, Theme.ResourcesProvider provider) {
        return paints(provider) ? chatListKey(key) : key;
    }

    // Static, because ThemeBind holds providers weakly and re-reads them when the theme changes.
    private static final Theme.ResourcesProvider CHAT_LIST_COLORS = new Theme.ResourcesProvider() {
        @Override
        public int getColor(int key) {
            return Theme.getColor(chatListKey(key));
        }
    };

    /** For ThemeBind, which keeps the key and would not notice a theme switch if it were given a mapped one. */
    public static Theme.ResourcesProvider chatListColors(Theme.ResourcesProvider base) {
        return base != null ? base : CHAT_LIST_COLORS;
    }

    /** False in a chat that has its own theme: its colours are not Extera's even while Extera is active. */
    public static boolean paints(Theme.ResourcesProvider provider) {
        final Theme.ThemeInfo theme = Theme.getActiveTheme();
        return theme != null && theme.isExteraFamily() && (provider == null || provider.isMonet());
    }

    /**
     * A muted counter sits on secondaryContainer, where the normal counter's onPrimary text is unreadable. This key
     * is onSecondaryContainer in all four themes; the verifier checks that. Not chat_serviceText, which has the same
     * value: Theme.getColor() turns that one white over a wallpaper.
     */
    public static int mutedCounterTextKey(Theme.ResourcesProvider provider) {
        return paints(provider) ? Theme.key_sharedMedia_linkPlaceholderText : Theme.key_chats_unreadCounterText;
    }

    /** Text and icons upstream hardcodes as white on the accent, which is pale in the dark Extera themes. */
    public static int onAccentColor() {
        return paints(null) ? Theme.getColor(Theme.key_featuredStickers_buttonText) : Color.WHITE;
    }

    /** {@link #onAccentColor()} for ThemeBind, whatever key it is bound to. Static for the same reason as above. */
    public static final Theme.ResourcesProvider ON_ACCENT = new Theme.ResourcesProvider() {
        @Override
        public int getColor(int key) {
            return onAccentColor();
        }
    };

    /** How strongly the selected tab is filled in the rounded bottom bar: exteraGram's is half as strong as ours. */
    public static float tabSelectorAlpha(Theme.ResourcesProvider provider) {
        return paints(provider) ? .09f : .18f;
    }

    private static final class Role {
        private final int light;
        private final int dark;
        private final String fallbackLight;
        private final String fallbackDark;
        private float darkMinTone = -1f;
        private float darkMaxTone = -1f;
        private float lightMaxTone = -1f;
        private float maxChroma = -1f;
        private float fallbackMaxChroma = -1f;

        private Role(int light, int dark, String fallbackLight, String fallbackDark) {
            this.light = light;
            this.dark = dark;
            this.fallbackLight = fallbackLight;
            this.fallbackDark = fallbackDark;
        }

        private Role darkMinTone(float tone) {
            darkMinTone = tone;
            return this;
        }

        private Role darkMaxTone(float tone) {
            darkMaxTone = tone;
            return this;
        }

        private Role lightMaxTone(float tone) {
            lightMaxTone = tone;
            return this;
        }

        private Role maxChroma(float chroma) {
            maxChroma = chroma;
            return this;
        }

        private Role fallbackMaxChroma(float chroma) {
            fallbackMaxChroma = chroma;
            return this;
        }

        // Some system palettes put a role at a tone its text can't be read on; those take the fallback tone instead.
        private int resolve(boolean isDark) {
            final String fallback = isDark ? fallbackDark : fallbackLight;
            // The system has the roles themselves from Android 14.
            int color = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                    ? ApplicationLoader.applicationContext.getColor(isDark ? dark : light)
                    : fallback(fallback);
            final float minTone = isDark ? darkMinTone : -1f;
            final float maxTone = isDark ? darkMaxTone : lightMaxTone;
            final float[] hct = new float[3];
            ColorUtils.colorToM3HCT(color, hct);
            float chromaCap = maxChroma;
            if (minTone >= 0f && hct[2] < minTone || maxTone >= 0f && hct[2] > maxTone) {
                color = fallback(fallback);
                ColorUtils.colorToM3HCT(color, hct);
                if (fallbackMaxChroma >= 0f) {
                    chromaCap = fallbackMaxChroma;
                }
            }
            return chromaCap >= 0f && hct[1] > chromaCap ? ColorUtils.M3HCTToColor(hct[0], chromaCap, hct[2]) : color;
        }

        /** {@code n1:94} is the n1 palette at tone 94, for tones the system palette has no step for. */
        private static int fallback(String name) {
            final int separator = name.indexOf(':');
            if (separator < 0) {
                return named(name);
            }
            final float[] hct = new float[3];
            ColorUtils.colorToM3HCT(named(name.substring(0, separator) + "_500"), hct);
            return ColorUtils.M3HCTToColor(hct[0], hct[1], Float.parseFloat(name.substring(separator + 1)));
        }
    }

    private static Role role(String name, int light, int dark, String fallbackLight, String fallbackDark) {
        final Role role = new Role(light, dark, fallbackLight, fallbackDark);
        ROLES.put(name, role);
        return role;
    }

    static {
        FIXED.put("mBlack", 0xFF000000);
        FIXED.put("mWhite", 0xFFFFFFFF);
        FIXED.put("mRed200", 0xFFEF9A9A);
        FIXED.put("mRed500", 0xFFF44336);
        FIXED.put("mRed800", 0xFFC62828);
        FIXED.put("mGreen200", 0xFFA5D6A7);
        FIXED.put("mGreen500", 0xFF4CAF50);
        FIXED.put("mGreen800", 0xFF2E7D32);
        FIXED.put("mError10", 0xFF410E0B);
        FIXED.put("mError20", 0xFF601410);
        FIXED.put("mError30", 0xFF8C1D18);
        FIXED.put("mError40", 0xFFB3261E);
        FIXED.put("mError80", 0xFFF2B8B5);
        FIXED.put("mError90", 0xFFF9DEDC);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            initPalette();
            initRoles();
        }
    }

    private static void initPalette() {
        PALETTE.put("a1_10", android.R.color.system_accent1_10);
        PALETTE.put("a1_50", android.R.color.system_accent1_50);
        PALETTE.put("a1_100", android.R.color.system_accent1_100);
        PALETTE.put("a1_200", android.R.color.system_accent1_200);
        PALETTE.put("a1_300", android.R.color.system_accent1_300);
        PALETTE.put("a1_400", android.R.color.system_accent1_400);
        PALETTE.put("a1_500", android.R.color.system_accent1_500);
        PALETTE.put("a1_600", android.R.color.system_accent1_600);
        PALETTE.put("a1_700", android.R.color.system_accent1_700);
        PALETTE.put("a1_800", android.R.color.system_accent1_800);
        PALETTE.put("a1_900", android.R.color.system_accent1_900);
        PALETTE.put("a2_10", android.R.color.system_accent2_10);
        PALETTE.put("a2_50", android.R.color.system_accent2_50);
        PALETTE.put("a2_100", android.R.color.system_accent2_100);
        PALETTE.put("a2_200", android.R.color.system_accent2_200);
        PALETTE.put("a2_300", android.R.color.system_accent2_300);
        PALETTE.put("a2_400", android.R.color.system_accent2_400);
        PALETTE.put("a2_500", android.R.color.system_accent2_500);
        PALETTE.put("a2_600", android.R.color.system_accent2_600);
        PALETTE.put("a2_700", android.R.color.system_accent2_700);
        PALETTE.put("a2_800", android.R.color.system_accent2_800);
        PALETTE.put("a2_900", android.R.color.system_accent2_900);
        PALETTE.put("a3_10", android.R.color.system_accent3_10);
        PALETTE.put("a3_50", android.R.color.system_accent3_50);
        PALETTE.put("a3_100", android.R.color.system_accent3_100);
        PALETTE.put("a3_200", android.R.color.system_accent3_200);
        PALETTE.put("a3_300", android.R.color.system_accent3_300);
        PALETTE.put("a3_400", android.R.color.system_accent3_400);
        PALETTE.put("a3_500", android.R.color.system_accent3_500);
        PALETTE.put("a3_600", android.R.color.system_accent3_600);
        PALETTE.put("a3_700", android.R.color.system_accent3_700);
        PALETTE.put("a3_800", android.R.color.system_accent3_800);
        PALETTE.put("a3_900", android.R.color.system_accent3_900);
        PALETTE.put("n1_10", android.R.color.system_neutral1_10);
        PALETTE.put("n1_50", android.R.color.system_neutral1_50);
        PALETTE.put("n1_100", android.R.color.system_neutral1_100);
        PALETTE.put("n1_200", android.R.color.system_neutral1_200);
        PALETTE.put("n1_300", android.R.color.system_neutral1_300);
        PALETTE.put("n1_400", android.R.color.system_neutral1_400);
        PALETTE.put("n1_500", android.R.color.system_neutral1_500);
        PALETTE.put("n1_600", android.R.color.system_neutral1_600);
        PALETTE.put("n1_700", android.R.color.system_neutral1_700);
        PALETTE.put("n1_800", android.R.color.system_neutral1_800);
        PALETTE.put("n1_900", android.R.color.system_neutral1_900);
        PALETTE.put("n2_10", android.R.color.system_neutral2_10);
        PALETTE.put("n2_50", android.R.color.system_neutral2_50);
        PALETTE.put("n2_100", android.R.color.system_neutral2_100);
        PALETTE.put("n2_200", android.R.color.system_neutral2_200);
        PALETTE.put("n2_300", android.R.color.system_neutral2_300);
        PALETTE.put("n2_400", android.R.color.system_neutral2_400);
        PALETTE.put("n2_500", android.R.color.system_neutral2_500);
        PALETTE.put("n2_600", android.R.color.system_neutral2_600);
        PALETTE.put("n2_700", android.R.color.system_neutral2_700);
        PALETTE.put("n2_800", android.R.color.system_neutral2_800);
        PALETTE.put("n2_900", android.R.color.system_neutral2_900);
    }

    private static void initRoles() {
        role("primary", android.R.color.system_primary_light, android.R.color.system_primary_dark, "a1_600", "a1_200");
        role("onPrimary", android.R.color.system_on_primary_light, android.R.color.system_on_primary_dark, "mWhite", "a1_800");
        role("primaryContainer", android.R.color.system_primary_container_light, android.R.color.system_primary_container_dark, "a1_100", "a1_700").darkMaxTone(45f);
        role("onPrimaryContainer", android.R.color.system_on_primary_container_light, android.R.color.system_on_primary_container_dark, "a1_900", "a1_100").darkMinTone(60f).fallbackMaxChroma(12f);
        role("primaryFixed", android.R.color.system_primary_fixed, android.R.color.system_primary_fixed, "a1_100", "a1_100");
        role("primaryFixedDim", android.R.color.system_primary_fixed_dim, android.R.color.system_primary_fixed_dim, "a1_200", "a1_200");
        role("onPrimaryFixed", android.R.color.system_on_primary_fixed, android.R.color.system_on_primary_fixed, "a1_900", "a1_900").darkMaxTone(50f).lightMaxTone(50f);
        role("onPrimaryFixedVariant", android.R.color.system_on_primary_fixed_variant, android.R.color.system_on_primary_fixed_variant, "a1_700", "a1_700").darkMaxTone(55f).lightMaxTone(55f);
        role("secondary", android.R.color.system_secondary_light, android.R.color.system_secondary_dark, "a2_600", "a2_200");
        role("onSecondary", android.R.color.system_on_secondary_light, android.R.color.system_on_secondary_dark, "mWhite", "a2_800");
        role("secondaryContainer", android.R.color.system_secondary_container_light, android.R.color.system_secondary_container_dark, "a2_100", "a2_700");
        role("onSecondaryContainer", android.R.color.system_on_secondary_container_light, android.R.color.system_on_secondary_container_dark, "a2_900", "a2_100");
        role("secondaryFixed", android.R.color.system_secondary_fixed, android.R.color.system_secondary_fixed, "a2_100", "a2_100");
        role("secondaryFixedDim", android.R.color.system_secondary_fixed_dim, android.R.color.system_secondary_fixed_dim, "a2_200", "a2_200");
        role("onSecondaryFixed", android.R.color.system_on_secondary_fixed, android.R.color.system_on_secondary_fixed, "a2_900", "a2_900");
        role("onSecondaryFixedVariant", android.R.color.system_on_secondary_fixed_variant, android.R.color.system_on_secondary_fixed_variant, "a2_700", "a2_700");
        role("tertiary", android.R.color.system_tertiary_light, android.R.color.system_tertiary_dark, "a3_600", "a3_200");
        role("onTertiary", android.R.color.system_on_tertiary_light, android.R.color.system_on_tertiary_dark, "mWhite", "a3_800");
        role("tertiaryContainer", android.R.color.system_tertiary_container_light, android.R.color.system_tertiary_container_dark, "a3_100", "a3_700");
        role("onTertiaryContainer", android.R.color.system_on_tertiary_container_light, android.R.color.system_on_tertiary_container_dark, "a3_900", "a3_100");
        role("tertiaryFixed", android.R.color.system_tertiary_fixed, android.R.color.system_tertiary_fixed, "a3_100", "a3_100");
        role("tertiaryFixedDim", android.R.color.system_tertiary_fixed_dim, android.R.color.system_tertiary_fixed_dim, "a3_200", "a3_200");
        role("onTertiaryFixed", android.R.color.system_on_tertiary_fixed, android.R.color.system_on_tertiary_fixed, "a3_900", "a3_900");
        role("onTertiaryFixedVariant", android.R.color.system_on_tertiary_fixed_variant, android.R.color.system_on_tertiary_fixed_variant, "a3_700", "a3_700");
        role("error", android.R.color.system_error_light, android.R.color.system_error_dark, "mError40", "mError80");
        role("onError", android.R.color.system_on_error_light, android.R.color.system_on_error_dark, "mWhite", "mError20");
        role("errorContainer", android.R.color.system_error_container_light, android.R.color.system_error_container_dark, "mError90", "mError30");
        role("onErrorContainer", android.R.color.system_on_error_container_light, android.R.color.system_on_error_container_dark, "mError10", "mError90");
        role("background", android.R.color.system_background_light, android.R.color.system_background_dark, "n1:98", "n1:6");
        role("onBackground", android.R.color.system_on_background_light, android.R.color.system_on_background_dark, "n1_900", "n1_100").maxChroma(12f);
        role("surface", android.R.color.system_surface_light, android.R.color.system_surface_dark, "n1:98", "n1:6");
        role("onSurface", android.R.color.system_on_surface_light, android.R.color.system_on_surface_dark, "n1_900", "n1_100").maxChroma(12f);
        role("surfaceVariant", android.R.color.system_surface_variant_light, android.R.color.system_surface_variant_dark, "n2_100", "n2_700");
        role("onSurfaceVariant", android.R.color.system_on_surface_variant_light, android.R.color.system_on_surface_variant_dark, "n2_700", "n2_200");
        role("surfaceDim", android.R.color.system_surface_dim_light, android.R.color.system_surface_dim_dark, "n1:87", "n1:6");
        role("surfaceBright", android.R.color.system_surface_bright_light, android.R.color.system_surface_bright_dark, "n1:98", "n1:24");
        role("surfaceContainerLowest", android.R.color.system_surface_container_lowest_light, android.R.color.system_surface_container_lowest_dark, "mWhite", "n1:4");
        role("surfaceContainerLow", android.R.color.system_surface_container_low_light, android.R.color.system_surface_container_low_dark, "n1:96", "n1_900");
        role("surfaceContainer", android.R.color.system_surface_container_light, android.R.color.system_surface_container_dark, "n1:94", "n1:12");
        role("surfaceContainerHigh", android.R.color.system_surface_container_high_light, android.R.color.system_surface_container_high_dark, "n1:92", "n1:17");
        role("surfaceContainerHighest", android.R.color.system_surface_container_highest_light, android.R.color.system_surface_container_highest_dark, "n1_100", "n1:22");
        role("outline", android.R.color.system_outline_light, android.R.color.system_outline_dark, "n2_500", "n2_400");
        role("outlineVariant", android.R.color.system_outline_variant_light, android.R.color.system_outline_variant_dark, "n2_200", "n2_700");
    }
}
