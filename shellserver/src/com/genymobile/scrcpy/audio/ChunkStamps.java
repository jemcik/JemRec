package com.genymobile.scrcpy.audio;

/**
 * The presentation time of each chunk a capture reads: scrcpy's own
 * arithmetic, taken out of its AudioRecordReader (JemRec, 1.13) so that the
 * call capture read in stereo and the one read in mono (the daemon's
 * MonoCallCapture) stamp their chunks by one tested function. Unchanged from
 * scrcpy's reader:
 *
 *   - a chunk is stamped with the capture's own clock (AudioRecord's
 *     getTimestamp, in microseconds) when it gave a new one;
 *   - else with the last stamp plus the last chunk's length, the very first
 *     such guess taken from the system clock;
 *   - and never at or before the previous chunk's, which two clocks mixed
 *     can do: one sample later then.
 *
 * Plain Java (ChunkStampsTest).
 */
public final class ChunkStamps {

    /** The capture's clock gave nothing for this chunk. */
    public static final long NO_STAMP = Long.MIN_VALUE;

    private final long oneSampleUs;

    private long previousStampNs = -1;
    private long previousPts = 0;
    private long nextPts = 0;
    private boolean guessedFirst;

    /** [rate]: the sample rate the chunks are played at, for the one-sample step. */
    public ChunkStamps(int rate) {
        this.oneSampleUs = (1000000L + rate - 1) / rate;
    }

    /** How long [bytes] of PCM last at [bytesPerSecond]. */
    public static long durationUs(int bytes, int bytesPerSecond) {
        return bytes * 1000000L / bytesPerSecond;
    }

    /**
     * The stamp of the chunk just read, [durationUs] long. [stampNs]: the
     * capture's clock's time for it, or NO_STAMP; [nowUs]: the system clock,
     * for a first chunk the capture's clock has none for.
     */
    public long next(long stampNs, long nowUs, long durationUs) {
        long pts;
        if (stampNs != NO_STAMP && stampNs != previousStampNs) {
            pts = stampNs / 1000;
            previousStampNs = stampNs;
        } else {
            if (nextPts == 0) {
                guessedFirst = true;
                nextPts = nowUs;
            }
            // compute from previous timestamp and packet size
            pts = nextPts;
        }
        nextPts = pts + durationUs;
        if (previousPts != 0 && pts < previousPts + oneSampleUs) {
            pts = previousPts + oneSampleUs;
        }
        previousPts = pts;
        return pts;
    }

    /** Whether the last next() had to guess the first stamp from the system
     *  clock - true once, for the reader to say so - and clears it. */
    public boolean tookFirstGuess() {
        boolean was = guessedFirst;
        guessedFirst = false;
        return was;
    }
}
