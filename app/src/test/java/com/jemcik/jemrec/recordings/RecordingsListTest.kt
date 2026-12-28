package com.jemcik.jemrec.recordings

import android.provider.MediaStore
import com.jemcik.jemrec.calls.CallLogLookup
import com.jemcik.jemrec.recordings.FakeStorage.appFile
import com.jemcik.jemrec.recordings.FakeStorage.appUri
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.File
import java.util.Locale
import java.util.TimeZone

/**
 * The recordings list as it reads its three places today - MediaStore's
 * Recordings/JemRec, a folder the user picked, app storage - before the 1.0
 * restructuring reads them through one library: which rows, in what order,
 * which copy when a name is in two places, and what a row says when its file
 * cannot be measured.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class RecordingsListTest {

    private val app = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        FakeStorage.forgetFileProviderFolders()
    }

    @After fun noDebugList() {
        Recordings.override = null
    }

    private fun listed() = Recordings.list(app)

    @Test fun theNewestCallComesFirstThenTheNameDecides() {
        val now = System.currentTimeMillis()
        // File dates in the opposite order: the name's time is the call's.
        listOf(
            "aaa.ogg",
            "voice-note.ogg",
            "20261020_101010_in.ogg",
            "Priya Shah@+447700900123_20261021120000.ogg",
            "20261022_090000_in.ogg",
            "20261022_090000_out.ogg",
        ).forEachIndexed { i, name -> appFile(app, name, modified = now - (6 - i) * 60_000L) }
        assertEquals(
            listOf(
                // Same start: by name, descending.
                "20261022_090000_out.ogg",
                "20261022_090000_in.ogg",
                "Priya Shah@+447700900123_20261021120000.ogg",
                "20261020_101010_in.ogg",
                // No time in the name counts as 0: last, by name descending.
                "voice-note.ogg",
                "aaa.ogg",
            ),
            listed().map { it.name },
        )
    }

    @Test fun oneRowPerNameAndTheFirstPlaceWins() {
        FakeMediaStore.install()
        FakeFolder.install(app)
        val everywhere = "20261020_101010_in.ogg"
        val folderAndApp = "20261021_101010_out.ogg"
        val appOnly = "20261022_101010_out.ogg"
        FakeMediaStore.rows += FakeMediaStore.Row(id = 7, name = everywhere, durationMillis = 61_000)
        FakeFolder.file(everywhere)
        FakeFolder.file(folderAndApp)
        appFile(app, everywhere)
        appFile(app, folderAndApp)
        val appFile = appFile(app, appOnly)

        val rows = listed()
        assertEquals(listOf(appOnly, folderAndApp, everywhere), rows.map { it.name })
        val byName = rows.associateBy { it.name }
        // MediaStore, then the chosen folder, then app storage.
        assertEquals(FakeMediaStore.uriOf(7), byName.getValue(everywhere).uri)
        assertNull(byName.getValue(everywhere).filePath)
        assertEquals(FakeFolder.AUTHORITY, byName.getValue(folderAndApp).uri.authority)
        assertNull(byName.getValue(folderAndApp).filePath)
        // Only app storage's rows carry a path: a FileProvider uri cannot be deleted.
        assertEquals(appFile.absolutePath, byName.getValue(appOnly).filePath)
        assertEquals(appUri(app, appFile), byName.getValue(appOnly).uri)
    }

    @Test fun anEmptyFileOrATrashedOneInAppStorageIsLeftOut() {
        appFile(app, "20261020_101010_in.ogg", bytes = 0)
        appFile(app, Trash.nameFor("20261021_101010_in.ogg", System.currentTimeMillis() + 86_400_000L))
        File(FakeStorage.appFolder(app), "20261023_101010_in.ogg").mkdirs()
        appFile(app, "20261022_101010_in.ogg", bytes = 1)
        assertEquals(listOf("20261022_101010_in.ogg"), listed().map { it.name })
    }

    @Test fun anEmptyFileInTheChosenFolderIsLeftOut() {
        FakeFolder.install(app)
        // A save creates the document at the first packet and writes its bytes
        // only at the copy: one in progress, or killed half way, is this.
        FakeFolder.file("20261020_101010_in.ogg", bytes = 0)
        FakeFolder.file("20261022_101010_in.ogg", bytes = 1)
        assertEquals(listOf("20261022_101010_in.ogg"), listed().map { it.name })
    }

    @Test fun aFolderThatDoesNotSayHowBigItsFilesAreKeepsThemListed() {
        FakeFolder.install(app)
        // COLUMN_SIZE may be null: unknown, not empty.
        FakeFolder.shows = { FakeFolder.Shown(it.name, "primary:Calls/${it.name}", sizeKnown = false) }
        FakeFolder.file("20261020_101010_in.ogg")
        assertEquals(listOf("20261020_101010_in.ogg"), listed().map { it.name })
    }

    @Test fun aFolderThatSaysEmptyOfAFileWithBytesKeepsItListed() {
        FakeFolder.install(app)
        FakeFolder.shows = { FakeFolder.Shown(it.name, "primary:Calls/${it.name}", saysEmpty = true) }
        FakeFolder.file("20261020_101010_in.ogg", bytes = 0)
        FakeFolder.file("20261022_101010_in.ogg", bytes = 1)
        assertEquals(listOf("20261022_101010_in.ogg"), listed().map { it.name })
    }

    @Test fun anEmptyRowInMediaStoreIsLeftOutAndAStaleOneIsNot() {
        // With Recordings/JemRec itself chosen, a save through the folder is
        // a row of MediaStore's too: no IS_PENDING to hide it.
        val dir = File(app.cacheDir, "media").apply { mkdirs() }
        FakeMediaStore.install(dir)
        FakeMediaStore.rows += FakeMediaStore.Row(1, "20261020_101010_in.ogg", sizeBytes = 0, file = File(dir, "empty").apply { writeBytes(ByteArray(0)) })
        FakeMediaStore.rows += FakeMediaStore.Row(2, "20261021_101010_in.ogg", sizeBytes = 0, file = File(dir, "stale").apply { writeBytes(ByteArray(3)) })
        assertEquals(listOf("20261021_101010_in.ogg"), listed().map { it.name })
    }

    @Test fun aRecordingBeingWrittenThatMediaStoreSeesIsNotListed() {
        FakeMediaStore.install()
        FakeMediaStore.rows += FakeMediaStore.Row(1, "20261020_101010_in.ogg")
        Waveforms.writingStarted("20261020_101010_in.ogg")
        try {
            assertTrue(listed().isEmpty())
        } finally {
            Waveforms.writingEnded(app, "20261020_101010_in.ogg")
        }
        assertEquals(1, listed().size)
    }

    @Test fun aRecordingBeingWrittenIsNotListedInAnyPlace() {
        FakeMediaStore.install(File(app.cacheDir, "media"))
        FakeFolder.install(app)
        val inFolder = RecordingStore.open(app, "20261020_101010_in.ogg")!!
        val bytes = byteArrayOf(1, 2, 3)
        java.io.FileOutputStream(inFolder.descriptor.fileDescriptor).run { write(bytes); flush() }
        RecordingStore.clearTree(app)
        FakeMediaStore.install()
        val inApp = RecordingStore.open(app, "20261021_101010_in.ogg")!!
        java.io.FileOutputStream(inApp.descriptor.fileDescriptor).run { write(bytes); flush() }
        RecordingStore.setTree(app, FakeFolder.tree)
        // Written to, and not finished.
        assertTrue(listed().isEmpty())
        inFolder.publish()
        inApp.publish()
        assertEquals(listOf("20261021_101010_in.ogg", "20261020_101010_in.ogg"), listed().map { it.name })
    }

    @Test fun theChosenFolderListsItsOggFilesLessItsTrash() {
        FakeFolder.install(app)
        FakeFolder.file("20261020_101010_in.ogg")
        FakeFolder.file("20261021_101010_in.m4a")
        FakeFolder.file(Trash.nameFor("20261022_101010_in.ogg", System.currentTimeMillis() + 86_400_000L))
        assertEquals(listOf("20261020_101010_in.ogg"), listed().map { it.name })
    }

    @Test fun aLengthThatCannotBeReadIsZeroAndTheRecordingIsStillListed() {
        val broken = appFile(app, "20261020_101010_in.ogg")
        val fine = appFile(app, "20261021_101010_in.ogg")
        FakeStorage.unreadable(app, appUri(app, broken))
        FakeStorage.lasts(app, appUri(app, fine), 65_000)
        val byName = listed().associateBy { it.name }
        assertEquals(0L, byName.getValue(broken.name).durationMillis)
        assertEquals("--:--", byName.getValue(broken.name).durationLabel)
        assertEquals(65_000L, byName.getValue(fine.name).durationMillis)
        assertEquals("1:05", byName.getValue(fine.name).durationLabel)
    }

    @Test fun mediaStoreIsAskedForRecordingsJemRecAndSaysTheLengthItself() {
        FakeMediaStore.install()
        FakeMediaStore.rows += FakeMediaStore.Row(id = 1, name = "20261020_101010_in.ogg", durationMillis = 3_000, sizeBytes = 2048)
        FakeMediaStore.rows += FakeMediaStore.Row(id = 2, name = "20261021_101010_in.ogg", relativePath = "Music/")
        // DATE_MODIFIED is in seconds; a name with no time shows the file's.
        FakeMediaStore.rows += FakeMediaStore.Row(id = 3, name = "voice-note.ogg", modifiedSeconds = 1_795_000_000)
        FakeMediaStore.rows += FakeMediaStore.Row(id = 4, name = "20261019_101010_in.ogg", trashed = true)

        val byName = listed().associateBy { it.name }
        assertEquals(setOf("20261020_101010_in.ogg", "voice-note.ogg"), byName.keys)
        val query = FakeMediaStore.queries.single()
        assertEquals("${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", query.selection)
        assertEquals(listOf("%Recordings/JemRec%"), query.args)
        // The trash too, in the same query, and left out by its IS_TRASHED.
        assertEquals(MediaStore.MATCH_INCLUDE, query.matchTrashed)
        assertEquals(3_000L, byName.getValue("20261020_101010_in.ogg").durationMillis)
        assertEquals("0:03", byName.getValue("20261020_101010_in.ogg").durationLabel)
        assertEquals("2 KB", byName.getValue("20261020_101010_in.ogg").sizeLabel)
        assertEquals(Recordings.whenLabel(1_795_000_000_000L), byName.getValue("voice-note.ogg").whenLabel)
    }

    @Test fun keptAndMessageComeFromThePreferences() {
        appFile(app, "20261020_101010_in.ogg")
        appFile(app, "20261021_101010_in.ogg")
        appFile(app, "20261022_101010_in.ogg")
        KeepMarks.set(app, listOf("20261020_101010_in.ogg"), kept = true)
        MessageMarks.mark(app, "20261021_101010_in.ogg")
        val byName = listed().associateBy { it.name }
        assertTrue(byName.getValue("20261020_101010_in.ogg").kept)
        assertFalse(byName.getValue("20261020_101010_in.ogg").message)
        assertTrue(byName.getValue("20261021_101010_in.ogg").message)
        assertFalse(byName.getValue("20261021_101010_in.ogg").kept)
        assertFalse(byName.getValue("20261022_101010_in.ogg").let { it.kept || it.message })
    }

    @Test fun whatARowSays() {
        val uri = FakeMediaStore.uriOf(1)
        val now = System.currentTimeMillis()
        val ours = Recordings.describe("20261020_165705_out.ogg", uri, 1_572_864, 3_723_000, whenMillis = now)
        // The name's time, not the file's.
        assertEquals("20 Oct, 16:57", ours.whenLabel)
        assertEquals("62:03", ours.durationLabel)
        assertEquals("1.5 MB", ours.sizeLabel)
        assertFalse(ours.incoming)
        val foreign = Recordings.describe("voice_in.ogg", uri, 1023, -5, whenMillis = now)
        // A name that is not ours: the file's time, and "_in." still read as incoming.
        assertEquals(Recordings.whenLabel(now), foreign.whenLabel)
        assertTrue(foreign.whenLabel.startsWith("Today "))
        assertEquals("--:--", foreign.durationLabel)
        assertEquals(0L, foreign.durationMillis)
        assertEquals("1023 B", foreign.sizeLabel)
        assertTrue(foreign.incoming)
        // But no arrow or phone is drawn for it: nothing says it was a call.
        assertFalse(foreign.directionKnown)
        assertFalse(foreign.phoneCall)
        // Nor for another recorder's, named by its time alone.
        val dated = Recordings.describe("20261021_160200 memo.ogg", uri, 1024, 0)
        assertFalse(dated.directionKnown)
        assertFalse(dated.phoneCall)
        // Nor where the call log has a call made about then, which says no
        // more; noted as it was saved, it is JemRec's own, renamed since.
        val logged = mapOf(dated.name to CallLogLookup.Caller("Priya Shah", photo = null, incoming = false))
        assertFalse(RecordingMarks.withDirections(app, listOf(dated), logged).single().phoneCall)
        RecordingMarks.Directions.note(app, dated.name, incoming = false)
        assertTrue(RecordingMarks.withDirections(app, listOf(dated)).single().phoneCall)
        assertTrue(ours.directionKnown)
        assertTrue(ours.phoneCall)
        assertEquals(1_572_864L, ours.sizeBytes)
        // Honor's names do not say which way: outgoing until something says.
        val honors = Recordings.describe("Priya Shah@+447700900123_20261020223141.ogg", uri, 1024, 0)
        assertFalse(honors.incoming)
        assertFalse(honors.directionKnown)
        assertTrue(honors.phoneCall)
        RecordingMarks.Directions.note(app, honors.name, incoming = false)
        assertTrue(RecordingMarks.withDirections(app, listOf(honors)).single().directionKnown)
        assertEquals("1 KB", Recordings.describe("x.ogg", uri, 1024, 0).sizeLabel)
    }

    @Test fun theDebugBuildsListWinsOverTheFiles() {
        appFile(app, "20261020_101010_in.ogg")
        val invented = Recordings.describe("20261021_101010_out.ogg", FakeMediaStore.uriOf(1), 10, 10)
        Recordings.override = { listOf(invented) }
        assertEquals(listOf(invented), listed())
    }

    /** A recording's time as Recently deleted and the media controls say it,
     *  in Latin digits and English words in any language, as the app's other
     *  times are: the phone's own gave digits the looks' fonts lack. */
    @Test fun aRecordingsTimeIsWrittenAsTheAppsOthersInAnyLanguage() {
        val locale = Locale.getDefault()
        val zone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            for (language in listOf("uk", "ar", "fa")) {
                Locale.setDefault(Locale.forLanguageTag(language))
                // 3 November 2026, 14:30 UTC: not today.
                assertEquals(language, "3 Nov, 14:30", Recordings.whenLabel(1_793_716_200_000L))
            }
        } finally {
            Locale.setDefault(locale)
            TimeZone.setDefault(zone)
        }
    }
}
