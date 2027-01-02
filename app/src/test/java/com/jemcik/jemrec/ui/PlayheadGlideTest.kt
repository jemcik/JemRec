package com.jemcik.jemrec.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the playhead is drawn from where the sound is, every frame (see
 *  PlayheadGlide): with the sound, never a small step back, and not pulled
 *  back by readings from before a seek landed. */
class PlayheadGlideTest {

    private val long = 252_000

    /** Frames every 16 ms from [from] to [to], the sound at each being at
     *  [sound] (ms from the start of the run to where the sound is). */
    private fun frames(glide: PlayheadGlide, from: Long, to: Long, sound: (Long) -> Int): List<Float> =
        (from..to step 16).map { t -> glide.frame(t, sound(t), long) }

    private fun neverBack(heads: List<Float>) =
        heads.zipWithNext().all { (a, b) -> b >= a }

    @Test fun itIsWhereTheSoundIs() {
        val glide = PlayheadGlide(10_000)
        val heads = frames(glide, 0, 5_000) { t -> 10_000 + t.toInt() }
        assertEquals((0L..5_000L step 16).map { 10_000f + it }, heads)
    }

    @Test fun atAnotherSpeedItGoesAsFastAsTheSound() {
        for (speed in listOf(0.75f, 1.25f, 1.5f, 2f)) {
            val glide = PlayheadGlide(10_000)
            val heads = (0L..5_000L step 16).map { t -> glide.frame(t, 10_000 + (t * speed).toInt(), long, speed) }
            heads.forEachIndexed { i, head -> assertEquals("$speed, frame $i", 10_000 + i * 16 * speed, head, 1.5f) }
        }
    }

    @Test fun atTwiceTheSpeedACorrectionIsStillMadeUpATenthFaster() {
        // The sound 180 ms late on its way out: 360 ms of the recording.
        val glide = PlayheadGlide(0)
        val heads = (0L..6_000L step 16).map { t -> glide.frame(t, 2 * t.toInt() + if (t >= 1_008) 360 else 0, long, 2f) }
        val steps = heads.zipWithNext { a, b -> b - a }
        assertTrue("${steps.max()}", steps.all { it <= 32 * PlayheadGlide.FASTER + 0.01f })
        assertTrue(neverBack(heads))
        assertEquals(2 * 5_984f + 360, heads[5_984 / 16], 0f)
    }

    @Test fun aLongPauseIsGoneOver() {
        val glide = PlayheadGlide(0)
        val heads = frames(glide, 0, 2_000) { t -> t.toInt() + if (t >= 1_008) 29_000 else 0 }
        assertEquals(992f, heads[992 / 16], 0f)
        assertEquals(30_008f, heads[1_008 / 16], 0f)
        assertEquals(31_000f, heads.last(), 0f)
    }

    @Test fun beforeTheSoundStartsItStays() {
        // The Honor with an earbud, 2026-11-17: the sound started 672 ms
        // after Play, and the player said 0 until then.
        val glide = PlayheadGlide(0)
        val heads = frames(glide, 0, 2_000) { t -> maxOf(0, (t - 672).toInt()) }
        assertTrue(heads.takeWhile { it == 0f }.size >= 672 / 16)
        assertTrue(neverBack(heads))
        assertEquals(2_000f - 672, heads.last(), 16f)
    }

    @Test fun aLittleBehindItWaitsRatherThanStepBack() {
        val glide = PlayheadGlide(0)
        frames(glide, 0, 1_000) { t -> t.toInt() }
        // The clock takes over 30 ms behind ExoPlayer's own word: drawn at
        // 992, the head waits there for it.
        val heads = frames(glide, 1_016, 1_200) { t -> t.toInt() - 30 }
        assertTrue(neverBack(heads))
        assertEquals(992f, heads.first(), 0f)
        assertEquals(1_162f, heads.last(), 0f)
    }

    @Test fun aSeekMadeElsewhereIsFollowed() {
        val glide = PlayheadGlide(30_000)
        frames(glide, 0, 900) { t -> 30_000 + t.toInt() }
        val heads = frames(glide, 916, 1_500) { t -> 2_000 + (t - 900).toInt() }
        assertEquals(2_016f, heads.first(), 0f)
        assertEquals(2_592f, heads.last(), 0f)
    }

    @Test fun aTapGoesThereAndReadingsFromBeforeItLandedDoNotPullItBack() {
        val glide = PlayheadGlide(10_000)
        frames(glide, 0, 896) { t -> 10_000 + t.toInt() }
        glide.soughtTo(10_400)
        assertEquals(10_400f, glide.head, 0f)
        // The player still where it was for three frames, then there, the
        // sound starting 100 ms on.
        val heads = frames(glide, 912, 2_000) { t ->
            when {
                t < 960 -> 10_000 + t.toInt()
                t < 1_060 -> 10_400
                else -> 10_400 + (t - 1_060).toInt()
            }
        }
        assertTrue(heads.all { it >= 10_400f })
        assertTrue(neverBack(heads))
        assertEquals(10_400f + 2_000 - 1_060, heads.last(), 16f)
    }

