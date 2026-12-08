package com.dazewell.gram.videonote;

import org.telegram.messenger.MessagesController;

/**
 * Server config for the kept v1 round-video recorder ({@code InstantCameraView}).
 * Upstream 13.4.4 dropped the v1 recorder together with the {@code round_video_encoding} and
 * {@code android_disable_round_camera2} app-config fields it read, so this reads the last values
 * the server sent (still stored under the old keys) and falls back to upstream's old defaults.
 * Out-of-range values clamp.
 */
public final class RoundVideoEncoding {

    private RoundVideoEncoding() {
    }

    /** Square video side, px. */
    public static int videoSize(int account) {
        return read(account, "roundVideoSize", 384, 240, 1080);
    }

    /** Video bitrate, kbps. */
    public static int videoBitrate(int account) {
        return read(account, "roundVideoBitrate", 1000, 100, 10000);
    }

    /** Audio bitrate, kbps. */
    public static int audioBitrate(int account) {
        return read(account, "roundAudioBitrate", 64, 16, 320);
    }

    /** Whether the server picked the Camera2 API for the v1 recorder; absent, it picked Camera1. */
    public static boolean serverPrefersCamera2(int account) {
        try {
            return !MessagesController.getMainSettings(account).getBoolean("androidDisableRoundCamera2", true);
        } catch (Exception e) {
            return false;
        }
    }

    private static int read(int account, String key, int def, int min, int max) {
        int value;
        try {
            value = MessagesController.getMainSettings(account).getInt(key, def);
        } catch (Exception e) {
            return def;
        }
        return Math.max(min, Math.min(max, value));
    }
}
