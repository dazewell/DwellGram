package com.dazewell.gram.messageimage;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ScrollView;

import androidx.annotation.NonNull;
import androidx.core.content.FileProvider;

import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.ActionBarMenuSubItem;
import org.telegram.ui.ActionBar.ActionBarPopupWindow;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.ScrimOptions;
import org.telegram.ui.DialogsActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;

import tw.nekomimi.nekogram.helpers.MessageHelper;

/**
 * "Share as image": the selected messages lifted over a blurred chat, with Copy image, Send to… and Share below.
 * #message-image
 */
public class MessageImagePreview extends Dialog {

    private static final int MAX_MESSAGES = 15;
    // A taller card is refused rather than shrunk until it's unreadable; ~20 MB of ARGB at a 1080px-wide card.
    private static final int MAX_HEIGHT = 5000;

    /** A message bound into a picture rather than the chat's own; the private-chat reply count leaves it out. */
    public static boolean isPictureCopy(MessageObject message) {
        return message != null && MessageImageOptions.copies.contains(message);
    }

    /**
     * Entry point from the message long-press menu, which calls it with the menu and its dim still up. The sheet's
     * blur is a screenshot of every window, so it waits for both to go (the dim fades over 320 ms, then frees its
     * bitmap) rather than freezing them into the background. Dropped if the chat stopped being the resumed, front
     * screen meanwhile (app backgrounded, another screen opened): a paused fragment still passes the other checks.
     */
    public static void showAfterMenu(ChatActivity chat, ArrayList<MessageObject> messages) {
        showAfterMenu(chat, messages, null);
    }

    private static void showAfterMenu(ChatActivity chat, ArrayList<MessageObject> messages, MessageImagePart part) {
        AndroidUtilities.runOnUIThread(() -> {
            if (chat.getParentActivity() != null && !chat.isRemovingFromStack() && chat.getFragmentView() != null
                && !chat.isPaused() && chat.isLastFragment()) {
                show(chat, messages, part, null);
            }
        }, 350);
    }

    /** Entry point from the text selection toolbar: the message, or its whole album, with only the selected text. */
    public static void showPart(ChatActivity chat, MessageObject message, int start, CharSequence text) {
        MessageImagePart part = MessageImagePart.of(chat, message, start, text);
        if (part != null) {
            MessageObject.GroupedMessages album = chat.getValidGroupedMessage(message);
            ArrayList<MessageObject> messages = new ArrayList<>();
            if (album != null && !album.isDocuments) {
                messages.addAll(album.messages);
            } else {
                messages.add(part.message);
            }
            showAfterMenu(chat, messages, part);
        }
    }

    /** Whether the text selection toolbar offers {@link #showPart}. */
    public static boolean canShowPart(ChatActivity chat, MessageObject message, int start, CharSequence text) {
        return MessageImagePart.of(chat, message, start, text) != null;
    }

    /** Entry point from the selection menu. Clears the selection only once something was copied, shared or sent. */
    public static void show(ChatActivity chat, ArrayList<MessageObject> selected, Runnable clearSelection) {
        show(chat, selected, null, clearSelection);
    }

