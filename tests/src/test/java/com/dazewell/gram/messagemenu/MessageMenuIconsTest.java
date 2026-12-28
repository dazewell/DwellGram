package com.dazewell.gram.messagemenu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class MessageMenuIconsTest {

    private static final int RETRY = 0, DELETE = 1, COPY = 3, SAVE_PHOTO = 4, SAVE_MEDIA = 7, REPLY = 8;

    @Test
    public void neverEditedFollowsTheOldSwitch() {
        assertFalse(MessageMenuIcons.isEdited(""));
        assertFalse(MessageMenuIcons.isEdited(null));
        assertEquals(Arrays.asList("reply", "copy", "copy_photo", "copy_link", "delete", "edit", "forward"), MessageMenuIcons.parse("", true));
        assertEquals(Collections.emptyList(), MessageMenuIcons.parse("", false));
    }

    @Test
    public void emptiedStaysEmpty() {
        final String stored = MessageMenuIcons.serialize(Collections.emptyList());
        assertTrue(MessageMenuIcons.isEdited(stored));
        assertEquals(Collections.emptyList(), MessageMenuIcons.parse(stored, true));
    }

    @Test
    public void storedIconsRoundTrip() {
        final List<String> icons = Arrays.asList("pin", "stash", "reply");
        assertEquals(icons, MessageMenuIcons.parse(MessageMenuIcons.serialize(icons), true));
    }

    @Test
    public void badValuesAreDroppedAndEveryItemCanBeAnIcon() {
        assertEquals(Arrays.asList("copy", "pin"), MessageMenuIcons.parse("copy, gone,,pin,copy", true));
        final List<String> all = MessageMenuOrder.parse("");
        assertEquals(all, MessageMenuIcons.parse(MessageMenuIcons.serialize(all), true));
    }

    @Test
    public void pickFollowsTheIconsOrderAndSkipsWhatTheMessageLacks() {
        final List<Integer> options = Arrays.asList(RETRY, REPLY, COPY, DELETE);
        assertEquals(Arrays.asList(3, 1), MessageMenuIcons.pick(Arrays.asList("delete", "edit", "reply"), options));
    }

    @Test
    public void pickTakesEveryOptionOfAKey() {
        assertEquals(Arrays.asList(0, 2), MessageMenuIcons.pick(Collections.singletonList("save_gallery"), Arrays.asList(SAVE_PHOTO, COPY, SAVE_MEDIA)));
    }

    @Test
    public void upToFiveShareARowThenEvenRows() {
        final int[] perRow = {0, 1, 2, 3, 4, 5, 3, 4, 4, 5, 5, 4, 4, 5};
        for (int count = 0; count < perRow.length; count++) assertEquals(perRow[count], MessageMenuIcons.perRow(count));
    }
}
