package com.jemcik.jemrec.ui

import android.app.NotificationManager
import android.os.Looper
import android.provider.Settings
import androidx.lifecycle.viewModelScope
import com.google.common.util.concurrent.SettableFuture
import com.jemcik.jemrec.capture.DebugNotificationCleaner
import com.jemcik.jemrec.capture.FakeRecorder
import com.jemcik.jemrec.capture.HeldWork
import com.jemcik.jemrec.capture.HeldWork.Companion.NOW
import com.jemcik.jemrec.capture.HeldWork.Companion.PERIODIC
import com.jemcik.jemrec.capture.HeldWork.Companion.USB_WATCH
import com.jemcik.jemrec.capture.TestPhone
import com.jemcik.jemrec.recorder.DaemonLauncher
import com.jemcik.jemrec.recorder.DebugSwitchesOff
import com.jemcik.jemrec.recorder.KeepPaired
import com.jemcik.jemrec.recorder.OffMode
import com.jemcik.jemrec.recorder.RecorderSwitch
import com.jemcik.jemrec.recorder.StartWithoutWifi
import com.jemcik.jemrec.recordings.Recordings
import com.jemcik.jemrec.setup.PairingNotification
import com.jemcik.jemrec.setup.Setup
import com.jemcik.jemrec.setup.SetupStep
import com.jemcik.jemrec.system.UsbDefault
import com.jemcik.jemrec.ui.screens.outlivingEnds
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowLog

