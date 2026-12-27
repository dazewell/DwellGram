package com.dazewell.gram.composer;

import static org.telegram.messenger.LocaleController.getString;

import android.content.ClipDescription;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.util.Pair;
import android.widget.Toast;

import androidx.core.view.ContentInfoCompat;

import com.dazewell.gram.helpers.AttachCaptionHelper;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.utils.code.highlight.CodeHighlighting;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.VideoEditedInfo;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ChatActivityEnterView;
import org.telegram.ui.Components.QuoteSpan;
import org.telegram.ui.Components.TextStyleSpan;
import org.telegram.ui.PhotoViewer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Pasted images collect on Telegram's photo screen, which sends them as one album. The first paste opens it, a paste
 * into its caption adds the next image.
 *
 * <p>The text in the message box is the caption, and goes out with the images. Changes to it return to the message box
 * when nothing is sent, where the draft keeps them.
 *
 * <p>One screen is open at a time. Going back discards the images; anything else that closes the screen, like the app
 * lock, leaves them in {@link PastedImagesStore}, and the next paste in that chat brings them back. UI thread only.
 */
public final class PastedImages extends PhotoViewer.EmptyPhotoViewerProvider {

    private static PastedImages open;

    private final ChatActivity fragment;
    private final int account;
    private final String chat;
    /** What the screen shows, in its order. */
    private final ArrayList<PastedImagesStore.Image> images = new ArrayList<>();
    // keyed by the entry itself, as the photo screen looks them up by what is in the order list
    private final ArrayList<Object> order = new ArrayList<>();
    private final HashMap<Object, Object> selected = new HashMap<>();
    private CharSequence caption;
    private ArrayList<TLRPC.MessageEntity> entities;
    /** Sent or discarded, so closing the screen has nothing left to do. */
    private boolean done;
    /** Until the opening animation ends the viewer can't switch to another image. */
    private boolean opened;

    private PastedImages(ChatActivity fragment, String chat) {
        this.fragment = fragment;
        this.account = fragment.getCurrentAccount();
        this.chat = chat;
    }

    /** The open screen. It is not told when the activity goes away with it. */
    private static PastedImages current() {
        if (open != null && !(PhotoViewer.hasInstance() && PhotoViewer.getInstance().isVisible())) {
            open = null;
        }
        return open;
    }

    /** The attach sheet sends a single photo in these chats too. */
    private static int limit(ChatActivity fragment) {
        final ChatActivityEnterView enterView = fragment.getChatActivityEnterView();
        final boolean one = fragment.getCurrentChat() != null && fragment.messageSuggestionParams != null
                || enterView != null && enterView.isEphemeralMessageVisible() || fragment.getChatMode() == ChatActivity.MODE_WELCOME_MESSAGES;
        return one ? 1 : PastedImagesStore.LIMIT;
    }

    /** Whether an image of this type can join an album. A GIF goes out as a file of its own. */
    public static boolean accepts(ChatActivity fragment, String mime) {
        return fragment != null && mime != null && mime.startsWith("image/") && !"image/gif".equals(mime);
    }

    /**
     * Whether an image inserted by the keyboard waits too. The app sends anything under 800 pixels at once as a
     * sticker, which a small screenshot from the keyboard's clipboard is not. Keyboard stickers are WebP.
     */
    public static boolean acceptsFromKeyboard(ChatActivity fragment, String mime) {
        return accepts(fragment, mime) && !mime.startsWith("image/webp");
    }

    /** The image type of a clip. An image copied from a web page can list its text type first. */
    public static String imageType(ClipDescription description) {
        final String[] types = description.filterMimeTypes("image/*");
        return types != null && types.length > 0 ? types[0] : description.getMimeType(0);
    }

    public static void paste(ChatActivity fragment, Uri uri, String mime) {
        if (uri != null) {
            paste(fragment, PastedImagesStore.chatKey(fragment.getDialogId(), fragment.getThreadId(), fragment.getChatMode()), uri, mime, null);
        }
    }

