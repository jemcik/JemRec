package com.jemcik.jemrec.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.util.Log
import com.jemcik.jemrec.playback.BothEars
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque

/**
 * Convert a recording's Ogg/Opus to AAC in an .m4a, on demand, for sharing.
 *
 * WHY THIS EXISTS
 *
 * Recordings are kept as Opus in an Ogg container - the best codec for speech,
 * and the only one Android's MediaMuxer will write. That plays natively on
 * Android, Linux, the web and Windows, but NOT in Apple's stock apps: a Mac's
 * Quick Look and QuickTime, and an iPhone's default player, will not open a
 * .ogg. So when a recording is SHARED - and only then - it is transcoded to
 * AAC in an .m4a, which every platform plays without a third-party app. The
 * Opus original on disk is never touched; the .m4a is a throwaway the share
 * grant reads from.
 *
 * It is a full decode-then-encode: there is no lossless path from Opus to AAC,
 * so the audio is decoded to PCM and re-encoded. One extra generation of lossy
 * compression on a phone call is inaudible, and the price of universal playback.
 *
 * With Settings' "Both sides in both ears" on, the copy has them so, mixed as
 * JemRec plays them (BothEars): whoever it is sent to hears the call as the
 * user does, one earbud included. The original keeps the sides apart.
 *
 * All of it runs through Android's own MediaCodec - no libraries, nothing
 * bundled - the same building blocks the recorder already uses. Both codecs
 * run in the block model, as PcmDecoder's does (BlockCodec, CodecBuffers.kt):
 * the file read, the mix, the waits for the encoder and the muxer's all work
 * on our own copies, and a codec's block is touched for one copy only.
 */
object Transcoder {

    private const val TAG = "JemRec"
    private const val OUTPUT_MIME = MediaFormat.MIMETYPE_AUDIO_AAC
    private const val BIT_RATE = 128_000
    private const val TIMEOUT_MS = 10L

    /** Arrays kept for the next chunks: about a second pending is a
     *  handful of chunks. */
    private const val SPARE_ARRAYS = 8

    /**
     * Transcode [source] (Ogg/Opus) to AAC in [output] (.m4a), both sides in
     * both ears if [bothEars].
     *
     * Returns true on success. On failure OR cancellation it deletes the
     * half-written file and returns false, so a broken .m4a is never left to be
     * shared. [shouldCancel] is polled once per pump - checked between short
     * blocking codec calls, so a cancel takes effect in milliseconds.
     */
    fun toM4a(
        context: Context,
        source: Uri,
        output: File,
        bothEars: Boolean,
        shouldCancel: () -> Boolean = { false },
    ): Boolean {
        output.parentFile?.mkdirs()
        var completed = false
        val extractor = MediaExtractor()
        var decoder: BlockCodec? = null
        var encoder: BlockCodec? = null
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(context, source, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)
                    ?.startsWith("audio/") == true
            } ?: run {
                Log.w(TAG, "transcode: no audio track in $source")
                return false
            }
            extractor.selectTrack(track)
            val inFormat = extractor.getTrackFormat(track)
            val sampleRate = inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            val dec = BlockCodec(MediaCodec.createDecoderByType(inFormat.getString(MediaFormat.KEY_MIME)!!), "share-decode")
            decoder = dec
            dec.configure(inFormat, encode = false)

            // Match the source's rate and channels so nothing is resampled; only
            // the codec changes.
            val outFormat = MediaFormat.createAudioFormat(OUTPUT_MIME, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            }
            val enc = BlockCodec(MediaCodec.createEncoderByType(OUTPUT_MIME), "share-encode")
            encoder = enc
            enc.configure(outFormat, encode = true)

            val mux = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mux
            var muxTrack = -1
            var muxerStarted = false
            var encoderDone = false
            // An encoded frame, copied out of the encoder for the muxer:
            // MediaMuxer keeps the buffer it is given until its writer's
            // thread has taken it (MediaAdapter::pushBuffer waits, AOSP 12).
            var frame = ByteBuffer.allocateDirect(0)

            // How long, in microseconds, a run of interleaved 16-bit PCM lasts -
            // used to date each piece fed to the encoder.
            fun bytesToUs(bytes: Int): Long =
                bytes.toLong() * 1_000_000L / (sampleRate.toLong() * channels * 2)

            // Decoded PCM waiting for the encoder's free slots: our own copies,
            // each with when it starts. The encoder's slots come when it has
            // room, on its own thread; the decoder's sound does not wait for them.
            val pending = ArrayDeque<Pending>()
            val spare = ArrayDeque<ShortArray>()
            var decoderDone = false
            // The decoder's end, its time: the encoder's end is stamped with it.
            var decoderEndUs = 0L
            var encoderEnded = false

