package com.dazewell.gram.player;

import xyz.nextalone.nagram.NaConfig;

/**
 * Keep playing while recording (#watch-while-recording).
 *
 * Upstream stops playback when a recording starts in two ways: the recorder takes transient
 * audio focus (MediaController.requestRecordAudioFocus, used by voice and both round cameras),
 * which makes the player pause itself, and the old round camera kills a playing round video
 * outright in InstantCameraView.showCamera. The round camera also hides the PiP circle while
 * it is open. With this on, all three are skipped, so playback carries on and can be started
 * mid-recording. Nothing refuses a play tap during a recording, so that half needs no hook.
 */
public final class PlayWhileRecording {

    private PlayWhileRecording() {
    }

    public static boolean isOn() {
        return NaConfig.INSTANCE.getPlayWhileRecording().Bool();
    }
}