    private static void show(ChatActivity chat, ArrayList<MessageObject> selected, MessageImagePart part, Runnable clearSelection) {
        if (chat.getParentActivity() == null || selected.isEmpty()) {
            return;
        }
        // An album reads as one message, so it counts as one.
        HashSet<Long> albums = new HashSet<>();
        int count = 0;
        for (MessageObject m : selected) {
            if (m.getGroupId() == 0 || albums.add(m.getGroupId())) {
                count++;
            }
        }
        if (count > MAX_MESSAGES) {
            BulletinFactory.of(chat).createErrorBulletin(formatString(R.string.ShareAsImageTooMany, MAX_MESSAGES)).show();
            return;
        }
        for (MessageObject m : selected) {
            // An article's layout lives on the shared MessageObject and holds one view at a time: drawing it here
            // would take it from the chat's cell and blank that cell once the preview closes.
            if (m.type == MessageObject.TYPE_ARTICLE) {
                BulletinFactory.of(chat).createErrorBulletin(getString(R.string.ShareAsImageArticle)).show();
                return;
            }
        }
        ArrayList<MessageObject> messages = new ArrayList<>(selected);
        // Selection order is arbitrary and spans the two merged dialogs; the picture reads in chat order.
        Collections.sort(messages, (a, b) -> {
            int byDate = Integer.compare(a.messageOwner.date, b.messageOwner.date);
            return byDate != 0 ? byDate : Integer.compare(a.getId(), b.getId());
        });
        // Snapshot before showing so the blur is of the chat, not of this dialog. Same colour correction as the
        // message long-press scrim; the second (menu) bitmap is not needed here.
        Bitmap[] blur = new Bitmap[1];
        ScrimOptions.makeGlobalBlurBitmaps((background, options) -> {
            blur[0] = background;
            options.recycle();
        });
        chat.showDialog(new MessageImagePreview(chat, messages, part, blur[0], clearSelection));
    }

    private final ChatActivity chat;
    private final ArrayList<MessageObject> messages;
    private final MessageImageOptions options = new MessageImageOptions();
    private final Runnable clearSelection;
    private final FrameLayout windowView;
    private final Column column;
    private final ScaledHost cardHost;
    private MessageImageCard card;
    private final ActionBarPopupWindow.ActionBarPopupWindowLayout menu;
    private final ActionBarMenuSubItem sendItem;
    private ActionBarMenuSubItem backgroundItem;
    private ActionBarMenuSubItem themeItem;
    private MessageImageTheme alternateTheme, defaultTheme; // built on first use, kept for every rebuild
    private final Paint blurPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix blurMatrix = new Matrix();
    private final Bitmap blurBitmap;
    private final int dim;
    private float openProgress;
    private boolean dismissing;
    private boolean busy;

