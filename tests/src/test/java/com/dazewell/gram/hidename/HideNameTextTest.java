package com.dazewell.gram.hidename;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class HideNameTextTest {

    @Test
    public void aPushLosesTheNameInFrontAndKeepsTheMessage() {
        assertEquals("A. S.: Ann Smith was here", HideNameText.inPush("Ann Smith: Ann Smith was here", null, "A. S.", "Ann Smith", "Ann Smith", "Ann"));
    }

    @Test
    public void aGroupPushKeepsItsSender() {
        assertEquals("Al @ Group: hi", HideNameText.inPush("Al @ Al's friends: hi", "Al", "Group", "Al's friends"));
        assertEquals("Book club @ B. C.: hi", HideNameText.inPush("Book club @ Book club: hi", "Book club", "B. C.", "Book club"));
    }

    @Test
    public void theNextNameIsTriedWhenTheFirstIsMissing() {
        assertEquals("Alex reacted to your story", HideNameText.inPush("Ann reacted to your story", null, "Alex", null, "Ann Smith", "Ann"));
        assertEquals("You have a new message", HideNameText.inPush("You have a new message", null, "Alex", "", "Ann Smith", "Ann"));
    }

    @Test
    public void aServiceTextLosesEveryMention() {
        assertEquals("Alex paid. Alex gets a gift", HideNameText.inServiceText("Ann paid. Ann gets a gift", "Alex", "Ann Smith", "Ann"));
    }

    @Test
    public void aServiceTextThatHasTheLabelIsNotSwappedTwice() {
        assertEquals("A. joined", HideNameText.inServiceText("A. joined", "A.", "A", "A"));
        assertEquals("Ann joined", HideNameText.inServiceText("Ann Smith joined", "Ann", "Ann Smith", "Ann"));
    }
}
