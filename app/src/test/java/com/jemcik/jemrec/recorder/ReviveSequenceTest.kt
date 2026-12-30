package com.jemcik.jemrec.recorder

import com.jemcik.jemrec.adb.AdbTransport.ConnectOutcome
import com.jemcik.jemrec.recorder.Revive.Request
import com.jemcik.jemrec.recorder.StartWithoutWifi.PortStep
import com.jemcik.jemrec.system.AdbdState.State
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A revive's whole sequence under the recorder's lock (Revive.reviveLocked),
 * from the probe to the stand-down, on a phone of the test's own (FakePhone):
 * what it switches, connects and starts, in what order, and how long it waits
 * - the waits are the test's virtual time. As it is today; the parts nothing
 * could reach without adbd and a recorder, the connect on, included.
 */
class ReviveSequenceTest {

    private val wifiOff = "adb_wifi_enabled=0"
    private val wifiOn = "adb_wifi_enabled=1"

    /** One revive on [phone]: whether the recorder is up after it, and what
     *  its own connect found. */
    private suspend fun revive(
        phone: FakePhone,
        request: Request = Request.ROUTINE,
        onPortChange: (() -> Unit)? = null,
    ): Pair<Boolean, ConnectOutcome> {
        val found = Revive.Found()
        val up = Revive.reviveLocked(phone, onPortChange, request, found)
        return up to found.connect
    }

    private val started = listOf("start", "push", "stand down", "after start")

    /** A start where Wireless debugging is JemRec's: the recorder asked
     *  for it off once the session is closed, and the note gone with it. */
    private val startedAndOff = listOf("start", "push", "stand down", "wireless off", "still up?", "forget jemrecs", "after start")

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.ms() = testScheduler.currentTime

    @Test fun anUpToDateRecorderWithNoPortChangeIsLeftAsItIs() = runTest {
        val phone = FakePhone().apply { recorder = DaemonClient.Answer(2, "1a2b3c4d") }
        assertEquals(true to ConnectOutcome.NONE, revive(phone))
        // Its settings read, nothing to send: no line in the log.
        assertEquals(listOf("probe"), phone.did)
        assertEquals(1, phone.settingsLooks)
        assertTrue(phone.log.none { it.startsWith("revive: settings") })
        assertEquals(0L, ms())
    }

    /** 1.13.5's low 3: an Off lost to a busy recorder is sent again by the
     *  next revive that finds the recorder up - the keep-alive's - and said
     *  in the log; JemRec off or on, the same path. */
    @Test fun aSettingTheRecorderMissedIsSentAgainAndSaid() = runTest {
        val phone = FakePhone().apply {
            recorder = DaemonClient.Answer(2, "1a2b3c4d")
            settingsStale = "sent again: mode"
        }
        assertEquals(true to ConnectOutcome.NONE, revive(phone))
        assertEquals(listOf("probe"), phone.did)
        assertEquals("revive: settings sent again: mode", phone.log.last())
    }

    @Test fun switchedOnAndRefusedWhileTheRecorderIsUpItWaitsForAnAllowThenGivesUp() = runTest {
        // Only the port is at stake: the recorder is up and current.
        val phone = FakePhone().apply {
            recorder = DaemonClient.Answer(2, "1a2b3c4d")
            step = PortStep.OPEN
            wireless = false
            refusing = true
        }

        assertEquals(true to ConnectOutcome.NONE, revive(phone))

        // On, the four seconds adbd gets, then twenty for Allow; refused.
        assertEquals(listOf("probe", wifiOn, "note switched on", "note jemrecs", "note refused"), phone.did)
        assertEquals(24_000L, ms())
        assertTrue("revive: Wireless debugging TURN_ON" in phone.log)
        assertEquals("revive: Android refused Wireless debugging on this Wi-Fi", phone.log.last())
        assertTrue(phone.refused)
    }

