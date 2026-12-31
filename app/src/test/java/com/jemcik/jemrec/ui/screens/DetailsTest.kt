package com.jemcik.jemrec.ui.screens

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.jemcik.jemrec.recordings.AppFile
import com.jemcik.jemrec.recordings.FolderDocument
import com.jemcik.jemrec.recordings.MediaStoreItem
import com.jemcik.jemrec.recordings.Recording
import com.jemcik.jemrec.recordings.RecordingStore
import com.jemcik.jemrec.recordings.SoundFacts
import com.jemcik.jemrec.ui.AppScaffold
import com.jemcik.jemrec.ui.HomeTab
import com.jemcik.jemrec.ui.MainViewModel
import com.jemcik.jemrec.ui.Person
import com.jemcik.jemrec.ui.RecordingDetails
import com.jemcik.jemrec.ui.UiState
import com.jemcik.jemrec.ui.detailsLine
import com.jemcik.jemrec.ui.detailsTitle
import com.jemcik.jemrec.ui.folderOf
import com.jemcik.jemrec.ui.otherNumber
import com.jemcik.jemrec.ui.readSound
import com.jemcik.jemrec.ui.soundWords
import com.jemcik.jemrec.ui.theme.JemRecTheme
import com.jemcik.jemrec.ui.theme.Look
import com.jemcik.jemrec.ui.theme.LookChoice
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A recording's details: the player's button on both tabs, the sheet in each
 *  look, and what it says of every kind of recording there is. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36], qualifiers = ScreenTest.PHONE)
class DetailsTest : ScreenTest() {

    // The codec's own name, the fixture's size, and a long name.
    override val given = listOf("Opus.*", "0\\.7 MB", "Konstantinos.*")

    private val stereo = SoundFacts(channels = 2, sampleRate = 48_000)
    private val olivia get() = Fixtures.recordings().first().copy(number = "+442079460958")
    private val asRead = readSound

    @After fun readAsBefore() {
        readSound = asRead
    }

    private fun open(recording: Recording) =
        Fixtures.playing().copy(details = RecordingDetails(recording, read = true, sound = stereo, person = recording.caller?.let { Person(it) }))

    private fun drawn(state: UiState, look: Look = Look.MEMO, fontScale: Float = 1f) =
        show(fontScale, LookChoice(look)) { AppScaffold(state, viewModel(state)) }

    // ---- as it looks

    @Test fun memo() {
        drawn(open(olivia))
        // All of it, at once: nothing to pull up.
        compose.onNodeWithText("Recordings/JemRec", substring = true).assertIsDisplayed()
        snapWithDialog("details")
    }

    @Config(qualifiers = "+night")
    @Test fun memoDark() {
        drawn(open(olivia))
        snapWithDialog("details-dark")
    }

    @Test fun deck() {
        drawn(open(olivia), Look.DECK)
        snapWithDialog("deck-details")
    }

    @Config(qualifiers = "+night")
    @Test fun multitrackDark() {
        drawn(open(olivia), Look.MULTITRACK)
        snapWithDialog("multitrack-details-dark")
    }

    /** Its longest: every part of the line, a long file name, a folder. */
    @Test fun aMessageInParts() {
        val long = olivia.copy(
            name = "20261021_160200_in_Olivia Bennett.ogg", message = true, part = true, partOf = Recording.PartOf(1, 2),
        )
        drawn(open(long))
        snapWithDialog("details-message-in-parts")
    }

    /** A file someone else put in the folder, playing: neither its row nor its
     *  details says it was a phone call, or which way it went. */
    @Test fun aFileOfAnothers() {
        val song = olivia.copy(
            name = "holiday song.ogg", caller = null, number = null, callerFavorite = false, kept = false, whenLabel = "28 Sept, 09:16",
        )
        val state = open(song)
        drawn(state.copy(recordings = listOf(song) + state.recordings, playingName = song.name))
        snapWithDialog("details-not-a-call")
    }

    /** At twice the text it is taller than the screen, and scrolls to its end. */
    @Test fun largeText() {
        drawn(open(olivia), fontScale = 2f)
        snapWithDialog("details-large-text")
        compose.onNodeWithText("Recordings/JemRec", substring = true).performScrollTo().assertIsDisplayed()
    }

    /** A name longer than a line is all there, and all of the row is a tap's. */
    @Test fun aLongName() {
        drawn(open(olivia.copy(caller = "Konstantinos Papadopoulos-Anagnostopoulos (Accounting, Thessaloniki)")))
        snapWithDialog("details-long-name")
    }

    @Config(qualifiers = "w800dp-h360dp-land-hdpi")
    @Test fun onItsSide() {
        drawn(open(olivia))
        compose.onNodeWithText("Recordings/JemRec", substring = true).performScrollTo().assertIsDisplayed()
    }

    // ---- the button

