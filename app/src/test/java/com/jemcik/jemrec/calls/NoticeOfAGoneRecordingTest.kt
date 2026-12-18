package com.jemcik.jemrec.calls

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.PackageManager
import androidx.core.net.toUri
import com.jemcik.jemrec.R
import com.jemcik.jemrec.capture.AudioCheck
import com.jemcik.jemrec.recordings.FakeStorage
import com.jemcik.jemrec.recordings.RecordingStore
import com.jemcik.jemrec.recordings.Recordings
import com.jemcik.jemrec.recordings.Retention
import com.jemcik.jemrec.recordings.Trash
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.util.Date

/**
 * The after-call notification of a recording that has gone. A message's has no
 * timeout, so one deleted from the list stayed, with Play, Share and Delete on
 * nothing (the Honor, 2026-11-06).
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class NoticeOfAGoneRecordingTest {

    private val app = RuntimeEnvironment.getApplication()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val day = 24L * 60 * 60 * 1000

    @Before fun setUp() {
        FakeStorage.forgetFileProviderFolders()
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(PackageManager.PERMISSION_GRANTED, app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS))
    }

    private fun shown() = manager.activeNotifications.size

    private fun text(n: Notification) = n.extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    /** A recording in app storage, listed, its notification up: begun when
     *  its name says, so the later of two calls is the newer (AfterCall.show
     *  leaves a newer call's notice up, since 1.14). */
    private fun recorded(
        daysAgo: Long = 1,
        message: Boolean = false,
        verdict: AudioCheck.Verdict = AudioCheck.Verdict.FINE,
    ): AfterCall.Call {
        val at = System.currentTimeMillis() - daysAgo * day
        val name = RecordingStore.nameFor(Date(at), incoming = true)
        val file = FakeStorage.appFile(app, name)
        val call = AfterCall.Call(
            name, FakeStorage.appUri(app, file), file.absolutePath, 12.0, true, at, "Priya Shah", verdict, message,
        )
        assertEquals(true, AfterCall.show(app, call))
        return call
    }

    private fun row(call: AfterCall.Call) = Recordings.list(app).single { it.name == call.name }

    @Test fun aMessageDeletedFromTheListTakesItsNotificationWithIt() {
        val message = recorded(message = true)
        assertEquals(1, shown())
        Trash.trashAll(app, listOf(row(message)))
        assertEquals(0, shown())
    }

    @Test fun soDoesTheLastCall() {
        val call = recorded()
        Trash.trashAll(app, listOf(row(call)))
        assertEquals(0, shown())
    }

    /** The notice its Delete left, saying it is in Recently deleted, once
     *  it is deleted for good there: its Undo would have nothing to bring
     *  back. */
    @Test fun soDoesTheNoticeItsDeleteLeft() {
        // The last call's: a message's goes by its id in any case.
        val call = recorded()
        AfterCall.delete(app, call)
        assertEquals(1, shown())
        Trash.deleteForGood(app, Trash.list(app))
        assertEquals(0, shown())
    }

    @Test fun anotherRecordingsNotificationStays() {
        val first = recorded(daysAgo = 1, message = true)
        val other = recorded(daysAgo = 2, message = true)
        Trash.trashAll(app, listOf(row(first)))
        assertEquals(1, shown())
        Trash.trashAll(app, listOf(row(other)))
        assertEquals(0, shown())
    }

    @Test fun theLastCallsNotificationIsOnlyThatCallsToTake() {
        val earlier = recorded(daysAgo = 2)
        recorded(daysAgo = 1)
        // One notification for each last call: this one is the newer's.
        Trash.trashAll(app, listOf(row(earlier)))
        assertEquals(1, shown())
    }

    @Test fun aMessageWhoseIdIsAnothersIsNotTakenForIt() {
        // "Aa" and "BB" hash alike, so their notifications share an id.
        val message = AfterCall.Call(
            "Aa.ogg", "content://media/external/audio/media/5".toUri(), null, 12.0, true, 0L, null, AudioCheck.Verdict.FINE, true,
        )
        assertEquals(true, AfterCall.show(app, message))
        AfterCall.gone(app, "BB.ogg")
        assertEquals(1, shown())
    }

    @Test fun aMessagesNotificationFromBeforeTheySaidWhoseGoesByItsId() {
        val name = "20261020_101010_in.ogg"
        val id = 3400 + (name.hashCode() and 0xffff)
        val old = Notification.Builder(app, "x").setSmallIcon(R.drawable.ic_notify_mic).build()
        manager.createNotificationChannel(NotificationChannel("x", "x", NotificationManager.IMPORTANCE_LOW))
        manager.notify(id, old)
        assertEquals(1, shown())
        AfterCall.gone(app, name)
        assertEquals(0, shown())
    }

    /** Delete on a call in parts takes every part: its notice spoke for
     *  them all, and the rest stayed in the list, unsaid (1.4). */
    @Test fun deleteOnACallInPartsTakesEveryPart() {
        val names = listOf(
            RecordingStore.nameFor(Date(System.currentTimeMillis() - 2 * 60_000), incoming = true),
            RecordingStore.nameFor(Date(System.currentTimeMillis() - 60_000), incoming = true),
        )
        val parts = names.map { name ->
            val file = FakeStorage.appFile(app, name)
            AfterCall.Call.Part(name, FakeStorage.appUri(app, file), file.absolutePath)
        }
        val call = AfterCall.Call(
            parts[0].name, parts[0].uri, parts[0].filePath, 24.0, true, 0L, "Priya Shah", AudioCheck.Verdict.FINE,
            parts = parts, between = 30.0,
        )
        assertEquals(true, AfterCall.show(app, call))
        assertEquals(2, Recordings.list(app).count { it.name in names })
        AfterCall.delete(app, call)
        assertEquals(0, Recordings.list(app).count { it.name in names })
        assertEquals(
            "Both parts moved to Recently deleted, where they can be restored for ${Trash.DAYS} days.",
            text(manager.activeNotifications.single().notification),
        )
    }

    /** ...one of them trashed from the list first, in a picked folder: the
     *  notice's Delete takes the rest and says nothing went wrong. A folder
     *  renames by document, and one renamed into the trash already threw -
     *  "Could not delete the recording." for a call now wholly in the trash.
     *  (App storage counts a file gone as trashed; MediaStore reaches its
     *  trashed rows.) */
    @Test fun deleteOnACallInPartsOneAlreadyTrashedSaysNothingWrong() {
        com.jemcik.jemrec.recordings.FakeFolder.install(app)
        val names = listOf(
            RecordingStore.nameFor(Date(System.currentTimeMillis() - 2 * 60_000), incoming = true),
            RecordingStore.nameFor(Date(System.currentTimeMillis() - 60_000), incoming = true),
        )
        names.forEach { com.jemcik.jemrec.recordings.FakeFolder.file(it) }
        val rows = names.map { name -> Recordings.list(app).single { it.name == name } }
        val parts = rows.map { AfterCall.Call.Part(it.name, it.uri, null) }
        val call = AfterCall.Call(
            parts[0].name, parts[0].uri, null, 24.0, true, 0L, "Priya Shah", AudioCheck.Verdict.FINE,
            parts = parts, between = 30.0,
        )
        assertEquals(true, AfterCall.show(app, call))
        Trash.trashAll(app, listOf(rows[1]))
        AfterCall.delete(app, call)
        assertEquals(0, Recordings.list(app).count { it.name in names })
        assertEquals(
            "1 of 2 parts moved to Recently deleted, where it can be restored for ${Trash.DAYS} days.",
            text(manager.activeNotifications.single().notification),
        )
    }

    /** A call that stopped early, its Delete failing: the note takes its
     *  notice's place and is kept as long, until dismissed. */
    @Test fun anEarlyCallsNoteIsKeptAsLongAsItsNotice() {
        val call = recorded().copy(missedMs = 30_000)
        assertEquals(true, AfterCall.show(app, call))
        val folder = FakeStorage.appFolder(app).apply { setWritable(false) }
        try {
            assumeFalse("the tests run as root", folder.canWrite())
            AfterCall.delete(app, call)
            val note = manager.activeNotifications.single { it.id == 37 }.notification
            assertEquals("Could not delete the recording.", note.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertEquals(0L, note.timeoutAfter)
        } finally {
            folder.setWritable(true)
        }
    }

    @Test fun aNoteThatItCouldNotBeDeletedGoesWithTheRecordingToo() {
        val call = recorded()
        val gone = java.io.File(call.filePath!!)
        // The folder will not take the rename: said in the notification's place.
        val folder = FakeStorage.appFolder(app).apply { setWritable(false) }
        val row = row(call)
        try {
            assumeFalse("the tests run as root", folder.canWrite())
            AfterCall.delete(app, call)
            val note = manager.activeNotifications.single().notification
            assertEquals("Could not delete the recording.", note.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        } finally {
            folder.setWritable(true)
        }
        assertEquals(true, gone.exists())
        Trash.trashAll(app, listOf(row))
        assertEquals(0, shown())
    }

    @Test fun oneMovedByAutoDeleteGoesToo() {
        val old = recorded(daysAgo = 40)
        assertEquals(1, shown())
        Retention.setMaxAgeDays(app, 30)
        Retention.run(app)
        assertEquals(0, shown())
        assertEquals(listOf(old.name), Trash.list(app).map { it.name })
    }

    /** The same in the standard folder, whose rows the pass's listing still
     *  holds after the move: the one moved is read as gone all the same. */
    @Test fun oneMovedByAutoDeleteInTheStandardFolderGoesToo() {
        com.jemcik.jemrec.recordings.FakeMediaStore.install()
        val at = System.currentTimeMillis() - 40 * day
        val name = RecordingStore.nameFor(Date(at), incoming = true)
        com.jemcik.jemrec.recordings.FakeMediaStore.rows += com.jemcik.jemrec.recordings.FakeMediaStore.Row(1L, name)
        val call = AfterCall.Call(
            name, com.jemcik.jemrec.recordings.FakeMediaStore.uriOf(1L), null, 12.0, true, at, "Priya Shah", AudioCheck.Verdict.FINE,
        )
        assertEquals(true, AfterCall.show(app, call))
        Retention.setMaxAgeDays(app, 30)
        Retention.run(app)
        assertEquals(listOf(name), Trash.list(app).map { it.name })
        assertEquals(0, shown())
    }

    /** The same with another copy by its name - in a chosen folder, which
     *  the list shows - moved by the pass: the notice is the copy still
     *  listed's too, and stays (1.19's lows). Read after the moves
     *  (Trash.leftUnlessListed), a second listing (RecordingLibraryTest). */
    @Test fun oneMovedByAutoDeleteLeavesTheNoticeOfACopyStillListed() {
        val old = recorded(daysAgo = 40)
        com.jemcik.jemrec.recordings.FakeFolder.install(app)
        com.jemcik.jemrec.recordings.FakeFolder.file(old.name)
        Retention.setMaxAgeDays(app, 30)
        Retention.run(app)
        assertEquals(listOf(old.name), Trash.list(app).map { it.name })
        assertEquals(old.filePath, com.jemcik.jemrec.recordings.Recordings.list(app).single().filePath)
        assertEquals(1, shown())
    }

    /** Recordings/JemRec itself chosen as the folder: one file, MediaStore's
     *  row and the folder's document. Moved by the pass through MediaStore,
     *  which renames the file as Android does, it is in neither list after:
     *  its notice goes. Read from the pass's listing, before the move, the
     *  folder's document still had its name, and the notice stayed (1.19.1's
     *  review). */
    @Test fun oneMovedByAutoDeleteSeenThroughTheStandardFolderAndTheFolderGoesToo() {
        val folder = com.jemcik.jemrec.recordings.FakeFolder.install(app)
        com.jemcik.jemrec.recordings.FakeMediaStore.install()
        com.jemcik.jemrec.recordings.FakeMediaStore.trashesAsAndroid = true
        val at = System.currentTimeMillis() - 40 * day
        val name = RecordingStore.nameFor(Date(at), incoming = true)
        val file = com.jemcik.jemrec.recordings.FakeFolder.file(name)
        com.jemcik.jemrec.recordings.FakeMediaStore.rows += com.jemcik.jemrec.recordings.FakeMediaStore.Row(1L, name, file = file)
        val call = AfterCall.Call(
            name, com.jemcik.jemrec.recordings.FakeMediaStore.uriOf(1L), null, 12.0, true, at, "Priya Shah", AudioCheck.Verdict.FINE,
        )
        assertEquals(true, AfterCall.show(app, call))
        Retention.setMaxAgeDays(app, 30)
        assertEquals(1, Retention.run(app).deleted)
        assertEquals(listOf(".trashed-"), folder.list()!!.map { it.take(9) })
        assertEquals(emptyList<String>(), Recordings.list(app).map { it.name })
        assertEquals(0, shown())
    }

    @Test fun oneDeletedForGoodGoesToo() {
        val message = recorded(message = true)
        // In Recently deleted with its notification up, as after a move
        // Android did on the user's yes.
        val trashed = row(message)
        Trash.trash(app, trashed.uri, trashed.filePath, trashed.name)
        assertEquals(true, AfterCall.show(app, message))
        Trash.deleteForGood(app, Trash.list(app))
        assertEquals(0, shown())
    }

    @Test fun aNotificationDoesNotCarryTheFileNameForAListenerToRead() {
        // A name can hold a caller's number.
        val call = recorded(message = true)
        val extras = manager.activeNotifications.single().notification.extras
        // Every extra whatever its type, which only the untyped get reads.
        @Suppress("DEPRECATION")
        extras.keySet().forEach { assertEquals(it, false, "${extras.get(it)}".contains(call.name)) }
    }

    private fun silent() = AfterCall.Call(
        "20261020_101010_in.ogg", "content://media/external/audio/media/5".toUri(), null, 12.0, true, 0L, null, AudioCheck.Verdict.SILENT,
    )

    @Test fun aSilentRecordingsMovedNoticeStaysOnItsOwnChannelAndId() {
        val call = recorded(verdict = AudioCheck.Verdict.SILENT)
        AfterCall.delete(app, call)
        val moved = manager.activeNotifications.single()
        assertEquals(40, moved.id)
        assertEquals(AfterCall.PROBLEM_CHANNEL_ID, moved.notification.channelId)
        assertEquals(listOf("Undo"), moved.notification.actions.map { it.title.toString() })
    }

    @Test fun switchingTheEverydayNoticeOffLeavesASilentRecordingsWarning() {
        AfterCall.show(app, silent())
        AfterCall.setEnabled(app, false)
        assertEquals(1, shown())
        AfterCall.setEnabled(app, true)
        recorded()
        // On an id of its own since 1.14: the next call's notice stands
        // beside it (1.14's review round 1, B M1), and goes alone.
        assertEquals(2, shown())
        AfterCall.setEnabled(app, false)
        assertEquals(listOf(AfterCall.PROBLEM_CHANNEL_ID), manager.activeNotifications.map { it.notification.channelId })
        AfterCall.setEnabled(app, true)
    }

    /** Its notice no longer up - a newer call's in its place - the earlier
     *  call's Delete puts nothing over the newer one's: no Undo there. */
    @Test fun deletingAnEarlierCallLeavesTheNewerOnesNotification() {
        val earlier = recorded(daysAgo = 2)
        recorded(daysAgo = 1)
        AfterCall.delete(app, earlier)
        assertEquals(listOf(earlier.name), Trash.list(app).map { it.name })
        assertEquals("Recorded, 12 s", text(manager.activeNotifications.single().notification))
    }

    @Test fun aNoteDoesNotStayForever() {
        val call = recorded()
        val folder = FakeStorage.appFolder(app).apply { setWritable(false) }
        try {
            assumeFalse("the tests run as root", folder.canWrite())
            AfterCall.delete(app, call)
            val note = manager.activeNotifications.single().notification
            assertEquals(12L * 60 * 60 * 1000, note.timeoutAfter)
            // It replaces a notification: no second sound for that.
            assertEquals(Notification.FLAG_ONLY_ALERT_ONCE, note.flags and Notification.FLAG_ONLY_ALERT_ONCE)
        } finally {
            folder.setWritable(true)
        }
    }

    @Test fun aRecordingThatCouldNotBeMovedKeepsIt() {
        val call = recorded()
        val row = row(call)
        val folder = FakeStorage.appFolder(app).apply { setWritable(false) }
        try {
            assumeFalse("the tests run as root", folder.canWrite())
            Trash.trashAll(app, listOf(row))
            assertEquals(1, shown())
        } finally {
            folder.setWritable(true)
        }
    }
}