    @SuppressLint("ClickableViewAccessibility")
    private MessageImagePreview(ChatActivity chat, ArrayList<MessageObject> messages, MessageImagePart part, Bitmap blurBitmap, Runnable clearSelection) {
        super(chat.getParentActivity(), R.style.TransparentDialog);
        this.chat = chat;
        this.messages = messages;
        this.clearSelection = clearSelection;
        this.blurBitmap = blurBitmap;
        if (blurBitmap != null) {
            blurPaint.setShader(new BitmapShader(blurBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        }
        // Light enough that the chat still shows through; ItemOptions picks its scrim by the same brightness test.
        boolean light = AndroidUtilities.computePerceivedBrightness(Theme.getColor(Theme.key_windowBackgroundWhite, chat.themeDelegate)) > .705f;
        dim = light ? 0x33000000 : 0x40000000;

        windowView = new FrameLayout(getContext()) {
            @Override
            protected void dispatchDraw(@NonNull Canvas canvas) {
                if (blurBitmap != null) {
                    blurMatrix.reset();
                    float s = (float) getWidth() / blurBitmap.getWidth();
                    blurMatrix.postScale(s, s);
                    blurPaint.getShader().setLocalMatrix(blurMatrix);
                    blurPaint.setAlpha((int) (0xFF * openProgress));
                    canvas.drawRect(0, 0, getWidth(), getHeight(), blurPaint);
                }
                canvas.drawColor(Theme.multAlpha(dim, openProgress));
                super.dispatchDraw(canvas);
            }
        };
        windowView.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(), insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });
        windowView.setOnClickListener(v -> dismiss());

        // In groups, channels, Saved Messages and Replies the chat names other people's bubbles, and yours only when
        // sent as the group (ChatMessageCell.isNeedAuthorName).
        boolean named = false;
        for (MessageObject m : messages) {
            named |= !m.isOutOwner() || m.isSupergroup() && m.isFromGroup();
        }
        options.chatNames = named && MessageImageCard.isChatLike(chat);
        options.names = options.chatNames;
        options.part = part;
        card = new MessageImageCard(getContext(), chat, new MessageImageContent(messages, options), options, theme());
        cardHost = new ScaledHost(card);

        // The message long-press menu, as MessageSendPreview puts under its lifted bubble.
        menu = new ActionBarPopupWindow.ActionBarPopupWindowLayout(getContext(), chat.themeDelegate);
        menu.setClickable(true); // a tap between rows must not fall through and close the preview
        addMenuItem(true, false, R.drawable.msg_copy, getString(R.string.ShareAsImageCopy), this::copy);
        sendItem = addMenuItem(false, false, R.drawable.msg_forward, getString(R.string.ShareAsImageSend), this::sendTo);
        addMenuItem(false, false, R.drawable.msg_shareout, getString(R.string.ShareFile), this::share);
        addOptionRows();

        column = new Column();
        column.setOnClickListener(v -> dismiss());
        column.addView(cardHost);
        column.addView(menu);
        ScrollView scrollView = new ScrollView(getContext()) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                // Explicit rather than fillViewport + gravity, which left the card pinned to the top on a device.
                column.minHeight = MeasureSpec.getSize(heightMeasureSpec);
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }
        };
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scrollView.setClipChildren(false);
        scrollView.addView(column, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        windowView.addView(scrollView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
    }

    private ActionBarMenuSubItem addMenuItem(boolean first, boolean last, int icon, CharSequence text, Runnable action) {
        ActionBarMenuSubItem item = ActionBarMenuItem.addItem(first, last, menu, icon, text, false, chat.themeDelegate);
        item.setMinimumWidth(dp(220));
        item.setOnClickListener(v -> action.run());
        return item;
    }

    // ---- options ----

    /** Below a gap: a check row for each part that is in the picture and can be left out, then the look. */
    private void addOptionRows() {
        ActionBarMenuItem.addColoredGap(menu, chat.themeDelegate);
        ArrayList<MessageObject> photos = new ArrayList<>();
        for (MessageObject m : messages) {
            if (m.type == MessageObject.TYPE_PHOTO || m.type == MessageObject.TYPE_VIDEO || m.type == MessageObject.TYPE_GIF) {
                photos.add(m);
            }
        }
        // Not for a photo that is all there is: nothing would be left without it.
        if (!photos.isEmpty() && (messages.size() > 1 || MessageImageContent.hasText(photos.get(0)))) {
            menu.addView(new MessageImagePhotoRow(getContext(), photos, this::togglePhoto, chat.themeDelegate), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }
        if (options.part != null) {
            addCheckRow(R.drawable.menu_select_quote, getString(R.string.ShareAsImagePartOnly), options.partOnly, () -> options.partOnly = !options.partOnly);
        }
        boolean reactions = false, replies = false;
        for (MessageObject m : messages) {
            TLRPC.TL_messageReactions r = m.messageOwner.reactions;
            reactions |= m.shouldDrawReactions() && r != null && r.results != null && !r.results.isEmpty();
            replies |= MessageImageCard.hasReplyPanel(chat, m);
        }
        // Every bubble can carry a name, so this one is always offered (see MessageImageOptions.chatNames).
        addCheckRow(R.drawable.msg_openprofile, getString(R.string.ShareAsImageSenderName), options.names, () -> options.names = !options.names);
        if (reactions) {
            addCheckRow(R.drawable.msg_reactions2, getString(R.string.Reactions), options.reactions, () -> options.reactions = !options.reactions);
        }
        if (replies) {
            addCheckRow(R.drawable.menu_reply, getString(R.string.Reply), options.reply, () -> options.reply = !options.reply);
        }
        backgroundItem = addMenuItem(false, false, R.drawable.msg_background, getString(R.string.ShareAsImageBackground), () -> {
            if (!busy && !dismissing) {
                options.cycleBackground();
                updateOptionRows();
                rebuildCard();
            }
        });
        themeItem = addMenuItem(false, true, R.drawable.msg_theme, getString(R.string.Theme), () -> {
            if (!busy && !dismissing) {
                options.cycleTheme();
                updateOptionRows();
                rebuildCard();
            }
        });
        updateOptionRows();
    }

    /** Takes a photo out of the picture or puts it back. False when nothing changed: the picture can't be left empty. */
    private boolean togglePhoto(MessageObject photo) {
        if (busy || dismissing) {
            return false;
        }
        if (!options.unchecked.remove(photo)) {
            options.unchecked.add(photo);
            if (new MessageImageContent(messages, options).messages.isEmpty()) {
                options.unchecked.remove(photo);
                return false;
            }
        }
        rebuildCard();
        return true;
    }

    private MessageImageTheme theme() {
        try {
            if (options.theme == MessageImageOptions.THEME_ALTERNATE) {
                return alternateTheme != null ? alternateTheme : (alternateTheme = MessageImageTheme.alternate(chat));
            }
            if (options.theme == MessageImageOptions.THEME_DEFAULT) {
                return defaultTheme != null ? defaultTheme : (defaultTheme = MessageImageTheme.stock(chat));
            }
        } catch (Exception e) {
            FileLog.e(e); // a theme file that won't read: show the chat's own look rather than nothing
        }
        return null;
    }

    /** toggle flips the option and returns its new value; the check follows it. */
    private void addCheckRow(int icon, CharSequence text, boolean checked, Utilities.Callback0Return<Boolean> toggle) {
        ActionBarMenuSubItem item = new ActionBarMenuSubItem(getContext(), 2, false, false, chat.themeDelegate);
        item.setTextAndIcon(text, icon);
        item.setChecked(checked);
        item.setMinimumWidth(dp(220));
        menu.addView(item, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));
        item.setOnClickListener(v -> {
            if (!busy && !dismissing) {
                item.setChecked(toggle.run());
                rebuildCard();
            }
        });
    }

    private void updateOptionRows() {
        int background = options.background == MessageImageOptions.BACKGROUND_ROUNDED ? R.string.ShareAsImageBackgroundRounded
            : options.background == MessageImageOptions.BACKGROUND_TRANSPARENT ? R.string.ShareAsImageBackgroundTransparent
            : R.string.ShareAsImageBackgroundWallpaper;
        backgroundItem.setSubtext(getString(background));
        int theme = options.theme == MessageImageOptions.THEME_ALTERNATE ? R.string.ShareAsImageThemeAlternate
            : options.theme == MessageImageOptions.THEME_DEFAULT ? R.string.ShareAsImageThemeDefault
            : R.string.ShareAsImageThemeCurrent;
        themeItem.setSubtext(getString(theme));
        sendItem.setSubtext(options.hasAlpha() ? getString(R.string.ShareAsImageSendAsFile) : null);
    }

    /** A fresh card for the new options: cells bind their message once, so rebinding in place would leave stale layouts. */
    private void rebuildCard() {
        card = new MessageImageCard(getContext(), chat, new MessageImageContent(messages, options), options, theme());
        cardHost.setCard(card);
    }

    /**
     * The card with the menu 10dp beneath it, centred as one block in the free space (a touch above the middle),
     * or stacked from the top and scrolled when the card is taller than the screen.
     */
    private class Column extends ViewGroup {
        int minHeight;
        private final int side = dp(16), top = dp(16), bottom = dp(24), gap = dp(10);

        /** 10dp to the visible panel: the popup background starts with a transparent shadow inset (getPadding). */
        private int gap() {
            return gap - menu.getPadding().top;
        }

        Column() {
            super(MessageImagePreview.this.getContext());
            setClipChildren(false);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getSize(widthMeasureSpec);
            int available = MeasureSpec.makeMeasureSpec(Math.max(0, width - side * 2), MeasureSpec.AT_MOST);
            int unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            cardHost.measure(available, unspecified);
            menu.measure(available, unspecified);
            int content = cardHost.getMeasuredHeight() + gap() + menu.getMeasuredHeight();
            setMeasuredDimension(width, Math.max(minHeight, top + content + bottom));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int width = r - l, height = b - t;
            int content = cardHost.getMeasuredHeight() + gap() + menu.getMeasuredHeight();
            int y = top + content + bottom <= height ? Math.max(top, (height - content) / 2 - (int) (height * 0.02f)) : top;
            int cardX = (width - cardHost.getMeasuredWidth()) / 2;
            cardHost.layout(cardX, y, cardX + cardHost.getMeasuredWidth(), y + cardHost.getMeasuredHeight());
            y += cardHost.getMeasuredHeight() + gap();
            int menuX = (width - menu.getMeasuredWidth()) / 2;
            menu.layout(menuX, y, menuX + menu.getMeasuredWidth(), y + menu.getMeasuredHeight());
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        AndroidUtilities.enableEdgeToEdge(window);
        window.setWindowAnimations(R.style.DialogNoAnimation);
        setContentView(windowView, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        WindowManager.LayoutParams params = window.getAttributes();
        params.width = ViewGroup.LayoutParams.MATCH_PARENT;
        params.height = ViewGroup.LayoutParams.MATCH_PARENT;
        params.gravity = Gravity.FILL;
        params.dimAmount = 0;
        params.flags &= ~WindowManager.LayoutParams.FLAG_DIM_BEHIND;
        params.flags |= WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR | WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS;
        window.setAttributes(params);
        AndroidUtilities.setLightNavigationBar(windowView, !Theme.isCurrentThemeDark());
    }

    @Override
    public void show() {
        super.show();
        menu.setVisibility(View.INVISIBLE); // not just transparent: an unseen row must not take a tap
        animate(true, null);
        // The menu follows the card by a beat, with the same entry as the message long-press menu.
        AndroidUtilities.runOnUIThread(() -> {
            if (!dismissing) {
                menu.setVisibility(View.VISIBLE);
                ActionBarPopupWindow.startAnimation(menu);
            }
        }, 60);
    }

    @Override
    public void dismiss() {
        if (dismissing) {
            return;
        }
        dismissing = true;
        animate(false, () -> {
            try {
                super.dismiss();
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    /** iOS-style lift: the card settles from slightly smaller about its own centre, no overshoot, as the chat blurs. */
    private void animate(boolean open, Runnable end) {
        float menuFrom = menu.getAlpha();
        ValueAnimator animator = ValueAnimator.ofFloat(openProgress, open ? 1f : 0f);
        animator.addUpdateListener(a -> {
            openProgress = (float) a.getAnimatedValue();
            windowView.invalidate();
            float scale = open ? 0.92f + 0.08f * openProgress : 0.96f + 0.04f * openProgress;
            cardHost.setScaleX(scale);
            cardHost.setScaleY(scale);
            cardHost.setAlpha(open ? Math.min(1f, openProgress * 2f) : openProgress);
            if (!open) {
                menu.setAlpha(menuFrom * openProgress);
            }
        });
        if (end != null) {
            animator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    end.run();
                }
            });
        }
        animator.setDuration(open ? 280 : 180);
        animator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        animator.start();
    }

    // ---- actions ----

    /** Renders the card and writes it as a PNG off the main thread, then hands the file to onFile on the main thread. */
    private void export(String name, Utilities.Callback<File> onFile) {
        if (busy || dismissing || !card.isLaidOut()) {
            return; // not laid out: an option was changed a frame ago
        }
        Bitmap bitmap;
        try {
            bitmap = card.render(MAX_HEIGHT);
        } catch (Throwable e) {
            FileLog.e(e);
            bitmap = null;
        }
        if (bitmap == null) {
            if (card.getHeight() > MAX_HEIGHT) {
                // Names and replies make the card taller, so leave the sheet up to turn one off.
                BulletinFactory.of(chat).createErrorBulletin(getString(R.string.ShareAsImageTooLong)).show();
            } else {
                fail(R.string.ShareAsImageFailed);
            }
            return;
        }
        busy = true;
        menu.setAlpha(0.5f); // the PNG encode can take a second on a tall card
        Bitmap finalBitmap = bitmap;
        Utilities.globalQueue.postRunnable(() -> {
            File file = new File(FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE), name);
            boolean saved = false;
            try (FileOutputStream out = new FileOutputStream(file)) {
                saved = finalBitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
            } catch (Exception e) {
                FileLog.e(e);
            } finally {
                finalBitmap.recycle();
            }
            boolean ok = saved;
            AndroidUtilities.runOnUIThread(() -> {
                busy = false;
                menu.setAlpha(1f);
                if (dismissing) {
                    return; // closed while writing: do nothing the user didn't wait for
                }
                if (ok) {
                    onFile.run(file);
                } else {
                    fail(R.string.ShareAsImageFailed);
                }
            });
        });
    }

    private void fail(int text) {
        BulletinFactory.of(chat).createErrorBulletin(getString(text)).show();
        dismiss();
    }

    private void done() {
        if (clearSelection != null) {
            clearSelection.run();
        }
        dismiss();
    }

    // Every export gets its own file: the clipboard, a share target and an upload all hold a URI or path and read it
    // later, so reusing a name would change a picture already handed out. Telegram's cache cleanup reclaims them.
    private static String exportName() {
        return "message_image_" + System.currentTimeMillis() + ".png";
    }

    private void copy() {
        export(exportName(), file -> {
            boolean[] copied = new boolean[1];
            MessageHelper.addFileToClipboard(file, () -> copied[0] = true);
            if (!copied[0]) {
                fail(R.string.ShareAsImageFailed);
                return;
            }
            done();
            BulletinFactory.of(chat).createCopyBulletin(getString(R.string.PhotoCopied)).show();
        });
    }

    private void share() {
        export(exportName(), file -> {
            Activity activity = chat.getParentActivity();
            if (activity == null) {
                return;
            }
            try {
                Uri uri = FileProvider.getUriForFile(activity, ApplicationLoader.getApplicationId() + ".provider", file);
                Intent intent = new Intent(Intent.ACTION_SEND);
                intent.setType("image/png");
                intent.putExtra(Intent.EXTRA_STREAM, uri);
                intent.setClipData(ClipData.newRawUri(null, uri));
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                activity.startActivity(Intent.createChooser(intent, getString(R.string.ShareFile)));
                done();
            } catch (Exception e) {
                FileLog.e(e);
                fail(R.string.ShareAsImageFailed);
            }
        });
    }

    private void sendTo() {
        export(exportName(), file -> {
            int width = card.getWidth(), height = card.getHeight();
            boolean asFile = options.hasAlpha();
            // Written before the picker opens: pushing the picker pauses the chat, which dismisses this dialog.
            Bundle args = new Bundle();
            args.putBoolean("onlySelect", true);
            args.putBoolean("canSelectTopics", true);
            args.putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_FORWARD);
            DialogsActivity picker = new DialogsActivity(args);
            ChatActivity chat = this.chat;
            Runnable clearSelection = this.clearSelection;
            picker.setDelegate((fragment, dids, message, param, notify, scheduleDate, scheduleRepeatPeriod, topicsFragment) -> {
                send(AccountInstance.getInstance(fragment.getCurrentAccount()), file.getAbsolutePath(), width, height, asFile, dids, message, notify, scheduleDate, scheduleRepeatPeriod);
                if (topicsFragment != null) {
                    topicsFragment.removeSelfFromStack(); // otherwise finishFragment closes the topics list, not the picker
                }
                fragment.finishFragment();
                if (clearSelection != null) {
                    clearSelection.run();
                }
                showSent(chat, fragment.getCurrentAccount(), dids);
                return true;
            });
            chat.presentFragment(picker);
        });
    }

    private static void send(AccountInstance account, String path, int width, int height, boolean transparent, ArrayList<MessagesStorage.TopicKey> dids, CharSequence comment, boolean notify, int scheduleDate, int scheduleRepeatPeriod) {
        // A photo send is recompressed to getPhotoSize() on its long side; past about 1.5x that the text goes soft,
        // so a tall card goes as a file and keeps every pixel. A photo is also a JPEG, which turns transparency black.
        boolean asFile = transparent || Math.max(width, height) > AndroidUtilities.getPhotoSize() * 3 / 2;
        for (MessagesStorage.TopicKey key : dids) {
            MessageObject replyTo = null;
            // In a monoforum the picker's topicId is the chosen conversation's peer, not a topic (TopicsFragment).
            boolean mono = account.getMessagesController().isMonoForum(key.dialogId);
            long monoForumPeerId = mono ? key.topicId : 0;
            if (key.topicId != 0 && !mono) {
                // Without the topic's start message the picture would land in General (as LaunchActivity does it).
                TLRPC.TL_forumTopic topic = account.getMessagesController().getTopicsController().findTopic(-key.dialogId, key.topicId);
                if (topic != null && topic.topicStartMessage != null) {
                    replyTo = new MessageObject(account.getCurrentAccount(), topic.topicStartMessage, false, false);
                    replyTo.isTopicMainMessage = true;
                }
            }
            SendMessagesHelper.SendingMediaInfo info = new SendMessagesHelper.SendingMediaInfo();
            info.path = path;
            boolean commentAsCaption = !TextUtils.isEmpty(comment) && comment.length() <= account.getMessagesController().getCaptionMaxLengthLimit();
            if (commentAsCaption) {
                // The picker's comment field rides along as the caption, as LaunchActivity does for shared photos.
                CharSequence[] text = new CharSequence[]{comment};
                info.entities = MediaDataController.getInstance(account.getCurrentAccount()).getEntities(text, false);
                info.caption = text[0].toString();
            }
            ArrayList<SendMessagesHelper.SendingMediaInfo> infos = new ArrayList<>();
            infos.add(info);
            if (!TextUtils.isEmpty(comment) && !commentAsCaption) {
                // Too long for a caption: it goes as its own text, split as needed, the way LaunchActivity handles it.
                if (mono) {
                    // prepareSendingText has no monoforum peer, so this one goes direct, as ShareAlert sends a comment.
                    CharSequence[] text = new CharSequence[]{comment};
                    ArrayList<TLRPC.MessageEntity> entities = MediaDataController.getInstance(account.getCurrentAccount()).getEntities(text, true);
                    SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(text[0].toString(), key.dialogId, null, null, null, true, entities, null, null, notify, scheduleDate, scheduleRepeatPeriod, null, false);
                    params.monoForumPeer = monoForumPeerId;
                    account.getSendMessagesHelper().sendMessage(params);
                } else {
                    SendMessagesHelper.prepareSendingText(account, comment, key.dialogId, key.topicId, notify, scheduleDate, scheduleRepeatPeriod, 0);
                }
            }
            SendMessagesHelper.prepareSendingMedia(account, infos, key.dialogId, replyTo, replyTo, null, null, asFile, false, null, notify, scheduleDate, scheduleRepeatPeriod, 0, false, null, null, 0, false, 0, monoForumPeerId, null);
        }
    }

    private static void showSent(ChatActivity chat, int account, ArrayList<MessagesStorage.TopicKey> dids) {
        String text;
        if (dids.size() == 1) {
            long did = dids.get(0).dialogId;
            String name = did == UserConfig.getInstance(account).getClientUserId() ? getString(R.string.SavedMessages) : DialogObject.getName(account, did);
            text = formatString(R.string.ShareAsImageSent, name);
        } else {
            text = formatString(R.string.ShareAsImageSentMany, dids.size());
        }
        BulletinFactory.of(chat).createSimpleBulletin(R.raw.forward, text).show();
    }

    /**
     * Holds the card at its natural size and shrinks it to the available width when it is wider, reporting the
     * shrunk size so the scroll view scrolls the right distance. Swallows touches so the bubbles stay inert.
     * It doesn't clip: the card draws its own corners, so the preview and the PNG are the same picture.
     * A new card cross-fades in over the old one while the host eases between their sizes, so the menu below and
     * the centred block follow smoothly rather than jumping when an option adds or drops a name, reply or reaction.
     */
    private static class ScaledHost extends FrameLayout {
        private MessageImageCard child;
        private MessageImageCard outgoing; // the previous card, fading out; dropped when the change settles
        private float scale = 1f, outgoingScale = 1f;
        private float progress = 1f; // of the current change
        private int fromWidth, fromHeight; // the size shown when the change started
        private int shownWidth, shownHeight;
        private ValueAnimator animator;

        ScaledHost(MessageImageCard child) {
            super(child.getContext());
            this.child = child;
            addView(child);
        }

        void setCard(MessageImageCard card) {
            if (animator != null) {
                // A quick second tap: start from wherever the first change had got to. Cleared first so the
                // cancelled run's end handler leaves the cards alone.
                ValueAnimator running = animator;
                animator = null;
                running.cancel();
            }
            if (outgoing != null) {
                removeView(outgoing);
            }
            outgoing = child;
            outgoingScale = scale;
            float outgoingAlpha = child.getAlpha();
            fromWidth = shownWidth;
            fromHeight = shownHeight;
            child = card;
            card.setAlpha(0f);
            addView(card);
            progress = 0f;
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                child.setAlpha(progress);
                if (outgoing != null) {
                    outgoing.setAlpha(outgoingAlpha * (1f - progress));
                }
                requestLayout();
            });
            animator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (animator != animation) {
                        return; // superseded by a later change, which already took the outgoing card
                    }
                    animator = null;
                    progress = 1f;
                    child.setAlpha(1f);
                    if (outgoing != null) {
                        removeView(outgoing);
                        outgoing = null;
                    }
                    requestLayout();
                }
            });
            animator.setDuration(250);
            animator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            animator.start();
        }

        private static float fit(MessageImageCard card, int available) {
            card.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            float scale = available > 0 && card.getMeasuredWidth() > available ? (float) available / card.getMeasuredWidth() : 1f;
            card.setCornerRadius(dp(20) / scale); // 20dp on screen, whatever the shrink
            return scale;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int available = MeasureSpec.getSize(widthMeasureSpec);
            scale = fit(child, available);
            if (outgoing != null) {
                outgoingScale = fit(outgoing, available);
            }
            int width = (int) (child.getMeasuredWidth() * scale), height = (int) (child.getMeasuredHeight() * scale);
            if (progress < 1f && fromWidth > 0 && fromHeight > 0) {
                width = AndroidUtilities.lerp(fromWidth, width, progress);
                height = AndroidUtilities.lerp(fromHeight, height, progress);
            }
            shownWidth = width;
            shownHeight = height;
            setMeasuredDimension(width, height);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            place(child, scale, r - l, b - t);
            if (outgoing != null) {
                place(outgoing, outgoingScale, r - l, b - t);
            }
        }

        /** Centred in the host while it eases between sizes; at rest the card fills it exactly. */
        private static void place(MessageImageCard card, float scale, int width, int height) {
            card.layout(0, 0, card.getMeasuredWidth(), card.getMeasuredHeight());
            card.setPivotX(0);
            card.setPivotY(0);
            card.setScaleX(scale);
            card.setScaleY(scale);
            card.setTranslationX((width - card.getMeasuredWidth() * scale) / 2f);
            card.setTranslationY((height - card.getMeasuredHeight() * scale) / 2f);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            return true;
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            return true;
        }
    }
}