    /** Up at once, and the sound once the file has answered: a cloud's folder
     *  takes its time. Playing is let be. */
    @Test fun theButtonOpensItAndTheFileFillsItIn() {
        val answer = CountDownLatch(1)
        readSound = { _, _ -> answer.await(30, TimeUnit.SECONDS); stereo }
        val vm = playing()
        compose.onNodeWithContentDescription("Details").performClick()
        compose.waitForIdle()
        val before = vm.state.value.playingName
        compose.onNode(hasText("Sound") and hasText("…")).assertIsDisplayed()
        answer.countDown()
        settle(vm)
        compose.waitForIdle()
        compose.onNode(hasText("Sound") and hasText("Opus, stereo, 48\u00A0kHz, about 24\u00A0kbps on average")).assertIsDisplayed()
        assertEquals(before, vm.state.value.playingName)
    }

    /** With headphones in there is no earpiece to offer: Details stays. */
    @Test fun withNoEarpieceTheButtonIsThere() {
        val state = Fixtures.playing().copy(earpieceOffered = false)
        var look by mutableStateOf(Look.MEMO)
        show(look = null) { JemRecTheme(LookChoice(look)) { AppScaffold(state, viewModel(state)) } }
        for (each in Look.entries) {
            look = each
            compose.waitForIdle()
            compose.onAllNodesWithContentDescription("Details").assertCountEquals(1)
        }
    }

    /** Only the open player has it. */
    @Test fun nothingPlayingThereIsNone() {
        drawn(Fixtures.ready())
        compose.onAllNodesWithContentDescription("Details").assertCountEquals(0)
    }

    /** Selecting closes the player over what is loaded, and its button with it. */
    @Test fun selectingThereIsNone() {
        drawn(Fixtures.playing().copy(selecting = true, selected = setOf(olivia.name)))
        compose.onAllNodesWithContentDescription("Details").assertCountEquals(0)
    }

    /** On the Calls tab two calls may share one recording: who and when are
     *  those of the row the player is open under, the file is the recording's. */
    @Test fun onTheCallsTabItIsThatCalls() {
        readSound = { _, _ -> stereo }
        val first = Fixtures.calls().first()
        val shared = first.recording!!.copy(number = "+442079460958")
        val second = first.copy(at = first.at + 60_000, label = "Marcus Chen", number = "+14155550136", recording = shared)
        val vm = playing(Fixtures.playing().copy(homeTab = HomeTab.CALLS, calls = listOf(second, first.copy(recording = shared))))
        compose.onNodeWithContentDescription("Details").performClick()
        compose.waitForIdle()
        val shown = vm.state.value.details!!.recording
        assertEquals("Marcus Chen", detailsTitle(shown))
        assertEquals("+14155550136", otherNumber(shown))
        assertEquals("Phone call\u00A0· Incoming\u00A0· 21\u00A0Oct\u00A02026, 16:03", detailsLine(shown))
        assertEquals(shared.name, shown.name)
    }

    /** What the list said is in the language of then: it closes with it. */
    @Test fun inAnotherLanguageItIsLetGo() {
        val vm = viewModel(open(olivia))
        vm.screenShown()
        assertEquals(olivia, vm.state.value.details?.recording)
        RuntimeEnvironment.setQualifiers("+uk-rUA")
        vm.screenShown()
        assertNull(vm.state.value.details)
    }

    /** Closed before the file answers: it does not come back up, and what was
     *  asked for one recording is never said of the next. */
    @Test fun aLateAnswerIsDropped() {
        val answer = CountDownLatch(1)
        val other = Fixtures.recordings()[1]
        readSound = { _, asked -> if (asked.name == other.name) SoundFacts(1, 16_000) else stereo.also { answer.await(30, TimeUnit.SECONDS) } }
        val vm = viewModel(Fixtures.playing())
        vm.details(olivia)
        vm.dismissDetails()
        assertNull(vm.state.value.details)
        vm.details(olivia)
        vm.details(other)
        answer.countDown()
        settle(vm)
        val details = vm.state.value.details!!
        assertEquals(other.name, details.recording.name)
        assertEquals(1, details.sound!!.channels)
        vm.dismissDetails()
        settle(vm)
        assertNull(vm.state.value.details)
    }

    private fun playing(state: UiState = Fixtures.playing()): MainViewModel = viewModel(state).also { showApp(it) }

    // ---- what it says

    private fun recording(name: String, caller: String? = null, number: String? = null) =
        Recording(name, Uri.parse("jemrec-test://x"), whenLabel = "12 Oct, 11:16", incoming = false, durationLabel = "4:12", sizeLabel = "0.7 MB", caller = caller, number = number)

    private fun says(recording: Recording) = listOfNotNull(detailsTitle(recording), otherNumber(recording), detailsLine(recording))

