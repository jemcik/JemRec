package com.jemcik.jemrec.system

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tasks kept until they are let go (HeldTasks). */
class HeldTasksTest {

    private val handedOn = mutableListOf<Runnable>()
    private val ran = mutableListOf<Int>()

    /** Hands on without running, as a pool's queue does. */
    private val tasks = HeldTasks { handedOn += it }

    private fun runHandedOn() = handedOn.toList().forEach { it.run() }

    @Test
    fun nothingIsHandedOnWhileHeld() {
        (1..3).forEach { n -> tasks.execute { ran += n } }
        assertEquals(0, handedOn.size)
    }

    @Test
    fun letGoTheyGoInTheOrderTheyCame() {
        (1..3).forEach { n -> tasks.execute { ran += n } }
        tasks.letGo()
        runHandedOn()
        assertEquals(listOf(1, 2, 3), ran)
    }

    @Test
    fun afterThatATaskGoesAtOnce() {
        tasks.letGo()
        tasks.execute { ran += 1 }
        runHandedOn()
        assertEquals(listOf(1), ran)
    }

    @Test
    fun letGoTwiceRunsNothingTwice() {
        tasks.execute { ran += 1 }
        tasks.letGo()
        tasks.letGo()
        runHandedOn()
        assertEquals(listOf(1), ran)
    }

    /** What a task queues as it runs - WorkManager's next one - goes behind
     *  what was kept before it, even where the tasks run right here. */
    @Test
    fun aTaskQueuedByAKeptOneGoesBehindTheRest() {
        lateinit var here: HeldTasks
        here = HeldTasks { it.run() }
        here.execute {
            ran += 1
            here.execute { ran += 3 }
        }
        here.execute { ran += 2 }
        here.letGo()
        assertEquals(listOf(1, 2, 3), ran)
    }

    /** One that comes from another thread while they are let go waits for
     *  them, and is not lost. */
    @Test
    fun oneThatComesMeanwhileGoesBehindThemAll() {
        val firstOut = CountDownLatch(1)
        lateinit var late: Thread
        val slow = HeldTasks(Executor { task ->
            if (firstOut.count > 0) {
                firstOut.countDown()
                // Until the other thread is at the lock, or has gone past it.
                val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (late.state == Thread.State.RUNNABLE && System.nanoTime() < until) Thread.sleep(1)
            }
            synchronized(handedOn) { handedOn += task }
        })
        (1..2).forEach { n -> slow.execute { ran += n } }
        late = Thread {
            firstOut.await()
            slow.execute { ran += 3 }
        }
        late.start()
        slow.letGo()
        late.join(5_000)
        assertTrue("the late task never came through", !late.isAlive)
        runHandedOn()
        assertEquals(listOf(1, 2, 3), ran)
    }
}