    @Test fun anAllowWhileItWaitsGoesOnToOpenThePort() = runTest {
        val phone = FakePhone().apply {
            recorder = DaemonClient.Answer(2, "1a2b3c4d")
            step = PortStep.OPEN
            wireless = false
            refusing = true
            connects += listOf(ConnectOutcome.CONNECTED, ConnectOutcome.CONNECTED)
        }
        // The user taps Allow ten seconds in.
        launch {
            delay(10_000)
            phone.refusing = false
            phone.wireless = true
        }
        var portChange = 0

        val (up, connect) = revive(phone, onPortChange = { portChange++ })

        assertTrue(up)
        // Its connect is the one after adbd's restart, on the port.
        assertEquals(ConnectOutcome.CONNECTED, connect)
        assertEquals(1, portChange)
        assertEquals(
            listOf(
                "probe", wifiOn, "note switched on", "note jemrecs", "autoConnect 5000",
                "note armed", "restart tcpip:62817", "close", "connect 62817",
            ) + startedAndOff,
            phone.did,
        )
        assertTrue("revive: port 62817 opened" in phone.log)
    }

    @Test fun aCallThatComesWhileItWaitsForAnAllowLeavesThePortForLater() = runTest {
        val phone = FakePhone().apply {
            recorder = DaemonClient.Answer(2, "1a2b3c4d")
            step = PortStep.OPEN
            wireless = false
            refusing = true
            connects += ConnectOutcome.CONNECTED
        }
        // A call answered eight seconds in, Allow tapped at ten.
        launch {
            delay(8_000)
            phone.call = true
            delay(2_000)
            phone.refusing = false
            phone.wireless = true
        }
        var portChange = 0

        val (up, _) = revive(phone, onPortChange = { portChange++ })

        // Connected, and adbd left alone: its restart would take the recorder
        // from the call. The change is the next revive's, and so is
        // Wireless debugging's off.
        assertTrue(up)
        assertEquals(0, portChange)
        assertEquals(listOf("probe", wifiOn, "note switched on", "note jemrecs", "autoConnect 5000") + started, phone.did)
        // Started afresh: its settings come with the push after the start.
        assertEquals(0, phone.settingsLooks)
        assertTrue("revive: the port left as it is: a call came" in phone.log)
        assertTrue("revive: Wireless debugging left on: a call is up; asked at the next look" in phone.log)
        assertTrue(phone.wireless)
        assertTrue(phone.jemRecs)
    }

    @Test fun aSwitchFlippedBackWhileItWaitsForAnAllowLeavesThePortAlone() = runTest {
        val phone = FakePhone().apply {
            recorder = DaemonClient.Answer(2, "1a2b3c4d")
            step = PortStep.OPEN
            wireless = false
            refusing = true
            connects += ConnectOutcome.CONNECTED
        }
        // Flipped back eight seconds in, with Android's question still up:
        // nothing to change now, so the flip asks for no revive. Allow at ten.
        launch {
            delay(8_000)
            phone.step = PortStep.LEAVE
            delay(2_000)
            phone.refusing = false
            phone.wireless = true
        }
        var portChange = 0

        val (up, _) = revive(phone, onPortChange = { portChange++ })

        // Connected, and adbd left alone: the switch no longer asks for the port.
        assertTrue(up)
        assertEquals(0, portChange)
        assertEquals(listOf("probe", wifiOn, "note switched on", "note jemrecs", "autoConnect 5000") + startedAndOff, phone.did)
        assertTrue("revive: the port left as it is: the switch or the port moved" in phone.log)
    }

