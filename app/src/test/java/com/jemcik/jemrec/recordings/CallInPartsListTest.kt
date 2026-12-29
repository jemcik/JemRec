package com.jemcik.jemrec.recordings

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.File

/** A call recorded in parts, listed from its folder with what the saver
 *  noted of each part: each row knows which part it is (PartNumbers, on the
 *  list RecordingLibrary hands every screen). */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class CallInPartsListTest {

    private val app = RuntimeEnvironment.getApplication()
    private val first = "20261020_141600_in.ogg"
    private val second = "20261020_142100_in.ogg"

    @Before fun setUp() {
        FakeStorage.forgetFileProviderFolders()
        FakeMediaStore.install(File(app.cacheDir, "media"))
        FakeFolder.install(app, id = "primary:Recordings/JemRec")
        FakeFolder.file(first)
        FakeFolder.file(second)
    }

    @Test fun eachPartOfACallSaysWhichItIs() {
        val callAt = 1_792_505_755_000L
        RecordingMarks.Parts.mark(app, listOf(first, second))
        RecordingMarks.Starts.note(
            app,
            mapOf(
                first to RecordingMarks.Starts.Start(callAt + 5_000),
                second to RecordingMarks.Starts.Start(callAt + 300_000, callAt = callAt),
            ),
        )
        assertEquals(
            mapOf(first to Recording.PartOf(1, 2), second to Recording.PartOf(2, 2)),
            RecordingLibrary.list(app).associate { it.name to it.partOf },
        )
    }

    /** A name the user gave no longer says which way: the file does. Until
     *  1.29.1 it was counted among the calls made, and neither was numbered. */
    @Test fun aPartRenamedByTheUserIsStillOneOfItsCall() {
        val callAt = 1_792_505_755_000L
        val renamed = "20261020_142100 the rest.ogg"
        FakeFolder.file(renamed)
        RecordingMarks.Parts.mark(app, listOf(first, renamed))
        RecordingMarks.Directions.note(app, renamed, incoming = true)
        RecordingMarks.Starts.note(
            app,
            mapOf(
                first to RecordingMarks.Starts.Start(callAt + 5_000),
                renamed to RecordingMarks.Starts.Start(callAt + 300_000, callAt = callAt),
            ),
        )
        val numbered = mapOf(first to Recording.PartOf(1, 2), renamed to Recording.PartOf(2, 2), second to null)
        assertEquals(numbered, RecordingLibrary.list(app).associate { it.name to it.partOf })
        assertEquals(numbered, RecordingLibrary.list(app, withCallers = false).associate { it.name to it.partOf })
    }

    /** Cut short and still running as the call began, it is not the call's. */
    @Test fun aMessengerRecordingCutShortIsNoPartOfAPhoneCall() {
        val callAt = 1_792_505_755_000L
        val viber = "20261020_141550_in_viber.ogg"
        val renamed = "20261020_141551_in.ogg"
        for (name in listOf(viber, renamed)) {
            FakeFolder.file(name)
            RecordingMarks.Callers.note(app, name, "Priya Raman")
        }
        RecordingMarks.Parts.mark(app, listOf(viber, renamed, second))
        RecordingMarks.Starts.note(
            app,
            mapOf(
                viber to RecordingMarks.Starts.Start(callAt - 5_000),
                renamed to RecordingMarks.Starts.Start(callAt - 4_000),
                second to RecordingMarks.Starts.Start(callAt + 300_000, callAt = callAt),
            ),
        )
        assertEquals(setOf(null), RecordingLibrary.list(app).map { it.partOf }.toSet())
    }

    @Test fun recordingsNotMarkedAsPartsAreNotNumbered() {
        assertEquals(mapOf(first to null, second to null), RecordingLibrary.list(app).associate { it.name to it.partOf })
    }
}
