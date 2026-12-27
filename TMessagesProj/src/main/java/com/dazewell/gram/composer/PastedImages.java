package com.dazewell.gram.composer;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.ClipDescription;
import android.content.Context;
import android.graphics.BitmapFactory;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.VideoEditedInfo;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ChatActivityEnterView;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.PhotoViewer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;

import me.vkryl.android.animator.BoolAnimator;

/**
 * The row of pasted images above the message box. They wait there until Send, which sends them as one album
 * with the typed text as its caption.
 *
 * <p>One per open chat, UI thread only. The images live in {@link PastedImagesStore}; the row only shows those of
 * the topic that is open right now, since a chat with topic tabs changes its topic in place.
 */
public final class PastedImages {

    private static final int THUMB = 64;
    private static final int GAP = 4;
    private static final int HEIGHT = THUMB + 2 * GAP;

    public interface Host {
        /** Whether the message box is up, so the row has something to sit on. */
        boolean canShow();
        void onReachChanged();
    }

    private final ChatActivity fragment;
    private final int account;
    private final ViewGroup parent;
    private final View above;
    private final Host host;
    private final Runnable updateRunnable = this::update;
    private final BoolAnimator visibility;

    private HorizontalScrollView row;
    private LinearLayout thumbs;
    private String shown = "";
    private int shownCount;
    private float translationY;
    private int startInset;
    private boolean updatePending;

    /** @param above the sibling the row is drawn under, so the mention list can cover it */
    public PastedImages(ChatActivity fragment, ViewGroup parent, View above, Host host) {
        this.fragment = fragment;
        this.account = fragment.getCurrentAccount();
        this.parent = parent;
        this.above = above;
        this.host = host;
        visibility = new BoolAnimator(0, (id, factor, fraction, callee) -> applyVisibility(factor),
                CubicBezierInterpolator.EASE_OUT_QUINT, 280);
    }

    /** Whether an image of this type waits for Send. A GIF goes out as a file of its own and can't join an album. */
    public static boolean accepts(ChatActivity fragment, String mime) {
        return fragment != null && fragment.pastedImages != null && mime != null
                && mime.startsWith("image/") && !"image/gif".equals(mime);
    }

    /**
     * Whether an image inserted by the keyboard waits too. The app sends anything under 800 pixels at once as a
     * sticker, which a small screenshot from the keyboard's clipboard is not. Keyboard stickers are WebP.
     */
    public static boolean acceptsFromKeyboard(ChatActivity fragment, String mime) {
        return accepts(fragment, mime) && (!mime.startsWith("image/webp") || fragment.pastedImages.count() > 0);
    }

    /** The image type of a clip. An image copied from a web page can list its text type first. */
    public static String imageType(ClipDescription description) {
        final String[] types = description.filterMimeTypes("image/*");
        return types != null && types.length > 0 ? types[0] : description.getMimeType(0);
    }

    private String chat() {
        return PastedImagesStore.chatKey(fragment.getDialogId(), fragment.getThreadId(), fragment.getChatMode());
    }

    private ArrayList<PastedImagesStore.Image> images() {
        return PastedImagesStore.get(account, chat());
    }

    public int count() {
        return images().size();
    }

    /** How far the row reaches above the message box right now. */
    public float getReach() {
        return visibility.getFloatValue() * dp(HEIGHT);
    }

    /** Posted, so a caller in the middle of a change is read once it has settled. */
    public void requestUpdate() {
        if (!updatePending) {
            updatePending = true;
            AndroidUtilities.runOnUIThread(updateRunnable);
        }
    }

    public void resume() {
        PastedImagesStore.dropMissing(account, chat());
        requestUpdate();
    }

