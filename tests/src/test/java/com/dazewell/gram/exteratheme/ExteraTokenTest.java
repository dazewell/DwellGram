package com.dazewell.gram.exteratheme;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ExteraTokenTest {

    private static void assertToken(String value, String name, int alpha, int saturation, int lightness, int tone) {
        final ExteraToken token = ExteraToken.parse(value);
        assertEquals(name, token.name);
        assertEquals(alpha, token.alpha);
        assertEquals(saturation, token.saturation);
        assertEquals(lightness, token.lightness);
        assertEquals(tone, token.tone);
    }

    @Test
    public void aPlainNameKeepsItsColor() {
        assertToken("primary", "primary", 100, 100, 100, -1);
        assertToken(" n1_900 ", "n1_900", 100, 100, 100, -1);
    }

    @Test
    public void modifiersAreRead() {
        assertToken("primaryContainer(t=88)", "primaryContainer", 100, 100, 100, 88);
        assertToken("onSurface(a=10)", "onSurface", 10, 100, 100, -1);
        assertToken("surfaceBright(s=92, l=80)", "surfaceBright", 100, 92, 80, -1);
    }

    @Test
    public void aBrokenModifierIsIgnored() {
        assertToken("primary(a=x)", "primary", 100, 100, 100, -1);
        assertToken("primary(a)", "primary", 100, 100, 100, -1);
        assertToken("primary(a=400)", "primary", 100, 100, 100, -1);
    }

    @Test
    public void aReferenceNamesAnotherKey() {
        final ExteraToken token = ExteraToken.parse("@chat_messageTextOut(a=75)");
        assertTrue(token.reference);
        assertEquals("chat_messageTextOut", token.name);
        assertEquals(75, token.alpha);
        assertFalse(ExteraToken.parse("primary").reference);
    }

    @Test
    public void aTrailingHHarmonizesOnlyAValue() {
        assertTrue(ExteraToken.parse("#327fe5h").harmonized);
        assertEquals("#327fe5", ExteraToken.parse("#327fe5h").name);
        assertEquals("#abcdef", ExteraToken.parse("#abcdefh").name);
        assertEquals("-14643754", ExteraToken.parse("-14643754h").name);
        assertFalse(ExteraToken.parse("surfaceContainerHigh").harmonized);
        assertEquals("surfaceContainerHigh", ExteraToken.parse("surfaceContainerHigh").name);
        assertFalse(ExteraToken.parse("@avatar_background2h").harmonized);
    }
}
