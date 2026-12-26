package com.jemcik.jemrec.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.text.TextLayoutResult
import com.jemcik.jemrec.R
import com.jemcik.jemrec.text.Dates
import com.jemcik.jemrec.text.SwitchedText
import com.jemcik.jemrec.text.TextFiles
import com.jemcik.jemrec.text.words
import com.jemcik.jemrec.ui.AnswerUi
import com.jemcik.jemrec.ui.AppScaffold
import com.jemcik.jemrec.ui.STEADY_LINE
import com.jemcik.jemrec.ui.Screen
import com.jemcik.jemrec.ui.SettingsBar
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
            wrong().distinct().map { "$language: $it" }
        }
        assertTrue(found.joinToString("\n", "\n"), found.isEmpty())
    }

    private fun titlesFit(look: Look) {
        assertTrue("the screens' titles read", titles.size > 5)
        show(look = LookChoice(look)) { Column { titles.forEach { SettingsBar(words(it), busy = false) {} } } }
        inEveryLanguage { cutOff().map { it.second } }
    }

    @Test fun memosTitles() = titlesFit(Look.MEMO)

    @Test fun decksTitles() = titlesFit(Look.DECK)

    @Test fun multitracksTitles() = titlesFit(Look.MULTITRACK)

    /** When a deleted recording goes for good, at the end of a line that is as
     *  long as it gets: a call of over an hour. */
    private fun trashFits(look: Look) {
        val long = Fixtures.trashed().map { it.copy(durationLabel = "1:12:05") }
        var shown by mutableStateOf(Fixtures.ready().copy(screen = Screen.TRASH, trashed = long))
        val vm = viewModel(shown)
        show(look = LookChoice(look)) { AppScaffold(shown, vm) }
        inEveryLanguage {
            // The day in the language, as a recording's is once it is read again.
            shown = shown.copy(trashed = long.map { it.copy(whenLabel = Dates.dayAndTime(OCTOBER)) })
            compose.waitForIdle()
            cutOff().map { it.second }
        }
    }

    @Test fun memosTrash() = trashFits(Look.MEMO)

    @Test fun decksTrash() = trashFits(Look.DECK)

    @Test fun multitracksTrash() = trashFits(Look.MULTITRACK)

    private fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }

    private fun SemanticsNode.wrapped(): String? = mutableListOf<TextLayoutResult>().also { laid ->
        config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(laid)
    }.firstOrNull()?.takeIf { it.lineCount > 1 }?.layoutInput?.text?.text

    private fun headerFits(look: Look) {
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
        show(look = LookChoice(look)) { AppScaffold(shown, if (nothingOn) none else vm) }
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
                    cutOff().map { "$name: cut off: ${it.second}" }
            }
        }
    }

    @Test fun memosHeader() = headerFits(Look.MEMO)

    @Test fun decksHeader() = headerFits(Look.DECK)

    @Test fun multitracksHeader() = headerFits(Look.MULTITRACK)

    private companion object {
        /** 21 October 2026, 13:02 UTC. */
        const val OCTOBER = 1_792_587_720_000L

        const val NOTHING_ON = "nothing on"
    }
}
