package com.dazewell.gram.videonote;

import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.SharedConfig;
import org.telegram.utils.recorder.round.RoundVideoSession.CameraResolution;
import org.telegram.utils.recorder.round.RoundVideoSession.OutputResolution;
import org.telegram.utils.settings.SharedSettings;

import xyz.nextalone.nagram.NaConfig;

/** One immutable choice per recorder. Pause, camera flips and infinite segments keep the same format. */
public final class RoundVideoEncoding {
    public final boolean camera2;
    public final int outputSize;
    public final int cameraSize;
    public final int bitrate;

    public RoundVideoEncoding(int account) {
        camera2 = camera2Enabled(account);
        if (camera2) {
            outputSize = outputResolution().getSize();
            cameraSize = switch (cameraResolution()) {
                case HIGH -> outputSize * 2;
                case MEDIUM -> outputSize * 3 / 2;
                case LOW -> outputSize;
            };
            bitrate = selectedBitrate();
        } else {
            // Camera1 keeps the last per-account encoding values from before the 13.4.4 sync.
            outputSize = read(account, "roundVideoSize", 384, 240, 1080);
            cameraSize = outputSize;
            bitrate = read(account, "roundVideoBitrate", 1000, 100, 10000) * 1024;
        }
    }

    public static boolean camera2Enabled(int account) {
        try {
            if (SharedSettings.roundVideoCamera2Enabled.isSet()) {
                return SharedSettings.roundVideoCamera2Enabled.get();
            }
        } catch (ClassCastException ignored) {
            // Wrong preference type. Fall through to the previous chat policy.
        }
        if (SharedConfig.useCamera2Force != null) return SharedConfig.useCamera2Force;
        try {
            if (NaConfig.INSTANCE.getVideoMessagesCamera2().Bool()) return true;
        } catch (ClassCastException | NullPointerException ignored) {
            // An unreadable legacy flag is not an opt-in.
        }
        return serverPrefersCamera2(account);
    }

    public static OutputResolution outputResolution() {
        try {
            return SharedSettings.roundVideoOutputResolution.get();
        } catch (ClassCastException ignored) {
            return OutputResolution.P480;
        }
    }

    public static CameraResolution cameraResolution() {
        try {
            return SharedSettings.roundVideoCameraResolution.get();
        } catch (ClassCastException ignored) {
            return CameraResolution.HIGH;
        }
    }

    public static int[] bitrates() {
        return BuildConfig.DEBUG ? new int[]{750_000, 1_000_000, 1_200_000, 2_000_000}
                : new int[]{750_000, 1_000_000, 1_200_000};
    }

    public static int selectedBitrate() {
        try {
            int value = SharedSettings.roundVideoVideoBitrate.get();
            for (int option : bitrates()) {
                if (value == option) return value;
            }
        } catch (ClassCastException ignored) {
            // Same default as an absent or out-of-range value.
        }
        return 1_200_000;
    }

    public int conversionBitrate() {
        return camera2 ? bitrate : 1_000_000;
    }

    /** Audio bitrate, kbps. */
    public static int audioBitrate(int account) {
        return read(account, "roundAudioBitrate", 64, 16, 320);
    }

    /** Whether the server picked the Camera2 API for the v1 recorder; absent, it picked Camera1. */
    private static boolean serverPrefersCamera2(int account) {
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
