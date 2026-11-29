package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.genymobile.scrcpy.audio.ChunkStamps;

import java.util.Random;

import org.junit.Test;

/**
 * ChunkStamps is scrcpy's AudioRecordReader arithmetic taken out of it (1.13),
 * so the stereo and the mono call captures stamp their chunks alike. The
 * reader's code as it was, copied below, is the reference: the two must give
 * the same stamps for any run of reads.
 */
public class ChunkStampsTest {

    private static final int RATE = 48_000;
    private static final int BYTES_PER_SECOND = 2 * 2 * RATE;

    /** scrcpy 3.x's AudioRecordReader.read, its stamping, as it was before 1.13. */
    private static final class Reference {
        private static final long ONE_SAMPLE_US = (1000000 + RATE - 1) / RATE;
        private long previousRecorderTimestamp = -1;
        private long previousPts = 0;
        private long nextPts = 0;

        long read(int r, boolean success, long nanoTime, long nowUs) {
            long pts;
            if (success && nanoTime != previousRecorderTimestamp) {
                pts = nanoTime / 1000;
                previousRecorderTimestamp = nanoTime;
            } else {
                if (nextPts == 0) {
                    nextPts = nowUs;
                }
                pts = nextPts;
            }
            long durationUs = r * 1000000L / (2 * 2 * RATE);
            nextPts = pts + durationUs;
            if (previousPts != 0 && pts < previousPts + ONE_SAMPLE_US) {
                pts = previousPts + ONE_SAMPLE_US;
            }
            previousPts = pts;
            return pts;
        }
    }

    @Test
    public void theSameStampsAsScrcpysReaderForAnyRunOfReads() {
        for (long seed = 1; seed <= 50; seed++) {
            Random random = new Random(seed);
            Reference reference = new Reference();
            ChunkStamps stamps = new ChunkStamps(RATE);
            long clockNs = 5_000_000_000L + random.nextInt(1_000_000);
            long nowUs = 9_000_000L;
            for (int i = 0; i < 400; i++) {
                int r = 4 * (1 + random.nextInt(1024));
                boolean success = random.nextInt(5) != 0;
                // The capture's clock: on, back a little, or stuck at the last.
                int move = random.nextInt(10);
                clockNs += move == 0 ? 0 : move == 1 ? -random.nextInt(2_000_000) : random.nextInt(25_000_000);
                nowUs += random.nextInt(30_000);
                long expected = reference.read(r, success, clockNs, nowUs);
                long got = stamps.next(success ? clockNs : ChunkStamps.NO_STAMP, nowUs,
                        ChunkStamps.durationUs(r, BYTES_PER_SECOND));
                assertEquals("seed " + seed + ", read " + i, expected, got);
            }
        }
    }

    @Test
    public void aFirstChunkWithNoStampIsGuessedFromTheSystemClockAndSaidOnce() {
        ChunkStamps stamps = new ChunkStamps(RATE);
        assertEquals(7_000_000L, stamps.next(ChunkStamps.NO_STAMP, 7_000_000L, 20_000));
        assertTrue(stamps.tookFirstGuess());
        assertFalse("said once", stamps.tookFirstGuess());
        // The next with none goes on from it by the chunk's length.
        assertEquals(7_020_000L, stamps.next(ChunkStamps.NO_STAMP, 9_999_999L, 20_000));
        assertFalse(stamps.tookFirstGuess());
    }

    @Test
    public void stampsNeverGoBack() {
        ChunkStamps stamps = new ChunkStamps(RATE);
        long first = stamps.next(10_000_000_000L, 0, 20_000);
        long back = stamps.next(9_000_000_000L, 0, 20_000);
        assertEquals(first + 21, back); // one sample at 48 kHz, rounded up
    }

    @Test
    public void aMonoChunkLastsAsLongAsItsUpsampledSelf() {
        // 320 frames at 16 kHz mono, and the 960 stereo frames made of them.
        assertEquals(20_000, ChunkStamps.durationUs(320 * 2, 16_000 * 2));
        assertEquals(20_000, ChunkStamps.durationUs(960 * 4, BYTES_PER_SECOND));
    }
}
