package com.genymobile.scrcpy.audio;

import java.util.ArrayDeque;

/**
 * When each packet's first sample was captured, for an encoder that writes its
 * own stamps: Android's C2 Opus and FLAC encoders stamp each packet by the
 * number of samples taken so far, from the first input's stamp, whatever the
 * input's own stamps said. scrcpy then stamped each packet with the time it
 * left the encoder (AudioEncoder.fixTimestamp), which after a stall is the
 * time the audio held in the capture's buffer was read and encoded, not the
 * time it was captured: the app's clock (PacketClock) then saw a gap longer
 * than the audio lost - 0.08 to 0.18 s on the Android 13 AVD, 2026-11-29.
 *
 * JemRec (1.13.2): each chunk queued to the encoder is kept with its frame's
 * place among those queued and its first sample's capture time
 * (ChunkStamps); a packet's own stamp, less the first packet's, is how many
 * frames before it the encoder took, and the chunk holding that frame says
 * when it was captured. Plain Java (CaptureTimesTest).
 */
public final class CaptureTimes {

    /** A chunk whose capture time is not known (a capture that counts its
     *  stamps): its packets keep the encoder's [orElseUs]. */
    public static final long UNKNOWN = Long.MIN_VALUE;

    private final int rate;
    // {first frame among those queued, its capture time in us}, oldest first.
    private final ArrayDeque<long[]> chunks = new ArrayDeque<>();
    private long framesQueued;
    private long firstPacketUs = Long.MIN_VALUE;

    /** [rate]: the frames a second the encoder takes. */
    public CaptureTimes(int rate) {
        this.rate = rate;
    }

    /** A chunk of [frames] queued to the encoder, its first sample captured at [capturedUs]. */
    public synchronized void queued(long frames, long capturedUs) {
        if (frames <= 0) {
            return;
        }
        chunks.addLast(new long[] {framesQueued, capturedUs});
        framesQueued += frames;
    }

    /**
     * When the first sample of the packet the encoder stamped [encoderUs] was
     * captured - or [orElseUs] with no chunk queued yet, or one whose time is
     * UNKNOWN. The chunks wholly
     * before it are let go: the encoder's packets come in order.
     */
    public synchronized long captured(long encoderUs, long orElseUs) {
        if (firstPacketUs == Long.MIN_VALUE) {
            firstPacketUs = encoderUs;
        }
        long[] chunk = chunks.pollFirst();
        if (chunk == null) {
            return orElseUs;
        }
        long frame = (encoderUs - firstPacketUs) * rate / 1_000_000L;
        long[] next;
        while ((next = chunks.peekFirst()) != null && next[0] <= frame) {
            chunk = chunks.pollFirst();
        }
        chunks.addFirst(chunk);
        return chunk[1] == UNKNOWN ? orElseUs : chunk[1] + (frame - chunk[0]) * 1_000_000L / rate;
    }
}
