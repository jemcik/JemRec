package com.jemcik.jemrec.system

import android.system.ErrnoException
import android.system.OsConstants
import android.util.Log
import com.jemcik.jemrec.adb.AdbTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * A timed connect to 127.0.0.1 can fail with EAGAIN in Java though the
 * kernel goes on to connect: on the Android 12 AVD, 2026-12-02, 4 in 150 recorder starts, and
 * in the checks' runs pushes lost without a word, once the Off; once on the
 * 15 AVD at adbd's restart (LoopbackSocket). An
 * EAGAIN is tried again on a fresh socket; every other failure is the
 * caller's, as before.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class LoopbackSocketTest {

    @Before fun clear() = ShadowLog.clear()

    /** What Android 12's IoBridge threw (probe-eof-logcat.txt, 13:07:47.072). */
    private fun eagain() = ConnectException(
        "failed to connect to /127.0.0.1 (port 28472) from /127.0.0.1 (port 47410) after 3000ms: connect failed: EAGAIN (Try again)",
    ).apply { initCause(ErrnoException("connect", OsConstants.EAGAIN)) }

    private fun refused() = ConnectException(
        "failed to connect to /127.0.0.1 (port 28472) after 3000ms: isConnected failed: ECONNREFUSED (Connection refused)",
    ).apply { initCause(ErrnoException("isConnected", OsConstants.ECONNREFUSED)) }

    private fun retries() = ShadowLog.getLogsForTag("JemRec").filter { it.type == Log.INFO && "said EAGAIN" in it.msg }

    @Test fun eagainIsLinuxsElevenHere() {
        assertEquals("the test's EAGAIN is the phone's", 11, OsConstants.EAGAIN)
    }

    @Test fun anEagainIsTriedAgainOnAFreshSocket() {
        ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            val used = mutableListOf<Socket>()
            val socket = LoopbackSocket.connect(server.localPort, 1_000) { s, address, ms ->
                used += s
                if (used.size == 1) throw eagain()
                s.connect(address, ms)
            }
            socket.use {
                assertTrue(it.isConnected)
                assertEquals(2, used.size)
                assertTrue("the first socket closed", used[0].isClosed)
                assertSame(used[1], it)
            }
            assertEquals(listOf("loopback: connect to port ${server.localPort} said EAGAIN, trying again (1 of 3)"), retries().map { it.msg })
        }
    }

    @Test fun aRefusedPortIsNotTriedAgain() {
        var tries = 0
        val thrown = runCatching { LoopbackSocket.connect(28_472, 1_000) { _, _, _ -> tries++; throw refused() } }.exceptionOrNull()
        assertTrue("$thrown", thrown is ConnectException && "ECONNREFUSED" in thrown.message.orEmpty())
        assertEquals(1, tries)
        assertEquals(emptyList<Any>(), retries())
    }

    @Test fun aTimeLimitIsNotTriedAgain() {
        var tries = 0
        val thrown = runCatching { LoopbackSocket.connect(28_472, 200) { _, _, _ -> tries++; throw SocketTimeoutException("connect timed out") } }
            .exceptionOrNull()
        assertTrue("$thrown", thrown is SocketTimeoutException)
        assertEquals(1, tries)
    }

    @Test fun eagainEveryTimeGivesUpAfterItsTries() {
        val used = mutableListOf<Socket>()
        try {
            LoopbackSocket.connect(28_472, 1_000) { s, _, _ -> used += s; throw eagain() }
            fail("connected")
        } catch (e: ConnectException) {
            assertTrue(LoopbackSocket.isEagain(e))
        }
        assertEquals(LoopbackSocket.TRIES, used.size)
        assertTrue("each closed", used.all { it.isClosed })
        assertEquals(LoopbackSocket.TRIES - 1, retries().size)
    }

    /** The real connect, on the JVM's loopback: a listener connects, a
     *  closed port is refused. */
    @Test fun theRealConnect() {
        ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            LoopbackSocket.connect(server.localPort, 1_000).use { assertTrue(it.isConnected) }
        }
        val free = ServerSocket(0).use { it.localPort }
        assertTrue(runCatching { LoopbackSocket.connect(free, 1_000) }.exceptionOrNull() is ConnectException)
    }

    @Test fun onlyAConnectsEagainCounts() {
        assertTrue(LoopbackSocket.isEagain(eagain()))
        assertTrue("wrapped, as libadb wraps", LoopbackSocket.isEagain(java.io.IOException().initCause(eagain())))
        assertFalse(LoopbackSocket.isEagain(refused()))
        assertFalse("a read's EAGAIN is not a connect's", LoopbackSocket.isEagain(ErrnoException("recvfrom", OsConstants.EAGAIN)))
        assertFalse(
            "one after the poll is not connect(2)'s: that connect had gone on",
            LoopbackSocket.isEagain(ConnectException("isConnected").apply { initCause(ErrnoException("isConnected", OsConstants.EAGAIN)) }),
        )
        assertFalse(LoopbackSocket.isEagain(ConnectException("no errno")))
        assertFalse(LoopbackSocket.isEagain(null))
    }

    /** libadb's connect to adbd (blocking, its own) is tried again after
     *  an EAGAIN too, though a refused one is not (ConnectAttemptTest). */
    @Test fun adbsConnectTriesAnEagainAgain() {
        assertTrue(AdbTransport.againAfter(java.io.IOException().initCause(eagain()), 3))
        assertFalse(AdbTransport.againAfter(java.io.IOException().initCause(refused()), 3))
        assertFalse("no answer for its time", AdbTransport.againAfter(eagain(), 10_000))
    }

    /** Every timed connect in the app goes through LoopbackSocket: a new one
     *  written the old way would bring the lost push back. */
    @Test fun noTimedConnectOutsideIt() {
        val raw = Regex("""\.connect\(\s*(java\.net\.)?InetSocketAddress\(""")
        val found = listOf("src/main/java", "src/debug/java").flatMap { root ->
            File(root).walkTopDown().filter { it.extension == "kt" || it.extension == "java" }.toList()
        }.filter { it.name != "LoopbackSocket.kt" && raw.containsMatchIn(it.readText()) }.map { it.path }
        assertEquals(emptyList<String>(), found)
        assertTrue("the scan found the sources", File("src/main/java/com/jemcik/jemrec/system/LoopbackSocket.kt").exists())
    }
}
