package com.jemcik.jemrec.recorder

import android.app.NotificationManager
import android.provider.Settings
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.adb.AdbTransport
import com.jemcik.jemrec.capture.CaptureDaemon
import com.jemcik.jemrec.capture.HeldWork
import com.jemcik.jemrec.capture.TestPhone
import com.jemcik.jemrec.setup.Setup
import com.jemcik.jemrec.system.GlobalSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * What the last off switched off, and what On and a revive make of it
 * (DebugSwitchesOff) - against the real settings provider, with no recorder
 * to answer. The revives at the end are CaptureDaemon.revive itself, on a
 * phone set up and off Wi-Fi: one that gets past its gate probes, finds
 * nothing and stops at "not on Wi-Fi" (about 2.5 s, TestPhone), having
 * written at most armShield's USB debugging, and never connects.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class DebugSwitchesOffStateTest {

    private val context = RuntimeEnvironment.getApplication()

    private fun put(name: String, value: Int) = Settings.Global.putInt(context.contentResolver, name, value)
    private fun get(name: String) = Settings.Global.getInt(context.contentResolver, name, -1)

    private val dev = GlobalSettings.DEVELOPMENT_SETTINGS_ENABLED
    private val wifi = GlobalSettings.ADB_WIFI_ENABLED
    private val usb = GlobalSettings.ADB_ENABLED

    @Before fun switchesOnAsAPhoneSetUp() {
        put(dev, 1)
        put(wifi, 1)
        put(usb, 1)
        DebugSwitchesOff.forget(context)
        RecorderSwitch.set(context, true)
    }

    @After fun noWordLeft() {
        Prefs.of(context).edit().remove(GlobalSettings.KEY_USER_SAYS_ON).commit()
    }

    @Test fun onlyWhatWasOnIsRecordedAndOnPutsBackExactlyThat() = runBlocking {
        // Away from Wi-Fi: Wireless debugging already off when JemRec goes.
        put(wifi, 0)
        DebugSwitchesOff.setMode(context, OffMode.HIDE_DEVELOPER_OPTIONS)
        RecorderSwitch.set(context, false)
        DebugSwitchesOff.switchOff(context)
        assertEquals(setOf(DebugSwitch.DEVELOPER_OPTIONS), DebugSwitchesOff.switchedOff(context))
        assertEquals(0, get(dev))
        assertEquals(1, get(usb))
        DebugSwitchesOff.switchBackOn(context)
        assertEquals(1, get(dev))
        // Not switched on for nothing: Android would ask about the network.
        assertEquals(0, get(wifi))
        assertTrue(DebugSwitchesOff.switchedOff(context).isEmpty())
    }

    @Test fun aReviveWhileOffTurnsWirelessDebuggingOffAgainAndRemembersIt() = runBlocking {
        put(wifi, 0)
        DebugSwitchesOff.setMode(context, OffMode.HIDE_DEVELOPER_OPTIONS)
        RecorderSwitch.set(context, false)
        DebugSwitchesOff.switchOff(context)
        // A reboot later, the revive switched it on to start the recorder.
        put(wifi, 1)
        DebugSwitchesOff.afterRecorderStarted(context)
        assertEquals(0, get(wifi))
        assertTrue(DebugSwitch.WIRELESS_DEBUGGING in DebugSwitchesOff.switchedOff(context))
        // Now it was switched off by JemRec, so On puts it back.
        DebugSwitchesOff.switchBackOn(context)
        assertEquals(1, get(wifi))
    }

    @Test fun anOnCutShortIsNotTakenForAnOff() = runBlocking {
        DebugSwitchesOff.setMode(context, OffMode.HIDE_DEVELOPER_OPTIONS)
        RecorderSwitch.set(context, false)
        DebugSwitchesOff.switchOff(context)
        val off = DebugSwitchesOff.switchedOff(context)
        // On saved, the process gone before the switches came back; the
        // revive switches Wireless debugging on to start the recorder.
        RecorderSwitch.set(context, true)
        put(wifi, 1)
        DebugSwitchesOff.afterRecorderStarted(context)
        // Left on: the revive puts the rest back, not off again.
        assertEquals(1, get(wifi))
        assertEquals(off, DebugSwitchesOff.switchedOff(context))
    }

    @Test fun aTurnTheSwitchHasMovedOnFromIsDropped() = runBlocking {
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        RecorderSwitch.set(context, false)
        DebugSwitchesOff.switchOff(context)
        // An On that waited its turn behind an off made after it.
        RecorderSwitch.turn(context, true)
        assertEquals(0, get(usb))
        assertTrue(DebugSwitchesOff.standingDown(context))
    }

    @Test fun allDebuggingOffStandsDownOnlyWhileJemRecIsOff() = runBlocking {
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        RecorderSwitch.set(context, false)
        // No recorder answers here, so the app writes the switches itself.
        DebugSwitchesOff.switchOff(context)
        assertEquals(0, get(usb))
        assertEquals(0, get(wifi))
        assertTrue(DebugSwitchesOff.recorderGone(context))
        assertTrue(DebugSwitchesOff.standingDown(context))
        // The switch saved on, the process gone before the switches came back:
        // not standing down, or JemRec would say on and never record.
        RecorderSwitch.set(context, true)
        assertTrue(DebugSwitchesOff.recorderGone(context))
        assertFalse(DebugSwitchesOff.standingDown(context))
    }

    @Test fun usbDebuggingTheUserSwitchesOnWhileOffIsTheirs() = runBlocking {
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        RecorderSwitch.set(context, false)
        DebugSwitchesOff.switchOff(context)
        assertEquals(0, get(usb))
        // The user plugs into a computer to debug something of their own.
        put(usb, 1)
        DebugSwitchesOff.finishOffLeftUndone(context)
        assertEquals(1, get(usb))
    }

    /** The finding of 1.18.4, on a phone whose 0 is read UNKNOWN though it
     *  tells the truth (the Honor and the 37.2 emulator on Android 17; here
     *  one marked as hiding, its Developer options off): the off landed,
     *  and the first look - the USB watch, run by the off's own write -
     *  could not read it. Kept, the note took the user's own USB debugging,
     *  switched on later, for the off left undone, and switched it off again
     *  3 s after it (reproduced on the 37.2 emulator, 2026-12-16). With no
     *  recorder to ask, the note goes at that look; a note kept from before
     *  a restart goes the same way. */
    @Test fun usbDebuggingTheUserSwitchesOnAfterAnOffNotReadIsTheirs() = runBlocking {
        aPhoneSetUpOffWifi()
        Setup.confirmDeveloperOptions(context)
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        RecorderSwitch.set(context, false)
        DebugSwitchesOff.switchOff(context)
        // As if the recorder had said OFF AFTER CALL, and its writes had
        // landed after the call.
        DebugSwitchesOff.notePending(context, true)
        assertEquals(listOf(0, 0, 0), listOf(dev, wifi, usb).map(::get))
        assertEquals(GlobalSettings.Reading.UNKNOWN, GlobalSettings.read(context, usb))

        TestPhone.clearReviveLog(context)
        assertEquals(Admit.StandDown, RecorderLifecycle.admit(context, Trigger.USB_CHANGED))
        assertFalse(Prefs.of(context).getBoolean("debug_off_pending", false))
        assertEquals(
            listOf("debugging off: USB debugging cannot be read and no recorder answers; the off is taken as done"),
            TestPhone.reviveLog(context),
        )

        // The user plugs into a computer to debug something of their own.
        put(usb, 1)
        assertEquals(GlobalSettings.Reading.ON, GlobalSettings.read(context, usb))
        assertEquals(Admit.StandDown, RecorderLifecycle.admit(context, Trigger.USB_CHANGED))
        assertEquals(1, get(usb))
        assertEquals(1, TestPhone.reviveLog(context).size)
    }

    @Test fun anOffTheRecorderNeverFinishedIsFinishedOnce() = runBlocking {
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        RecorderSwitch.set(context, false)
        DebugSwitchesOff.switchOff(context)
        // As if it had said "OFF AFTER CALL" and died in the call. The
        // same reading is an off that landed and a USB debugging the user
        // switched on before the first look could see it off - the watch
        // held back (Doze, the Honor's hold, no network): switched off
        // again, a gap wherever the user's on reads on, that only the
        // recorder could close (1.18.4's plan, option C).
        put(usb, 1)
        put(wifi, 1)
        DebugSwitchesOff.notePending(context, true)
        DebugSwitchesOff.finishOffLeftUndone(context)
        assertEquals(0, get(usb))
        assertEquals(0, get(wifi))
        // Done once: USB debugging on after that is the user's.
        put(usb, 1)
        DebugSwitchesOff.finishOffLeftUndone(context)
        assertEquals(1, get(usb))
    }

    @Test fun anOffSeenFinishedIsNotFinishedAgainLater() = runBlocking {
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        RecorderSwitch.set(context, false)
        DebugSwitchesOff.switchOff(context)
        // Pending, and the recorder did finish it: USB debugging is off.
        DebugSwitchesOff.notePending(context, true)
        DebugSwitchesOff.finishOffLeftUndone(context)
        put(usb, 1)
        DebugSwitchesOff.finishOffLeftUndone(context)
        assertEquals(1, get(usb))
    }

    @Test fun startFreshPutsDeveloperOptionsBack() = runBlocking {
        DebugSwitchesOff.setMode(context, OffMode.HIDE_DEVELOPER_OPTIONS)
        RecorderSwitch.set(context, false)
        DebugSwitchesOff.switchOff(context)
        assertEquals(0, get(dev))
        DebugSwitchesOff.forget(context)
        assertEquals(1, get(dev))
        assertEquals(OffMode.KEEP_DEBUGGING, DebugSwitchesOff.mode(context))
        assertTrue(DebugSwitchesOff.switchedOff(context).isEmpty())
    }

    private val stoodDown = "revive: debugging is off with JemRec; nothing to do until it is on"

    private fun aPhoneSetUpOffWifi() {
        TestPhone.setUp(context)
        TestPhone.offWifi(context)
        TestPhone.clearReviveLog(context)
    }

    /** RecorderHealth's prefs (its keys are private there). */
    private fun health(): Map<String, Any?> = Prefs.of(context).all.filterKeys {
        it in setOf("recorder_down_since", "recorder_down_alerted", "recorder_down_cause", "adb_refused_in_a_row")
    }

    @Test fun aReviveWhileStayingOffStandsDownWritesNothingAndTheAlertGoes() = runBlocking {
        aPhoneSetUpOffWifi()
        // The recorder had been down past the grace, its alert up, when the
        // user turned JemRec off with all debugging.
        Prefs.of(context).edit().putLong("recorder_down_since", System.currentTimeMillis() - 3 * 60_000L).apply()
        RecorderHealth.onRevive(context, alive = false, connect = AdbTransport.ConnectOutcome.NONE)
        val alerts = shadowOf(context.getSystemService(NotificationManager::class.java))
        assertNotNull(alerts.getNotification(34))
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        RecorderSwitch.set(context, false)
        DebugSwitchesOff.switchOff(context)
        val before = health()
        assertEquals(RecorderHealth.Problem.NEEDS_WIFI.name, before["recorder_down_cause"])
        TestPhone.clearReviveLog(context)
        val writes = TestPhone.Writes(context)

        assertFalse(CaptureDaemon.revive(context))

        // Not one switch written - armShield would have put USB debugging
        // back on - and nothing else under the lock: no "revive: start", no
        // probe.
        assertEquals(emptyList<String>(), writes.seen())
        assertEquals(listOf(0, 0, 0), listOf(dev, wifi, usb).map(::get))
        assertEquals(listOf(stoodDown), TestPhone.reviveLog(context))
        // Not a failure; but a recorder down is no problem while JemRec
        // stands down, so the alert and its cause, from before the Off, go.
        // The refusals' count is a pairing's, and stays.
        assertEquals(mapOf("adb_refused_in_a_row" to before["adb_refused_in_a_row"]), health())
        assertNull(alerts.getNotification(34))
        assertNull(RecorderHealth.cause(context))
        writes.close()
    }

    @Test fun aReviveWhileStayingOffFinishesAnOffTheRecorderLeftUndone() = runBlocking {
        aPhoneSetUpOffWifi()
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        RecorderSwitch.set(context, false)
        DebugSwitchesOff.switchOff(context)
        // As if it had said "OFF AFTER CALL" and died in the call.
        put(usb, 1)
        put(wifi, 1)
        DebugSwitchesOff.notePending(context, true)
        TestPhone.clearReviveLog(context)
        val writes = TestPhone.Writes(context)

        assertFalse(CaptureDaemon.revive(context))

        // The gate writes as it answers (standing down): Wireless debugging, then
        // USB debugging, once a confirmed probe finds no recorder.
        assertEquals(listOf(wifi, usb), writes.seen())
        assertEquals(
            listOf("debugging off: finished what the recorder left undone", stoodDown),
            TestPhone.reviveLog(context),
        )
        writes.close()
    }

    @Test fun aReviveWithJemRecOnPutsTheRecordBackUsbFirstBeforeItStarts() = runBlocking {
        aPhoneSetUpOffWifi()
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        RecorderSwitch.set(context, false)
        DebugSwitchesOff.switchOff(context)
        assertEquals(DebugSwitch.entries.toSet(), DebugSwitchesOff.switchedOff(context))
        // On saved, the process gone before the switches came back.
        RecorderSwitch.set(context, true)
        TestPhone.clearReviveLog(context)
        val writes = TestPhone.Writes(context)

        assertFalse(CaptureDaemon.revive(context))

        // USB debugging first, which Wireless debugging needs on the Honor;
        // Developer options last. armShield then finds USB debugging on and
        // writes nothing more.
        assertEquals(listOf(usb, wifi, dev), writes.seen())
        assertTrue(DebugSwitchesOff.switchedOff(context).isEmpty())
        val log = TestPhone.reviveLog(context)
        assertEquals(
            listOf(
                "revive: JemRec is on with debugging still recorded off; putting it back",
                "debugging back on: USB_DEBUGGING, WIRELESS_DEBUGGING, DEVELOPER_OPTIONS",
                "revive: start",
            ),
            log.take(3),
        )
        assertTrue("revive: not on Wi-Fi" in log)
        assertEquals("revive: recorder down (connect NONE)", log.last())
        writes.close()
    }

    @Test fun aReviveQueuedBeforeAnOffStandsDownUnderTheLock() = runBlocking {
        aPhoneSetUpOffWifi()
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        // One revive holds the lock, probing a recorder that is not there
        // (about 2.4 s)...
        val first = async(Dispatchers.IO) { CaptureDaemon.revive(context) }
        withTimeout(5_000) { while ("revive: start" !in TestPhone.reviveLog(context)) delay(20) }
        // ...a second waits for the lock. Nothing shows from outside when it
        // waits, so a second is given: the first holds the lock for at least
        // 2.4 s (its probe's four 600 ms gaps), which leaves both sides a
        // second's margin or more...
        val second = async(Dispatchers.IO) { CaptureDaemon.revive(context) }
        delay(1_000)
        // ...when JemRec goes off with all debugging.
        RecorderSwitch.set(context, false)
        DebugSwitchesOff.switchOff(context)
        assertEquals(0, get(usb))
        assertTrue(DebugSwitchesOff.standingDown(context))

        assertFalse(first.await())
        assertFalse(second.await())

        // The second asks whether JemRec is staying off under the lock, once
        // it has it: it stands down, and its armShield never puts USB
        // debugging back on.
        assertEquals(0, get(usb))
        assertTrue(DebugSwitchesOff.standingDown(context))
        assertEquals(1, TestPhone.reviveLog(context).count { it == "revive: start" })
        assertEquals(stoodDown, TestPhone.reviveLog(context).last())
    }

    @Test fun anOffWaitsForARevivesUnderWayBeforeItWrites() = runBlocking {
        aPhoneSetUpOffWifi()
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        // A revive holds the lock, probing a recorder that is not there...
        val revive = async(Dispatchers.IO) { CaptureDaemon.revive(context) }
        withTimeout(5_000) { while ("revive: start" !in TestPhone.reviveLog(context)) delay(20) }
        // ...when JemRec goes off with all debugging, as the app and the tile
        // turn it off.
        RecorderSwitch.set(context, false)
        RecorderSwitch.turn(context, false)
        assertFalse(revive.await())

        // The Off wrote once the revive was done with the switches: its line
        // comes after the revive's end.
        val log = TestPhone.reviveLog(context)
        assertTrue(
            log.toString(),
            log.indexOf("revive: recorder down (connect NONE)") < log.indexOf("debugging off: the recorder says nothing"),
        )
        assertEquals(listOf(0, 0, 0), listOf(dev, wifi, usb).map(::get))
    }

    /** A revive holding the lock, as one probing a recorder that is not
     *  there does for about 2.4 s. Its one write, armShield's, comes just
     *  after its start, and with USB debugging on, as in each test here, it
     *  writes nothing. */
    private suspend fun kotlinx.coroutines.CoroutineScope.aReviveUnderWay() =
        async(Dispatchers.IO) { CaptureDaemon.revive(context) }.also {
            withTimeout(5_000) { while ("revive: start" !in TestPhone.reviveLog(context)) delay(20) }
        }

    @Test fun anOffWaitingForTheLockWritesNothingIfJemRecIsOnAgainByThen() = runBlocking {
        aPhoneSetUpOffWifi()
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        val revive = aReviveUnderWay()
        val writes = TestPhone.Writes(context)
        // Off, turned with JemRec off, waits for the revive's lock...
        RecorderSwitch.set(context, false)
        val off = async(Dispatchers.IO) { RecorderSwitch.turn(context, false) }
        delay(1_000)
        // ...and JemRec is on again before it has it.
        RecorderSwitch.set(context, true)
        assertFalse(revive.await())
        off.await()

        // Nothing switched off under a JemRec that is on: the recorder kept.
        assertEquals(emptyList<String>(), writes.seen())
        assertTrue(DebugSwitchesOff.switchedOff(context).isEmpty())
        assertEquals(listOf(1, 1, 1), listOf(dev, wifi, usb).map(::get))
        writes.close()
    }

    @Test fun anOnWaitingForTheLockPutsNothingBackIfJemRecIsOffAgainByThen() = runBlocking {
        aPhoneSetUpOffWifi()
        DebugSwitchesOff.setMode(context, OffMode.HIDE_DEVELOPER_OPTIONS)
        RecorderSwitch.set(context, false)
        DebugSwitchesOff.switchOff(context)
        val off = DebugSwitchesOff.switchedOff(context)
        // On's own revive arms the keep-alive after.
        val work = HeldWork(context)
        val revive = aReviveUnderWay()
        val writes = TestPhone.Writes(context)
        // On, turned with JemRec on, waits for the revive's lock to put
        // back what the Off took...
        RecorderSwitch.set(context, true)
        val on = async(Dispatchers.IO) { RecorderSwitch.turn(context, true) }
        delay(1_000)
        // ...and JemRec is off again before it has it.
        RecorderSwitch.set(context, false)
        assertFalse(revive.await())
        on.await()

        // Developer options stay hidden, and the record stays for the next On;
        // nor does On revive for a JemRec that is off again.
        assertEquals(emptyList<String>(), writes.seen())
        assertEquals(1, TestPhone.reviveLog(context).count { it == "revive: start" })
        assertEquals(off, DebugSwitchesOff.switchedOff(context))
        assertEquals(0, get(dev))
        writes.close()
        work.close()
    }

    @Test fun aStandDownWaitingForTheLockFinishesNothingIfJemRecIsOnAgainByThen() = runBlocking {
        aPhoneSetUpOffWifi()
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        val revive = aReviveUnderWay()
        // Meanwhile JemRec went off with all debugging, and the recorder left
        // its off undone: debugging still on under the record.
        RecorderSwitch.set(context, false)
        DebugSwitchesOff.switchOff(context)
        put(wifi, 1)
        put(usb, 1)
        DebugSwitchesOff.notePending(context, true)
        val writes = TestPhone.Writes(context)
        // A keep-alive finds JemRec standing down and waits for the lock to
        // finish that off...
        val keepAlive = async(Dispatchers.IO) { RecorderLifecycle.admit(context, Trigger.KEEP_ALIVE) }
        delay(1_000)
        // ...and JemRec is on again before it has it.
        RecorderSwitch.set(context, true)
        assertFalse(revive.await())

        // It goes on with the recorder instead, and writes nothing.
        assertEquals(Admit.Go(), keepAlive.await())
        assertEquals(emptyList<String>(), writes.seen())
        assertEquals(listOf(1, 1), listOf(wifi, usb).map(::get))
        writes.close()
    }
}
