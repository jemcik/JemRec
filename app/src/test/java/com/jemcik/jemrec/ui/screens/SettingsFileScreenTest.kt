package com.jemcik.jemrec.ui.screens

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.jemcik.jemrec.R
import com.jemcik.jemrec.answering.AnsweringMachine
import com.jemcik.jemrec.calls.CallRules
import com.jemcik.jemrec.recordings.FileNames
import com.jemcik.jemrec.text.counted
import com.jemcik.jemrec.ui.AnswerUi
import com.jemcik.jemrec.ui.AppScaffold
import com.jemcik.jemrec.ui.ByHand
import com.jemcik.jemrec.ui.FakeAddressBook
import com.jemcik.jemrec.ui.FakeDocument
import com.jemcik.jemrec.ui.FilePerson
import com.jemcik.jemrec.ui.LeftByHand
import com.jemcik.jemrec.ui.MainViewModel
import com.jemcik.jemrec.ui.Screen
import com.jemcik.jemrec.ui.SettingsChange
import com.jemcik.jemrec.ui.SettingsFile
import com.jemcik.jemrec.ui.SettingsFileUi
import com.jemcik.jemrec.ui.SettingsPhone
import com.jemcik.jemrec.ui.SettingsSpot
import com.jemcik.jemrec.ui.UiState
import com.jemcik.jemrec.ui.exportSummary
import com.jemcik.jemrec.ui.leftToDo
import com.jemcik.jemrec.ui.theme.Look
import com.jemcik.jemrec.ui.theme.LookChoice
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

