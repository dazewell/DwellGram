package com.dazewell.gram.messageimage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.dazewell.gram.AppTest;

import org.junit.Before;
import org.junit.Test;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Arrays;

/** What a picture shares once photos are unchecked or only part of the text was selected. */
public class MessageImageContentTest extends AppTest {

    private static final long ALBUM = 77;
    private MessageImageOptions options; // reads saved settings, so only once the app is up

    @Before
    public void open() {
        options = new MessageImageOptions();
        signIn(0, 1);
    }

    private static MessageObject photo(int id, String caption) {
        TLRPC.TL_message message = new TLRPC.TL_message();
        message.id = id;
        message.message = caption;
        message.date = 1000;
        message.peer_id = new TLRPC.TL_peerUser();
        message.peer_id.user_id = 5;
        message.from_id = message.peer_id;
        message.grouped_id = ALBUM;
        TLRPC.TL_photo photo = new TLRPC.TL_photo();
        photo.id = id;
        photo.file_reference = new byte[0];
        TLRPC.TL_photoSize size = new TLRPC.TL_photoSize();
        size.type = "x";
        size.w = size.h = 800;
        size.location = new TLRPC.TL_fileLocationToBeDeprecated();
        photo.sizes.add(size);
        message.media = new TLRPC.TL_messageMediaPhoto();
        message.media.photo = photo;
        return new MessageObject(0, message, false, false);
    }

    private MessageImageContent content(MessageObject... selected) {
        return new MessageImageContent(new ArrayList<>(Arrays.asList(selected)), options);
    }

    @Test
    public void anAlbumIsOneGridAmongOtherMessages() {
        MessageObject text = incoming(0, 5, 1, "hi"), a = photo(2, ""), b = photo(3, "two");
        MessageImageContent content = content(text, a, b);
        assertEquals(3, content.messages.size());
        assertNull(content.group(content.messages.get(0)));
        MessageObject.GroupedMessages group = content.group(content.messages.get(1));
        assertSame(group, content.group(content.messages.get(2)));
        assertEquals(2, group.posArray.size());
        assertEquals("two", String.valueOf(group.captionMessage.caption));
    }

    @Test
    public void theCaptionOutlivesItsPhoto() {
        MessageObject a = photo(2, "all of us"), b = photo(3, ""), c = photo(4, "");
        options.unchecked.add(a);
        MessageImageContent content = content(a, b, c);
        assertEquals(2, content.messages.size());
        assertEquals("all of us", content.messages.get(0).messageOwner.message);
        assertNotNull(content.group(content.messages.get(0)).captionMessage);
        assertEquals("the chat's own message is untouched", "", b.messageOwner.message);
    }

    @Test
    public void onePhotoLeftIsNoGrid() {
        MessageObject a = photo(2, ""), b = photo(3, "");
        options.unchecked.add(a);
        MessageImageContent content = content(a, b);
        assertEquals(1, content.messages.size());
        assertNull(content.group(content.messages.get(0)));
    }

    @Test
    public void withoutPhotosTheCaptionIsAText() {
        MessageObject a = photo(2, "all of us"), b = photo(3, "");
        options.unchecked.addAll(Arrays.asList(a, b));
        MessageImageContent content = content(a, b);
        assertEquals(1, content.messages.size());
        assertEquals(MessageObject.TYPE_TEXT, content.messages.get(0).type);
        assertEquals("all of us", String.valueOf(content.messages.get(0).messageText));

        MessageObject c = photo(5, "");
        options.unchecked.add(c);
        assertTrue(content(c).messages.isEmpty());
    }

    @Test
    public void reactionsMoveToTheFirstPhotoLeft() {
        MessageObject a = photo(2, ""), b = photo(3, "");
        a.messageOwner.reactions = new TLRPC.TL_messageReactions();
        options.unchecked.add(a);
        assertSame(a.messageOwner.reactions, content(a, b).messages.get(0).messageOwner.reactions);
        options.reactions = false;
        assertNull(content(a, b).messages.get(0).messageOwner.reactions);
    }

    @Test
    public void aSelectedPartKeepsItsFormatting() {
        MessageObject message = incoming(0, 5, 1, "one two three");
        TLRPC.TL_messageEntityTextUrl link = new TLRPC.TL_messageEntityTextUrl();
        link.offset = 4;
        link.length = 9;
        link.url = "https://example.com";
        message.messageOwner.entities.add(link);
        options.part = new MessageImagePart(message, 4, 7);

        TLRPC.Message bound = content(message).messages.get(0).messageOwner;
        assertEquals("two", bound.message);
        assertEquals(1, bound.entities.size());
        assertEquals(0, bound.entities.get(0).offset);
        assertEquals(3, bound.entities.get(0).length);
        assertEquals(link.url, bound.entities.get(0).url);
        assertEquals("the chat's own message is untouched", 9, link.length);

        options.partOnly = false;
        assertEquals("one two three", content(message).messages.get(0).messageOwner.message);
    }

    /** A message the user translated by hand, shown translated. */
    private static void translate(MessageObject message, String translation) {
        message.messageOwner.translatedText = new TLRPC.TL_textWithEntities();
        message.messageOwner.translatedText.text = translation;
        MessagesController.getInstance(0).getTranslateController().addAsManualTranslate(message);
        message.updateTranslation(true);
    }

    @Test
    public void aSelectedPartIsNotReplacedByTheTranslation() {
        MessageObject message = incoming(0, 5, 21, "one two three");
        translate(message, "uno dos tres");
        assertTrue(String.valueOf(message.messageText).contains("uno dos tres"));
        options.part = new MessageImagePart(message, 4, 7);
        assertEquals("two", String.valueOf(content(message).messages.get(0).messageText));
    }

    @Test
    public void aSelectedPartIsNotReplacedByATranslationFromNews() {
        MessageObject post = incoming(0, 5, 24, "one two three"), message = incoming(0, 5, 24, "one two three");
        String to = MessagesController.getInstance(0).getTranslateController().getDialogTranslateTo(message.getDialogId());
        translate(post, "uno dos tres");
        post.messageOwner.translatedToLanguage = to;
        MessagesController.getInstance(0).getTranslateController().openedNewsTranslation(post, "xx", to);
        options.part = new MessageImagePart(message, 4, 7);
        assertEquals("two", String.valueOf(content(message).messages.get(0).messageText));
    }

    @Test
    public void onlyTheMessagesOwnTextCanBeAPart() {
        MessageObject message = incoming(0, 5, 25, "Alice is here");
        assertTrue(MessageImagePart.showsOwnText(message));
        translate(message, "Alice est ici");
        assertFalse(MessageImagePart.showsOwnText(message));
    }

    @Test
    public void aMovedCaptionStaysTranslated() {
        MessageObject a = photo(22, "all of us"), b = photo(23, "");
        translate(a, "todos");
        options.unchecked.add(a);
        assertEquals(String.valueOf(a.caption), String.valueOf(content(a, b).messages.get(0).caption));
    }

    @Test
    public void aSelectedPartFollowsTheCaptionToAnotherPhoto() {
        MessageObject a = photo(2, "one two three"), b = photo(3, "");
        options.part = new MessageImagePart(a, 4, 7);
        options.unchecked.add(a);
        MessageObject bound = content(a, b).messages.get(0);
        assertEquals("two", bound.messageOwner.message);
        assertEquals("two", String.valueOf(bound.caption));
    }
}
