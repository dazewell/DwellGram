package com.dazewell.gram.composer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dazewell.gram.AppTest;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class PastedImagesStoreTest extends AppTest {

    private static final String CHAT = PastedImagesStore.chatKey(700, 0, 0);

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private String file(String name) throws Exception {
        return folder.newFile(name).getAbsolutePath();
    }

    private static PastedImagesStore.Image paste(int account, String chat, String path) {
        PastedImagesStore.Image image = PastedImagesStore.add(account, chat, path);
        PastedImagesStore.setReady(account, chat, image);
        return image;
    }

    private static List<String> shown(int account, String chat) {
        List<String> paths = new ArrayList<>();
        for (PastedImagesStore.Image image : PastedImagesStore.get(account, chat)) paths.add(image.entry.path);
        return paths;
    }

    private static void killApp() throws Exception {
        settle(PastedImagesStore::afterWrites);
        restart();
    }

    @Test
    public void theyComeBackInOrderAfterAKill() throws Exception {
        String first = file("1.jpg"), second = file("2.jpg");
        paste(1, CHAT, first);
        paste(1, CHAT, second).entry.hasSpoiler = true;
        PastedImagesStore.save(1, CHAT);
        killApp();
        assertEquals(List.of(first, second), shown(1, CHAT));
        assertFalse(PastedImagesStore.get(1, CHAT).get(0).entry.hasSpoiler);
        assertTrue(PastedImagesStore.get(1, CHAT).get(1).entry.hasSpoiler);
    }

    @Test
    public void theyStayWithTheirAccountChatAndTopic() throws Exception {
        paste(1, CHAT, file("1.jpg"));
        assertEquals(List.of(), shown(2, CHAT));
        assertEquals(List.of(), shown(1, PastedImagesStore.chatKey(701, 0, 0)));
        assertEquals(List.of(), shown(1, PastedImagesStore.chatKey(700, 5, 0)));
        assertEquals(List.of(), shown(1, PastedImagesStore.chatKey(700, 0, 1)));
    }

    @Test
    public void aHalfCopiedFileDoesNotComeBack() throws Exception {
        String whole = file("1.jpg");
        PastedImagesStore.add(1, CHAT, file("2.jpg"));
        paste(1, CHAT, whole);
        killApp();
        assertEquals(List.of(whole), shown(1, CHAT));
    }

    @Test
    public void aCopyThatEndsAfterItsImageWasRemovedLeavesNoFile() throws Exception {
        File file = folder.newFile("1.jpg");
        PastedImagesStore.Image image = PastedImagesStore.add(1, CHAT, file.getAbsolutePath());
        PastedImagesStore.remove(1, CHAT, image);
        file.createNewFile();
        assertFalse(PastedImagesStore.setReady(1, CHAT, image));
        assertFalse(file.exists());
    }

    @Test
    public void removingAnImageThatWasJustSentKeepsItsFile() throws Exception {
        String path = file("1.jpg");
        PastedImagesStore.Image image = paste(1, CHAT, path);
        PastedImagesStore.take(1, CHAT);
        PastedImagesStore.remove(1, CHAT, image);
        assertTrue(new File(path).exists());
    }

    @Test
    public void loggingOutForgetsOnlyThatAccountsImages() throws Exception {
        String unread = file("1.jpg"), other = file("2.jpg"), open = file("3.jpg"), copying = file("4.jpg");
        paste(1, CHAT, unread);
        paste(2, CHAT, other);
        killApp();
        String openChat = PastedImagesStore.chatKey(701, 0, 0);
        paste(1, openChat, open);
        PastedImagesStore.Image late = PastedImagesStore.add(1, openChat, copying);
        PastedImagesStore.clearAccountState(1);
        assertFalse(PastedImagesStore.setReady(1, openChat, late));
        killApp();
        assertEquals(List.of(), shown(1, CHAT));
        assertEquals(List.of(), shown(1, openChat));
        assertEquals(List.of(other), shown(2, CHAT));
        for (String path : List.of(unread, open, copying)) assertFalse(new File(path).exists());
        assertTrue(new File(other).exists());
    }

    @Test
    public void sentImagesAreForgottenButKeepTheirFiles() throws Exception {
        String path = file("1.jpg");
        paste(1, CHAT, path);
        assertEquals(1, PastedImagesStore.take(1, CHAT).size());
        killApp();
        assertEquals(List.of(), shown(1, CHAT));
        assertTrue(new File(path).exists());
    }

    @Test
    public void aStoredValueThatCanNotBeReadIsEmpty() throws Exception {
        org.telegram.messenger.ApplicationLoader.applicationContext.getSharedPreferences("pastedimages_1", 0)
                .edit().putString(CHAT, "not json").commit();
        assertEquals(List.of(), shown(1, CHAT));
    }

    @Test
    public void discardedImagesCanBePutBackInFront() throws Exception {
        String first = file("1.jpg"), second = file("2.jpg");
        paste(1, CHAT, first);
        List<PastedImagesStore.Image> dropped = PastedImagesStore.take(1, CHAT);
        paste(1, CHAT, second);
        PastedImagesStore.putBack(1, CHAT, dropped);
        killApp();
        assertEquals(List.of(first, second), shown(1, CHAT));
    }

    @Test
    public void undoBringsDiscardedImagesBack() throws Exception {
        String first = file("1.jpg"), second = file("2.jpg");
        paste(1, CHAT, first);
        ArrayList<PastedImagesStore.Image> discarded = PastedImagesStore.discard(1, CHAT);
        assertEquals(List.of(), shown(1, CHAT));
        paste(1, CHAT, second);
        PastedImagesStore.undoDiscard(1, CHAT, discarded);
        PastedImagesStore.deleteDiscarded(1, CHAT, discarded);
        killApp();
        assertEquals(List.of(first, second), shown(1, CHAT));
        assertTrue(new File(first).exists());
    }

    @Test
    public void discardedImagesAreDeletedAlsoAfterAKill() throws Exception {
        String now = file("1.jpg"), later = file("2.jpg");
        paste(1, CHAT, now);
        PastedImagesStore.deleteDiscarded(1, CHAT, PastedImagesStore.discard(1, CHAT));
        assertFalse(new File(now).exists());
        paste(1, CHAT, later);
        PastedImagesStore.discard(1, CHAT);
        killApp();
        assertEquals(List.of(), shown(1, CHAT));
        assertTrue(new File(later).setLastModified(System.currentTimeMillis() - 2 * PastedImagesStore.KEEP_MS));
        PastedImagesStore.dropOld(1);
        assertFalse(new File(later).exists());
    }

    @Test
    public void everyDiscardedImageIsDeletedWhenThereAreMoreThanAnAlbumHolds() throws Exception {
        List<String> paths = new ArrayList<>();
        for (int i = 0; i < PastedImagesStore.LIMIT + 2; i++) {
            paths.add(file(i + ".jpg"));
            paste(1, CHAT, paths.get(i));
            PastedImagesStore.discard(1, CHAT);
        }
        killApp();
        PastedImagesStore.clearAccountState(1);
        for (String path : paths) assertFalse(new File(path).exists());
    }

    @Test
    public void undoAfterALogoutBringsNothingBack() throws Exception {
        paste(1, CHAT, file("1.jpg"));
        ArrayList<PastedImagesStore.Image> discarded = PastedImagesStore.discard(1, CHAT);
        PastedImagesStore.clearAccountState(1);
        PastedImagesStore.undoDiscard(1, CHAT, discarded);
        assertEquals(List.of(), shown(1, CHAT));
    }

    @Test
    public void onlyImagesLeftBehindForLongAreDropped() throws Exception {
        String old = file("1.jpg"), recent = file("2.jpg"), otherChat = PastedImagesStore.chatKey(701, 0, 0);
        paste(1, CHAT, old);
        paste(1, otherChat, recent);
        assertTrue(new File(old).setLastModified(System.currentTimeMillis() - 2 * PastedImagesStore.KEEP_MS));
        killApp();
        PastedImagesStore.dropOld(1);
        assertEquals(List.of(), shown(1, CHAT));
        assertEquals(List.of(recent), shown(1, otherChat));
        assertFalse(new File(old).exists());
    }

    @Test
    public void anImageThatLostItsEditIsDropped() throws Exception {
        paste(1, CHAT, file("1.jpg")).entry.imagePath = folder.getRoot() + "/gone.jpg";
        settle(PastedImagesStore::afterWrites);
        PastedImagesStore.dropOld(1);
        assertEquals(List.of(), shown(1, CHAT));
    }
}
