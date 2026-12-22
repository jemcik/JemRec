package com.jemcik.jemrec.answering

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** A take made into a greeting: the silence trimmed, the level evened. */
class GreetingTest {

    private val rate = Greeting.RATE

    /** [silence] s of hiss, [speech] s of a "voice" at [amplitude], [silence] s of hiss. */
    private fun take(silence: Double, speech: Double, amplitude: Double, hiss: Double = 20.0): ByteArray {
        val quiet = (silence * rate).toInt()
        val loud = (speech * rate).toInt()
        val samples = ShortArray(quiet * 2 + loud) { i ->
            val inSpeech = i in quiet until quiet + loud
            val v = if (inSpeech) amplitude * sin(2 * PI * 220 * i / rate) else hiss * sin(2 * PI * 50 * i / rate)
            v.toInt().toShort()
        }
        return Greeting.toBytes(samples)
    }

    private fun rmsDb(pcm: ByteArray): Double {
        val s = Greeting.toShorts(pcm)
        return Greeting.db(sqrt(s.sumOf { it.toDouble() * it } / s.size))
    }

    @Test fun silenceAtBothEndsIsTrimmed() {
        val result = Greeting.process(take(silence = 2.0, speech = 3.0, amplitude = 3_000.0))
        assertTrue(result is Greeting.Take.Usable)
        val seconds = (result as Greeting.Take.Usable).seconds
        // Three seconds of speech, with a short lead and tail - not seven.
        assertTrue("$seconds", seconds in 3.0..3.6)
    }

    @Test fun aQuietTakeIsBroughtUpToSpeechLevel() {
        val result = Greeting.process(take(silence = 0.5, speech = 3.0, amplitude = 500.0)) as Greeting.Take.Usable
        assertTrue(rmsDb(result.pcm) > -24)
    }

    @Test fun aLoudTakeIsBroughtDownAndNeverClips() {
        val result = Greeting.process(take(silence = 0.5, speech = 3.0, amplitude = 30_000.0)) as Greeting.Take.Usable
        val peak = Greeting.toShorts(result.pcm).maxOf { abs(it.toInt()) }
        assertTrue("peak $peak", peak <= 32768 * 0.71 + 1)
    }

    @Test fun nothingSaidIsSilent() {
        assertEquals(Greeting.Take.Silent, Greeting.process(take(silence = 2.0, speech = 0.0, amplitude = 0.0)))
        assertEquals(Greeting.Take.Silent, Greeting.process(ByteArray(10)))
    }

    /** A rustle 13 dB over a quiet room is still not a voice: under -50 dBFS
     *  nothing is, however quiet the room. */
    @Test fun aRustleInAQuietRoomIsSilent() {
        assertEquals(Greeting.Take.Silent, Greeting.process(take(silence = 2.0, speech = 0.6, amplitude = 90.0)))
    }

    @Test fun aCoughIsTooShort() {
        assertEquals(Greeting.Take.TooShort, Greeting.process(take(silence = 1.0, speech = 0.2, amplitude = 5_000.0)))
    }

    // A file's sound (discussions #146 and #187): trimmed of silence alone.

    /** [seconds] of a chord at a steady level [amplitude], faded in and out
     *  over [fade] s. */
    private fun music(seconds: Double, amplitude: Double, fade: Double = 0.0): ShortArray {
        val n = (seconds * rate).toInt()
        val ramp = (fade * rate).toInt()
        return ShortArray(n) { i ->
            val gain = if (ramp == 0) 1.0 else minOf(1.0, i.toDouble() / ramp, (n - i).toDouble() / ramp)
            val chord = sin(2 * PI * 262 * i / rate) + sin(2 * PI * 330 * i / rate) + sin(2 * PI * 392 * i / rate)
            (amplitude * gain * chord / 3).toInt().toShort()
        }
    }

    private fun silence(seconds: Double) = ShortArray((seconds * rate).toInt())

    private fun ofFile(samples: ShortArray) = Greeting.ofFile(samples) as Greeting.Take.Usable

    /** A take's rule takes music for the room: nothing 10 dB over its own
     *  quietest part. */
    @Test fun musicAtASteadyLevelIsAGreeting() {
        val music = music(5.0, 6_000.0)
        assertEquals(5.0, ofFile(music).seconds, 0.03)
        assertEquals(Greeting.Take.Silent, Greeting.process(Greeting.toBytes(music)))
    }

    @Test fun aFadeInAndOutIsKept() {
        // Under -50 dBFS for its first and last few hundredths of a second.
        assertEquals(8.0, ofFile(music(8.0, 6_000.0, fade = 2.0)).seconds, 0.05)
    }

    @Test fun speechOverSoftMusicKeepsTheMusicBeforeIt() {
        val soft = music(9.0, 500.0)
        val speech = ShortArray(soft.size) { i ->
            val said = i in 2 * rate until 7 * rate
            (soft[i] + if (said) 6_000 * sin(2 * PI * 220 * i / rate) else 0.0).toInt().toShort()
        }
        assertEquals(9.0, ofFile(speech).seconds, 0.03)
    }

    @Test fun aFilesSilentEndsAreTrimmed() {
        val sound = silence(3.0) + music(4.0, 6_000.0) + silence(5.0)
        assertEquals(4.45, ofFile(sound).seconds, 0.05)
    }

    @Test fun aFilesLevelIsEvenedAndNeverClips() {
        assertEquals(-20.0, rmsDb(ofFile(music(3.0, 1_500.0)).pcm), 0.5)
        val peak = Greeting.toShorts(ofFile(music(3.0, 32_000.0)).pcm).maxOf { abs(it.toInt()) }
        assertTrue("peak $peak", peak <= 32768 * 0.71 + 1)
    }

    @Test fun aFileWithNothingToHearIsSilent() {
        assertEquals(Greeting.Take.Silent, Greeting.ofFile(silence(5.0)))
        assertEquals(Greeting.Take.Silent, Greeting.ofFile(ShortArray(0)))
        // -60 dBFS: hiss, not a greeting.
        assertEquals(Greeting.Take.Silent, Greeting.ofFile(music(5.0, 60.0)))
    }

    @Test fun aClickOfAFileIsTooShort() {
        assertEquals(Greeting.Take.TooShort, Greeting.ofFile(silence(1.0) + music(0.2, 6_000.0) + silence(1.0)))
    }

    /** Thirty seconds, and the little an MP3's encoder adds; what is trimmed
     *  does not count. The recorder takes no more than this (its
     *  Greeting.MAX_BYTES). */
    @Test fun thirtySecondsIsTheMost() {
        assertEquals(30.0, ofFile(music(30.0, 6_000.0)).seconds, 0.03)
        assertTrue(ofFile(music(30.4, 6_000.0)).pcm.size <= 30 * 1_000 * rate / 1_000 * 2 + rate)
        assertEquals(29.0, ofFile(silence(10.0) + music(28.55, 6_000.0) + silence(10.0)).seconds, 0.05)
        assertEquals(Greeting.Take.TooLong, Greeting.ofFile(music(30.6, 6_000.0)))
    }

    @Test fun bytesAndSamplesRoundTrip() {
        val samples = shortArrayOf(0, 1, -1, Short.MAX_VALUE, Short.MIN_VALUE, 1234)
        assertTrue(samples.contentEquals(Greeting.toShorts(Greeting.toBytes(samples))))
    }
}
