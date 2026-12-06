package com.dazewell.gram.player;

import xyz.nextalone.nagram.NaConfig;

/**
 * Keep playing while recording (#watch-while-recording).
 *
 * Upstream stops playback when a recording starts in two ways: the recorder takes transient
 * audio focus (MediaController.requestRecordAudioFocus, used by voice and both round cameras),
 * which makes the player pause itself, and the old round camera kills a playing round video
 * outright in InstantCameraView.showCamera. The round camera also hides the PiP circle while
 * it is open. With this on, all three are skipped, so playback carries on. Starting playback
 * mid-recording only works from the PiP, the notification or a paused recording: the voice
 * record overlay (ChatActivity overlayView) and the round camera's onTouchEvent eat chat taps.
 */
public final class PlayWhileRecording {

    private PlayWhileRecording() {
    }

    public static boolean isOn() {
        return NaConfig.INSTANCE.getPlayWhileRecording().Bool();
    }
}
