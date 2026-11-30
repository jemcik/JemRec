package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;

import com.genymobile.scrcpy.audio.CaptureTimes;

import org.junit.Test;

/**
 * An encoder that stamps its packets by its sample count (the C2 Opus one)
 * has each packet stamped, through CaptureTimes, with the time its first
 * sample was captured (1.13.2).
 */
public class CaptureTimesTest {

    private static final int RATE = 48_000;
    private static final long PACKET_US = 20_000; // 960 frames

    @Test
    public void steadyChunksAreTheirOwnTimes() {
        CaptureTimes times = new CaptureTimes(RATE);
        for (int i = 0; i < 10; i++) {
            times.queued(960, 1_000_000 + i * PACKET_US);
        }
        // The encoder's own stamps count from its first input's: 1 s.
        for (int k = 0; k < 10; k++) {
            assertEquals(1_000_000 + k * PACKET_US, times.captured(1_000_000 + k * PACKET_US, -1));
        }
    }

    @Test
    public void afterAStallThePacketsAreWhenTheirAudioWasCaptured() {
        CaptureTimes times = new CaptureTimes(RATE);
        times.queued(960, 1_000_000);
        times.queued(960, 1_020_000);
        // 2 s lost; what the buffer held came read in one burst, its time 3.04 s.
        times.queued(1920, 3_040_000);
        assertEquals(1_000_000, times.captured(1_000_000, -1));
        assertEquals(1_020_000, times.captured(1_020_000, -1));
        // The encoder counts on, 1.04 s; its audio was captured at 3.04 s,
        // and the next 20 ms after it - however late both were encoded.
        assertEquals(3_040_000, times.captured(1_040_000, -1));
        assertEquals(3_060_000, times.captured(1_060_000, -1));
    }

    @Test
    public void aPacketAcrossChunksTakesItsFirstSamplesChunk() {
        CaptureTimes times = new CaptureTimes(RATE);
        times.queued(480, 2_000_000);   // 10 ms
        times.queued(1440, 2_500_000);  // 30 ms, after a 0.49 s gap
        assertEquals(2_000_000, times.captured(7_000_000, -1));
        // Frame 960: 480 frames into the second chunk, 10 ms on.
        assertEquals(2_510_000, times.captured(7_020_000, -1));
    }

    @Test
    public void aCaptureThatCountsItsStampsKeepsTheEncodersTime() {
        // The messenger capture's chunks, then the voice path's after a
        // switch, in one encoder: each packet by its own chunk's kind.
        CaptureTimes times = new CaptureTimes(RATE);
        times.queued(960, CaptureTimes.UNKNOWN);
        times.queued(960, 4_000_000);
        assertEquals(77, times.captured(1_000_000, 77));
        assertEquals(4_000_000, times.captured(1_020_000, 78));
    }

    @Test
    public void nothingQueuedLeavesTheEncodersOwn() {
        CaptureTimes times = new CaptureTimes(RATE);
        assertEquals(42, times.captured(5_000_000, 42));
    }

    @Test
    public void chunksGoneByAreLetGo() {
        CaptureTimes times = new CaptureTimes(RATE);
        for (int i = 0; i < 100_000; i++) {
            times.queued(960, i * PACKET_US);
            assertEquals(i * PACKET_US, times.captured(i * PACKET_US, -1));
        }
    }
}
