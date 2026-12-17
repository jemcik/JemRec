package com.jemcik.jemrec.recorder

import com.jemcik.jemrec.capture.CaptureDaemon
import com.jemcik.jemrec.recorder.StartWithoutWifi.PortReading
import com.jemcik.jemrec.recorder.StartWithoutWifi.PortStep
import com.jemcik.jemrec.system.AdbdState
import com.jemcik.jemrec.system.GlobalSettings.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When Start without Wi-Fi's port is opened or closed - every change
 *  restarts adbd, and the recorder with it, so only the ones meant. */
class StartWithoutWifiTest {

    private companion object {
        /** JemRec's own number, as picked on one phone. */
        const val OWN = 62_817
    }

    private fun step(wanted: Boolean, set: Boolean?, ours: Boolean = false, failed: Boolean = false) =
        StartWithoutWifi.portStep(wanted, set, ours, failed)

    @Test fun switchedOnItOpensThePortOnce() {
        assertEquals(PortStep.OPEN, step(wanted = true, set = false))
        // Open already: by JemRec, or by a computer's `adb tcpip`.
        assertEquals(PortStep.LEAVE, step(wanted = true, set = true, ours = true))
        assertEquals(PortStep.LEAVE, step(wanted = true, set = true))
    }

    @Test fun anAskThatFailedIsNotRepeatedThisBoot() {
        // Each ask restarts the recorder; an adbd that does not keep the
        // port would have it restarted at every revive.
        assertEquals(PortStep.LEAVE, step(wanted = true, set = false, failed = true))
        // So is a close that left the port set: an adbd that keeps it would
        // have the recorder restarted at every revive too...
        assertEquals(
            PortStep.LEAVE,
            StartWithoutWifi.portStep(wanted = false, set = true, ours = true, failed = false, closeFailed = true),
        )
        // ...but a failed close says nothing about an open: switched on again
        // with the port gone, it is asked for.
        assertEquals(
            PortStep.OPEN,
            StartWithoutWifi.portStep(wanted = true, set = false, ours = true, failed = false, closeFailed = true),
        )
        // Nor a failed open about a close.
        assertEquals(PortStep.CLOSE, step(wanted = false, set = true, ours = true, failed = true))
    }

    @Test fun switchedOffItClosesOnlyThePortItOpened() {
        assertEquals(PortStep.CLOSE, step(wanted = false, set = true, ours = true))
        // A computer's port is the computer's.
        assertEquals(PortStep.LEAVE, step(wanted = false, set = true, ours = false))
        assertEquals(PortStep.LEAVE, step(wanted = false, set = false))
        // Closed already, by a computer's `adb usb`: nothing to restart for.
        assertEquals(PortStep.LEAVE, step(wanted = false, set = false, ours = true))
    }

    /** A getprop that did not answer is no reading (1.14): nothing opened or
     *  closed on it. Before, it opened JemRec's number over whatever port
     *  was set - a computer's 5555, Tasker's own (1.11's review, round 1
     *  #3) - and closed on the notes alone. The next revive reads again. */
    @Test fun aPropertyThatDidNotAnswerChangesNothing() {
        assertEquals(PortStep.LEAVE, step(wanted = true, set = null))
        assertEquals(PortStep.LEAVE, step(wanted = true, set = null, ours = true))
        assertEquals(PortStep.LEAVE, step(wanted = false, set = null, ours = true))
    }

    @Test fun thePortIsNotClosedOverItself() {
        // On a Wi-Fi Android has not allowed Wireless debugging on, the
        // revive's connection is the port: closing it would leave no way back.
        assertNull(CaptureDaemon.portChangeOver(PortStep.CLOSE, connectedPort = OWN, classic = listOf(OWN, StartWithoutWifi.LEGACY_PORT)))
        // Over Wireless debugging's own port it is closed...
        assertEquals(PortStep.CLOSE, CaptureDaemon.portChangeOver(PortStep.CLOSE, connectedPort = 37_211, classic = listOf(OWN, StartWithoutWifi.LEGACY_PORT)))
        // ...and opening adds a way, over whichever.
        assertEquals(PortStep.OPEN, CaptureDaemon.portChangeOver(PortStep.OPEN, connectedPort = OWN, classic = listOf(OWN, StartWithoutWifi.LEGACY_PORT)))
        assertNull(CaptureDaemon.portChangeOver(null, connectedPort = 37_211, classic = listOf(OWN)))
    }

