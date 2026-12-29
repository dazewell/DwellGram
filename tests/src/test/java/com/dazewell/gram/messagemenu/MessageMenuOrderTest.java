package com.dazewell.gram.messagemenu;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

public class MessageMenuOrderTest {

    private static final int RETRY = 0, DELETE = 1, FORWARD = 2, COPY = 3, SHARE_FILE = 6, REPLY = 8, UNPIN = 14, STOP_POLL = 26, SHARE_TEXT = 2030;

    /** Applies the order and checks that titles and icons moved together with their options. */
    private static List<Integer> menu(String stored, Integer... options) {
        return menuHiding("", stored, options);
    }

    private static List<Integer> menuHiding(String hidden, String stored, Integer... options) {
        final List<Integer> ids = new ArrayList<>(Arrays.asList(options));
        final List<Integer> icons = new ArrayList<>();
        final List<CharSequence> items = new ArrayList<>();
        for (int id : ids) {
            icons.add(id + 5000);
            items.add("title " + id);
        }
        MessageMenuOrder.apply(stored, hidden, icons, items, ids);
        for (int i = 0; i < ids.size(); i++) {
            assertEquals(ids.get(i) + 5000, (int) icons.get(i));
            assertEquals("title " + ids.get(i), items.get(i));
        }
        return ids;
    }

    @Test
    public void neverEditedLeavesTheMenuAlone() {
        assertEquals(Arrays.asList(DELETE, REPLY, COPY), menu("", DELETE, REPLY, COPY));
        assertEquals(Arrays.asList(DELETE, REPLY, COPY), menu(null, DELETE, REPLY, COPY));
    }

    @Test
    public void storedOrderSortsTheMenu() {
        assertEquals(Arrays.asList(DELETE, FORWARD, REPLY, COPY),
                menu("delete,forward,reply,copy", REPLY, COPY, FORWARD, DELETE));
    }

    @Test
    public void hiddenItemsAreTakenOutWithOrWithoutAnOrder() {
        assertEquals(Arrays.asList(COPY, DELETE), menuHiding("reply,pin", "", REPLY, COPY, UNPIN, DELETE));
        assertEquals(Arrays.asList(DELETE, COPY), menuHiding("reply,gone", "delete,copy", REPLY, COPY, DELETE));
        assertEquals(Arrays.asList(STOP_POLL), menuHiding("reply", "", REPLY, STOP_POLL));
    }

    @Test
    public void failedMessageKeepsDelete() {
        assertEquals(Arrays.asList(RETRY, DELETE), menuHiding("copy,delete", "", RETRY, COPY, DELETE));
    }

    @Test
    public void unlistedItemsKeepTheirSlot() {
        assertEquals(Arrays.asList(RETRY, DELETE, STOP_POLL, REPLY),
                menu("delete,reply", RETRY, REPLY, STOP_POLL, DELETE));
    }

    @Test
    public void bothStatesOfAnItemShareItsPlace() {
        assertEquals(Arrays.asList(UNPIN, REPLY), menu("pin,reply", REPLY, UNPIN));
    }

    @Test
    public void sharingAFileOrTextIsOneItem() {
        for (int share : new int[]{SHARE_FILE, SHARE_TEXT}) {
            assertEquals(Arrays.asList(share, REPLY), menu("share_messages,share_file,reply", REPLY, share));
            assertEquals(Arrays.asList(REPLY), menuHiding("share_file", "", REPLY, share));
        }
    }

    @Test
    public void rowsPastTheLimitOverflow() {
        final int pin = 13, edit = 12, report = 23, details = 2012;
        assertEquals(Arrays.asList(5, 6), MessageMenuOrder.overflow(Arrays.asList(REPLY, COPY, FORWARD, pin, edit, DELETE, details), 5));
        // One row left over would only trade places with More
        assertEquals(Arrays.asList(), MessageMenuOrder.overflow(Arrays.asList(REPLY, COPY, FORWARD, pin, edit, DELETE), 5));
        assertEquals(Arrays.asList(), MessageMenuOrder.overflow(Arrays.asList(), 5));
        // Items the editor doesn't list stay wherever they are, and take a place
        assertEquals(Arrays.asList(4, 5, 6), MessageMenuOrder.overflow(Arrays.asList(REPLY, COPY, FORWARD, pin, edit, report, DELETE, STOP_POLL), 5));
        assertEquals(Arrays.asList(0, 1), MessageMenuOrder.overflow(Arrays.asList(REPLY, DELETE, STOP_POLL, STOP_POLL, STOP_POLL), 3));
    }

    @Test
    public void groupedIconsFollowTheHiddenList() {
        assertEquals(true, MessageMenuOrder.isHidden("reply,delete", REPLY, false));
        assertEquals(false, MessageMenuOrder.isHidden("reply,delete", COPY, false));
        assertEquals(true, MessageMenuOrder.isHidden("reply,delete", DELETE, false));
        assertEquals(false, MessageMenuOrder.isHidden("reply,delete", DELETE, true));
    }

    @Test
    public void applyingTwiceChangesNothing() {
        final List<Integer> once = menu("delete,copy,reply", REPLY, COPY, STOP_POLL, DELETE);
        assertEquals(once, menu("delete,copy,reply", once.toArray(new Integer[0])));
    }

    @Test
    public void parseAlwaysHoldsEveryKeyOnce() {
        final List<String> all = MessageMenuOrder.parse("");
        for (String stored : new String[]{null, ",,", "nonsense", "delete, delete,gone,reply", "details"}) {
            final List<String> parsed = MessageMenuOrder.parse(stored);
            assertEquals(all.size(), parsed.size());
            assertEquals(new HashSet<>(all), new HashSet<>(parsed));
        }
    }

    @Test
    public void newItemFollowsItsDefaultNeighbour() {
        final List<String> stored = MessageMenuOrder.parse("");
        stored.remove("stash");
        stored.remove("repeat_copy");
        stored.add(0, "repeat_copy");
        assertEquals("stash", MessageMenuOrder.parse(String.join(",", stored)).get(1));
    }
}
