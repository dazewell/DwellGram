/*

 This is the source code of exteraGram for Android.

 We do not and cannot prevent the use of our code,
 but be respectful and credit the original author.

 Copyright @exteraGram, 2022-2026

 Licensed under the GNU GPL v. 3 or later, with the additional terms
 in ADDITIONAL_TERMS.md at the root of the repository.
 (here: docs/licenses/exteraGram-ADDITIONAL_TERMS.md)

 Modified for DwellGram, 2027: the token grammar of exteraGram's MonetUtils.kt, ported to Java and
 split from the color lookup. https://github.com/exteraSquad/exteraGram

*/

package com.dazewell.gram.exteratheme;

/**
 * One color token of an exteraGram theme file: a name, or {@code @key} for the color of another key,
 * then optional modifiers, as in {@code primaryContainer(t=88)}.
 */
final class ExteraToken {
    /** Color name, or the referenced key without its {@code @}. */
    final String name;
    final boolean reference;
    /** A trailing {@code h}: shift the hue toward the system accent. */
    final boolean harmonized;
    final int alpha;
    /** Percent of the color kept when blending from white. */
    final int saturation;
    /** Percent of the color kept when blending from black. */
    final int lightness;
    /** HCT tone to set, or -1 to keep the color's own. */
    final int tone;

    private ExteraToken(String name, boolean reference, boolean harmonized, int alpha, int saturation, int lightness, int tone) {
        this.name = name;
        this.reference = reference;
        this.harmonized = harmonized;
        this.alpha = alpha;
        this.saturation = saturation;
        this.lightness = lightness;
        this.tone = tone;
    }

    static ExteraToken parse(String value) {
        String name = value.trim();
        final boolean reference = name.startsWith("@");
        if (reference) {
            name = name.substring(1);
        }
        // A role such as surfaceContainerHigh ends in h too, but only a value to harmonize is a # literal or has a digit in it.
        final boolean harmonized = !reference && name.endsWith("h") && (name.startsWith("#") || name.chars().anyMatch(Character::isDigit));
        if (harmonized) {
            name = name.substring(0, name.length() - 1);
        }
        int alpha = 100, saturation = 100, lightness = 100, tone = -1;
        final int open = name.indexOf('(');
        if (open > 0 && name.endsWith(")")) {
            for (String pair : name.substring(open + 1, name.length() - 1).split(",")) {
                final int eq = pair.indexOf('=');
                if (eq < 0) {
                    continue;
                }
                final int number;
                try {
                    number = Math.max(0, Math.min(100, Integer.parseInt(pair.substring(eq + 1).trim())));
                } catch (NumberFormatException e) {
                    continue;
                }
                switch (pair.substring(0, eq).trim()) {
                    case "a" -> alpha = number;
                    case "s" -> saturation = number;
                    case "l" -> lightness = number;
                    case "t" -> tone = number;
                }
            }
            name = name.substring(0, open).trim();
        }
        return new ExteraToken(name, reference, harmonized, alpha, saturation, lightness, tone);
    }
}
