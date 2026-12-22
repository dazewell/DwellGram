package com.dazewell.gram.videonote;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.media.MediaExtractor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.TextureView;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.Player;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.R;
import org.telegram.messenger.VideoEditedInfo;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.ChatActivityEnterView;
import org.telegram.ui.Components.Crop.CropAreaView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Stories.recorder.PlayPauseButton;
import org.telegram.ui.Stories.recorder.CaptionContainerView;
import org.telegram.ui.Components.ChatAttachAlert;
import org.telegram.ui.Components.VideoPlayer;
import org.telegram.ui.Components.VideoTimelinePlayView;

import java.io.File;

import xyz.nextalone.nagram.NaConfig;

public final class GalleryRoundEditor extends Dialog implements VideoPlayer.VideoPlayerDelegate,
        VideoTimelinePlayView.VideoTimelineViewDelegate {
    private static final int SIDE = 480;
    private final ChatAttachAlert sheet;
    private final ChatActivity chat;
    private final String path;
    private final MediaController.PhotoEntry viewerEntry;
    private final VideoPlayer player = new VideoPlayer();
    private final RoundTimeline timeline;
    private final TextureView preview;
    private final ActionBar bar;
    private final TextView time;
    private final ChatActivityEnterView.SendButton send;
    private final PlayPauseButton play;
    private int shownSecond = -1;
    private final Runnable tick = this::updateProgress;
    private RoundFrame frame;
    private long duration;
    private float lastX, lastY;
    private float downX, downY;
    private boolean tap, once;
    private boolean closed, dragging, resume, ready;

    private static MediaController.PhotoEntry selection(ChatAttachAlert sheet, MediaController.PhotoEntry current) {
        if (sheet.getPhotoLayout() == null || sheet.isPhotoPicker || sheet.isStickerMode || sheet.storyMediaPicker || sheet.isPollAttach
                || sheet.getEditingMessageObject() != null || !(sheet.getBaseFragment() instanceof ChatActivity chat)
                || chat.isInScheduleMode() || chat.getChatActivityEnterView() == null
                || chat.getChatActivityEnterView().isEditingMessage()
                || chat.getCurrentChat() != null && !ChatObject.canSendRoundVideo(chat.getCurrentChat())
                || chat.getCurrentUserInfo() != null && chat.getCurrentUserInfo().voice_messages_forbidden) {
            return null;
        }
        var selected = sheet.getPhotoLayout().getSelectedPhotos();
        // A full-screen video need not be checked. Never substitute another checked item.
        MediaController.PhotoEntry entry = current;
        if (!selected.isEmpty()) {
            if (selected.size() != 1 || !(selected.values().iterator().next() instanceof MediaController.PhotoEntry checked)
                    || current != null && !TextUtils.equals(checked.path, current.path)) return null;
            entry = checked;
        }
        if (entry == null || !entry.isVideo || TextUtils.isEmpty(entry.path) || entry.ttl != 0 || entry.starsAmount > 0
                || entry.hasSpoiler || entry.hasVideoEditsLostAsDocument() || !TextUtils.isEmpty(entry.caption)
                || sheet.getCommentView() != null && !TextUtils.isEmpty(sheet.getCommentView().getText())) {
            return null;
        }
        return entry;
    }

    public static boolean available(ChatAttachAlert sheet) {
        return selection(sheet, null) != null;
    }

    public static boolean available(ChatAttachAlert sheet, MediaController.PhotoEntry current) {
        return selection(sheet, current) != null;
    }

    public static GalleryRoundEditor open(ChatAttachAlert sheet, MediaController.PhotoEntry current) {
        if (!sheet.isShowing() || sheet.isDismissed()) return null;
        MediaController.PhotoEntry entry = selection(sheet, current);
        if (entry == null) {
            Toast.makeText(sheet.getContext(), getString(R.string.GalleryRoundUnavailable), Toast.LENGTH_SHORT).show();
            return null;
        }
        GalleryRoundEditor editor = new GalleryRoundEditor(sheet, entry.path, current);
        editor.show();
        editor.prepare();
        return editor;
    }

    private GalleryRoundEditor(ChatAttachAlert sheet, String path, MediaController.PhotoEntry current) {
        super(sheet.getContext(), android.R.style.Theme_Material_NoActionBar);
        this.sheet = sheet;
        this.path = path;
        viewerEntry = current;
        chat = (ChatActivity) sheet.getBaseFragment();
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        LinearLayout root = new LinearLayout(getContext());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        bar = new ActionBar(getContext(), chat.getResourceProvider());
        bar.setOccupyStatusBar(false);
        bar.setBackgroundColor(Theme.ACTION_BAR_PHOTO_VIEWER_COLOR);
        bar.setTitleColor(Color.WHITE);
        bar.setSubtitleColor(0xffcccccc);
        bar.setItemsColor(Color.WHITE, false);
        bar.setItemsBackgroundColor(Theme.ACTION_BAR_WHITE_SELECTOR_COLOR, false);
        bar.setBackButtonImage(R.drawable.ic_ab_back);
        bar.setTitle(getString(R.string.GalleryRoundSend));
        bar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) {
                if (id == -1) dismiss();
            }
        });
        root.addView(bar, -1, -2);

        FrameLayout stage = new FrameLayout(getContext());
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
        preview = new TextureView(getContext());
        preview.setContentDescription(getString(R.string.GalleryRoundHint));
        stage.addView(preview, new FrameLayout.LayoutParams(1, 1, Gravity.CENTER));
        // Use the avatar editor's circle and its own inset calculation for the preview.
        CropAreaView mask = new CropAreaView(getContext());
        mask.setFreeform(false);
        mask.setIsVideo(true);
        mask.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        stage.addView(mask, -1, -1);
        mask.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            RectF bounds = mask.getTargetRectToFill(1);
            int size = Math.max(1, (int) bounds.width());
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.LEFT);
            params.leftMargin = (int) bounds.left;
            params.topMargin = (int) bounds.top;
            preview.setLayoutParams(params);
        });
        preview.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> transform());
        ScaleGestureDetector pinch = new ScaleGestureDetector(getContext(), new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                frame.move(0, 0, detector.getScaleFactor());
                transform();
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
        int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        preview.setOnClickListener(v -> togglePlayback());
        preview.setOnTouchListener((v, event) -> {
            if (frame == null) return false;
            pinch.onTouchEvent(event);
            int index = event.getActionMasked() == MotionEvent.ACTION_POINTER_UP && event.getActionIndex() == 0 ? 1 : 0;
            float x = event.getX(index), y = event.getY(index);
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                tap = true;
                downX = x;
                downY = y;
            } else if (event.getPointerCount() > 1 || action == MotionEvent.ACTION_CANCEL
                    || Math.hypot(x - downX, y - downY) > slop) {
                tap = false;
            }
            if (action == MotionEvent.ACTION_UP && tap && event.getEventTime() - event.getDownTime() < ViewConfiguration.getLongPressTimeout()) {
                v.performClick();
            } else if (!tap && action == MotionEvent.ACTION_MOVE && event.getPointerCount() == 1) {
                frame.move((x - lastX) / v.getWidth(), (y - lastY) / v.getHeight(), 1);
                transform();
            }
            lastX = x;
            lastY = y;
            return true;
        });

        timeline = new RoundTimeline(getContext(), this);
        LinearLayout.LayoutParams strip = new LinearLayout.LayoutParams(-1, dp(58));
        strip.setMargins(dp(12), 0, dp(12), 0);
        root.addView(timeline, strip);
        FrameLayout controls = new FrameLayout(getContext());
        root.addView(controls, -1, dp(64));
        play = new PlayPauseButton(getContext());
        play.setBackground(Theme.createSelectorDrawable(0x20ffffff));
        play.setContentDescription(getString(R.string.AccActionPlay));
        play.setOnClickListener(v -> togglePlayback());
        controls.addView(play, LayoutHelper.createFrame(56, 56, Gravity.LEFT | Gravity.CENTER_VERTICAL, 4, 0, 0, 0));
        time = new TextView(getContext());
        time.setTextColor(Color.WHITE);
        time.setTextSize(14);
        time.setGravity(Gravity.CENTER);
        controls.addView(time, LayoutHelper.createFrame(-2, -2, Gravity.CENTER));
        if (chat.getChatActivityEnterView().canToggleVideoOnce()) {
            addPlayOnce(controls);
        }

        send = new ChatActivityEnterView.SendButton(getContext(), R.drawable.send_plane_24, chat.getResourceProvider()) {
            @Override public boolean isOpen() { return true; }
            @Override public boolean shouldDrawBackground() { return true; }
            @Override public int getFillColor() {
                return Theme.getColor(Theme.key_chat_editMediaButton, chat.getResourceProvider());
            }
        };
        send.setCircleSize(dp(52), dp(38));
        send.newCounterPos = true;
        send.setContentDescription(getString(R.string.Send));
        send.setOnClickListener(v -> sendClip());
        controls.addView(send, LayoutHelper.createFrame(60, 46, Gravity.RIGHT | Gravity.CENTER_VERTICAL, 0, 0, 12, 0));
        send.setEnabled(false);
        send.setAlpha(.4f);
        play.setEnabled(false);
        setContentView(root);
    }

    private void togglePlayback() {
        if (!ready || closed || dragging) return;
        if (player.isPlaying()) player.pause();
        else player.play();
    }

    private void addPlayOnce(FrameLayout controls) {
        ImageView button = new ImageView(getContext());
        CaptionContainerView.PeriodDrawable icon = new CaptionContainerView.PeriodDrawable();
        icon.onceMorph = true;
        icon.setValue(1, false, false);
        com.dazewell.gram.helpers.PeriodGlyphCentering.centerInk(icon, "1");
        button.setImageDrawable(icon);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setBackground(Theme.createSelectorDrawable(0x20ffffff));
        button.setContentDescription(getString(R.string.AccActionOnceActivate));
        button.setOnClickListener(v -> {
            once = !once;
            button.setSelected(once);
            icon.setValue(1, once, true);
            button.setContentDescription(getString(once ? R.string.AccActionOnceDeactivate : R.string.AccActionOnceActivate));
            if (once) Toast.makeText(getContext(), getString(R.string.VideoSetOnceHintEnabled), Toast.LENGTH_SHORT).show();
        });
        controls.addView(button, LayoutHelper.createFrame(48, 48, Gravity.RIGHT | Gravity.CENTER_VERTICAL, 0, 0, 72, 0));
    }

    private void prepare() {
        timeline.setEnabled(false);
        org.telegram.messenger.Utilities.globalQueue.postRunnable(() -> {
            MediaMetadataRetriever reader = new MediaMetadataRetriever();
            try {
                reader.setDataSource(path);
                long length = Long.parseLong(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                int w = Integer.parseInt(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
                int h = Integer.parseInt(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
                String value = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
                int rotation = value == null ? 0 : Integer.parseInt(value);
                AndroidUtilities.runOnUIThread(() -> {
                    if (closed) {
                        release(reader);
                        return;
                    }
                    timeline.setClip(reader, length, w, h, rotation);
                    timeline.setEnabled(true);
                    startPreview();
                });
            } catch (Exception ignored) {
                release(reader);
                AndroidUtilities.runOnUIThread(this::fail);
            }
        });
    }

    private static void release(MediaMetadataRetriever reader) {
        try {
            reader.release();
        } catch (Exception ignored) {}
    }

    private void startPreview() {
        duration = timeline.getLength();
        int width = timeline.getDisplayWidth(), height = timeline.getDisplayHeight();
        if (duration <= 0 || width <= 0 || height <= 0) {
            fail();
            return;
        }
        frame = new RoundFrame(width, height);
        transform();
        updateRange();
        player.setDelegate(this);
        player.setTextureView(preview);
        player.preparePlayer(Uri.fromFile(new File(path)), "other");
        player.play();
        preview.post(tick);
    }

    private void transform() {
        if (frame == null) return;
        float size = preview.getWidth();
        Matrix matrix = new Matrix();
        matrix.setScale(frame.width * frame.zoom, frame.height * frame.zoom, size / 2, size / 2);
        matrix.postTranslate(frame.x * size, frame.y * size);
        preview.setTransform(matrix);
    }

    private long start() {
        return RoundFrame.position(duration, timeline.getLeftProgress());
    }

    private long end() {
        return RoundFrame.end(duration, start(), timeline.getRightProgress());
    }

    private void updateRange() {
        int first = (int) (start() / 1000);
        bar.setSubtitle(AndroidUtilities.formatShortDuration(first) + " – "
                + AndroidUtilities.formatShortDuration(first + clipSeconds()));
        shownSecond = -1;
        updateTime(start());
    }

    private int clipSeconds() {
        return (int) ((end() - start() + 999) / 1000);
    }

    private void updateTime(long position) {
        int seconds = (int) (Math.max(0, Math.min(end(), position) - start()) / 1000);
        if (seconds == shownSecond) return;
        shownSecond = seconds;
        time.setText(AndroidUtilities.formatShortDuration(seconds) + " / "
                + AndroidUtilities.formatShortDuration(clipSeconds()));
    }

    private void updateProgress() {
        if (closed) return;
        if (ready && !dragging && player.isPlaying()) {
            long position = player.getCurrentPosition();
            if (position >= end() || position < start()) {
                position = start();
                player.seekTo(position);
            }
            timeline.setProgress(position / (float) duration);
            updateTime(position);
        }
        preview.postDelayed(tick, 40);
    }

    @Override public void didStartDragging(int type) {
        dragging = true;
        resume = player.isPlaying();
        player.pause();
    }

    @Override public void onLeftProgressChanged(float progress) {
        updateRange();
        player.seekTo(start());
    }

    @Override public void onRightProgressChanged(float progress) {
        updateRange();
        player.seekTo(Math.max(start(), end() - 50));
    }

    @Override public void onPlayProgressChanged(float progress) {
        long position = RoundFrame.position(duration, progress);
        player.seekTo(position);
        updateTime(position);
    }

    @Override public void didStopDragging(int type) {
        dragging = false;
        if (type != VideoTimelinePlayView.TYPE_PROGRESS) {
            player.seekTo(start());
            timeline.setProgress(timeline.getLeftProgress());
        }
        if (resume) player.play();
    }

    @Override public void onStateChanged(boolean playing, int state) {
        if (closed) return;
        play.drawable.setPause(playing, ready);
        play.setContentDescription(getString(playing ? R.string.AccActionPause : R.string.AccActionPlay));
        if (state == Player.STATE_ENDED && !dragging && playing) player.seekTo(start());
    }

    @Override public void onVideoSizeChanged(int w, int h, int rotation, float ratio) {}

    @Override public void onRenderedFirstFrame() {
        if (closed) return;
        ready = true;
        send.setEnabled(true);
        send.setAlpha(1);
        play.setEnabled(true);
    }

    @Override public void onError(VideoPlayer player, Exception error) {
        if (!closed) preview.post(this::fail);
    }

    private void fail() {
        if (closed) return;
        Toast.makeText(getContext(), getString(R.string.GalleryRoundError), Toast.LENGTH_SHORT).show();
        dismiss();
    }

    @Override protected void onStop() {
        if (!closed) {
            closed = true;
            preview.removeCallbacks(tick);
            player.releasePlayer(false);
            timeline.destroy();
        }
        super.onStop();
    }

    private void sendClip() {
        if (closed || !ready || dragging || end() <= start()) return;
        MediaController.PhotoEntry entry = selection(sheet, viewerEntry);
        if (!sheet.isShowing() || sheet.isDismissed() || sheet.getBaseFragment() != chat || entry == null || !path.equals(entry.path)
                || once && !chat.getChatActivityEnterView().canToggleVideoOnce()) {
            dismiss();
            return;
        }
        if (!chat.checkSlowModeAlert()) return;
        VideoEditedInfo info = new VideoEditedInfo();
        info.roundVideo = true;
        info.originalPath = path;
        info.rotationValue = timeline.getSourceRotation();
        boolean swap = info.rotationValue == 90 || info.rotationValue == 270;
        info.originalWidth = swap ? timeline.getDisplayHeight() : timeline.getDisplayWidth();
        info.originalHeight = swap ? timeline.getDisplayWidth() : timeline.getDisplayHeight();
        info.originalDuration = duration * 1000;
        info.startTime = start() * 1000;
        info.endTime = end() * 1000;
        info.estimatedDuration = end() - start();
        info.bitrate = 1_200_000;
        info.framerate = 30;
        info.estimatedSize = info.estimatedDuration * (info.bitrate + 128_000L) / 8000;
        info.resultWidth = Math.round(SIDE * info.originalWidth / (float) Math.min(info.originalWidth, info.originalHeight));
        info.resultHeight = Math.round(SIDE * info.originalHeight / (float) Math.min(info.originalWidth, info.originalHeight));

        // TextureRenderer applies translation before zoom. Keep an explicit crop even for a
        // square so the sent-file cache cannot substitute a different trim of this file.
        MediaController.CropState crop = info.cropState = new MediaController.CropState();
        crop.transformWidth = crop.transformHeight = SIDE;
        crop.cropPw = 1 / frame.width;
        crop.cropPh = 1 / frame.height;
        crop.cropScale = frame.zoom;
        crop.cropPx = frame.offsetX();
        crop.cropPy = frame.offsetY();

        MediaController.PhotoEntry clip = new MediaController.PhotoEntry(0, 0, 0, path,
                (int) (info.estimatedDuration / 1000), true, SIDE, SIDE, info.estimatedSize);
        clip.ttl = once ? Integer.MAX_VALUE : 0;
        sheet.getPhotoLayout().retainRoundSource(path);
        dismiss();
        sheet.dismiss(true);
        chat.sendMedia(clip, info, !NaConfig.INSTANCE.getSilentMessageByDefault().Bool(), 0, 0, false, 0);
    }

    // Runs on the preparation thread. The retriever returns an upright frame.
    public static Bitmap thumbnail(VideoEditedInfo info) {
        MediaMetadataRetriever reader = new MediaMetadataRetriever();
        MediaExtractor samples = new MediaExtractor();
        try {
            samples.setDataSource(info.originalPath);
            int track = MediaController.findTrack(samples, false);
            if (track < 0) return null;
            samples.selectTrack(track);
            samples.seekTo(info.startTime, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            reader.setDataSource(info.originalPath);
            // A time between frames can round backwards. Request actual retained samples only.
            Bitmap source = null;
            int attempts = 0;
            do {
                long pts = samples.getSampleTime();
                if (pts < 0 || pts >= info.endTime) break;
                if (pts < info.startTime) continue;
                attempts++;
                try {
                    source = reader.getFrameAtTime(pts, MediaMetadataRetriever.OPTION_CLOSEST);
                } catch (RuntimeException ignored) {}
            } while (source == null && attempts < 2 && samples.advance());
            if (source == null) return null;
            MediaController.CropState crop = info.cropState;
            int w = source.getWidth(), h = source.getHeight();
            int side = Math.max(1, Math.round(Math.min(w, h) / crop.cropScale));
            int x = Math.round((w - side) / 2f - crop.cropPx * w);
            int y = Math.round((h - side) / 2f - crop.cropPy * h);
            Bitmap square = Bitmap.createBitmap(source, Math.max(0, Math.min(w - side, x)),
                    Math.max(0, Math.min(h - side, y)), side, side);
            return Bitmap.createScaledBitmap(square, 320, 320, true);
        } catch (Exception ignored) {
            return null;
        } finally {
            release(reader);
            samples.release();
        }
    }
}
