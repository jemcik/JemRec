package com.jemcik.jemrec.recordings

import android.net.Uri
import android.provider.DocumentsContract
import com.jemcik.jemrec.recordings.FakeStorage.appFile
import com.jemcik.jemrec.recordings.FakeStorage.appUri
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
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A chosen folder's and app storage's lengths, read from each file once and
 * remembered: until 1.19.2 every file was opened at every reading of the
 * list, 29 s of it for a folder of 2,000 (issue #211). What opens a file is
 * seen in the one line the reading logs of it.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class RecordingLengthsTest {

    private val app = RuntimeEnvironment.getApplication()
    private val day = 24L * 60 * 60 * 1000
    private val store get() = app.getSharedPreferences("jemrec_lengths", android.content.Context.MODE_PRIVATE)

    @Before fun setUp() {
        FakeStorage.forgetFileProviderFolders()
        FakeMediaStore.install(File(app.cacheDir, "media"))
        FakeFolder.install(app)
    }

    @After fun nothingWritten() {
        Waveforms.writingEnded(app, a)
    }

    private val a = "20261020_101010_in.ogg"
    private val b = "20261021_101010_out.ogg"
    private val c = "Priya Shah@+447700900123_20261020223141.ogg"

    private fun uriOf(file: File): Uri =
        DocumentsContract.buildDocumentUriUsingTree(FakeFolder.tree, "primary:Calls/${file.name}")

    /** A file in the folder that Android reads as [seconds] long. */
    private fun folderFile(name: String, seconds: Long, modified: Long = 1_700_000_000_000L, bytes: Int = 64): File =
        FakeFolder.file(name, bytes, modified).also { FakeStorage.lasts(app, uriOf(it), seconds * 1000) }

    /** How many files' lengths one reading read from the files, by its log. */
    private fun opened(reading: () -> Unit = { RecordingLibrary.read(app) }): Int {
        ShadowLog.clear()
        reading()
        return ShadowLog.getLogsForTag("JemRec").mapNotNull { Regex("""^lengths: (\d+) of""").find(it.msg)?.groupValues?.get(1)?.toInt() }.sum()
    }

    private fun lengths() = RecordingLibrary.read(app).let { it.recordings + it.trashed }.associate { it.name to it.durationMillis }

    @Test fun theSecondReadingOpensNoFile() {
        folderFile(a, 10)
        folderFile(Trash.nameFor(b, System.currentTimeMillis() + day), 20)
        val old = appFile(app, c).also { FakeStorage.lasts(app, appUri(app, it), 30_000) }
        assertTrue(old.exists())
        assertEquals(3, opened())
        assertEquals(0, opened())
        assertEquals(mapOf(a to 10_000L, b to 20_000L, c to 30_000L), lengths())
    }

    /** A call saved, or one file written - its keep mark: that one read. */
    @Test fun onlyWhatIsNewOrWrittenSinceIsOpened() {
        val first = folderFile(a, 10)
        opened()
        folderFile(b, 20)
        assertEquals("a new one", 1, opened())
        folderFile(a, 12, modified = first.lastModified() + 5_000)
        assertEquals("written since", 1, opened())
        assertEquals(12_000L, lengths()[a])
        folderFile(a, 13, modified = first.lastModified(), bytes = 80)
        assertEquals("longer since", 1, opened())
        assertEquals(13_000L, lengths()[a])
        assertEquals(0, opened())
    }

    /** Into Recently deleted and back: the same name, size and date. */
    @Test fun aMoveToTheTrashAndBackReadsNothing() {
        folderFile(a, 10)
        appFile(app, b, modified = 1_700_000_000_000L).also { FakeStorage.lasts(app, appUri(app, it), 20_000) }
        assertEquals(2, opened())
        val expires = System.currentTimeMillis() + day
        val trashed = File(FakeFolder.dir, Trash.nameFor(a, expires))
        assertTrue(File(FakeFolder.dir, a).renameTo(trashed))
        val appTrashed = File(FakeStorage.appFolder(app), Trash.nameFor(b, expires))
        assertTrue(File(FakeStorage.appFolder(app), b).renameTo(appTrashed))
        assertEquals(0, opened())
        assertEquals(mapOf(a to 10_000L, b to 20_000L), RecordingLibrary.read(app).trashed.associate { it.name to it.durationMillis })
        assertTrue(trashed.renameTo(File(FakeFolder.dir, a)))
        assertEquals(0, opened())
    }

    /** What is gone from the list goes from here; with the folder not
     *  answering nothing does, or all of it would be read again as it came
     *  back. */
    @Test fun whatIsNoLongerListedIsForgottenAndALostFolderIsNot() {
        folderFile(a, 10)
        folderFile(b, 20)
        opened()
        assertEquals(2, store.all.size)
        FakeFolder.children = java.io.IOException("the provider went away")
        opened()
        FakeFolder.children = null
        assertEquals(0, opened())
        File(FakeFolder.dir, a).delete()
        opened()
        assertEquals(1, store.all.size)
    }

    /** Nobody's name or number is in the store: a file's name can hold both. */
    @Test fun theStoreHoldsNoName() {
        folderFile(c, 10)
        opened()
        assertEquals(listOf(10_000L), store.all.values.toList())
        assertTrue(store.all.keys.single().matches(Regex("[0-9a-f]{24}")))
    }

    /** A length that could not be read is asked for again, not kept as
     *  none; one of a file whose size the folder does not give is read each
     *  time, as it could not be told from the next. */
    @Test fun whatCannotBeKeptIsReadAgain() {
        val broken = FakeFolder.file(a)
        FakeStorage.unreadable(app, uriOf(broken))
        assertEquals(1, opened())
        assertEquals(1, opened())
        assertTrue(store.all.isEmpty())
        File(FakeFolder.dir, a).delete()
        folderFile(b, 20)
        FakeFolder.shows = { FakeFolder.Shown(it.name, "primary:Calls/${it.name}", sizeKnown = false) }
        assertEquals(1, opened())
        assertEquals(1, opened())
        assertEquals(20_000L, lengths()[b])
        assertTrue(store.all.isEmpty())
        // Nor one said to be empty that is not, a size it does not know.
        FakeFolder.shows = { FakeFolder.Shown(it.name, "primary:Calls/${it.name}", saysEmpty = true) }
        assertEquals(1, opened())
        assertEquals(1, opened())
        assertTrue(store.all.isEmpty())
        // Nor one whose date it does not give.
        FakeFolder.shows = { FakeFolder.Shown(it.name, "primary:Calls/${it.name}") }
        File(FakeFolder.dir, b).setLastModified(0L)
        assertEquals(1, opened())
        assertEquals(1, opened())
        assertTrue(store.all.isEmpty())
    }

    /** A file that cannot even be opened - a cloud one, offline - is a row
     *  without a length, and the list is whole; one that opens to nothing to
     *  look at the end of is Android's to read. (A pipe's size, -1, is
     *  OggPagesTest's: Robolectric makes a file of one.) */
    @Test fun aFileThatWillNotOpenLosesNoOther() {
        folderFile(a, 10)
        folderFile(b, 20)
        folderFile(c, 30)
        FakeStorage.unreadable(app, uriOf(File(FakeFolder.dir, a)))
        FakeFolder.opens = { file ->
            when (file.name) {
                a -> throw java.io.FileNotFoundException("offline")
                b -> android.os.ParcelFileDescriptor.createPipe().also { it[1].close() }[0]
                else -> null
            }
        }
        try {
            assertEquals(mapOf(a to 0L, b to 20_000L, c to 30_000L), lengths())
        } finally {
            FakeFolder.opens = { null }
        }
    }

    /** Kept as they are read, a part at a time: what is read when JemRec is
     *  closed in the middle of a large folder's first reading is not read
     *  again. Looked at with the second part held at its files. */
    @Test fun whatIsReadIsKeptBeforeTheRestIs() {
        val names = (0 until RecordingLengths.KEPT_EVERY + 5).map { "20200101_00%02d%02d_in.ogg".format(it / 60, it % 60) }
        names.forEachIndexed { i, name -> folderFile(name, 1L + i) }
        val rest = names.drop(RecordingLengths.KEPT_EVERY).toSet()
        val goOn = CountDownLatch(1)
        FakeFolder.opens = { file ->
            if (file.name in rest) goOn.await(20, TimeUnit.SECONDS)
            null
        }
        val reading = Thread { RecordingLibrary.read(app) }.apply { start() }
        try {
            val end = System.nanoTime() + 20_000_000_000L
            while (store.all.size < RecordingLengths.KEPT_EVERY && System.nanoTime() < end) Thread.sleep(10)
            assertEquals(RecordingLengths.KEPT_EVERY, store.all.size)
            assertTrue("the rest still being read", reading.isAlive)
        } finally {
            goOn.countDown()
            reading.join(20_000)
        }
        assertEquals(names.size, store.all.size)
        assertEquals(names.mapIndexed { i, name -> name to 1000L * (1 + i) }.toMap(), lengths())
    }

    /** Two readings of a new folder at once - the Calls tab tapped in the
     *  first - open each file once between them. */
    @Test fun twoReadingsAtOnceOpenEachFileOnce() {
        val many = (0 until 3 * RecordingLengths.KEPT_EVERY).map { i ->
            RecordingLengths.Asked("$i.ogg", Uri.parse("content://nowhere/$i"), 100L + i, 1_700_000_000_000L)
        }
        many.forEachIndexed { i, it -> FakeStorage.lasts(app, it.uri, 1000L + i) }
        val read = opened {
            val both = List(2) { Thread { RecordingLengths.of(app, many) }.apply { start() } }
            both.forEach { it.join() }
        }
        assertEquals(many.size, read)
    }

    /** The folder changed while the one before was being read, and the new
     *  one's lengths kept by then: the old one's reading, ending last,
     *  forgets none of them (1.19.2's review). */
    @Test fun aReadingOfTheFolderBeforeForgetsNothing() {
        folderFile(a, 10)
        folderFile(b, 20)
        lengths()
        assertEquals(2, store.all.size)
        assertTrue(File(FakeFolder.dir, b).renameTo(File(app.cacheDir, b)))
        val shown = FakeFolder.shows
        FakeFolder.shows = { file -> RecordingStore.clearTree(app); shown(file) }
        try {
            RecordingLibrary.read(app)
        } finally {
            FakeFolder.shows = shown
        }
        assertEquals(2, store.all.size)
    }

    /** One still being written is not opened: the list leaves it out, and
     *  what it says now is not its length. */
    @Test fun oneBeingWrittenIsLeftAlone() {
        folderFile(a, 10)
        Waveforms.writingStarted(a)
        assertEquals(0, opened())
        assertTrue(store.all.isEmpty())
        Waveforms.writingEnded(app, a)
        assertEquals(1, opened())
        assertEquals(10_000L, lengths()[a])
    }

    /** JemRec's own files by their last page, Android not asked: told apart
     *  here by Android's answer being another. */
    @Test fun aRecordingIsReadByItsLastPage() {
        val file = folderFile(a, 999)
        file.writeBytes(OggSamples.recording())
        file.setLastModified(1_700_000_000_000L)
        RecordingLibrary.read(app)
        // Four packets, the last starting at the fourth's 60 ms; less 312 samples.
        assertEquals(54L, lengths()[a])
    }

    /** Auto-delete's "shorter than" reads the lengths the list does, the
     *  remembered ones too. */
    @Test fun autoDeleteReadsTheSameLengths() {
        folderFile(a, 3)
        folderFile(b, 60)
        opened()
        Retention.setMinSeconds(app, 10)
        assertEquals(0, opened { assertEquals(1, Retention.run(app).deleted) })
        assertFalse(File(FakeFolder.dir, a).exists())
        assertTrue(File(FakeFolder.dir, b).exists())
    }
}
