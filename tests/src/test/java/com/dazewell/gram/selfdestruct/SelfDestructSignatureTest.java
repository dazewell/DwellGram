package com.dazewell.gram.selfdestruct;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class SelfDestructSignatureTest {

    @Test
    public void itGoesOnItsOwnLineAndComesOffAgain() {
        assertEquals("hi\n!", SelfDestructSignature.apply("hi", "", "!"));
        assertEquals("hi", SelfDestructSignature.apply("hi\n!", "!", ""));
        assertEquals("hi\nboom", SelfDestructSignature.apply("hi\n!", "!", "boom"));
        assertEquals(2, SelfDestructSignature.ownLength("hi\n!", "!"));
    }

    @Test
    public void aPhotoWithoutACaptionGetsOnlyTheSignature() {
        assertEquals("!", SelfDestructSignature.apply("", "", "!"));
        assertEquals("", SelfDestructSignature.apply("!", "!", ""));
    }

    @Test
    public void whatTheUserWroteStays() {
        // edited since: the signature is gone, or was never there
        assertEquals("other", SelfDestructSignature.apply("other", "!", ""));
        assertEquals("wow!", SelfDestructSignature.apply("wow!", "!", ""));
        assertEquals("wow!", SelfDestructSignature.apply("wow!", "", ""));
    }

    @Test
    public void itIsNotAddedTwice() {
        assertEquals("hi\n!", SelfDestructSignature.apply("hi\n!", "!", "!"));
        assertEquals("hi\n!", SelfDestructSignature.apply("hi\n!", "", "!"));
        assertEquals("!", SelfDestructSignature.apply("!", "", "!"));
    }
}
