package com.jemcik.jemrec.recorder

import android.app.NotificationManager
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.adb.AdbTransport
import com.jemcik.jemrec.calls.CoverageHistory
import com.jemcik.jemrec.capture.CallMonitorService
import com.jemcik.jemrec.capture.CaptureDaemon
import com.jemcik.jemrec.capture.HeldWork
import com.jemcik.jemrec.capture.HeldWork.Companion.NOW
import com.jemcik.jemrec.capture.HeldWork.Companion.PERIODIC
import com.jemcik.jemrec.capture.HeldWork.Companion.USB_WATCH
import com.jemcik.jemrec.capture.RecorderKeepAlive
import com.jemcik.jemrec.capture.ServiceWork
import com.jemcik.jemrec.capture.TestPhone
import com.jemcik.jemrec.ui.RecorderTile
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.util.ReflectionHelpers
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The recorder switch (RecorderSwitch): what saving it does besides saving
 * it, and what [RecorderSwitch.turn] does to make the recorder agree - as
 * it is today. Off Wi-Fi with no recorder to answer, so an On's revive
 * takes about 2.5 s and finds the recorder down (TestPhone).
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class RecorderSwitchTest {

    private val context = RuntimeEnvironment.getApplication()
    private lateinit var work: HeldWork

    @Before fun aPhoneOffWifiWithJemRecOn() {
        TestPhone.switchesOn(context)
        TestPhone.offWifi(context)
        DebugSwitchesOff.forget(context)
        RecorderSwitch.set(context, true)
        TestPhone.clearReviveLog(context)
        shadowOf(context).clearStartedServices()
        work = HeldWork(context)
        serviceWork = ServiceWork.install()
    }

    /** What the call services this test made still run: ended before the
     *  next. */
    private lateinit var serviceWork: ServiceWork

    /** turnInBackground's turn runs in the process's scope: done before
     *  the next test. */
    @After fun closeWorkManager() {
        try {
            serviceWork.end {
                try {
                    runBlocking { RecorderSwitch.turnsDone() }
                } finally {
                    service?.destroy()
                }
            }
        } finally {
            work.close()
        }
    }

    private var service: org.robolectric.android.controller.ServiceController<CallMonitorService>? = null

    /** The call service up, as in a call: Off stops only one that runs
     *  (CallMonitorService.stop). */
    private fun aCallServiceRunning() {
        service = org.robolectric.Robolectric.buildService(CallMonitorService::class.java).create()
    }

    /**
     * What the tile is asked to look again for. TileService.requestListeningState
     * goes through StatusBarManager to the status bar service, which
     * Robolectric answers with nothing; a stand-in for that service, put
     * where StatusBarManager keeps it, hears the request.
     */
    private fun tileRequests(): List<ComponentName> {
        val heard = CopyOnWriteArrayList<ComponentName>()
        val service = Class.forName("com.android.internal.statusbar.IStatusBarService")
        val standIn = Proxy.newProxyInstance(service.classLoader, arrayOf(service)) { _, method, args ->
            if (method.name == "requestTileServiceListeningState") heard += args[0] as ComponentName
            null
        }
        ReflectionHelpers.setField(context.getSystemService(StatusBarManager::class.java), "mService", standIn)
        return heard
    }

    private val wifiWatch = "the Wi-Fi watch"

    private fun armed(): Set<String> =
        HeldWork.ALL.filter { work.unique(it).isNotEmpty() }.toSet() +
            (if (TestPhone.wifiWatches(context).isNotEmpty()) setOf(wifiWatch) else emptySet())

    private fun stopsSent(): List<Intent> = shadowOf(context).allStartedServices.filter {
        it.component == ComponentName(context, CallMonitorService::class.java)
    }

    @Test fun savingNotesTheCoverageEveryTimeEvenUnchanged() {
        val before = CoverageHistory.read(context).size
        val from = System.currentTimeMillis()
        RecorderSwitch.set(context, false)
        RecorderSwitch.set(context, false)
        RecorderSwitch.set(context, true)
        // One entry per save, a save of what it already was included.
        val history = CoverageHistory.read(context)
        assertEquals(before + 3, history.size)
        assertEquals(
            listOf(CoverageHistory.State.OFF, CoverageHistory.State.OFF, CoverageHistory.State.AUTOMATIC),
            history.takeLast(3).map { it.second },
        )
        // And the missed-call check counts from now.
        assertTrue(Prefs.of(context).getLong("calls_covered_since", 0L) >= from)
    }

    @Test fun notesInOneMillisecondAreKeptEachAndInTheirOrder() {
        val at = 5_000L
        RecorderSwitch.set(context, false)
        CoverageHistory.note(context, at)
        CoverageHistory.note(context, at)
        RecorderSwitch.set(context, true)
        CoverageHistory.note(context, at)
        val those = CoverageHistory.read(context).filter { it.first in at..at + 10 }
        assertEquals(
            listOf(
                at to CoverageHistory.State.OFF,
                at + 1 to CoverageHistory.State.OFF,
                at + 2 to CoverageHistory.State.AUTOMATIC,
            ),
            those,
        )
        assertEquals(CoverageHistory.State.AUTOMATIC, CoverageHistory.stateAt(CoverageHistory.read(context), at + 2))
    }

    @Test fun anOffTakesTheRecorderDownAlertDownAtOnce() = runBlocking {
        TestPhone.setUp(context)
        // Down past the grace, the alert up.
        Prefs.of(context).edit().putLong("recorder_down_since", System.currentTimeMillis() - 3 * 60_000L).apply()
        RecorderHealth.onRevive(context, alive = false, connect = AdbTransport.ConnectOutcome.NONE)
        val alerts = shadowOf(context.getSystemService(NotificationManager::class.java))
        assertTrue(alerts.getNotification(34) != null)

        // Off, When JemRec is off left as it is: no stand-down, no revive.
        RecorderSwitch.set(context, false)
        RecorderSwitch.turn(context, false)

        assertTrue(alerts.getNotification(34) == null)
        assertTrue(RecorderHealth.cause(context) == null)
    }

    @Test fun savingAsksTheTileToLookAgainEveryTime() {
        val heard = tileRequests()
        RecorderSwitch.set(context, false)
        RecorderSwitch.set(context, false)
        RecorderSwitch.set(context, true)
        assertEquals(List(3) { ComponentName(context, RecorderTile::class.java) }, heard)
    }

    @Test fun anOffTheSwitchHasMovedOnFromIsDropped() = runBlocking {
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        val writes = TestPhone.Writes(context)
        // An Off that waited its turn behind an On made after it.
        RecorderSwitch.turn(context, false)
        assertEquals(emptyList<String>(), writes.seen())
        assertTrue(DebugSwitchesOff.switchedOff(context).isEmpty())
        assertEquals(emptyList<Intent>(), stopsSent())
        writes.close()
    }

    @Test fun anOnTheSwitchHasMovedOnFromIsDropped() = runBlocking {
        TestPhone.setUp(context)
        RecorderSwitch.set(context, false)
        RecorderSwitch.turn(context, true)
        assertEquals(emptyList<String>(), TestPhone.reviveLog(context))
        assertEquals(emptySet<String>(), armed())
    }

    @Test fun offStopsTheCallServiceAndLeavesTheRecorderAndItsWatches() = runBlocking {
        TestPhone.setUp(context)
        aCallServiceRunning()
        RecorderKeepAlive.schedule(context)
        RecorderKeepAlive.kickNow(context)
        NetworkRevive.arm(context)
        val before = listOf(PERIODIC, USB_WATCH, NOW).associateWith { name -> work.unique(name).map { it.id to it.state } }
        val writes = TestPhone.Writes(context)

        RecorderSwitch.set(context, false)
        RecorderSwitch.turn(context, false)

        // The default choice keeps debugging: nothing written.
        assertEquals(emptyList<String>(), writes.seen())
        val stop = stopsSent().single()
        assertEquals(CallMonitorService.ACTION_STOP, stop.action)
        assertEquals(CaptureDaemon.token(context), stop.getStringExtra(CallMonitorService.EXTRA_TOKEN))
        // Soft: the keep-alive, the USB watch and the Wi-Fi watch stay armed,
        // as NetworkRevive's comment says of Off.
        assertEquals(before, listOf(PERIODIC, USB_WATCH, NOW).associateWith { name -> work.unique(name).map { it.id to it.state } })
        assertEquals(1, TestPhone.wifiWatches(context).size)
        writes.close()
    }

    @Test fun offWithAllDebuggingStopsTheServiceThenSwitchesThemOff() = runBlocking {
        TestPhone.setUp(context)
        aCallServiceRunning()
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        val writes = TestPhone.Writes(context)

        RecorderSwitch.set(context, false)
        RecorderSwitch.turn(context, false)

        assertEquals(1, stopsSent().size)
        // Developer options by the app; then, no recorder answering,
        // Wireless and USB debugging by the app too.
        assertEquals(listOf(TestPhone.DEV, TestPhone.WIFI, TestPhone.USB), writes.seen())
        assertEquals(DebugSwitch.entries.toSet(), DebugSwitchesOff.switchedOff(context))
        assertEquals(listOf("debugging off: the recorder says nothing"), TestPhone.reviveLog(context))
        writes.close()
    }

    @Test fun onPutsDebuggingBackRevivesAndArmsTheHeartbeatAndBothWatchesButNoKick() = runBlocking {
        TestPhone.setUp(context)
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        RecorderSwitch.set(context, false)
        DebugSwitchesOff.switchOff(context)
        TestPhone.clearReviveLog(context)
        val writes = TestPhone.Writes(context)

        RecorderSwitch.set(context, true)
        RecorderSwitch.turn(context, true)

        assertEquals(listOf(TestPhone.USB, TestPhone.WIFI, TestPhone.DEV), writes.seen())
        assertTrue(DebugSwitchesOff.switchedOff(context).isEmpty())
        val log = TestPhone.reviveLog(context)
        // Put back before the revive, so the revive has none to put back.
        assertEquals(
            listOf("debugging back on: USB_DEBUGGING, WIRELESS_DEBUGGING, DEVELOPER_OPTIONS", "revive: start"),
            log.take(2),
        )
        assertEquals("revive: recorder down (connect NONE)", log.last())
        assertEquals(setOf(PERIODIC, USB_WATCH, wifiWatch), armed())
        assertEquals(RecorderHealth.Problem.NEEDS_WIFI, RecorderHealth.cause(context))
        writes.close()
    }

    @Test fun offWithNoCallServiceRunningStartsNone() = runBlocking {
        TestPhone.setUp(context)
        RecorderSwitch.set(context, false)
        RecorderSwitch.turn(context, false)
        // A start with STOP made one not running only to stop it.
        assertEquals(emptyList<Intent>(), stopsSent())
    }

    @Test fun turnInBackgroundSavesTheSwitchBeforeItReturns() = runBlocking {
        aCallServiceRunning()
        RecorderSwitch.turnInBackground(context, false)
        // Saved at once, so a second tap reads it and turns the other way.
        assertFalse(RecorderSwitch.isOn(context))
        // The turn itself in the process's own scope, after the call is over.
        withTimeout(5_000) { while (stopsSent().isEmpty()) delay(20) }
        assertEquals(CallMonitorService.ACTION_STOP, stopsSent().single().action)
    }
}
