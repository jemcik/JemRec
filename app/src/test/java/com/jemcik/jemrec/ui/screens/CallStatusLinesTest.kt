package com.jemcik.jemrec.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jemcik.jemrec.calls.CallHistory
import com.jemcik.jemrec.calls.CallHistory.Kind
import com.jemcik.jemrec.calls.CallHistory.Status
import com.jemcik.jemrec.text.SwitchedText
import com.jemcik.jemrec.text.TextFiles
import com.jemcik.jemrec.text.Words
import com.jemcik.jemrec.ui.CallRow
import com.jemcik.jemrec.ui.Day
import com.jemcik.jemrec.ui.theme.Look
import com.jemcik.jemrec.ui.theme.LookChoice
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

/** What became of a call, whatever it was, in every look and language: read
 *  to its end at 360 dp. The screen tests draw only the calls of the demo. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36], qualifiers = ScreenTest.PHONE)
class CallStatusLinesTest : ScreenTest() {
    /** Twelve minutes long, where the length is said before the words. */
    private fun call(status: Status, kind: Kind = Kind.INCOMING) =
        CallHistory.Call(at = Fixtures.NOW, seconds = 754, kind = kind, label = "Elena", number = null, status = status)

    private val calls = (Status.entries - Status.RECORDED - Status.NOT_CONNECTED).map(::call) +
        Kind.entries.map { call(Status.NOT_CONNECTED, it) }

    private fun check(look: Look, fontScale: Float) {
        show(fontScale, LookChoice(look)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                calls.forEach { CallRow(it, Day.TODAY) }
            }
        }
        val cut = (listOf(SwitchedText.Shown.English) + TextFiles.languages.map(SwitchedText.Shown::Translated)).flatMap { language ->
            switched!!.shown = language
            compose.waitForIdle()
            (cutOff().map { it.second } + if (Words.language in TextFiles.RIGHT_TO_LEFT) outOfOrder() else emptyList()).map { "$language: $it" }
        }
        assertTrue("$look at $fontScale, cut off:\n" + cut.joinToString("\n"), cut.isEmpty())
    }

    @Test fun memo() = check(Look.MEMO, 1f)

    @Test fun deck() = check(Look.DECK, 1f)

    @Test fun multitrack() = check(Look.MULTITRACK, 1f)

    @Test fun largeText() = check(Look.DECK, 2f)
}
