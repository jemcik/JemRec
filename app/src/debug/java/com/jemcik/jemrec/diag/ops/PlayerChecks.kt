package com.jemcik.jemrec.diag.ops

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import com.jemcik.jemrec.audio.OpusOggWriter
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

// What the checks that play through RecordingPlayer itself share
// (SeekCheckOp, SpeedCheckOp): a made-up recording, and a thread for the
// player.

/** A recording of a sound made here: 48 kHz in stereo through Android's Opus
 *  encoder (64 kbps, 20 ms packets), written by JemRec's own OpusOggWriter as
 *  a call is. */
internal object EncodedSound {
    private const val RATE = 48_000
    private const val CHUNK = 960

    /** [frames] of it into [file]; [fill] puts a chunk's samples, both
     *  channels by turns, from the frame it is given. */
    fun write(file: File, frames: Int, fill: (samples: ShortArray, fromFrame: Int) -> Unit) {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, RATE, 2).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK * 4)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        val head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
            .put("OpusHead".toByteArray()).put(1).put(2).putShort(312).putInt(RATE).putShort(0).put(0).array()
        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            FileOutputStream(file).use { out ->
                val writer = OpusOggWriter(out.fd, head)
                val info = MediaCodec.BufferInfo()
                val samples = ShortArray(CHUNK * 2)
                var fed = 0
                var inputDone = false
                var outputDone = false
                while (!outputDone) {
                    if (!inputDone) {
                        val index = encoder.dequeueInputBuffer(10_000)
                        if (index >= 0) {
                            val chunk = minOf(CHUNK, frames - fed)
                            if (chunk <= 0) {
                                encoder.queueInputBuffer(index, 0, 0, fed * 1_000_000L / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                // Made first, then put in one copy: the encoder's
                                // buffer held for that alone (audio/CodecBuffers.kt).
                                fill(samples, fed)
                                checkNotNull(encoder.getInputBuffer(index)).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(samples, 0, chunk * 2)
                                encoder.queueInputBuffer(index, 0, chunk * 4, fed * 1_000_000L / RATE, 0)
                                fed += chunk
                            }
                        }
                    }
                    val index = encoder.dequeueOutputBuffer(info, 10_000)
                    if (index >= 0) {
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                            val bytes = ByteArray(info.size)
                            checkNotNull(encoder.getOutputBuffer(index)).apply { position(info.offset) }.get(bytes)
                            writer.write(bytes, info.presentationTimeUs)
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        encoder.releaseOutputBuffer(index, false)
                    }
                }
                check(writer.finish()) { "the test file was not finished" }
            }
        } finally {
            encoder.release()
        }
    }
}

/** A thread of a check's own, for the player it plays through: it is made and
 *  asked there, as the app's is on its main thread. */
internal class OwnThread(name: String) : AutoCloseable {
    private val thread = HandlerThread(name).apply { start() }
    private val handler = Handler(thread.looper)

    /** [block] done there, and what it gave. */
    fun <T> on(block: () -> T): T {
        var result: Result<T>? = null
        val done = CountDownLatch(1)
        handler.post {
            result = runCatching(block)
            done.countDown()
        }
        check(done.await(10, TimeUnit.SECONDS)) { "the player's thread did not answer" }
        return result!!.getOrThrow()
    }

    override fun close() {
        thread.quitSafely()
    }
}
