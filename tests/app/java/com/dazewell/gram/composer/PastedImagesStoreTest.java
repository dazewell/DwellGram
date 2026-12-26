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
        for (PastedImagesStore.Image image : PastedImagesStore.get(account, chat)) paths.add(image.shownPath());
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
    public void aLostEditFallsBackToThePastedImage() throws Exception {
        String original = file("1.jpg");
        paste(1, CHAT, original).entry.imagePath = file("edited.jpg");
        PastedImagesStore.save(1, CHAT);
        assertTrue(new File(folder.getRoot(), "edited.jpg").delete());
        killApp();
        assertEquals(List.of(original), shown(1, CHAT));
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
}