            // Every free encoder slot filled from what is pending - split on
            // whole frames, as when each piece was mixed on its own - and the
            // end of the stream once the decoder's is in and nothing is left.
            fun feedEncoder() {
                while (true) {
                    val head = pending.peekFirst()
                    if (head == null && !(decoderDone && !encoderEnded)) return
                    val idx = enc.input.dequeue()
                    if (idx < 0) return
                    if (head == null) {
                        enc.input.end(idx, decoderEndUs)
                        encoderEnded = true
                        return
                    }
                    val dst = enc.input.buffer(idx)
                    dst.clear()
                    val n = encoderPiece(dst.remaining(), channels, head.count - head.at)
                    dst.order(ByteOrder.nativeOrder()).asShortBuffer().put(head.samples, head.at, n)
                    enc.input.queue(idx, n * 2, head.atUs + bytesToUs(head.at * 2))
                    head.at += n
                    if (head.at == head.count) {
                        pending.removeFirst()
                        if (spare.size < SPARE_ARRAYS) spare.addLast(head.samples)
                    }
                }
            }

            // The file's packets, one to a slot, each read before the slot is
            // filled.
            val feeder = Feeder(Plain(FilePackets(extractor), Long.MAX_VALUE), dec.input)
            val copy = PcmCopy()

            while (!encoderDone && !shouldCancel()) {
                // Ogg pages -> decoder.
                if (!feeder.done) feeder.feed()

                // Decoded PCM -> pending: copied out of the frame's block and
                // handed back, then mixed and kept.
                // Held back while about a second waits: the decoder runs far
                // ahead of the encoder, and a long call's sound kept whole was
                // hundreds of MB.
                if (!decoderDone && pending.sumOf { it.count - it.at } < sampleRate * channels) {
                    when (val event = dec.next(0)) {
                        is BlockCodec.Event.Output -> {
                            val pcm = dec.take(event) { buffer -> copy.of(event.info.offset, event.info.size, buffer) }
                            if (pcm != null) {
                                if (bothEars) BothEars.mix(pcm, channels)
                                // An array given back by the encoder's side
                                // when one is big enough: a new one for each
                                // chunk was about 690 MB over an hour's
                                // stereo share (review round 1).
                                val count = pcm.remaining()
                                val samples = spare.pollFirst()?.takeIf { it.size >= count } ?: ShortArray(count)
                                pcm.get(samples, 0, count)
                                pending.addLast(Pending(samples, count, event.info.presentationTimeUs))
                            }
                            if (event.info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                decoderDone = true
                                decoderEndUs = event.info.presentationTimeUs
                            }
                        }
                        else -> Unit // a format change: the encoder was set up from the file's
                    }
                }

                // Pending PCM -> encoder.
                feedEncoder()

                // Encoded AAC -> muxer: starts the muxer on the format change
                // that carries the AAC csd, and marks the encoder done on
                // end-of-stream.
                when (val event = enc.next(TIMEOUT_MS)) {
                    is BlockCodec.Event.Format -> {
                        muxTrack = mux.addTrack(event.format)
                        mux.start()
                        muxerStarted = true
                    }
                    is BlockCodec.Event.Output -> {
                        val info = event.info
                        // The codec-config buffer is metadata, already taken
                        // into the track's format; it must not be written as a
                        // sample.
                        val write = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0 && muxerStarted
                        if (frame.capacity() < info.size) frame = ByteBuffer.allocateDirect(info.size)
                        // Copied out of the frame's own block first, the frame
                        // handed back; written only if a copy was made.
                        val copied = enc.take(event) { buffer ->
                            if (write) {
                                val buf = buffer()
                                buf.position(info.offset)
                                buf.limit(info.offset + info.size)
                                frame.clear()
                                frame.put(buf)
                                frame.flip()
                            }
                            write
                        } == true
                        if (copied) {
                            info.set(0, info.size, info.presentationTimeUs, info.flags)
                            mux.writeSampleData(muxTrack, frame, info)
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) encoderDone = true
                    }
                    else -> Unit
                }
            }

            // Natural completion only if the encoder actually drained to EOS -
            // a cancelled loop breaks with encoderDone still false.
            completed = encoderDone
            return completed
        } catch (t: Throwable) {
            Log.w(TAG, "transcode to m4a failed", t)
            return false
        } finally {
            val _ = runCatching { extractor.release() }
            val _ = runCatching { decoder?.release() }
            val _ = runCatching { encoder?.release() }
            val _ = runCatching { muxer?.stop() }
            val _ = runCatching { muxer?.release() }
            // Cancelled or failed: no whole .m4a exists, so leave none behind.
            if (!completed) { val _ = runCatching { output.delete() } }
        }
    }

    /** Decoded PCM waiting for the encoder: our own copy, from [at] on, and
     *  when its first sample starts in the recording. */
    private class Pending(val samples: ShortArray, val count: Int, val atUs: Long) {
        var at = 0
    }
}