    @Test fun aRoutineReviveSwitchesOffAndOnOncePerConnection() = runTest {
        // Both switches on and adbd stopped: after a restart of the Honor.
        val phone = FakePhone().apply {
            adbd[0] = State.STOPPED
            connects += ConnectOutcome.CONNECTED
        }

        assertEquals(true to ConnectOutcome.CONNECTED, revive(phone))

        // Two seconds for an adbd starting by itself, then off, a second,
        // on - which starts it - and four seconds for it to advertise.
        assertEquals(
            listOf("probe", wifiOff, wifiOn, "forget cable", "note switched on", "autoConnect 5000") + started,
            phone.did,
        )
        assertEquals(7_000L, ms())
        assertTrue("revive: adbd STOPPED" in phone.log)
        assertTrue("revive: Wireless debugging CYCLE" in phone.log)

        // Stopped again on the same connection: left alone, and down.
        phone.did.clear()
        phone.adbd[0] = State.STOPPED
        phone.connected = false
        assertEquals(false to ConnectOutcome.NOT_FOUND, revive(phone))
        assertEquals(listOf("probe", "autoConnect 5000"), phone.did)
        assertTrue("revive: Wireless debugging LEAVE" in phone.log)

        // The user's Tap to start again is not held to that.
        phone.did.clear()
        phone.connects += ConnectOutcome.CONNECTED
        assertEquals(true to ConnectOutcome.CONNECTED, revive(phone, Request.USER))
        assertEquals(listOf(wifiOff, wifiOn), phone.did.filter { it.startsWith("adb_wifi") })
    }

    @Test fun aCableThatStoppedAdbdHasItSwitchedOffAndOnEvenAfterOneHere() = runTest {
        val phone = FakePhone().apply {
            cable = true
            switchedOn = true
            adbd[0] = State.STOPPED
            connects += ConnectOutcome.CONNECTED
        }

        assertTrue(revive(phone).first)

        // No wait for an adbd starting by itself: a cable's is not.
        assertEquals(
            listOf("probe", wifiOff, wifiOn, "forget cable", "note switched on", "autoConnect 5000") + started,
            phone.did,
        )
        assertEquals(5_000L, ms())
        assertFalse(phone.cable)
    }

    @Test fun nothingAdvertisedWithAdbdUnreadableIsSwitchedOffAndOnOnceThenLookedForAgain() = runTest {
        val phone = FakePhone().apply {
            adbd[0] = State.UNKNOWN
            connects += listOf(ConnectOutcome.NOT_FOUND, ConnectOutcome.CONNECTED)
        }

        assertEquals(true to ConnectOutcome.CONNECTED, revive(phone))

        assertEquals(
            listOf(
                "probe", "autoConnect 5000", wifiOff, wifiOn, "forget cable", "note switched on", "autoConnect 5000",
            ) + started,
            phone.did,
        )
        assertTrue("revive: nothing found, adbd unreadable; switching off and on once on this Wi-Fi" in phone.log)

        // Once on this connection.
        phone.did.clear()
        phone.connected = false
        assertEquals(false to ConnectOutcome.NOT_FOUND, revive(phone))
        assertEquals(listOf("probe", "autoConnect 5000"), phone.did)
    }

    /** The same phone, but what answered was not shown to be its shell
     *  (UNPROVED, 1.14): something took the key, so no missing server is
     *  started by an off and on - the switch is left as it is. */
    @Test fun aSessionNotShownToBeTheShellIsNotSwitchedOffAndOn() = runTest {
        val phone = FakePhone().apply {
            adbd[0] = State.UNKNOWN
            connects += ConnectOutcome.UNPROVED
        }

        assertEquals(false to ConnectOutcome.UNPROVED, revive(phone))

        assertEquals(listOf("probe", "autoConnect 5000"), phone.did)
        assertFalse(phone.log.any { "switching off and on" in it })
        assertTrue(phone.log.toString(), phone.log.any { it.startsWith("revive: no ADB session (UNPROVED)") })
    }

    @Test fun allowThisWifiAsksAgainLooksTwentySecondsAndNotesACancel() = runTest {
        // Refused here before; Android 12 keeps the switch off while it asks,
        // and after Cancel.
        val phone = FakePhone().apply {
            refused = true
            refusing = true
        }

        assertEquals(false to ConnectOutcome.NOT_FOUND, revive(phone, Request.ALLOW_WIFI))

        // Off and on whatever else, the refusal forgotten first; no refusal
        // noted while the user may be answering; the connect looks twenty
        // seconds; then, still off, Cancel is noted.
        assertEquals(
            listOf(
                "probe", "forget refused", wifiOff, wifiOn, "forget cable", "note switched on",
                "autoConnect 20000", "note refused",
            ),
            phone.did,
        )
        assertEquals(1_000L + 4_000L, ms())
        assertTrue(phone.refused)
    }

