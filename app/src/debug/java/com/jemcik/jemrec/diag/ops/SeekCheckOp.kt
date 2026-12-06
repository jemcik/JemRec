package com.jemcik.jemrec.diag.ops

import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import com.jemcik.jemrec.audio.OpusOggWriter
import com.jemcik.jemrec.audio.PcmDecoder
import com.jemcik.jemrec.playback.Output
import com.jemcik.jemrec.playback.RecordingPlayer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

// Where the sound after a seek begins, against where it was sent: the
// release check seek_preroll (tools/emulator_checks.py). Android's Opus
// decoder drops its 80 ms pre-roll after every flush, and Media3 feeds it from
// the target's own packet, so until 1.4 the sound began up to 93 ms after the
// target (the 12 and 17 emulators, 2026-11-20); OpusPreRoll sends the player
// 90 ms early once its decoder has decoded: the 80 ms and 10 more, as its
// drop ended up to 7 ms past the target (OpusPreRoll.PAST_MS).
//
// Twenty seconds of noise - a different sample every time, so a match is
// found in one place only - encoded by Android's Opus encoder and written by
// JemRec's own OpusOggWriter, as a recording is; decoded straight through
// (PcmDecoder) for the reference; then played by RecordingPlayer itself, a
// tee after its processors (until 1.14 by a player of the check's own, built
// as RecordingPlayer built its own: 1.4's review round 2, #11), and sent as
// the app sends it: seeks while it plays; seeks while it is paused and then
// played; opened at a place, as a reopen is (SessionPlayer.reopen); seeks to
// the start and into its first 90 ms, where no pre-roll can be sent (a
// replay); and a seek moments after opening, at six delays, where the
// decoder comes up (1.4's review round 1, #1). Where each seek's sound begins
// is found by matching 50 ms of it from 20 ms in against the reference,
// within 150 ms either way of its target: past its first packet, which a
// fresh decoder decodes with no pre-roll, so not quite as a straight decode
// does - the first reopen in the first run, on a packet's start, matched
// 0.85-0.87 from its first sample (the 12 and 17 emulators, 2026-11-20).
// That first match is said too, as r0. RecordingPlayer's own rules are
// unit-tested (RecordingPlayerTest).
//   --es op seekcheck
// Out: one line per seek, "seek <way> <target ms> skip <ms> r <match> r0
// <first 50 ms' match>", and "seekcheck: done" - or what went wrong.
@OptIn(UnstableApi::class)
internal object SeekCheckOp : DiagOp {
    private const val RATE = 48_000
    private const val SECONDS = 20
    private val PLAYING = listOf(2_000L, 4_010L, 6_015L, 8_019L, 10_007L, 12_345L)
    private val PAUSED = listOf(14_000L, 15_013L, 16_505L)
    private val REOPENED = listOf(0L, 3_000L, 7_013L, 11_519L)
    private val START = listOf(0L, 40L)

    /** How long after the open each "soon" seek is sent, and where to. */
    private val SOON = listOf(0L, 40L, 80L, 120L, 160L, 200L).zip(listOf(5_000L, 6_007L, 7_011L, 8_013L, 9_017L, 10_019L))

    override suspend fun run(appContext: Context, intent: Intent) {
        val file = File(appContext.cacheDir, "seekcheck.ogg")
        encodeNoise(file)
        val reference = decodeLeft(appContext, Uri.fromFile(file))
        val lines = StringBuilder("file ${file.length()} bytes, reference ${reference.size} frames\n")
        val match = Matcher(reference)
        Probe(appContext, Uri.fromFile(file)).use { probe ->
            probe.start()
            for (target in PLAYING) {
                val segment = probe.seek(target)
                Thread.sleep(700)
                lines.append(match.line("playing", target, probe.after(segment))).append('\n')
            }
            for (target in PAUSED) {
                probe.pause()
                Thread.sleep(200)
                val segment = probe.seek(target)
                Thread.sleep(300)
                probe.play()
                Thread.sleep(600)
                lines.append(match.line("paused", target, probe.after(segment))).append('\n')
            }
        }
        for (target in REOPENED) {
            Probe(appContext, Uri.fromFile(file), fromMs = target).use { probe ->
                probe.play()
                Thread.sleep(900)
                lines.append(match.line("reopened", target, probe.after(0))).append('\n')
            }
        }
        Probe(appContext, Uri.fromFile(file)).use { probe ->
            probe.start()
            for (target in START) {
                val segment = probe.seek(target)
                Thread.sleep(700)
                lines.append(match.line("start", target, probe.after(segment))).append('\n')
                // On into the file again, its decoder well past the start.
                probe.seek(4_000)
                Thread.sleep(500)
            }
        }
        for ((delay, target) in SOON) {
            Probe(appContext, Uri.fromFile(file)).use { probe ->
                probe.play()
                Thread.sleep(delay)
                val segment = probe.seek(target)
                Thread.sleep(900)
                lines.append(match.line("soon$delay", target, probe.after(segment))).append('\n')
            }
        }
        report(appContext, "seekcheck", lines.append("seekcheck: done").toString())
    }

