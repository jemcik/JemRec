package com.jemcik.jemrec.ui.screens

import android.app.Notification
import android.app.NotificationManager
import com.jemcik.jemrec.R
import kotlinx.coroutines.flow.first
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.google.common.util.concurrent.SettableFuture
import com.jemcik.jemrec.DeepLink
import com.jemcik.jemrec.capture.FakeRecorder
import com.jemcik.jemrec.recordings.Recording
import com.jemcik.jemrec.recordings.Recordings
import com.jemcik.jemrec.recordings.Waveforms
import com.jemcik.jemrec.setup.SetupStep
import com.jemcik.jemrec.ui.HomeTab
import com.jemcik.jemrec.ui.Person
import com.jemcik.jemrec.ui.RecordingDetails
import com.jemcik.jemrec.ui.RecordingsNarrowing
import com.jemcik.jemrec.ui.Screen
import com.jemcik.jemrec.ui.SettingsSpot
import com.jemcik.jemrec.ui.UiState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * A notification's button, acted on by the view model (MainViewModel.open):
 * play or share a call, run the self-test, allow this Wi-Fi, pair again, or
 * open the phone's background setting. Pinned before the view model's work
 * moves into holders of its own (the 1.0 restructuring).
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class DeepLinksTest : ScreenTest() {

    private val app get() = RuntimeEnvironment.getApplication()

    private fun recording(stamp: String, caller: String) = Recording(
        name = "${stamp}_in.ogg",
        uri = Uri.parse("jemrec-test://$stamp"),
        whenLabel = "",
        incoming = true,
        durationLabel = "1:00",
        sizeLabel = "1.0 MB",
        caller = caller,
    )

    private val olivia = recording("20261021_160200", "Olivia Bennett")
    private val marcus = recording("20261021_152400", "Marcus Chen")

    @Before fun inventedWaveforms() {
        Waveforms.override = { name -> Fixtures.waveform(name.hashCode().toLong()) }
    }

    @After fun noStandIns() {
        Recordings.override = null
        Waveforms.override = null
    }

    /** Away from the row, its list narrowed and a selection under way. */
    private val elsewhere = UiState(
        step = SetupStep.READY,
        screen = Screen.SETTINGS,
        homeTab = HomeTab.CALLS,
        recordingsNarrowing = RecordingsNarrowing(kept = true, person = Person("Marcus Chen")),
        selecting = true,
        selected = setOf(marcus.name),
    )

    /** Spent at once, before anything it does - not again at a rotation. */
    @Test fun aLinkIsSpentAsItIsTaken() {
        Recordings.override = { listOf(olivia) }
        val vm = viewModel()
        DeepLink.offer(app, DeepLink.intent(app, DeepLink.Kind.PLAY, olivia.name))
        assertEquals(DeepLink.Kind.PLAY, DeepLink.pending.value?.kind)
        vm.open(DeepLink.pending.value!!)
        assertNull(DeepLink.pending.value)
        settle(vm)
    }

    /** Play: the list read first, then its row brought into view - home,
     *  Recordings, nothing narrowing it, no selection - then it plays. */
    @Test fun playReadsTheListShowsTheRowAndPlaysIt() {
        val reads = AtomicInteger()
        Recordings.override = { reads.incrementAndGet(); listOf(olivia, marcus) }
        val vm = viewModel(elsewhere)
        vm.open(DeepLink.Link(DeepLink.Kind.PLAY, olivia.name))
        settle(vm)
        val s = vm.state.value
        assertEquals(1, reads.get())
        assertEquals(Screen.HOME, s.screen)
        assertEquals(HomeTab.RECORDINGS, s.homeTab)
        assertEquals(RecordingsNarrowing(), s.recordingsNarrowing)
        assertFalse(s.selecting)
        assertEquals(emptySet<String>(), s.selected)
        assertEquals(olivia.name, s.playingName)
        assertEquals(Fixtures.waveform(olivia.name.hashCode().toLong()), s.waveform)
        // Its row asked into view, which the list lets go once done.
        assertEquals(olivia.name, s.reveal)
    }

    /** Once its lists are in: the recorder found down takes 2.4 s more, and
     *  the recording began to play, or the screen changed, over whatever the
     *  user had started meanwhile (1.19.2's review). */
    @Test fun aLinkDoesNotWaitForTheRecorder() {
        Recordings.override = { listOf(olivia, marcus) }
        val go = CountDownLatch(1)
        FakeRecorder(app).use { recorder ->
            recorder.stall = { go.await(20, TimeUnit.SECONDS) }
            val vm = viewModel(elsewhere.copy(recorderUnread = true))
            vm.open(DeepLink.Link(DeepLink.Kind.PLAY, olivia.name))
            awaitMain("its row") { vm.state.value.playingName == olivia.name }
            assertTrue("the recorder not heard from", vm.state.value.recorderUnread)
            vm.open(DeepLink.Link(DeepLink.Kind.TRASH, null))
            awaitMain("Recently deleted") { vm.state.value.screen == Screen.TRASH }
            assertTrue(vm.state.value.recorderUnread)
            go.countDown()
            settle(vm)
        }
    }

    /** One already playing is left playing: Play is not a pause. Reaching
     *  for the session is what a play does first. */
    @Test fun playOfTheOnePlayingLeavesItPlaying() {
        Recordings.override = { listOf(olivia, marcus) }
        val connects = AtomicInteger()
        val vm = viewModel(
            UiState(recordings = listOf(olivia, marcus), playingName = olivia.name, playing = true, durationMs = 60_000),
            connectSession = { connects.incrementAndGet(); SettableFuture.create() },
        )
        vm.open(DeepLink.Link(DeepLink.Kind.PLAY, olivia.name))
        settle(vm)
        assertEquals("not touched", 0, connects.get())
        assertTrue(vm.state.value.playing)

        vm.open(DeepLink.Link(DeepLink.Kind.PLAY, marcus.name))
        settle(vm)
        assertEquals(1, connects.get())
        assertEquals(marcus.name, vm.state.value.playingName)
    }

    /** Share: the same reading and showing, then Share's question. */
    @Test fun shareReadsTheListShowsTheRowAndAsksHow() {
        Recordings.override = { listOf(olivia, marcus) }
        val vm = viewModel(elsewhere)
        vm.open(DeepLink.Link(DeepLink.Kind.SHARE, olivia.name))
        settle(vm)
        val s = vm.state.value
        assertEquals(Screen.HOME, s.screen)
        assertEquals(HomeTab.RECORDINGS, s.homeTab)
        assertFalse(s.selecting)
        assertSame(olivia, s.shareChoice)
        assertNull(s.playingName)
        // Its row asked into view, as Play's is.
        assertEquals(olivia.name, s.reveal)
    }

    /** The self-test: Diagnostics at once; the test once the screen is
     *  free - the opening's own check holds busy as the link arrives. */
    @Test fun theSelfTestOpensDiagnosticsAndWaitsForTheScreen() {
        val vm = viewModel(UiState(step = SetupStep.READY, screen = Screen.SETTINGS))
        val busy = HeldBusy(emptyList())
        busy.hold(vm)
        vm.open(DeepLink.Link(DeepLink.Kind.SELF_TEST, null))
        awaitMain("Diagnostics") { vm.state.value.screen == Screen.DIAGNOSTICS }
        assertEquals("not while busy", 0L, vm.state.value.selfTestShown)
        busy.release()
        settle(vm)
        assertTrue(vm.state.value.selfTestShown > 0L)
    }

    /** Allow this Wi-Fi: home at once, Android asked once the screen is
     *  free. Here Android cannot be asked (no secure settings), and says so. */
    @Test fun allowThisWifiGoesHomeAndWaitsForTheScreen() {
        val vm = viewModel(UiState(step = SetupStep.READY, screen = Screen.SETTINGS))
        val busy = HeldBusy(emptyList())
        busy.hold(vm)
        vm.open(DeepLink.Link(DeepLink.Kind.ALLOW_WIFI, null))
        awaitMain("home") { vm.state.value.screen == Screen.HOME }
        assertFalse("not asked while busy", vm.state.value.log.contains("could not switch Wireless debugging"))
        busy.release()
        settle(vm)
        assertTrue(vm.state.value.log, vm.state.value.log.contains("could not switch Wireless debugging"))
    }

    /** A plain tap - a notification without a button, the tile - opens the
     *  recordings list, wherever JemRec was left: until 0.30 each opened a
     *  fresh window, on that list, and since there is one window it came
     *  forward on Theme, with no header to say why. */
    @Test fun aPlainTapOpensTheRecordingsList() {
        Recordings.override = { emptyList() }
        val vm = viewModel(
            UiState(
                step = SetupStep.READY, screen = Screen.THEME, homeTab = HomeTab.CALLS,
                recordingsNarrowing = RecordingsNarrowing(kept = true), selecting = true, selected = setOf("a.ogg"),
            ),
        )
        vm.open(DeepLink.Link(DeepLink.Kind.HOME, null))
        awaitMain("the list") { vm.state.value.screen == Screen.HOME }
        val s = vm.state.value
        assertEquals(HomeTab.RECORDINGS, s.homeTab)
        // Nothing narrowing it, nothing selected: the media notification's
        // row is on it.
        assertEquals(RecordingsNarrowing(), s.recordingsNarrowing)
        assertFalse(s.selecting)
        assertEquals(emptySet<String>(), s.selected)
    }

    /**
     * A notification's Play during a greeting's take: the take is stopped
     * and not kept, and the recording plays. It was refused, "while your
     * greeting is recorded", with nothing being recorded any more.
     */
    @Test fun playDuringATakeStopsItAndPlays() {
        val recorder = com.jemcik.jemrec.capture.FakeRecorder(RuntimeEnvironment.getApplication())
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 0"
        // The stop answered half a second on, as from a recorder at work.
        recorder.stall = { if (it == "GS") Thread.sleep(500) }
        try {
            Recordings.override = { listOf(olivia, marcus) }
            val vm = viewModel(UiState(step = SetupStep.READY, screen = Screen.ANSWERING_MACHINE, recordings = listOf(olivia, marcus)))
            vm.answeringMachineOpened()
            vm.answer.startTake()
            awaitMain("recording") { vm.answer.state.value.recordingTake }
            vm.open(DeepLink.Link(DeepLink.Kind.PLAY, olivia.name))
            awaitMain("playing", 10_000) { vm.state.value.playingName == olivia.name }
            assertTrue(recorder.heard.any { it.key == "GS" })
            assertFalse(com.jemcik.jemrec.answering.Greeting.takeListening)
        } finally {
            recorder.close()
            com.jemcik.jemrec.answering.Greeting.letGoOfAnyTake()
        }
    }

    /** A link lets a question left open go: one that changed the screen left
     *  "Start fresh?" or "Delete all for good?" to come back unasked on the
     *  next visit - one reflex tap deleting for good. */
    @Test fun aLinkLetsAQuestionLeftOpenGo() {
        Recordings.override = { emptyList() }
        val olivia = recording("20261021_140500", "Olivia Bennett")
        val vm = viewModel(
            UiState(
                step = SetupStep.READY, screen = Screen.SETTINGS, confirmingReset = true, confirmingEmptyTrash = true,
                confirmingDeleteSelected = true, askingToTurnOff = true, shareChoice = olivia,
                details = RecordingDetails(olivia), choosingSpeed = true,
            ),
        )
        vm.open(DeepLink.Link(DeepLink.Kind.HOME, null))
        awaitMain("the list") { vm.state.value.screen == Screen.HOME }
        val s = vm.state.value
        assertFalse(s.confirmingReset)
        assertFalse(s.confirmingEmptyTrash)
        assertFalse(s.confirmingDeleteSelected)
        assertFalse(s.askingToTurnOff)
        assertNull(s.shareChoice)
        assertNull(s.details)
        assertFalse(s.choosingSpeed)
    }

    /** Pair again: home, on the pairing step's way back. */
    @Test fun pairAgainGoesHomeAsLost() {
        Recordings.override = { emptyList() }
        val vm = viewModel(UiState(step = SetupStep.READY, screen = Screen.SETTINGS, pairingRefused = true))
        vm.open(DeepLink.Link(DeepLink.Kind.PAIR_AGAIN, null))
        awaitMain("home") { vm.state.value.screen == Screen.HOME }
        assertTrue(vm.state.value.pairingLost)
        assertFalse(vm.state.value.pairingRefused)
        settle(vm)
    }

    /** The background warning's button: the warning goes, and the phone's
     *  own screen opens - here, with no vendor screen, JemRec's app page. */
    @Test fun backgroundSettingsTakesTheWarningAwayAndOpensTheScreen() {
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.notify(35, Notification.Builder(app, "x").setSmallIcon(R.drawable.ic_notify_warning).build())
        val vm = viewModel()
        vm.open(DeepLink.Link(DeepLink.Kind.BACKGROUND_SETTINGS, null))
        settle(vm)
        assertTrue(manager.activeNotifications.none { it.id == 35 })
        val opened: Intent = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened.action)
        assertEquals(app.packageName, opened.data?.schemeSpecificPart)
    }

    /** The Battery notice's Open App info: Android's page for JemRec, opened
     *  from JemRec's own activity - the notification's button names no
     *  implicit intent (CodeQL, PR #105). */
    @Test fun batterySettingsOpensAppInfo() {
        val vm = viewModel()
        vm.open(DeepLink.Link(DeepLink.Kind.BATTERY_SETTINGS, null))
        settle(vm)
        val opened: Intent = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened.action)
        assertEquals(app.packageName, opened.data?.schemeSpecificPart)
    }

    /** The calls not recorded, tapped: the Calls tab, where each says it was
     *  not, and the notification seen; its button runs the self-test. */
    @Test fun theMissedCallsTapOpensTheCallsTab() {
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.notify(32, Notification.Builder(app, "x").setSmallIcon(R.drawable.ic_notify_warning).build())
        val kept = com.jemcik.jemrec.ui.RecordingsNarrowing(kept = true)
        val vm = viewModel(
            UiState(
                step = SetupStep.READY, screen = Screen.SETTINGS, recordingsNarrowing = kept,
                callsNarrowing = com.jemcik.jemrec.ui.CallsNarrowing(favorites = true, query = "x", person = Person("Marcus Chen")),
            ),
        )
        vm.open(DeepLink.Link(DeepLink.Kind.CALLS, null))
        awaitMain("the Calls tab") { vm.state.value.homeTab == HomeTab.CALLS }
        assertEquals(Screen.HOME, vm.state.value.screen)
        // Narrowed to the calls not recorded - a Favorites or a search there
        // hid them - and the Recordings tab's own left as it was.
        assertEquals(com.jemcik.jemrec.ui.CallsNarrowing(notRecorded = true), vm.state.value.callsNarrowing)
        assertEquals(kept, vm.state.value.recordingsNarrowing)
        assertTrue("the notification seen and taken down", manager.activeNotifications.none { it.id == 32 })
        settle(vm)
    }

    /** "Missed call"'s tap: the Calls tab, not narrowed, and the calls not
     *  recorded still up, unread - its call is the answering machine's
     *  (1.16's review). */
    @Test fun theMissedCallsTapLeavesTheCallsNotRecordedUp() {
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.notify(32, Notification.Builder(app, "x").setSmallIcon(R.drawable.ic_notify_warning).build())
        val vm = viewModel(UiState(step = SetupStep.READY))
        vm.open(DeepLink.Link(DeepLink.Kind.CALLS, com.jemcik.jemrec.calls.MissedCallNotice.LINK))
        awaitMain("the Calls tab") { vm.state.value.homeTab == HomeTab.CALLS }
        assertEquals(com.jemcik.jemrec.ui.CallsNarrowing(), vm.state.value.callsNarrowing)
        assertTrue(manager.activeNotifications.any { it.id == 32 })
        settle(vm)
    }

    /** Another notification's Self-test - a silent recording's - leaves
     *  the calls not recorded up, unread; only theirs takes them down. */
    @Test fun onlyTheMissedCallsSelfTestTakesThemDown() {
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.notify(32, Notification.Builder(app, "x").setSmallIcon(R.drawable.ic_notify_warning).build())
        val vm = viewModel(UiState(step = SetupStep.READY))
        vm.open(DeepLink.Link(DeepLink.Kind.SELF_TEST, null))
        awaitMain("Diagnostics") { vm.state.value.screen == Screen.DIAGNOSTICS }
        assertTrue(manager.activeNotifications.any { it.id == 32 })
        vm.open(DeepLink.Link(DeepLink.Kind.SELF_TEST, com.jemcik.jemrec.calls.MissedCalls.LINK))
        awaitMain("taken down") { manager.activeNotifications.none { it.id == 32 } }
        settle(vm)
    }

    /** The background warning, tapped: Settings, whose Troubleshooting
     *  opens the phone maker's screen; its button opens that screen itself. */
    @Test fun theBackgroundWarningsTapOpensSettings() {
        val vm = viewModel(UiState(step = SetupStep.READY))
        vm.open(DeepLink.Link(DeepLink.Kind.SETTINGS, null))
        awaitMain("Settings") { vm.state.value.screen == Screen.SETTINGS }
        // Its row asked into view: Settings' top said nothing of it.
        assertEquals(SettingsSpot.BACKGROUND, vm.state.value.settingsSpot)
        vm.spotShown()
        assertNull(vm.state.value.settingsSpot)
        settle(vm)
    }

    /** The tap on the notice an after-call Delete leaves: Recently deleted,
     *  where the recording is, from wherever the app was. */
    @Test fun theMovedNoticesTapOpensRecentlyDeleted() {
        val vm = viewModel(UiState(step = SetupStep.READY))
        vm.open(DeepLink.Link(DeepLink.Kind.TRASH, olivia.name))
        awaitMain("Recently deleted") { vm.state.value.screen == Screen.TRASH }
        settle(vm)
    }

    /** Recording saved elsewhere's Choose again: home, and Android's folder
     *  picker asked for - kept until the screen takes it. */
    @Test fun chooseAgainAsksForThePicker() {
        val vm = viewModel(UiState(step = SetupStep.READY, screen = Screen.SETTINGS))
        vm.open(DeepLink.Link(DeepLink.Kind.CHOOSE_FOLDER, null))
        awaitMain("home") { vm.state.value.screen == Screen.HOME }
        val asked = kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withTimeoutOrNull(5_000) { vm.folderPickRequests.first() to true }
        }
        assertNotNull("the picker asked for", asked)
        settle(vm)
    }
}
