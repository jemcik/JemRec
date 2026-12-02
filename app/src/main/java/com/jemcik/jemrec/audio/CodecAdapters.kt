package com.jemcik.jemrec.audio

import android.media.MediaExtractor
import java.nio.ByteBuffer

// CodecBuffers.kt's interfaces on Android's own classes: the only part of it
// that uses Android, kept out so the rest compiles and is tested without it.

/** [Packets] from a file. */
internal class FilePackets(private val extractor: MediaExtractor) : Packets {
    override val sampleTime: Long get() = extractor.sampleTime
    override val sampleSize: Long get() = extractor.sampleSize
    override fun readSampleData(buffer: ByteBuffer, offset: Int): Int {
        PcmDecoder.beforeRead?.invoke()
        return extractor.readSampleData(buffer, offset)
    }

    override fun advance() = extractor.advance()
}

// The codec's side, [CodecInput] in our own blocks: BlockCodec (1.13.5).
