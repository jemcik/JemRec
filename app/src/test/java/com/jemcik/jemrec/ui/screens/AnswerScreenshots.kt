package com.jemcik.jemrec.ui.screens

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.jemcik.jemrec.answering.AnswerDiagnostics
import com.jemcik.jemrec.answering.Greeting
import com.jemcik.jemrec.ui.AnswerUi
import com.jemcik.jemrec.ui.AppScaffold
import com.jemcik.jemrec.ui.Screen
import com.jemcik.jemrec.ui.UiState
import com.jemcik.jemrec.ui.theme.Look
import com.jemcik.jemrec.ui.theme.LookChoice
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

/** The answering machine's screen, in the states a user meets it in. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36], qualifiers = ScreenTest.PHONE)
class AnswerScreenshots : ScreenTest() {

    /** Why a file was refused, as the state is given it. */
    override val given = listOf("That file could not be read\\. Copy it to the phone and try again\\.")

    private val passed = AnswerDiagnostics.StageOne(
        permissions = true, inCallMusic = true, screening = true, describe = "HONOR BKQ-N49 (SM8850) Android API 37",
    )

    private fun answering(
        answer: AnswerUi,
        fontScale: Float = 1f,
        look: LookChoice = LookChoice(),
        phone: UiState = Fixtures.ready(),
    ) {
        val state = phone.copy(screen = Screen.ANSWERING_MACHINE)
        val vm = viewModel(state, answer)
        show(fontScale, look) { AppScaffold(state, vm) }
    }

    private val ready = AnswerUi(
        enabled = true,
        stageOne = passed,
        greetingSeconds = 6.4,
        results = mapOf("2G" to AnswerDiagnostics.Verdict.WORKS),
        carrier = "off 0",
    )

    // Taller than a phone: the whole screen, test section and footer too.
    @Config(qualifiers = "+h2050dp")
    @Test fun readyAndOn() {
        answering(ready)
        snap("answering")
    }

    // In Deck and Multitrack: a screen drawn in Material's styles, so in each
    // look's type through its theme (typographyFor), as their own pieces are.
    @Config(qualifiers = "+h2050dp")
    @Test fun readyAndOnInDeck() {
        answering(ready, look = LookChoice(Look.DECK))
        snap("answering-deck")
    }

    @Config(qualifiers = "+h2050dp-night")
    @Test fun readyAndOnInMultitrackDark() {
        answering(ready, look = LookChoice(Look.MULTITRACK))
        snap("answering-multitrack-dark")
    }

    @Config(qualifiers = "+h2050dp-night")
    @Test fun dark() {
        answering(ready.copy(enabled = false))
        snap("answering-dark")
    }

    @Test fun noLimit() {
        answering(ready.copy(longest = com.jemcik.jemrec.answering.AnsweringMachine.NO_LIMIT))
        snap("answering-no-limit")
    }

    @Test fun pausedAfterAnEmergencyCall() {
        answering(ready.copy(pausedUntil = Fixtures.NOW + 20 * 60 * 60 * 1000L))
        snap("answering-paused")
    }

    /** After the update cleared the VoLTE test: the Test call row says why,
     *  under the result kept. */
    @Config(qualifiers = "+h2050dp")
    @Test fun aTestTheUpdateCleared() {
        answering(ready.copy(cleared = AnswerDiagnostics.Cleared.VOLTE))
        snap("answering-cleared")
    }

    @Test fun beforeTheChecks() {
        answering(AnswerUi())
        snap("answering-not-checked")
    }

    @Test fun notAvailableOnThisPhone() {
        answering(AnswerUi(stageOne = passed.copy(inCallMusic = false, screening = false)))
        snap("answering-not-available")
    }

    @Test fun recordingAGreeting() {
        answering(AnswerUi(stageOne = passed, recordingTake = true, takeListening = true, takeStartedAt = Fixtures.NOW))
        snap("answering-recording")
    }

    /** A file read, the old greeting still there to play. */
    @Test fun readingAFile() {
        val file = Any()
        Greeting.makeOfFile(file)
        try {
            answering(ready.copy(readingFile = true))
            compose.onNodeWithText("Reading the file...").performScrollTo()
            snap("answering-reading-file")
        } finally {
            Greeting.made(file)
        }
    }

    /** A file refused, and the beep off: the longest reason, in large text. */
    @Config(qualifiers = "+h2050dp")
    @Test fun aFileRefusedInLargeText() {
        answering(
            ready.copy(beep = false, greetingProblem = "That file could not be read. Copy it to the phone and try again."),
            fontScale = 2f,
        )
        compose.onNodeWithText("Beep after your greeting").performScrollTo()
        snap("answering-file-refused-large-text")
    }

    /** What to ask the caller of a test, with no beep to speak after. */
    @Test fun aTestWithoutTheBeep() {
        answering(ready.copy(beep = false))
        compose.onNodeWithText("Test call").performScrollTo()
        // With its number field up the screen never comes to rest: the clock
        // held, and the picture taken a second in.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Test call").performClick()
        compose.mainClock.advanceTimeBy(1_000)
        snapWithDialog("dialog-test-call-no-beep")
    }

    @Test fun didTheyHearIt() {
        answering(ready.copy(askHeard = "VoLTE"))
        snapWithDialog("answering-heard")
    }

    /** A test whose recording stopped (1.15): the Messages row, under the
     *  Test call row, names the switch to try. */
    @Config(qualifiers = "+h2050dp")
    @Test fun aTestWhoseRecordingStopped() {
        answering(
            ready.copy(
                results = mapOf("2G" to AnswerDiagnostics.Verdict.WORKS, "VoLTE" to AnswerDiagnostics.Verdict.INCONCLUSIVE),
                messages = mapOf(
                    "VoLTE" to AnswerDiagnostics.Messages(AnswerDiagnostics.MessageCheck.STOPPED, "stereo"),
                ),
            ),
        )
        snap("answering-messages-stopped")
    }

    @Config(qualifiers = "+h2050dp-night")
    @Test fun aTestWhoseRecordingStoppedInMultitrackDark() {
        answering(
            ready.copy(
                messages = mapOf("2G" to AnswerDiagnostics.Messages(AnswerDiagnostics.MessageCheck.STOPPED, "stereo")),
            ),
            look = LookChoice(Look.MULTITRACK),
        )
        snap("answering-messages-stopped-multitrack-dark")
    }

    /** The longest of its texts, in large text: taller, so the test
     *  section is in it. */
    @Config(qualifiers = "+h2700dp")
    @Test fun nothingFromTheCallerInLargeText() {
        answering(
            ready.copy(
                messages = mapOf("2G" to AnswerDiagnostics.Messages(AnswerDiagnostics.MessageCheck.NONE, "stereo")),
            ),
            fontScale = 2f,
        )
        snap("answering-messages-none-large-text")
    }

    /** Strangers answered at once (1.20): its row, and the switch that says
     *  what the machine does. */
    @Config(qualifiers = "+h2050dp")
    @Test fun strangersAtOnce() {
        answering(ready.copy(strangersAtOnce = true))
        snap("answering-strangers")
    }

    private val noCallLog = Fixtures.ready().copy(canReadCallLog = false)

    /** Chosen, and the call log not allowed: the row says what is missing.
     *  Its longest words, in large text. */
    @Config(qualifiers = "+h2050dp")
    @Test fun strangersWithNoCallLogInLargeText() {
        answering(ready.copy(strangersAtOnce = true), fontScale = 2f, phone = noCallLog)
        snap("answering-strangers-no-call-log-large-text")
    }

    /** Left out of what is recorded: the choice here changes nothing, nor
     *  would allowing anything, and the dialog says the first. */
    @Test fun strangersDialogWhereTheyAreLeftOut() =
        strangersDialog("dialog-strangers-left-out", noCallLog.copy(ruleOtherNumbers = false))

    private fun strangersDialog(name: String, phone: UiState = Fixtures.ready(), look: LookChoice = LookChoice(), fontScale: Float = 1f) {
        answering(ready.copy(strangersAtOnce = true), fontScale, look, phone)
        compose.onNodeWithText("Numbers not in your contacts").performScrollTo().performClick()
        compose.waitForIdle()
        snapWithDialog(name)
    }

    @Test fun strangersDialog() = strangersDialog("dialog-strangers")

    /** The call log not allowed: why, and the button that asks for it. */
    @Test fun strangersDialogWithNoCallLog() = strangersDialog("dialog-strangers-no-call-log", noCallLog)

    @Test fun strangersDialogWithNoCallLogInDeck() =
        strangersDialog("dialog-strangers-no-call-log-deck", noCallLog, LookChoice(Look.DECK))

    @Config(qualifiers = "+night")
    @Test fun strangersDialogWithNoCallLogInMultitrackDark() =
        strangersDialog("dialog-strangers-no-call-log-multitrack-dark", noCallLog, LookChoice(Look.MULTITRACK))

    // The configuration's scale, which reaches the dialog's own window.
    @Config(fontScale = 2f)
    @Test fun strangersDialogWithNoCallLogInLargeText() =
        strangersDialog("dialog-strangers-no-call-log-large-text", noCallLog, fontScale = 2f)

    @Config(qualifiers = "+h2050dp")
    @Test fun largeText() {
        answering(ready, fontScale = 2f)
        snap("answering-large-text")
    }
}
