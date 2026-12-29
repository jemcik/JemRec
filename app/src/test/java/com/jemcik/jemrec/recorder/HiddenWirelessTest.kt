package com.jemcik.jemrec.recorder

import com.jemcik.jemrec.adb.AdbTransport.ConnectOutcome
import com.jemcik.jemrec.adb.ServerLook
import com.jemcik.jemrec.recorder.DaemonClient.WirelessOff
import com.jemcik.jemrec.recorder.Revive.Request
import com.jemcik.jemrec.recorder.StartWithoutWifi.PortStep
import com.jemcik.jemrec.system.AdbdState.State
import com.jemcik.jemrec.system.GlobalSettings
import com.jemcik.jemrec.system.GlobalSettings.Reading
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A revive on a phone that hides Wireless debugging's switch from apps, as
 * Android 17 QPR2 does (#244; tmp/issue-244/PLAN.md, whose state-table row
 * each test names). A user's switch stays on through a start, JemRec's own
 * goes off after it as on any phone, and no hidden 0 is taken for a refusal.
 *
 * Each on both kinds of hiding: QPR2's, which tells a process the truth once
 * a change is counted, and one that never does.
 */
class HiddenWirelessTest {

    /**
     * [phone] with the switch hidden. With [hole], as SettingsProvider hides
     * it on android17-qpr2-release: a process's first read is hidden, and
     * kept until a change is counted - another value, or another writer's 1
     * over a 1 (SettingsState.Setting.update) - after which it reads the
     * truth. [writer] is who wrote it last.
     */
    private class Hiding(val phone: FakePhone, val hole: Boolean, var writer: String) : ReviveWorld by phone {
        private var seen: Reading? = null

        /** JemRec's process ended, and another began. */
        fun newProcess() {
            seen = null
            phone.did.clear()
            phone.log.clear()
            phone.connected = false
        }

        private fun counted() {
            if (hole) seen = if (phone.wireless) Reading.ON else Reading.UNKNOWN
        }

        override fun read(setting: String): Reading {
            if (setting != GlobalSettings.ADB_WIFI_ENABLED) return phone.read(setting)
            return seen ?: Reading.UNKNOWN.also { seen = it }
        }

        override fun write(setting: String, on: Boolean): Boolean {
            if (setting != GlobalSettings.ADB_WIFI_ENABLED) return phone.write(setting, on)
            val before = phone.wireless
            return phone.write(setting, on).also {
                if (phone.wireless != before || writer != JEMREC) counted()
                writer = JEMREC
            }
        }

        override suspend fun wirelessOff(): WirelessOff? = phone.wirelessOff().also {
            if (it == WirelessOff.SWITCHED_OFF) {
                writer = "shell"
                counted()
            }
        }

        override suspend fun restartAdbd(service: String): Result<String> {
            val before = phone.wireless
            return phone.restartAdbd(service).also {
                if (phone.wireless != before) {
                    writer = "android"
                    counted()
                }
            }
        }
    }

    private val wifiOff = "adb_wifi_enabled=0"
    private val wifiOn = "adb_wifi_enabled=1"
    private val look = "server?"
    private val started = listOf("start", "push", "stand down", "after start")
    private val startedAndOff = listOf("start", "push", "stand down", "wireless off", "still up?", "forget jemrecs", "after start")
    private val up = DaemonClient.Answer(2, "1a2b3c4d")

    private fun onEachHiding(writer: String = "settings", phone: () -> FakePhone, test: suspend TestScope.(Hiding, FakePhone) -> Unit) {
        for (hole in listOf(true, false)) runTest {
            val p = phone()
            test(Hiding(p, hole, writer), p)
        }
    }

    private suspend fun revive(w: ReviveWorld, request: Request = Request.ROUTINE): Boolean =
        Revive.reviveLocked(w, null, request, Revive.Found())

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.ms() = testScheduler.currentTime

    /** Row 1, #244: the user's, on, and the recorder and JemRec's process
     *  gone. 1.29.1 switched it "on", noted it as JemRec's, and the recorder
     *  switched it off. */
    @Test fun theUsersIsFoundByItsServerAndLeftOn() = onEachHiding(
        phone = { FakePhone().apply { connects += ConnectOutcome.CONNECTED } },
    ) { w, phone ->
        assertTrue(revive(w))

        assertEquals(listOf("probe", look, "autoConnect 5000") + started, phone.did)
        assertTrue(phone.wireless)
        assertFalse(phone.jemRecs)
        assertTrue("revive: Wireless debugging cannot be read; its server answers: it is on" in phone.log)
        assertTrue("revive: Wireless debugging LEAVE" in phone.log)
    }

