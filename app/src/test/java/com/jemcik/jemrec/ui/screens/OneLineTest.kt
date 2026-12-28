package com.jemcik.jemrec.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.jemcik.jemrec.R
import com.jemcik.jemrec.text.Dates
import com.jemcik.jemrec.text.SwitchedText
import com.jemcik.jemrec.text.TextFiles
import com.jemcik.jemrec.text.Words
import com.jemcik.jemrec.text.counted
import com.jemcik.jemrec.text.words
import com.jemcik.jemrec.ui.AnswerUi
import com.jemcik.jemrec.ui.AppScaffold
import com.jemcik.jemrec.ui.Marked
import com.jemcik.jemrec.ui.Marks
import com.jemcik.jemrec.ui.RecorderStatus
import com.jemcik.jemrec.ui.STEADY_LINE
import com.jemcik.jemrec.ui.Screen
import com.jemcik.jemrec.ui.SettingsBar
import com.jemcik.jemrec.ui.SettingsMark
import com.jemcik.jemrec.ui.UiState
import com.jemcik.jemrec.ui.headerMark
import com.jemcik.jemrec.ui.theme.Look
import com.jemcik.jemrec.ui.theme.LookChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

/**
 * What has one line and no more, in every look and language at 360 dp: every
 * screen's title, and what the home header can say - and the trash's line,
 * which ends in what the screen is for. In 1.26 Deck cut the last
 * letter off the Spanish "Exportar o importar ajustes", and one note too long
 * for its line kept an empty one in every state of the header
 * (BehaviourTest.wasteNoRoom, which reads English).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36], qualifiers = ScreenTest.PHONE)
class OneLineTest : ScreenTest() {
    private val titles = TextFiles.english.texts.keys.filter { it.startsWith("title_") }
        .map { R.string::class.java.getField(it).getInt(null) }

    private fun inEveryLanguage(wrong: () -> List<String>) {
        val found = (listOf(SwitchedText.Shown.English) + TextFiles.languages.map(SwitchedText.Shown::Translated)).flatMap { language ->
            switched!!.shown = language
            compose.waitForIdle()
            (wrong() + if (Words.language in TextFiles.RIGHT_TO_LEFT) outOfOrder() else emptyList()).distinct().map { "$language: $it" }
        }
        assertTrue(found.joinToString("\n", "\n"), found.isEmpty())
    }

    private fun titlesFit(look: Look, wide: Float = 1f) {
        assertTrue("the screens' titles read", titles.size > 5)
        show(wide, LookChoice(look)) { Column { titles.forEach { SettingsBar(words(it), busy = false) {} } } }
        inEveryLanguage { cutOff().map { it.second } }
    }

    @Test fun memosTitles() = titlesFit(Look.MEMO)

    @Test @Config(qualifiers = SHARP) fun memosTitlesInAWiderFont() = titlesFit(Look.MEMO, WIDER)

    @Test fun decksTitles() = titlesFit(Look.DECK)

    @Test fun multitracksTitles() = titlesFit(Look.MULTITRACK)

    /** When a deleted recording goes for good, at the end of a line that is as
     *  long as it gets: a call of over an hour. */
    private fun trashFits(look: Look, wide: Float = 1f) {
        val long = Fixtures.trashed().map { it.copy(durationLabel = "1:12:05") }
        var shown by mutableStateOf(Fixtures.ready().copy(screen = Screen.TRASH, trashed = long))
        val vm = viewModel(shown)
        show(wide, LookChoice(look)) { AppScaffold(shown, vm) }
        inEveryLanguage {
            // The day in the language, as a recording's is once it is read again.
            shown = shown.copy(trashed = long.map { it.copy(whenLabel = Dates.dayAndTime(OCTOBER)) })
            compose.waitForIdle()
            cutOff().map { it.second }
        }
    }

    @Test fun memosTrash() = trashFits(Look.MEMO)

    @Test @Config(qualifiers = SHARP) fun memosTrashInAWiderFont() = trashFits(Look.MEMO, WIDER)

    @Test fun decksTrash() = trashFits(Look.DECK)

    @Test fun multitracksTrash() = trashFits(Look.MULTITRACK)

    private fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }

    private fun SemanticsNode.wrapped(): String? = mutableListOf<TextLayoutResult>().also { laid ->
        config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(laid)
    }.firstOrNull()?.takeIf { it.lineCount > 1 }?.layoutInput?.text?.text

    private fun headerFits(look: Look, wide: Float = 1f) {
        val ready = Fixtures.ready()
        val vm = viewModel(ready, AnswerUi(enabled = true))
        val states = mapOf(
            "automatic" to ready,
            "asks" to ready.copy(automatic = false),
            "messengers only" to ready.copy(phoneCalls = false),
            "asks, messengers only" to ready.copy(phoneCalls = false, automatic = false),
            "messages only" to ready.copy(phoneCalls = false, voipEnabled = emptySet()),
            "off" to ready.copy(enabled = false),
            "checking" to ready.copy(recorderUnread = true),
            "starting" to ready.copy(starting = true),
            "cannot" to ready.copy(daemonRunning = false),
            "cannot ask" to ready.copy(automatic = false, batteryRestricted = true, callTracking = false),
            NOTHING_ON to ready.copy(phoneCalls = false, voipEnabled = emptySet()),
        )
        // With no answering machine either: nothing is recorded at all.
        val none = viewModel(ready, AnswerUi(enabled = false))
        val english = mutableMapOf<String, List<Int>>()
        var shown by mutableStateOf(ready)
        var nothingOn by mutableStateOf(false)
        show(wide, LookChoice(look)) { AppScaffold(shown, if (nothingOn) none else vm) }
        inEveryLanguage {
            states.flatMap { (name, state) ->
                shown = state
                nothingOn = name == NOTHING_ON
                compose.waitForIdle()
                val lines = compose.onAllNodesWithTag(STEADY_LINE, useUnmergedTree = true).fetchSemanticsNodes()
                assertEquals(2, lines.size)
                val tall = lines.map { it.size.height }
                // English comes first. Letters of another kind are a little
                // taller; half as tall again is a second line of words or marks.
                val one = english.getOrPut(name) { tall }
                lines.flatMap { line -> line.all().mapNotNull { it.wrapped() } }.map { "$name: on two lines: $it" } +
                    // With phone calls off a mark says "only", and the marks
                    // may take a second line for it: nothing is lost, and the
                    // header is as tall in every state of the recorder.
                    tall.zip(one).filter { (here, there) -> here > there * 1.5 && state.phoneCalls }.map { (here, there) -> "$name: a line ${here}px tall, $there in English" } +
                    // The state's own word shrinks to fit, and only so far.
                    cutOff().map { "$name: cut off: ${it.second}" } +
                    if (Words.language in TextFiles.RIGHT_TO_LEFT) outOfOrder().map { "$name: $it" } else emptyList()
            }
        }
    }

    @Test fun memosHeader() = headerFits(Look.MEMO)

    @Test @Config(qualifiers = SHARP) fun memosHeaderInAWiderFont() = headerFits(Look.MEMO, WIDER)

    @Test fun decksHeader() = headerFits(Look.DECK)

    @Test fun multitracksHeader() = headerFits(Look.MULTITRACK)

    /**
     * The header's marks stand in Settings too, over a slot of 48 dp with 12
     * free on each side: one of 72 touches the row's name. "BORRA 90D", 70 in
     * Multitrack, did not look like a mark any more (es-settings-multitrack-dark,
     * 2026-12-25). Until 1.27 a test counted the letters; Hindi's have signs of
     * no width of their own.
     */
    private fun marksFitTheirSlot(look: Look) {
        val ages = listOf(0, 30, 90, 180, 365)
        show(look = LookChoice(look)) {
            Column {
                for (automatic in listOf(true, false)) for (days in ages) for (setting in Marked.entries) {
                    SettingsMark(headerMark(setting, Marks(automatic, answering = true, messengers = true, autoDeleteDays = days), RecorderStatus.READY))
                }
            }
        }
        inEveryLanguage {
            val drawn = compose.onAllNodes(SemanticsMatcher("a mark") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("mark-") == true }, useUnmergedTree = true).fetchSemanticsNodes()
            assertEquals(2 * ages.size * Marked.entries.size, drawn.size)
            drawn.map { it.config[SemanticsProperties.TestTag] to with(compose.density) { it.size.width.toDp().value } }
                .filter { (_, wide) -> wide > 66 }.map { (mark, wide) -> "$mark: $wide dp" }
        }
    }

    @Test fun decksMarksInSettings() = marksFitTheirSlot(Look.DECK)

    @Test fun multitracksMarksInSettings() = marksFitTheirSlot(Look.MULTITRACK)

    /**
     * A line that shrinks to fit keeps its last letter at every text size, as
     * a size it settles on may be a pixel too wide (oneLineAutoSize). A pixel
     * decides, so every size is tried, on the Honor's screen.
     */
    private fun keepsItsLastLetter(state: UiState, look: Look, text: () -> String) {
        val vm = viewModel(state)
        var scale by mutableFloatStateOf(1f)
        show(look = LookChoice(look)) {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, scale)) { AppScaffold(state, vm) }
        }
        for (percent in 100..220) {
            scale = percent / 100f
            inEveryLanguage {
                val shown = compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { it.all() }.mapNotNull { node ->
                    mutableListOf<TextLayoutResult>().also { node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(it) }.firstOrNull()
                }.filter { it.layoutInput.text.text.equals(text(), ignoreCase = true) }
                assertTrue("${text()} is on the screen", shown.isNotEmpty())
                shown.filter { it.isLineEllipsized(0) || it.getLineEnd(0) < it.layoutInput.text.length || it.getLineRight(0) > it.size.width + 1 }
                    .map { "at $percent%: ${it.layoutInput.text.text.take(it.getLineEnd(0, visibleEnd = true))} of ${it.layoutInput.text.text}" }
            }
        }
    }

    private fun tabKeepsItsLastLetter(look: Look) = keepsItsLastLetter(Fixtures.ready(), look) { words(R.string.home_tab_recordings) }

    @Test @Config(qualifiers = HONOR) fun memosTabKeepsItsLastLetter() = tabKeepsItsLastLetter(Look.MEMO)

    @Test @Config(qualifiers = HONOR) fun decksTabKeepsItsLastLetter() = tabKeepsItsLastLetter(Look.DECK)

    @Test @Config(qualifiers = HONOR) fun multitracksTabKeepsItsLastLetter() = tabKeepsItsLastLetter(Look.MULTITRACK)

    private fun selecting(count: Int) = Fixtures.ready().copy(selecting = true, selected = List(count) { "$it" }.toSet())

    @Test @Config(qualifiers = HONOR) fun selectingKeepsItsLastLetter() =
        keepsItsLastLetter(selecting(8), Look.MEMO) { counted(R.plurals.home_selected, 8) }

    /** As long as it gets. */
    @Test @Config(qualifiers = HONOR) fun selectingThousandsKeepsItsLastLetter() =
        keepsItsLastLetter(selecting(2345), Look.MEMO) { counted(R.plurals.home_selected, 2345) }

    @Test @Config(qualifiers = HONOR) fun selectingNoneYetKeepsItsLastLetter() =
        keepsItsLastLetter(selecting(0), Look.MEMO) { words(R.string.home_select_title) }

    private companion object {
        /**
         * Memo draws in the phone's own font, and a phone's may be wider than
         * the one here: Honor's is, by 6% on these lines and up to 10 (its own
         * font file against Roboto, 2026-12-27). By it four of them took two
         * lines - two in Ukrainian since 1.25, one in Portuguese since 1.26,
         * one in Indonesian - and the header kept an empty one in every state,
         * with every test here passing. At this size each of the four fails.
         */
        const val WIDER = 1.09f

        /** A phone's own density: at hdpi the letters' widths are rounded to
         *  whole pixels, by more than the lines are over. */
        const val SHARP = "+xxhdpi"

        /** The Honor Magic 8 Pro's screen: 1256 pixels across, 3.5 to a dp. */
        const val HONOR = "w359dp-h800dp-560dpi"

        /** 21 October 2026, 13:02 UTC. */
        const val OCTOBER = 1_792_587_720_000L

        const val NOTHING_ON = "nothing on"
    }
}
