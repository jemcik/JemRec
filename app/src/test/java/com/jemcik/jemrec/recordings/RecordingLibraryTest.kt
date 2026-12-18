package com.jemcik.jemrec.recordings

import android.provider.DocumentsContract
import com.jemcik.jemrec.recordings.FakeStorage.appFile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.File
import java.util.Date

/**
 * The recordings and Recently deleted read together: the same rows as the two
 * lists read apart, and a chosen folder listed once for both.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class RecordingLibraryTest {

    private val app = RuntimeEnvironment.getApplication()
    private val day = 24L * 60 * 60 * 1000

    @Before fun setUp() {
        FakeStorage.forgetFileProviderFolders()
        FakeMediaStore.install(File(app.cacheDir, "media"))
    }

    @After fun noDebugList() {
        Recordings.override = null
    }

    private fun onePerPlace() {
        val soon = System.currentTimeMillis() + day
        FakeFolder.install(app)
        FakeMediaStore.rows += FakeMediaStore.Row(1, "20261020_101010_in.ogg")
        FakeMediaStore.rows += FakeMediaStore.Row(
            2, ".trashed-1795000000-20261021_101010_in.ogg", trashed = true, expiresSeconds = 1_795_000_000,
        )
        FakeFolder.file("20261022_101010_in.ogg")
        FakeFolder.file(Trash.nameFor("20261023_101010_in.ogg", soon))
        appFile(app, "20261024_101010_in.ogg")
        appFile(app, Trash.nameFor("20261025_101010_in.ogg", soon))
    }

    @Test fun itReadsWhatTheTwoListsReadApart() {
        onePerPlace()
        val apart = Recordings.list(app) to Trash.list(app)
        val library = RecordingLibrary.read(app)
        assertEquals(3, library.recordings.size)
        assertEquals(3, library.trashed.size)
        assertEquals(apart.first, library.recordings)
        assertEquals(apart.second, library.trashed)
    }

    /** Whether every place answered, for the readers that take a missing
     *  name for a deleted one (1.19's lows, E1). */
    @Test fun itSaysWhetherEveryPlaceAnswered() {
        onePerPlace()
        assertTrue(RecordingLibrary.read(app).whole)
        FakeFolder.children = java.io.IOException("the provider went away")
        try {
            org.junit.Assert.assertFalse(RecordingLibrary.read(app).whole)
        } finally {
            FakeFolder.children = null
        }
        FakeMediaStore.answers = false
        try {
            org.junit.Assert.assertFalse(RecordingLibrary.read(app).whole)
        } finally {
            FakeMediaStore.answers = true
        }
        assertTrue(RecordingLibrary.read(app).whole)
    }

    @Test fun aChosenFolderIsListedOnceForBoth() {
        onePerPlace()
        RecordingLibrary.read(app)
        assertEquals(1, FakeFolder.listed)
    }

    /** A pass of auto-delete lists a chosen folder once for the purge and
     *  its rules together, and once more, only where it moved one, for the
     *  names still listed after the moves: read before them, a copy moved
     *  was still in the list and its notice left up (1.19.1's review). */
    @Test fun aPassOfAutoDeleteListsAChosenFolderOnceAndAgainAfterAMove() {
        FakeFolder.install(app)
        val old = RecordingStore.nameFor(Date(System.currentTimeMillis() - 40 * day), incoming = true)
        FakeFolder.file(old)
        val expired = FakeFolder.file(Trash.nameFor("20261001_101010_in.ogg", System.currentTimeMillis() - day))
        Retention.setMaxAgeDays(app, 30)
        val result = Retention.run(app)
        assertEquals(1, result.deleted)
        assertEquals(2, FakeFolder.listed)
        assertTrue(!expired.exists())
    }

    @Test fun aPassOfAutoDeleteWithNothingDueListsAChosenFolderOnce() {
        FakeFolder.install(app)
        FakeFolder.file(RecordingStore.nameFor(Date(System.currentTimeMillis() - 2 * day), incoming = true))
        Retention.setMaxAgeDays(app, 30)
        assertEquals(0, Retention.run(app).deleted)
        assertEquals(1, FakeFolder.listed)
    }

    /** Where a recording was saved, said short and asked back: app storage
     *  always answers, MediaStore by its own answer, a folder only where it
     *  is the one read - a folder chosen before is not (1.19.1's review). A
     *  place not said - a link or a ledger entry from before - asks every
     *  place; a reading that names no folder (a stand-in list) takes any
     *  folder's as answered. */
    @Test fun aPlaceIsAnsweredByItsOwnReading() {
        val tree = DocumentsContract.buildTreeDocumentUri("com.example.docs", "primary:Calls")
        val other = DocumentsContract.buildTreeDocumentUri("com.example.docs", "primary:Other")
        val doc = DocumentsContract.buildDocumentUriUsingTree(tree, "primary:Calls/20261020_101010_in.ogg")
        val place = checkNotNull(PlacesAnswered.placeOf(doc, null))
        assertEquals(tree.toString(), place)
        assertFalse("no file name is kept", "20261020" in place)
        assertEquals("app", PlacesAnswered.placeOf(doc, "/data/x/20261020_101010_in.ogg"))
        assertEquals("media", PlacesAnswered.placeOf(FakeMediaStore.uriOf(3), null))
        // A document with no tree in its uri: no place, never its uri and
        // the name in it.
        assertEquals(null, PlacesAnswered.placeOf(DocumentsContract.buildDocumentUri("com.example.docs", "primary:Calls/20261020_101010_in.ogg"), null))

        val read = PlacesAnswered(folder = true, standard = true, tree = tree, treeRead = true)
        assertTrue(read.answered(place))
        assertTrue(read.answered(RecordingLocation.of(doc, null)))
        assertFalse(PlacesAnswered(tree = other, treeRead = true).answered(place))
        assertFalse(PlacesAnswered(tree = other, treeRead = true).answered(RecordingLocation.of(doc, null)))
        assertFalse("none chosen now", PlacesAnswered(tree = null, treeRead = true).answered(place))
        assertFalse(PlacesAnswered(folder = false, tree = tree, treeRead = true).answered(place))
        assertTrue(PlacesAnswered().answered(place))
        assertTrue(PlacesAnswered(folder = false, standard = false).answered("app"))
        assertFalse(PlacesAnswered(standard = false).answered("media"))
        assertTrue(PlacesAnswered(folder = false).answered("media"))
        assertFalse(PlacesAnswered(folder = false).answered(null))
        assertTrue(PlacesAnswered().answered(null))
    }

    @Test fun theDebugBuildsInventedListHasNoTrashAndReadsNoPlace() {
        onePerPlace()
        val invented = Recordings.describe("20261021_101010_out.ogg", FakeMediaStore.uriOf(1), 10, 10)
        Recordings.override = { listOf(invented) }
        val library = RecordingLibrary.read(app)
        assertEquals(listOf(invented), library.recordings)
        assertTrue(library.trashed.isEmpty())
        assertEquals(0, FakeFolder.listed)
    }
}