    /** Row 1: JemRec's own, left on - a start that failed, then a new
     *  process: its note stands, and it goes off once the recorder is up. */
    @Test fun jemRecsOwnLeftOnIsFoundAndSwitchedOffAfterTheStart() = onEachHiding(
        writer = JEMREC,
        phone = { FakePhone().apply { connects += ConnectOutcome.CONNECTED; jemRecs = true } },
    ) { w, phone ->
        assertTrue(revive(w))

        assertEquals(listOf("probe", look, "autoConnect 5000") + startedAndOff, phone.did)
        assertFalse(phone.wireless)
        assertFalse(phone.refused)
    }

    /** Row 2: off, the ordinary start: switched on, JemRec's, off after. */
    @Test fun offItIsSwitchedOnForTheStartAndOffAfter() = onEachHiding(
        writer = "shell",
        phone = { FakePhone().apply { wireless = false; connects += ConnectOutcome.CONNECTED } },
    ) { w, phone ->
        assertTrue(revive(w))

        assertEquals(
            listOf("probe", look, wifiOn, "note switched on", "note jemrecs", "autoConnect 5000") + startedAndOff,
            phone.did,
        )
        assertFalse(phone.wireless)
        assertFalse(phone.refused)
    }

    /** Rows 1 and 3: 1.29.1 took the 0 it read back after such a switch-on
     *  for a refusal, and the next death of the recorder on that Wi-Fi left
     *  it down. A note an update finds standing goes the same way. */
    @Test fun noRefusalIsTakenFromAHiddenReadingAndAnOldNoteOfOneGoes() = onEachHiding(
        writer = JEMREC,
        phone = { FakePhone().apply { wireless = false; refused = true; connects += ConnectOutcome.CONNECTED } },
    ) { w, phone ->
        assertTrue(revive(w))
        assertFalse(phone.refused)

        // The recorder dies again, in a process of its own.
        w.newProcess()
        phone.recorder = null
        phone.connects += ConnectOutcome.CONNECTED
        assertTrue(revive(w))
        assertTrue(phone.did.containsAll(started))
        assertFalse(phone.refused)
        assertFalse("note refused" in phone.did)
    }

    /** Row 4: hidden, with adbd stopped: only an off and on starts it, once
     *  per connection for a routine revive, and it is JemRec's then. No look:
     *  a stopped adbd has no server. */
    @Test fun aStoppedAdbdIsStartedByOneOffAndOn() = onEachHiding(
        phone = { FakePhone().apply { adbd[0] = State.STOPPED; connects += ConnectOutcome.CONNECTED } },
    ) { w, phone ->
        assertTrue(revive(w))

        assertEquals(
            listOf("probe", wifiOff, wifiOn, "forget cable", "note switched on", "note jemrecs", "autoConnect 5000") +
                startedAndOff,
            phone.did,
        )
    }

    /** Row 4: done once already on this connection, a routine revive only
     *  switches it on; one the user asked for does it again. */
    @Test fun aStoppedAdbdIsNotSwitchedOffAndOnAgainByARoutineRevive() {
        fun step(request: Request, here: Boolean) = Revive.wirelessDebuggingStep(
            cableStoppedAdbd = false, wireless = Reading.UNKNOWN, onWifi = true, adbdStopped = true,
            switchedOnHere = here, request = request,
        )
        assertEquals(Revive.WirelessStep.CYCLE, step(Request.ROUTINE, here = false))
        assertEquals(Revive.WirelessStep.TURN_ON, step(Request.ROUTINE, here = true))
        assertEquals(Revive.WirelessStep.CYCLE, step(Request.USER, here = true))
    }

