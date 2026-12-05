package com.jemcik.jemrec.adb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The watchdog around an ADB command (watched): the command blocks on a
 * socket, and only the watchdog's close lets it go.
 */
class WatchdogTest {

    /** Its caller cancelled while the command blocks - a screen closed from
     *  Recents: the watchdog still fires and lets the command go. A child
     *  of the caller's, it was cancelled with it, and the command blocked on,
     *  holding AdbTransport's lock. The stand-in blocks for at most five
     *  seconds; let go by the watchdog, it is back within one. */
    @Test fun aCancelledCallersCommandIsStillLetGo() = runBlocking {
        val blocking = CountDownLatch(1)
        val inCommand = CountDownLatch(1)
        val timedOut = AtomicBoolean()
        val caller = launch(Dispatchers.IO) {
            watched(200, onTimeout = {
                timedOut.set(true)
                blocking.countDown()
            }) {
                inCommand.countDown()
                blocking.await(5, TimeUnit.SECONDS)
            }
        }
        assertTrue(inCommand.await(5, TimeUnit.SECONDS))

        val cancelledAt = System.nanoTime()
        caller.cancel()
        caller.join()

        assertTrue("the watchdog never fired", timedOut.get())
        assertTrue("let go only by the stand-in's own limit", (System.nanoTime() - cancelledAt) / 1_000_000 < 1_000)
    }

    /** Its caller cancelled while the command runs, the command ending in
     *  time: `watched` still throws the caller's cancel once the command is
     *  back - what a runCatching around it catches unless it is passed on
     *  (AdbTransport.runOnShell, review round 5 of 1.11; kotlinx.coroutines
     *  #1814). A proof read that as a session not the shell, and closed it. */
    @Test fun aCancelledCallerGetsItsCancelWhenTheCommandIsBack() = runBlocking {
        val inCommand = CountDownLatch(1)
        val release = CountDownLatch(1)
        var thrown: Throwable? = null
        val caller = launch(Dispatchers.IO) {
            try {
                watched(5_000, onTimeout = {}) {
                    inCommand.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    "the value"
                }
            } catch (t: Throwable) {
                thrown = t
                throw t
            }
        }
        assertTrue(inCommand.await(5, TimeUnit.SECONDS))
        caller.cancel()
        release.countDown()
        caller.join()
        assertTrue("a cancel, not the command's answer: $thrown", thrown is kotlinx.coroutines.CancellationException)
    }

    /** A command still running when its time is up is let go. */
    @Test fun aCommandStillRunningAtItsTimeIsLetGo() = runBlocking {
        val blocking = CountDownLatch(1)

        val let = watched(100, onTimeout = { blocking.countDown() }) { blocking.await(5, TimeUnit.SECONDS) }

        assertTrue(let)
    }

    /** A timeout that fired as the command ended has done its work - the
     *  session closed - before the caller goes on to its next command, which
     *  would otherwise meet the close. */
    @Test fun aTimeoutUnderWayEndsBeforeTheCommandReturns() = runBlocking {
        val firing = CountDownLatch(1)
        val closed = AtomicBoolean()

        watched(50, onTimeout = {
            firing.countDown()
            Thread.sleep(300)
            closed.set(true)
        }) { firing.await(5, TimeUnit.SECONDS) }

        assertTrue("returned with the close still under way", closed.get())
    }

