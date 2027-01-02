package com.jemcik.jemrec.playback

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowLog
import java.nio.ShortBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/** Where a recording's long pauses are, by sounds and gaps of known length,
 *  and what of them is gone over. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class PausesTest {

    /** [ms] of a 300 Hz tone, each side at its own level; a gap at 0. */
    private class Part(val ms: Int, val left: Int, val right: Int = left)

    private fun talk(ms: Int) = Part(ms, 8_000)
    private fun gap(ms: Int) = Part(ms, 0)

    private fun sound(vararg parts: Part): ShortArray {
        val out = ShortArray(parts.sumOf { it.ms } * PER_MS * 2)
        var at = 0
        for (part in parts) for (i in 0 until part.ms * PER_MS) {
            val wave = sin(2 * PI * 300 * i / RATE)
            out[at++] = (wave * part.left).roundToInt().toShort()
            out[at++] = (wave * part.right).roundToInt().toShort()
        }
        return out
    }

    /** What PauseFinder tells of [pcm], fed in chunks as the decoder gives
     *  them: six packets to one (OpusPackets). */
    private fun told(pcm: ShortArray, chunkMs: Int = 120): List<Stretch> {
        val told = mutableListOf<Stretch>()
        val finder = PauseFinder { from, until -> told += Stretch(from, until) }
        finder.format(RATE, 2)
        val chunk = chunkMs * PER_MS * 2
        for (from in pcm.indices step chunk) {
            finder.feed(ShortBuffer.wrap(pcm, from, minOf(chunk, pcm.size - from)).slice(), from / 2 / PER_MS * 1_000L)
        }
        finder.finish()
        return told
    }

    private fun pauses(vararg parts: Part) = Pauses().apply { for (p in told(sound(*parts))) found(p.fromMs, p.untilMs) }

    /** What is gone over of them, one after another. */
    private fun Pauses.all(): List<Stretch> = generateSequence(next(0)) { next(it.untilMs) }.toList()

    private fun near(expected: Stretch, actual: Stretch) =
        assertTrue("$expected expected, $actual", actual.fromMs in expected.fromMs - 3..expected.fromMs + 3 && actual.untilMs in expected.untilMs - 3..expected.untilMs + 3)

    /** A long pause is left a second, half at each end; one of a second as it
     *  was, and one going over would save nothing of. */
    @Test fun onlyALongPauseIsGoneOverAndASecondIsLeft() {
        val over = pauses(talk(1_000), gap(1_000), talk(1_000), gap(1_200), talk(1_000), gap(1_300), talk(1_000), gap(300_000), talk(1_000)).all()
        assertEquals("$over", 2, over.size)
        near(Stretch(5_700, 6_000), over[0])
        near(Stretch(8_000, 307_000), over[1])
    }

    @Test fun thePausesInTalkAreNotTold() {
        assertEquals(emptyList<Stretch>(), told(sound(talk(1_000), gap(300), talk(1_000), gap(499), talk(1_000))))
    }

    /** However the decoder cuts it up. */
    @Test fun aPauseIsOneThroughManyChunks() {
        val pcm = sound(talk(1_010), gap(2_005), talk(777))
        for (ms in listOf(7, 20, 120, 5_000)) {
            val told = told(pcm, ms)
            assertEquals("$ms ms at a time: $told", 1, told.size)
            near(Stretch(1_010, 3_015), told[0])
        }
    }

    /** A voice 40 dB under full scale, on one side, is somebody talking. */
    @Test fun aQuietVoiceIsNoPause() {
        assertEquals(emptyList<Stretch>(), told(sound(talk(1_000), Part(5_000, left = 0, right = 350), talk(1_000))))
        assertEquals(1, told(sound(talk(1_000), Part(5_000, left = 0, right = 320), talk(1_000))).size)
    }

    /** One side waiting while the other talks is none either. */
    @Test fun aPauseIsWhereNeitherSideTalks() {
        val told = told(sound(Part(2_000, 8_000, 0), Part(3_000, 0, 8_000), gap(4_000), talk(500)))
        assertEquals("$told", 1, told.size)
        near(Stretch(5_000, 9_000), told[0])
    }

    /** A line that hisses over the limit, or music on hold, is sound. */
    @Test fun aNoisyLineIsNoPause() {
        val noise = java.util.Random(7)
        assertEquals(emptyList<Stretch>(), told(ShortArray(5_000 * PER_MS * 2) { (noise.nextGaussian() * 300).roundToInt().toShort() }))
    }

    /** Nothing said at all, before the first word, or after the last. */
    @Test fun theStartAndTheEndAreAsAnyOther() {
        near(Stretch(500, 59_500), pauses(gap(60_000)).all().single())
        val both = pauses(gap(10_000), talk(1_000), gap(20_000)).all()
        assertEquals("$both", 2, both.size)
        near(Stretch(500, 9_500), both[0])
        near(Stretch(11_500, 30_500), both[1])
    }

    /** Mono, and another rate: a file from another app. */
    @Test fun inAnyFormat() {
        val told = mutableListOf<Stretch>()
        val finder = PauseFinder { from, until -> told += Stretch(from, until) }
        finder.format(16_000, 1)
        finder.feed(ShortBuffer.wrap(ShortArray(16_000) { 5_000 }), 0)
        finder.feed(ShortBuffer.wrap(ShortArray(48_000)), 1_000_000)
        finder.feed(ShortBuffer.wrap(ShortArray(16_000) { 5_000 }), 4_000_000)
        finder.finish()
        assertEquals("$told", 1, told.size)
        near(Stretch(1_000, 4_000), told[0])
    }

    /** Where the sound is says which: the one it is in, unless nearly through,
     *  or the next; none after the last. */
    @Test fun theNextIsTheOneItIsInOrAfterIt() {
        val pauses = Pauses().apply {
            found(1_000, 11_000)
            found(20_000, 25_000)
        }
        assertEquals(Stretch(1_500, 10_500), pauses.next(0))
        assertEquals(Stretch(1_500, 10_500), pauses.next(9_000))
        assertEquals(Stretch(20_500, 24_500), pauses.next(10_300))
        assertEquals(Stretch(20_500, 24_500), pauses.next(10_500))
        assertNull(pauses.next(24_500))
        assertNull(Pauses().next(0))
    }

    /** What going over one saves is time heard: at twice the speed a pause
     *  has to be half a second longer than what is left of it. */
    @Test fun atASpeedAPauseHasToSaveAsMuchTime() {
        val pauses = Pauses().apply { found(1_000, 2_400) }
        assertEquals(Stretch(1_500, 1_900), pauses.next(0))
        assertEquals(Stretch(1_500, 1_900), pauses.next(0, speed = 1.5f))
        assertNull(pauses.next(0, speed = 2f))
        assertEquals(Stretch(1_500, 2_000), Pauses().apply { found(1_000, 2_500) }.next(0, speed = 2f))
    }

    /** Read in the background: told as each is found, and asked to stop. */
    @Test fun aReadingFillsAsItGoesAndStops() {
        val found = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val reading = PauseReading(
            Uri.parse("file:///a.ogg"),
            read = { _, finder, goOn ->
                finder.feed(ShortBuffer.wrap(ShortArray(RATE * 2 * 5)), 0)
                finder.feed(ShortBuffer.wrap(ShortArray(2) { 9_000 }), 5_000_000)
                while (goOn()) Thread.sleep(5)
                stopped.countDown()
            },
            onFound = { found.countDown() },
        )
        assertTrue(found.await(5, TimeUnit.SECONDS))
        assertEquals(Stretch(500, 4_500), reading.pauses.next(0))
        reading.stop()
        assertTrue(stopped.await(5, TimeUnit.SECONDS))
    }

    /** One that cannot be read has none, and that is said: thrown on, it
     *  would end the app. */
    @Test fun aRecordingThatCannotBeReadHasNone() {
        val reading = PauseReading(
            Uri.parse("file:///a.ogg"),
            read = { _, _, _ -> error("no audio track") },
            onFound = { },
        )
        fun said() = ShadowLog.getLogsForTag("JemRec").map { it.msg }
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (said().none { it.startsWith("player: 0 long pauses, read in") } && System.nanoTime() < until) Thread.sleep(5)
        assertTrue("${said()}", said().any { it == "player: pauses not looked for: java.lang.IllegalStateException: no audio track" })
        assertTrue("${said()}", said().any { it.startsWith("player: 0 long pauses, read in") })
        assertNull(reading.pauses.next(0))
    }

    private companion object {
        const val RATE = 48_000
        const val PER_MS = RATE / 1_000
    }
}
