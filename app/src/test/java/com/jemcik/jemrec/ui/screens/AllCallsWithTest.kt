package com.jemcik.jemrec.ui.screens

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import com.jemcik.jemrec.calls.CallHistory
import com.jemcik.jemrec.calls.CallLogRows
import com.jemcik.jemrec.recordings.Recording
import com.jemcik.jemrec.recordings.Recordings
import com.jemcik.jemrec.ui.CallsNarrowing
import com.jemcik.jemrec.ui.HomeTab
import com.jemcik.jemrec.ui.MainViewModel
import com.jemcik.jemrec.ui.Person
import com.jemcik.jemrec.ui.RecordingsNarrowing
import com.jemcik.jemrec.ui.UiState
import com.jemcik.jemrec.ui.person
import com.jemcik.jemrec.ui.theme.Look
import com.jemcik.jemrec.ui.theme.LookChoice
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

/** "All calls with ...": from a recording's details to that person's calls, on
 *  both tabs, and back. Who is the same person is OnePersonTest's. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36], qualifiers = ScreenTest.PHONE)
class AllCallsWithTest : ScreenTest() {

    // As her messenger writes her.
    override val given = listOf("olivia bennett")

    @After fun noStandIns() {
        Recordings.override = null
        CallHistory.override = null
    }

    private val row = "All calls with Olivia Bennett"
    private val olivia = Person("Olivia Bennett")

    /** The invented calls, two more of them Olivia's: a messenger's, and one
     *  that is in the list in two parts. */
    private fun recordings(): List<Recording> = Fixtures.inParts().map { r ->
        when {
            r.name.startsWith("20261021_101") -> r.copy(caller = "Olivia Bennett", callerFavorite = true)
            r.caller == "Marcus Chen" -> r.copy(caller = "olivia bennett")
            else -> r
        }
    }

    private fun recordingsTab(): UiState = Fixtures.playing().copy(recordings = recordings())

    /** Olivia's call, one of hers nobody answered, and one nothing recorded. */
    private fun callsTab(): UiState = Fixtures.playing().copy(
        homeTab = HomeTab.CALLS,
        calls = Fixtures.calls().map { if (it.label == "Priya Raman" && it.recording == null || it.label == "Hana Sato") it.copy(label = "Olivia Bennett") else it },
    )

    private fun app(state: UiState): MainViewModel = viewModel(state).also { vm ->
        // What the lists are read as again: as they are.
        Recordings.override = { state.recordings }
        CallHistory.override = { state.calls }
        showApp(vm)
    }

    private fun tapDetails() {
        compose.onNodeWithContentDescription("Details").performClick()
        compose.waitForIdle()
    }

    private fun tapTheRow(text: String = row) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** Whether JemRec itself would take the next Back, or leave the app to it. */
    private fun takesBack() = compose.activity.onBackPressedDispatcher.hasEnabledCallbacks()

    /** The list's frames turned until the row asked into view is let go. */
    private fun untilLetGo(vm: MainViewModel) {
        val until = System.currentTimeMillis() + 10_000
        while (vm.state.value.reveal != null) {
            compose.mainClock.advanceTimeBy(250)
            compose.waitForIdle()
            check(System.currentTimeMillis() < until) { "never let go" }
        }
        compose.waitForIdle()
    }

    // ---- there and back

    @Test fun onRecordingsItNarrowsTheListAndBackBringsEveryoneBack() {
        val state = recordingsTab()
        // Narrowed already, and searched: "all calls" is all of them.
        val vm = app(state.copy(recordingsNarrowing = RecordingsNarrowing(kept = true, query = "Oli", searchOpen = true)))
        val before = vm.state.value
        tapDetails()
        compose.onNodeWithText(row).assertIsDisplayed()
        tapTheRow()
        assertNull(vm.state.value.details)
        assertEquals(RecordingsNarrowing(person = olivia), vm.state.value.recordingsNarrowing)
        compose.onNodeWithText("Olivia Bennett\u00A0· 4 of ${state.recordings.size}").assertIsDisplayed()
        compose.onAllNodesWithText("Priya Raman").assertCountEquals(0)
        // What plays is let be, and its player stays.
        assertEquals(before.playingName, vm.state.value.playingName)
        assertEquals(before.playing, vm.state.value.playing)
        compose.onAllNodesWithContentDescription("Details").assertCountEquals(1)
        // The other tab keeps its own.
        assertEquals(before.callsNarrowing, vm.state.value.callsNarrowing)

        assertTrue(takesBack())
        back()
        assertEquals(RecordingsNarrowing(), vm.state.value.recordingsNarrowing)
        compose.onNodeWithText("Priya Raman").assertIsDisplayed()
        // The next Back is the app's again.
        assertFalse(takesBack())
    }

    @Test fun onCallsItNarrowsThatListTheOnesNotRecordedToo() {
        val state = callsTab()
        val vm = app(state.copy(callsNarrowing = CallsNarrowing(favorites = true)))
        tapDetails()
        tapTheRow()
        assertEquals(CallsNarrowing(person = olivia), vm.state.value.callsNarrowing)
        assertEquals(RecordingsNarrowing(), vm.state.value.recordingsNarrowing)
        compose.onNodeWithText("Olivia Bennett\u00A0· 3 of ${state.calls.size}").assertIsDisplayed()
        compose.onAllNodesWithText("Olivia Bennett").assertCountEquals(3)
        compose.onAllNodesWithText("+44 20 7946 0321").assertCountEquals(0)
        untilLetGo(vm)
        back()
        assertEquals(CallsNarrowing(), vm.state.value.callsNarrowing)
        assertFalse(takesBack())
    }

    /** Each tab its own: from one person's calls to the other tab, all of it
     *  is there, and Back there does not reach across. */
    @Test fun theOtherTabIsNotNarrowed() {
        val vm = app(recordingsTab())
        tapDetails()
        tapTheRow()
        vm.showTab(HomeTab.CALLS)
        compose.waitForIdle()
        compose.onAllNodesWithText("Show all").assertCountEquals(0)
        assertFalse(takesBack())
        vm.showTab(HomeTab.RECORDINGS)
        compose.waitForIdle()
        compose.onNodeWithText("Show all").performClick()
        compose.waitForIdle()
        assertEquals(RecordingsNarrowing(), vm.state.value.recordingsNarrowing)
    }

    /** Back leaves the selection first, then the person, one at a time. */
    @Test fun backLeavesTheSelectionBeforeThePerson() {
        val state = recordingsTab()
        val vm = app(state.copy(recordingsNarrowing = RecordingsNarrowing(person = olivia)))
        vm.startSelecting()
        vm.selectAllVisible()
        compose.waitForIdle()
        // All of hers, and nobody else's: what a delete would take.
        val hers = state.recordings.filter { it.caller.equals("Olivia Bennett", ignoreCase = true) }
        assertEquals(4, hers.size)
        assertEquals(hers.map { it.name }.toSet(), vm.state.value.selected)
        back()
        assertFalse(vm.state.value.selecting)
        assertEquals(olivia, vm.state.value.recordingsNarrowing.person)
        back()
        assertNull(vm.state.value.recordingsNarrowing.person)
    }

    /** A chip tapped after it narrows theirs further; Back lets both go, as
     *  Show all does. */
    @Test fun aChipNarrowsTheirsFurther() {
        val vm = app(recordingsTab().copy(recordingsNarrowing = RecordingsNarrowing(person = olivia)))
        compose.onNodeWithContentDescription("Only recordings marked to keep").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Olivia Bennett\u00A0· Kept\u00A0· 1 of 9").assertIsDisplayed()
        back()
        assertEquals(RecordingsNarrowing(), vm.state.value.recordingsNarrowing)
    }

    /** With no list to be narrowed there is no line to say so, and Back is the
     *  app's: it let the person go, and nothing on screen changed. */
    @Test fun backIsTheAppsWhereNothingSaysTheListIsNarrowed() {
        val calls = callsTab().copy(callsNarrowing = CallsNarrowing(person = olivia))
        val vm = app(calls)
        assertTrue(takesBack())
        for (none in listOf(calls.copy(calls = emptyList()), calls.copy(canReadCallLog = false), recordingsTab().copy(recordings = emptyList(), recordingsNarrowing = RecordingsNarrowing(person = olivia)))) {
            assertNull(none.person)
        }
        vm.showTab(HomeTab.RECORDINGS)
        compose.waitForIdle()
        assertFalse(takesBack())
    }

    /** A name too long for the line gives way to the count: "4 of 9" is what
     *  says that nothing is gone. */
    @Test fun aLongNameLeavesTheCountInSight() {
        val long = "Konstantinos Papadopoulos-Anagnostopoulos (Accounting, Thessaloniki)"
        val state = recordingsTab()
        app(state.copy(recordings = state.recordings.map { if (it.caller == "Priya Raman") it.copy(caller = long) else it }, recordingsNarrowing = RecordingsNarrowing(person = Person(long), kept = true)))
        compose.onNodeWithText("0 of 9", useUnmergedTree = true).assertIsDisplayed()
        // The name's line is the one cut, and the count's is not.
        assertEquals(emptyList<String>(), cutOff().map { it.second }.filter { "of 9" in it })
    }

    /** Their last recording gone: the list says whose it is still, and that
     *  there is none, with the way back. */
    @Test fun withTheirLastRecordingGoneItSaysSo() {
        app(Fixtures.ready().copy(recordingsNarrowing = RecordingsNarrowing(person = Person("Somebody Gone"))))
        compose.onNodeWithText("Somebody Gone\u00A0· 0 of 8").assertIsDisplayed()
        compose.onNodeWithText("No matches").assertIsDisplayed()
        compose.onNodeWithText("Show all").assertIsDisplayed()
    }

    // ---- where it is offered

    private fun offered(state: UiState, recording: Recording): Person? {
        val vm = viewModel(state)
        vm.details(recording)
        return vm.state.value.details!!.person.also { vm.dismissDetails() }
    }

    @Test fun itIsNotOfferedWhereItWouldChangeNothing() {
        val state = Fixtures.playing()
        val first = state.recordings.first()
        // Her one recording.
        assertNull(offered(state, first))
        // Nobody else's in the list.
        assertNull(offered(state.copy(recordings = listOf(first, first.copy(name = "20261020_160200_in.ogg"))), first))
        // Two of hers and others'.
        val two = state.copy(recordings = state.recordings + first.copy(name = "20261020_160200_in.ogg"))
        assertEquals("Olivia Bennett", offered(two, first)?.caller)
        // By the tab in front: on Calls she has one.
        assertNull(offered(two.copy(homeTab = HomeTab.CALLS), first))
    }

    @Test fun nobodyIsNotOffered() {
        val state = Fixtures.playing()
        for (nobody in listOf(null, CallLogRows.UNKNOWN, com.jemcik.jemrec.recordings.appCall("Viber"))) {
            val hidden = state.recordings.first().copy(caller = nobody, number = null)
            assertNull(nobody, offered(state.copy(recordings = state.recordings + hidden + hidden.copy(name = "20261020_160200_in.ogg")), hidden))
        }
    }

    /** Call waiting: two calls share a recording, and the row asks for the
     *  calls of the one it was tapped under. */
    @Test fun aCallThatSharesARecordingIsAskedForItsOwnCaller() {
        val first = Fixtures.calls().first()
        val second = first.copy(at = first.at + 60_000, label = "Marcus Chen", number = "+14155550136")
        val vm = app(Fixtures.playing().copy(homeTab = HomeTab.CALLS, calls = listOf(second, first) + second.copy(at = first.at - 90_000_000, recording = null) + Fixtures.calls().drop(1)))
        tapDetails()
        tapTheRow("All calls with Marcus Chen")
        assertEquals("Marcus Chen", vm.state.value.callsNarrowing.person?.caller)
        compose.onAllNodesWithText("Marcus Chen").assertCountEquals(2)
        compose.onAllNodesWithText("Olivia Bennett").assertCountEquals(0)
    }

    // ---- a long list

    private fun scrolled() = compose.onNode(hasScrollToIndexAction()).fetchSemanticsNode()
        .config[SemanticsProperties.VerticalScrollAxisRange].value()

    /** A hundred and twenty calls, a minute apart, every other one Olivia's. */
    private fun many(): List<Recording> = List(120) { i ->
        val at = 17 * 3600 + 59 * 60 - i * 60
        Fixtures.recordings()[1].copy(
            name = "20261021_%02d%02d%02d_out.ogg".format(at / 3600, at / 60 % 60, at % 60),
            caller = if (i % 2 == 0) "Olivia Bennett" else "Caller $i",
        )
    }

    /** From far down the list, the row it was asked from stays in sight, its
     *  player with it - past the narrowed list's first page too. */
    @Test fun theRowItWasAskedFromStaysInView() {
        val many = many()
        val asked = many[100]
        val vm = app(Fixtures.playing().copy(recordings = many, playingName = asked.name, visibleCount = 120))
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(101)
        compose.waitForIdle()
        tapDetails()
        tapTheRow()
        untilLetGo(vm)
        compose.onNodeWithText("Olivia Bennett\u00A0· 60 of 120").assertIsDisplayed()
        compose.onNodeWithContentDescription("Details").assertIsDisplayed()
        // And back among everyone's.
        back()
        compose.waitForIdle()
        assertTrue(scrolled() > 0f)
    }

    @Test fun onCallsTooItStaysInView() {
        val calls = many().map { r ->
            CallHistory.Call(
                at = r.startedAtMillis!!, seconds = 725, kind = CallHistory.Kind.OUTGOING, label = r.caller!!, number = null,
                favorite = false, recording = r, status = CallHistory.Status.RECORDED,
            )
        }
        val vm = app(Fixtures.playing().copy(homeTab = HomeTab.CALLS, calls = calls, recordings = many(), playingName = calls[100].recording!!.name))
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(101)
        compose.waitForIdle()
        tapDetails()
        tapTheRow()
        untilLetGo(vm)
        compose.onNodeWithText("Olivia Bennett\u00A0· 60 of 120").assertIsDisplayed()
        compose.onNodeWithContentDescription("Details").assertIsDisplayed()
    }

    // ---- as it looks

    private fun drawn(look: Look, fontScale: Float = 1f, state: UiState = recordingsTab().copy(recordingsNarrowing = RecordingsNarrowing(person = olivia))) =
        show(fontScale, LookChoice(look)) { com.jemcik.jemrec.ui.AppScaffold(state, viewModel(state)) }

    @Test fun memo() {
        drawn(Look.MEMO)
        snap("home-one-person")
    }

    @Test fun memoLargeText() {
        val number = Person("+44 7700 900461")
        val state = recordingsTab().let { s -> s.copy(recordings = s.recordings.map { it.copy(caller = number.caller) }, recordingsNarrowing = RecordingsNarrowing(person = number, kept = true)) }
        drawn(Look.MEMO, 2f, state)
        snap("home-one-person-large-text")
    }

    @Test fun deckCalls() {
        drawn(Look.DECK, state = callsTab().copy(callsNarrowing = CallsNarrowing(person = olivia)))
        snap("deck-calls-one-person")
    }

    @Config(qualifiers = "+night")
    @Test fun multitrackDark() {
        drawn(Look.MULTITRACK)
        snap("multitrack-one-person-dark")
    }

    @Config(qualifiers = "w800dp-h360dp-land-hdpi")
    @Test fun onItsSide() {
        drawn(Look.MEMO)
        compose.onNodeWithText("Olivia Bennett\u00A0· 4 of 9").assertIsDisplayed()
        snap("home-one-person-landscape")
    }
}
