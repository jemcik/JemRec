package com.jemcik.jemrec.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.jemcik.jemrec.calls.CallRules.Contacts
import com.jemcik.jemrec.recorder.OffMode
import com.jemcik.jemrec.recordings.FileNames
import com.jemcik.jemrec.ui.AnswerUi
import com.jemcik.jemrec.ui.AppScaffold
import com.jemcik.jemrec.ui.Screen
import com.jemcik.jemrec.ui.SettingsSpot
import com.jemcik.jemrec.ui.UiState
import com.jemcik.jemrec.ui.theme.Look
import com.jemcik.jemrec.ui.theme.LookChoice
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

/**
 * Settings and the screens reached from it, as drawn, against the PNGs in
 * app/src/test/screenshots. Each state is one a person can be in: everything
 * allowed, a permission missing, a rule that keeps nothing, a phone too old
 * for messenger calls, text at twice the size.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36], qualifiers = ScreenTest.PHONE)
class SettingsScreenshots : ScreenTest() {
    private companion object {
        /** JemRec's own port number, as picked on one phone (StartWithoutWifi). */
        const val OWN_PORT = 62_817
    }


    private fun settings(state: UiState, fontScale: Float = 1f, look: LookChoice = LookChoice()) {
        val shown = state.copy(screen = state.screen.takeIf { it != Screen.HOME } ?: Screen.SETTINGS)
        show(fontScale, look) { AppScaffold(shown, viewModel(shown)) }
    }

    /** The background-stop warning's tap: Settings opened with "Survive a
     *  restart" brought into view - asked once the row is laid out (review
     *  round 10). */
    @Test fun theBackgroundTapBringsItsRowIntoView() {
        settings(Fixtures.ready().copy(autoStartLabel = "Auto-launch", settingsSpot = SettingsSpot.BACKGROUND))
        compose.waitForIdle()
        compose.onNodeWithText("Survive a restart").assertIsDisplayed()
    }

    /** Its control: opened plainly, the row is below the screen - so the
     *  test above can fail. */
    @Test fun withoutTheAskItsRowIsBelowTheScreen() {
        settings(Fixtures.ready().copy(autoStartLabel = "Auto-launch"))
        compose.onNodeWithText("Survive a restart").assertIsNotDisplayed()
    }

    // Settings > Theme: the home screen in the look picked, drawn by its own
    // parts, the looks and light or dark under it - each look once.

    @Test fun theme() {
        settings(Fixtures.ready().copy(screen = Screen.THEME))
        snap("theme")
    }

    @Config(qualifiers = "+night")
    @Test fun themeDeckDark() {
        // Deck chosen: the whole screen is Deck's, and so is the preview.
        val deck = LookChoice(Look.DECK)
        settings(Fixtures.ready().copy(screen = Screen.THEME), look = deck)
        snap("theme-deck-dark")
    }

    @Test fun themeMultitrack() {
        val multitrack = LookChoice(Look.MULTITRACK)
        settings(Fixtures.ready().copy(screen = Screen.THEME), look = multitrack)
        snap("theme-multitrack")
    }

    @Test fun themeLargeText() {
        settings(Fixtures.ready().copy(screen = Screen.THEME), fontScale = 2f)
        snap("theme-large-text")
    }

    // The rest of the app in the other looks: Material's own pieces in each
    // look's colours, as Settings will be drawn.

    @Config(qualifiers = "+h2900dp")
    @Test fun overviewDeck() {
        settings(Fixtures.ready(), look = LookChoice(Look.DECK))
        snap("settings-deck")
    }

    @Config(qualifiers = "+h2900dp-night")
    @Test fun overviewMultitrackDark() {
        settings(Fixtures.ready(), look = LookChoice(Look.MULTITRACK))
        snap("settings-multitrack-dark")
    }

    // Each look in light and dark: Deck dark (the user's own) and
    // Multitrack light, beside Memo's two above and the two over these.

    @Config(qualifiers = "+h2900dp-night")
    @Test fun overviewDeckDark() {
        settings(Fixtures.ready(), look = LookChoice(Look.DECK))
        snap("settings-deck-dark")
    }

    @Config(qualifiers = "+h2900dp")
    @Test fun overviewMultitrack() {
        settings(Fixtures.ready(), look = LookChoice(Look.MULTITRACK))
        snap("settings-multitrack")
    }

    // The whole overview, so the screen is taller than a phone's: 2900 dp
    // since 1.25's Language row; 2700 from 1.13, when Phone calls in mono
    // pushed Start fresh and About past 2400 (About was already cut there).
    @Config(qualifiers = "+h2900dp")
    @Test fun overview() {
        settings(Fixtures.ready())
        snap("settings")
    }

    @Config(qualifiers = "+h2900dp-night")
    @Test fun overviewDark() {
        settings(Fixtures.ready())
        snap("settings-dark")
    }

    @Test fun overviewLargeText() {
        settings(Fixtures.ready(), fontScale = 2f)
        snap("settings-large-text")
    }

    /** While the app checks, what the busy table takes at once - or only
     *  asks, its yes waiting its turn - stays live: Settings greyed some of
     *  these where home did not (reviews, 2026-11-18). */
    @Test fun whatIsTakenAtOnceStaysLiveWhileBusy() {
        settings(Fixtures.ready().copy(canReadCallLog = false, canReadContacts = false, busy = true))
        compose.onNodeWithText("Allow").assertIsEnabled()
        compose.onNodeWithText("Start fresh").performScrollTo().assertIsEnabled()
    }

    @Test fun whoseCallsStaysLiveWhileBusy() {
        settings(
            Fixtures.ready().copy(
                screen = Screen.WHOSE_CALLS,
                ruleContacts = Contacts.ALL_BUT,
                ruleChosen = Fixtures.chosen("Dr. Lena Vogel"),
                busy = true,
            ),
        )
        compose.onNodeWithText("Add a contact").assertIsEnabled()
        compose.onNodeWithContentDescription("Remove Dr. Lena Vogel").assertIsEnabled()
    }

    /** Recently deleted: Delete all for good only asks, and stays live;
     *  Restore all would be dropped, and is greyed. */
    @Test fun recentlyDeletedWhileBusy() {
        settings(Fixtures.ready().copy(screen = Screen.TRASH, trashed = Fixtures.trashed(), busy = true))
        compose.onNodeWithText("Delete all for good").assertIsEnabled()
        compose.onNodeWithText("Restore all").assertIsNotEnabled()
    }

    @Test fun overviewAsksForTheCallLog() {
        settings(Fixtures.ready().copy(canReadCallLog = false, canReadContacts = false))
        snap("settings-ask-call-log")
    }

    @Config(qualifiers = "+night")
    @Test fun whoseCallsAllButNobody() {
        // "Every call is recorded", and the hint to add someone - not "except
        // calls with 0 contacts".
        settings(Fixtures.ready().copy(screen = Screen.WHOSE_CALLS, ruleContacts = Contacts.ALL_BUT))
        snap("whose-calls-all-but-nobody-dark")
    }

    @Test fun whoseCallsAllButTwo() {
        settings(
            Fixtures.ready().copy(
                screen = Screen.WHOSE_CALLS,
                ruleContacts = Contacts.ALL_BUT,
                ruleChosen = Fixtures.chosen("Dr. Lena Vogel", "Sofia Marchetti"),
            ),
        )
        snap("whose-calls-all-but-two")
    }

    @Test fun whoseCallsKeepingNothing() {
        settings(Fixtures.ready().copy(screen = Screen.WHOSE_CALLS, ruleContacts = Contacts.NONE, ruleOtherNumbers = false))
        snap("whose-calls-nothing-kept")
    }

    /** In Ask first the rules are the answering machine's alone, and the
     *  screen says so; what would record nothing is no alarm there. */
    @Test fun whoseCallsInAskFirst() {
        settings(
            Fixtures.ready().copy(
                screen = Screen.WHOSE_CALLS,
                automatic = false,
                ruleContacts = Contacts.ONLY,
                ruleOtherNumbers = false,
            ),
        )
        snap("whose-calls-ask-first")
    }

    /** Phone calls off with no messenger on and no answering machine: the row
     *  is red, and the header's tap brings it into view. */
    @Test fun phoneCallsOffWithNothingLeftToRecord() {
        settings(Fixtures.ready().copy(phoneCalls = false, voipEnabled = emptySet(), settingsSpot = SettingsSpot.PHONE_CALLS))
        compose.onNodeWithText("No call will be recorded").assertIsDisplayed()
        snap("settings-phone-calls-off-nothing-left")
    }

    @Test fun phoneCallsOffWithMessengersOn() {
        settings(Fixtures.ready().copy(phoneCalls = false))
        compose.onNodeWithText("Not recorded. Messenger calls still are").assertIsDisplayed()
        snap("settings-phone-calls-off")
    }

    /** The messengers' own row keeps its plain mark: "only" is the header's. */
    @Test fun phoneCallsOffDeck() {
        settings(Fixtures.ready().copy(phoneCalls = false), look = LookChoice(Look.DECK))
        snap("settings-phone-calls-off-deck")
    }

    @Test fun phoneCallsOffMultitrack() {
        settings(Fixtures.ready().copy(phoneCalls = false), look = LookChoice(Look.MULTITRACK))
        snap("settings-phone-calls-off-multitrack")
    }

    @Test fun whoseCallsWithoutPermission() {
        settings(Fixtures.ready().copy(screen = Screen.WHOSE_CALLS, canReadContacts = false))
        snap("whose-calls-no-permission")
    }

    @Config(qualifiers = "+night")
    @Test fun whoseCallsLargeText() {
        // Four buttons on one line at twice the text size: the labels shrink
        // to fit rather than wrap.
        settings(
            Fixtures.ready().copy(
                screen = Screen.WHOSE_CALLS,
                ruleContacts = Contacts.ALL_BUT,
                ruleChosen = Fixtures.chosen("Dr. Lena Vogel"),
            ),
            fontScale = 2f,
        )
        snap("whose-calls-large-text-dark")
    }

    @Config(qualifiers = "+night")
    @Test fun messengerCalls() {
        settings(Fixtures.ready().copy(screen = Screen.MESSENGER_CALLS))
        snap("messenger-calls-dark")
    }

    /** Telegram from the Play Store and from telegram.org, both installed
     *  (issue #93): two rows, told apart. */
    @Test fun messengerCallsWithTwoTelegrams() {
        settings(
            Fixtures.ready().copy(
                screen = Screen.MESSENGER_CALLS,
                voipInstalled = com.jemcik.jemrec.calls.VoipApps.KNOWN.filter {
                    it.pkg in setOf("com.whatsapp", "org.telegram.messenger", "org.telegram.messenger.web")
                },
                voipEnabled = setOf("org.telegram.messenger.web"),
            ),
        )
        snap("messenger-calls-two-telegrams")
    }

    /** Apps whose code shows why a recording may fail (1.12): a line under
     *  each one's switch, and none under an app without one. */
    @Test fun messengerCallsWithReasons() {
        settings(
            Fixtures.ready().copy(
                screen = Screen.MESSENGER_CALLS,
                voipInstalled = com.jemcik.jemrec.calls.VoipApps.KNOWN.filter {
                    it.pkg in setOf(
                        "com.whatsapp", "com.imo.android.imoim", "com.imo.android.imoimlite",
                        "us.zoom.videomeetings", "com.tencent.mm",
                    )
                },
                voipEnabled = setOf("us.zoom.videomeetings"),
            ),
        )
        snap("messenger-calls-reasons")
    }

    /** The same at twice the text size: each line wraps under its own app. */
    @Test fun messengerCallsWithReasonsLargeText() {
        settings(
            Fixtures.ready().copy(
                screen = Screen.MESSENGER_CALLS,
                voipInstalled = com.jemcik.jemrec.calls.VoipApps.KNOWN.filter {
                    it.pkg in setOf("com.imo.android.imoim", "com.tencent.mm")
                },
            ),
            fontScale = 2f,
        )
        snap("messenger-calls-reasons-large-text")
    }

    // When JemRec is off (issue #37): three choices, each with the same two
    // lines so they read across - the user could not tell the second from the
    // third in an earlier draft. In each look, with JemRec off (a new choice
    // waits for the next off), and at twice the text size.

    @Test fun whenOff() {
        settings(Fixtures.ready().copy(screen = Screen.WHEN_OFF, offMode = OffMode.HIDE_DEVELOPER_OPTIONS))
        snap("when-off")
    }

    @Config(qualifiers = "+night")
    @Test fun whenOffDeckDark() {
        settings(
            Fixtures.ready().copy(screen = Screen.WHEN_OFF, offMode = OffMode.ALL_DEBUGGING_OFF),
            look = LookChoice(Look.DECK),
        )
        snap("when-off-deck-dark")
    }

    @Test fun whenOffMultitrack() {
        settings(Fixtures.ready().copy(screen = Screen.WHEN_OFF), look = LookChoice(Look.MULTITRACK))
        snap("when-off-multitrack")
    }

    // Taller than a phone: the footer's last line, which this one is for,
    // is below a phone's height since 1.5's line on Wireless debugging.
    @Config(qualifiers = "+h900dp")
    @Test fun whenOffWhileOff() {
        settings(
            Fixtures.ready().copy(
                screen = Screen.WHEN_OFF,
                enabled = false,
                offMode = OffMode.ALL_DEBUGGING_OFF,
                debuggingOff = true,
                // And the reminder switched off.
                offReminder = false,
            ),
        )
        snap("when-off-while-off")
    }

    // Start without Wi-Fi on, its port open: Turn all debugging off comes
    // back anywhere, and the footer no longer points to the switch.
    @Test fun whenOffWithStartWithoutWifi() {
        settings(
            Fixtures.ready().copy(
                screen = Screen.WHEN_OFF,
                offMode = OffMode.ALL_DEBUGGING_OFF,
                startWithoutWifi = true,
                portSet = true,
                portOurs = true,
                portNumber = OWN_PORT,
            ),
        )
        snap("when-off-start-without-wifi")
    }

    // Start without Wi-Fi off, and port 5555 open all the same - a computer's
    // `adb tcpip`, or Tasker's ADB Wifi: the switch's line names it, as When
    // JemRec is off does. The whole overview, for the Debugging group.
    @Config(qualifiers = "+h2900dp")
    @Test fun portOpenedElsewhere() {
        settings(Fixtures.ready().copy(startWithoutWifi = false, portSet = true, portOurs = false, portNumber = 5555))
        snap("settings-port-opened-elsewhere")
    }

    // 1.11: switched on, JemRec's own port open, by its number.
    @Config(qualifiers = "+h2900dp")
    @Test fun portOwnOpen() {
        settings(Fixtures.ready().copy(startWithoutWifi = true, portSet = true, portOurs = true, portNumber = OWN_PORT, ownPort = OWN_PORT))
        snap("settings-port-own-open")
    }

    // 1.11: switched on with Tasker's port open on its own number: used as it
    // is, and said whose it is.
    @Config(qualifiers = "+h2900dp")
    @Test fun portOtherUsed() {
        settings(Fixtures.ready().copy(startWithoutWifi = true, portSet = true, portOurs = false, portNumber = 6_000, ownPort = OWN_PORT))
        snap("settings-port-other-used")
    }

    // The two lines said in red (startWithoutWifiFailed), drawn nowhere else
    // and never seen on a phone: switched on and adbd would not open the
    // port, or switched off and it would not close JemRec's own.
    @Config(qualifiers = "+h2900dp")
    @Test fun portNotOpened() {
        settings(Fixtures.ready().copy(startWithoutWifi = true, portSet = false, portFailed = true, ownPort = OWN_PORT))
        snap("settings-port-not-opened")
    }

    @Config(qualifiers = "+h2900dp")
    @Test fun portNotClosed() {
        settings(
            Fixtures.ready().copy(startWithoutWifi = false, portSet = true, portOurs = true, portCloseFailed = true, portNumber = OWN_PORT),
        )
        snap("settings-port-not-closed")
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun whenOffLargeText() {
        settings(Fixtures.ready().copy(screen = Screen.WHEN_OFF, offMode = OffMode.ALL_DEBUGGING_OFF), fontScale = 2f)
        snap("when-off-large-text")
    }

    @Test fun messengerCallsBeforeAndroid14() {
        settings(Fixtures.ready().copy(screen = Screen.MESSENGER_CALLS, voipSupported = false))
        snap("messenger-calls-before-14")
    }

    @Test fun messengerCallsNoneInstalled() {
        settings(Fixtures.ready().copy(screen = Screen.MESSENGER_CALLS, voipInstalled = emptyList()))
        snap("messenger-calls-none-installed")
    }

    @Config(qualifiers = "+night")
    @Test fun diagnostics() {
        settings(
            Fixtures.ready().copy(
                screen = Screen.DIAGNOSTICS,
                log = "[17:46:08] PASS - a call would be recorded\n\n" +
                    "recorder:  answering on 127.0.0.1:28472\n" +
                    "codec:     opus\n" +
                    "mode:      automatic\n" +
                    "tracking:  on",
            ),
        )
        snap("diagnostics-dark")
    }

    @Test fun diagnosticsRecorderDown() {
        settings(Fixtures.ready().copy(screen = Screen.DIAGNOSTICS, daemonRunning = false))
        snap("diagnostics-recorder-down")
    }

    // In Multitrack's mono, wider than the phone's font: "Start recorder" was
    // on two lines in its button on the Honor (2026-10-23). One line now.
    @Test fun diagnosticsInMultitrack() {
        settings(Fixtures.ready().copy(screen = Screen.DIAGNOSTICS, daemonRunning = false), look = LookChoice(Look.MULTITRACK))
        snap("diagnostics-multitrack")
    }

    /** The answering machine's row at its longest - strangers at once, and
     *  not tested yet - within three lines, as every row's words. */
    @Test fun theAnsweringMachinesLongestWordsFit() {
        val shown = Fixtures.ready().copy(screen = Screen.SETTINGS)
        show { AppScaffold(shown, viewModel(shown, AnswerUi(enabled = true, greetingSeconds = 6.0, strangersAtOnce = true))) }
        val words = "After 20 seconds, callers you don't know at once - not tested on this phone yet"
        compose.onNodeWithText(words).performScrollTo()
        assertTrue(summaryLines().toString(), summaryLines().single { it.first == words }.second <= 3)
    }

    @Test fun fileNamesDialog() {
        // Honor's format chosen but the folder not yet: the dialog says so,
        // with the button that fixes it.
        settings(
            Fixtures.ready().copy(honorDialer = true, fileNames = FileNames.Format.HONOR, inHonorFolder = false),
        )
        compose.onNodeWithText("File names").performScrollTo().performClick()
        compose.waitForIdle()
        snapWithDialog("dialog-file-names")
    }

    @Test fun fileNamesDialogWithTheNumber() {
        // The number format's words under its choices: the longest of the
        // formats', and at twice the text size below.
        settings(Fixtures.ready().copy(fileNames = FileNames.Format.DATE_AND_NUMBER))
        compose.onNodeWithText("File names").performScrollTo().performClick()
        compose.waitForIdle()
        snapWithDialog("dialog-file-names-number")
    }

    // The dialog is a window of its own, which the scale settings() gives the
    // screen does not reach: the configuration's reaches both.
    @Config(qualifiers = "+night", fontScale = 2f)
    @Test fun fileNamesDialogWithTheNumberLargeText() {
        settings(Fixtures.ready().copy(fileNames = FileNames.Format.DATE_AND_NUMBER), fontScale = 2f)
        compose.onNodeWithText("File names").performScrollTo().performClick()
        compose.waitForIdle()
        snapWithDialog("dialog-file-names-number-large-text-dark")
    }

    // Recently deleted, with its Restore all and Delete all for good, and the
    // question Delete all for good asks first.
    @Test fun recentlyDeleted() {
        settings(Fixtures.ready().copy(screen = Screen.TRASH, trashed = Fixtures.trashed()))
        snap("trash")
    }

    @Test fun recentlyDeletedInDeck() {
        settings(Fixtures.ready().copy(screen = Screen.TRASH, trashed = Fixtures.trashed()), look = LookChoice(Look.DECK))
        snap("trash-deck")
    }

    @Test fun recentlyDeletedInMultitrack() {
        settings(Fixtures.ready().copy(screen = Screen.TRASH, trashed = Fixtures.trashed()), look = LookChoice(Look.MULTITRACK))
        snap("trash-multitrack")
    }

    @Test fun recentlyDeletedAsksFirst() {
        settings(Fixtures.ready().copy(screen = Screen.TRASH, trashed = Fixtures.trashed(), confirmingEmptyTrash = true))
        snapWithDialog("trash-delete-all")
    }

    @Test fun trackingOffAsksFirst() {
        // With the answering machine on, exact call tracking's switch asks
        // before it turns both off.
        val shown = Fixtures.ready().copy(screen = Screen.SETTINGS)
        show { AppScaffold(shown, viewModel(shown, AnswerUi(enabled = true, greetingSeconds = 6.0))) }
        compose.onNodeWithText("Exact call tracking").performScrollTo().performClick()
        compose.onNodeWithText("Turn off the answering machine too?").assertIsDisplayed()
        snapWithDialog("dialog-tracking-off")
    }

    // Two of Settings' dialogs nothing drew before the 1.0 restructuring.

    @Test fun startFreshDialog() {
        settings(Fixtures.ready().copy(confirmingReset = true))
        compose.onNodeWithText("Start fresh?").assertIsDisplayed()
        snapWithDialog("dialog-start-fresh")
    }

    /** Saving to, in the standard folder: Change, and no Use default. */
    @Test fun folderDialog() {
        settings(Fixtures.ready())
        compose.onNodeWithText("Saving to").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Change").assertIsDisplayed()
        snapWithDialog("dialog-folder")
    }

    /** ...and in a chosen folder JemRec can no longer reach (FolderAccess):
     *  said, with where recordings go meanwhile. */
    @Test fun folderDialogForALostFolder() {
        settings(Fixtures.ready().copy(folder = "Sounds/CallRecord", usingDefaultFolder = false, folderLost = true))
        compose.onNodeWithText("Saving to").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("can no longer reach it", substring = true).assertIsDisplayed()
        snapWithDialog("dialog-folder-lost")
    }

    /** ...and in a folder the user chose: Use default beside Cancel. */
    @Test fun folderDialogForAChosenFolder() {
        settings(Fixtures.ready().copy(folder = "Documents/Calls", usingDefaultFolder = false))
        compose.onNodeWithText("Saving to").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Use default").assertIsDisplayed()
        snapWithDialog("dialog-folder-chosen")
    }

    /** The four rates, each with its size an hour, the smallest saying what
     *  it gives up. */
    @Test fun qualityDialog() {
        settings(Fixtures.ready())
        compose.onNodeWithText("Quality").performScrollTo().performClick()
        compose.waitForIdle()
        snapWithDialog("dialog-quality")
    }

    /** Where recordings play: the three ways, each with what holding the
     *  phone to your ear does. */
    @Test fun playRecordingsDialog() {
        settings(Fixtures.ready())
        compose.onNodeWithText("Play recordings").performScrollTo().performClick()
        compose.waitForIdle()
        snapWithDialog("dialog-play-recordings")
    }

    @Config(qualifiers = "+night")
    @Test fun autoDeleteDialog() {
        settings(Fixtures.ready())
        compose.onNodeWithText("Auto-delete old recordings").performScrollTo().performClick()
        compose.waitForIdle()
        snapWithDialog("dialog-auto-delete-dark")
    }
}