/**
 * The home screen's part in the recorder's lifecycle (MainViewModel), as it
 * is: what its setup check arms and tells the recorder, Settings' Start
 * recorder, and setup's Open settings while the screen is busy. A real view
 * model under Robolectric, its coroutines run by turning the main looper;
 * off Wi-Fi, with or without a recorder that answers (FakeRecorder).
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class MainViewModelRecorderTest {

    private val context = RuntimeEnvironment.getApplication()
    private lateinit var work: HeldWork
    private lateinit var vm: MainViewModel
    private var recorder: FakeRecorder? = null

    @Before fun aPhoneSetUpOffWifiWithJemRecOn() {
        TestPhone.switchesOn(context)
        TestPhone.offWifi(context)
        DebugSwitchesOff.forget(context)
        RecorderSwitch.set(context, true)
        TestPhone.setUp(context)
        TestPhone.clearReviveLog(context)
        work = HeldWork(context)
        vm = MainViewModel(context, connectSession = { SettableFuture.create() })
    }

    /** Its work stopped and waited for, turning the main looper, before the
     *  app goes (as ScreenTest does). A connect's look is not cut short, and
     *  takes up to 6 s. Each step whatever the one before did: a port or a
     *  job left over fails the tests after this one. */
    @After fun closeAll() {
        vm.viewModelScope.cancel()
        try {
            until("the view model's work to stop", seconds = 10) { vm.viewModelScope.coroutineContext.job.isCompleted }
        } finally {
            try {
                outlivingEnds()
            } finally {
                recorder?.close()
                work.close()
            }
        }
    }

    private fun until(what: String, seconds: Long = 15, done: () -> Boolean) {
        val main = shadowOf(Looper.getMainLooper())
        val deadline = System.nanoTime() + seconds * 1_000_000_000L
        while (true) {
            main.idle()
            if (done()) return
            if (System.nanoTime() > deadline) fail("never happened: $what")
            Thread.sleep(10)
        }
    }

    /** The main looper turned for a while: the view model's coroutines run
     *  only as it turns, so a sleep here would let none of them go on. */
    private fun turnFor(ms: Long) {
        val main = shadowOf(Looper.getMainLooper())
        val deadline = System.nanoTime() + ms * 1_000_000L
        while (System.nanoTime() < deadline) {
            main.idle()
            Thread.sleep(10)
        }
    }

    private val state get() = vm.state.value

    /** An action run to its end: busy, then free again. */
    private fun ran(start: () -> Unit) {
        start()
        until("the action to start") { state.busy }
        until("the action to end") { !state.busy }
    }

    private val wifiWatch = "the Wi-Fi watch"

    private fun armed(): Set<String> =
        HeldWork.ALL.filter { work.unique(it).isNotEmpty() }.toSet() +
            (if (TestPhone.wifiWatches(context).isNotEmpty()) setOf(wifiWatch) else emptySet())

    @Test fun theSetupCheckWithJemRecOnArmsEveryWatchAKickAndTellsTheRecorder() {
        recorder = FakeRecorder(context)
        ran { vm.refreshSetup() }
        // The Wi-Fi watch too, which opening the app (MainActivity) does not arm.
        assertEquals(setOf(PERIODIC, USB_WATCH, NOW, wifiWatch), armed())
        // The mode and the rest of pushMode, first thing, recorder up or not.
        // Beside the reading's own questions.
        val pushed = listOf("E", "V", "T", "Z", "f", "GQ", "N")
        assertEquals(pushed, recorder!!.heard.map { it.key }.filter { it in pushed }.take(7))
        // The quality as its rate: Standard's 32 kbps.
        assertEquals("32000", String(recorder!!.heard.first { it.key == "Z" }.payload))
        // Phone calls in stereo until Phone calls in mono is turned on.
        assertEquals("stereo", String(recorder!!.heard.first { it.key == "f" }.payload))
    }

    @Test fun theSetupCheckWithJemRecOffArmsNothingAndStillTellsTheRecorder() {
        RecorderSwitch.set(context, false)
        recorder = FakeRecorder(context)
        ran { vm.refreshSetup() }
        assertEquals(emptySet<String>(), armed())
        assertEquals(listOf<Byte>(0), recorder!!.heard.first { it.key == "E" }.payload.toList())
    }

    @Test fun startRecorderWithARecorderUpSaysSo() {
        recorder = FakeRecorder(context)
        ran { vm.bootstrapDaemon() }
        assertTrue(state.log, "recorder running on 127.0.0.1:28472" in state.log)
    }

    @Test fun startRecorderWithTheRecorderDownRevivesItAndSaysWhyNot() {
        ran { vm.bootstrapDaemon() }
        // A revive the user asked for, which would connect and start it -
        // here it can only find there is no Wi-Fi - and its cause, in words.
        val log = TestPhone.reviveLog(context)
        assertEquals("revive: start", log.first())
        assertTrue(log.toString(), "revive: not on Wi-Fi" in log)
        assertEquals("revive: recorder down (connect NONE)", log.last())
        assertTrue(
            state.log,
            "could not start the recorder: it needs Wi-Fi for a few seconds, or Start without Wi-Fi's port" in state.log,
        )
    }

    @Test fun openSettingsWhileTheScreenIsBusyConnectsOnceItIsFree() {
        // Its looks for adbd counted, each finding nothing at once.
        val looks = AtomicInteger()
        vm.viewModelScope.cancel()
        vm = MainViewModel(context, connectSession = { SettableFuture.create() }, lookForAdb = {
            looks.incrementAndGet()
            false
        })
        // Start recorder holds busy while it asks for a recorder that is not
        // there (about 2.4 s), and arms nothing.
        vm.bootstrapDaemon()
        until("busy") { state.busy }
        // Setup's Open settings, meanwhile: its connect in the background.
        vm.reconnect()
        // No look while the start holds busy: it waits its turn.
        turnFor(500)
        assertTrue(state.busy)
        assertEquals(0, looks.get())
        // It waits its turn, then looks, six times, and ends with the setup
        // check, which arms the watches. It was dropped: no look, nothing armed.
        until("the connect's six looks and its setup check") { looks.get() == 6 && armed().isNotEmpty() }
        assertEquals(setOf(PERIODIC, USB_WATCH, NOW, wifiWatch), armed())
    }

    @Test fun openSettingsWithTheScreenFreeStartsItsConnect() {
        vm.reconnect()
        // Its connect runs as an action, holding busy for as long as it looks.
        until("busy") { state.busy }
    }

    @Test fun everyFlipOfStartWithoutWifiHasARevive() {
        // Off Wi-Fi nothing is due, as nothing was for the flip that came while
        // a revive changed the port, the change not noted yet. Asked before
        // the lock, that flip asked for no revive, and 5555 stayed open under a
        // switch saying off (the Honor, 2026-11-05).
        vm.setStartWithoutWifi(false)
        until("its revive") { "revive: start" in TestPhone.reviveLog(context) }
    }

    @Test fun aCloseStillDueAfterAFlipIsTriedOnceMore() {
        recorder = FakeRecorder(context)
        vm.viewModelScope.cancel()
        vm = MainViewModel(context, connectSession = { SettableFuture.create() }, portCloseAgainMs = 0)
        // JemRec's port, the switch going off, and no revive able to close it:
        // here no Wi-Fi, on the Honor a connect that had only the port itself.
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 7)
        val own = StartWithoutWifi.ensureOwnPort(context) { false }
        StartWithoutWifi.noteArmed(context)
        // adbd's property names it: the JVM has no getprop.
        StartWithoutWifi.readProperty = { if (it == "service.adb.tcp.port") "$own" else "" }
        try {
            vm.setStartWithoutWifi(false)
            fun revives() = TestPhone.reviveLog(context).count { it == "revive: start" }
            until("the second revive") { revives() == 2 }
            // Once more, not over and over.
            turnFor(500)
            assertEquals(2, revives())
        } finally {
            StartWithoutWifi.readProperty = com.jemcik.jemrec.system.SystemProperty::read
        }
    }

    @Test fun aFlipWithNoCloseDueHasOneRevive() {
        recorder = FakeRecorder(context)
        vm.viewModelScope.cancel()
        vm = MainViewModel(context, connectSession = { SettableFuture.create() }, portCloseAgainMs = 0)
        vm.setStartWithoutWifi(false)
        until("its revive") { "revive: recorder up (connect NONE)" in TestPhone.reviveLog(context) }
        turnFor(500)
        assertEquals(1, TestPhone.reviveLog(context).count { it == "revive: start" })
    }

    /** Wi-Fi arriving twice at once, the recorder down: one revive. Each
     *  started its own, the second waiting on the first's lock. */
    @Test fun oneReviveAtATime() {
        over(UiState(step = SetupStep.READY, enabled = true, daemonRunning = false))
        vm.onWifiAvailable()
        vm.onWifiAvailable()
        until("its revive") { "revive: start" in TestPhone.reviveLog(context) }
        until("the revive over") { !state.starting }
        turnFor(1_000)
        assertEquals(1, TestPhone.reviveLog(context).count { it == "revive: start" })
    }

    /** Open settings tapped twice: one connect, six looks. A second tap,
     *  queued, looked six times more after the first. */
    @Test fun twoOpenSettingsTapsConnectOnce() {
        val looks = AtomicInteger()
        vm.viewModelScope.cancel()
        vm = MainViewModel(context, connectSession = { SettableFuture.create() }, lookForAdb = {
            looks.incrementAndGet()
            false
        })
        vm.reconnect()
        vm.reconnect()
        until("its six looks and its setup check") { looks.get() == 6 && !state.busy }
        turnFor(3_000)
        assertEquals(6, looks.get())
    }

    @Test fun anActionCutShortByClosingTheScreenIsNoFailure() {
        val looks = AtomicInteger()
        vm.viewModelScope.cancel()
        vm = MainViewModel(context, connectSession = { SettableFuture.create() }, lookForAdb = {
            looks.incrementAndGet()
            awaitCancellation()
        })
        vm.reconnect()
        until("its look for adbd") { looks.get() == 1 }
        vm.viewModelScope.cancel()
        until("the view model's work to stop") { vm.viewModelScope.coroutineContext.job.isCompleted }
        assertFalse(state.log, "connect failed" in state.log)
    }

    @Test fun aReviveCutShortByClosingTheScreenIsNoFailure() {
        // Past setup's questions, so the check finds a phone set up with its
        // recorder down, and revives it in the background.
        pastTheQuestions()
        ShadowLog.clear()
        ran { vm.refreshSetup() }
        until("the revive") { state.starting }
        vm.viewModelScope.cancel()
        until("the view model's work to stop") { vm.viewModelScope.coroutineContext.job.isCompleted }
        val said = ShadowLog.getLogsForTag("JemRec").map { it.msg }
        assertFalse(said.toString(), "reviving the recorder failed" in said)
    }

    /** JemRec opened with a recorder that takes the connection and then says
     *  nothing: home and its list are there. Its settings were sent before
     *  anything was read, seven waits of 1.5 to 10 s (1.19.2's review). */
    @Test fun openedOverARecorderThatHangsTheListIsThere() {
        pastTheQuestions()
        val go = CountDownLatch(1)
        Recordings.override = { emptyList() }
        recorder = FakeRecorder(context).apply { stall = { go.await(30, TimeUnit.SECONDS) } }
        try {
            over(UiState(enabled = true, listUnread = true, recorderUnread = true))
            vm.refreshSetup()
            until("the list") { !state.listUnread }
            assertEquals(SetupStep.READY, state.step)
            assertFalse("not after the last setting was sent", recorder!!.heard.any { it.key == "N" })
            assertTrue(state.recorderUnread)
            go.countDown()
            until("the check over") { !state.busy }
        } finally {
            go.countDown()
            Recordings.override = null
        }
    }

    /** Back in JemRec with its recorder down and a large folder still being
     *  read: the restart begins as the recorder is found down, so the header
     *  goes to Starting - not to a red "Cannot record" that stands until the
     *  list is in (1.19.2's review). */
    @Test fun theRestartDoesNotWaitForTheLists() {
        pastTheQuestions()
        val gap = DaemonLauncher.pingGapMs
        DaemonLauncher.pingGapMs = 10
        val go = CountDownLatch(1)
        Recordings.override = { go.await(30, TimeUnit.SECONDS); emptyList() }
        try {
            over(UiState(step = SetupStep.READY, enabled = true, daemonRunning = true))
            val shown = java.util.Collections.synchronizedSet(mutableSetOf<RecorderStatus>())
            // As the screen sees it: at its own turn of the main thread, not
            // inside the change.
            vm.viewModelScope.launch(Dispatchers.Main) { vm.state.collect { shown += recorderStatus(it) } }
            vm.refreshSetup()
            until("the restart") { state.starting }
            assertEquals("the lists still out", 1L, go.count)
            assertFalse("no red word of it: $shown", RecorderStatus.CANNOT in shown)
            // Over, and the recorder found down again: Starting still, as
            // the restart has not let go - Tap to start again, offered now,
            // would do nothing (1.19.2's review).
            until("the restart's own end") { TestPhone.reviveLog(context).any { "recorder down" in it } }
            turnFor(1_000)
            assertTrue("until the lists are in too", state.starting)
            go.countDown()
            until("the check over") { !state.busy && !state.starting }
            vm.startAgain()
            assertTrue("and a tap starts it", state.starting)
            until("that one over") { !state.starting }
        } finally {
            DaemonLauncher.pingGapMs = gap
            go.countDown()
            Recordings.override = null
        }
    }

    /** A Keep JemRec paired that waited for a recorder, and that one refuses
     *  it after the reading looked: read once more, so Settings says it was
     *  refused, not that it waits for a recorder (1.19.2's review). */
    @Test fun aWaitingChoiceRefusedAfterTheReadingIsSaidSo() {
        pastTheQuestions()
        Settings.Global.putString(context.contentResolver, KeepPaired.SETTING, null)
        assertEquals(KeepPaired.Outcome.WAITING, runBlocking { KeepPaired.choose(context, true) })
        val go = CountDownLatch(1)
        recorder = FakeRecorder(context).apply {
            replies["J"] = "PAIRING failed"
            stall = { if (it == "J") go.await(30, TimeUnit.SECONDS) }
        }
        try {
            over(UiState(enabled = true, listUnread = true, recorderUnread = true))
            vm.refreshSetup()
            until("the reading, the choice still out") {
                !state.listUnread && !state.recorderUnread && recorder!!.heard.any { it.key == "J" }
            }
            assertFalse(state.keepPairedRefused)
            go.countDown()
            until("the check over") { !state.busy }
            assertTrue(state.keepPairedRefused)
        } finally {
            go.countDown()
        }
    }

    /** The USB card's tap, the recorder's write landing a moment after its
     *  answer: the reading after it finds none, not the mode before - which
     *  kept the card up with the way by hand (1.19.2's review). */
    @Test fun aTapOnTheUsbCardWaitsForTheWrite() {
        pastTheQuestions()
        UsbDefault.keep(context, 4L)
        var asked = 0
        recorder = FakeRecorder(context).apply {
            replies["U"] = "USB setting"
            // The line of each answer is taken before this runs: the next's.
            stall = { if (it == "U") replies["U"] = if (++asked < 3) "USB default 4" else "USB default 0" }
        }
        over(UiState(step = SetupStep.READY, enabled = true, daemonRunning = true, usbDefaultFunctions = 4L))
        ran { vm.setUsbDefaultNone() }
        assertEquals(0L, state.usbDefaultFunctions)
        assertFalse("the card says it did not stay", state.usbDefaultDidNotStay)
        assertFalse("it stayed", UsbDefault.didNotStay(context, 4L))
    }

    /** A view model over [given], in place of the one set up above. */
    private fun over(given: UiState) {
        vm.viewModelScope.cancel()
        until("the view model's work to stop") { vm.viewModelScope.coroutineContext.job.isCompleted }
        vm = MainViewModel(context, given, connectSession = { SettableFuture.create() })
    }

    /** Past setup's questions, so the check can find the phone ready: the
     *  permissions, the debugging one, and - Android's pairing timeout off
     *  already - none about keeping the pairing (KeepPaired.needsChoice). */
    private fun pastTheQuestions() {
        shadowOf(context).grantPermissions(*Setup.missingRuntimePermissions(context).toTypedArray())
        DebugNotificationCleaner.choose(context, false)
        Settings.Global.putString(context.contentResolver, KeepPaired.SETTING, "0")
    }

    /** A check leaves the step it shows until it has the next: never
     *  Checking... again over a card the user is reading. */
    @Test fun aSetupCheckNeverBlanksTheStepItShows() {
        over(UiState(step = SetupStep.NEEDS_PAIRING))
        val seen = mutableSetOf<SetupStep>()
        var wasBusy = false
        vm.refreshSetup()
        until("the check to end") {
            seen += state.step
            if (state.busy) wasBusy = true
            wasBusy && !state.busy
        }
        assertFalse(seen.toString(), SetupStep.CHECKING in seen)
        // The first question left: the phone is set up (TestPhone.setUp), so
        // its notifications refused no longer put it back on setup's first
        // step (NotificationHealth says so on home).
        assertEquals(SetupStep.NEEDS_DEBUGGING_CHOICE, state.step)
    }

    /** The pairing step's "why" goes once setup is ready again, and not
     *  before. */
    @Test fun thePairingLostNoteGoesOnlyWhenReady() {
        over(UiState(step = SetupStep.NEEDS_PAIRING, pairingLost = true))
        ran { vm.refreshSetup() }
        assertEquals(SetupStep.NEEDS_DEBUGGING_CHOICE, state.step)
        assertTrue(state.pairingLost)
        pastTheQuestions()
        ran { vm.refreshSetup() }
        assertEquals(SetupStep.READY, state.step)
        assertFalse(state.pairingLost)
    }

    /**
     * On the pairing step the code field is posted before anyone asks for
     * it; on any other it is taken away. The background screen's name is
     * read only on the background step.
     */
    @Test fun thePairingStepPostsTheCodeFieldAndTheNextTakesItAway() {
        pastTheQuestions()
        Setup.forgetPairing(context)
        TestPhone.put(context, TestPhone.WIFI, 0)
        over(UiState(step = SetupStep.NEEDS_DEVELOPER_OPTIONS, backgroundLabel = "Autostart", backgroundInstruction = "Turn it on"))
        val notifications = context.getSystemService(NotificationManager::class.java)
        ran { vm.refreshSetup() }
        assertEquals(SetupStep.NEEDS_PAIRING, state.step)
        assertTrue(notifications.activeNotifications.any { it.id == PairingNotification.NOTIFICATION_ID })
        assertNull(state.backgroundLabel)
        assertNull(state.backgroundInstruction)

        TestPhone.setUp(context)
        ran { vm.refreshSetup() }
        assertEquals(SetupStep.READY, state.step)
        assertTrue(notifications.activeNotifications.none { it.id == PairingNotification.NOTIFICATION_ID })
    }

    /** The tile flipped with the screen up: off at once; on shows Starting
     *  until the recorder answers, then reads it. */
    @Test fun theTileFlippedWithTheScreenUpMovesTheHeader() {
        recorder = FakeRecorder(context)
        RecorderSwitch.set(context, false)
        until("off") { !state.enabled }
        // Seen in every state as it is set, not looked for between turns of
        // the main looper: one turn can take Starting through, with a
        // reading that answers at once.
        var starting = false
        vm.viewModelScope.launch(Dispatchers.Unconfined) { vm.state.collect { if (it.enabled && it.starting) starting = true } }
        RecorderSwitch.set(context, true)
        until("on, starting") { starting }
        until("the recorder read") { !state.starting && state.daemonRunning }
    }

    /** Wi-Fi arriving starts a recorder that is down, set up and on - and
     *  nothing in any other case. */
    @Test fun wifiArrivingRevivesOnlyARecorderReadyOnAndDown() {
        for (given in listOf(
            UiState(step = SetupStep.READY, enabled = true, daemonRunning = true),
            UiState(step = SetupStep.READY, enabled = false, daemonRunning = false),
            UiState(step = SetupStep.NEEDS_CONNECTION, enabled = true, daemonRunning = false),
            // The recorder not asked yet: daemonRunning is its default, not
            // its word (review, 2026-11-18).
            UiState(step = SetupStep.READY, enabled = true, daemonRunning = false, recorderUnread = true),
        )) {
            over(given)
            vm.onWifiAvailable()
            turnFor(200)
            assertEquals(given.toString(), emptyList<String>(), TestPhone.reviveLog(context))
        }
        over(UiState(step = SetupStep.READY, enabled = true, daemonRunning = false))
        vm.onWifiAvailable()
        assertTrue(state.starting)
        until("its revive") { "revive: start" in TestPhone.reviveLog(context) }
    }

    /** Off asks first only with all debugging going, no Wi-Fi to come back
     *  on and no port: the record control otherwise turns off at once. */
    @Test fun turningOffAsksOnlyWhenOnWouldNeedWifiThereIsNot() {
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        vm.toggleRecording(false)
        assertTrue(state.askingToTurnOff)
        assertTrue(state.enabled)
        assertTrue(RecorderSwitch.isOn(context))
        vm.answerTurnOff(false)
        assertFalse(state.askingToTurnOff)
        assertTrue(RecorderSwitch.isOn(context))

        DebugSwitchesOff.setMode(context, OffMode.KEEP_DEBUGGING)
        vm.toggleRecording(false)
        assertFalse(state.askingToTurnOff)
        assertFalse(state.enabled)
        assertFalse(RecorderSwitch.isOn(context))
        until("the turn's work to end") { vm.viewModelScope.coroutineContext.job.children.all { it.isCompleted } }
    }
}
