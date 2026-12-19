package com.jemcik.jemrec.recordings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Files read side by side: each once, as many at once as said and no more,
 *  back only when all are done. */
class SideBySideTest {

    @Test fun eachIsDoneOnceFourAtATime() {
        val done = ConcurrentHashMap<Int, Int>()
        val now = AtomicInteger()
        val most = AtomicInteger()
        // Four must be in at the same moment for any to go on.
        val together = CyclicBarrier(FILES_AT_ONCE)
        sideBySide(40) { i ->
            most.accumulateAndGet(now.incrementAndGet(), ::maxOf)
            together.await(10, TimeUnit.SECONDS)
            done.merge(i, 1, Int::plus)
            now.decrementAndGet()
        }
        assertEquals((0 until 40).associateWith { 1 }, done.toMap())
        assertEquals(FILES_AT_ONCE, most.get())
    }

    /** One - a call just saved - is done here, and none at all is nothing. */
    @Test fun oneAloneStartsNoThread() {
        val on = mutableListOf<Thread>()
        sideBySide(1) { on += Thread.currentThread() }
        sideBySide(0) { on += Thread.currentThread() }
        assertEquals(listOf(Thread.currentThread()), on)
    }

    @Test fun aFailureIsThrownOnAndTheRestStop() {
        val ran = AtomicInteger()
        val thrown = assertThrows(IllegalStateException::class.java) {
            sideBySide(10_000) { i ->
                ran.incrementAndGet()
                check(i != 5) { "the sixth" }
                // Slow enough that the rest cannot all be done while the
                // sixth's thread waits for a busy machine.
                if (i > 5) Thread.sleep(1)
            }
        }
        assertEquals("the sixth", thrown.message)
        assertTrue("${ran.get()} of 10000", ran.get() < 10_000)
    }
}
