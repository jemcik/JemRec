package com.jemcik.jemrec.ui.screens

import android.Manifest
import android.app.NotificationManager
import androidx.core.net.toUri
import com.jemcik.jemrec.DeepLink
import com.jemcik.jemrec.calls.AfterCall
import com.jemcik.jemrec.calls.CallLedger
import com.jemcik.jemrec.capture.AudioCheck
import com.jemcik.jemrec.recordings.FakeMediaStore
import com.jemcik.jemrec.recordings.FakeStorage
import com.jemcik.jemrec.recordings.PlacesAnswered
import com.jemcik.jemrec.recordings.Recordings
import com.jemcik.jemrec.ui.MainViewModel
import com.jemcik.jemrec.ui.UiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import kotlinx.coroutines.launch
import java.io.File

/** A notification's Play for a recording something else deleted: it says so,
 *  and the notification goes, as nothing is left for it to offer. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class RecordingNoLongerThereTest : ScreenTest() {

    @Test fun aTapThatFindsItGoneTakesTheNotificationAway() {
        val app = RuntimeEnvironment.getApplication()
        // MediaStore answering, with nothing: with no provider at all,
        // Robolectric's resolver gives no cursor - MediaStore not answering.
        FakeMediaStore.install()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = app.getSystemService(NotificationManager::class.java)
        val name = "20261020_101010_in.ogg"
        val call = AfterCall.Call(
            name, "content://media/external/audio/media/5".toUri(), null, 12.0, true, 0L, "Priya Shah", AudioCheck.Verdict.FINE, true,
        )
        assertEquals(true, AfterCall.show(app, call))
        assertEquals(1, manager.activeNotifications.size)
        val vm = viewModel()
        vm.open(DeepLink.Link(DeepLink.Kind.PLAY, name))
        settle(vm)
        assertEquals(0, manager.activeNotifications.size)
    }

    /** A tap whose recording is in the standard folder, gone from it, while
     *  the chosen folder does not answer: its own place answered, so it is
     *  no longer there and its notification goes. Until 1.19.1 any place
     *  silent kept it up, asked of every place. */
    @Test fun aTapOnOneGoneFromAPlaceThatAnsweredTakesItAwayWhileAnotherDidNot() {
        assertEquals(0, tapWhileTheFolderIsSilent(inTheFolder = false))
    }

    /** The same tap on one saved in the chosen folder: it may be there
     *  still, and its notification stays. */
    @Test fun aTapOnOneInTheFolderThatIsSilentKeepsItsNotification() {
        assertEquals(1, tapWhileTheFolderIsSilent(inTheFolder = true))
    }

    /** And its Share, the same way. */
    @Test fun aShareOfOneInTheFolderThatIsSilentKeepsItsNotification() {
        assertEquals(1, tapWhileTheFolderIsSilent(inTheFolder = true, kind = DeepLink.Kind.SHARE))
    }

    /** [kind] tapped on a call's notification, its recording in no list,
     *  the chosen folder silent: how many notifications are left. */
    private fun tapWhileTheFolderIsSilent(inTheFolder: Boolean, kind: DeepLink.Kind = DeepLink.Kind.PLAY): Int {
        val app = RuntimeEnvironment.getApplication()
        FakeMediaStore.install()
        com.jemcik.jemrec.recordings.FakeFolder.install(app)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = app.getSystemService(NotificationManager::class.java)
        val name = "20261020_101010_in.ogg"
        val uri = if (inTheFolder) {
            android.provider.DocumentsContract.buildDocumentUriUsingTree(com.jemcik.jemrec.recordings.FakeFolder.tree, "primary:Calls/$name")
        } else {
            "content://media/external/audio/media/5".toUri()
        }
        val call = AfterCall.Call(name, uri, null, 12.0, true, 0L, "Priya Shah", AudioCheck.Verdict.FINE, true)
        assertEquals(true, AfterCall.show(app, call))
        com.jemcik.jemrec.recordings.FakeFolder.listing = java.io.IOException("the provider went away")
        try {
            val vm = viewModel()
            vm.open(DeepLink.Link(kind, name, com.jemcik.jemrec.recordings.PlacesAnswered.placeOf(uri, null)))
            settle(vm)
            assertFalse(vm.state.value.everyPlaceAnswered)
        } finally {
            com.jemcik.jemrec.recordings.FakeFolder.listing = null
        }
        return manager.activeNotifications.size
    }

    /** The same tap while MediaStore gives no answer, from a notification
     *  posted before 1.19.1, whose link does not say where the recording
     *  was saved - asked of every place: the recording may be
     *  there still, so its notification stays and the snackbar says why -
     *  until 1.19.1 "no longer there", the notification taken away (1.19's
     *  lows, E1). */
    @Test fun aTapWhileAPlaceDoesNotAnswerKeepsTheNotification() {
        val app = RuntimeEnvironment.getApplication()
        FakeMediaStore.install()
        FakeMediaStore.answers = false
        try {
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            val manager = app.getSystemService(NotificationManager::class.java)
            val name = "20261020_101010_in.ogg"
            val call = AfterCall.Call(
                name, "content://media/external/audio/media/5".toUri(), null, 12.0, true, 0L, "Priya Shah", AudioCheck.Verdict.FINE, true,
            )
            assertEquals(true, AfterCall.show(app, call))
            val vm = viewModel()
            val heard = mutableListOf<String>()
            val listening = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch {
                vm.notices.collect { heard += it }
            }
            try {
                vm.open(DeepLink.Link(DeepLink.Kind.PLAY, name))
                settle(vm)
            } finally {
                listening.cancel()
            }
            assertEquals(1, manager.activeNotifications.size)
            assertEquals(listOf("JemRec could not reach the folder that holds that recording"), heard)
        } finally {
            FakeMediaStore.answers = true
        }
    }

    /** A notification's link to a recording saved for Honor's Phone app
     *  before 1.2 under a name it cannot read: the list's reading renames
     *  it (HonorRenames), and the link still finds it, under the name it has
     *  now - not "no longer there", its notification taken away (review,
     *  2026-11-18). */
    @Test fun aLinkFindsTheRecordingRenamedSince() {
        val app = RuntimeEnvironment.getApplication()
        FakeStorage.forgetFileProviderFolders()
        FakeMediaStore.install(File(app.cacheDir, "media"))
        com.jemcik.jemrec.recordings.FakeFolder.install(app, id = "primary:Sounds/CallRecord")
        val old = "+380954388250@+380954388250_20261117155459.ogg"
        com.jemcik.jemrec.recordings.FakeFolder.file(old)
        val vm = viewModel()
        vm.open(DeepLink.Link(DeepLink.Kind.SHARE, old))
        settle(vm)
        assertEquals("+380954388250_20261117155459.ogg", vm.state.value.shareChoice?.name)
    }

    /** A message Android will not let this app move, its notification up,
     *  selected and deleted, and Android's question out. */
    private fun askedAbout(): Pair<MainViewModel, NotificationManager> {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val name = "20261020_101010_in.ogg"
        FakeMediaStore.install(File(app.cacheDir, "media"))
        FakeMediaStore.rows += FakeMediaStore.Row(5, name, notOurs = true)
        val call = AfterCall.Call(
            name, FakeMediaStore.uriOf(5), null, 12.0, true, 0L, "Priya Shah", AudioCheck.Verdict.FINE, true,
        )
        assertEquals(true, AfterCall.show(app, call))
        val row = Recordings.describe(name, FakeMediaStore.uriOf(5), 1000, 1000)
        val vm = viewModel(UiState(recordings = listOf(row), selected = setOf(name), selecting = true))
        vm.confirmDeleteSelected()
        settle(vm)
        assertNotNull(vm.state.value.deleteConsent)
        return vm to app.getSystemService(NotificationManager::class.java)
    }

    /**
     * Two deletes Android must be asked about, said yes to while busy - the
     * second for a row picked between: each is asked in turn, a yes taking
     * its own recording's notification only. One question was held between
     * them: the first was never asked, or its yes took the other's
     * notification and left its own.
     */
    @Test fun twoQuestionsAreAskedInTurn() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        FakeMediaStore.install(File(app.cacheDir, "media"))
        val names = listOf("20261020_101010_in.ogg", "20261020_111111_in.ogg")
        val rows = names.mapIndexed { i, name ->
            FakeMediaStore.rows += FakeMediaStore.Row(5L + i, name, notOurs = true)
            val call = AfterCall.Call(
                name, FakeMediaStore.uriOf(5L + i), null, 12.0, true, 0L, "Priya Shah", AudioCheck.Verdict.FINE, true,
            )
            assertEquals(true, AfterCall.show(app, call))
            Recordings.describe(name, FakeMediaStore.uriOf(5L + i), 1000, 1000)
        }
        val manager = app.getSystemService(NotificationManager::class.java)
        val vm = viewModel(UiState(recordings = rows, selected = setOf(names[0]), selecting = true))
        val busy = HeldBusy(rows)
        try {
            busy.hold(vm)
            vm.confirmDeleteSelected()
            vm.toggleSelected(rows[1])
            vm.confirmDeleteSelected()
            busy.release()
            settle(vm)
            // The provider read from here on, as a yes is acted on.
            Recordings.override = null

            assertNotNull("the first asked", vm.state.value.deleteConsent)
            vm.onDeleteConsentShown()
            yes(5)
            vm.onDeleteConsentResult(true)
            settle(vm)
            // The second's left: tied to its recording as AfterCall ties it.
            assertEquals(
                listOf(com.jemcik.jemrec.recordings.WaveformCache.hashOf(names[1])),
                manager.activeNotifications.map { it.notification.extras.getString("com.jemcik.jemrec.aftercall.RECORDING") },
            )
            assertNotNull("the second asked once the first is answered", vm.state.value.deleteConsent)
            vm.onDeleteConsentShown()
            yes(6)
            vm.onDeleteConsentResult(true)
            settle(vm)
            assertEquals(0, manager.activeNotifications.size)
        } finally {
            Recordings.override = null
        }
    }

    /** Android's no to a restore is said as a restore's: it was "deletion
     *  cancelled". */
    @Test fun aRestoreRefusedIsSaidAsOne() {
        val app = RuntimeEnvironment.getApplication()
        FakeMediaStore.install(File(app.cacheDir, "media"))
        val name = "20261020_101010_in.ogg"
        FakeMediaStore.rows += FakeMediaStore.Row(5, name, notOurs = true, trashed = true)
        val row = Recordings.describe(name, FakeMediaStore.uriOf(5), 1000, 1000)
        val vm = viewModel(UiState(screen = com.jemcik.jemrec.ui.Screen.TRASH, trashed = listOf(row)))
        vm.restore(row)
        settle(vm)
        assertNotNull("Android asked", vm.state.value.deleteConsent)
        vm.onDeleteConsentShown()
        vm.onDeleteConsentResult(false)
        settle(vm)
        val log = vm.state.value.log
        assertTrue(log, log.contains("restore cancelled"))
        assertFalse(log, log.contains("deletion cancelled"))
    }

    /**
     * Delete all for good, Android asked about a row not ours: a yes marks
     * the call's ledger entry gone where the row is gone after - its place
     * no longer asked, so the Calls tab says "Recording deleted" after a
     * folder change too - and a no, or a yes whose delete failed (Android
     * answers yes all the same), marks nothing (1.19.1's review, rounds 2
     * and 3).
     */
    @Test fun androidsYesToDeletingForGoodMarksTheCallGone() {
        val start = System.currentTimeMillis() - 60_000
        for ((granted, rowGone) in listOf(false to false, true to false, true to true)) {
            val app = RuntimeEnvironment.getApplication()
            val name = "20261020_101010_in.ogg"
            val tree = "content://com.example.docs/tree/primary%3ACalls"
            FakeMediaStore.install(File(app.cacheDir, "media"))
            FakeMediaStore.rows += FakeMediaStore.Row(5, name, notOurs = true, trashed = true)
            CallLedger.noteRecording(app, start, true, 12, place = tree)
            val row = Recordings.describe(name, FakeMediaStore.uriOf(5), 1000, 1000).copy(startUtc = start)
            val vm = viewModel(UiState(screen = com.jemcik.jemrec.ui.Screen.TRASH, trashed = listOf(row)))
            vm.confirmEmptyTrash()
            settle(vm)
            assertNotNull("Android asked", vm.state.value.deleteConsent)
            vm.onDeleteConsentShown()
            if (rowGone) FakeMediaStore.rows.clear()
            vm.onDeleteConsentResult(granted)
            settle(vm)
            assertEquals("yes $granted, gone $rowGone", if (rowGone) PlacesAnswered.GONE else tree, CallLedger.read(app).recordings.single().place)
        }
    }

    /** Two deletes for good, the second asked for while the first's
     *  question is out: each yes marks its own call - the question waiting
     *  its turn carries what it deletes. */
    @Test fun aQuestionWaitingItsTurnMarksItsOwnCall() {
        val app = RuntimeEnvironment.getApplication()
        val now = System.currentTimeMillis()
        val names = listOf("20261020_101010_in.ogg", "20261020_111111_in.ogg")
        FakeMediaStore.install(File(app.cacheDir, "media"))
        names.forEachIndexed { i, name ->
            FakeMediaStore.rows += FakeMediaStore.Row(5L + i, name, notOurs = true, trashed = true)
            CallLedger.noteRecording(app, now - 60_000 + i, true, 12, place = "media")
            com.jemcik.jemrec.recordings.RecordingMarks.Starts.note(
                app, mapOf(name to com.jemcik.jemrec.recordings.RecordingMarks.Starts.Start(now - 60_000 + i)),
            )
        }
        val first = Recordings.describe(names[0], FakeMediaStore.uriOf(5), 1000, 1000).copy(startUtc = now - 60_000)
        val vm = viewModel(UiState(screen = com.jemcik.jemrec.ui.Screen.TRASH, trashed = listOf(first)))
        vm.confirmEmptyTrash()
        settle(vm)
        assertNotNull("the first asked", vm.state.value.deleteConsent)
        assertEquals("the list read again", 2, vm.state.value.trashed.size)
        vm.confirmEmptyTrash()
        settle(vm)
        vm.onDeleteConsentShown()
        FakeMediaStore.rows.removeAll { it.id == 5L }
        vm.onDeleteConsentResult(true)
        settle(vm)
        assertNotNull("the second asked", vm.state.value.deleteConsent)
        vm.onDeleteConsentShown()
        FakeMediaStore.rows.removeAll { it.id == 6L }
        vm.onDeleteConsentResult(true)
        settle(vm)
        assertEquals(
            mapOf(now - 60_000 to PlacesAnswered.GONE, now - 59_999 to PlacesAnswered.GONE),
            CallLedger.read(app).recordings.associate { it.startMillis to it.place },
        )
    }

    /** What Android does on a yes to its question, which the fake provider
     *  does not do by itself: the row moved to its trash. */
    private fun yes(id: Long) {
        FakeMediaStore.rows.single { it.id == id }.trashed = true
    }

    @Test fun androidsYesTakesTheNotificationOfWhatItMoved() {
        val (vm, manager) = askedAbout()
        assertEquals(1, manager.activeNotifications.size)
        yes(5)
        vm.onDeleteConsentResult(true)
        settle(vm)
        assertEquals(0, manager.activeNotifications.size)
    }

    /** A yes for one copy, another by its name still listed - in app
     *  storage here: the notice is the other's too, and stays (1.19's lows). */
    @Test fun androidsYesLeavesTheNotificationOfACopyStillListed() {
        FakeStorage.forgetFileProviderFolders()
        val (vm, manager) = askedAbout()
        FakeStorage.appFile(RuntimeEnvironment.getApplication(), "20261020_101010_in.ogg")
        yes(5)
        vm.onDeleteConsentResult(true)
        settle(vm)
        assertEquals(1, manager.activeNotifications.size)
    }

    /** Delete all for good with one recording an Undo brought back meanwhile
     *  and one Android must be asked about: "asking Android about 1" - until
     *  1.19.1 the one brought back was counted as asked about (1.19's lows,
     *  G4). */
    @Test fun deleteAllForGoodCountsWhatAndroidIsAskedAbout() {
        val app = RuntimeEnvironment.getApplication()
        FakeMediaStore.install(File(app.cacheDir, "media"))
        FakeMediaStore.rows += FakeMediaStore.Row(5, "20261020_101010_in.ogg", notOurs = true, trashed = true)
        // In Recently deleted as the screen read it; back in the list since.
        FakeMediaStore.rows += FakeMediaStore.Row(6, "20261021_101010_in.ogg")
        val rows = listOf(5L to "20261020_101010_in.ogg", 6L to "20261021_101010_in.ogg").map { (id, name) ->
            Recordings.describe(name, FakeMediaStore.uriOf(id), 1000, 1000)
        }
        val vm = viewModel(UiState(screen = com.jemcik.jemrec.ui.Screen.TRASH, trashed = rows))
        vm.askEmptyTrash()
        vm.confirmEmptyTrash()
        settle(vm)
        assertNotNull("Android asked", vm.state.value.deleteConsent)
        val log = vm.state.value.log
        assertTrue(log, log.contains("asking Android about 1"))
        assertFalse(log, log.contains("asking Android about 2"))
    }

    @Test fun androidsNoLeavesIt() {
        val (vm, manager) = askedAbout()
        vm.onDeleteConsentResult(false)
        settle(vm)
        assertEquals(1, manager.activeNotifications.size)
    }

    @Test fun aListingThatFailsTakesNoNotificationWithIt() {
        val (vm, manager) = askedAbout()
        // Nothing is listed: that says nothing of a recording not asked about.
        FakeMediaStore.listing = IllegalStateException("no")
        val app = RuntimeEnvironment.getApplication()
        val other = AfterCall.Call(
            "20261021_101010_in.ogg", FakeMediaStore.uriOf(6), null, 12.0, true, 0L, "Sam", AudioCheck.Verdict.FINE, true,
        )
        assertEquals(true, AfterCall.show(app, other))
        vm.onDeleteConsentResult(true)
        settle(vm)
        assertEquals(1, manager.activeNotifications.size)
    }

    @Test fun aTapThatFindsItThereLeavesTheNotificationAlone() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        FakeStorage.forgetFileProviderFolders()
        val manager = app.getSystemService(NotificationManager::class.java)
        val name = "20261020_101010_in.ogg"
        val file = FakeStorage.appFile(app, name)
        val call = AfterCall.Call(
            name, FakeStorage.appUri(app, file), file.absolutePath, 12.0, true, 0L, "Priya Shah", AudioCheck.Verdict.FINE, true,
        )
        assertEquals(true, AfterCall.show(app, call))
        val vm = viewModel()
        vm.open(DeepLink.Link(DeepLink.Kind.SHARE, name))
        settle(vm)
        assertEquals(1, manager.activeNotifications.size)
    }
}
