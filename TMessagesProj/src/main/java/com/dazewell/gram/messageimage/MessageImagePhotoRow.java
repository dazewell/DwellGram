package com.dazewell.gram.messageimage;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.CheckBox2;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;

/** The selected photos as a row of small previews in the menu; a tap leaves one out of the picture or puts it back. */
@SuppressLint("ViewConstructor")
class MessageImagePhotoRow extends HorizontalScrollView {

    private static final int SIZE = 56;

    /** toggle flips the photo and returns false when it had to refuse. */
    MessageImagePhotoRow(Context context, ArrayList<MessageObject> photos, Utilities.CallbackReturn<MessageObject, Boolean> toggle, Theme.ResourcesProvider resources) {
        super(context);
        setHorizontalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setClipToPadding(false);
        setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout row = new LinearLayout(context);
        for (int i = 0; i < photos.size(); i++) {
            row.addView(new Thumb(context, photos.get(i), toggle, resources), LayoutHelper.createLinear(SIZE, SIZE, 0, 0, i + 1 < photos.size() ? 6 : 0, 0));
        }
        addView(row, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // The menu is as wide as its widest row; this one scrolls instead of stretching it.
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.EXACTLY) {
            int width = dp(220);
            if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.AT_MOST) {
                width = Math.min(width, MeasureSpec.getSize(widthMeasureSpec));
            }
            widthMeasureSpec = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY);
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    private static class Thumb extends FrameLayout {

        private final CheckBox2 checkBox;

        Thumb(Context context, MessageObject photo, Utilities.CallbackReturn<MessageObject, Boolean> toggle, Theme.ResourcesProvider resources) {
            super(context);
            BackupImageView image = new BackupImageView(context);
            image.getImageReceiver().setCurrentAccount(photo.currentAccount);
            image.setRoundRadius(dp(8));
            // Under a spoiler the chat hides the photo, so this shows it just as blurred.
            boolean hidden = photo.hasMediaSpoilers() && !photo.isMediaSpoilersRevealed;
            TLRPC.PhotoSize size = FileLoader.getClosestPhotoSizeWithSize(photo.photoThumbs, dp(SIZE), true, null, true);
            TLRPC.PhotoSize tiny = FileLoader.getClosestPhotoSizeWithSize(photo.photoThumbs, 40);
            image.setImage(ImageLocation.getForObject(size, photo.photoThumbsObject), hidden ? "5_5_b" : SIZE + "_" + SIZE,
                ImageLocation.getForObject(tiny, photo.photoThumbsObject), hidden ? "5_5_b" : SIZE + "_" + SIZE + "_b", null, 0, 1, photo);
            addView(image, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

            checkBox = new CheckBox2(context, 21, resources);
            checkBox.setDrawBackgroundAsArc(7);
            checkBox.setColor(Theme.key_chat_attachCheckBoxBackground, Theme.key_chat_attachPhotoBackground, Theme.key_chat_attachCheckBoxCheck);
            checkBox.setChecked(true, false);
            checkBox.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(checkBox, LayoutHelper.createFrame(24, 24, Gravity.RIGHT | Gravity.TOP, 0, 1, 1, 0));

            setContentDescription(getString(photo.isVideo() ? R.string.AttachVideo : photo.isGif() ? R.string.AttachGif : R.string.AttachPhoto));
            setOnClickListener(v -> {
                if (toggle.run(photo)) {
                    boolean checked = !checkBox.isChecked();
                    checkBox.setChecked(checked, true);
                    image.animate().alpha(checked ? 1f : 0.4f).setDuration(150).start();
                } else {
                    AndroidUtilities.shakeViewSpring(this);
                }
            });
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.CheckBox");
            info.setCheckable(true);
            info.setChecked(checkBox.isChecked());
        }
    }
}
