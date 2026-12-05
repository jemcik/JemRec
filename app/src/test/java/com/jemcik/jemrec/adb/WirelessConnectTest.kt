package com.jemcik.jemrec.adb

import com.jemcik.jemrec.adb.AdbTransport.ConnectOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Wireless debugging's port connected to (WirelessConnect), on a made-up
 * phone: what each look finds, given the ports passed over, and how each
 * port's connect and proof end. 1.14: a session that is not the phone's
 * shell no longer ends the connect at the first port that answered.
 */
class WirelessConnectTest {

    /** A port's connect: taken and shown, taken and not shown, or not taken. */
    private val shown = WirelessConnect.PortTry(accepted = true, tries = 1, failure = null, unproved = null)
    private val notShell = WirelessConnect.PortTry(accepted = true, tries = 1, failure = null, unproved = AdbTransport.NOT_SHELL)
    private val gone = WirelessConnect.PortTry(accepted = true, tries = 1, failure = null, unproved = AdbTransport.GONE)
    private val refused = WirelessConnect.PortTry(accepted = false, tries = 1, failure = "SSLProtocolException: alert", unproved = null)

    private class Phone(
        /** What a look finds, given the ports passed over. */
        val finds: (Set<Int>) -> Int?,
        val ports: Map<Int, WirelessConnect.PortTry>,
        /** How long a look takes on this phone's clock. */
        val lookTakes: Long = 1_200,
    ) : WirelessConnect.World {
        var now = 0L
        val looks = mutableListOf<Pair<Long, Set<Int>>>()
        val tried = mutableListOf<Int>()

        override suspend fun find(lookMs: Long, passOver: Set<Int>): AdbdFinder.Found {
            looks += lookMs to passOver
            now += minOf(lookTakes, lookMs)
            val port = finds(passOver)
            return AdbdFinder.Found(port, port?.let { AdbdFinder.By.PROBE }, emptyList())
        }

        override suspend fun tryPort(port: Int): WirelessConnect.PortTry {
            tried += port
            return ports.getValue(port)
        }

        override fun now() = now
    }

    private fun connect(phone: Phone, timeoutMs: Long = 5_000) = runBlocking { WirelessConnect(phone).attempt(timeoutMs) }

    @Test fun adbdsPortTakenAtOnceIsTheOnlyLook() {
        val phone = Phone({ 41_057 }, mapOf(41_057 to shown))
        val r = connect(phone)
        assertEquals(ConnectOutcome.CONNECTED, r.outcome)
        assertEquals(41_057, r.port)
        assertEquals(emptyList<Int>(), r.passedOver)
        assertEquals(listOf(5_000L to emptySet<Int>()), phone.looks)
    }

    /** 1.11's review round 2, #2: the probe stops at the first port that
     *  answers as adbd - another app's, below adbd's - and its session is
     *  not the shell. Passed over, the next look finds adbd. */
    @Test fun anotherAppsPortIsPassedOverForAdbds() {
        val phone = Phone({ passOver -> if (33_000 in passOver) 41_057 else 33_000 }, mapOf(33_000 to notShell, 41_057 to shown))
        val r = connect(phone)
        assertEquals(ConnectOutcome.CONNECTED, r.outcome)
        assertEquals(41_057, r.port)
        assertEquals(listOf(33_000), r.passedOver)
        assertEquals(listOf(33_000, 41_057), phone.tried)
        assertEquals(setOf(33_000), phone.looks[1].second)
    }

    /** 1.11's round 4, #2: no session shown on anything that answered is
     *  UNPROVED, not NOT_FOUND (which the header read as a Wi-Fi not
     *  allowed), and the words name each port. */
    @Test fun nothingElseFoundAfterAPortPassedOverIsUnproved() {
        val phone = Phone({ passOver -> if (passOver.isEmpty()) 41_057 else null }, mapOf(41_057 to notShell))
        val r = connect(phone)
        assertEquals(ConnectOutcome.UNPROVED, r.outcome)
        assertEquals(0, r.port)
        assertEquals(listOf(41_057), r.passedOver)
        assertEquals(
            "the session on 41057 did not show itself as the phone's shell; no other adbd found",
            r.words(),
        )
    }

    /** Three ports at most: a fourth look is not made. No port taken, so
     *  no tries said: the last one's would read as the end's own
     *  ("UNPROVED (2 tries)" of no port; 1.14's review round 1). */
    @Test fun threePortsAtMost() {
        var next = 40_000
        val phone = Phone({ ++next }, (40_001..40_009).associateWith { notShell.copy(tries = 2) })
        val r = connect(phone)
        assertEquals(ConnectOutcome.UNPROVED, r.outcome)
        assertEquals(0, r.port)
        assertEquals(0, r.tries)
        assertEquals(listOf(40_001, 40_002, 40_003), r.passedOver)
        assertEquals(WirelessConnect.MAX_PORTS, phone.looks.size)
        assertEquals(
            "the session on 40001 did not show itself as the phone's shell; " +
                "the session on 40002 did not show itself as the phone's shell; " +
                "the session on 40003 did not show itself as the phone's shell",
            r.words(),
        )
    }

    /** A further look has what is left of the caller's time, and at least
     *  [WirelessConnect.FURTHER_LOOK_MS]: a port passed over late still gets
     *  a look of its own. */
    @Test fun aFurtherLookHasTheTimeLeftAndAtLeastItsOwn() {
        val early = Phone({ passOver -> if (passOver.isEmpty()) 33_000 else null }, mapOf(33_000 to notShell), lookTakes = 1_000)
        connect(early, timeoutMs = 20_000)
        assertEquals(listOf(20_000L, 19_000L), early.looks.map { it.first })

        val late = Phone({ passOver -> if (passOver.isEmpty()) 33_000 else null }, mapOf(33_000 to notShell), lookTakes = 4_900)
        connect(late, timeoutMs = 5_000)
        assertEquals(listOf(5_000L, WirelessConnect.FURTHER_LOOK_MS), late.looks.map { it.first })
    }

    /** adbd turning the key away after a port passed over is the pairing,
     *  as before: REFUSED, both said. */
    @Test fun aRefusalAfterAPortPassedOverIsTheRefusal() {
        val phone = Phone({ passOver -> if (33_000 in passOver) 41_057 else 33_000 }, mapOf(33_000 to notShell, 41_057 to refused))
        val r = connect(phone)
        assertEquals(ConnectOutcome.REFUSED, r.outcome)
        assertEquals(41_057, r.port)
        assertEquals(
            "the session on 33000 did not show itself as the phone's shell; " +
                "adbd on 41057 did not take the connect (SSLProtocolException: alert)",
            r.words(),
        )
    }

    /** A session gone before its proof - adbd restarted, a cable taken -
     *  is not passed over (whose it was is not known), and was taken: not
     *  NOT_FOUND, which would switch Wireless debugging off and on. */
    @Test fun aSessionGoneBeforeItsProofEndsTheConnectUnproved() {
        val phone = Phone({ 41_057 }, mapOf(41_057 to gone))
        val r = connect(phone)
        assertEquals(ConnectOutcome.UNPROVED, r.outcome)
        assertEquals(41_057, r.port)
        assertEquals(1, phone.looks.size)
        assertEquals("the session on 41057 was gone before its proof", r.words())
    }

    @Test fun nothingFoundIsNotFoundAsBefore() {
        val r = connect(Phone({ null }, emptyMap()))
        assertEquals(ConnectOutcome.NOT_FOUND, r.outcome)
        assertEquals("no adbd found", r.words())
    }
}