    /** Follows the composer's top edge, and stays clear of topic tabs on the left. */
    public void setPosition(float translationY, int startInset) {
        this.translationY = translationY;
        this.startInset = startInset;
        if (row == null) {
            return;
        }
        row.setTranslationY(translationY);
        final ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) row.getLayoutParams();
        if (params != null && params.leftMargin != startInset + dp(8)) {
            params.leftMargin = startInset + dp(8);
            row.requestLayout();
        }
    }

    public void add(Uri uri, String mime) {
        if (uri == null) {
            return;
        }
        if (!fragment.allowSendPhotos()) {
            error(getString(R.string.GlobalAttachPhotoRestricted));
            return;
        }
        if (count() >= PastedImagesStore.LIMIT) {
            error(LocaleController.formatString(R.string.PastedImagesLimit, PastedImagesStore.LIMIT));
            return;
        }
        // the send path picks photo, sticker or file by extension, decoding goes by content
        final File file = AndroidUtilities.generatePicturePath(fragment.isSecretChat(), "image/png".equals(mime) ? "png" : "jpg");
        if (file == null) {
            error(getString(R.string.UnsupportedAttachment));
            return;
        }
        final String chat = chat();
        final PastedImagesStore.Image image = PastedImagesStore.add(account, chat, file.getAbsolutePath());
        requestUpdate();
        Utilities.globalQueue.postRunnable(() -> {
            final boolean copied = copy(uri, file);
            if (copied) {
                image.entry.setOrientation(AndroidUtilities.getImageOrientation(file));
                image.entry.isLivePhoto(); // reads the file once, so a tap on the image doesn't have to
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (copied) {
                    PastedImagesStore.setReady(account, chat, image);
                } else {
                    PastedImagesStore.remove(account, chat, image);
                    file.delete(); // the image may have been removed before the copy began
                    error(getString(R.string.UnsupportedAttachment));
                }
                // the chat may have built its views anew meanwhile, with another row
                (fragment.pastedImages != null ? fragment.pastedImages : this).requestUpdate();
            });
        });
        if (!host.canShow()) { // the full-size editor hides the row
            BulletinFactory.of(fragment).createSimpleBulletin(R.raw.contact_check,
                    LocaleController.formatString(R.string.PastedImagesAdded, count())).show();
        }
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

    /** Whether Send has to wait, telling the user why. */
    public boolean refusesSend(CharSequence caption) {
        if (!fragment.allowSendPhotos()) { // can be taken away while the images wait
            error(getString(R.string.GlobalAttachPhotoRestricted));
            return true;
        }
        for (PastedImagesStore.Image image : images()) {
            if (!image.ready) {
                if (host.canShow()) {
                    AndroidUtilities.shakeViewSpring(row, 4);
                } else {
                    error(getString(R.string.PastedImagesLoading));
                }
                return true;
            }
        }
        final int limit = fragment.getMessagesController().getCaptionMaxLengthLimit();
        if (caption != null && Character.codePointCount(caption, 0, caption.length()) > limit) {
            error(LocaleController.formatString(R.string.PastedImagesCaptionLimit, limit));
            return true;
        }
        return false;
    }

    /** Hands the images over for sending and empties the row. */
    public ArrayList<SendMessagesHelper.SendingMediaInfo> take(CharSequence caption, ArrayList<TLRPC.MessageEntity> entities) {
        final ArrayList<SendMessagesHelper.SendingMediaInfo> media = new ArrayList<>();
        for (PastedImagesStore.Image image : PastedImagesStore.take(account, chat())) {
            final SendMessagesHelper.SendingMediaInfo info = new SendMessagesHelper.SendingMediaInfo();
            info.path = image.shownPath();
            info.thumbPath = image.entry.thumbPath;
            info.masks = image.entry.stickers;
            info.videoEditedInfo = image.entry.editedInfo; // set when an animated sticker or emoji was put on it
            info.hasMediaSpoilers = image.entry.hasSpoiler;
            info.canDeleteAfter = true;
            if (media.isEmpty() && caption != null && caption.length() > 0) {
                info.caption = caption.toString();
                info.entities = entities;
            }
            media.add(info);
            if (image.entry.imagePath != null) {
                new File(image.entry.path).delete(); // only the edited copy goes out
            }
        }
        requestUpdate();
        return media;
    }

    private void error(String text) {
        BulletinFactory.of(fragment).createErrorBulletin(text, fragment.getResourceProvider()).show();
    }

    private void update() {
        updatePending = false;
        final ArrayList<PastedImagesStore.Image> images = images();
        final StringBuilder state = new StringBuilder(chat());
        for (PastedImagesStore.Image image : images) {
            state.append('|').append(image.thumbPath()).append(image.ready).append(image.entry.hasSpoiler);
        }
        final boolean changed = !shown.contentEquals(state);
        if (changed) {
            shown = state.toString();
            // an emptied row keeps its pictures while it fades out
            if (!images.isEmpty()) {
                rebuild(images);
            }
            shownCount = images.size();
        }
        visibility.setValue(!images.isEmpty() && host.canShow(), true);
        if (changed && fragment.getChatActivityEnterView() != null) {
            fragment.getChatActivityEnterView().checkSendButton(true);
        }
    }

    private void applyVisibility(float factor) {
        if (row != null) {
            row.setAlpha(factor);
            row.setVisibility(factor > 0 ? View.VISIBLE : View.GONE);
            if (factor == 0 && shownCount == 0) {
                thumbs.removeAllViews();
            }
        }
        host.onReachChanged();
    }

    private void rebuild(ArrayList<PastedImagesStore.Image> images) {
        final Context context = parent.getContext();
        if (row == null) {
            row = new HorizontalScrollView(context);
            row.setHorizontalScrollBarEnabled(false);
            row.setOverScrollMode(View.OVER_SCROLL_NEVER);
            thumbs = new LinearLayout(context);
            row.addView(thumbs, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
            row.setAlpha(0);
            row.setVisibility(View.GONE);
            parent.addView(row, parent.indexOfChild(above), LayoutHelper.createFrame(
                    LayoutHelper.WRAP_CONTENT, HEIGHT, Gravity.LEFT | Gravity.BOTTOM, 8, 0, 8, 0));
            setPosition(translationY, startInset);
        }
        thumbs.removeAllViews();
        for (PastedImagesStore.Image image : images) {
            thumbs.addView(createThumb(context, image), LayoutHelper.createLinear(THUMB, THUMB, 0, GAP, GAP, GAP));
        }
        if (images.size() > shownCount) {
            row.post(() -> row.fullScroll(View.FOCUS_RIGHT));
        }
    }

    private View createThumb(Context context, PastedImagesStore.Image image) {
        final Theme.ResourcesProvider resourcesProvider = fragment.getResourceProvider();
        final FrameLayout cell = new FrameLayout(context);
        cell.setBackground(Theme.createRoundRectDrawable(dp(14), Theme.getColor(Theme.key_chat_messagePanelBackground, resourcesProvider)));

        final BackupImageView picture = new BackupImageView(context);
        picture.setRoundRadius(dp(12));
        if (image.ready) {
            if (image.entry.imagePath == null) {
                picture.setOrientation(image.entry.orientation, image.entry.invert, true);
            }
            picture.setImage(image.thumbPath(), THUMB + "_" + THUMB, null);
        } else {
            cell.setAlpha(0.6f);
        }
        cell.addView(picture, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.CENTER, 2, 2, 2, 2));

        if (image.entry.hasSpoiler) {
            final ImageView spoiler = new ImageView(context);
            spoiler.setScaleType(ImageView.ScaleType.CENTER);
            spoiler.setImageResource(R.drawable.msg_spoiler);
            spoiler.setColorFilter(new PorterDuffColorFilter(0xffffffff, PorterDuff.Mode.SRC_IN));
            spoiler.setBackground(Theme.createRoundRectDrawable(dp(12), 0x80000000));
            cell.addView(spoiler, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.CENTER, 2, 2, 2, 2));
        }

        // the circle is 20dp, the padding around it only makes it easier to hit
        final ImageView remove = new ImageView(context);
        remove.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        remove.setImageResource(R.drawable.msg_close);
        remove.setColorFilter(new PorterDuffColorFilter(0xffffffff, PorterDuff.Mode.SRC_IN));
        remove.setBackground(new android.graphics.drawable.InsetDrawable(Theme.createCircleDrawable(dp(20), 0x99000000), dp(8), dp(4), dp(4), dp(8)));
        remove.setPadding(dp(12), dp(8), dp(8), dp(12));
        remove.setContentDescription(getString(R.string.PastedImagesRemove));
        remove.setOnClickListener(v -> {
            PastedImagesStore.remove(account, chat(), image);
            requestUpdate();
        });
        cell.addView(remove, LayoutHelper.createFrame(32, 32, Gravity.RIGHT | Gravity.TOP));

        cell.setContentDescription(getString(R.string.AttachPhoto));
        cell.setOnClickListener(v -> openEditor(image));
        return cell;
    }

    private void openEditor(PastedImagesStore.Image image) {
        final ChatActivityEnterView enterView = fragment.getChatActivityEnterView();
        if (!image.ready || enterView == null || fragment.getParentActivity() == null || !images().contains(image)) {
            return;
        }
        if (enterView.isKeyboardVisible()) {
            AndroidUtilities.hideKeyboard(enterView.getEditField());
            AndroidUtilities.runOnUIThread(() -> openEditor(image), 100);
            return;
        }
        if (image.entry.isLivePhoto()) {
            image.entry.isLivePhoto = false; // an album of stills, the clip inside is not sent
            image.entry.isVideo = false;
        }
        final String chat = chat();
        final ArrayList<Object> entries = new ArrayList<>();
        entries.add(image.entry);
        PhotoViewer.getInstance().setParentActivity(fragment, fragment.getResourceProvider());
        // the poll type has a check for its button instead of Send, and nothing here sends
        PhotoViewer.getInstance().openPhotoForSelect(entries, 0, PhotoViewer.SELECT_TYPE_POLL_MEDIA, false, new PhotoViewer.EmptyPhotoViewerProvider() {

            // An animated sticker or emoji exists only in here, not in the edited copy. The viewer forgets one that was
            // read back after a restart and clears it on closing, so it stays until the edited copy is another file.
            private VideoEditedInfo animated = image.entry.editedInfo;

            private void changed() {
                image.entry.editedInfo = belongs(animated) ? animated : null;
                PastedImagesStore.save(account, chat);
                requestUpdate();
            }

            private boolean belongs(VideoEditedInfo info) {
                return info != null && TextUtils.equals(info.originalPath, image.entry.imagePath);
            }

            @Override
            public boolean allowCaption() {
                return false;
            }

            @Override
            public boolean canCaptureMorePhotos() {
                return false;
            }

            @Override
            public boolean isEditingMessage() {
                return true;
            }

            @Override
            public boolean onlyMediaOptionsInSendMenu() {
                return true;
            }

            @Override
            public void spoilerPressed() {
                changed();
            }

            @Override
            public int setPhotoChecked(int index, VideoEditedInfo videoEditedInfo) {
                if (belongs(videoEditedInfo)) { // comes after every applied edit
                    animated = videoEditedInfo;
                }
                changed();
                return -1;
            }

            @Override
            public void updatePhotoAtIndex(int index) {
                changed();
            }

            @Override
            public void sendButtonPressed(int index, VideoEditedInfo videoEditedInfo, boolean notify, int scheduleDate, int scheduleRepeatPeriod, boolean forceDocument) {
                changed();
            }

            @Override
            public void onClose() {
                super.onClose();
                changed();
            }
        }, fragment);
    }
}