    /** [SECONDS] of stereo noise through Android's Opus encoder (64 kbps, 20 ms
     *  packets), written by OpusOggWriter. */
    private fun encodeNoise(file: File) {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, RATE, 2).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 960 * 4)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        val random = java.util.Random(SystemClock.elapsedRealtimeNanos())
        val head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
            .put("OpusHead".toByteArray()).put(1).put(2).putShort(312).putInt(RATE).putShort(0).put(0).array()
        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            FileOutputStream(file).use { out ->
                val writer = OpusOggWriter(out.fd, head)
                val info = MediaCodec.BufferInfo()
                val frames = SECONDS * RATE
                val noise = ShortArray(960 * 2)
                var fed = 0
                var inputDone = false
                var outputDone = false
                while (!outputDone) {
                    if (!inputDone) {
                        val index = encoder.dequeueInputBuffer(10_000)
                        if (index >= 0) {
                            val chunk = minOf(960, frames - fed)
                            if (chunk <= 0) {
                                encoder.queueInputBuffer(index, 0, 0, fed * 1_000_000L / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                // Drawn first, then put in one copy: the encoder's
                                // buffer held for that alone (audio/CodecBuffers.kt).
                                repeat(chunk * 2) { noise[it] = (random.nextGaussian() * 4_000).toInt().coerceIn(-32_000, 32_000).toShort() }
                                checkNotNull(encoder.getInputBuffer(index)).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(noise, 0, chunk * 2)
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

    /** The left channel, decoded straight through from the start. */
    private fun decodeLeft(context: Context, uri: Uri): DoubleArray {
        val out = DoubleArray((SECONDS + 1) * RATE)
        var size = 0
        var channels = 2
        PcmDecoder.decode(
            context, uri,
            onFormat = { _, c -> channels = c },
            onPcm = { pcm, _ ->
                var i = 0
                while (pcm.hasRemaining()) {
                    val sample = pcm.get()
                    if (i++ % channels == 0 && size < out.size) out[size++] = sample.toDouble()
                }
                true
            },
        )
        return out.copyOf(size)
    }

    /** Normalised correlation of a seek's first 50 ms against the reference. */
    private class Matcher(private val reference: DoubleArray) {
        private val n = 2_400
        private val sums = DoubleArray(reference.size + 1).also { for (i in reference.indices) it[i + 1] = it[i] + reference[i] }
        private val squares = DoubleArray(reference.size + 1).also { for (i in reference.indices) it[i + 1] = it[i] + reference[i] * reference[i] }

        fun line(way: String, targetMs: Long, after: Pair<DoubleArray?, String>): String = line(way, targetMs, after.first) + " segments " + after.second

        fun line(way: String, targetMs: Long, left: DoubleArray?): String {
            if (left == null) return "seek $way $targetMs no sound"
            val lead = left.indexOfFirst { it != 0.0 }.takeIf { it >= 0 } ?: return "seek $way $targetMs no sound"
            if (left.size - lead < IN + n) return "seek $way $targetMs too little sound (${left.size - lead} frames)"
            val target = (targetMs * RATE / 1000).toInt()
            val (at, r) = find(left, lead + IN, target + IN)
            val (_, r0) = find(left, lead, target)
            return "seek $way $targetMs skip ${"%.1f".format((at - IN - target) * 1000.0 / RATE)} " +
                "r ${"%.3f".format(r)} r0 ${"%.3f".format(r0)}"
        }

        /** Where [n] frames of [left] from [from] match the reference best,
         *  near [around]; and how well. */
        private fun find(left: DoubleArray, from: Int, around: Int): Pair<Int, Double> {
            val head = DoubleArray(n) { left[from + it] }
            val mean = head.average()
            for (i in head.indices) head[i] -= mean
            val norm = sqrt(head.sumOf { it * it })
            var best = -2.0
            var at = -1
            val first = maxOf(0, around - 7_200)
            val until = minOf(reference.size - n, around + 7_200)
            for (o in first until until) {
                var dot = 0.0
                for (i in 0 until n) dot += head[i] * reference[o + i]
                val sum = sums[o + n] - sums[o]
                val energy = squares[o + n] - squares[o] - sum * sum / n
                val r = dot / (norm * sqrt(maxOf(energy, 1e-9)))
                if (r > best) {
                    best = r
                    at = o
                }
            }
            return at to best
        }

        companion object {
            /** Twenty ms - a packet - into the sound before matching. */
            const val IN = 960
        }
    }

    /** RecordingPlayer, a tee after its processors, on a thread of its
     *  own, opened at [fromMs]. */
    private class Probe(context: Context, uri: Uri, fromMs: Long = 0) : AutoCloseable {
        private val lock = Any()
        private val segments = mutableListOf<ByteArrayOutputStream>()
        private val thread = HandlerThread("seekcheck").apply { start() }
        private val handler = Handler(thread.looper)

        private val player: RecordingPlayer = on {
            RecordingPlayer(context).apply {
                tee = TeeAudioProcessor(object : TeeAudioProcessor.AudioBufferSink {
                    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
                        synchronized(lock) { segments += ByteArrayOutputStream() }
                    }

                    override fun handleBuffer(buffer: ByteBuffer) {
                        val bytes = ByteArray(buffer.remaining())
                        buffer.duplicate().get(bytes)
                        synchronized(lock) { (segments.lastOrNull() ?: ByteArrayOutputStream().also { segments += it }).write(bytes) }
                    }
                })
                // Each side in its own ear: the left channel as recorded,
                // to match against the left of the straight decode.
                check(open(uri, Output.SPEAKER, bothEars = false, onChanged = {}, onFinished = {}, onFailed = {}, fromMs = fromMs.toInt())) {
                    "the player did not open"
                }
            }
        }

        private fun <T> on(block: () -> T): T {
            var result: Result<T>? = null
            val done = CountDownLatch(1)
            handler.post {
                result = runCatching(block)
                done.countDown()
            }
            check(done.await(10, TimeUnit.SECONDS)) { "the player's thread did not answer" }
            return result!!.getOrThrow()
        }

        /** Played from the start, and on long enough to be well under way. */
        fun start() {
            play()
            val began = SystemClock.elapsedRealtime()
            while (on { player.positionMs } < 300 && SystemClock.elapsedRealtime() - began < 10_000) Thread.sleep(50)
            Thread.sleep(1_200)
        }

        fun play() = on { check(player.start()) { "the player would not start" } }

        fun pause() = on { player.pause() }

        /** Sent to [targetMs] as the app sends it; the segments that were
         *  before it, for [after]. */
        fun seek(targetMs: Long): Int {
            val before = synchronized(lock) { segments.size }
            on { player.seekTo(targetMs.toInt()) }
            return before
        }

        /** The left channel of the longest segment begun since [before]: what
         *  the sink was given after the seek's flush; and the frames in each
         *  segment since, in turn - a fresh decoder may make the sink start
         *  another (said, to tell a split from a late start). */
        fun after(before: Int): Pair<DoubleArray?, String> {
            val since = synchronized(lock) { segments.drop(before).map { it.toByteArray() } }
            val sizes = since.joinToString(",") { (it.size / 4).toString() }
            val bytes = since.maxByOrNull { it.size } ?: return null to sizes
            val samples = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            return DoubleArray(samples.remaining() / 2) { samples.get(it * 2).toDouble() } to sizes
        }

        override fun close() {
            val _ = runCatching { on { player.close() } }
            thread.quitSafely()
        }
    }
}
