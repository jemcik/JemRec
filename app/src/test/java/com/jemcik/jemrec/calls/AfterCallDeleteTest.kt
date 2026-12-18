package com.jemcik.jemrec.calls

import android.app.Notification
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Looper
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.capture.AudioCheck
import com.jemcik.jemrec.recordings.FakeFolder
import com.jemcik.jemrec.recordings.FakeMediaStore
import com.jemcik.jemrec.recordings.FakeStorage
import com.jemcik.jemrec.recordings.RecordingLocation
import com.jemcik.jemrec.recordings.RecordingStore
import com.jemcik.jemrec.recordings.Recordings
import com.jemcik.jemrec.recordings.Trash
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.File
import java.util.Date

/**
 * The after-call notice's Delete in one tap, and the Undo it leaves (1.19,
 * #165, #212): what moves to Recently deleted and back, what the notice says
 * at each step, and every case in the plan's table (tmp/one-tap-delete) that
 * a unit test reaches - real files, in app storage or a chosen folder.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class AfterCallDeleteTest {

    private val app = RuntimeEnvironment.getApplication()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val minute = 60_000L
    private val twelveHours = 12L * 60 * 60 * 1000
    private val movedOne = "Moved to Recently deleted, where it can be restored for ${Trash.DAYS} days."
    private val oneOfTwo = "1 of 2 parts moved to Recently deleted, where it can be restored for ${Trash.DAYS} days."

    @Before fun setUp() {
        FakeStorage.forgetFileProviderFolders()
        // An empty one that answers: with none, Robolectric's resolver gives
        // no cursor, which is MediaStore not answering.
        FakeMediaStore.install()
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(PackageManager.PERMISSION_GRANTED, app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS))
    }

    /** A call recorded [minutesAgo] in app storage, its notice up. */
    private fun recorded(
        minutesAgo: Long = 10,
        message: Boolean = false,
        verdict: AudioCheck.Verdict = AudioCheck.Verdict.FINE,
        missedMs: Long? = null,
    ): AfterCall.Call {
        val at = System.currentTimeMillis() - minutesAgo * minute
        val name = RecordingStore.nameFor(Date(at), incoming = true)
        val file = FakeStorage.appFile(app, name)
        val call = AfterCall.Call(
            name, FakeStorage.appUri(app, file), file.absolutePath, 12.0, true, at, "Priya Shah", verdict, message,
            missedMs = missedMs,
        )
        assertTrue(AfterCall.show(app, call))
        return call
    }

    /** A call recorded in two parts, in app storage, its notice up. */
    private fun inParts(): AfterCall.Call {
        val parts = listOf(12L, 11L).map { minutesAgo ->
            val name = RecordingStore.nameFor(Date(System.currentTimeMillis() - minutesAgo * minute), incoming = true)
            val file = FakeStorage.appFile(app, name)
            AfterCall.Call.Part(name, FakeStorage.appUri(app, file), file.absolutePath)
        }
        val call = AfterCall.Call(
            parts[0].name, parts[0].uri, parts[0].filePath, 24.0, true, System.currentTimeMillis() - 12 * minute,
            "Priya Shah", AudioCheck.Verdict.FINE, parts = parts, between = 30.0,
        )
        assertTrue(AfterCall.show(app, call))
        return call
    }

    private fun listed() = Recordings.list(app).map { it.name }
    private fun trashed() = Trash.list(app).map { it.name }
    private fun only(): Notification = manager.activeNotifications.single().notification
    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
    private fun Notification.buttons() = actions.orEmpty().map { it.title.toString() }
    private fun Notification.action(label: String) = actions.single { it.title.toString() == label }

    /** Undo tapped on the notice [n]: what its intent carries, as the
     *  receiver hands it on. */
    private fun undo(n: Notification = only()) {
        val intent = shadowOf(n.action("Undo").actionIntent).savedIntent
        AfterCall.undo(app, AfterCall.Call.from(intent)!!, AfterCall.movedOn(intent))
    }

    /** An Undo that names nothing - its intent's names lost - brings
     *  nothing back and says nothing gone: none of nothing was deleted for
     *  good. Until 1.19.1 it said "Could not bring it back: it was deleted
     *  for good." over the call's notice. */
    @Test fun anUndoThatNamesNothingSaysNothingGone() {
        val call = recorded()
        AfterCall.undo(app, call, emptyList())
        assertEquals(listOf(call.name), listed())
        assertEquals("Priya Shah", only().title())
        assertEquals(listOf("Play", "Share", "Delete"), only().buttons())
    }

    @Test fun deleteMovesItInOneTapAndLeavesUndo() {
        val call = recorded()
        AfterCall.delete(app, call)
        assertFalse(call.name in listed())
        assertEquals(listOf(call.name), trashed())
        val n = manager.activeNotifications.single()
        assertEquals("in the everyday notice's place", 33, n.id)
        val moved = n.notification
        assertEquals("jemrec.aftercall.v2", moved.channelId)
        assertEquals("Priya Shah", moved.title())
        assertEquals(movedOne, moved.text())
        assertEquals(listOf("Undo"), moved.buttons())
        // Undo needs no unlock: bringing a recording back loses nothing, and
        // the notice changes in place, the shade left open.
        assertFalse(moved.action("Undo").isAuthenticationRequired)
        assertEquals(twelveHours, moved.timeoutAfter)
        assertEquals(Notification.VISIBILITY_PRIVATE, moved.visibility)
        // Silent by its group, as AndroidX's setSilent makes one: posted
        // anew, the trash having taken the notice it replaces down.
        assertEquals("jemrec.aftercall.moved", moved.group)
        assertEquals(Notification.GROUP_ALERT_SUMMARY, moved.groupAlertBehavior)
        // A tap opens Recently deleted, where it is, and the notice goes.
        val tap = shadowOf(moved.contentIntent).savedIntent
        assertEquals("TRASH", tap.getStringExtra("link"))
        assertEquals(call.name, tap.getStringExtra("name"))
        assertEquals(Notification.FLAG_AUTO_CANCEL, moved.flags and Notification.FLAG_AUTO_CANCEL)
    }

    @Test fun undoBringsItBackAndItsNoticeAsItWas() {
        val call = recorded()
        AfterCall.delete(app, call)
        undo()
        assertTrue(call.name in listed())
        assertEquals(emptyList<String>(), trashed())
        assertEquals("Recorded, 12 s", only().text())
        assertEquals(listOf("Play", "Share", "Delete"), only().buttons())
    }

    /** Posted anew - Trash.trash took the notice it replaces down - a
     *  message's would sound again on its channel: it is silenced, as
     *  AndroidX's setSilent does it (AfterCall.silenced). */
    @Test fun aMessagesMovedNoticeIsSilentAndStaysAsLongAsTheMessage() {
        val call = recorded(message = true)
        AfterCall.delete(app, call)
        val moved = only()
        assertEquals("jemrec.messages.v2", moved.channelId)
        // A message's notice stays until dismissed; this one no longer than
        // Recently deleted keeps the message, nor its Undo.
        assertEquals(Trash.KEEP_MS, moved.timeoutAfter)
        assertEquals("jemrec.aftercall.moved", moved.group)
        assertEquals(Notification.GROUP_ALERT_SUMMARY, moved.groupAlertBehavior)
        undo()
        assertTrue(call.name in listed())
        assertEquals("12 s message", only().text())
    }

    @Test fun aCallInPartsGoesAndComesBackWhole() {
        val call = inParts()
        AfterCall.delete(app, call)
        assertEquals(call.parts.map { it.name }.toSet(), trashed().toSet())
        assertEquals("Both parts moved to Recently deleted, where they can be restored for ${Trash.DAYS} days.", only().text())
        undo()
        assertTrue(listed().containsAll(call.parts.map { it.name }))
        assertEquals(emptyList<String>(), trashed())
    }

    /** One part trashed from the list before: Delete moves the other, and
     *  its Undo brings back only that one - the first was deleted on
     *  purpose, as CallVault's Undo restores only what its Delete made. The
     *  second part: the first's trash takes the call's notice down with it,
     *  its tag the call's name. */
    @Test fun undoBringsBackOnlyWhatItsDeleteMoved() {
        val call = inParts()
        val second = Recordings.list(app).single { it.name == call.parts[1].name }
        Trash.trashAll(app, listOf(second))
        AfterCall.delete(app, call)
        // Counted against the call's parts (1.19's last review).
        assertEquals(oneOfTwo, only().text())
        undo()
        assertEquals(listOf(call.parts[1].name), trashed())
        assertTrue(call.parts[0].name in listed())
    }

    /** One part of two restored in the app: the other is still in Recently
     *  deleted, and the notice keeps its Undo for it; the second restored
     *  too, the notice goes. */
    @Test fun onePartRestoredInTheAppLeavesTheUndoForTheOther() {
        val call = inParts()
        AfterCall.delete(app, call)
        Trash.restore(app, Trash.list(app).single { it.name == call.parts[0].name })
        assertEquals(listOf("Undo"), only().buttons())
        Trash.restore(app, Trash.list(app).single())
        assertEquals(0, manager.activeNotifications.size)
    }

    /** The same for a part deleted for good: the notice goes by what it
     *  moved, not by its call's name, which is the first part's. */
    @Test fun onePartDeletedForGoodLeavesTheUndoForTheOther() {
        val call = inParts()
        AfterCall.delete(app, call)
        Trash.deleteForGood(app, Trash.list(app).filter { it.name == call.parts[0].name })
        assertEquals(listOf("Undo"), only().buttons())
        undo()
        assertEquals("Could not bring it all back: part of it was deleted for good.", only().text())
        assertTrue(call.parts[1].name in listed())
    }

    /** The second part deleted for good, the first restored before: nothing
     *  it moved is left, and the notice goes - by what it moved, as the
     *  second part's name is not its call's. */
    @Test fun theLastPartDeletedForGoodTakesTheNoticeDown() {
        val call = inParts()
        AfterCall.delete(app, call)
        Trash.restore(app, Trash.list(app).single { it.name == call.parts[0].name })
        assertEquals(listOf("Undo"), only().buttons())
        Trash.deleteForGood(app, Trash.list(app).filter { it.name == call.parts[1].name })
        assertEquals(0, manager.activeNotifications.size)
    }

    /** The tap sent twice on a call in parts, one part trashed from the list
     *  before: the second leaves the first's Undo, which brings back only
     *  the part it moved (round 2's review: naming every part, it brought
     *  back the other too). */
    @Test fun theTapSentTwiceOnACallInPartsKeepsItsUndoToWhatItMoved() {
        val call = inParts()
        Trash.trashAll(app, listOf(Recordings.list(app).single { it.name == call.parts[1].name }))
        AfterCall.delete(app, call)
        AfterCall.delete(app, call)
        assertEquals(oneOfTwo, only().text())
        undo()
        assertEquals(listOf(call.parts[1].name), trashed())
        assertTrue(call.parts[0].name in listed())
    }

    @Test fun undoAfterOnePartWasRestoredInTheAppBringsBackTheOther() {
        val call = inParts()
        AfterCall.delete(app, call)
        Trash.restore(app, Trash.list(app).single { it.name == call.parts[0].name })
        undo()
        assertTrue(listed().containsAll(call.parts.map { it.name }))
        assertEquals(emptyList<String>(), trashed())
        assertEquals(listOf("Play", "Delete"), only().buttons())
    }

    /** A call whose recording stopped early: its notice never times out,
     *  so its Moved one is kept as long as Recently deleted keeps the
     *  recording; Undo puts the early notice back, at its own id. */
    @Test fun aCallThatStoppedEarlyGoesAndComesBackAtItsOwnId() {
        val call = recorded(missedMs = 40_000)
        val early = manager.activeNotifications.single()
        AfterCall.delete(app, call)
        val moved = manager.activeNotifications.single()
        assertEquals(early.id, moved.id)
        assertEquals(movedOne, moved.notification.text())
        assertEquals(Trash.KEEP_MS, moved.notification.timeoutAfter)
        undo()
        assertTrue(call.name in listed())
        val back = manager.activeNotifications.single()
        assertEquals(early.id, back.id)
        assertEquals(early.notification.text(), back.notification.text())
    }

    /** Moved to Recently deleted by another app - the notice still up, as
     *  nothing of JemRec's took it down: Delete moved nothing, so it offers
     *  nothing to undo, and a tap opens Recently deleted, where it is. */
    @Test fun oneAnotherAppMovedIsToldAsThereAlreadyWithNoUndo() {
        val call = recorded()
        val file = File(call.filePath!!)
        assertTrue(file.renameTo(File(file.parentFile, Trash.nameFor(call.name, System.currentTimeMillis() + 5 * 86_400_000L))))
        AfterCall.delete(app, call)
        val note = only()
        assertEquals("Already in Recently deleted.", note.text())
        assertEquals(emptyList<String>(), note.buttons())
        assertEquals("TRASH", shadowOf(note.contentIntent).savedIntent.getStringExtra("link"))
        assertEquals(listOf(call.name), trashed())
    }

    /** One part trashed from the list, then another app trashes the other:
     *  Delete offers no Undo, which would bring back the part trashed on
     *  purpose (round 2's review of the fixes). */
    @Test fun aCallInPartsAllInRecentlyDeletedAlreadyOffersNoUndo() {
        val call = inParts()
        Trash.trashAll(app, listOf(Recordings.list(app).single { it.name == call.parts[1].name }))
        val first = File(call.parts[0].filePath!!)
        assertTrue(first.renameTo(File(first.parentFile, Trash.nameFor(call.parts[0].name, System.currentTimeMillis() + 5 * 86_400_000L))))
        AfterCall.delete(app, call)
        assertEquals("Already in Recently deleted.", only().text())
        assertEquals(emptyList<String>(), only().buttons())
    }

    /** A part restored in the app and trashed again from the list - a copy
     *  with a new expiry, later than the Delete's: Undo brings back the other
     *  part, and leaves that one where the user put it. */
    @Test fun undoLeavesAPartTrashedAgainSince() {
        val call = inParts()
        AfterCall.delete(app, call)
        Trash.restore(app, Trash.list(app).single { it.name == call.parts[0].name })
        val again = Recordings.list(app).single { it.name == call.parts[0].name }
        // As the list's Delete does it, a few seconds after the Delete.
        assertEquals(
            com.jemcik.jemrec.recordings.DeleteResult.Deleted,
            RecordingLocation.of(again.uri, again.filePath).trash(app, again.name, System.currentTimeMillis() + Trash.KEEP_MS + 5_000),
        )
        Trash.left(app, again.name)
        assertEquals(listOf("Undo"), only().buttons())
        undo()
        assertEquals(listOf(call.parts[0].name), trashed())
        assertTrue(call.parts[1].name in listed())
        // Its Play would open the first part, in Recently deleted: the call's
        // notice is not put back.
        assertEquals(0, manager.activeNotifications.size)
    }

    /** Two copies of one name in Recently deleted, and the one Delete moved
     *  deleted for good: nothing it moved is left, and the notice goes; an
     *  Undo tapped in that moment brings back nothing, the other copy not
     *  its own, and takes the notice down rather than offer Play on
     *  nothing. */
    @Test fun theCopyItMovedDeletedForGoodLeavesTheOtherCopyAlone() {
        val call = recorded()
        val older = File(FakeStorage.appFolder(app), Trash.nameFor(call.name, System.currentTimeMillis() + 2 * 86_400_000L))
        older.writeBytes(ByteArray(64) { 2 })
        AfterCall.delete(app, call)
        val moved = only()
        val itsCopy = Trash.list(app).filter { it.name == call.name }.maxBy { it.expiresAtMillis!! }
        Trash.deleteForGood(app, listOf(itsCopy))
        assertEquals(0, manager.activeNotifications.size)
        undo(moved)
        assertTrue("the other copy stays in Recently deleted", older.exists())
        assertFalse(call.name in listed())
        assertEquals(0, manager.activeNotifications.size)
    }

    /** MediaStore giving no answer at all - no cursor, a crashed provider:
     *  never read as an empty folder, nor a recording in it said to be
     *  deleted for good (1.19's review). One in app storage, whose own place
     *  always answers, is (1.19.1). */
    @Test fun aMediaStoreThatGivesNoAnswerIsNeverSaidToHaveLostIt() {
        val at = System.currentTimeMillis() - 10 * minute
        val name = RecordingStore.nameFor(Date(at), incoming = true)
        FakeMediaStore.rows += FakeMediaStore.Row(1L, name)
        val call = AfterCall.Call(name, FakeMediaStore.uriOf(1L), null, 12.0, true, at, "Priya Shah", AudioCheck.Verdict.FINE)
        assertTrue(AfterCall.show(app, call))
        AfterCall.delete(app, call)
        val moved = only()
        FakeMediaStore.answers = false
        try {
            undo(moved)
            assertEquals("Could not reach the recording's folder to bring it back.", only().text())
        } finally {
            FakeMediaStore.answers = true
        }
        assertEquals(listOf(name), trashed())
    }

    /** The same with the recording in app storage, its copy gone by another
     *  hand: its own place answered, so it was deleted for good, whatever
     *  MediaStore says - until 1.19.1 "Could not reach", asked of every place. */
    @Test fun aMediaStoreThatGivesNoAnswerLeavesAnAppStorageCopySaidDeletedForGood() {
        val call = recorded()
        AfterCall.delete(app, call)
        val moved = only()
        Trash.list(app).single().filePath!!.let { assertTrue(File(it).delete()) }
        FakeMediaStore.answers = false
        try {
            undo(moved)
            assertEquals("Could not bring it back: it was deleted for good.", only().text())
        } finally {
            FakeMediaStore.answers = true
        }
    }

    /** A chosen folder that does not answer: neither Delete nor Undo can
     *  tell where the recording is, and neither says it is gone for good. */
    @Test fun aFolderThatDoesNotAnswerIsNeverSaidToHaveLostIt() {
        FakeFolder.install(app)
        val name = RecordingStore.nameFor(Date(System.currentTimeMillis() - 10 * minute), incoming = true)
        FakeFolder.file(name)
        val row = Recordings.list(app).single { it.name == name }
        val call = AfterCall.Call(
            name, row.uri, null, 12.0, true, System.currentTimeMillis() - 10 * minute, "Priya Shah", AudioCheck.Verdict.FINE,
        )
        assertTrue(AfterCall.show(app, call))
        FakeFolder.children = java.io.IOException("the provider went away")
        try {
            AfterCall.delete(app, call)
            assertEquals("Could not delete the recording.", only().text())
        } finally {
            FakeFolder.children = null
        }
        assertTrue(AfterCall.show(app, call))
        AfterCall.delete(app, call)
        val moved = only()
        FakeFolder.children = java.io.IOException("the provider went away")
        try {
            undo(moved)
            assertEquals("Could not reach the recording's folder to bring it back.", only().text())
        } finally {
            FakeFolder.children = null
        }
        assertEquals(listOf(name), trashed())
    }

    /** A chosen folder lost - its access taken back, and every look at
     *  the library partial from then on: a restore in the app still takes
     *  the Moved notice down (review of the fixes: a guard for a silent
     *  place held every Moved notice up). */
    @Test fun aLostFolderHoldsNoMovedNoticeUp() {
        FakeFolder.install(app)
        FakeFolder.children = java.io.IOException("the provider went away")
        try {
            val call = recorded()
            AfterCall.delete(app, call)
            assertEquals(movedOne, only().text())
            Trash.restore(app, Trash.list(app).single())
            assertEquals(0, manager.activeNotifications.size)
        } finally {
            FakeFolder.children = null
        }
    }

    /** What Delete pins: the newest copy's expiry, or none where a copy does
     *  not say when it goes - it may be the one moved (TrashNames.inFolder,
     *  Android 17's provider) - or none is found. */
    @Test fun itPinsTheNewestCopyOnlyWhereEveryCopySaysWhenItGoes() {
        fun copy(expires: Long?) = Recordings.describe("a.ogg", android.net.Uri.parse("content://x/a"), 64, 0L, 0L).copy(expiresAtMillis = expires)
        assertEquals(3_000L, AfterCall.pin(listOf(copy(3_000_999L), copy(2_000_500L))))
        assertEquals(null, AfterCall.pin(listOf(copy(2_000_000L), copy(null))))
        assertEquals(null, AfterCall.pin(emptyList()))
        // An older copy trashed while the clock was ahead goes later than
        // the one just moved: the one nearest to what a move gives now is
        // the one moved (1.19's last review).
        assertEquals(10_000_000L, AfterCall.pin(listOf(copy(10_600_000_000L), copy(10_000_000_400L)), expected = 10_000_000_000L))
    }

    /** Undo's intent read back: a name with no expiry, or expiries that do
     *  not match the names, mean any copy by the name. */
    @Test fun undosIntentReadsBackWhatItCarries() {
        val call = recorded()
        AfterCall.delete(app, call)
        val intent = shadowOf(only().action("Undo").actionIntent).savedIntent
        val moved = AfterCall.movedOn(intent).single()
        assertEquals(call.name, moved.name)
        assertEquals(Trash.list(app).single().expiresAtMillis!! / 1000, moved.expiresSeconds)
        intent.putExtra("com.jemcik.jemrec.aftercall.MOVED_EXPIRIES", longArrayOf(Long.MIN_VALUE))
        assertEquals(null, AfterCall.movedOn(intent).single().expiresSeconds)
        intent.putExtra("com.jemcik.jemrec.aftercall.MOVED_EXPIRIES", longArrayOf(1L, 2L))
        assertEquals(null, AfterCall.movedOn(intent).single().expiresSeconds)
    }

    /** A note never takes the place of a newer call's notice put at the
     *  same id: a Delete sent late, its recording gone meanwhile. */
    @Test fun aNoteNeverCoversANewerCallsNotice() {
        val older = recorded(minutesAgo = 20)
        val newer = recorded(minutesAgo = 5)
        assertTrue(File(older.filePath!!).delete())
        AfterCall.delete(app, older)
        assertEquals("Recorded, 12 s", only().text())
        assertEquals(newer.name, AfterCall.Call.from(shadowOf(only().action("Delete").actionIntent).savedIntent)!!.name)
    }

    /** The one tap sent twice - two taps before the shade closed: the
     *  second finds nothing left to move, and the Undo stays. In a chosen
     *  folder, where a second rename of what moved already threw and
     *  "Could not delete" took the Undo's place. */
    @Test fun theTapSentTwiceMovesOnceAndLeavesTheUndo() {
        FakeFolder.install(app)
        val name = RecordingStore.nameFor(Date(System.currentTimeMillis() - 10 * minute), incoming = true)
        FakeFolder.file(name)
        val row = Recordings.list(app).single { it.name == name }
        val call = AfterCall.Call(
            name, row.uri, null, 12.0, true, System.currentTimeMillis() - 10 * minute, "Priya Shah", AudioCheck.Verdict.FINE,
        )
        assertTrue(AfterCall.show(app, call))
        AfterCall.delete(app, call)
        AfterCall.delete(app, call)
        assertEquals(listOf(name), trashed())
        assertEquals(movedOne, only().text())
        undo()
        assertTrue(name in listed())
    }

    /** Neither listed nor in Recently deleted - its file gone, or its
     *  folder out of reach - nothing was moved, and the notice says so. */
    @Test fun oneNotThereAnyMoreCouldNotBeDeleted() {
        val call = recorded()
        assertTrue(File(call.filePath!!).delete())
        AfterCall.delete(app, call)
        assertEquals("Could not delete the recording.", only().text())
        assertEquals(twelveHours, only().timeoutAfter)
        // Silent, as the Moved notice is: posted anew where the trash took
        // the notice down, a message's would sound again.
        assertEquals("jemrec.aftercall.moved", only().group)
        assertEquals(Notification.GROUP_ALERT_SUMMARY, only().groupAlertBehavior)
    }

    /** A note in a message's place - whose notice stays until dismissed -
     *  that says the recording is in Recently deleted goes no later than
     *  Recently deleted lets it go: when its copy goes, in 5 days here -
     *  until 1.19.1 30 days from the note (1.19's lows, E4). */
    @Test fun aNoteThatItIsInRecentlyDeletedGoesWithItsCopy() {
        val call = recorded(message = true)
        val file = File(call.filePath!!)
        val goes = System.currentTimeMillis() + 5 * 86_400_000L
        assertTrue(file.renameTo(File(file.parentFile, Trash.nameFor(call.name, goes))))
        AfterCall.delete(app, call)
        assertEquals("Already in Recently deleted.", only().text())
        val timeout = only().timeoutAfter
        assertTrue("$timeout", timeout in (goes - System.currentTimeMillis() - 60_000)..(goes - System.currentTimeMillis() + 1_000))
    }

    @Test fun undoAfterTheSwitchWentOffBringsItBackAndTakesTheNoticeAway() {
        val call = recorded()
        AfterCall.delete(app, call)
        val moved = only()
        // Written straight to its key: setEnabled takes the notice down
        // first, so this is the one way to reach Undo's other branch.
        Prefs.of(app).edit().putBoolean("after_call_notice", false).commit()
        try {
            undo(moved)
            assertTrue(call.name in listed())
            assertEquals(0, manager.activeNotifications.size)
        } finally {
            Prefs.of(app).edit().putBoolean("after_call_notice", true).commit()
        }
    }

    /** Restored in the app, from Recently deleted: the notice that says it
     *  is there goes - its Undo has nothing left to do. Restore all too. */
    @Test fun aRestoreInTheAppTakesTheMovedNoticeDown() {
        val call = recorded()
        AfterCall.delete(app, call)
        Trash.restore(app, Trash.list(app).single())
        assertTrue(call.name in listed())
        assertEquals(0, manager.activeNotifications.size)
        val other = recorded(minutesAgo = 5)
        AfterCall.delete(app, other)
        assertEquals(1, Trash.restoreAll(app, Trash.list(app)).deleted)
        assertEquals(0, manager.activeNotifications.size)
    }

    /** ...and an Undo still tapped then - read before it went - finds it
     *  listed: back already, its notice left away, as the Restore left it.
     *  Until 1.19.1 it came back as new, and a message's sounded again
     *  (1.19's lows, D). */
    @Test fun undoOnOneRestoredMeanwhileLeavesItsNoticeAway() {
        val call = recorded()
        AfterCall.delete(app, call)
        val moved = only()
        Trash.restore(app, Trash.list(app).single())
        assertEquals(0, manager.activeNotifications.size)
        undo(moved)
        assertTrue(call.name in listed())
        assertEquals(0, manager.activeNotifications.size)
    }

    /** A part deleted for good by another hand and the other's restore
     *  refused: both said, and the tap opens Recently deleted, where the
     *  rest is - until 1.19.1 only "part of it was deleted for good"
     *  (1.19's lows, G5). */
    @Test fun anUndoWithPartGoneAndPartLeftSaysBoth() {
        val call = inTwoPlaces()
        AfterCall.delete(app, call)
        val moved = only()
        assertTrue(File(Trash.list(app).single { it.name == call.parts[0].name }.filePath!!).delete())
        FakeFolder.refuses = java.io.IOException("the folder will not rename it")
        try {
            undo(moved)
        } finally {
            FakeFolder.refuses = null
        }
        val note = only()
        assertEquals(
            "Could not bring it all back: part of it was deleted for good, the rest is in Recently deleted.",
            note.text(),
        )
        assertEquals("TRASH", shadowOf(note.contentIntent).savedIntent.getStringExtra("link"))
        assertEquals(listOf(call.parts[1].name), trashed())
        // Restored in the app, the rest: the note goes with it.
        Trash.restore(app, Trash.list(app).single())
        assertEquals(0, manager.activeNotifications.size)
    }

    @Test fun undoOnOneDeletedForGoodSaysSo() {
        val call = recorded()
        AfterCall.delete(app, call)
        val moved = only()
        Trash.deleteForGood(app, Trash.list(app))
        undo(moved)
        assertEquals("Could not bring it back: it was deleted for good.", only().text())
    }

    @Test fun anUndoThatFailsSaysWhereTheRecordingIs() {
        val call = recorded()
        AfterCall.delete(app, call)
        val folder = FakeStorage.appFolder(app).apply { setWritable(false) }
        try {
            assumeFalse("the tests run as root", folder.canWrite())
            undo()
            assertEquals("Could not bring it back. It is in Recently deleted.", only().text())
            assertEquals("TRASH", shadowOf(only().contentIntent).savedIntent.getStringExtra("link"))
            assertEquals(listOf(call.name), trashed())
        } finally {
            folder.setWritable(true)
        }
        // Restored in the app since: the note saying it is in Recently
        // deleted goes, as the Moved notice would (1.19's last review).
        Trash.restore(app, Trash.list(app).single())
        assertEquals(0, manager.activeNotifications.size)
    }

    /** The newest copy by its name is the one its Delete moved: one by the
     *  same name trashed earlier, and gone sooner, stays. */
    @Test fun undoRestoresTheCopyItsDeleteMoved() {
        val call = recorded()
        AfterCall.delete(app, call)
        val moved = only()
        // An older copy by that name, trashed days before.
        val older = File(FakeStorage.appFolder(app), Trash.nameFor(call.name, System.currentTimeMillis() + 2 * 86_400_000L))
        older.writeBytes(ByteArray(64) { 2 })
        assertEquals(2, Trash.list(app).count { it.name == call.name })
        undo(moved)
        assertTrue(call.name in listed())
        assertEquals(listOf(call.name), trashed())
        assertTrue("the older copy stays in Recently deleted", older.exists())
    }

    /** The Undo's intent carries the names it brings back; the notice's
     *  extras, open to any notification listener, only their hashes (a name
     *  can hold a caller's number). */
    @Test fun theMovedNoticeCarriesNoFileNameForAListenerToRead() {
        val call = recorded()
        AfterCall.delete(app, call)
        val extras = only().extras
        @Suppress("DEPRECATION")
        extras.keySet().forEach { assertFalse(it, "${extras.get(it)}".contains(call.name)) }
        val intent = shadowOf(only().action("Undo").actionIntent).savedIntent
        assertEquals(listOf(call.name), intent.getStringArrayListExtra(AfterCall.EXTRA_MOVED_NAMES))
    }

    /** A call in a chosen folder, its notice up. */
    private fun inTheFolder(): AfterCall.Call {
        FakeFolder.install(app)
        val name = RecordingStore.nameFor(Date(System.currentTimeMillis() - 10 * minute), incoming = true)
        FakeFolder.file(name)
        val row = Recordings.list(app).single { it.name == name }
        val call = AfterCall.Call(
            name, row.uri, null, 12.0, true, System.currentTimeMillis() - 10 * minute, "Priya Shah", AudioCheck.Verdict.FINE,
        )
        assertTrue(AfterCall.show(app, call))
        return call
    }

    /** Undo after another folder was chosen: the copy Delete moved is in
     *  the folder chosen before, which JemRec no longer reads - out of
     *  reach, not "deleted for good" (1.19.1's review: the folder chosen
     *  now answered for it). The fake holds one folder at a time, so
     *  choosing another empties the one before, which is not read either
     *  way. */
    @Test fun anUndoAfterAnotherFolderWasChosenSaysTheRecordingIsOutOfReach() {
        val call = inTheFolder()
        AfterCall.delete(app, call)
        val moved = only()
        FakeFolder.install(app, "primary:Other")
        undo(moved)
        assertEquals("Could not reach the recording's folder to bring it back.", only().text())
    }

    /** A copy Delete moved, deleted for good from Recently deleted while
     *  another by its name is still in the list: its Undo has nothing to
     *  bring back, and goes. Until 1.19.1 it stayed, as a name still listed
     *  had its notices left as they were. */
    @Test fun theUndoGoesWhenItsCopyIsDeletedForGoodWhileAnotherIsListed() {
        val call = recorded()
        FakeFolder.install(app)
        FakeFolder.file(call.name)
        AfterCall.delete(app, call)
        assertEquals(listOf("Undo"), only().buttons())
        assertEquals(listOf(call.name), listed())
        assertEquals("the app storage copy is the one moved", FakeStorage.appFolder(app), File(Trash.list(app).single().filePath!!).parentFile)
        Trash.deleteForGood(app, Trash.list(app))
        assertEquals(listOf(call.name), listed())
        assertEquals(0, manager.activeNotifications.size)
    }

    /** Undo sent again after a part could not come back - a second tap, or
     *  one sent twice: the note the first left is in its place, and once
     *  all is back the call's notice takes it. Until 1.19.1 the notice up
     *  was read by its pins, which a note has none of: taken for the app's
     *  Restore, the note stayed, saying the rest was in Recently deleted. */
    @Test fun undoSentAgainAfterAPartialOnePutsTheCallsNoticeBack() {
        val call = inTwoPlaces()
        AfterCall.delete(app, call)
        val moved = only()
        FakeFolder.refuses = java.io.IOException("the folder will not rename it")
        try {
            undo(moved)
        } finally {
            FakeFolder.refuses = null
        }
        assertEquals("Could not bring it all back: the rest is in Recently deleted.", only().text())
        undo(moved)
        assertTrue(listed().containsAll(call.parts.map { it.name }))
        assertEquals("Priya Shah", only().title())
        assertEquals(listOf("Play", "Delete"), only().buttons())
    }

    /** A Moved notice posted by 1.19, which kept no pins: Delete sent again
     *  still adds what it moves to its Undo, each copy named the newest by
     *  its name. Until 1.19.1 it was read as no Undo at all, and the second
     *  Undo brought back the second part only. */
    @Test fun aMovedNoticeWithoutPinsStillTakesWhatDeleteSentAgainMoves() {
        val call = inTwoPlaces()
        FakeFolder.refuses = java.io.IOException("the folder will not rename it")
        try {
            AfterCall.delete(app, call)
        } finally {
            FakeFolder.refuses = null
        }
        // As 1.19 posted it.
        val up = manager.activeNotifications.single()
        val pins = "com.jemcik.jemrec.aftercall.MOVED_PINS"
        assertTrue(up.notification.extras.containsKey(pins))
        up.notification.extras.remove(pins)
        manager.notify(up.tag, up.id, up.notification)
        assertFalse(only().extras.containsKey(pins))
        AfterCall.delete(app, call)
        assertTrue(only().text()!!.startsWith("Both parts moved to Recently deleted"))
        undo()
        assertTrue(listed().containsAll(call.parts.map { it.name }))
        assertEquals(listOf("Play", "Delete"), only().buttons())
    }

    /** Every move into Recently deleted - the list's Delete, auto-delete's
     *  pass, a call too short for the rule - and the settling of the notices
     *  Delete left wait for a Delete or Undo under way. Beside one, a trash
     *  gave a row Delete had just moved a new expiry, which its Undo's pin
     *  no longer matched, and a settle took down the notice an Undo had just
     *  put in its place (1.19.1's review). */
    @Test fun movesAndSettlingWaitForADeleteOrUndoUnderWay() {
        val call = recorded()
        AfterCall.delete(app, call)
        val one = FakeStorage.appFile(app, RecordingStore.nameFor(Date(System.currentTimeMillis() - 30 * minute), incoming = true))
        val two = FakeStorage.appFile(app, RecordingStore.nameFor(Date(System.currentTimeMillis() - 40 * minute), incoming = true))
        val rowOfTwo = Recordings.list(app).single { it.name == two.name }
        val holding = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val holder = Thread { AfterCall.oneAtATime { holding.countDown(); release.await() } }.apply { start() }
        assertTrue(holding.await(5, java.util.concurrent.TimeUnit.SECONDS))
        val waiting = listOf(
            Thread { Trash.trash(app, FakeStorage.appUri(app, one), one.absolutePath, one.name) },
            Thread { Trash.trashAll(app, listOf(rowOfTwo)) },
            Thread { AfterCall.settled(app, call.name) },
        ).onEach { it.start() }
        try {
            waiting.forEach {
                it.join(300)
                assertTrue("ran beside the one under way", it.isAlive)
            }
        } finally {
            release.countDown()
        }
        waiting.forEach {
            it.join(5_000)
            assertFalse(it.isAlive)
        }
        holder.join(5_000)
        assertFalse(one.name in listed())
        assertFalse(two.name in listed())
    }

    /** A call in two parts, one in app storage and one in a chosen folder. */
    private fun inTwoPlaces(): AfterCall.Call {
        FakeFolder.install(app)
        val first = RecordingStore.nameFor(Date(System.currentTimeMillis() - 12 * minute), incoming = true)
        val file = FakeStorage.appFile(app, first)
        val second = RecordingStore.nameFor(Date(System.currentTimeMillis() - 11 * minute), incoming = true)
        FakeFolder.file(second)
        val row = Recordings.list(app).single { it.name == second }
        val parts = listOf(
            AfterCall.Call.Part(first, FakeStorage.appUri(app, file), file.absolutePath),
            AfterCall.Call.Part(second, row.uri, null),
        )
        val call = AfterCall.Call(
            first, parts[0].uri, parts[0].filePath, 24.0, true, System.currentTimeMillis() - 12 * minute,
            "Priya Shah", AudioCheck.Verdict.FINE, parts = parts, between = 30.0,
        )
        assertTrue(AfterCall.show(app, call))
        return call
    }

    /** One part moved and the other not: the Undo for the one moved, and
     *  why the other is still in the list - until 1.19's last review "Could
     *  not delete the recording.", the moved part offered no way back. */
    @Test fun aPartThatCouldNotBeDeletedLeavesTheUndoForTheOneMoved() {
        val call = inTwoPlaces()
        FakeFolder.refuses = java.io.IOException("the folder will not rename it")
        try {
            AfterCall.delete(app, call)
        } finally {
            FakeFolder.refuses = null
        }
        assertEquals("$oneOfTwo 1 could not be deleted.", only().text())
        assertEquals(listOf(call.parts[0].name), trashed())
        assertTrue(call.parts[1].name in listed())
        undo()
        assertTrue(listed().containsAll(call.parts.map { it.name }))
        assertEquals(listOf("Play", "Delete"), only().buttons())
    }

    /** Delete sent again with a part still failing: the Undo for the part
     *  the first moved stays, and why the other is still listed - until
     *  1.19.1 "Could not delete the recording." took its place, the moved
     *  part with no way back (1.19's lows, G1). */
    @Test fun deleteSentAgainKeepsTheUndoOfThePartMovedFirst() {
        val call = inTwoPlaces()
        FakeFolder.refuses = java.io.IOException("the folder will not rename it")
        try {
            AfterCall.delete(app, call)
            AfterCall.delete(app, call)
        } finally {
            FakeFolder.refuses = null
        }
        assertEquals("$oneOfTwo 1 could not be deleted.", only().text())
        assertEquals(listOf("Undo"), only().buttons())
        assertEquals(listOf(call.parts[0].name), trashed())
        undo()
        assertTrue(listed().containsAll(call.parts.map { it.name }))
        assertEquals(listOf("Play", "Delete"), only().buttons())
    }

    /** Delete sent again once the other part moves: one Undo for both -
     *  until 1.19.1 the second Undo brought back the second part only. */
    @Test fun deleteSentAgainAddsWhatItMovesToTheUndo() {
        val call = inTwoPlaces()
        FakeFolder.refuses = java.io.IOException("the folder will not rename it")
        try {
            AfterCall.delete(app, call)
        } finally {
            FakeFolder.refuses = null
        }
        AfterCall.delete(app, call)
        assertTrue(only().text()!!.startsWith("Both parts moved to Recently deleted"))
        assertEquals(call.parts.map { it.name }.toSet(), trashed().toSet())
        undo()
        assertTrue(listed().containsAll(call.parts.map { it.name }))
        assertTrue(trashed().isEmpty())
        assertEquals(listOf("Play", "Delete"), only().buttons())
    }

    /** The moved notice says what its Undo brings back as tags and expiries,
     *  never a name a notification listener could read. */
    @Test fun theMovedNoticePinsWithoutNames() {
        val call = recorded()
        AfterCall.delete(app, call)
        val extras = only().extras
        val pins = extras.getLongArray("com.jemcik.jemrec.aftercall.MOVED_PINS")!!
        assertEquals(1, pins.size)
        assertEquals(Trash.list(app).single().expiresAtMillis!! / 1000, pins[0])
        assertTrue(extras.keySet().none { key -> extras.get(key).toString().contains(call.name) })
    }

    /** One part MediaStore will move only on the user's yes, which only the
     *  app can ask for: the Undo for the other, and where to go for it. */
    @Test fun aPartThatNeedsTheUsersYesLeavesTheUndoForTheOneMoved() {
        val first = RecordingStore.nameFor(Date(System.currentTimeMillis() - 12 * minute), incoming = true)
        val file = FakeStorage.appFile(app, first)
        val second = RecordingStore.nameFor(Date(System.currentTimeMillis() - 11 * minute), incoming = true)
        FakeMediaStore.rows += FakeMediaStore.Row(1L, second, notOurs = true)
        val parts = listOf(
            AfterCall.Call.Part(first, FakeStorage.appUri(app, file), file.absolutePath),
            AfterCall.Call.Part(second, FakeMediaStore.uriOf(1L), null),
        )
        val call = AfterCall.Call(
            first, parts[0].uri, parts[0].filePath, 24.0, true, System.currentTimeMillis() - 12 * minute,
            "Priya Shah", AudioCheck.Verdict.FINE, parts = parts, between = 30.0,
        )
        assertTrue(AfterCall.show(app, call))
        AfterCall.delete(app, call)
        assertEquals("$oneOfTwo 1 more needs Android's yes: delete it from JemRec's list.", only().text())
        assertEquals(listOf("Undo"), only().buttons())
    }

    /** Undo on a call in parts with one part back and the other not: what
     *  came back is not "Could not bring it back"; and the note saying the
     *  rest is in Recently deleted goes once it is restored in the app. */
    @Test fun anUndoThatBringsBackOnePartSaysTheRestIsInRecentlyDeleted() {
        val call = inTwoPlaces()
        AfterCall.delete(app, call)
        assertEquals("Both parts moved to Recently deleted, where they can be restored for ${Trash.DAYS} days.", only().text())
        val moved = only()
        FakeFolder.refuses = java.io.IOException("the folder will not rename it")
        try {
            undo(moved)
        } finally {
            FakeFolder.refuses = null
        }
        assertEquals("Could not bring it all back: the rest is in Recently deleted.", only().text())
        assertTrue(call.parts[0].name in listed())
        assertEquals(listOf(call.parts[1].name), trashed())
        Trash.restore(app, Trash.list(app).single())
        assertEquals(0, manager.activeNotifications.size)
    }

    /** A call in three parts, one in each place: one moves, MediaStore
     *  asks about one, the folder refuses one - each counted, and said. */
    @Test fun aCallInThreePartsCountsEachOutcome() {
        val call = inTwoPlaces()
        val third = RecordingStore.nameFor(Date(System.currentTimeMillis() - 10 * minute), incoming = true)
        FakeMediaStore.rows += FakeMediaStore.Row(1L, third, notOurs = true)
        val three = call.copy(parts = call.parts + AfterCall.Call.Part(third, FakeMediaStore.uriOf(1L), null))
        manager.cancelAll()
        assertTrue(AfterCall.show(app, three))
        FakeFolder.refuses = java.io.IOException("the folder will not rename it")
        try {
            AfterCall.delete(app, three)
        } finally {
            FakeFolder.refuses = null
        }
        assertEquals(
            "1 of 3 parts moved to Recently deleted, where it can be restored for ${Trash.DAYS} days. " +
                "1 more needs Android's yes: delete it from JemRec's list. 1 could not be deleted.",
            only().text(),
        )
    }

    /** Both parts deleted for good by another hand - a file manager - the
     *  Moved notice still up: "it was deleted for good", not "part of it"
     *  (review of the fixes). */
    @Test fun undoOnACallInPartsAllDeletedForGoodSaysAllOfIt() {
        val call = inParts()
        AfterCall.delete(app, call)
        val moved = only()
        Trash.list(app).forEach { assertTrue(File(it.filePath!!).delete()) }
        undo(moved)
        assertEquals("Could not bring it back: it was deleted for good.", only().text())
    }

    /** One part restored in the app, then Undo, whose restore of the other
     *  fails: one part is back, by the app's hand - not "Could not bring it
     *  back" (review of the fixes). */
    @Test fun anUndoAfterOnePartWasRestoredInTheAppSaysTheRestIsInRecentlyDeleted() {
        val call = inTwoPlaces()
        AfterCall.delete(app, call)
        val moved = only()
        Trash.restore(app, Trash.list(app).single { it.name == call.parts[0].name })
        FakeFolder.refuses = java.io.IOException("the folder will not rename it")
        try {
            undo(moved)
        } finally {
            FakeFolder.refuses = null
        }
        assertEquals("Could not bring it all back: the rest is in Recently deleted.", only().text())
    }

    /** Already in Recently deleted, said so: deleted for good from there,
     *  or restored, the note goes - by what it speaks of, as the Moved
     *  notice does. */
    @Test fun theNoteThatItIsThereAlreadyGoesWithIt() {
        val call = recorded()
        val file = File(call.filePath!!)
        assertTrue(file.renameTo(File(file.parentFile, Trash.nameFor(call.name, System.currentTimeMillis() + 5 * 86_400_000L))))
        AfterCall.delete(app, call)
        assertEquals("Already in Recently deleted.", only().text())
        Trash.restore(app, Trash.list(app).single())
        assertEquals(0, manager.activeNotifications.size)

        val other = recorded(minutesAgo = 5)
        val its = File(other.filePath!!)
        assertTrue(its.renameTo(File(its.parentFile, Trash.nameFor(other.name, System.currentTimeMillis() + 5 * 86_400_000L))))
        AfterCall.delete(app, other)
        assertEquals("Already in Recently deleted.", only().text())
        Trash.deleteForGood(app, Trash.list(app).filter { it.name == other.name })
        assertEquals(0, manager.activeNotifications.size)
    }

    /** The copy Undo would bring back in a folder that does not answer,
     *  another by its name elsewhere: said to be out of reach - until
     *  1.19's last review the notice went with nothing said. */
    @Test fun aCopyInAFolderThatDoesNotAnswerIsSaidToBeOutOfReach() {
        FakeFolder.install(app)
        val name = RecordingStore.nameFor(Date(System.currentTimeMillis() - 10 * minute), incoming = true)
        FakeFolder.file(name)
        val row = Recordings.list(app).single { it.name == name }
        val call = AfterCall.Call(
            name, row.uri, null, 12.0, true, System.currentTimeMillis() - 10 * minute, "Priya Shah", AudioCheck.Verdict.FINE,
        )
        assertTrue(AfterCall.show(app, call))
        AfterCall.delete(app, call)
        val moved = only()
        File(FakeStorage.appFolder(app), Trash.nameFor(name, System.currentTimeMillis() + 2 * 86_400_000L)).writeBytes(ByteArray(64) { 2 })
        FakeFolder.children = java.io.IOException("the provider went away")
        try {
            undo(moved)
            assertEquals("Could not reach the recording's folder to bring it back.", only().text())
        } finally {
            FakeFolder.children = null
        }
    }

    /** A call in the standard folder, another app's trash since, with the
     *  chosen folder lost: its own place answered, so it is said to be in
     *  Recently deleted already - until 1.19.1 "Could not delete", asked of
     *  every place (1.19's lows, D). */
    @Test fun aLostFolderLeavesACallInTheStandardFolderToldAsThereAlready() {
        FakeFolder.install(app)
        val at = System.currentTimeMillis() - 10 * minute
        val name = RecordingStore.nameFor(Date(at), incoming = true)
        val row = FakeMediaStore.Row(1L, name)
        FakeMediaStore.rows += row
        val call = AfterCall.Call(name, FakeMediaStore.uriOf(1L), null, 12.0, true, at, "Priya Shah", AudioCheck.Verdict.FINE)
        assertTrue(AfterCall.show(app, call))
        row.trashed = true
        FakeFolder.children = java.io.IOException("the provider went away")
        try {
            AfterCall.delete(app, call)
            assertEquals("Already in Recently deleted.", only().text())
        } finally {
            FakeFolder.children = null
        }
    }

    /** The copy Delete moved in the standard folder, deleted for good, with
     *  the chosen folder lost: its own place answered, so Undo says it was
     *  deleted for good - until 1.19.1 "Could not reach the recording's
     *  folder", asked of every place (1.19's lows, G3). */
    @Test fun aLostFolderLeavesUndoSayingACallInTheStandardFolderWasDeletedForGood() {
        FakeFolder.install(app)
        val at = System.currentTimeMillis() - 10 * minute
        val name = RecordingStore.nameFor(Date(at), incoming = true)
        FakeMediaStore.rows += FakeMediaStore.Row(1L, name)
        val call = AfterCall.Call(name, FakeMediaStore.uriOf(1L), null, 12.0, true, at, "Priya Shah", AudioCheck.Verdict.FINE)
        assertTrue(AfterCall.show(app, call))
        AfterCall.delete(app, call)
        val moved = only()
        FakeMediaStore.rows.clear()
        FakeFolder.children = java.io.IOException("the provider went away")
        try {
            undo(moved)
            assertEquals("Could not bring it back: it was deleted for good.", only().text())
        } finally {
            FakeFolder.children = null
        }
    }

    /** Recently deleted's Delete all for good, read before an Undo that
     *  then brought the recording back: the recording stays - MediaStore's
     *  delete by its uri took the restored row too, and app storage counted
     *  the restored file as deleted, taking its notice down (1.19's last
     *  review). Not counted as failed either. */
    @Test fun deleteForGoodLeavesWhatAnUndoBroughtBackMeanwhile() {
        val call = recorded()
        AfterCall.delete(app, call)
        val read = Trash.list(app)
        undo()
        val result = Trash.deleteForGood(app, read)
        assertEquals(0, result.deleted)
        assertEquals(0, result.failed)
        assertTrue(call.name in listed())
        assertEquals("Recorded, 12 s", only().text())
    }

    @Test fun deleteForGoodLeavesARowAnUndoBroughtBackMeanwhile() {
        val at = System.currentTimeMillis() - 10 * minute
        val name = RecordingStore.nameFor(Date(at), incoming = true)
        FakeMediaStore.rows += FakeMediaStore.Row(1L, name)
        val call = AfterCall.Call(name, FakeMediaStore.uriOf(1L), null, 12.0, true, at, "Priya Shah", AudioCheck.Verdict.FINE)
        assertTrue(AfterCall.show(app, call))
        AfterCall.delete(app, call)
        val read = Trash.list(app)
        assertEquals(listOf(name), read.map { it.name })
        undo()
        val result = Trash.deleteForGood(app, read)
        assertEquals(0, result.deleted)
        assertEquals(0, result.failed)
        assertEquals(1, FakeMediaStore.rows.size)
        assertTrue(name in listed())
        // What is still in Recently deleted goes, as ever.
        AfterCall.delete(app, call)
        assertEquals(1, Trash.deleteForGood(app, Trash.list(app)).deleted)
        assertEquals(0, FakeMediaStore.rows.size)
    }

    @Test fun deleteForGoodLeavesAFolderFileAnUndoBroughtBackMeanwhile() {
        FakeFolder.install(app)
        val name = RecordingStore.nameFor(Date(System.currentTimeMillis() - 10 * minute), incoming = true)
        FakeFolder.file(name)
        val row = Recordings.list(app).single { it.name == name }
        val call = AfterCall.Call(
            name, row.uri, null, 12.0, true, System.currentTimeMillis() - 10 * minute, "Priya Shah", AudioCheck.Verdict.FINE,
        )
        assertTrue(AfterCall.show(app, call))
        AfterCall.delete(app, call)
        val read = Trash.list(app)
        undo()
        // Android's folder provider gives the old uri no answer, its IDs
        // being paths: "could not", as for a file gone, and nothing deleted.
        assertEquals(0, Trash.deleteForGood(app, read).deleted)
        assertTrue(name in listed())
        // A provider whose IDs outlive a rename answers with the name it has
        // now: back in the list, and left.
        val restored = File(FakeFolder.dir, name)
        val stillOld = read.single()
        assertTrue(restored.exists())
        assertEquals(0, Trash.deleteForGood(app, listOf(stillOld.copy(uri = Recordings.list(app).single { it.name == name }.uri))).failed)
        assertTrue(restored.exists())
    }

    /** Through the receiver, as Android sends the tap: Delete, then Undo. */
    @Test fun theReceiverDeletesAndUndoes() {
        val call = recorded()
        val delete = shadowOf(only().action("Delete").actionIntent).savedIntent
        app.sendBroadcast(delete)
        shadowOf(Looper.getMainLooper()).idle()
        waitFor("moved") { call.name in trashed() && manager.activeNotifications.singleOrNull()?.notification?.text() == movedOne }
        val undo = shadowOf(only().action("Undo").actionIntent).savedIntent
        app.sendBroadcast(undo)
        shadowOf(Looper.getMainLooper()).idle()
        waitFor("back") { call.name in listed() && manager.activeNotifications.singleOrNull()?.notification?.text() == "Recorded, 12 s" }
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!done()) {
            assertTrue("$what within 5 s", System.currentTimeMillis() < until)
            Thread.sleep(20)
        }
    }
}
