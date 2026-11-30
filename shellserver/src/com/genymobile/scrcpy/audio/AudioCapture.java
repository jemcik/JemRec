package com.genymobile.scrcpy.audio;

import android.media.MediaCodec;

import java.nio.ByteBuffer;

public interface AudioCapture {
    void checkCompatibility() throws AudioCaptureException;
    void start() throws AudioCaptureException;
    void stop();

    /**
     * Read a chunk of {@link AudioConfig#MAX_READ_SIZE} samples.
     *
     * @param outDirectBuffer The target buffer
     * @param outBufferInfo The info to provide to MediaCodec
     * @return the number of bytes actually read.
     */
    int read(ByteBuffer outDirectBuffer, MediaCodec.BufferInfo outBufferInfo);

    /**
     * PATCHED (JemRec, 1.13.2). Whether the chunk last read was stamped with
     * the time its first sample was captured - an AudioRecord's clock
     * (ChunkStamps) - and not counted from the capture's start: what the
     * encoder may stamp its packets by (CaptureTimes). The messenger capture
     * counts, and its packets keep scrcpy's stamp, the time each left the
     * encoder.
     */
    default boolean stampedWhenCaptured() {
        return false;
    }
}
