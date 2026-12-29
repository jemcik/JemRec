package com.jemcik.jemrec.ui.screens

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.jemcik.jemrec.adb.AdbTransport
import com.jemcik.jemrec.setup.Setup
import com.jemcik.jemrec.setup.SetupStep
import com.jemcik.jemrec.system.AutoStart
import com.jemcik.jemrec.system.DeviceSkin
import com.jemcik.jemrec.system.GlobalSettings
import com.jemcik.jemrec.system.ShellGrant
import com.jemcik.jemrec.ui.AppScaffold
import com.jemcik.jemrec.ui.UiState
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

/**
 * Setup's cards, as drawn, against the PNGs in app/src/test/screenshots.
 *
 * The background-start card first, because the user found its first layout
 * unbalanced on the Honor (2026-10-25): a lone button over a full-width pair.
 * It is now one row of two equal buttons, as the debugging card before it -
 * so each picture here is also the check that nothing slides back.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36], qualifiers = ScreenTest.PHONE)
class SetupScreenshots : ScreenTest() {

    private fun backgroundCard(fontScale: Float = 1f) {
        // An Honor's App launch, as the setup check finds it (AutoStart.screen)
        // and the card names it.
        val honor = AutoStart.screenFor(
            "com.hihonor.systemmanager",
            "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        )
        val state = Fixtures.ready().copy(
            step = SetupStep.NEEDS_BACKGROUND_CHOICE,
            backgroundLabel = honor.label,
            backgroundInstruction = honor.instruction,
        )
        show(fontScale) { AppScaffold(state, viewModel(state)) }
        compose.onNodeWithText("Let JemRec keep running").assertIsDisplayed()
        // At twice the text size the card runs past the screen's foot, so
        // the buttons are scrolled to - and the picture then shows them.
        compose.onNodeWithText("Not now").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("App launch").performScrollTo().assertIsDisplayed()
        // Opening the screen is the answer; there is no separate "Done".
        check(compose.onAllNodes(androidx.compose.ui.test.hasText("Done")).fetchSemanticsNodes().isEmpty()) {
            "the card still has a Done button"
        }
    }

    @Test fun backgroundStep() {
        backgroundCard()
        snap("setup-background")
    }

    @Config(qualifiers = "+night")
    @Test fun backgroundStepDark() {
        backgroundCard()
        snap("setup-background-dark")
    }

    @Test fun backgroundStepAtTwiceTheTextSize() {
        backgroundCard(fontScale = 2f)
        snap("setup-background-2x")
    }

    /** An OPPO, OnePlus or realme phone's pairing card: the switch setup's
     *  grant needs is named before the grant, not after (issues #61, #64). */
    @Test fun pairingStepOnAOnePlus() {
        val state = Fixtures.ready().copy(
            step = SetupStep.NEEDS_PAIRING,
            usbDebugging = GlobalSettings.Reading.OFF,
            wirelessDebugging = GlobalSettings.Reading.OFF,
            systemOptimizationSwitch = true,
        )
        show { AppScaffold(state, viewModel(state)) }
        compose.onNodeWithText("Disable system optimization", substring = true).assertIsDisplayed()
        snap("setup-pairing-oneplus")
    }

    /** The grant refused, as #64's OnePlus refused it: its switch, and a way
     *  to Settings beside Try again. */
    private fun refusedCard(fontScale: Float = 1f) {
        val state = Fixtures.ready().copy(
            step = SetupStep.FINISHING,
            finishFailed = { ShellGrant.advice(ShellGrant.Outcome.REFUSED, DeviceSkin.OPLUS, monitoring = true) },
        )
        show(fontScale) { AppScaffold(state, viewModel(state)) }
        compose.onNodeWithText("Disable system optimization", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Try again").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Open settings").performScrollTo().assertIsDisplayed()
    }

    @Test fun grantRefusedOnAOnePlus() {
        refusedCard()
        snap("setup-refused-oneplus")
    }

    @Test fun grantRefusedAtTwiceTheTextSize() {
        refusedCard(fontScale = 2f)
        snap("setup-refused-oneplus-2x")
    }

    // Every other card setup has, as its state draws it: none was drawn
    // before the 1.0 restructuring, which splits SetupScreen's one function
    // into one per step - these show that it changes nothing.

    private fun step(state: UiState) = show { AppScaffold(state, viewModel(state)) }

    /** The first look, while the check that opens the app holds busy: the
     *  bar over the card as well as the card's own spinner. */
    @Test fun checkingStep() {
        step(Fixtures.ready().copy(step = SetupStep.CHECKING, busy = true))
        compose.onNodeWithText("Checking...").assertIsDisplayed()
        snap("setup-checking")
    }

    @Test fun permissionsStep() {
        step(Fixtures.ready().copy(step = SetupStep.NEEDS_PERMISSIONS))
        compose.onNodeWithText("Allow permissions").assertIsDisplayed()
        snap("setup-permissions")
    }

    @Test fun debuggingChoiceStep() {
        step(Fixtures.ready().copy(step = SetupStep.NEEDS_DEBUGGING_CHOICE))
        compose.onNodeWithText("Set up JemRec").assertIsDisplayed()
        compose.onNodeWithText("Hide it").performScrollTo().assertIsDisplayed()
        snap("setup-debugging-choice")
    }

    /** The same question for an install set up before it existed: not
     *  greeted as a setup. */
    @Test fun debuggingChoiceAfterSetup() {
        Setup.markComplete(RuntimeEnvironment.getApplication())
        step(Fixtures.ready().copy(step = SetupStep.NEEDS_DEBUGGING_CHOICE))
        compose.onNodeWithText("One question").assertIsDisplayed()
        snap("setup-debugging-choice-after-setup")
    }

    @Test fun keepPairedChoiceStep() {
        step(Fixtures.ready().copy(step = SetupStep.NEEDS_KEEP_PAIRED_CHOICE))
        compose.onNodeWithText("Keep it paired").performScrollTo().assertIsDisplayed()
        snap("setup-keep-paired")
    }

    /** The two answers side by side at twice the text size, as the
     *  debugging question's. */
    @Test fun keepPairedChoiceStepAtTwiceTheTextSize() {
        show(fontScale = 2f) {
            val state = Fixtures.ready().copy(step = SetupStep.NEEDS_KEEP_PAIRED_CHOICE)
            AppScaffold(state, viewModel(state))
        }
        compose.onNodeWithText("Keep it paired").performScrollTo().assertIsDisplayed()
        snap("setup-keep-paired-2x")
    }

    /** What was just done, under the step: the newest of the log, which has
     *  it first - the oldest was shown, and the third thing said was not. */
    @Test fun theNewestOfTheLogIsShown() {
        step(
            Fixtures.ready().copy(
                step = SetupStep.NEEDS_PAIRING,
                log = "[10:02:00] recorder started\n\n[10:01:00] could not finish setup: it did not answer\n\n[10:00:00] check your notifications\n\n",
            ),
        )
        compose.onNodeWithText("recorder started", substring = true)
            .assertTextEquals("[10:02:00] recorder started\n\n[10:01:00] could not finish setup: it did not answer")
    }

    /** Back on the pairing step for a lost pairing: why, with Android's
     *  timeout on. */
    @Test fun pairingLostStep() {
        step(Fixtures.ready().copy(step = SetupStep.NEEDS_PAIRING, pairingLost = true, wirelessDebugging = GlobalSettings.Reading.ON))
        snap("setup-pairing-lost")
    }

    /** On every phone the user may say they are on, and copy a report: no
     *  Android version tells which phones keep it from apps (#208). The
     *  card no longer reads whether this phone is known to. */
    @Test fun developerOptionsStep() {
        step(Fixtures.ready().copy(step = SetupStep.NEEDS_DEVELOPER_OPTIONS))
        compose.onNodeWithText("They are on already").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Copy a report").performScrollTo().assertIsDisplayed()
        snap("setup-developer-options")
    }

    // Finish connecting, in its three branches: a switch off, both on with
    // USB debugging hidden from the app, both on.

    @Test fun connectionStepWithASwitchOff() {
        step(Fixtures.ready().copy(step = SetupStep.NEEDS_CONNECTION, wirelessDebugging = GlobalSettings.Reading.OFF))
        compose.onNodeWithText("Open settings").performScrollTo().assertIsDisplayed()
        snap("setup-connection-switch-off")
    }

    @Test fun connectionStepWithUsbDebuggingHidden() {
        step(Fixtures.ready().copy(step = SetupStep.NEEDS_CONNECTION, usbDebugging = GlobalSettings.Reading.UNKNOWN))
        compose.onNodeWithText("Check that USB debugging is on", substring = true).assertIsDisplayed()
        snap("setup-connection-usb-unknown")
    }

    /** Android 17 QPR2 hides both switches, and nothing answered: they may be
     *  on, so the report is there to copy (review round 1, 1.29.2). */
    @Test fun connectionStepWithBothSwitchesHidden() {
        step(
            Fixtures.ready().copy(
                step = SetupStep.NEEDS_CONNECTION,
                usbDebugging = GlobalSettings.Reading.UNKNOWN,
                wirelessDebugging = GlobalSettings.Reading.UNKNOWN,
                connectOutcome = AdbTransport.ConnectOutcome.NOT_FOUND,
            ),
        )
        compose.onNodeWithText("Open settings").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Copy a report").performScrollTo().assertIsDisplayed()
        snap("setup-connection-both-unknown")
    }

    @Test fun connectionStepWithBothOn() {
        step(Fixtures.ready().copy(step = SetupStep.NEEDS_CONNECTION))
        compose.onNodeWithText("Both switches are on", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Copy a report").assertIsDisplayed()
        snap("setup-connection-both-on")
    }

    /** Nothing answered as Wireless debugging, the probe included (#140):
     *  switch it off and on, from Settings. */
    @Test fun connectionStepWhereNothingAnswers() {
        step(Fixtures.ready().copy(step = SetupStep.NEEDS_CONNECTION, connectOutcome = AdbTransport.ConnectOutcome.NOT_FOUND))
        compose.onNodeWithText("nothing on this phone answers", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Open settings").assertIsDisplayed()
        compose.onAllNodes(hasText("Try again")).assertCountEquals(0)
        snap("setup-connection-not-found")
    }

    /** Something answered as Wireless debugging, and no session on it
     *  showed itself as the phone's shell (1.14): the same remedy as
     *  nothing answering, said as it is. */
    @Test fun connectionStepWhereWhatAnswersIsNotShownToBeThePhones() {
        step(Fixtures.ready().copy(step = SetupStep.NEEDS_CONNECTION, connectOutcome = AdbTransport.ConnectOutcome.UNPROVED))
        compose.onNodeWithText("could not confirm it is this phone's own", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Open settings").assertIsDisplayed()
        compose.onNodeWithText("Copy a report").assertIsDisplayed()
        compose.onAllNodes(hasText("nothing on this phone answers", substring = true)).assertCountEquals(0)
        snap("setup-connection-unproved")
    }

    /** adbd answered, and turned JemRec's key away: pair again. */
    @Test fun connectionStepWhereThePairingIsTurnedAway() {
        step(Fixtures.ready().copy(step = SetupStep.NEEDS_CONNECTION, connectOutcome = AdbTransport.ConnectOutcome.REFUSED))
        compose.onNodeWithText("turns JemRec away", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Pair again").assertIsDisplayed()
        snap("setup-connection-refused")
    }

    /** The last step as it runs - inside the check, so busy - with nothing
     *  failed: a spinner, and nothing to do. */
    @Test fun finishingStep() {
        step(Fixtures.ready().copy(step = SetupStep.FINISHING, busy = true))
        compose.onNodeWithText("Almost done").assertIsDisplayed()
        compose.onAllNodes(hasText("Try again")).assertCountEquals(0)
        snap("setup-finishing")
    }

    /** Pairing with JemRec's notifications off: nowhere for the code to go,
     *  said before the steps, with the way to turn them on. */
    @Test fun pairingStepWithNotificationsBlocked() {
        step(Fixtures.ready().copy(step = SetupStep.NEEDS_PAIRING, pairingNotificationsBlocked = true))
        compose.onNodeWithText("Turn on notifications").assertIsDisplayed()
        snap("setup-pairing-notifications-blocked")
    }
}