    @Test fun getpropsAnswerIsThePortNoneOrUnknown() {
        fun read(service: String?, persist: String? = "") = StartWithoutWifi.reading(service) { persist }
        // As the Honor printed it, 2026-10-27: after `adb tcpip 5555`, after
        // `adb usb`, and a property never set - an empty line.
        assertEquals(PortReading.Set(5555), read("5555\n"))
        assertEquals(PortReading.Set(0), read("0\n"))
        assertEquals(PortReading.NotSet, read("\n"))
        // getprop not run, or past its 2 s: not known - never "none".
        assertEquals(PortReading.Unknown, read(null))
        // Empty, then persist.adb.tcp.port, as adbd reads them (main.cpp):
        // set by some ROMs and rooted phones.
        assertEquals(PortReading.Set(7_000), read("", persist = "7000\n"))
        assertEquals(PortReading.Unknown, read("", persist = null))
        // Read only where the first is empty: adbd ignores it otherwise.
        assertEquals(PortReading.Set(5555), StartWithoutWifi.reading("5555") { error("persist read") })
        assertEquals(PortReading.Set(0), StartWithoutWifi.reading("0") { error("persist read") })
        // As adbd's sscanf("%d") reads a value: the number at its start, and
        // none is no port.
        assertEquals(PortReading.Set(5555), read("5555abc"))
        assertEquals(PortReading.Set(0), read("not a number"))
        assertEquals(PortReading.Set(0), read("99999999999"))
        // Spaces before it and a sign skipped, as sscanf skips them.
        assertEquals(PortReading.Set(5555), StartWithoutWifi.portOf(" +5555"))
        // Whether a port is set, as the screens and the revive ask it.
        assertEquals(true, read("5555").set)
        assertEquals(false, read("0").set)
        assertEquals(false, read("").set)
        assertNull(read(null).set)
    }

    @Test fun whoseThePortIsIsItsNumber() {
        fun ours(configured: PortReading, own: Int? = OWN, armed: Boolean = false, legacy: Boolean = false) =
            StartWithoutWifi.isOurs(configured, own, armed, legacy)
        // JemRec's number set: its own, whatever the notes say - the app
        // killed after the ask, before anything was noted (1.10's review).
        assertTrue(ours(PortReading.Set(OWN)))
        // A computer's `adb usb` then `adb tcpip 5555`, after JemRec's own
        // port in the same boot: the computer's, however fast (1.10's review).
        assertFalse(ours(PortReading.Set(5555), armed = true))
        // Tasker's ADB Wifi on its own number: Tasker's.
        assertFalse(ours(PortReading.Set(6_000), armed = true, legacy = true))
        // Closed, by anyone: nobody's.
        assertFalse(ours(PortReading.Set(0), armed = true, legacy = true))
        // None set: nobody's, whatever this boot noted - an ask that never
        // took (1.11's review, round 2 #4).
        assertFalse(ours(PortReading.NotSet, armed = true, legacy = true))
        // A 5555 that 1.10 opened this boot stays JemRec's until the restart.
        assertTrue(ours(PortReading.Set(5555), legacy = true))
        assertTrue(ours(PortReading.Set(5555), own = null, legacy = true))
        // The property did not answer: what this boot asked for.
        assertTrue(ours(PortReading.Unknown, armed = true))
        assertTrue(ours(PortReading.Unknown, own = null, legacy = true))
        assertFalse(ours(PortReading.Unknown))
    }

    /** This boot's notes stand in for a reading that does not answer; one
     *  that does and names no port of JemRec's says they are left from an
     *  ask that never took, or a port closed or taken since. */
    @Test fun notesAReadingDeniesAreStale() {
        fun stale(configured: PortReading, armed: Boolean = true, legacy: Boolean = false) =
            StartWithoutWifi.notesStale(configured, OWN, armed, legacy)
        // The app killed between the ask and its read-back, the ask lost:
        // empty, as after every restart until the first open.
        assertTrue(stale(PortReading.NotSet))
        assertTrue(stale(PortReading.Set(0)))
        assertTrue(stale(PortReading.Set(5555)))
        assertTrue(stale(PortReading.NotSet, armed = false, legacy = true))
        // JemRec's own, or 1.10's 5555 with its note: they hold.
        assertFalse(stale(PortReading.Set(OWN)))
        assertFalse(stale(PortReading.Set(5555), armed = false, legacy = true))
        // No answer: the notes are all there is.
        assertFalse(stale(PortReading.Unknown))
        // No notes, nothing to forget.
        assertFalse(stale(PortReading.NotSet, armed = false))
    }

    @Test fun switchedOnAPortSomeoneElseSetIsUsedNotMoved() {
        // adbd listens on one TCP port at a time: opening JemRec's would take
        // Tasker's or a computer's away.
        assertEquals(PortStep.LEAVE, step(wanted = true, set = true, ours = false))
        // Nor closed when switched off.
        assertEquals(PortStep.LEAVE, step(wanted = false, set = true, ours = false))
    }

