package com.dazewell.gram.hidename;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class HideNameTextTest {

    @Test
    public void aPushLosesTheNameInFrontAndKeepsTheMessage() {
        assertEquals("A. S.: Ann Smith was here", HideNameText.inPush("Ann Smith: Ann Smith was here", null, "A. S.", false, "Ann Smith", "Ann Smith", "Ann"));
    }

    @Test
    public void aGroupPushKeepsItsSender() {
        assertEquals("Al @ Group: hi", HideNameText.inPush("Al @ Al's friends: hi", "Al", "Group", false, "Al's friends"));
        assertEquals("Book club @ B. C.: hi", HideNameText.inPush("Book club @ Book club: hi", "Book club", "B. C.", false, "Book club"));
    }

    @Test
    public void theNextNameIsTriedWhenTheFirstIsMissing() {
        assertEquals("Alex reacted to your story", HideNameText.inPush("Ann reacted to your story", null, "Alex", false, null, "Ann Smith", "Ann"));
        assertEquals("You have a new message", HideNameText.inPush("You have a new message", null, "Alex", false, "", "Ann Smith", "Ann"));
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

    @Test
    public void aPinThatQuotesTheTitleLosesBoth() {
        assertEquals("Ann pinned \"S. C. dinner\" in the group S. C.",
                HideNameText.inPush("Ann pinned \"Secret club dinner\" in the group Secret club", "Ann", "S. C.", true, "Secret club"));
    }

    @Test
    public void onlyWholeWordsAreNames() {
        assertEquals("Boss pinned \"Annual report\"", HideNameText.inServiceText("Boss pinned \"Annual report\"", "Boss", "Ann Smith", "Ann"));
        assertEquals("Annual: Boss", HideNameText.inPush("Annual: Ann", null, "Boss", false, "Ann"));
        assertEquals("Boss\u3055\u3093", HideNameText.inPush("\u5c0f\u660e\u3055\u3093", null, "Boss", false, "\u5c0f\u660e"));
    }
}