    /** @param source held until the copy ends, since the right to read the image ends with it */
    private static void paste(ChatActivity fragment, String chat, Uri uri, String mime, Object source) {
        final int account = fragment.getCurrentAccount();
        if (!fragment.allowSendPhotos()) {
            error(fragment, getString(R.string.GlobalAttachPhotoRestricted));
            return;
        }
        if (current() == null) {
            PastedImagesStore.dropOld(account);
        }
        if (PastedImagesStore.get(account, chat).size() >= limit(fragment)) {
            error(fragment, LocaleController.formatString(R.string.PastedImagesLimit, limit(fragment)));
            if (current() == null) {
                show(fragment, chat);
            }
            return;
        }
        // the send path picks photo, sticker or file by extension, decoding goes by content
        final File file = AndroidUtilities.generatePicturePath(fragment.isSecretChat(), "image/png".equals(mime) ? "png" : "jpg");
        if (file == null) {
            error(fragment, getString(R.string.UnsupportedAttachment));
            return;
        }
        final PastedImagesStore.Image image = PastedImagesStore.add(account, chat, file.getAbsolutePath());
        final Object[] held = {source};
        Utilities.globalQueue.postRunnable(() -> {
            final boolean copied = copy(uri, file);
            held[0] = null;
            final Pair<Integer, Integer> orientation = copied ? AndroidUtilities.getImageOrientation(file) : null;
            if (copied) {
                image.entry.isLivePhoto(); // reads the file once, so showing it doesn't have to
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (!copied) {
                    PastedImagesStore.remove(account, chat, image);
                    file.delete(); // the image may have been removed before the copy began
                    error(fragment, getString(R.string.UnsupportedAttachment));
                } else {
                    image.entry.setOrientation(orientation);
                    if (PastedImagesStore.setReady(account, chat, image)) {
                        show(fragment, chat);
                    }
                }
            });
        });
    }

    private static boolean copy(Uri uri, File file) {
        try (InputStream in = ApplicationLoader.applicationContext.getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(file)) {
            final byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
        } catch (Throwable e) {
            FileLog.e(e);
            return false;
        }
        final BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        return options.outWidth > 0 && options.outHeight > 0;
    }

    /** Opens the photo screen with every image of the chat, or adds the new ones to the open one. */
    private static void show(ChatActivity fragment, String chat) {
        final PastedImages current = current();
        if (current != null) {
            if (current.fragment == fragment && current.chat.equals(chat) && current.opened && !current.done) {
                final List<PastedImagesStore.Image> added = current.join();
                current.shareCaption();
                for (PastedImagesStore.Image image : added) {
                    PhotoViewer.getInstance().addPastedPhoto(image.entry);
                }
            }
            return;
        }
        final ChatActivityEnterView enterView = fragment.getChatActivityEnterView();
        if (enterView == null || enterView.isEditingMessage() || fragment.getParentActivity() == null || SharedConfig.appLocked
                || fragment.getParentLayout() == null || fragment.getParentLayout().getLastFragment() != fragment
                || PhotoViewer.hasInstance() && PhotoViewer.getInstance().isVisible()) {
            return; // the user is elsewhere by now, the next paste shows them
        }
        if (enterView.isKeyboardVisible()) {
            AndroidUtilities.hideKeyboard(enterView.getEditField());
            AndroidUtilities.runOnUIThread(() -> show(fragment, chat), 100);
            return;
        }
        final PastedImages screen = new PastedImages(fragment, chat);
        screen.join();
        if (screen.images.isEmpty()) {
            return;
        }
        final PhotoViewer viewer = PhotoViewer.getInstance();
        viewer.setParentActivity(fragment, fragment.getResourceProvider());
        viewer.setMaxSelectedPhotos(limit(fragment), true);
        if (viewer.openPhotoForSelect(new ArrayList<>(screen.order), screen.order.size() - 1, 0, false, screen, fragment)) {
            open = screen;
            screen.takeText(enterView);
            viewer.setCaption(TextUtils.isEmpty(screen.caption) ? "" : screen.caption); // one for the album, whichever image is shown
            viewer.setPastedPhotoListener((view, payload) -> screen.receive(payload));
        }
    }

    /** The chat is about to save the message box, and the app may be locked or killed after that. */
    public static void onChatPause(ChatActivity fragment) {
        final PastedImages current = current();
        if (current != null && current.fragment == fragment && !current.done) {
            PhotoViewer.getInstance().applyCaptionForRescue(); // typing reaches the entry with a delay
            current.returnText();
        }
    }

    /** Takes in the images that are not on the screen yet and returns them. */
    private List<PastedImagesStore.Image> join() {
        final ArrayList<PastedImagesStore.Image> added = new ArrayList<>();
        for (PastedImagesStore.Image image : PastedImagesStore.get(account, chat)) {
            if (image.ready && !images.contains(image)) {
                final MediaController.PhotoEntry entry = image.entry;
                if (entry.isLivePhoto()) {
                    entry.isLivePhoto = false; // an album of stills, the clip inside is not sent
                    entry.isVideo = false;
                }
                added.add(image);
                images.add(image);
                order.add(entry);
                selected.put(entry, entry);
            }
        }
        return added;
    }

    /** A paste, or an image from the keyboard, in the caption. Text goes on to the caption as usual. */
    private ContentInfoCompat receive(ContentInfoCompat payload) {
        final String mime = imageType(payload.getClip().getDescription());
        if (mime == null || !mime.startsWith("image/")) {
            return payload;
        }
        final Pair<ContentInfoCompat, ContentInfoCompat> split = payload.partition(item -> item.getUri() != null);
        if (split.first != null) {
            final boolean keyboard = payload.getSource() == ContentInfoCompat.SOURCE_INPUT_METHOD;
            if (keyboard ? acceptsFromKeyboard(fragment, mime) : accepts(fragment, mime)) {
                for (int i = 0; i < split.first.getClip().getItemCount(); i++) {
                    paste(fragment, chat, split.first.getClip().getItemAt(i).getUri(), mime, payload);
                }
            } else {
                error(fragment, getString(R.string.UnsupportedAttachment));
            }
        }
        return split.second;
    }

    private void takeText(ChatActivityEnterView enterView) {
        // a rich draft is no plain text and stays where it is, then only a caption typed here before comes back
        final CharSequence text = enterView.isRichDraftActive() ? images.get(0).entry.caption : enterView.getFieldText();
        final CharSequence[] parsed = {TextUtils.isEmpty(text) ? null : new SpannableStringBuilder(text)};
        if (parsed[0] == null) {
            setCaption(null, null, 0);
        } else {
            final ArrayList<TLRPC.MessageEntity> found = MediaDataController.getInstance(account).getEntities(parsed, sendsNewEntities());
            setCaption(parsed[0], found, text.length());
        }
    }

    /** Leaves the message box alone when only its markdown was read. */
    private void returnText() {
        final ChatActivityEnterView enterView = fragment.getChatActivityEnterView();
        if (enterView != null && !enterView.isRichDraftActive()
                && AttachCaptionHelper.hasUnappliedCaption(account, enterView.getFieldText(), sendsNewEntities(), caption, entities)) {
            enterView.setFieldText(caption == null ? "" : caption);
        }
    }

    private boolean sendsNewEntities() {
        final TLRPC.EncryptedChat secret = fragment.getCurrentEncryptedChat();
        return secret == null || AndroidUtilities.getPeerLayerVersion(secret.layer) >= 101;
    }

    private static void error(ChatActivity fragment, String text) {
        if (current() != null) { // the photo screen covers the chat, and its bulletins
            Toast.makeText(ApplicationLoader.applicationContext, text, Toast.LENGTH_SHORT).show();
        } else {
            BulletinFactory.of(fragment).createErrorBulletin(text, fragment.getResourceProvider()).show();
        }
    }

    // ---- what the photo screen asks

    @Override
    public boolean isPhotoChecked(int index) {
        return index >= 0 && index < images.size() && selected.containsKey(images.get(index).entry);
    }

    @Override
    public int setPhotoChecked(int index, VideoEditedInfo videoEditedInfo) {
        if (index < 0 || index >= images.size()) {
            return -1;
        }
        final MediaController.PhotoEntry entry = images.get(index).entry;
        entry.editedInfo = videoEditedInfo;
        if (selected.remove(entry) != null) {
            final int position = order.indexOf(entry);
            order.remove(position);
            return position;
        }
        selected.put(entry, entry);
        order.add(entry);
        return order.size() - 1;
    }

    @Override
    public int setPhotoUnchecked(Object photoEntry) {
        final int position = order.indexOf(photoEntry);
        if (position >= 0) {
            order.remove(position);
            selected.remove(photoEntry);
        }
        return position;
    }

    @Override
    public int getSelectedCount() {
        return order.size();
    }

    @Override
    public ArrayList<Object> getSelectedPhotosOrder() {
        return order;
    }

    @Override
    public HashMap<Object, Object> getSelectedPhotos() {
        return selected;
    }

    @Override
    public int getPhotoIndex(int index) {
        return 0; // keeps the caption shared when it is changed on a later image
    }

    @Override
    public void onApplyCaption(CharSequence text) {
        // the viewer has just put the parsed caption into the entry it shows
        final int index = PhotoViewer.getInstance().getCurrentIndex();
        if (index < 0 || index >= images.size()) {
            return;
        }
        final MediaController.PhotoEntry shown = images.get(index).entry;
        setCaption(shown.caption, shown.entities, text.length());
        PhotoViewer.getInstance().captionForAllMedia = caption;
    }

    private void setCaption(CharSequence parsed, ArrayList<TLRPC.MessageEntity> found, int typedLength) {
        entities = found;
        if (parsed != null && found != null && parsed.length() != typedLength) {
            // the markdown signs are gone and their style is only in the entities, the next image would show plain text
            caption = styled(parsed, found);
        } else {
            caption = parsed == null ? null : new SpannableStringBuilder(parsed); // it can be the live text of the field
        }
        shareCaption();
    }

    /** On every image, or the viewer takes it for not applied there and checks an image that was left out. */
    private void shareCaption() {
        for (PastedImagesStore.Image image : images) {
            image.entry.caption = caption;
            image.entry.entities = entities;
        }
    }

    private static CharSequence styled(CharSequence text, ArrayList<TLRPC.MessageEntity> entities) {
        final SpannableStringBuilder styled = new SpannableStringBuilder(text);
        final ArrayList<TLRPC.MessageEntity> missing = new ArrayList<>();
        for (TLRPC.MessageEntity entity : entities) {
            final int end = entity.offset + entity.length;
            if (entity.length <= 0 || entity.offset < 0 || end > text.length()) {
                continue; // trimming the caption can leave a negative length
            }
            if (entity instanceof TLRPC.TL_messageEntityCode) {
                final TextStyleSpan.TextStyleRun run = new TextStyleSpan.TextStyleRun();
                run.flags = TextStyleSpan.FLAG_STYLE_MONO; // addEntitiesToText() uses a span that is not read back
                styled.setSpan(new TextStyleSpan(run), entity.offset, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (!(entity instanceof TLRPC.TL_messageEntityBlockquote && styled.getSpans(entity.offset, end, QuoteSpan.class).length > 0
                    || entity instanceof TLRPC.TL_messageEntityPre && styled.getSpans(entity.offset, end, CodeHighlighting.Span.class).length > 0)) {
                missing.add(entity);
            }
        }
        MessageObject.addEntitiesToText(styled, missing, false, true, false, false);
        MediaDataController.addAnimatedEmojiSpans(entities, styled, Theme.chat_msgTextPaint.getFontMetricsInt());
        return styled;
    }

    @Override
    public long getDialogId() {
        return fragment.getDialogId();
    }

    @Override
    public boolean canCaptureMorePhotos() {
        return false;
    }

    @Override
    public void onOpen() {
        opened = true;
        show(fragment, chat);
    }

    @Override
    public boolean canScrollAway() {
        return false; // only then the viewer calls cancelButtonPressed()
    }

    @Override
    public void sendButtonPressed(int index, VideoEditedInfo videoEditedInfo, boolean notify, int scheduleDate, int scheduleRepeatPeriod, boolean forceDocument) {
        final ChatActivityEnterView enterView = fragment.getChatActivityEnterView();
        if (enterView == null || done) {
            return;
        }
        final PhotoViewer viewer = PhotoViewer.getInstance();
        final CharSequence slowMode = scheduleDate == 0 && !enterView.isInScheduleMode() ? enterView.getSlowModeTimer() : null;
        viewer.closePhotoAfterSelect = slowMode == null;
        if (slowMode != null) { // the images stay on the screen until it runs out
            viewer.doneButtonPressed = false;
            error(fragment, LocaleController.formatString(R.string.SlowModeHint, slowMode));
            return;
        }
        if (isPhotoChecked(index)) { // applying checks a photo that was left out
            viewer.applyCaptionForRescue();
        }
        returnText(); // for when nothing is sent after all
        done = true;
        final ArrayList<Object> photos = new ArrayList<>(order);
        if (photos.isEmpty() && index >= 0 && index < images.size()) {
            photos.add(images.get(index).entry);
        }
        enterView.sendPastedImages(photos.size(), notify, scheduleDate, scheduleRepeatPeriod, forceDocument, () -> {
            final ArrayList<SendMessagesHelper.SendingMediaInfo> media = new ArrayList<>();
            if (!PastedImagesStore.get(account, chat).contains(images.get(0))) {
                return media; // sent or discarded from a new screen while the paid message prompt was up
            }
            for (Object photo : photos) {
                media.add(toSend((MediaController.PhotoEntry) photo));
            }
            if (!TextUtils.isEmpty(caption)) {
                media.get(0).caption = caption.toString();
                media.get(0).entities = entities;
            }
            final ArrayList<PastedImagesStore.Image> late = new ArrayList<>(); // never seen on the screen
            for (PastedImagesStore.Image image : PastedImagesStore.take(account, chat)) {
                if (!images.contains(image)) {
                    late.add(image);
                } else if (!photos.contains(image.entry)) {
                    PastedImagesStore.delete(image);
                }
            }
            PastedImagesStore.putBack(account, chat, late);
            return media;
        });
    }

    private static SendMessagesHelper.SendingMediaInfo toSend(MediaController.PhotoEntry entry) {
        final SendMessagesHelper.SendingMediaInfo info = new SendMessagesHelper.SendingMediaInfo();
        info.path = entry.imagePath != null ? entry.imagePath : entry.path;
        info.thumbPath = entry.thumbPath;
        info.masks = entry.stickers;
        info.ttl = entry.ttl;
        info.videoEditedInfo = entry.editedInfo; // set when an animated sticker or emoji was put on it
        info.highQuality = entry.editedInfo == null && entry.isHighQuality();
        info.hasMediaSpoilers = entry.hasSpoiler;
        info.canDeleteAfter = true;
        return info;
    }

    /** Comes with every close, but only going back discards. */
    @Override
    public boolean cancelButtonPressed() {
        if (done) {
            return true;
        }
        PhotoViewer.getInstance().applyCaptionForRescue();
        returnText();
        if (!PhotoViewer.getInstance().isClosingAnimated()) {
            return true;
        }
        done = true;
        final ArrayList<PastedImagesStore.Image> dropped = PastedImagesStore.discard(account, chat);
        if (dropped.size() < 2) {
            PastedImagesStore.deleteDiscarded(account, chat, dropped);
            return true;
        }
        BulletinFactory.of(fragment).createUndoBulletin(LocaleController.formatString(R.string.PastedImagesDiscarded, dropped.size()), () -> {
            PastedImagesStore.undoDiscard(account, chat, dropped);
            show(fragment, chat);
        }, () -> PastedImagesStore.deleteDiscarded(account, chat, dropped)).show();
        return true;
    }

    @Override
    public void onClose() {
        super.onClose();
        PhotoViewer.getInstance().setPastedPhotoListener(null);
        PhotoViewer.getInstance().setMaxSelectedPhotos(-1, true);
        if (open == this) {
            open = null;
        }
        if (!done) {
            PastedImagesStore.save(account, chat);
        }
    }
}
