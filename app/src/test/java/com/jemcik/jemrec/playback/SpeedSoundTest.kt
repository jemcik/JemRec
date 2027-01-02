package com.jemcik.jemrec.playback

import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.google.common.collect.ImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A speed by the sound itself: words and pauses of known length put through
 * Media3's own speed change as its audio sink runs it, and what comes out
 * measured - each word there from its start, at its own pitch, and the place
 * in the recording it is said to be. An AntennaPod user lost the first words
 * after a pause at twice the speed (#7574).
 */
class SpeedSoundTest {

    /** [ms] of a tone of [hz], or of none. */
    private class Part(val ms: Int, val hz: Int)

    private fun sound(vararg parts: Part): ShortArray {
        val out = ShortArray(parts.sumOf { it.ms } * PER_MS * 2)
        var at = 0
        for (part in parts) for (i in 0 until part.ms * PER_MS) {
            val sample = (sin(2 * PI * part.hz * i / RATE) * 8_000).roundToInt().toShort()
            repeat(2) { out[at++] = sample }
        }
        return out
    }

    /** What came out, both channels by turns. */
    private class Heard(private val pcm: ShortArray, private val chain: DefaultAudioSink.DefaultAudioProcessorChain) {
        val ms: Int get() = pcm.size / 2 / PER_MS

        /** The place in the recording of the sound [ms] in. */
        fun placeOf(ms: Int): Int = (chain.getMediaDuration(ms * 1_000L) / 1_000).toInt()

        private fun loud(ms: Int): Boolean =
            (ms * PER_MS * 2 until (ms + 1) * PER_MS * 2).any { abs(pcm[it].toInt()) > 1_000 }

        /** Each stretch of sound, in ms, gaps under 20 ms in it. */
        fun words(): List<IntRange> {
            val found = mutableListOf<IntRange>()
            for (at in 0 until ms) if (loud(at)) {
                val last = found.lastOrNull()
                if (last != null && at - last.last <= 20) found[found.size - 1] = last.first..at else found += at..at
            }
            return found
        }

        /** The pitch of what is between [from] and [to] ms, by its zero crossings. */
        fun hz(from: Int, to: Int): Double {
            var ups = 0
            for (i in from * PER_MS until to * PER_MS - 1) if (pcm[i * 2] < 0 && pcm[i * 2 + 2] >= 0) ups++
            return ups * 1_000.0 / (to - from)
        }
    }

    /** [pcm] at [speed], 20 ms at a time, as DefaultAudioSink runs its
     *  processors (1.11.1, processBuffers and drainToEndOfStream). */
    private fun play(pcm: ShortArray, speed: Float): Heard {
        val chain = DefaultAudioSink.DefaultAudioProcessorChain()
        val line = AudioProcessingPipeline(ImmutableList.copyOf(chain.audioProcessors))
        line.configure(AudioProcessor.AudioFormat(RATE, 2, C.ENCODING_PCM_16BIT))
        chain.applyPlaybackParameters(PlaybackParameters(speed))
        line.flush(AudioProcessor.StreamMetadata.DEFAULT)
        // At 1x nothing touches the sound.
        assertEquals(speed != 1f, line.isOperational)
        if (!line.isOperational) return Heard(pcm, chain)

        val out = ArrayList<Short>()
        fun take(): Boolean {
            val given = line.output
            if (!given.hasRemaining()) return false
            val samples = given.order(ByteOrder.nativeOrder()).asShortBuffer()
            while (samples.hasRemaining()) out += samples.get()
            given.position(given.limit())
            return true
        }
        for (from in pcm.indices step PACKET) {
            val some = ByteBuffer.allocateDirect(minOf(PACKET, pcm.size - from) * 2).order(ByteOrder.nativeOrder())
            for (i in from until minOf(from + PACKET, pcm.size)) some.putShort(pcm[i])
            some.flip()
            while (some.hasRemaining()) {
                line.queueInput(some)
                do { val more = take() } while (more)
            }
        }
        line.queueEndOfStream()
        var idle = 0
        while (!line.isEnded && idle < 100) if (!take()) idle++
        assertTrue("it came to its end", line.isEnded)
        return Heard(out.toShortArray(), chain)
    }

    private fun near(what: String, expected: Int, actual: Int) =
        assertTrue("$what: $expected expected, $actual", abs(expected - actual) <= 30)

    /** Each word starts with 60 ms of a tone of its own here, so a lost start
     *  is a missing one. */
    @Test fun atEverySpeedNoWordLosesItsStartOrItsPitch() {
        val pcm = sound(Part(500, 300), Part(3_000, 0), Part(60, 1_200), Part(940, 300), Part(300, 0), Part(60, 1_200), Part(940, 300), Part(500, 0))
        for (speed in PlaySpeed.entries.map { it.times }) {
            val heard = play(pcm, speed)
            near("$speed: in all", (6_300 / speed).roundToInt(), heard.ms)
            val words = heard.words()
            assertEquals("$speed: $words", 3, words.size)
            for ((word, at) in words.drop(1).zip(listOf(3_500, 4_800))) {
                near("$speed: the word at $at", (at / speed).roundToInt(), word.first)
                near("$speed: its place", at, heard.placeOf(word.first))
                val start = (60 / speed).roundToInt()
                assertTrue("$speed: its start, ${heard.hz(word.first, word.first + start)} Hz", heard.hz(word.first, word.first + start) > 800)
                val pitch = heard.hz(word.first + start + 50, word.last - 50)
                assertTrue("$speed: its pitch, $pitch Hz", pitch in 285.0..315.0)
            }
        }
    }

    private companion object {
        const val RATE = 48_000
        const val PER_MS = RATE / 1_000

        /** A packet of 20 ms, in samples of both channels. */
        const val PACKET = 20 * PER_MS * 2
    }
}