    /** A command the close cannot reach - waiting, as upstream libadb's
     *  open did before 1.14's patch, on a stream whose wake was lost
     *  (watched); here a latch nobody counts down, a wait only an interrupt
     *  ends - is interrupted after LET_GO_MS, and fails saying so: the
     *  wait's own exception has no message (Object.wait's, on ART too), and
     *  the notes read "(null)". It waited for good on the Android 16 AVD
     *  (2026-12-04), holding AdbTransport's lock. */
    @Test(timeout = 10_000)
    fun aCommandTheCloseCannotReachIsInterrupted() {
        val woken = CountDownLatch(1)
        val closed = AtomicBoolean()
        val began = System.nanoTime()

        val thrown = assertThrows(InterruptedIOException::class.java) {
            runBlocking { watched(100, onTimeout = { closed.set(true) }) { woken.await() } }
        }

        assertTrue("the close was not tried first", closed.get())
        assertEquals("no answer $LET_GO_MS ms after the close", thrown.message)
        assertTrue("the interrupt not kept as its cause", thrown.cause is InterruptedException)
        assertTrue("interrupted before the close's grace", (System.nanoTime() - began) / 1_000_000 >= 100 + LET_GO_MS)
        assertFalse("the interrupt left on the caller's thread", Thread.currentThread().isInterrupted)
    }

    /** An interrupt that is not the watchdog's is the caller's to read, and
     *  is thrown on as it came. */
    @Test(timeout = 10_000)
    fun anInterruptFromElsewhereIsThrownOnAsItCame() {
        val thrown = assertThrows(InterruptedException::class.java) {
            runBlocking { watched(5_000, onTimeout = {}) { throw InterruptedException("someone else's") } }
        }
        assertEquals("someone else's", thrown.message)
    }

    /** An interrupt sent as the command ended is taken off the thread: the
     *  thread is the caller's, a pool thread, and the flag would end its
     *  next wait. The stand-in returns once it sees the flag, leaving it. */
    @Test(timeout = 10_000)
    fun anInterruptAsTheCommandEndsIsNotLeftOnTheThread() = runBlocking {
        try {
            val back = watched(50, onTimeout = {}) {
                while (!Thread.currentThread().isInterrupted) Thread.onSpinWait()
                "back"
            }

            assertEquals("back", back)
            assertFalse("the interrupt left on the caller's thread", Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    /** The timeout says where the block waited, read while it still waits:
     *  here the stand-in's own frame, under the latch's. The 16 AVD's 10 s
     *  proof (2026-12-04) said only "timed out". */
    @Test fun aTimeoutSaysWhereTheBlockWaited() = runBlocking {
        val blocking = CountDownLatch(1)
        var where = ""
        watched(100, onTimeout = {
            where = it
            blocking.countDown()
        }) { blocking.await(5, TimeUnit.SECONDS) }

        assertTrue(where, where.startsWith("com.jemcik.jemrec.adb.WatchdogTest"))
    }

    /** The first frame outside the platform's and Kotlin's classes is named:
     *  libadb's open, under Object.wait. */
    @Test fun theWaitNamedIsTheFirstFrameOutsideThePlatform() {
        fun frame(cls: String, method: String) = StackTraceElement(cls, method, cls.substringAfterLast('.') + ".java", 1)
        val open = arrayOf(
            frame("java.lang.Object", "wait"),
            frame("java.lang.Object", "wait"),
            frame("io.github.muntashirakon.adb.AdbConnection", "open"),
            frame("com.jemcik.jemrec.adb.AdbTransport", "runOnShellCatching"),
            frame("kotlinx.coroutines.DispatchedTask", "run"),
        )
        assertEquals("io.github.muntashirakon.adb.AdbConnection.open(AdbConnection.java:1)", waitingIn(open))
        // Nothing of ours or a library's on it: said, with its top frame.
        assertEquals("the platform alone (java.lang.Thread.sleep(Thread.java:1))",
            waitingIn(arrayOf(frame("java.lang.Thread", "sleep"), frame("android.os.Looper", "loop"))))
        assertEquals("the platform alone (no frames)", waitingIn(emptyArray()))
    }

    /** One back in time is not touched afterwards. */
    @Test fun aCommandBackInTimeHasNoTimeout() = runBlocking {
        val timedOut = AtomicBoolean()

        assertEquals(42, watched(100, onTimeout = { timedOut.set(true) }) { 42 })
        Thread.sleep(300)

        assertFalse(timedOut.get())
    }
}
