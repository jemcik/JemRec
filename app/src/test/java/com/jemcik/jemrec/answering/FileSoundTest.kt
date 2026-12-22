package com.jemcik.jemrec.answering

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** An audio file's sound made one channel at 48 kHz: its length, its pitch,
 *  its level, and nothing else in it. */
class FileSoundTest {

    private val rate = 48_000

    private fun tone(rate: Int, hz: Double, seconds: Double, amplitude: Double = 10_000.0) =
        ShortArray((rate * seconds).toInt()) { (amplitude * sin(2 * PI * hz * it / rate)).toInt().toShort() }

    private fun sound(rate: Int, channels: Int, vararg chunks: ShortArray) = FileSound(48_000, 60).apply {
        format(rate, channels)
        chunks.forEach { take(ShortBuffer.wrap(it)) }
    }

    /** How strong [hz] is in [s], as an amplitude (Goertzel's sum). */
    private fun amplitude(s: ShortArray, hz: Double): Double {
        var re = 0.0
        var im = 0.0
        for (i in s.indices) {
            re += s[i] * cos(2 * PI * hz * i / rate)
            im += s[i] * sin(2 * PI * hz * i / rate)
        }
        return 2 * sqrt(re * re + im * im) / s.size
    }

    private fun rms(s: ShortArray) = sqrt(s.sumOf { it.toDouble() * it } / s.size)

    /** The middle, whole tenths of a second of it: away from the filter's run
     *  in and out, and a whole number of turns for every tone here. */
    private fun ShortArray.middle() = copyOfRange(rate / 10, rate / 10 + (size - rate / 5) / (rate / 10) * (rate / 10))

    /** Every rate a file is likely to be at: the tone keeps its pitch and its
     *  level, for as long as it was, and 50 dB of nothing else beside it. */
    @Test fun aToneKeepsItsPitchLevelAndLengthFromEveryRate() {
        for (from in listOf(8_000, 11_025, 12_000, 16_000, 22_050, 24_000, 32_000, 44_100, 48_000, 88_200, 96_000, 192_000)) {
            val out = sound(from, 1, tone(from, 1_000.0, 2.0)).samples()
            assertEquals("$from: length", 2.0 * rate, out.size.toDouble(), 1.0)
            val middle = out.middle()
            val kept = amplitude(middle, 1_000.0)
            assertEquals("$from: level", 10_000.0, kept, 50.0)
            val other = sqrt((rms(middle).let { it * it } - kept * kept / 2).coerceAtLeast(0.0))
            assertTrue("$from: ${20 * log10(other / rms(middle))} dB beside the tone", other < rms(middle) * 0.00316)
        }
    }

    /** What the new rate cannot carry is taken out, not folded back: 30 kHz
     *  of a 96 kHz file would come out as 18 kHz. */
    @Test fun aSoundAboveTheNewRatesLimitIsTakenOut() {
        val out = sound(96_000, 1, tone(96_000, 30_000.0, 1.0)).samples()
        assertTrue("${rms(out.middle())}", rms(out.middle()) < 10_000 / sqrt(2.0) / 1_000)
    }

    /** A telephone file's sound is all there, and no mirror of it above. */
    @Test fun aTelephonesTopIsKeptAndNotMirrored() {
        val middle = sound(8_000, 1, tone(8_000, 3_000.0, 1.0)).samples().middle()
        assertEquals(10_000.0, amplitude(middle, 3_000.0), 100.0)
        assertTrue("${amplitude(middle, 5_000.0)}", amplitude(middle, 5_000.0) < 20)
    }

    @Test fun aRateOfItsOwnIsLeftAsItIs() {
        val tone = tone(48_000, 440.0, 0.5)
        assertArrayEquals(tone, sound(48_000, 1, tone).samples())
    }

    /** Stereo read as mono would play it at half the speed. */
    @Test fun channelsAreAveragedFrameByFrame() {
        assertArrayEquals(shortArrayOf(200, -200), sound(48_000, 2, shortArrayOf(100, 300, -100, -300)).samples())
        assertArrayEquals(
            shortArrayOf(200),
            sound(48_000, 6, shortArrayOf(1_200, 0, 0, 0, 0, 0)).samples(),
        )
        // Both loud at once: no overflow.
        assertArrayEquals(
            shortArrayOf(Short.MAX_VALUE),
            sound(48_000, 2, shortArrayOf(Short.MAX_VALUE, Short.MAX_VALUE)).samples(),
        )
    }

    @Test fun chunksOfAnySizeAreOneSound() {
        val tone = tone(44_100, 1_000.0, 1.0)
        val whole = sound(44_100, 1, tone).samples()
        val pieces = tone.toList().chunked(1_234).map { it.toShortArray() }.toTypedArray()
        assertArrayEquals(whole, sound(44_100, 1, *pieces).samples())
    }

    /** A full-scale file made louder by the filter's ripple stops at full
     *  scale: it would have come out the other way up. */
    @Test fun aFullScaleSoundIsNotTurnedOver() {
        val square = ShortArray(44_100) { if (it / 50 % 2 == 0) Short.MAX_VALUE else Short.MIN_VALUE }
        val out = sound(44_100, 1, square).samples()
        for (i in 200 until out.size - 200) {
            // Away from its edges, the side it was on.
            val at = i * 44_100L / 48_000
            if (at % 50 in 10..40) assertEquals("at $i", at / 50 % 2 == 0L, out[i] > 0)
        }
    }

    @Test fun pastItsLongestNoMoreIsTaken() {
        val sound = FileSound(48_000, 2).apply { format(8_000, 1) }
        assertTrue(sound.take(ShortBuffer.wrap(ShortArray(16_000))))
        assertFalse(sound.tooLong)
        assertFalse(sound.take(ShortBuffer.wrap(ShortArray(1))))
        assertTrue(sound.tooLong)
    }

    /** HE-AAC: the file says 22.05 kHz, its decoder 44.1 before any sound. */
    @Test fun aDecodersOwnFormatCountsBeforeItsFirstSound() {
        val sound = FileSound(48_000, 60).apply {
            format(22_050, 1)
            format(44_100, 2)
            take(ShortBuffer.wrap(ShortArray(88_200)))
        }
        assertEquals(48_000, sound.samples().size)
    }

    @Test fun aRateThatChangesPartWayIsRefused() {
        val sound = sound(44_100, 1, ShortArray(100))
        assertThrows(IllegalStateException::class.java) { sound.format(48_000, 1) }
        // Said again, or another number of channels: nothing changes speed.
        sound.format(44_100, 2)
    }

    @Test fun aRateNoSoundIsAtIsRefused() {
        for ((rate, channels) in listOf(0 to 1, 1_000 to 1, 384_000 to 2, 48_000 to 0)) {
            assertThrows("$rate, $channels", IllegalArgumentException::class.java) {
                FileSound(48_000, 60).format(rate, channels)
            }
        }
    }

    @Test fun nothingTakenIsNoSound() {
        assertEquals(0, sound(44_100, 1).samples().size)
        assertTrue(abs(sound(44_100, 1, ShortArray(1)).samples().size - 1) <= 1)
    }
}