    @Test fun aSeekThatNeverLandsIsLetGoAfterASecond() {
        val glide = PlayheadGlide(10_000)
        glide.soughtTo(200_000)
        val heads = frames(glide, 0, 2_000) { t -> 10_000 + t.toInt() }
        assertTrue(heads.takeWhile { it == 200_000f }.size >= PlayheadGlide.STALE_MS / 16)
        assertEquals(12_000f, heads.last(), 0f)
    }

    @Test fun placedAwayFromASeekTheSeekIsOver() {
        // Tapped just before the end: the recording finished, went back to
        // 0:00, and played again from there.
        val glide = PlayheadGlide(10_000)
        glide.soughtTo(251_900)
        glide.place(0)
        val heads = frames(glide, 0, 500) { t -> t.toInt() }
        assertEquals(500f, heads.last(), 16f)
    }

    @Test fun playedFromWhereItWasPlacedItGoesWhereverTheSoundGoes() {
        // Paused, a place inside a long pause tapped, then Play: the player
        // goes over the pause before the first frame (Skip silence).
        val glide = PlayheadGlide(10_000)
        glide.soughtTo(100_000)
        glide.place(100_000)
        val heads = frames(glide, 0, 500) { t -> 200_000 + t.toInt() }
        assertEquals(200_000f, heads.first(), 0f)
        assertEquals(200_500f, heads.last(), 16f)
    }

    @Test fun pausedThenPlayedItGoesOnFromThePause() {
        val glide = PlayheadGlide(0)
        frames(glide, 0, 2_000) { t -> t.toInt() }
        // Paused where the clock had the sound; played again, the player
        // says a little further on and waits for the sound.
        glide.place(2_005)
        val heads = frames(glide, 5_000, 6_000) { t -> 2_015 + maxOf(0, (t - 5_300).toInt()) }
        assertTrue(neverBack(heads))
        // The 10 ms made up in a frame, not jumped.
        assertEquals(listOf(2_005f, 2_015f), heads.take(2))
    }

    @Test fun aCorrectionAheadIsMadeUpATenthFaster() {
        // The earbud, 2026-11-17: Media3 says when the sound started, and
        // the word goes 104 ms on at once.
        val glide = PlayheadGlide(0)
        val heads = frames(glide, 0, 3_000) { t -> t.toInt() + if (t >= 1_008) 104 else 0 }
        val steps = heads.zipWithNext { a, b -> b - a }
        assertTrue("${steps.max()}", steps.all { it <= 16 * PlayheadGlide.FASTER + 0.01f })
        assertTrue(neverBack(heads))
        // Made up within about a second and a half.
        assertEquals(2_400f + 104, heads[2_400 / 16], 0f)
        assertEquals(3_000f - 8 + 104, heads.last(), 0f)
    }

    @Test fun aCorrectionBehindWhileTheSoundGoesOnIsMadeUpATenthSlower() {
        val glide = PlayheadGlide(0)
        val heads = frames(glide, 0, 3_000) { t -> t.toInt() - if (t >= 1_008) 100 else 0 }
        assertTrue(neverBack(heads))
        // It goes on all the while, at nine tenths at the least, but for the
        // one frame the word went back in, which it waits out...
        val steps = heads.zipWithNext { a, b -> b - a }
        assertEquals(1, steps.count { it < 16 * PlayheadGlide.SLOWER - 0.01f })
        // ...and is with the sound again after about a second.
        assertEquals(3_000f - 8 - 100, heads.last(), 0f)
    }

    @Test fun aFrameThatCameLateGoesWhereTheSoundIs() {
        val glide = PlayheadGlide(0)
        frames(glide, 0, 1_000) { t -> t.toInt() }
        // The screen held up 300 ms, the word moved on only 30 of them.
        assertEquals(1_022f, glide.frame(1_292, 1_022, long), 0f)
        val heads = frames(glide, 1_308, 1_600) { t -> 1_022 + (t - 1_292).toInt() }
        assertTrue(neverBack(listOf(1_022f) + heads))
        assertEquals(1_022f + 1_596 - 1_292, heads.last(), 0f)
    }

    @Test fun aWordInCoarseStepsIsDrawnInSmallOnes() {
        // ExoPlayer's own word before Media3 says when the sound started:
        // on 24 ms at a time, read every 8 ms frame.
        val glide = PlayheadGlide(0)
        val heads = (0L..2_000L step 8).map { t -> glide.frame(t, (t / 24 * 24).toInt(), long) }
        val steps = heads.zipWithNext { a, b -> b - a }
        assertTrue("${steps.max()}", steps.all { it <= 8 * PlayheadGlide.FASTER + 0.01f })
        assertTrue(neverBack(heads))
        assertEquals(1_992f, heads.last(), 24f)
    }

