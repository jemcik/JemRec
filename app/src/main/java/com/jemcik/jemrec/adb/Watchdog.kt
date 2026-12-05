package com.jemcik.jemrec.adb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InterruptedIOException

/**
 * How long after [watched]'s close a block still running is interrupted.
 * The close lets a socket read go at once; this is for a block the close
 * cannot reach (below), and a second is ample for one it can.
 */
internal const val LET_GO_MS = 1_000L

/**
 * [block] run, with [onTimeout] called if it is still running after
 * [timeoutMs] - its caller cancelled meanwhile or not. The block blocks on a
 * socket (AdbTransport.exec), which a cancel cannot interrupt: [onTimeout],
 * closing the stream or the connection, lets it go - and an interrupt after
 * it, for a wait the close would not end (below). The watchdog was a child
 * of the caller's, and a cancelled caller - a screen closed from Recents in
 * the middle of a command - took it down with it, and left the command
 * blocking, holding AdbTransport's lock, for as long as the stream stayed
 * up. On a thread of its own (Dispatchers.IO): the block holds the
 * caller's. Waited for before this returns, as a child was: a timeout that
 * fired as the block ended closes the session before the caller's next
 * command, not under it.
 *
 * And a block still running [LET_GO_MS] after the close is interrupted: an
 * Object.wait in the library that the close would not end. There is none
 * today - a stream's read and write end on it, and so does
 * `AdbConnection.open` since 1.14, patched to wait for adbd's answer rather
 * than for one notify (libadb/PATCHES.md) - so the interrupt is for a wait
 * a later libadb adds. Upstream's open
 * (3.1.1) sent its OPEN and then waited on the new stream with no
 * condition: where the connection ended between the two - adbd restarting
 * for `tcpip:` - its thread closed the stream before anyone waited, the
 * wake was lost, and only an interrupt ended the wait. On the Android 16
 * AVD (2026-12-04) a port change's restartAdbd waited so for good, holding
 * AdbTransport's lock: every ADB command after it waited too - all eight
 * checks after it on that boot failed so, with Android's "isn't
 * responding" up - and the recorder was not started again.
 * What neither bounds is [onTimeout] itself. A stream's close sends adbd a
 * CLSE under libadb's send lock, so behind any write in progress, and an
 * interrupt does not end a socket write. A write waits only on a full send
 * buffer, and JemRec's writes are one command line at a time, each after
 * adbd's OKAY to the one before (AdbStream.write): on loopback, with adbd
 * reading, they cannot fill one.
 * The interrupt goes only while the block runs (`running`, under
 * `lock`), and one sent as it ended is taken off the thread here: the
 * thread is the caller's, a pool thread, whose next wait it would end. The
 * block's InterruptedException from it is thrown on as an
 * InterruptedIOException that says so.
 *
 * [onTimeout] is told where the block waited (waitingIn), read before the
 * close lets it go: the timeout's line said only "timed out", and a wait
 * in `AdbConnection.open` could not be told from a command whose output
 * never came. On the Android 16 AVD's first boot (2026-12-04) the proof's
 * `cat` had no answer for 10 s, on a session adbd had let in, and the logs
 * could not say which: adbd logs nothing for an app's OPEN. The line named
 * the open on a later run, and that is how upstream's lost wake was found.
 */
internal suspend fun <T> watched(timeoutMs: Long, onTimeout: (waitingIn: String) -> Unit, block: () -> T): T = coroutineScope {
    val runner = Thread.currentThread()
    val lock = Any()
    var running = true
    var interrupted = false
    val watchdog = launch(NonCancellable + Dispatchers.IO) {
        delay(timeoutMs)
        onTimeout(synchronized(lock) { if (running) waitingIn(runner.stackTrace) else "nothing: it had ended" })
        delay(LET_GO_MS)
        synchronized(lock) {
            if (running) {
                runner.interrupt()
                interrupted = true
            }
        }
    }
    try {
        block()
    } catch (e: InterruptedException) {
        // Ours, sent past the close, said as what it is: Object.wait throws it
        // with no message, and the callers' notes read "(null)" (1.14's
        // review of the run's fixes, L2). An IOException, as any other
        // connection that stopped answering; the interrupt kept as its cause.
        if (synchronized(lock) { interrupted }) {
            throw InterruptedIOException("no answer $LET_GO_MS ms after the close").apply { initCause(e) }
        }
        throw e
    } finally {
        // On the block's own thread still: nothing between the block and
        // here suspends.
        val sent = synchronized(lock) {
            running = false
            interrupted
        }
        if (sent) Thread.interrupted()
        withContext(NonCancellable) { watchdog.cancelAndJoin() }
    }
}

/** Classes whose frames say how a block waits, not where: the first frame
 *  outside them is the one named (waitingIn). */
private val PLATFORM_PACKAGES = listOf(
    "java.", "javax.", "jdk.", "sun.", "kotlin.", "kotlinx.", "android.", "dalvik.", "libcore.", "com.android.",
)

/**
 * Where a block [watched] let go was waiting, from its thread's [frames]:
 * the first frame outside the platform's and Kotlin's own classes. libadb's
 * `AdbConnection.open` is a stream asked for and never answered;
 * `AdbStream.read` a command whose
 * output never came, and `AdbStream.write` a write waiting for adbd's OKAY
 * to the one before it. Names stay readable in R8's builds
 * (-dontobfuscate), but R8 inlines those two into their callers: there they
 * read `AdbInputStream.read` and `AdbOutputStream.write` (the shrunk build's
 * mapping, 2026-12-04, and again with libadb built here, 2026-12-05).
 */
internal fun waitingIn(frames: Array<StackTraceElement>): String =
    frames.firstOrNull { frame -> PLATFORM_PACKAGES.none { frame.className.startsWith(it) } }?.toString()
        ?: "the platform alone (${frames.firstOrNull() ?: "no frames"})"