    /** Every cable is noted, whatever adbd reads (CableWatch.notesStoppedAdbd):
     *  with adbd running, the user's is found by its server, switched off and
     *  on as on any phone, and stays the user's. */
    @Test fun aCableNotedWithAdbdRunningLeavesTheUsersOnAsTheirs() = onEachHiding(
        phone = { FakePhone().apply { cable = true; connects += ConnectOutcome.CONNECTED } },
    ) { w, phone ->
        assertTrue(revive(w))
        assertEquals(
            listOf("probe", look, wifiOff, wifiOn, "forget cable", "note switched on", "autoConnect 5000") + started,
            phone.did,
        )
        assertTrue(phone.wireless)
        assertFalse(phone.jemRecs)
    }

    /** Row 4: a cable stopped adbd. */
    @Test fun aCablesStopIsUndoneByAnOffAndOn() = onEachHiding(
        phone = { FakePhone().apply { cable = true; adbd[0] = State.STOPPED; connects += ConnectOutcome.CONNECTED } },
    ) { w, phone ->
        assertTrue(revive(w))
        assertTrue(phone.did.containsAll(listOf(wifiOff, wifiOn, "forget cable") + started))
    }

    /** An adbd still starting has no server yet: it is waited for first, and
     *  the user's switch, which started it, found on. */
    @Test fun theServerIsLookedForOnceAdbdHasStarted() = onEachHiding(
        phone = {
            FakePhone().apply {
                adbd.clear()
                adbd += listOf(State.STOPPED, State.STOPPED, State.RUNNING)
                connects += ConnectOutcome.CONNECTED
            }
        },
    ) { w, phone ->
        assertTrue(revive(w))
        assertEquals(listOf("probe", look, "autoConnect 5000") + started, phone.did)
        assertTrue(phone.wireless)
    }

    /** Row 5: a Wi-Fi Android has not allowed: switched on, nothing found,
     *  no refusal noted; the header's words are RecorderHealthTest's. */
    @Test fun aWifiNotAllowedIsNoRefusal() = onEachHiding(
        phone = { FakePhone().apply { allowed = false } },
    ) { w, phone ->
        assertFalse(revive(w))

        assertEquals(listOf("probe", look, wifiOn, "note switched on", "note jemrecs", "autoConnect 5000"), phone.did)
        assertTrue(phone.switchedOn)
        assertFalse(phone.refused)
    }

    /** Row 20, the limit: the user's, on, on a Wi-Fi Android has not allowed,
     *  has no server, and is taken for off and noted as JemRec's: it goes off
     *  after the next start, once. Switched on again, it is left on. */
    @Test fun theUsersOnAWifiNotAllowedGoesOffOnce() = onEachHiding(
        phone = { FakePhone().apply { allowed = false } },
    ) { w, phone ->
        assertFalse(revive(w))
        assertTrue(phone.jemRecs)

        phone.allowed = true
        w.newProcess()
        phone.connects += ConnectOutcome.CONNECTED
        assertTrue(revive(w))
        assertFalse(phone.wireless)
        assertFalse(phone.jemRecs)

        phone.wireless = true
        phone.recorder = null
        w.newProcess()
        phone.connects += ConnectOutcome.CONNECTED
        assertTrue(revive(w))
        assertTrue(phone.wireless)
    }

    /** The same limit for a server the look missed, twice over
     *  (ServerLookTest has the second look). */
    @Test fun theUsersWhoseServerWasMissedGoesOffOnce() = onEachHiding(
        phone = { FakePhone().apply { looks += ServerLook.NONE; connects += ConnectOutcome.CONNECTED } },
    ) { w, phone ->
        assertTrue(revive(w))
        assertFalse(phone.wireless)
        assertFalse(phone.jemRecs)
    }

    /** Row 6: loopback dropped for JemRec. A recorder that is up reads as
     *  down, and nothing can be reached: the switch is not written and not
     *  noted, or the next look that finds the recorder up would switch the
     *  user's off with nothing started. */
    @Test fun withLoopbackDroppedTheSwitchIsLeftAloneAndNotNoted() = onEachHiding(
        phone = { FakePhone().apply { recorder = up; loopbackDropped = true } },
    ) { w, phone ->
        assertFalse(revive(w))
        assertEquals(listOf("probe", look, "autoConnect 5000"), phone.did)
        assertFalse(phone.jemRecs)

        phone.loopbackDropped = false
        assertTrue(revive(w))
        assertTrue(phone.wireless)
        assertFalse("wireless off" in phone.did)
    }