    @Test fun neverPastTheEnd() {
        val glide = PlayheadGlide(251_900)
        val heads = frames(glide, 0, 400) { t -> 251_900 + t.toInt() }
        assertEquals(long.toFloat(), heads.last(), 0f)
    }

    // A frame whose time is before the last one's: by 1 ms, as on the Honor
    // (2026-12-21, a crash: "Cannot coerce value to an empty range: maximum
    // -1.1 is less than minimum -0.9"), and by 8, a whole frame at 120 Hz.
    private val early = listOf(1L, 8L)

    /** Played for a second, the head at 992 and the last frame at 992. */
    private fun playedASecond() = PlayheadGlide(0).also { glide ->
        frames(glide, 0, 1_000) { t -> t.toInt() }
        assertEquals(992f, glide.head, 0f)
    }

    @Test fun aFrameBeforeTheLastWhileTheSoundGoesOnLeavesTheHead() {
        for (by in early) {
            val glide = playedASecond()
            // The sound a little on: no time has passed to go on in.
            assertEquals("$by", 992f, glide.frame(992 - by, 1_000, long), 0f)
            // And as if that frame had not come, after it.
            assertEquals("$by", 1_008f, glide.frame(1_008, 1_008, long), 0f)
        }
    }

    @Test fun aFrameBeforeTheLastWithTheWordStillAheadLeavesTheHead() {
        for (by in early) {
            // The word goes on 30 ms at once and stands: caught up, a tenth
            // faster than the sound - 8.8 ms in this frame.
            val glide = playedASecond()
            assertEquals("$by", 992f + 8.8f, glide.frame(1_000, 1_030, long), 0.01f)
            assertEquals("$by", 992f + 8.8f, glide.frame(1_000 - by, 1_030, long), 0.01f)
            assertEquals("$by", 992f + 17.6f, glide.frame(1_008, 1_030, long), 0.01f)
        }
    }

    @Test fun aFrameBeforeTheLastWithTheSoundBehindLeavesTheHead() {
        for (by in early) {
            val glide = playedASecond()
            assertEquals("$by", 992f, glide.frame(992 - by, 960, long), 0f)
            assertEquals("$by", 992f, glide.frame(1_000, 960, long), 0f)
        }
    }

    @Test fun aFrameBeforeTheLastStillFollowsASeekMadeElsewhere() {
        for (by in early) {
            for (to in listOf(30_000, 100)) {
                assertEquals("$by", to.toFloat(), playedASecond().frame(992 - by, to, long), 0f)
            }
        }
    }

    @Test fun aFrameBeforeTheLastIsNotCountedTwice() {
        for (by in early) {
            // 96 ms after the latest frame, not after the early one: still
            // paced, where 100 is late and goes where the sound is.
            val glide = playedASecond()
            glide.frame(992 - by, 1_000, long)
            assertEquals("$by", 992f + 96 * PlayheadGlide.FASTER, glide.frame(1_088, 1_200, long), 0.01f)
        }
    }

    @Test fun framesThatKeepComingEarlyNeitherStopTheHeadNorHurryIt() {
        for (by in early) {
            // Every other frame before the one it follows, the sound going on
            // all the while: with it, and never a step back.
            val glide = PlayheadGlide(0)
            val heads = (0L..3_000L step 16).flatMap { t ->
                listOf(glide.frame(t, t.toInt(), long), glide.frame(t - by, t.toInt() + 4, long))
            }
            assertTrue("$by", neverBack(heads))
            val steps = heads.zipWithNext { a, b -> b - a }
            assertTrue("$by: ${steps.max()}", steps.all { it <= 16 * PlayheadGlide.FASTER + 0.01f })
            assertEquals("$by", 2_992f, heads.last(), 0f)
        }
    }

    @Test fun aSeekIsHeldForItsSecondWhateverAnEarlyFrameSays() {
        for (by in early) {
            // Readings from before a seek that never lands, an early frame
            // second and one just before the second is up.
            val glide = playedASecond()
            glide.soughtTo(200_000)
            fun at(t: Long) = glide.frame(t, 1_000, long)
            assertEquals("$by", 200_000f, at(2_000), 0f)
            assertEquals("$by", 200_000f, at(2_000 - by), 0f)
            assertEquals("$by", 200_000f, at(2_992), 0f)
            assertEquals("$by", 200_000f, at(2_992 - by), 0f)
            assertEquals("$by", 1_000f, at(3_000), 0f)
        }
    }
}