    @Test fun aCloseOfThePortIsNotMadeOverTheConnectionThatCameOverIt() = runTest {
        val phone = FakePhone().apply {
            step = PortStep.CLOSE
            // JemRec's own port, set, and the connect fell back on it.
            own = FakePhone.OWN_PORT
            configured = FakePhone.OWN_PORT
            autoPort = FakePhone.OWN_PORT
            connects += ConnectOutcome.CONNECTED
        }

        assertTrue(revive(phone).first)

        assertEquals(listOf("probe", "autoConnect 5000") + started, phone.did)
        // Wireless debugging on: its port was there, and not taken.
        assertTrue(phone.log.toString(), "revive: port 62817 left open: connected over it, Wireless debugging's port not taken" in phone.log)

        // Off, and Android not having it on this Wi-Fi: none to take.
        val off = FakePhone().apply {
            step = PortStep.CLOSE
            wireless = false
            refusing = true
            own = FakePhone.OWN_PORT
            configured = FakePhone.OWN_PORT
            autoPort = FakePhone.OWN_PORT
            connects += ConnectOutcome.CONNECTED
        }
        assertTrue(revive(off).first)
        assertTrue(off.log.toString(), "revive: port 62817 left open: connected over it, no Wireless debugging here" in off.log)
    }

    /** A session over the port already up - a computer's, or a test's - is
     *  left as it is too, and the note says so, not that Wireless debugging
     *  is missing (the Honor, 2026-11-28). */
    @Test fun aCloseIsNotMadeOverASessionAlreadyUpOnThePort() = runTest {
        val phone = FakePhone().apply {
            step = PortStep.CLOSE
            own = FakePhone.OWN_PORT
            configured = FakePhone.OWN_PORT
            connected = true
            connectedPort = FakePhone.OWN_PORT
        }

        assertTrue(revive(phone).first)

        assertFalse(phone.did.any { it.startsWith("autoConnect") })
        assertTrue("revive: port 62817 left open: connected over it, a session over it already up" in phone.log)
    }

    @Test fun aCloseOverWirelessDebuggingIsMadeAndReadBack() = runTest {
        val phone = FakePhone().apply {
            step = PortStep.CLOSE
            own = FakePhone.OWN_PORT
            configured = FakePhone.OWN_PORT
            connects += listOf(ConnectOutcome.CONNECTED, ConnectOutcome.CONNECTED)
        }
        var portChange = 0

        assertTrue(revive(phone, onPortChange = { portChange++ }).first)

        assertEquals(1, portChange)
        assertEquals(
            listOf("probe", "autoConnect 5000", "restart usb:", "close", "note closed", "autoConnect 5000") + started,
            phone.did,
        )
        assertTrue("revive: port 62817 closed" in phone.log)
    }

    /** 1.14: getprop not answering after adbd's restart (past its 2 s) is
     *  neither the port set nor none: the open is read back by adbd
     *  answering on the port, and the close by its silence. */
    @Test fun anUnreadPropertyAfterTheRestartGoesByThePort() = runTest {
        val open = FakePhone().apply {
            step = PortStep.OPEN
            unreadableAfterRestart = true
            connects += listOf(ConnectOutcome.CONNECTED, ConnectOutcome.CONNECTED)
        }
        assertTrue(revive(open).first)
        assertTrue("revive: port 62817 opened" in open.log)
        assertTrue("note open failed" !in open.did)

        val close = FakePhone().apply {
            step = PortStep.CLOSE
            own = FakePhone.OWN_PORT
            configured = FakePhone.OWN_PORT
            unreadableAfterRestart = true
            connects += listOf(ConnectOutcome.CONNECTED, ConnectOutcome.CONNECTED)
        }
        assertTrue(revive(close).first)
        assertTrue("revive: port 62817 closed" in close.log)
    }

