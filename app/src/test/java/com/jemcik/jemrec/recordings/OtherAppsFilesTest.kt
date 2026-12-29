package com.jemcik.jemrec.recordings

import android.Manifest
import android.net.Uri
import android.provider.CallLog
import com.jemcik.jemrec.calls.CallHistory
import com.jemcik.jemrec.calls.CallHistory.Kind
import com.jemcik.jemrec.calls.CallHistory.Status
import com.jemcik.jemrec.calls.CallLedger
import com.jemcik.jemrec.calls.CallLogLookup
import com.jemcik.jemrec.calls.CoverageHistory.State
import com.jemcik.jemrec.capture.FakeCallLog
import com.jemcik.jemrec.playback.PlaybackTitles
import com.jemcik.jemrec.playback.PlaybackTitles.Titles
import com.jemcik.jemrec.recordings.OggSamples.recording
import com.jemcik.jemrec.recordings.OggSamples.splice
import com.jemcik.jemrec.recordings.RecordingTags.Facts
import com.jemcik.jemrec.text.EnglishText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * What is taken for a call: JemRec's own recordings of phone calls, whatever
 * the user has called them since, and no other file - a voice memo, another
 * recorder's, a messenger call's. From the file on the disk to its row, the
 * Calls tab and the media controls. Until 1.29.1 any file whose name began
 * with a date and time was matched to the call log.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class OtherAppsFilesTest {
    @get:Rule val english = EnglishText()
    private val app = RuntimeEnvironment.getApplication()
    private val folder = File(app.getExternalFilesDir(null), "recordings").apply { mkdirs() }
    private val t = 1_795_000_000_000L
    private val s = 1_000L
    private lateinit var log: FakeCallLog

    @Before fun setUp() {
        FakeStorage.forgetFileProviderFolders()
        log = FakeCallLog.install()
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALL_LOG)
    }

    private fun stamp(at: Long) = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(at))

    /** A file of [name] in the folder: with [facts], one JemRec saved; with
     *  none, another app's, or JemRec's from before 0.19.2. */
    private fun file(name: String, facts: Facts? = null): String {
        File(folder, name).writeBytes(if (facts == null) recording() else splice(recording(), facts))
        return name
    }

    private fun row(name: String) = Recordings.list(app).single { it.name == name }
    private fun titles(name: String) = PlaybackTitles.of(row(name))

    private fun call(at: Long, incoming: Boolean, number: String, name: String? = null, seconds: Int = 60) {
        log.add(at, if (incoming) CallLog.Calls.INCOMING_TYPE else CallLog.Calls.OUTGOING_TYPE, seconds, number, name)
    }

    /** The Calls tab, newest first: automatic all along, nothing in the
     *  ledger. Each file as long as [seconds]. */
    private fun calls(seconds: Long, history: List<Pair<Long, State>> = listOf(0L to State.AUTOMATIC)): List<CallHistory.Call> {
        val library = RecordingLibrary.read(app)
        fun lasting(of: List<Recording>) = of.map { it.copy(durationMillis = seconds * s) }
        return CallHistory.classify(
            CallLogLookup.entriesBetween(app, 0, Long.MAX_VALUE).map {
                CallHistory.Logged(it.at, it.seconds, if (it.incoming) Kind.INCOMING else Kind.OUTGOING, it.label, it.number)
            },
            lasting(library.recordings), lasting(library.trashed), CallLedger.Ledger(emptyList(), emptySet()),
            history, t + 3_600 * s,
        )
    }

    private fun trash(name: String) = row(name).let {
        assertTrue(Trash.trash(app, it.uri, it.filePath, it.name) is DeleteResult.Deleted)
    }

    // --- another app's file ----------------------------------------------------

    @Test fun jemRecsOwnRecordingPlaysNotTheOtherRecordersOfTheSameCall() {
        call(t, incoming = false, "+100", "Bank")
        val ours = file("${stamp(t + 5 * s)}_out.ogg", Facts(incoming = false, startedAt = t + 5 * s))
        // Begun later, so listed first, which won the call until 1.29.1.
        val theirs = file("${stamp(t + 7 * s)}.ogg")
        assertEquals(listOf(theirs, ours), Recordings.list(app).map { it.name })
        assertEquals(ours, calls(60).single().recording?.name)
    }

    @Test fun aCallNotRecordedSaysSoWhateverElseWasRecordedThen() {
        // Running as the call began, begun soon after one made, and another
        // recorder's of the call itself.
        call(t + 60 * s, incoming = true, "+100")
        call(t + 1_000 * s, incoming = false, "+200")
        call(t + 2_000 * s, incoming = false, "+300")
        file("${stamp(t)}.ogg")
        file("${stamp(t + 1_120 * s)} idea.ogg")
        file("${stamp(t + 2_003 * s)}.420+0300_out_Dana.ogg")
        assertEquals("all three listed", 3, Recordings.list(app).size)
        assertEquals(List(3) { Status.NOT_RECORDED }, calls(600).map { it.status })
    }

    @Test fun aMemosRowAndTheMediaControlsNameNobodyAndNoCall() {
        call(t, incoming = false, "+100", "Bank")
        for (name in listOf("${stamp(t + 20 * s)}.ogg", "${stamp(t + 25 * s)}.420+0300_out_Dana.ogg", "voice note.ogg")) {
            file(name)
            val row = row(name)
            assertNull(name, row.caller)
            assertNull(name, row.number)
            assertFalse(name, row.phoneCall)
            assertEquals(name, Titles(row.whenLabel, null), titles(name))
        }
    }

    @Test fun inRecentlyDeletedItIsNoCallEither() {
        call(t, incoming = false, "+100", "Bank")
        trash(file("${stamp(t + 5 * s)}.ogg"))
        val call = calls(60).single()
        assertEquals(Status.NOT_RECORDED, call.status)
        assertNull(RecordingLibrary.read(app).trashed.single().caller)
    }

    // --- JemRec's recording of a phone call, renamed by the user -------------------

    @Test fun aRenamedRecordingHasTheCallerOfItsOwnCall() {
        // One made two minutes before one that came in: which way the file
        // says decides, not which is looked for first.
        call(t - 120 * s, incoming = false, "+200", "Mum", seconds = 30)
        call(t, incoming = true, "+100", "Bank")
        val name = file("${stamp(t + 5 * s)} about the loan.ogg", Facts(incoming = true, startedAt = t + 5 * s))
        val row = row(name)
        assertEquals("Bank", row.caller)
        assertEquals("+100", row.number)
        assertTrue(row.incoming)
        assertEquals(Titles("Bank", "Phone call · ${row.whenLabel}"), titles(name))
        assertEquals(listOf(name, null), calls(60).map { it.recording?.name })
        val made = file("${stamp(t - 118 * s)} to mum.ogg", Facts(incoming = false, startedAt = t - 118 * s))
        assertEquals("Mum", row(made).caller)
        assertEquals(listOf(name, made), calls(60).map { it.recording?.name })
        // And in Recently deleted, by what was noted while it was listed.
        trash(name)
        assertEquals(listOf(Status.IN_TRASH, Status.RECORDED), calls(60).map { it.status })
        assertEquals("Bank", RecordingLibrary.read(app).trashed.single().caller)
    }

    @Test fun aRenamedMessageAndARenamedPartStayTheirCalls() {
        call(t, incoming = true, "+100", "Bank")
        val message = file("${stamp(t + 25 * s)} call back.ogg", Facts(message = true, incoming = true, startedAt = t + 25 * s))
        call(t + 1_000 * s, incoming = true, "+200", "Mum", seconds = 900)
        // Joined ten minutes into its call, by which it is matched.
        val joined = t + 1_600 * s
        val part = file("${stamp(joined)} the rest.ogg", Facts(incoming = true, startedAt = joined, part = true, callAt = t + 1_002 * s))
        assertEquals(listOf(part, message), calls(300).map { it.recording?.name })
        assertEquals(listOf("Mum", "Bank"), listOf(part, message).map { row(it).caller })
        assertEquals("Message · ${row(message).whenLabel}", titles(message).subtitle)
    }

    @Test fun renamedWithNothingInItsTagsItIsAnyFile() {
        // Saved before 0.19.2: nothing tells it from another app's.
        call(t, incoming = false, "+100", "Bank")
        val name = file("${stamp(t + 5 * s)} about the loan.ogg")
        assertNull(row(name).caller)
        assertEquals(Status.NOT_RECORDED, calls(60).single().status)
    }

    @Test fun afterAReinstallOneInRecentlyDeletedIsUnknownUntilRestored() {
        // Its tags are read when it is listed, and there it is not. The
        // known limit (docs/ARCHITECTURE.md, "Whose file it is").
        call(t, incoming = true, "+100", "Bank")
        val name = "${stamp(t + 5 * s)} about the loan.ogg"
        file(name, Facts(incoming = true, startedAt = t + 5 * s))
        assertTrue(Trash.trash(app, Uri.EMPTY, File(folder, name).path, name) is DeleteResult.Deleted)
        // Nothing is known of the time before the reinstall.
        assertEquals(Status.NO_RECORDING, calls(60, history = emptyList()).single().status)
        val trashed = RecordingLibrary.read(app).trashed.single()
        assertNull(trashed.caller)
        assertTrue(Trash.restore(app, trashed) is DeleteResult.Deleted)
        assertEquals("Bank", row(name).caller)
        assertEquals(name, calls(60, history = emptyList()).single().recording?.name)
    }

    /** 3:30 on 29 March 2026 is an hour Kyiv's clocks skipped: recorded in
     *  another zone, the name says no time once the phone is there. */
    @Test fun oneWhoseNameCannotBeReadIsKnownByWhatWasNotedOfIt() {
        val zone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Kyiv"))
            call(t, incoming = false, "+200", "Dana")
            call(t + 60 * s, incoming = true, "+100", "Bank")
            val name = file("+100_20260329033000.ogg")
            val messenger = file("+300_20260329033100.ogg")
            assertNull(FileNames.parse(name))
            for ((of, at) in listOf(name to t + 61 * s, messenger to t + 5 * s)) {
                RecordingMarks.Directions.note(app, of, incoming = true)
                RecordingMarks.Starts.note(app, mapOf(of to RecordingMarks.Starts.Start(at)))
            }
            RecordingMarks.Callers.note(app, messenger, "Priya Raman")
            val bank = row(name)
            assertTrue(bank.phoneCall && bank.incoming && bank.directionKnown)
            assertEquals("Bank", bank.caller)
            assertFalse(row(messenger).phoneCall)
            assertEquals("Priya Raman", row(messenger).caller)
            assertEquals(listOf(name, null), calls(60).map { it.recording?.name })
        } finally {
            TimeZone.setDefault(zone)
        }
    }

    @Test fun aNameThatSaysWhichWayWinsOverTheNote() {
        call(t, incoming = true, "+100", "Bank")
        call(t + 60 * s, incoming = false, "+200", "Dana")
        val name = file("${stamp(t + s)}_in.ogg")
        RecordingMarks.Directions.note(app, name, incoming = false)
        assertTrue(row(name).incoming)
        assertEquals("Bank", row(name).caller)
    }

    @Test fun withNoCallLogAllowedAFileStillSaysWhatItIs() {
        call(t, incoming = true, "+100", "Bank")
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALL_LOG)
        val loan = row(file("${stamp(t)} about the loan.ogg", Facts(incoming = true, startedAt = t)))
        assertTrue(loan.phoneCall && loan.incoming)
        assertNull(loan.caller)
        val viber = row(file("${stamp(t + s)} Viber.ogg", Facts(incoming = true, caller = "Priya Raman", startedAt = t + s)))
        assertFalse(viber.phoneCall)
        assertEquals("Priya Raman", viber.caller)
    }

    // --- JemRec's recording of a messenger call, renamed ------------------------------

    @Test fun aRenamedMessengerRecordingKeepsItsCallerAndIsNoPhoneCall() {
        call(t, incoming = true, "+100", "Bank")
        val facts = Facts(incoming = true, caller = "Priya Raman", startedAt = t + 5 * s)
        // The second keeps the direction: by its name alone, a phone call's.
        for (name in listOf("${stamp(t + 5 * s)} Viber.ogg", "${stamp(t + 6 * s)}_in.ogg")) {
            file(name, facts)
            val row = row(name)
            assertFalse(name, row.phoneCall)
            assertEquals(name, "Priya Raman", row.caller)
            assertNull(name, row.number)
            assertTrue(name, row.incoming && row.directionKnown)
            assertEquals(name, Titles("Priya Raman", row.whenLabel), titles(name))
            assertEquals(name, Status.NOT_RECORDED, calls(60).single().status)
            trash(name)
            assertEquals(name, Status.NOT_RECORDED, calls(60).single().status)
        }
    }

    @Test fun whoTheUserWroteInItsNameIsWhoItWasWith() {
        val name = file("${stamp(t)}_in_Priya from work.ogg", Facts(incoming = true, caller = "Priya Raman", startedAt = t))
        assertEquals("Priya from work", row(name).caller)
        assertFalse(row(name).phoneCall)
    }

    @Test fun oneAnEarlierVersionReadIsStillAPhoneCall() {
        // Its direction noted, its caller not, and its tags read once: the
        // known limit (docs/ARCHITECTURE.md, "Whose file it is").
        val name = file("${stamp(t)} Viber.ogg", Facts(incoming = true, caller = "Priya Raman", startedAt = t))
        RecordingMarks.Directions.note(app, name, incoming = true)
        app.getSharedPreferences("jemrec_tags_read", 0).edit().putStringSet("names", setOf(name)).commit()
        val row = row(name)
        assertTrue(row.phoneCall)
        assertNull(row.caller)
    }

    @Test fun oneWhoseTagsNameNobodyCannotBeToldFromAPhoneCall() {
        // Its notification gave no name. Its tags are then those of a phone
        // call: the known limit (docs/ARCHITECTURE.md, "Whose file it is").
        assertTrue(row(file("${stamp(t)} Viber.ogg", Facts(incoming = true, startedAt = t))).phoneCall)
        // With no direction either, nothing says a phone call.
        assertFalse(row(file("${stamp(t + s)} Viber.ogg", Facts(startedAt = t + s))).phoneCall)
    }

    @Test fun aNameWithItsAppIsNotTouched() {
        val name = file("${stamp(t)}_in_viber.ogg", Facts(incoming = true, caller = "Priya Raman", startedAt = t))
        val row = row(name)
        assertFalse(row.messenger)
        assertEquals("Viber", row.app)
        assertEquals("Priya Raman", row.caller)
        assertEquals(Titles("Priya Raman", "Viber call · ${row.whenLabel}"), titles(name))
    }

    // --- Honor's names, which do not say which way ---------------------------------------

    @Test fun honorsNameTakesTheDirectionTheCallLogHas() {
        call(t, incoming = true, "+447700900123", "Priya Shah")
        val stamp = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(Date(t + 5 * s))
        val row = row(file("Priya Shah@+447700900123_$stamp.ogg"))
        assertEquals("Priya Shah", row.caller)
        assertTrue(row.phoneCall && row.incoming && row.directionKnown)
        // Noted as it was saved, that wins over the log's.
        RecordingMarks.Directions.note(app, row.name, incoming = false)
        assertFalse(row(row.name).incoming)
    }
}