    @Test fun theNumberIsPickedAboveTheEphemeralRangeAmongNoServices() {
        val picked = (1..2_000).map { StartWithoutWifi.pickPort { false } }
        assertTrue(picked.all { it in StartWithoutWifi.OWN_PORTS })
        // Above the phones' ephemeral range (32768-60999, measured), inside
        // IANA's dynamic range (49152-65535, RFC 6335): no registered service,
        // Syncthing's 22000 and the recorder's 28472 far below.
        assertTrue(StartWithoutWifi.OWN_PORTS.first > 60_999 && StartWithoutWifi.OWN_PORTS.first >= 49_152)
        assertEquals(65_535, StartWithoutWifi.OWN_PORTS.last)
        // Random, not one number for every phone.
        assertTrue(picked.toSet().size > 1_000)
    }

    @Test fun theNumberIsNotOneSomethingAnswersOn() {
        fun pick(vararg tries: Int, answering: Set<Int>): Int {
            val next = ArrayDeque(tries.toList())
            return StartWithoutWifi.pickPort(random = { next.removeFirst() }) { it in answering }
        }
        assertEquals(63_000, pick(62_000, 63_000, answering = setOf(62_000)))
        // Everything tried answering: the last one tried - what answers now
        // may be gone by the time adbd is asked.
        assertEquals(62_000, StartWithoutWifi.pickPort(random = { 62_000 }) { true })
    }

    @Test fun onlyAPortAdbdsPropertiesNameIsDialled() {
        fun ports(
            configured: PortReading,
            asked: Boolean = false,
            legacy: Boolean = false,
            emulator: Boolean = false,
        ) = PortChange.classicPorts(configured, OWN, asked, legacy, emulator)
        // A port set - by service.adb.tcp.port, or persist.adb.tcp.port where
        // that is empty (configuredPort): that one alone - adbd listens there
        // and nowhere else.
        assertEquals(listOf(OWN), ports(PortReading.Set(OWN)))
        assertEquals(listOf(6_000), ports(PortReading.Set(6_000)))
        assertEquals(listOf(5555), ports(PortReading.Set(5555)))
        assertEquals(listOf(6_000), ports(PortReading.Set(6_000), emulator = true))
        // None set: nothing on a phone, where adbd then has no TCP port; 5555
        // on an emulator, adbd's default there with no USB (daemon/main.cpp).
        // Not the one asked for this boot: empty, the ask did not take.
        assertEquals(emptyList<Int>(), ports(PortReading.Set(0)))
        assertEquals(emptyList<Int>(), ports(PortReading.NotSet, asked = true, legacy = true))
        assertEquals(listOf(5555), ports(PortReading.Set(0), emulator = true))
        assertEquals(listOf(5555), ports(PortReading.NotSet, emulator = true))
        // No answer: the one JemRec asked for this boot, and 1.10's 5555 this
        // boot - nothing on a guess.
        assertEquals(emptyList<Int>(), ports(PortReading.Unknown))
        assertEquals(listOf(OWN), ports(PortReading.Unknown, asked = true))
        assertEquals(listOf(5555), ports(PortReading.Unknown, legacy = true))
        assertEquals(listOf(OWN, 5555), ports(PortReading.Unknown, asked = true, legacy = true))
        assertEquals(listOf(5555), ports(PortReading.Unknown, emulator = true))
        // No number picked yet, nothing asked: nothing.
        assertEquals(
            emptyList<Int>(),
            PortChange.classicPorts(PortReading.Unknown, null, asked = true, legacy = false, defaultPort = false),
        )
    }

    @Test fun onlyAnAdbdSeenStoppedSkipsTheProbe() {
        // Stopped, and USB debugging read off or unread: nothing answers
        // anyway (P3).
        assertTrue(StartWithoutWifi.adbdDown(AdbdState.State.STOPPED, Reading.OFF))
        assertTrue(StartWithoutWifi.adbdDown(AdbdState.State.STOPPED, Reading.UNKNOWN))
        // Stopped with USB debugging on, as the Honor after an unplug: a
        // computer may have closed the port first (P4).
        assertFalse(StartWithoutWifi.adbdDown(AdbdState.State.STOPPED, Reading.ON))
        // Running, whatever USB debugging reads - unread where the phone
        // hides it, off with Wireless debugging on - or on its way, or
        // unread itself: the probe says (P1, P2, P6).
        Reading.entries.forEach {
            assertFalse("$it", StartWithoutWifi.adbdDown(AdbdState.State.RUNNING, it))
            assertFalse("$it", StartWithoutWifi.adbdDown(AdbdState.State.UNKNOWN, it))
        }
    }
}