    @Test fun offWifiWithThePortOpenItConnectsOverIt() = runTest {
        val phone = FakePhone().apply {
            wifi = false
            ready = true
            own = FakePhone.OWN_PORT
            configured = FakePhone.OWN_PORT
            answers = true
            connects += listOf(ConnectOutcome.REFUSED, ConnectOutcome.REFUSED, ConnectOutcome.CONNECTED)
        }

        // A connect to a port says no result of its own (Revive.Found).
        assertEquals(true to ConnectOutcome.NONE, revive(phone))

        // Three tries a second apart; Wireless debugging left as it is.
        assertEquals(listOf("probe", "connect 62817", "connect 62817", "connect 62817") + started, phone.did)
        assertEquals(2_000L, ms())
        assertTrue("revive: connecting on port 62817, no Wi-Fi" in phone.log)
    }

    @Test fun offWifiWithoutThePortItStopsBeforeAnything() = runTest {
        val phone = FakePhone().apply { wifi = false }
        assertEquals(false to ConnectOutcome.NONE, revive(phone))
        assertEquals(listOf("probe"), phone.did)
        assertEquals("revive: not on Wi-Fi", phone.log.last())
    }

    @Test fun anOldBuildUpWithNoSessionToReplaceItOverCountsAsUp() = runTest {
        val phone = FakePhone().apply {
            recorder = DaemonClient.Answer(2, "00000000")
            currentBuild = false
        }

        assertEquals(true to ConnectOutcome.NOT_FOUND, revive(phone))

        // No start: there is no session to start the next one over.
        assertEquals(listOf("probe", "autoConnect 5000"), phone.did)
    }

    @Test fun beforeSetupNothingIsWrittenAndNothingConnects() = runTest {
        val phone = FakePhone().apply {
            setUp = false
            usb = com.jemcik.jemrec.system.GlobalSettings.Reading.OFF
        }
        assertEquals(false to ConnectOutcome.NONE, revive(phone))
        assertEquals(listOf("probe"), phone.did)
    }

    @Test fun setUpTheShieldGoesBackOnFirstEvenWithTheRecorderUp() = runTest {
        val phone = FakePhone().apply {
            usb = com.jemcik.jemrec.system.GlobalSettings.Reading.OFF
            recorder = DaemonClient.Answer(2, "1a2b3c4d")
        }
        assertTrue(revive(phone).first)
        assertEquals(listOf("adb_enabled=1", "probe"), phone.did)
    }

    /** Where USB debugging may be hidden - Android 17, or a phone whose user
     *  said Developer options are on while they read 0 (#208) - it is
     *  written on at every revive: there is no telling whether it drifted. */
    @Test fun setUpTheShieldIsWrittenWhereUsbDebuggingMayBeHidden() = runTest {
        val phone = FakePhone().apply {
            usb = com.jemcik.jemrec.system.GlobalSettings.Reading.UNKNOWN
            recorder = DaemonClient.Answer(2, "1a2b3c4d")
        }
        assertTrue(revive(phone).first)
        assertEquals(listOf("adb_enabled=1", "probe"), phone.did)
    }

    /** 1.14: a note of JemRec's port standing where adbd's property names
     *  none - the restart that would set it never took - is forgotten at
     *  the revive's first step, under its lock and before anything it does
     *  (StartWithoutWifi.notesStale); one the property bears out stays. */
    @Test fun aPortNoteThePropertyDeniesIsForgottenFirst() = runTest {
        val phone = FakePhone().apply {
            recorder = DaemonClient.Answer(2, "1a2b3c4d")
            own = FakePhone.OWN_PORT
            armed = true
            reading = StartWithoutWifi.PortReading.NotSet
        }
        assertTrue(revive(phone).first)
        assertEquals(listOf("note closed", "probe"), phone.did)
        assertEquals(false, phone.armed)

        val kept = FakePhone().apply {
            recorder = DaemonClient.Answer(2, "1a2b3c4d")
            own = FakePhone.OWN_PORT
            armed = true
            reading = StartWithoutWifi.PortReading.Set(FakePhone.OWN_PORT)
        }
        assertTrue(revive(kept).first)
        assertEquals(listOf("probe"), kept.did)
        assertEquals(true, kept.armed)

        // A property that did not answer is no reason to forget it.
        val unread = FakePhone().apply {
            recorder = DaemonClient.Answer(2, "1a2b3c4d")
            own = FakePhone.OWN_PORT
            armed = true
            reading = StartWithoutWifi.PortReading.Unknown
        }
        assertTrue(revive(unread).first)
        assertEquals(listOf("probe"), unread.did)
    }

