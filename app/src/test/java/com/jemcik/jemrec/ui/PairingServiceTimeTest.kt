package com.jemcik.jemrec.ui

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pairing service's tries end by its deadline, under shortService's
 * cap (review round 1, #140): a try, since 1.9, can probe for adbd's port
 * as well, so one starts only where a whole one fits; and since 1.14 one
 * that waits for another connect or passes over ports is cut there.
 */
class PairingServiceTimeTest {

    @Test fun aTryStartsOnlyWhereAWholeOneFits() {
        assertEquals("look, probe budget, libadb's connect, the proof, a second more", 36_000L, PairingService.TRY_MS)
        assertTrue(PairingService.timeForATry(now = 100_000, deadline = 136_000))
        assertFalse(PairingService.timeForATry(now = 100_001, deadline = 136_000))
    }

    /** A try still under way at the deadline - waiting on another caller's
     *  connect, or passing over ports - ends there, not past the cap. */
    @Test fun aTryLongerThanTheTimeLeftIsCutAtTheDeadline() = runBlocking {
        val started = System.nanoTime()
        val connected = PairingService.tryBefore(deadline = 1_300, now = 1_000) { awaitCancellation() }
        val tookMs = (System.nanoTime() - started) / 1_000_000
        assertFalse(connected)
        assertTrue("$tookMs ms", tookMs in 250..2_000)
    }

    @Test fun aTryThatConnectsInTimeSaysSo() = runBlocking {
        assertTrue(PairingService.tryBefore(deadline = 10_000, now = 0) { true })
        assertFalse(PairingService.tryBefore(deadline = 10_000, now = 0) { false })
    }
}
