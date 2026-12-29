package com.jemcik.jemrec.adb

import com.jemcik.jemrec.adb.LoopbackProbe.Result
import org.junit.Assert.assertEquals
import org.junit.Test

/** A look for Wireless debugging's server (AdbTransport.wirelessServer): what
 *  the probe's results are taken for, and when it looks twice. */
class ServerLookTest {

    private val budgets = mutableListOf<Long>()

    private fun look(vararg results: Result): ServerLook {
        budgets.clear()
        val next = results.iterator()
        return ServerLook.by(budgetMs = 10_000) { budgetMs ->
            budgets += budgetMs
            next.next()
        }
    }

    private val found = Result(port = 40_607, asked = 7_872, others = 0, timedOut = 0, ms = 373)
    private val clean = Result(port = null, asked = 28_232, others = 0, timedOut = 0, ms = 1_500)

    @Test fun oneLookWhereEveryPortWasClosedOrTheServerAnswered() {
        assertEquals(ServerLook.UP, look(found))
        assertEquals(ServerLook.NONE, look(clean))
        assertEquals(listOf(10_000L), budgets)
    }

    /** A port that listened and said nothing in time, or whose connect timed
     *  out, could be adbd on a busy phone: missed, the user's switch goes off
     *  after the start (Revive.wirelessNow). */
    @Test fun aSecondLookWhereAPortCouldHaveBeenAdbds() {
        for (first in listOf(clean.copy(others = 1), clean.copy(timedOut = 3))) {
            assertEquals(ServerLook.UP, look(first, found))
            assertEquals("within the same budget", listOf(10_000L, 8_500L), budgets)
            assertEquals("another app's port", ServerLook.NONE, look(first, first))
            assertEquals(2, budgets.size)
        }
    }

    /** One that used its whole time up is not made again: the wake locks are
     *  sized for one budget a pass (CableWatchTest). */
    @Test fun noSecondLookPastTheBudget() {
        assertEquals(ServerLook.NONE, look(clean.copy(others = 1, ms = 10_200, outOfTime = true)))
        assertEquals(1, budgets.size)
    }

    /** Loopback dropped is no answer, and is said as that. */
    @Test fun aDroppedLoopbackIsNotNoServer() {
        val blocked = Result(port = null, asked = 1, others = 0, timedOut = 1, ms = 200, blocked = true)
        assertEquals(ServerLook.BLOCKED, look(blocked))
        assertEquals(1, budgets.size)
        assertEquals(ServerLook.BLOCKED, look(clean.copy(timedOut = 2), blocked))
    }

    @Test fun aCancelledLookIsNotMadeAgain() {
        look(clean.copy(others = 1, cancelled = true))
        assertEquals(1, budgets.size)
    }
}