    @Test fun aFailedStartIsDownAndStandsNothingDown() = runTest {
        val phone = FakePhone().apply {
            connects += ConnectOutcome.CONNECTED
            startResult = Result.failure(IllegalStateException("daemon did not start listening"))
        }
        assertEquals(false to ConnectOutcome.CONNECTED, revive(phone))
        assertEquals(listOf("probe", "autoConnect 5000", "start"), phone.did)
        assertEquals("revive: start failed: daemon did not start listening", phone.log.last())
    }

    /** What a revive found is its last own look's, the ones after the port's
     *  change with it; a connect on the port leaves it as it was. The alerts
     *  count its refusals (RecorderHealth). */
    @Test fun whatAReviveFoundIsItsLastOwnLooks() = runTest {
        // Closed, and Wireless debugging turns JemRec away after it.
        val close = FakePhone().apply {
            step = PortStep.CLOSE
            own = FakePhone.OWN_PORT
            configured = FakePhone.OWN_PORT
            connects += ConnectOutcome.CONNECTED
            connects += List(PortChange.PORT_RECONNECTS) { ConnectOutcome.REFUSED }
        }
        assertEquals(ConnectOutcome.REFUSED, revive(close).second)

        // Opened, and connected on the port: the look before it stands.
        val open = FakePhone().apply {
            step = PortStep.OPEN
            connects += listOf(ConnectOutcome.CONNECTED, ConnectOutcome.CONNECTED)
        }
        assertEquals(true to ConnectOutcome.CONNECTED, revive(open))

        // Opened, the port turning JemRec away: the looks after it.
        val turnedAway = FakePhone().apply {
            step = PortStep.OPEN
            connects += ConnectOutcome.CONNECTED
            connects += List(PortChange.PORT_RECONNECTS) { ConnectOutcome.REFUSED }
            connects += List(PortChange.PORT_RECONNECTS) { ConnectOutcome.UNPROVED }
        }
        assertEquals(ConnectOutcome.UNPROVED, revive(turnedAway).second)
    }

    @Test fun anOpenAdbdDoesNotKeepIsNotedAndNotAskedForAgain() = runTest {
        val phone = FakePhone().apply {
            step = PortStep.OPEN
            keepsPort = false
            connects += listOf(ConnectOutcome.CONNECTED, ConnectOutcome.CONNECTED)
        }

        assertTrue(revive(phone).first)

        // Asked for JemRec's number, noted before the ask; the property never
        // said it, and that is noted for the rest of this boot.
        assertEquals(
            listOf("probe", "autoConnect 5000", "note armed", "restart tcpip:62817", "close", "note open failed", "autoConnect 5000") +
                started,
            phone.did,
        )
        assertTrue("revive: port 62817 not opened; not asked again this boot" in phone.log)
    }

    @Test fun anOpenWhosePropertyLagsIsOpened() = runTest {
        // adbd back on JemRec's number, its property still empty: opened, as
        // main read it, and the start goes over the port (1.14's review
        // round 1; CallVault's LoopbackArmWait measured the lag).
        val phone = FakePhone().apply {
            step = PortStep.OPEN
            propertyLags = true
            connects += listOf(ConnectOutcome.CONNECTED, ConnectOutcome.CONNECTED)
        }

        assertTrue(revive(phone).first)

        assertEquals(
            listOf("probe", "autoConnect 5000", "note armed", "restart tcpip:62817", "close", "connect 62817") + started,
            phone.did,
        )
        assertTrue(phone.log.toString(), "revive: port 62817 opened" in phone.log)
    }