    @Test fun aPhoneCall() = assertEquals(
        listOf("Olivia Bennett", "+442079460958", "Phone call\u00A0· Incoming\u00A0· 21\u00A0Oct\u00A02026, 16:02"),
        says(olivia),
    )

    /** The number is the title where no name is known, however it is written -
     *  and with neither, the day and time are, once. */
    @Test fun nothingIsSaidTwice() {
        assertEquals(
            listOf("+44 7700 900461", "Phone call\u00A0· Outgoing\u00A0· 21\u00A0Oct\u00A02026, 16:02"),
            says(recording("20261021_160200_out.ogg", "+44 7700 900461", "+447700900461")),
        )
        assertEquals(
            listOf("21\u00A0Oct\u00A02026, 16:02", "Phone call\u00A0· Outgoing"),
            says(recording("20261021_160200_out.ogg")),
        )
    }

    /** A messenger's name in place of "Phone call", and no arrow in words
     *  where the app did not say which way the call went. */
    @Test fun aMessengerCall() {
        assertEquals(
            listOf("Marcus Chen", "WhatsApp\u00A0· Incoming\u00A0· 21\u00A0Oct\u00A02026, 16:02"),
            says(recording("20261021_160200_in_whatsapp.ogg", "Marcus Chen").copy(incoming = true)),
        )
        assertEquals(
            listOf("Marcus Chen", "Viber\u00A0· 21\u00A0Oct\u00A02026, 16:02"),
            says(recording("20261021_160200_viber.ogg", "Marcus Chen")),
        )
        // "Viber call", its caller not known: the app is not said again.
        val nameless = recording("20261021_160200_viber.ogg").let { it.copy(caller = com.jemcik.jemrec.recordings.appCall(it.app!!)) }
        assertEquals(listOf("Viber call", "21\u00A0Oct\u00A02026, 16:02"), says(nameless))
    }

    /** A file someone else put in the chosen folder: nothing says it was a
     *  call, let alone which way. */
    @Test fun aFileJemRecDidNotName() =
        assertEquals(listOf("12 Oct, 11:16", ""), says(recording("holiday song.ogg")))

    private fun sound(facts: SoundFacts?, bytes: Long = 756_000, millis: Long = 252_000) =
        soundWords(RecordingDetails(olivia.copy(sizeBytes = bytes, durationMillis = millis), read = true, sound = facts))

    @Test fun theSoundIsAsMuchOfItAsIsKnown() {
        assertEquals("Opus, stereo, 48\u00A0kHz, about 24\u00A0kbps on average", sound(stereo))
        assertEquals("Opus, mono, 44.1\u00A0kHz, about 24\u00A0kbps on average", sound(SoundFacts(1, 44_100)))
        // The rate not said; more channels than two.
        assertEquals("Opus, mono, about 24\u00A0kbps on average", sound(SoundFacts(1, 0)))
        assertEquals("Opus, 48\u00A0kHz, about 24\u00A0kbps on average", sound(SoundFacts(6, 48_000)))
        // No length ("--:--"), or a folder that gives no size.
        assertEquals("Opus, stereo, 48\u00A0kHz", sound(stereo, millis = 0))
        assertEquals("Opus, stereo, 48\u00A0kHz", sound(stereo, bytes = 0))
        // Gone, out of reach, or not Opus.
        assertEquals("Could not be read", sound(null))
    }

    /** No size given is no size said, never "0 B". */
    @Test fun aSizeNotGivenIsLeftOut() {
        drawn(open(olivia.copy(sizeBytes = 0, sizeLabel = "0 B")))
        compose.onAllNodesWithText("Size").assertCountEquals(0)
        compose.onAllNodesWithText("0 B").assertCountEquals(0)
        compose.onNodeWithText("Length").assertIsDisplayed()
    }

    /** By where the file is, not by where new ones go: a folder chosen since
     *  leaves the earlier recordings where they were. */
    @Test fun theFolderIsTheFilesOwn() {
        val media = olivia.copy(uri = Uri.parse("content://media/external/audio/media/7"))
        val document = olivia.copy(uri = Uri.parse("content://com.android.externalstorage.documents/tree/a/document/b"))
        val own = olivia.copy(filePath = "/data/data/com.jemcik.jemrec/files/recordings/x.ogg")
        assertTrue(media.location is MediaStoreItem && document.location is FolderDocument && own.location is AppFile)
        assertEquals("Recordings/JemRec", plain(folderOf(media, "Documents/Calls")))
        assertEquals("Documents/Calls", plain(folderOf(document, "Documents/Calls")))
        assertEquals("JemRec's own storage", folderOf(own, "Documents/Calls"))
        // A folder whose address has no name in it (RecordingStore.describe).
        assertEquals("The folder you chose", folderOf(document, RecordingStore.CHOSEN))
    }

    /** Without the marks that keep a path in its order in Hebrew. */
    private fun plain(text: String) = text.filterNot { it.category == CharCategory.FORMAT }
}
