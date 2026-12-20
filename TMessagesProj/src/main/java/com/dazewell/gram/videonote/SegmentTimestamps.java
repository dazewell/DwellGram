package com.dazewell.gram.videonote;

/**
 * Rebases each round-video file's sample timestamps to start at zero, and keeps audio strictly increasing.
 *
 * The recorder's clocks keep counting across pauses and Infinite Recording rollovers, so a later file's
 * samples start well past zero. Track.prepare() only drops that offset while every sample is in order; one
 * audio frame that comes out a few ms early (as after a resume) makes it write a ctts box carrying the whole
 * offset, and the file then claims about twice its real length and won't play. Encoder thread only.
 */
public final class SegmentTimestamps {
    private long videoBase = -1;
    private long audioBase = -1;
    private long audioLast = -1;

    /** A new file is opened: its first sample of each track becomes that track's zero. */
    public void reset() {
        videoBase = -1;
        audioBase = -1;
        audioLast = -1;
    }

    public long video(long ptsUs) {
        if (videoBase < 0) {
            videoBase = ptsUs;
        }
        return Math.max(0, ptsUs - videoBase);
    }

    // AAC has no reordering, so any step back is a stray frame; 1 us past the last keeps the order without
    // shifting anything audible.
    public long audio(long ptsUs) {
        if (audioBase < 0) {
            audioBase = ptsUs;
        }
        long t = Math.max(0, ptsUs - audioBase);
        if (t <= audioLast) {
            t = audioLast + 1;
        }
        audioLast = t;
        return t;
    }
}
