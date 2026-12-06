package com.jemcik.jemrec.recorder

import android.util.Log
import com.jemcik.jemrec.capture.FakeRecorder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowSystemClock
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.Duration
import kotlin.concurrent.thread

/**
 * A command that reached a recorder and failed is said, for every command -
 * the two sent on a timer once a minute each (DaemonClient.open). Each
 * best-effort push dropped its failure: on the Android 12 AVD, 2026-12-02,
 * the call form's push connected and closed before its first byte, and
 * nothing in the app's log told why.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class CommandFailureSaidTest {

    private val context = RuntimeEnvironment.getApplication()

    @Before fun clear() {
        ShadowLog.clear()
        DaemonClient.forgetFailuresSaid()
    }

    private fun failures() = ShadowLog.getLogsForTag("JemRec")
        .filter { it.type == Log.WARN && "failed after connecting" in it.msg }.map { it.msg }

    /** Something on the recorder's port that takes one connection and does
     *  [then] with it. */
    private fun onThePort(then: (Socket) -> Unit): ServerSocket = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress("127.0.0.1", DaemonClient.PORT))
        thread(isDaemon = true) { val _ = runCatching { accept().use(then) } }
    }

    /** The app's 'A' and its nonce, read. */
    private fun Socket.hello() = DataInputStream(getInputStream()).readFully(ByteArray(1 + 16))

    @Test fun nothingOnThePortIsLeftToTheCaller() = runBlocking {
        assertFalse(DaemonClient.setCallForm(context))
        assertEquals(emptyList<String>(), failures())
    }

    @Test fun oneThatHangsUpDuringTheHandshakeIsSaid() = runBlocking {
        onThePort { it.hello() }.use {
            assertFalse(DaemonClient.setCallForm(context))
        }
        // The end said as what it was, not a guess at a version-1 recorder.
        assertEquals(
            "recorder: command 'f' failed after connecting, during the handshake: " +
                "java.io.IOException: the recorder on port 28472 hung up during the handshake (end of stream)",
            failures().single(),
        )
    }

    @Test fun oneThatDoesNotKnowTheTokenIsSaid() = runBlocking {
        onThePort {
            it.hello()
            it.getOutputStream().apply { write(ByteArray(16 + 32)); flush() }
        }.use {
            assertFalse(DaemonClient.setQuality(context))
        }
        val line = failures().single()
        assertTrue(line, line.startsWith("recorder: command 'Z' failed after connecting, during the handshake: java.lang.SecurityException"))
    }

    /** Something on the recorder's port that hangs up during the handshake
     *  of every connection it takes. */
    private fun hangingUp(): ServerSocket = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress("127.0.0.1", DaemonClient.PORT))
        thread(isDaemon = true) {
            while (true) {
                val client = runCatching { accept() }.getOrNull() ?: break
                val _ = runCatching { client.use { it.hello() } }
            }
        }
    }

    /** AppCalls pushes ('a') and pings ('P') each second: a holder of the
     *  port that fails every handshake said one line a second (review round
     *  3, 2026-12-02). Those two once a minute each, counting the ones held
     *  back; every other command each time - one held back could be the
     *  Off's (the review of the round's fixes). */
    @Test fun aTimersFailureIsSaidOnceAMinuteAndEveryOtherEachTime() = runBlocking {
        hangingUp().use {
            repeat(3) { assertNull(DaemonClient.appCalls(context, 1, 0, 1, 0L)) }
            assertNull(DaemonClient.probe(context))
            repeat(2) { assertFalse(DaemonClient.setCallForm(context)) }
            ShadowSystemClock.advanceBy(Duration.ofMillis(DaemonClient.FAILURE_SAID_EVERY_MS - 1))
            assertNull(DaemonClient.appCalls(context, 1, 0, 1, 0L))
            assertEquals("a minute not yet up", 4, failures().size)
            ShadowSystemClock.advanceBy(Duration.ofMillis(1))
            assertNull(DaemonClient.appCalls(context, 1, 0, 1, 0L))
        }
        val said = failures()
        assertEquals(listOf('a', 'P', 'f', 'f', 'a'), said.map { it.substringAfter("command '").first() })
        assertFalse(said[0], "more since" in said[0])
        assertTrue(said[4], said[4].endsWith("(and 3 more since the last one said)"))
    }

    @Test fun aCommandThatWorksSaysNothing() = runBlocking {
        FakeRecorder(context).use { assertTrue(DaemonClient.setCallForm(context)) }
        assertEquals(emptyList<String>(), failures())
    }
}
