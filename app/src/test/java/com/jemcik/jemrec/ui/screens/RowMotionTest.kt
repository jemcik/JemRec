package com.jemcik.jemrec.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import com.jemcik.jemrec.ui.AppScaffold
import com.jemcik.jemrec.ui.CallsNarrowing
import com.jemcik.jemrec.ui.Day
import com.jemcik.jemrec.ui.HomeTab
import com.jemcik.jemrec.ui.LocalNow
import com.jemcik.jemrec.ui.MOVE_MS
import com.jemcik.jemrec.ui.MovingRow
import com.jemcik.jemrec.ui.RecordingRow
import com.jemcik.jemrec.ui.RecordingsNarrowing
import com.jemcik.jemrec.ui.RowEvents
import com.jemcik.jemrec.ui.Screen
import com.jemcik.jemrec.ui.UiState
import com.jemcik.jemrec.ui.dayOf
import com.jemcik.jemrec.ui.rememberListMotion
import com.jemcik.jemrec.ui.theme.Look
import com.jemcik.jemrec.ui.theme.LookChoice
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

/**
 * How the lists move (RowMotion), frame by frame on a clock the test holds:
 * the app over a state of the test's own, changed as the view model changes
 * it, and where the rows' names stand after each frame.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-hdpi")
class RowMotionTest : ScreenTest() {

    // Worked out in the test, not as its class is made: the fixtures' times
    // are in the time zone ScreenTest sets before it.
    private val closed by lazy { Fixtures.ready() }
    private val open by lazy { Fixtures.playing(playing = false) }

    /** The list with the recordings at these places [gone] from it. */
    private fun without(vararg gone: Int) = closed.copy(recordings = closed.recordings.filterIndexed { i, _ -> i !in gone })

    private var state by mutableStateOf(UiState())

    /** Another draws the screen afresh, as opening the app or turning the
     *  phone does. */
    private var drawing by mutableIntStateOf(0)

    /** The time the screens read. */
    private var now by mutableLongStateOf(Fixtures.NOW)

    private fun showList(first: UiState, look: Look = Look.MEMO) {
        state = first
        val vm = viewModel(first)
        show(look = LookChoice(look)) {
            CompositionLocalProvider(LocalNow provides { now }) { key(drawing) { AppScaffold(state, vm) } }
        }
    }

    // The words' own places, not the row's: a row is one node to a screen
    // reader, and its words are merged into it.
    private fun at(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().positionInRoot

    private fun top(text: String): Float = at(text).y

    private fun left(text: String): Float = at(text).x

    private fun shown(name: String) = compose.onAllNodesWithText(name, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** [read] before [change], and after each frame of the half second that
     *  follows it. */
    private fun <T> frames(change: () -> Unit, read: () -> T): List<T> {
        compose.mainClock.autoAdvance = false
        return buildList {
            add(read())
            change()
            repeat(500 / FRAME_MS) {
                compose.mainClock.advanceTimeByFrame()
                add(read())
            }
        }.also {
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
        }
    }

    /** On its way from the first of these to the last: some between them, never
     *  back, never a jump of over a third of the way, and there in time. */
    private fun assertMoves(what: String, places: List<Float>) {
        val from = places.first()
        val way = places.last() - from
        assertTrue("$what: nothing moved: $places", abs(way) > 10f)
        val shares = places.map { (it - from) / way }
        assertTrue("$what: no frame between: $places", shares.count { it > 0.05f && it < 0.95f } >= 4)
        shares.zipWithNext { a, b ->
            assertTrue("$what: back: $places", b >= a - 0.02f)
            assertTrue("$what: a jump: $places", b - a < 0.34f)
        }
        assertEquals("$what: late: $places", 1f, shares[MOVE_MS / FRAME_MS + 3], 0.001f)
    }

    /** Where it was, then where it ends up, and nowhere between. */
    private fun assertAtOnce(what: String, places: List<Float>) {
        assertTrue("$what: nothing changed: $places", abs(places.last() - places.first()) > 10f)
        assertEquals("$what: $places", setOf(places.first(), places.last()), places.toSet())
    }

    // THE PLAYER

    @Test fun memosPlayerOpensAndCloses() = thePlayerOpensAndCloses(Look.MEMO)

    @Test fun decksPlayerOpensAndCloses() = thePlayerOpensAndCloses(Look.DECK)

    @Test fun multitracksPlayerOpensAndCloses() = thePlayerOpensAndCloses(Look.MULTITRACK)

    /** At a density where few of the row's lengths are whole pixels. */
    @Test
    @Config(qualifiers = "w360dp-h800dp-440dpi")
    fun multitracksPlayerOpensAndClosesOnAnUnevenScreen() = thePlayerOpensAndCloses(Look.MULTITRACK)

    @Test
    @Config(qualifiers = "w360dp-h800dp-440dpi")
    fun decksPlayerOpensAndClosesOnAnUnevenScreen() = thePlayerOpensAndCloses(Look.DECK)

    /** Its row grows and shrinks over the time, everything under it with it,
     *  to the very heights it has when drawn open, or closed, straight away. */
    private fun thePlayerOpensAndCloses(look: Look) {
        showList(closed, look)
        val under = { top(SECOND) }
        // The photo beside the name stays as far in as the other rows', in
        // every frame: Deck's and Multitrack's row moves its edges under it.
        val photo = left(PHOTO)
        val length = left(LENGTH)
        val opening = frames({ state = open }) { Triple(under(), left(PHOTO), if (shown(LENGTH)) left(LENGTH) else length) }
        assertMoves("$look opening", opening.map { it.first })
        assertEquals("$look, the photo", setOf(photo), opening.map { it.second }.toSet())
        // And the line that goes, goes where it is: beside the buttons that
        // come at the name's end, it was at once narrower by them.
        assertTrue("$look, the line: ${opening.map { it.third }}", opening.all { abs(it.third - length) <= 9 * DP })
        val opened = under()
        drawing++
        compose.waitForIdle()
        assertEquals("open, as drawn afresh", under(), opened, 0f)
        assertMoves("$look closing", frames({ state = closed }, under))
        val folded = under()
        drawing++
        compose.waitForIdle()
        assertEquals("closed, as drawn afresh", under(), folded, 0f)
    }

    /** Another row tapped: one closes as the other opens, together. */
    @Test fun oneClosesAsTheOtherOpens() {
        showList(open)
        val places = frames({ state = open.copy(playingName = Fixtures.recordings()[1].name) }) { top(SECOND) to top(THIRD) }
        assertMoves("the first closes", places.map { it.first })
        // The second row's own height, name to name.
        assertMoves("the second opens", places.map { it.second - it.first })
    }

    /** The waveform worked out while the player opens, or after: the row is
     *  no taller for it. */
    @Test fun theWaveformComingInMovesNothing() {
        showList(open.copy(waveform = null))
        val before = top(SECOND)
        assertEquals(setOf(before), frames({ state = open }) { top(SECOND) }.toSet())
    }

    /** Let go, the recording's place and length are gone from the state at
     *  once: the closing player still shows them, and asks for nothing - what
     *  is loaded by then may be another recording. */
    @Test fun aClosingPlayerShowsWhatItHadAndSeeksNothing() {
        val sought = mutableListOf<Int>()
        val events = object : RowEvents by RowEvents.None {
            override fun seekTo(ms: Int) { sought += ms }
        }
        state = open
        show { RecordingRow(Fixtures.recordings().first(), Day.TODAY, state, events) }
        val at = SemanticsMatcher("a place in the recording") { it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null }
        fun range(): ProgressBarRangeInfo = compose.onNode(at).fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        val playing = range()
        compose.onNode(at).performSemanticsAction(SemanticsActions.SetProgress) { it(10_000f) }
        compose.waitForIdle()
        assertEquals("open, it seeks", 1, sought.size)

        compose.mainClock.autoAdvance = false
        state = closed
        compose.waitForIdle()
        repeat(6) { compose.mainClock.advanceTimeByFrame() }
        assertEquals("what it showed", playing, range())
        compose.onNode(at).performSemanticsAction(SemanticsActions.SetProgress) { it(20_000f) }
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        assertEquals("closing, it does not", 1, sought.size)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNode(at).assertDoesNotExist()
    }

    /** Tapped again before it had closed, a row opens a player of its own: a
     *  drag the closing cut short does not hold the new one's time. */
    @Test fun aRowTappedAgainWhileItClosesStartsAnew() {
        showList(open)
        val bar = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        fun at() = bar.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        bar.performTouchInput {
            down(Offset(width * 0.1f, centerY))
            repeat(10) { moveBy(Offset(width * 0.07f, 0f)) }
        }
        compose.waitForIdle()
        val dragged = at()
        assertTrue("$dragged", abs(dragged - open.positionMs) > 10_000f)
        compose.mainClock.autoAdvance = false
        state = closed
        compose.waitForIdle()
        repeat(6) { compose.mainClock.advanceTimeByFrame() }
        assertEquals("closing, where it was", dragged, at(), 0f)
        state = open.copy(positionMs = 0)
        compose.waitForIdle()
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        assertEquals("open again", 0f, at(), 0f)
        compose.mainClock.autoAdvance = true
    }

    // THE ROWS

    /** A recording deleted: the ones under it move up into its place - also
     *  while something else on the screen changes, as a player's time does
     *  many times a second. */
    @Test fun theRowsUnderADeletedOneMoveUp() {
        showList(closed)
        assertMoves("up", frames({ state = without(1) }) { top(THIRD) })
        assertTrue(!shown(SECOND))
        // And back, as Undo and Restore bring it.
        assertMoves("down", frames({ state = closed }) { top(THIRD) })

        var tick = 0
        val ticking = frames({ state = without(1) }) { state = state.copy(positionMs = ++tick); top(THIRD) }
        assertMoves("up, the state changing", ticking)
    }

    /** Before the row that goes, nothing moves. */
    @Test fun theRowsOverADeletedOneStay() {
        showList(closed)
        assertEquals(1, frames({ state = without(1) }) { top(FIRST) }.toSet().size)
    }

    /** The day's last call takes its heading with it, and the next day's
     *  heading moves up with its rows. */
    @Test fun aDaysHeadingGoesWithItsLastCall() {
        showList(closed)
        assertTrue(shown("Today"))
        assertMoves("up", frames({ state = without(0, 1, 2) }) { top("Yesterday") })
        assertTrue(!shown("Today"))
    }

    /** The Calls tab's rows and Recently deleted's, the same way. */
    @Test fun theOtherListsMoveToo() {
        showList(closed.copy(homeTab = HomeTab.CALLS))
        val third = "Hana Sato"
        assertMoves("calls", frames({ state = state.copy(calls = state.calls.drop(1)) }) { top(third) })
        val trashed = closed.copy(screen = Screen.TRASH, trashed = Fixtures.trashed())
        state = trashed
        compose.waitForIdle()
        assertMoves("deleted", frames({ state = trashed.copy(trashed = trashed.trashed.drop(1)) }) { top(THIRD) })
    }

    /** A call that comes in while the list is scrolled down moves nothing the
     *  user is looking at. */
    @Test fun aNewCallLeavesAScrolledListWhereItIs() {
        val many = List(40) { i -> Fixtures.recordings()[0].copy(name = "20261021_${"%06d".format(150000 - i)}_in.ogg", caller = "Caller $i") }
        showList(closed.copy(recordings = many.drop(1), visibleCount = 40))
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(12)
        compose.waitForIdle()
        val row = (10 until 40).first { i -> shown("Caller $i") && top("Caller $i") > 300f }
        assertEquals(1, frames({ state = state.copy(recordings = many) }) { top("Caller $row") }.toSet().size)
    }

    /** One that comes in while the list is at its top is seen, the first of a
     *  new day with its heading too: the list keeps its first item where it
     *  is, which is the pinned bar, also with its chips aside. */
    @Test fun aNewCallAtTheTopIsSeen() = aNewDaysCallIsSeen()

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-hdpi")
    fun aNewCallAtTheTopIsSeenOnItsSide() = aNewDaysCallIsSeen()

    private fun aNewDaysCallIsSeen() {
        val calls = closed.calls.dropWhile { dayOf(it.at, Fixtures.NOW) == Day.TODAY }
        assertTrue(calls.size < closed.calls.size)
        showList(without(0, 1, 2))
        for (tab in HomeTab.entries) {
            val before = without(0, 1, 2).copy(homeTab = tab, calls = calls)
            state = before
            compose.waitForIdle()
            assertTrue("$tab", !shown("Today"))
            state = before.copy(recordings = without(1, 2).recordings, calls = listOf(closed.calls[0]) + calls)
            compose.waitForIdle()
            assertTrue("$tab: the heading", shown("Today") && top("Today") >= 0f)
            assertTrue("$tab: the call", shown(FIRST) && top(FIRST) > top("Today"))
        }
    }

    /** While rows move, or fade as a chip leaves them out, each hides what is
     *  under it - Deck's and Multitrack's rows have no ground of their own,
     *  and two names were read through each other. At rest none is drawn: it
     *  is the whole list painted twice, in every frame of a scroll. */
    @Test fun rowsCoverWhatIsUnderThemOnlyWhileSomeGo() {
        val all = listOf("red", "clear", "blue")
        var list by mutableStateOf(all)
        var shown by mutableStateOf(all)
        var ground = Color.Unspecified
        show {
            ground = MaterialTheme.colorScheme.background
            // Read here, not in the list's block, as the screens do.
            val rows = shown
            val motion = rememberListMotion(list, rows) { it }
            // Green behind the list: seen wherever its rows cover nothing.
            LazyColumn(Modifier.fillMaxSize().background(Color.Green)) {
                items(rows, key = { it }) { row ->
                    MovingRow(motion) {
                        val color = when (row) { "red" -> Color.Red; "blue" -> Color.Blue; else -> Color.Transparent }
                        Box(Modifier.fillMaxWidth().height(100.dp).background(color).testTag(row))
                    }
                }
            }
        }
        // The middle of the clear row, wherever it is.
        fun under(): Color {
            val row = compose.onNodeWithTag("clear", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            return compose.onRoot().captureToImage().toPixelMap().let { it[it.width / 2, row.center.y.roundToInt()] }
        }
        assertEquals("at rest", Color.Green, under())
        for ((what, change) in listOf<Pair<String, () -> Unit>>(
            "a chip" to { shown = all - "red" },
            "deleted" to { list = all - "red"; shown = list },
        )) {
            list = all
            shown = all
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            change()
            // The red one fades for 0.1 s, the clear one over it or on its way.
            val seen = List(LEAVES_IN_FRAMES) { compose.mainClock.advanceTimeByFrame(); under() }
            // The first frame takes the change in, and the next draws it.
            assertEquals("$what: $seen", setOf(ground), seen.drop(1).toSet())
            assertTrue("$what: the row that goes shows through: $seen", Color.Red !in seen)
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            assertEquals("$what, over", Color.Green, under())
        }
        // More rows at the foot, as the list is scrolled: nothing is under any.
        shown = all.take(2)
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        shown = all
        repeat(3) { compose.mainClock.advanceTimeByFrame(); assertEquals("a longer list", Color.Green, under()) }
        compose.mainClock.autoAdvance = true
    }

    /** What takes the place of a row that goes is as it ends up from the
     *  first, with nothing read through it: a call that gets its person's name
     *  (another row to the list), a day's heading as the day turns, the words
     *  of a list with no rows. In Deck, whose rows have no ground. */
    @Test fun whatTakesARowsPlaceHidesIt() {
        val calls = closed.copy(homeTab = HomeTab.CALLS)
        showList(calls, Look.DECK)
        val call = closed.calls.first { it.recording == null }
        assertHidden("a name", "Somebody Else", from = calls) {
            state = calls.copy(calls = calls.calls.map { if (it.label == call.label) it.copy(label = "Somebody Else") else it })
        }
        assertHidden("no calls match", "No matches", from = calls) { state = calls.copy(callsNarrowing = CallsNarrowing(query = "zzz")) }
        assertHidden("no calls", "No calls in the call log yet.", from = calls) { state = calls.copy(calls = emptyList()) }
        val aDay = 24 * 60 * 60 * 1000L
        val today = closed.copy(recordings = closed.recordings.filter { dayOf(it.startedAtMillis, Fixtures.NOW) == Day.TODAY })
        assertHidden("the day turned", "YESTERDAY", from = today) { now += aDay }
        now -= aDay
        assertHidden("none match", "No matches", from = closed) { state = closed.copy(recordingsNarrowing = RecordingsNarrowing(query = "zzz")) }
        assertHidden("none left", "No recordings yet", from = closed) { state = closed.copy(recordings = emptyList()) }
    }

    /** From the frame [text] comes in with [change], it and what is beside and
     *  just under it look as they will once all is over. */
    private fun assertHidden(what: String, text: String, from: UiState, change: () -> Unit) {
        state = from
        compose.waitForIdle()
        assertTrue("$what: there before", !shown(text))
        // Drawn once, as on a phone: a row never drawn leaves nothing to fade.
        compose.onRoot().captureToImage()
        compose.mainClock.autoAdvance = false
        change()
        val seen = buildList {
            repeat(LEAVES_IN_FRAMES) {
                compose.mainClock.advanceTimeByFrame()
                if (shown(text)) add(compose.onRoot().captureToImage().toPixelMap())
            }
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertTrue("$what: ${seen.size}", seen.size >= LEAVES_IN_FRAMES - 2)
        val end = compose.onRoot().captureToImage().toPixelMap()
        val place = compose.onAllNodesWithText(text, useUnmergedTree = true).onFirst().fetchSemanticsNode().boundsInRoot.roundToIntRect()
        val below = with(compose.density) { 32.dp.roundToPx() }
        seen.forEachIndexed { frame, picture ->
            val other = (place.top until place.bottom + below).sumOf { y -> (0 until end.width).count { x -> picture[x, y] != end[x, y] } }
            assertEquals("$what: pixels not its own in frame $frame", 0, other)
        }
    }

    // WHAT DOES NOT MOVE

    /** A chip, the search and "All calls with": the list as asked for, at
     *  once, in either tab. */
    @Test fun narrowingMovesNothing() {
        showList(closed)
        val daniel = "Daniel Okafor"
        assertAtOnce("kept", frames({ state = closed.copy(recordingsNarrowing = RecordingsNarrowing(kept = true)) }) { top(daniel) })
        assertAtOnce("all", frames({ state = closed }) { top(daniel) })
        state = closed.copy(homeTab = HomeTab.CALLS)
        compose.waitForIdle()
        val number = "+44 7700 900461"
        assertAtOnce("calls", frames({ state = state.copy(callsNarrowing = CallsNarrowing(query = "7700")) }) { top(number) })
    }

    /** Opened with nothing read yet, then read: the rows are where they
     *  belong as soon as they are drawn. */
    @Test fun aListReadShowsAtOnce() {
        showList(closed.copy(recordings = emptyList(), listUnread = true))
        val places = frames({ state = closed }) { if (shown(THIRD)) top(THIRD) else null }
        assertEquals(places.toString(), 1, places.filterNotNull().toSet().size)
        assertTrue(places.toString(), places[2] != null)
    }

    /** The tab changed and changed back, a player open in each. */
    @Test fun aTabShownAgainMovesNothing() {
        showList(open)
        val here = top(SECOND)
        state = open.copy(homeTab = HomeTab.CALLS)
        compose.waitForIdle()
        val places = frames({ state = open }) { if (shown(SECOND)) top(SECOND) else null }
        assertEquals(setOf(here), places.filterNotNull().toSet())
    }

    /** Selecting changes no row's height, with no player open. */
    @Test fun selectingMovesNothing() {
        showList(closed)
        assertEquals(1, frames({ state = closed.copy(selecting = true) }) { top(THIRD) - top(SECOND) }.toSet().size)
    }

    private companion object {
        const val FRAME_MS = 16
        const val LEAVES_IN_FRAMES = 6
        const val FIRST = "Olivia Bennett"
        const val PHOTO = "OB"
        const val LENGTH = "4:12"

        /** At most, for these tests' screens: 440dpi's. */
        const val DP = 2.75f
        const val SECOND = "Marcus Chen"
        const val THIRD = "+44 7700 900461"
    }
}

/** The same on a phone with "Remove animations" on: everything at once. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-hdpi")
class RowMotionRemovedTest : ScreenTest(effects = Off) {

    private object Off : MotionDurationScale {
        override val scaleFactor = 0f
    }

    @Test fun thePlayerAndTheRowsAreThereAtOnce() {
        val closed = Fixtures.ready()
        var state by mutableStateOf(closed)
        val vm = viewModel(closed)
        show { AppScaffold(state, vm) }
        compose.mainClock.autoAdvance = false
        fun placesAfter(change: UiState, name: String): List<Float> {
            state = change
            return List(20) {
                compose.mainClock.advanceTimeByFrame()
                compose.onNodeWithText(name).fetchSemanticsNode().positionInRoot.y
            }
        }
        // Two frames: the change is drawn, and its move, no time long, is over.
        val opened = placesAfter(Fixtures.playing(playing = false), "Marcus Chen")
        assertEquals("opened: $opened", 1, opened.drop(2).toSet().size)
        val gone = placesAfter(closed.copy(recordings = closed.recordings.drop(1)), "Priya Raman")
        assertEquals("deleted: $gone", 1, gone.drop(2).toSet().size)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }
}
