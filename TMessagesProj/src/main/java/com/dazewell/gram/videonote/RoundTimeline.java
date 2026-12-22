package com.dazewell.gram.videonote;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;

import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.view.MotionEvent;

import org.telegram.ui.Components.VideoTimelinePlayView;

/** Keep the gallery timeline's drawing, but measure each trim from where the finger landed. */
final class RoundTimeline extends VideoTimelinePlayView {
    private final VideoTimelineViewDelegate editor;
    private int target = -1;
    private float downX, left, right, cursor;
    private float minSpan, maxSpan;

    RoundTimeline(Context context, VideoTimelineViewDelegate editor) {
        super(context);
        this.editor = editor;
    }

    void setClip(MediaMetadataRetriever reader, long duration, int w, int h, int rotation) {
        attachVideo(reader, duration, w, h, rotation);
        minSpan = Math.min(1, 1000f / getLength());
        maxSpan = Math.min(1, RoundFrame.LIMIT_MS / (float) getLength());
        setLeftRightProgress(0, maxSpan);
        setProgress(0);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        // Same track as VideoTimelinePlayView.onDraw, excluding both white grips.
        float inset = dpf2(12) + dp(10);
        float width = getWidth() - 2 * dpf2(12) - dp(20);
        float x = event.getX();
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (width <= 0) return false;
            left = getLeftProgress();
            right = getRightProgress();
            cursor = getProgress();
            downX = x;
            float start = inset + width * left;
            float end = inset + width * right;
            // The playhead rests on the first frame. Leave the outer grip reachable even there.
            if (x < start - dp(22) || x > end + dp(22)) return false;
            boolean inside = x > start && x < end;
            boolean scrub = inside && Math.abs(x - (inset + width * cursor)) <= dp(8);
            if (!scrub && (x <= start + dp(10) || x >= end - dp(10))) {
                target = x <= (start + end) / 2 ? TYPE_LEFT : TYPE_RIGHT;
            } else {
                target = TYPE_PROGRESS;
            }
            getParent().requestDisallowInterceptTouchEvent(true);
            editor.didStartDragging(target);
            if (target == TYPE_PROGRESS && !scrub) {
                cursor = (x - inset) / width;
                seek(cursor);
            }
            return true;
        }
        if (target == -1) return false;
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
            int finished = target;
            target = -1;
            editor.didStopDragging(finished);
            return true;
        }
        if (action != MotionEvent.ACTION_MOVE || width <= 0) return true;
        float dx = x - downX;
        if (target == TYPE_PROGRESS) {
            seek(cursor + dx / width);
            return true;
        }

        // Ignore initial finger wobble. Reversing after an overshoot restores the original
        // opposite edge, while an intentional outward drag still slides a full 59s window.
        float delta = Math.copySign(Math.max(0, Math.abs(dx) - dp(3)), dx) / width;
        float a = left, b = right;
        if (target == TYPE_LEFT) {
            a = Math.max(0, Math.min(left + delta, right - minSpan));
            if (delta < 0 && a * width <= dp(6)) a = 0;
            if (a < left && right - a > maxSpan) b = a + maxSpan;
        } else {
            b = Math.min(1, Math.max(right + delta, left + minSpan));
            if (delta > 0 && (1 - b) * width <= dp(6)) b = 1;
            if (b > right && b - left > maxSpan) a = b - maxSpan;
        }
        if (a != getLeftProgress() || b != getRightProgress()) {
            setLeftRightProgress(a, b);
            setProgress(Math.max(a, Math.min(b, cursor)));
            if (target == TYPE_LEFT) editor.onLeftProgressChanged(a);
            else editor.onRightProgressChanged(b);
        }
        return true;
    }

    private void seek(float progress) {
        setProgress(Math.max(left, Math.min(right, progress)));
        editor.onPlayProgressChanged(getProgress());
    }
}
