package com.jemcik.jemrec.ui.screens

import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import com.jemcik.jemrec.R
import com.jemcik.jemrec.setup.SetupStep
import com.jemcik.jemrec.text.dotted
import com.jemcik.jemrec.text.whole
import com.jemcik.jemrec.text.words
import com.jemcik.jemrec.ui.HomeTab
import com.jemcik.jemrec.ui.Screen
import com.jemcik.jemrec.ui.SegmentChase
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
import kotlin.math.abs

/**
 * A phone in Hebrew: the screen is mirrored, and what runs with time is not
 * (ui/LeftToRight.kt). Every screen is read in Hebrew besides, for the order
 * of its letters (ScreenTest.readInOtherLanguages, DrawnOrder).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36], qualifiers = "iw-rIL-${ScreenTest.PHONE}")
class RightToLeftTest : ScreenTest() {

    private fun middle(description: String) = compose.onNodeWithContentDescription(description, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center.x
    private val halfway get() = compose.activity.resources.displayMetrics.widthPixels / 2

    @Test fun theScreenIsMirrored() {
        showApp(viewModel(Fixtures.ready()))
        assertTrue("Settings' button is on the left", middle(words(R.string.home_open_settings)) < halfway)
        assertEquals(emptyList<String>(), outOfOrder())
    }

    /** Where the finger is, not where a mirrored line would have it. */
    private fun tapped(along: Float): Int {
        val vm = viewModel(Fixtures.playing(playing = false))
        showApp(vm)
        compose.onNodeWithContentDescription(words(R.string.row_position)).performTouchInput { click(Offset(width * along, centerY)) }
        compose.waitForIdle()
        return vm.state.value.positionMs
    }

    @Test fun aTapThreeQuartersAlongTheWaveform() = assertEquals(189_000f, tapped(0.75f).toFloat(), 3_000f)

    @Test fun aTapAQuarterAlongTheWaveform() = assertEquals(63_000f, tapped(0.25f).toFloat(), 3_000f)

    /** The slider there is before the waveform is worked out. */
    @Test fun aDragOnThePlainSlider() {
        val vm = viewModel(Fixtures.playing(positionMs = 0, playing = false, waveform = null))
        showApp(vm)
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performTouchInput {
            down(Offset(width * 0.05f, centerY))
            repeat(14) { moveBy(Offset(width * 0.05f, 0f)) }
            up()
        }
        compose.waitForIdle()
        // To three quarters of 4:12.
        assertEquals(189_000f, vm.state.value.positionMs.toFloat(), 20_000f)
    }

    /** What is played stands on the left of the head, in every look. */
    private fun playerIn(look: Look) {
        showApp(viewModel(Fixtures.playing(positionMs = 63_000, playing = false)), look = LookChoice(look))
        assertEquals(emptyList<String>(), outOfOrder())
        val wave = compose.onNodeWithContentDescription(words(R.string.row_position))
        val map = wave.captureToImage().toPixelMap()
        // The bars' colour in a stretch of it, by the most of its columns that
        // are not the ground's.
        val ground = map[0, 0]
        fun ink(from: Double, to: Double) = ((map.width * from).toInt() until (map.width * to).toInt()).map { map[it, map.height / 2] }
            .filter { it != ground }.groupingBy { it }.eachCount().maxBy { it.value }.key
        val played = ink(0.03, 0.2)
        assertTrue("played and not yet are as one", played != ink(0.4, 0.95))
        // A minute of four: the first quarter.
        assertEquals(0.125, wave.lit(played), 0.04)
    }

    @Test fun memosPlayer() = playerIn(Look.MEMO)

    @Test fun multitracksPlayer() = playerIn(Look.MULTITRACK)

    /** Deck's two clocks at the ends of its waveform: where it is on the left,
     *  what is left on the right, and in each the minutes before the seconds. */
    @Test fun decksPlayer() {
        playerIn(Look.DECK)
        assertTrue(middle("1:03") < halfway)
        assertTrue(middle("-3:09") > halfway)
        for ((clock, minutes, seconds) in listOf(Triple("1:03", "1", "03"), Triple("-3:09", "-3", "09"))) {
            val parts = compose.onNodeWithContentDescription(clock, useUnmergedTree = true).fetchSemanticsNode().children
            val at = parts.mapNotNull { p -> p.config.getOrNull(SemanticsProperties.Text)?.let { it.single().text to p.boundsInRoot.center.x } }.toMap()
            assertTrue("$clock: $at", at.getValue(minutes) < at.getValue(seconds))
        }
    }

    private fun typedInto(what: String, field: SemanticsNodeInteraction) {
        field.performTextInput(what)
        compose.waitForIdle()
        assertEquals(emptyList<String>(), outOfOrder())
        val node = field.fetchSemanticsNode()
        assertEquals("no mark is added: a copy would take it along", what, node.config[SemanticsProperties.EditableText].text)
        val laid = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(laid)
        val line = laid.single()
        assertEquals("it stands at the right", line.size.width.toFloat(), line.getLineRight(0), 1f)
        assertTrue("its first letter is at its left", line.getBoundingBox(0).left < line.getBoundingBox(what.lastIndex).left)
    }

    /** What is typed stands in its own order, and is kept without a mark. The
     *  other fields: TypedFieldsTest. */
    @Test fun aNumberLookedFor() {
        val vm = viewModel(Fixtures.ready())
        showApp(vm)
        compose.onNodeWithContentDescription(words(R.string.filter_say_search_recordings)).performClick()
        compose.waitForIdle()
        typedInto("+972 50", compose.onNode(hasSetTextAction()))
        assertEquals("+972 50", vm.state.value.recordingsNarrowing.query)
    }

    /** Two folders, one in Hebrew: the second after the first, from the left. */
    @Test fun aFolderInHebrew() {
        showApp(viewModel(Fixtures.ready().copy(screen = Screen.SETTINGS, folder = "הקלטות/2026")))
        val row = compose.onNode(SemanticsMatcher("the folder") { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { "2026" in it.text } }, useUnmergedTree = true)
        val laid = mutableListOf<TextLayoutResult>()
        row.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(laid)
        val text = laid.single().layoutInput.text.text
        fun at(part: String) = laid.single().getBoundingBox(text.indexOf(part)).center.x
        assertTrue(at("ת/") < at("2026"))
    }

    /** What setup said in Hebrew, and the English lines beside it. */
    @Test fun setupsLogIsReadLineByLine() {
        val said = words(R.string.phone_down_title)
        showApp(viewModel(Fixtures.ready().copy(step = SetupStep.NEEDS_PAIRING, log = "[16:02:11] $said\n\n[16:02:10] Recorder started.\n\n")))
        val card = compose.onNode(SemanticsMatcher("the log") { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { "16:02:11" in it.text } }, useUnmergedTree = true)
        val laid = mutableListOf<TextLayoutResult>()
        card.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(laid)
        val lines = laid.single()
        assertEquals(ResolvedTextDirection.Rtl, lines.getParagraphDirection(0))
        assertEquals(ResolvedTextDirection.Ltr, lines.getParagraphDirection(lines.layoutInput.text.text.indexOf("Recorder")))
    }

    /** Where, from 0 at the left to 1, the middle of what is lit is at. */
    private fun SemanticsNodeInteraction.lit(ink: Color): Double {
        val map = captureToImage().toPixelMap()
        val y = map.height / 2
        return (0 until map.width).filter { x -> map[x, y].let { abs(it.red - ink.red) + abs(it.green - ink.green) + abs(it.blue - ink.blue) < 0.1f } }
            .also { assertTrue("something is lit", it.isNotEmpty()) }.average() / map.width
    }

    @Test fun decksMovingBlockGoesFromLeftToRight() {
        compose.mainClock.autoAdvance = false
        show(look = LookChoice(Look.DECK)) { Column { Row(Modifier.testTag("chase")) { SegmentChase(Color.Black) } } }
        // Three quarters of its way of 1.3 s along, from the left.
        compose.mainClock.advanceTimeBy(1_000)
        assertTrue(compose.onNodeWithTag("chase").lit(Color.Black) > 0.55)
    }

    @Test fun setupsMovingBarGoesFromLeftToRight() {
        compose.mainClock.autoAdvance = false
        val state = Fixtures.ready().copy(step = SetupStep.NEEDS_PAIRING, busy = true)
        showApp(viewModel(state))
        compose.mainClock.advanceTimeBy(300)
        val bar = compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
        val map = bar.captureToImage().toPixelMap()
        val y = map.height / 2
        // Its head sets out from the left end, so that end is lit first.
        val ink = map[12, y]
        assertTrue("the left end is as the right", ink != map[map.width - 12, y])
        assertTrue(bar.lit(ink) < 0.25)
    }
}

