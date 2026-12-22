package com.dazewell.gram.videonote;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class SegmentTimestampsTest {

    private final SegmentTimestamps timestamps = new SegmentTimestamps();

    @Test
    public void eachFileStartsAtZeroHoweverLateTheClockIs() {
        assertEquals(0, timestamps.video(60_000_000));
        assertEquals(33_000, timestamps.video(60_033_000));
        assertEquals(0, timestamps.audio(60_010_000));
        assertEquals(21_000, timestamps.audio(60_031_000));
        timestamps.reset();
        assertEquals(0, timestamps.video(120_000_000));
        assertEquals(0, timestamps.audio(120_005_000));
        assertEquals(21_000, timestamps.audio(120_026_000));
    }

    @Test
    public void anAudioFrameThatComesOutEarlyKeepsTheOrder() {
        assertEquals(0, timestamps.audio(60_000_000));
        assertEquals(21_000, timestamps.audio(60_021_000));
        assertEquals(21_001, timestamps.audio(60_018_000));
        assertEquals(21_002, timestamps.audio(60_021_000));
        assertEquals(42_000, timestamps.audio(60_042_000));
    }

    @Test
    public void aFrameBeforeTheFirstOneIsNeverNegative() {
        timestamps.video(60_000_000);
        assertEquals(0, timestamps.video(59_990_000));
        timestamps.audio(60_000_000);
        assertEquals(1, timestamps.audio(59_990_000));
    }
}