    /** The look goes by one closed port's silence: where only that was
     *  dropped, the connect lands and the recorder starts, the switch as it
     *  was - also with a cable noted, which would have it off and on. */
    @Test fun aLookThatSaysDroppedEndsNoStart() {
        for (cableNoted in listOf(false, true)) onEachHiding(
            phone = {
                FakePhone().apply {
                    cable = cableNoted
                    looks += ServerLook.BLOCKED
                    connects += ConnectOutcome.CONNECTED
                }
            },
        ) { w, phone ->
            assertTrue(revive(w))
            assertEquals(listOf("probe", look, "autoConnect 5000") + started, phone.did)
            assertTrue(phone.wireless)
            assertFalse(phone.jemRecs)
        }
    }

    /** And with the recorder up and only the port to change, nothing found:
     *  the recorder is still there, so no failure. */
    @Test fun aLookThatSaysDroppedWithTheRecorderUpIsNoFailure() = onEachHiding(
        phone = { FakePhone().apply { recorder = up; step = PortStep.OPEN; answers = true; looks += ServerLook.BLOCKED } },
    ) { w, phone ->
        assertTrue(revive(w))
        assertTrue(phone.wireless)
        assertFalse(phone.jemRecs)
        assertFalse("start" in phone.did)
    }

    /** Row 5's tap, Allow this Wi-Fi: off and on, so that Android asks; it is
     *  JemRec's, and off again once the recorder is up. */
    @Test fun allowThisWifiSwitchesItOffAndOnAndOffAfter() = onEachHiding(
        phone = { FakePhone().apply { allowed = false; connects += ConnectOutcome.CONNECTED } },
    ) { w, phone ->
        assertTrue(revive(w, Request.ALLOW_WIFI))
        assertTrue(phone.did.toString(), phone.did.containsAll(listOf("forget refused", wifiOff, wifiOn, "autoConnect 20000")))
        assertFalse(phone.wireless)
        assertFalse(phone.refused)
    }

    /** Asked for, it is done whatever the look says: with the look dropped it
     *  waited 20 s for a question that never came up (review round 2). */
    @Test fun allowThisWifiAsksThoughTheLookSaysDropped() = onEachHiding(
        phone = { FakePhone().apply { allowed = false; looks += ServerLook.BLOCKED; connects += ConnectOutcome.CONNECTED } },
    ) { w, phone ->
        assertTrue(revive(w, Request.ALLOW_WIFI))
        assertTrue(phone.did.toString(), phone.did.containsAll(listOf(wifiOff, wifiOn, "autoConnect 20000")))
        // As with no server found: JemRec's, so off again after the start.
        assertTrue(phone.did.toString(), "note jemrecs" in phone.did)
    }

    /** And cancelled: no refusal is noted, as Android 17 leaves it on. */
    @Test fun allowThisWifiCancelledIsNoRefusal() = onEachHiding(
        phone = { FakePhone().apply { allowed = false } },
    ) { w, phone ->
        assertFalse(revive(w, Request.ALLOW_WIFI))
        assertFalse(phone.refused)
        assertFalse("note refused" in phone.did)
    }

    /** One the user asked for does the off and on again, with adbd stopped. */
    @Test fun aStoppedAdbdIsSwitchedOffAndOnAgainForTheUser() = onEachHiding(
        phone = { FakePhone().apply { adbd[0] = State.STOPPED; switchedOn = true; connects += ConnectOutcome.CONNECTED } },
    ) { w, phone ->
        assertTrue(revive(w, Request.USER))
        assertTrue(phone.did.toString(), phone.did.containsAll(listOf(wifiOff, wifiOn) + started))
    }

    /** The recorder gone within 2 s of an off it never answered: hidden, the
     *  switch cannot show that no off happened, and adbd running says it was
     *  not the off's doing - not counted, and started again. */
    @Test fun aRecorderLostAfterAnUnansweredOffIsNotCountedWithAdbdRunning() = onEachHiding(
        writer = "shell",
        phone = {
            FakePhone().apply {
                wireless = false
                wirelessOffAnswer = { null }
                offLossAdbd += listOf(State.RUNNING)
                connects += listOf(ConnectOutcome.CONNECTED, ConnectOutcome.CONNECTED)
            }
        },
    ) { w, phone ->
        assertTrue(revive(w))
        assertEquals(0, phone.offLosses)
        assertEquals(2, phone.did.count { it == "start" })
        assertTrue("still JemRec's, to be asked off at the next look", phone.jemRecs)
    }