/** A phone in Arabic, whose screens are mirrored, and which JemRec is not in:
 *  its English is laid out as English (JemRecTheme). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36], qualifiers = "ar-rEG-ldrtl-${ScreenTest.PHONE}")
class ArabicPhoneTest : ScreenTest() {
    @Test fun englishFromTheLeft() {
        assertEquals("the phone's own way", View.LAYOUT_DIRECTION_RTL, compose.activity.resources.configuration.layoutDirection)
        showApp(viewModel(Fixtures.ready()))
        val gear = compose.onNodeWithContentDescription("Settings", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("Settings' button is on the right", gear.center.x > compose.activity.resources.displayMetrics.widthPixels / 2)
        assertEquals(emptyList<String>(), outOfOrder())
    }
}

/** Hebrew and Arabic names in a language written from left to right: each whole,
 *  its letters from right to left, and the time after it (1.28). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36], qualifiers = ScreenTest.PHONE)
class HebrewNamesTest : ScreenTest() {
    private val names = listOf("דנה לוי", "أحمد خليل", "Dana דנה")
    private val state = Fixtures.playing(playing = false).let { s ->
        s.copy(
            recordings = s.recordings.mapIndexed { i, r -> if (i < names.size) r.copy(caller = names[i]) else r },
            calls = s.calls.mapIndexed { i, c -> if (i < names.size) c.copy(label = names[i]) else c },
        )
    }

    private fun readIn(look: Look, tab: HomeTab) {
        showApp(viewModel(state.copy(homeTab = tab)), look = LookChoice(look))
        for (name in names) assertTrue("$name is not on the screen", compose.onAllNodesWithText(whole(name), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertEquals(emptyList<String>(), outOfOrder())
    }

    // A name stands in a line of its own there, whole with or without marks:
    // these hold the rest of the row. The order beside a name is inALineOfText's.
    @Test fun recordings() = readIn(Look.MEMO, HomeTab.RECORDINGS)

    @Test fun calls() = readIn(Look.MEMO, HomeTab.CALLS)

    @Test fun decksCalls() = readIn(Look.DECK, HomeTab.CALLS)

    @Test fun multitracksRecordings() = readIn(Look.MULTITRACK, HomeTab.RECORDINGS)

    /** ...and in a line with more in it than the name. */
    @Test fun inALineOfText() {
        show {
            Column {
                for (name in names) {
                    Text(words(R.string.calls_message_title_from, name))
                    Text(dotted(listOf(name, "16:02", "4:12")))
                }
            }
        }
        assertEquals(emptyList<String>(), outOfOrder())
    }
}