    @Test fun offWifiItStartsOverAPortSomeoneElseOpened() = runTest {
        // Tasker's ADB Wifi on its own number, or a computer's 5555: JemRec's
        // number picked long ago, but not the one set.
        val phone = FakePhone().apply {
            wifi = false
            ready = true
            own = FakePhone.OWN_PORT
            configured = 6_000
            answers = true
            connects += ConnectOutcome.CONNECTED
        }

        assertEquals(true to ConnectOutcome.NONE, revive(phone))

        assertEquals(listOf("probe", "connect 6000") + started, phone.did)
        assertTrue("revive: connecting on port 6000, no Wi-Fi" in phone.log)
    }

    @Test fun offWifiThePortSetRefusingItNoOtherIsTried() = runTest {
        // adbd listens on the port set alone, and only a port adbd's own
        // properties name is dialled (PortChange.classicPorts). Three tries on
        // the port set, a second apart, and no more.
        val phone = FakePhone().apply {
            wifi = false
            ready = true
            own = FakePhone.OWN_PORT
            configured = FakePhone.OWN_PORT
            answers = true
            connects += listOf(ConnectOutcome.REFUSED, ConnectOutcome.REFUSED, ConnectOutcome.REFUSED, ConnectOutcome.CONNECTED)
        }

        assertEquals(false, revive(phone).first)

        assertEquals(listOf("probe", "connect 62817", "connect 62817", "connect 62817"), phone.did)
    }

    @Test fun offWifiEveryPortTriedSaysItsOwnFailure() = runTest {
        // The property unread: JemRec's number, asked for this boot, then
        // 5555 (here the emulator's). Both turned away, each its own way:
        // the note names both, not 5555's alone (review round 1 of 1.11).
        val phone = FakePhone().apply {
            wifi = false
            ready = true
            own = FakePhone.OWN_PORT
            configured = null
            armed = true
            emulator = true
            answers = true
            connects += listOf(ConnectOutcome.REFUSED, ConnectOutcome.REFUSED, ConnectOutcome.REFUSED, ConnectOutcome.NOT_FOUND)
        }

        assertEquals(false, revive(phone).first)

        assertEquals(listOf("probe", "connect 62817", "connect 62817", "connect 62817", "connect 5555"), phone.did)
        assertTrue(
            phone.log.toString(),
            "revive: no ADB session (NONE): port 62817: IOException: no adbd (REFUSED); " +
                "port 5555: IOException: no adbd (NOT_FOUND)" in phone.log,
        )
        // One port: its failure as it came.
        val one = FakePhone().apply { answers = true; configured = null }
        assertEquals("no adbd (NOT_FOUND)", PortChange.connectOnPort(one, listOf(5_555)).exceptionOrNull()?.message)
        // Connected on the second: no failure.
        val second = FakePhone().apply {
            answers = true
            configured = null
            connects += listOf(ConnectOutcome.REFUSED, ConnectOutcome.REFUSED, ConnectOutcome.REFUSED, ConnectOutcome.CONNECTED)
        }
        assertTrue(PortChange.connectOnPort(second, listOf(FakePhone.OWN_PORT, 5_555)).isSuccess)
    }

    /** AdbTransport.connect's own words kept; libadb's under its wrapping. */
    @Test fun aConnectsFailureInWords() {
        assertEquals(
            "connect refused by adbd at 127.0.0.1:5555",
            PortChange.wordsOf(IllegalStateException("connect refused by adbd at 127.0.0.1:5555")),
        )
        assertEquals(
            "ConnectException: ECONNREFUSED",
            PortChange.wordsOf(java.io.IOException().initCause(java.net.ConnectException("ECONNREFUSED"))),
        )
    }
}