/** Export or import settings as drawn, and what its taps reach. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36], qualifiers = ScreenTest.PHONE)
class SettingsFileScreenTest : ScreenTest() {

    private val app get() = RuntimeEnvironment.getApplication()

    @After fun unasked() = SettingsPhone.messengers(null)

    private fun screen(
        file: SettingsFileUi = SettingsFileUi(),
        state: UiState = Fixtures.ready(),
        answer: AnswerUi = AnswerUi(),
        fontScale: Float = 1f,
        look: Look = Look.MEMO,
    ): MainViewModel {
        val shown = state.copy(screen = Screen.SETTINGS_FILE, settingsFile = file)
        val vm = viewModel(shown, answer)
        show(fontScale, LookChoice(look)) { AppScaffold(shown, vm) }
        return vm
    }

    private val asking = SettingsFileUi(
        asking = true,
        changes = listOf(
            SettingsChange("Whose calls to record", "Every call", "Only 2 contacts"),
            SettingsChange("Answering machine: Longest message", "1 minute", "2 minutes"),
            SettingsChange("Messenger calls", "Off", "WhatsApp, Viber (not on this phone yet)"),
            SettingsChange("Quality", "Standard", "High"),
            SettingsChange(
                "Auto-delete old recordings", "Never", "Older than 90 days",
                "Older ones here go to Recently deleted for 30 days. Kept ones stay",
            ),
        ),
        people = listOf(
            FilePerson("Olena Koval"),
            FilePerson("Taras Shevchuk", "The file also has +380441112233 and 2 more numbers for this person, not in this contact"),
            FilePerson("+380931234567", "Not in this phone's contacts, so calls with this number are not recorded"),
        ),
        peopleLine = "Calls with these contacts are recorded",
        notUsed = ONE_NOT_USED,
        left = LeftByHand(people = 3, missing = listOf("+380931234567")),
    )

    /** The import above, as the reading of the file made it. */
    override val given = listOf(
        "Answering machine: Longest message|Auto-delete old recordings|Calls with these contacts are recorded|Every call|High|Messenger calls|" +
            "Never|Off|Older than 90 days|Older ones here go to .*|Only 2 contacts|Quality|Standard|Whose calls to record|[12] minutes?|" +
            "WhatsApp, Viber \\(not on this phone yet\\)|Not in this phone's contacts, .*|The file also has .*|1 setting in the file .*",
        "CALLS WITH THESE CONTACTS ARE RECORDED", // Deck's and Multitrack's titles.
        "That is not a JemRec settings file|That file could not be read\\. Copy it to the phone and try again\\.",
    )

    private val imported = SettingsFileUi(
        imported = 12,
        left = LeftByHand(ByHand.entries.toSet(), nobodyChosen = false, people = 3, missing = listOf("+380931234567"), chosen = setOf("1", "2")),
    )

    /** The new phone after that import: nothing done by hand yet. */
    private val newPhone = Fixtures.ready().copy(automatic = false, voipNames = false, fileNames = FileNames.Format.DATE)

    @Test fun rows() {
        screen()
        snap("settings-file")
    }

    @Test fun asking() {
        screen(asking)
        snap("settings-file-import")
    }

    /** What a file would change is told in sentences, made as it was read:
     *  JemRec's language changed meanwhile, on Android's page for it, the
     *  question is let go rather than asked in the old one. Come back to in
     *  the same language it still stands. */
    @Test fun aQuestionInAnotherLanguageIsLetGo() {
        val vm = viewModel(Fixtures.ready().copy(screen = Screen.SETTINGS_FILE, settingsFile = asking), AnswerUi())
        vm.screenShown()
        assertEquals(asking, vm.state.value.settingsFile)
        RuntimeEnvironment.setQualifiers("+uk-rUA")
        vm.screenShown()
        assertFalse(vm.state.value.settingsFile.asking)
        assertEquals(emptyList<SettingsChange>(), vm.state.value.settingsFile.changes)
    }

    /** And an import done: how much is left to do by hand stays, being no
     *  sentence yet, and so do the lines on what was not used, as they were
     *  said: without them the screen would say that the phone has the file's
     *  settings already. */
    @Test fun whatIsLeftToDoOutlastsTheLanguage() {
        val vm = viewModel(
            Fixtures.ready().copy(
                screen = Screen.SETTINGS_FILE,
                settingsFile = imported.copy(notUsed = listOf("a line"), importProblem = "a problem"),
            ),
            AnswerUi(),
        )
        RuntimeEnvironment.setQualifiers("+uk-rUA")
        vm.screenShown()
        assertEquals(imported.copy(notUsed = listOf("a line")), vm.state.value.settingsFile)
    }

    @Config(qualifiers = "+h1500dp-night")
    @Test fun askingDeckDark() {
        screen(asking, look = Look.DECK)
        snap("settings-file-import-deck-dark")
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun askingMultitrack() {
        screen(asking, look = Look.MULTITRACK)
        snap("settings-file-import-multitrack")
    }

    @Config(qualifiers = "+h2600dp")
    @Test fun askingLargeText() {
        screen(asking, fontScale = 2f)
        snap("settings-file-import-large-text")
    }

    @Config(qualifiers = "+h1100dp")
    @Test fun imported() {
        screen(imported, newPhone)
        snap("settings-file-imported")
    }

    @Config(qualifiers = "+night")
    @Test fun refusedDark() {
        screen(SettingsFileUi(importProblem = "That is not a JemRec settings file"))
        snap("settings-file-refused-dark")
    }

    @Test fun waitingForTheContacts() {
        screen(
            SettingsFileUi(asking = true, needsContacts = true, left = LeftByHand(nobodyChosen = true, people = 2)),
            newPhone.copy(canReadContacts = false),
        )
        snap("settings-file-contacts")
        // With nothing else in the file, there is nothing to import yet.
        compose.onNodeWithText("Import").assertDoesNotExist()
    }

    /** "Already" only where all of the file was used: beside a line saying
     *  what was not, it was untrue (1.23's review). */
    @Test fun nothingChangedIsNotTheSameAsNothingToChange() {
        screen(SettingsFileUi(imported = 0, notUsed = ONE_NOT_USED))
        compose.onNodeWithText("Nothing was changed.").assertIsDisplayed()
    }

    /** Nor where somebody in the file is not among the contacts. */
    @Test fun somebodyMissingIsNotNothingToChange() {
        screen(SettingsFileUi(imported = 0, left = LeftByHand(people = 2, missing = listOf("+380931234567"))))
        compose.onNodeWithText("Nothing was changed.").assertIsDisplayed()
    }

    /** Contacts allowed on Android's own page, where its dialog no longer
     *  comes: the file's people are looked for as JemRec is back. */
    @Test fun contactsAllowedOnAndroidsPageAreSeen() {
        val contacts = android.Manifest.permission.READ_CONTACTS
        val phone = org.robolectric.Shadows.shadowOf(app)
        FakeDocument.install().file.writeText(
            """{"app":"JemRec","format":1,"settings":{"rules_contacts":"ONLY","rules_other_numbers":true,"rules_chosen":[["+380501234567"]]}}""",
        )
        FakeAddressBook.install().add(1, "Mum", "0501234567" to "+380501234567")
        phone.denyPermissions(contacts)
        val vm = viewModel(newPhone.copy(screen = Screen.SETTINGS_FILE, canReadContacts = false))
        show {
            val state by vm.state.collectAsState()
            AppScaffold(state, vm)
        }
        vm.settingsFile.open(FakeDocument.uri)
        awaitMain("asked for") { vm.state.value.settingsFile.needsContacts }
        compose.waitForIdle()
        compose.onNodeWithText("Allow your call log and contacts").assertIsDisplayed()
        phone.grantPermissions(contacts, android.Manifest.permission.READ_CALL_LOG)
        vm.refresh()
        awaitMain("the people looked for") {
            compose.waitForIdle()
            vm.state.value.settingsFile.let { !it.needsContacts && it.people.isNotEmpty() }
        }
        assertEquals(listOf(FilePerson("Mum")), vm.state.value.settingsFile.people)
    }

    @Test fun nothingToChangeSaysSo() {
        screen(SettingsFileUi(imported = 0))
        compose.onNodeWithText("Nothing to change: this phone has the file's settings already.").assertIsDisplayed()
    }

    /** Every row and button waits while a file is worked on. */
    @Test fun whileAFileIsWorkedOnNothingElseStarts() {
        screen(SettingsFileUi(working = true))
        compose.onNodeWithText("Export settings").assertIsNotEnabled()
        compose.onNodeWithText("Import settings").assertIsNotEnabled()
    }

    @Test fun whileAnImportRunsItsButtonsWait() {
        screen(asking.copy(working = true))
        compose.onNodeWithText("Import").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performScrollTo().assertIsNotEnabled()
    }

    @Test fun cancelPutsTheListAway() {
        val vm = screen(asking)
        compose.onNodeWithText("Cancel").performScrollTo().performClick()
        assertEquals(SettingsFileUi(), vm.state.value.settingsFile)
    }

    /** Each thing left to do opens where it is done. */
    @Config(qualifiers = "+h1100dp")
    @Test fun whatIsLeftOpensWhereItIsDone() {
        // A view model asks the phone about messenger calls as it is made.
        SettingsPhone.messengers(true)
        for ((title, reached) in listOf<Pair<String, (UiState) -> Boolean>>(
            "Turn on the answering machine" to { it.screen == Screen.ANSWERING_MACHINE },
            "Add 1 person missing from your contacts" to { it.screen == Screen.WHOSE_CALLS },
            "Turn on Show who called" to { it.screen == Screen.MESSENGER_CALLS },
            "Turn on Record button over calls" to { it.screen == Screen.SETTINGS && it.settingsSpot == SettingsSpot.RECORD_BUTTON },
            "Turn on Start without Wi-Fi" to { it.screen == Screen.SETTINGS && it.settingsSpot == SettingsSpot.START_WITHOUT_WIFI },
            "Phone calls in mono, if you need it" to { it.screen == Screen.SETTINGS && it.settingsSpot == SettingsSpot.MONO },
        )) {
            val vm = viewModel(newPhone.copy(screen = Screen.SETTINGS_FILE, settingsFile = imported), AnswerUi())
            assertEquals(title, leftToDo(imported.left, vm.state.value, AnswerUi()).count { it.title == title }, 1)
            open(vm)
            compose.onNodeWithText(title).performClick()
            assertTrue("$title: ${vm.state.value.screen} ${vm.state.value.settingsSpot}", reached(vm.state.value))
        }
    }

    private val shown = androidx.compose.runtime.mutableStateOf<MainViewModel?>(null)

    /** setContent once a test: the next view model goes into the same one. */
    private fun open(vm: MainViewModel) {
        val first = shown.value == null
        shown.value = vm
        if (first) {
            show {
                shown.value?.let {
                    val state by it.state.collectAsState()
                    AppScaffold(state, it)
                }
            }
        }
        compose.waitForIdle()
    }

    // The rows those lead to are brought into view: the last two far down
    // Settings, the first near its top, so from its end.

    @Test fun theRecordButtonComesIntoView() {
        val settings = newPhone.copy(screen = Screen.SETTINGS)
        val vm = viewModel(settings)
        var shown by mutableStateOf(settings)
        show { AppScaffold(shown, vm) }
        compose.onNodeWithText("Newest version").performScrollTo()
        compose.onNodeWithText("Record button over calls").assertIsNotDisplayed()
        shown = settings.copy(settingsSpot = SettingsSpot.RECORD_BUTTON)
        compose.waitForIdle()
        compose.onNodeWithText("Record button over calls").assertIsDisplayed()
    }

    @Test fun startWithoutWifiComesIntoView() {
        open(viewModel(newPhone.copy(screen = Screen.SETTINGS, settingsSpot = SettingsSpot.START_WITHOUT_WIFI)))
        compose.onNodeWithText("Start without Wi-Fi").assertIsDisplayed()
    }

    @Test fun monoComesIntoView() {
        open(viewModel(newPhone.copy(screen = Screen.SETTINGS, settingsSpot = SettingsSpot.MONO)))
        compose.onNodeWithText("Phone calls in mono").assertIsDisplayed()
    }

    /** A thing done, wherever it was, is off the list; with none left the
     *  way in says what the screen is for again. */
    @Test fun whatIsDoneGoesOffTheList() {
        val left = LeftByHand(ByHand.entries.toSet(), nobodyChosen = true, people = 2, missing = listOf("1", "2"))
        val before = leftToDo(left, newPhone, AnswerUi())
        assertEquals(before.toString(), 7, before.size)
        val done = newPhone.copy(
            usingDefaultFolder = false, callButton = true, voipNames = true, startWithoutWifi = true, monoCalls = true,
            ruleContacts = CallRules.Contacts.ONLY, ruleChosen = Fixtures.chosen("Ann", "Bob"),
        )
        assertEquals(emptyList<Any>(), leftToDo(left, done, AnswerUi(enabled = true)))
        // One at a time, each its own line.
        for (undo in listOf<(UiState) -> UiState>(
            { it.copy(usingDefaultFolder = true) }, { it.copy(callButton = false) }, { it.copy(voipNames = false) },
            { it.copy(startWithoutWifi = false) }, { it.copy(monoCalls = false) }, { it.copy(canReadContacts = false) },
        )) assertEquals(1, leftToDo(left, undo(done), AnswerUi(enabled = true)).size)
        assertEquals(1, leftToDo(left, done, AnswerUi()).size)
        // Not asked for where it would do nothing: the button without Ask
        // first, the names with no messenger recorded.
        assertFalse(leftToDo(left, newPhone.copy(automatic = true), AnswerUi()).any { "Record button" in it.title })
        assertFalse(leftToDo(left, newPhone.copy(voipEnabled = emptySet()), AnswerUi()).any { "who called" in it.title })
        // Nor before the messenger is here: its switch is not shown until then.
        assertFalse(leftToDo(left, newPhone.copy(voipInstalled = emptyList()), AnswerUi()).any { "who called" in it.title })
    }

    /** What waits for the call log and contacts is named, and only that. */
    @Test fun whatNeedsThePermissionsIsNamed() {
        fun said(state: UiState, answer: AnswerUi = AnswerUi(), left: LeftByHand = LeftByHand()) =
            leftToDo(left, state, answer).singleOrNull { it.title == "Allow your call log and contacts" }?.summary
        val refused = newPhone.copy(canReadCallLog = false, canReadContacts = false)
        val rules = refused.copy(ruleContacts = CallRules.Contacts.ONLY)
        val names = refused.copy(fileNames = FileNames.Format.DATE_AND_NUMBER)
        assertEquals(null, said(refused))
        assertEquals("Whose calls to record needs them", said(rules))
        assertEquals("File names need them", said(names))
        assertEquals("Whose calls to record and File names need them", said(rules.copy(fileNames = FileNames.Format.DATE_AND_NUMBER)))
        // A number in a name is the call log's: the contacts are not needed.
        assertEquals(null, said(names.copy(canReadCallLog = true)))
        val strangers = AnswerUi(strangersAtOnce = true)
        assertEquals("a machine that is off waits for nothing", null, said(refused, strangers))
        assertEquals("The answering machine needs them", said(refused, strangers.copy(enabled = true)))
        assertEquals("The answering machine needs them", said(refused, strangers, LeftByHand(setOf(ByHand.MACHINE))))
        assertEquals(
            "Whose calls to record, File names and the answering machine need them",
            said(rules.copy(fileNames = FileNames.Format.DATE_AND_NUMBER), strangers.copy(enabled = true)),
        )
    }

    /** Settings says how much of an import's list is left, for whoever left
     *  its screen, and nothing of it before one or after the last. */
    @Test fun settingsSaysHowMuchIsLeft() {
        val settings = newPhone.copy(screen = Screen.SETTINGS)
        val vm = viewModel(settings, AnswerUi())
        var shown by mutableStateOf(settings)
        show { AppScaffold(shown, vm) }
        fun row(file: SettingsFileUi): String {
            shown = settings.copy(settingsFile = file)
            compose.waitForIdle()
            return listOf("For a new phone, or after a reinstall", "1 thing left to do here", "2 things left to do here")
                .single { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }
        }
        val two = LeftByHand(setOf(ByHand.MACHINE, ByHand.MONO))
        assertEquals("For a new phone, or after a reinstall", row(SettingsFileUi()))
        assertEquals("For a new phone, or after a reinstall", row(SettingsFileUi(asking = true, left = two)))
        assertEquals("2 things left to do here", row(SettingsFileUi(imported = 3, left = two)))
        assertEquals("1 thing left to do here", row(SettingsFileUi(imported = 3, left = LeftByHand(setOf(ByHand.MONO)))))
        assertEquals("For a new phone, or after a reinstall", row(SettingsFileUi(imported = 3)))
    }

    /** Honor's names need Honor's folder, whatever folder is chosen. */
    @Test fun honorsNamesAskForHonorsFolder() {
        val honor = newPhone.copy(fileNames = FileNames.Format.HONOR, honorDialer = true, usingDefaultFolder = false)
        assertEquals(listOf("Choose ${FileNames.HONOR_FOLDER}"), leftToDo(LeftByHand(), honor, AnswerUi()).map { it.title })
        assertEquals(emptyList<Any>(), leftToDo(LeftByHand(), honor.copy(inHonorFolder = true), AnswerUi()))
    }

    /** What of other people the file will hold, before it is made. */
    @Test fun theExportSaysWhoseNumbersItHolds() {
        val rules = Fixtures.ready().copy(ruleContacts = CallRules.Contacts.ONLY, ruleChosen = Fixtures.chosen("Ann", "Bob"))
        assertTrue("with the phone numbers of the people chosen" in exportSummary(rules))
        val unread = rules.copy(canReadContacts = false)
        assertTrue("without anyone you chose" in exportSummary(unread))
        val nobody = rules.copy(ruleChosen = emptyList())
        assertTrue("nobody is chosen" in exportSummary(nobody))
        // The rules by nobody: whoever was chosen before stays on the list,
        // and with the contacts not allowed, there is nobody to leave out.
        val byNobody = listOf(CallRules.Contacts.ALL, CallRules.Contacts.NONE).flatMap { listOf(rules.copy(ruleContacts = it), unread.copy(ruleContacts = it)) }
        for (state in byNobody) assertTrue("is not set to chosen people" in exportSummary(state))

        // Each in the three lines a row has (ScreenTest.snap holds only what a picture shows to them).
        val states = listOf(rules, unread, nobody) + byNobody
        val shown = mutableStateOf(states.first())
        val vm = viewModel(states.first().copy(screen = Screen.SETTINGS_FILE), AnswerUi())
        show { AppScaffold(shown.value.copy(screen = Screen.SETTINGS_FILE), vm) }
        for (state in states) {
            shown.value = state
            compose.waitForIdle()
            val lines = summaryLines()
            assertTrue("not shown: ${exportSummary(state)}", lines.any { it.first == exportSummary(state) })
            assertEquals(emptyList<Any>(), lines.filter { it.second > 3 })
        }
    }

    /** The answering machine's choices in the import's list are in its own
     *  screen's words (SettingsFile): each is a choice in the dialog there. */
    @Test fun theAnsweringMachinesChoicesAreInItsScreensWords() {
        val words = mapOf(
            "With Do Not Disturb on" to listOf(true, false).map { words("answer_dnd_short") { AnsweringMachine.setDndShort(app, !it) } },
            "Numbers not in your contacts" to
                listOf(true, false).map { words("answer_strangers_at_once") { AnsweringMachine.setStrangersAtOnce(app, !it) } },
            "Answer after" to AnsweringMachine.DELAYS.map { s ->
                words("answer_delay_s", s) { AnsweringMachine.setDelay(app, AnsweringMachine.DELAYS.first { it != s }) }
            },
            "Longest message" to AnsweringMachine.LONGEST.map { s ->
                words("answer_longest_s", s) { AnsweringMachine.setLongest(app, if (s == 60) 30 else 60) }
            },
        )
        val vm = viewModel(Fixtures.ready().copy(screen = Screen.ANSWERING_MACHINE), AnswerUi(enabled = true, greetingSeconds = 5.0, callTracking = true))
        open(vm)
        for ((row, choices) in words) {
            assertEquals(choices.toString(), choices.size, choices.toSet().size)
            compose.onNodeWithText(row).performScrollTo().performClick()
            compose.waitForIdle()
            choices.forEach { choice ->
                assertTrue("$row: $choice", compose.onAllNodes(hasText(choice) and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty())
            }
            compose.onNodeWithText("Cancel").performClick()
            compose.waitForIdle()
        }
    }

    /** What the list says a setting becomes, from the other value [other]
     *  sets: a switch's opposite, or [value]. */
    private fun words(name: String, value: Any? = null, other: () -> Unit): String {
        other()
        val setting = SettingsFile.SETTINGS.single { it.name == name }
        val now = org.json.JSONObject().also { setting.writeTo(app, it) }.get(name)
        val outcome = setting.outcome(app, value ?: !(now as Boolean)) as SettingsFile.Outcome.Changes
        return outcome.change.to
    }
}

/** What the plan says of a setting it cannot use, in the language read now. */
private val ONE_NOT_USED = object : AbstractList<String>() {
    override val size = 1
    override fun get(index: Int) = counted(R.plurals.plan_not_used, 1)
}
