package com.genymobile.scrcpy.audio;

/**
 * The presentation time of each chunk a capture reads, shared by the call
 * capture read in stereo and the one read in mono (the daemon's
 * MonoCallCapture). From scrcpy's AudioRecordReader (taken out of it in 1.13),
 * with one change of JemRec's (1.13.2):
 *
 *   - a chunk is stamped with the time its FIRST sample was captured, from the
 *     capture's own clock: AudioRecord's getTimestamp gives the time a frame
 *     was captured and that frame's place in the frames the capture made, in
 *     the frames it reads (AOSP AudioRecord::getTimestamp, shifted into the
 *     client's count), so the chunk's first sample is as many frames before
 *     it as the capture had made beyond those read before the chunk.
 *     scrcpy stamped it with the clock's time itself, the time of the newest
 *     frame: after a stall, audio held in the capture's buffer was stamped as
 *     late as it was read, and the app's clock (PacketClock) saw a gap longer
 *     than the audio lost - 0.08 to 0.18 s on the Android 13 AVD, 2026-11-29;
 *   - with no stamp from the capture's clock, the last stamp plus the last
 *     chunk's length, the very first such guess taken from the system clock;
 *   - and never at or before the previous chunk's, which two clocks mixed can
 *     do: one sample later then.
 *
 * With no frame buffered beyond those read, the stamp is scrcpy's, to the
 * microsecond (ChunkStampsTest). Plain Java.
 */
public final class ChunkStamps {

    /** The capture's clock gave nothing for this chunk. */
    public static final long NO_STAMP = Long.MIN_VALUE;

    private final long oneSampleUs;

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
     * The stamp of the chunk just read, [durationUs] long: when its first
     * sample was captured. [stampNs] and [stampFrame]: the capture's clock's
     * time for a frame, and that frame's place in the capture's frames, or
     * NO_STAMP; [framesBefore]: the frames read before this chunk, at
     * [recordRate] as the capture counts them; [nowUs]: the system clock,
     * for a first chunk the capture's clock has no time for.
     */
    public long next(long stampNs, long stampFrame, long framesBefore, int recordRate, long nowUs,
            long durationUs) {
        long pts;
        if (stampNs != NO_STAMP) {
            pts = stampNs / 1000 - (stampFrame - framesBefore) * 1000000L / recordRate;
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