    /** Row 7: Start without Wi-Fi flipped, the recorder up: the port opened,
     *  with no wait for an answer to a question a hidden switch says nothing
     *  about. */
    @Test fun aPortChangeWaitsForNoAnswerToAHiddenSwitch() = onEachHiding(
        writer = JEMREC,
        phone = {
            FakePhone().apply {
                recorder = up
                wireless = false
                step = PortStep.OPEN
                answers = true
                connects += listOf(ConnectOutcome.CONNECTED, ConnectOutcome.CONNECTED)
            }
        },
    ) { w, phone ->
        assertTrue(revive(w))
        assertTrue(phone.log.any { "opened" in it })
        assertFalse(phone.refused)
        assertTrue("took ${ms()} ms", ms() < 20_000)
    }

    /** Row 7 with the user's own on: the port opened over it, and it stays. */
    @Test fun aPortChangeLeavesTheUsersOn() = onEachHiding(
        phone = {
            FakePhone().apply {
                recorder = up
                step = PortStep.OPEN
                answers = true
                connects += listOf(ConnectOutcome.CONNECTED, ConnectOutcome.CONNECTED)
            }
        },
    ) { w, phone ->
        assertTrue(revive(w))
        assertTrue(phone.log.any { "opened" in it })
        assertTrue(phone.wireless)
        assertFalse(phone.jemRecs)
    }

    /** Row 19 for the port: a refusal 1.29.1 noted from a hidden 0 holds no
     *  port change back, and goes. */
    @Test fun aRefusalOfAHiddenZeroHoldsNoPortChangeBack() = onEachHiding(
        phone = {
            FakePhone().apply {
                recorder = up
                refused = true
                step = PortStep.OPEN
                answers = true
                connects += listOf(ConnectOutcome.CONNECTED, ConnectOutcome.CONNECTED)
            }
        },
    ) { w, phone ->
        assertTrue(revive(w))
        assertTrue(phone.log.any { "opened" in it })
        assertFalse(phone.refused)
    }

    /** adbd's restart can leave the switch off, and the way back is over it:
     *  switched on again though it cannot be read, or the recorder stays
     *  down. */
    @Test fun afterACloseOfThePortItIsSwitchedOnAgain() = onEachHiding(
        phone = {
            FakePhone().apply {
                recorder = up
                step = PortStep.CLOSE
                own = FakePhone.OWN_PORT
                configured = FakePhone.OWN_PORT
                restartSwitchesOff = true
                connects += listOf(ConnectOutcome.CONNECTED, ConnectOutcome.CONNECTED)
            }
        },
    ) { w, phone ->
        assertTrue(revive(w))
        assertTrue(phone.did.toString(), phone.did.containsAll(listOf("restart usb:", wifiOn) + started))
        assertTrue("revive: Wireless debugging not readable after adbd's restart; switched on" in phone.log)
        assertTrue("the user's, on again", phone.wireless)
        assertFalse(phone.jemRecs)
    }

    /** Off Wi-Fi nothing is looked for: Android runs the server on Wi-Fi only. */
    @Test fun offWifiNoServerIsLookedFor() = onEachHiding(
        phone = { FakePhone().apply { wifi = false } },
    ) { w, phone ->
        assertFalse(revive(w))
        assertFalse(look in phone.did)
    }

    /** Row 14: a switch that can be read is never looked for by its server. */
    @Test fun aReadableSwitchIsNotLookedFor() = runTest {
        for (on in listOf(true, false)) {
            val phone = FakePhone().apply { wireless = on; connects += ConnectOutcome.CONNECTED }
            assertTrue(revive(phone))
            assertFalse(look in phone.did)
            assertEquals(on, phone.wireless)
        }
    }

    /** The recorder up and current: nothing is read, looked for or written. */
    @Test fun aRecorderUpCostsNoLook() = onEachHiding(
        phone = { FakePhone().apply { recorder = up } },
    ) { w, phone ->
        assertTrue(revive(w))
        assertEquals(listOf("probe"), phone.did)
        assertTrue(phone.wireless)
    }

    private companion object {
        const val JEMREC = "jemrec"
    }
}
