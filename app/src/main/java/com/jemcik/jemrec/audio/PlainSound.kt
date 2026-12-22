package com.jemcik.jemrec.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer

/**
 * A track that needs no decoder: a WAV's or a FLAC's, whose packets Android's
 * extractor gives as the sound itself ("audio/raw"): to an app in 16-bit
 * samples, whatever the file has (shouldExtractorOutputFloat in AOSP's
 * WAVExtractor.cpp and FLACExtractor.cpp, 12 to 17).
 *
 * WHY not Android's own "raw" decoder, as for every other track. It gives each
 * input back as its output, and so the empty one that says the end: in the
 * block model (BlockCodec) Android 12 to 14 take an empty output for one that
 * did not fit, number their outputs from 0 again under those we still hold,
 * and the process dies of "CHECK(!info->mOwnedByClient) failed" - four files
 * of four, twice each, on the 12 AVD, 2026-12-21, after "reallocating with
 * linear buffer of size 0". Media3 passes the decoder by for such sound too
 * (MediaCodecRenderer's bypass).
 *
 * Plain Kotlin, tested off the phone (PlainSoundTest).
 */
internal class PlainSound(private val packets: Packets) {
    private var bytes = ByteBuffer.allocate(0).order(ByteOrder.nativeOrder())
    private var samples = ShortArray(0)

    /** Each packet up to [untilUs] to [onPcm], with when it starts, until it
     *  or [goOn] says no more: good until the next. */
    fun read(untilUs: Long, goOn: () -> Boolean, onPcm: (pcm: ShortBuffer, atUs: Long) -> Boolean) {
        while (goOn()) {
            packets.skipEmpty()
            val size = packets.sampleSize
            val atUs = packets.sampleTime
            if (size < 0 || atUs >= untilUs) return
            if (bytes.capacity() < size) bytes = ByteBuffer.allocate(size.toInt()).order(ByteOrder.nativeOrder())
            bytes.clear()
            val read = packets.readSampleData(bytes, 0)
            if (read < 0) return
            packets.advance()
            if (!onPcm(pcm(read), atUs)) return
        }
    }

    private fun pcm(size: Int): ShortBuffer {
        val count = size / Short.SIZE_BYTES
        if (samples.size < count) samples = ShortArray(count)
        bytes.position(0)
        bytes.limit(size)
        bytes.asShortBuffer().get(samples, 0, count)
        return ShortBuffer.wrap(samples, 0, count)
    }
}
