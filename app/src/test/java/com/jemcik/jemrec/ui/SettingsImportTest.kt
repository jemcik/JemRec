package com.jemcik.jemrec.ui

import android.Manifest
import android.content.ContentUris
import android.content.SharedPreferences
import android.provider.ContactsContract
import android.util.Log
import androidx.lifecycle.viewModelScope
import com.google.common.util.concurrent.SettableFuture
import com.jemcik.jemrec.DeepLink
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.answering.AnsweringMachine
import com.jemcik.jemrec.calls.AfterCall
import com.jemcik.jemrec.calls.CallRules
import com.jemcik.jemrec.calls.CallTracking
import com.jemcik.jemrec.calls.VoipApps
import com.jemcik.jemrec.capture.FakeRecorder
import com.jemcik.jemrec.capture.HeldWork
import com.jemcik.jemrec.capture.RecordingMode
import com.jemcik.jemrec.capture.TestPhone
import com.jemcik.jemrec.playback.BothEarsSetting
import com.jemcik.jemrec.playback.PlaySpeed
import com.jemcik.jemrec.playback.PlayThrough
import com.jemcik.jemrec.recorder.OffMode
import com.jemcik.jemrec.recorder.RecorderSwitch
import com.jemcik.jemrec.recorder.SettingsSync
import com.jemcik.jemrec.recordings.FakeStorage
import com.jemcik.jemrec.recordings.FileNames
import com.jemcik.jemrec.recordings.RecordingMarks
import com.jemcik.jemrec.recordings.RecordingQuality
import com.jemcik.jemrec.recordings.Retention
import com.jemcik.jemrec.ui.screens.awaitMain
import com.jemcik.jemrec.ui.screens.outlivingEnds
import com.jemcik.jemrec.ui.screens.settle
import com.jemcik.jemrec.ui.theme.LightDark
import com.jemcik.jemrec.ui.theme.Look
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowLog
import java.io.FileNotFoundException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Settings to a file and back through the app's own view model, as the
 * screen's taps reach it, with a recorder that answers: what is shown, what
 * is changed, what the recorder is told, and what is left to do.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class SettingsImportTest {

    private val app = RuntimeEnvironment.getApplication()
    private lateinit var work: HeldWork
    private lateinit var vm: MainViewModel
    private lateinit var document: FakeDocument
    private lateinit var book: FakeAddressBook
    private var recorder: FakeRecorder? = null

    @Before fun aPhone() {
        work = HeldWork(app)
        document = FakeDocument.install()
        book = FakeAddressBook.install()
        SettingsPhone.able(app)
        // One that answers: with none, each reading waits out its pings, 2.4 s.
        recorder = FakeRecorder(app)
        anotherPhone()
    }

    /** A fresh install, its view model new. */
    private fun anotherPhone() {
        if (::vm.isInitialized) stop()
        SettingsPhone.fresh(app)
        TestPhone.offWifi(app)
        RecorderSwitch.set(app, true)
        vm = MainViewModel(app, connectSession = { SettableFuture.create() })
        // What a screen reads as it opens.
        vm.refresh()
        settle(vm)
        vm.showScreen(Screen.SETTINGS_FILE)
        settle(vm)
    }

    private fun stop() {
        vm.viewModelScope.cancel()
        awaitMain("the view model's work to stop") { vm.viewModelScope.coroutineContext.job.isCompleted }
        outlivingEnds()
    }

    @After fun noPhone() {
        try {
            stop()
        } finally {
            recorder?.close()
            work.close()
            SettingsPhone.messengers(null)
            SettingsPhone.fresh(app)
        }
    }

    private val ui get() = vm.state.value.settingsFile

    private fun export() {
        vm.settingsFile.export(FakeDocument.uri)
        awaitMain("the export") { !ui.working }
    }

    private fun open() {
        vm.settingsFile.open(FakeDocument.uri)
        awaitMain("the file read") { !ui.working }
    }

    private fun import() {
        vm.settingsFile.import()
        awaitMain("the import") { !ui.working }
        settle(vm)
    }

    /** The file with [change] made to its settings. */
    private fun edit(change: (JSONObject) -> Unit) {
        val file = JSONObject(document.file.readText())
        change(file.getJSONObject("settings"))
        document.file.writeText(file.toString())
    }

    private fun settings() = JSONObject(SettingsFile.write(app, "x", ChosenPeople.numbers(app))).getJSONObject("settings").toString(2)

    private fun choose(vararg ids: Long) =
        ids.forEach { assertTrue(CallRules.add(app, ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, it))) }

    private fun chosen() = CallRules.chosen(app).map { it.name }

    /** Every setting otherwise than a fresh install has it, by the user's
     *  own switches. */
    private fun changeEverything() {
        vm.setAutomatic(false)
        vm.setPhoneCalls(false)
        vm.answer.setDelay(10)
        vm.answer.setDndShort(false)
        vm.answer.setStrangersAtOnce(true)
        vm.answer.setLongest(120)
        vm.answer.setBeep(false)
        vm.setVoipApp("com.whatsapp", true)
        vm.setVoipApp("com.viber.voip", true)
        vm.setCallTracking(false)
        vm.setLook(Look.DECK)
        vm.setLightDark(LightDark.DARK)
        vm.setPlayThrough(PlayThrough.EARPIECE)
        vm.setBothEars(false)
        vm.setPlaySpeed(PlaySpeed.FAST)
        vm.setSkipSilence(true)
        vm.setFileNames(FileNames.Format.HONOR)
        vm.setQuality(RecordingQuality.HIGH)
        settle(vm)
        vm.setAutoDelete(afterDays = 90)
        // Its dialog is greyed while the one before runs.
        settle(vm)
        vm.setAutoDelete(shorterThan = 5)
        vm.setAfterCallNotice(false)
        vm.setOffMode(OffMode.HIDE_DEVELOPER_OPTIONS)
        vm.setOffReminder(false)
        vm.setRuleContacts(CallRules.Contacts.ONLY)
        vm.setRuleOtherNumbers(false)
        settle(vm)
        outlivingEnds()
    }

    private fun mum(id: Long) = book.add(id, "Mum", "050 123 45 67" to "+380501234567")

    /**
     * The whole way: everything changed on one phone, exported, and a fresh
     * install that imports it holds the same, on its screens too, as one
     * where each switch was flipped by hand.
     */
    @Test fun whatWasOnTheOldPhoneIsOnTheNewOne() {
        mum(1)
        choose(1)
        val fresh = settings()
        changeEverything()
        val old = settings()
        // Each of them was changed, or the trip proves nothing for it.
        val before = JSONObject(fresh)
        for (name in SettingsFile.SETTINGS.map { it.name } + listOf("rules_contacts", "rules_other_numbers")) {
            assertFalse("$name was not changed", before.get(name).toString() == JSONObject(old).get(name).toString())
        }
        export()
        assertNull(ui.exportProblem)
        val byHand = vm.state.value

        anotherPhone()
        book.contacts.clear()
        mum(77)
        assertFalse(settings() == old)
        open()
        assertTrue("$ui", ui.asking)
        assertEquals(SettingsFile.SETTINGS.size + 1, ui.changes.size)
        assertEquals(emptyList<String>(), ui.notUsed)
        assertEquals("nothing before Import", fresh.replace("\"rules_chosen\": []", ""), settings().replace("\"rules_chosen\": []", ""))
        import()

        assertEquals(old, settings())
        assertEquals(SettingsFile.SETTINGS.size + 1, ui.imported)
        assertEquals(listOf("Mum"), chosen())
        val state = vm.state.value
        assertEquals(byHand.automatic, state.automatic)
        assertEquals(byHand.ruleContacts, state.ruleContacts)
        assertEquals(byHand.ruleOtherNumbers, state.ruleOtherNumbers)
        assertEquals(byHand.ruleChosen.map { it.name }, state.ruleChosen.map { it.name })
        assertEquals(byHand.voipEnabled, state.voipEnabled)
        assertEquals(byHand.callTracking, state.callTracking)
        assertEquals(byHand.playThrough, state.playThrough)
        assertEquals(byHand.bothEars, state.bothEars)
        assertEquals(byHand.playSpeed, state.playSpeed)
        assertEquals(byHand.skipSilence, state.skipSilence)
        assertEquals(byHand.fileNames, state.fileNames)
        assertEquals(byHand.quality, state.quality)
        assertEquals(byHand.autoDeleteAfterDays, state.autoDeleteAfterDays)
        assertEquals(byHand.autoDeleteShorterThan, state.autoDeleteShorterThan)
        assertEquals(byHand.afterCallNotice, state.afterCallNotice)
        assertEquals(byHand.offMode, state.offMode)
        assertEquals(byHand.offReminder, state.offReminder)
        assertEquals(120, vm.answer.state.value.longest)
        assertEquals(10, vm.answer.state.value.delay)
        assertEquals(false, vm.answer.state.value.beep)

        // And once more is nothing to change.
        open()
        assertFalse(ui.asking)
        assertEquals(0, ui.imported)
    }

    /** The recorder is told what an import changed, once, and nothing else:
     *  a messenger switched on in the preferences alone recorded nothing
     *  until a restart (CallVault's ee295d48). */
    @Test fun theRecorderIsToldOnceOfEachThingItHolds() {
        changeEverything()
        export()
        anotherPhone()
        mum(1)
        val before = SettingsSync.wanted(app)
        recorder!!.also {
            it.replies["W"] = "WATCH 1 since=1 watching=1 looper=ok mode=${before.mode} call=0 events=0 lastevent=0 " +
                "offhooks=0 lastoffhook=0 recording=0 voip=0 voiparmed=0 tracking=1 answer=0 greeting=0 voipapps= " +
                "quality=${before.quality} form=${before.form} answering=${before.answering} greetingbytes=0 greetingsum="
            it.replies["N"] = "ANSWER off"
        }
        open()
        val seen = recorder!!.heard.size
        import()
        val told = recorder!!.heard.drop(seen).filter { it.key in setOf("E", "V", "T", "Z", "f", "N", "GP", "GX") }
        assertEquals("$told", listOf("E", "V", "T", "Z", "N"), told.map { it.key })
        fun said(key: String) = told.single { it.key == key }.payload.let { if (it.size > 1) it.decodeToString() else "${it[0]}" }
        val now = SettingsSync.wanted(app)
        assertEquals("${now.mode}", said("E"))
        assertEquals("com.viber.voip,com.whatsapp", said("V"))
        assertEquals("0", said("T"))
        assertEquals(now.quality, said("Z"))
        assertEquals(now.answering, said("N"))
        assertFalse("will pick up the imported settings" in vm.state.value.log)
    }

    /** No recorder to tell: the next check does, and the log says so. */
    @Test fun withNoRecorderTheNextCheckTellsIt() {
        recorder!!.close()
        vm.setQuality(RecordingQuality.HIGH)
        settle(vm)
        export()
        anotherPhone()
        open()
        import()
        assertEquals(1, ui.imported)
        assertEquals(2, vm.state.value.log.split("will pick up the imported settings ${SettingsSync.NEXT_CHECK}").size)
    }

    /** What is changed here between the look and the Import is shown first,
     *  and the Import after that does what it says. */
    @Test fun aChangeMeanwhileIsShownBeforeAnythingIsDone() {
        vm.setQuality(RecordingQuality.HIGH)
        vm.setBothEars(false)
        settle(vm)
        export()
        anotherPhone()
        open()
        assertEquals(listOf("Both sides in both ears", "Quality"), ui.changes.map { it.title })
        BothEarsSetting.set(app, false)
        import()
        assertTrue(ui.asking)
        assertTrue(ui.lookedAgain)
        assertEquals(listOf("Quality"), ui.changes.map { it.title })
        assertEquals(RecordingQuality.STANDARD, vm.state.value.quality)
        import()
        assertEquals(1, ui.imported)
        assertEquals(RecordingQuality.HIGH, vm.state.value.quality)
    }

    @Test fun cancelAndLeavingChangeNothing() {
        changeEverything()
        export()
        anotherPhone()
        val here = settings()
        open()
        vm.settingsFile.cancel()
        assertEquals(SettingsFileUi(), ui)
        vm.settingsFile.import()
        settle(vm)
        open()
        vm.showScreen(Screen.SETTINGS_FILE)
        vm.back()
        assertEquals(SettingsFileUi(), ui)
        assertEquals(Screen.SETTINGS, vm.state.value.screen)
        assertEquals(here, settings())
    }

    // ---- the people ------------------------------------------------------------

    private fun onlyThese(others: Boolean = false, vararg people: List<String>) {
        export()
        edit {
            it.put("rules_contacts", "ONLY").put("rules_other_numbers", others)
                .put("rules_chosen", JSONArray(people.map { numbers -> JSONArray(numbers) }))
        }
    }

    /** The list becomes the file's: those not in it go, and each is said. */
    @Test fun thePeopleBecomeTheFilesAndEachIsNamed() {
        mum(1)
        book.add(2, "Neighbour", "0671234567" to "+380671234567")
        onlyThese(false, listOf("+380501234567"), listOf("+380931234567"))
        CallRules.setContacts(app, CallRules.Contacts.ONLY)
        choose(2)
        open()
        assertEquals(
            listOf(
                FilePerson("Mum"),
                FilePerson("+380931234567", "Not in this phone's contacts, so calls with this number are not recorded"),
                FilePerson("Neighbour", "Chosen on this phone, not in the file: taken off the list"),
            ),
            ui.people,
        )
        import()
        assertEquals(listOf("Mum"), chosen())
        assertEquals(CallRules.Contacts.ONLY, CallRules.contacts(app))
        assertFalse(CallRules.otherNumbers(app))
        // Still to do until there are as many as in the file.
        fun left() = leftToDo(ui.left, vm.state.value, vm.answer.state.value).map { it.title }
        assertEquals(listOf("Add 1 person missing from your contacts"), left())
        choose(2)
        vm.refresh()
        settle(vm)
        assertEquals(emptyList<String>(), left())
    }

    /** Someone found whose contact here is short of a number the file has for
     *  them: said beside the name, or their calls from it went the other way
     *  without a word. */
    @Test fun aNumberTheContactHereDoesNotHaveIsSaid() {
        mum(1)
        fun note(vararg more: String): String? {
            onlyThese(false, listOf("+380501234567", *more))
            open()
            return ui.people.single().also { assertEquals("Mum", it.name) }.note
        }
        assertEquals(null, note())
        assertEquals("The file also has +380441112233 for this person, not in this contact", note("+380441112233"))
        assertEquals("The file also has +380441112233 and 1 more number for this person, not in this contact", note("+380441112233", "+380442223344"))
        assertEquals(
            "The file also has +380441112233 and 2 more numbers for this person, not in this contact", note("+380441112233", "+380442223344", "579"),
        )
    }

    /** The words over the list and beside each are the rule's: those left
     *  out are not "recorded", and in Ask first it is the machine's list. */
    @Test fun theListSaysWhatTheRuleDoesWithThem() {
        mum(1)
        book.add(2, "Neighbour", "0671234567" to "+380671234567")
        onlyThese(true, listOf("+380501234567"), listOf("+380931234567"))
        open()
        assertEquals("Calls with these contacts are recorded", ui.peopleLine)
        edit { it.put("rules_contacts", "ALL_BUT") }
        open()
        assertEquals("Calls with these contacts are not recorded", ui.peopleLine)
        assertEquals("Every call" to "Everyone but 1 contact", ui.changes.single().let { it.from to it.to })
        assertNull(ui.changes.single().note)
        edit { it.put("recording_mode", "ON_DEMAND") }
        open()
        assertEquals("The answering machine should not answer these contacts", ui.peopleLine)
        assertEquals("Not in this phone's contacts, so the answering machine answers this number", ui.people[1].note)
        assertNotNull(ui.changes.first().note)
        // Phone calls off, the same, and that is the reason said.
        edit { it.put("record_phone_calls", false) }
        open()
        assertEquals("The answering machine should not answer these contacts", ui.peopleLine)
        assertEquals(
            "Decides only whom the answering machine answers, while phone calls are not recorded",
            ui.changes.single { it.title == "Whose calls to record" }.note,
        )
        edit { it.put("record_phone_calls", true) }
        // As many people, others than here.
        CallRules.setContacts(app, CallRules.Contacts.ALL_BUT)
        choose(2)
        open()
        assertEquals("Everyone but 1 contact, not the same ones", ui.changes.first().to)
    }

    /** Rules that record nothing are said in red; in Ask first it is only the
     *  machine that answers nobody. */
    @Test fun rulesThatRecordNothingAreAnAlarm() {
        export()
        edit { it.put("rules_contacts", "NONE").put("rules_other_numbers", false) }
        open()
        assertTrue(ui.changes.single().alarm)
        assertEquals("No call will be recorded", ui.changes.single().to)
        edit { it.put("recording_mode", "ON_DEMAND") }
        open()
        assertFalse(ui.changes.first().alarm)
        assertEquals("Nobody", ui.changes.first().to)
    }

    /** The contacts taken back since: what is chosen here is still said as
     *  chosen, not as no one's calls recorded. */
    @Test fun withoutTheContactsTheRulesHereAreStillKnown() {
        mum(1)
        export()
        CallRules.setContacts(app, CallRules.Contacts.ONLY)
        choose(1)
        shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS)
        open()
        assertEquals("1 contact, and numbers not in your contacts" to "Every call", ui.changes.single().let { it.from to it.to })
        import()
        assertEquals(CallRules.Contacts.ALL, CallRules.contacts(app))
    }

    /** A number in no contact is one of the other numbers, and is said to be
     *  recorded where those are. */
    @Test fun whoIsNotInTheContactsFollowsTheOtherNumbers() {
        mum(1)
        onlyThese(true, listOf("+380501234567"), listOf("+380931234567"))
        open()
        assertEquals("Not in this phone's contacts, so calls with this number are recorded", ui.people[1].note)
    }

    /** "Only these people" with nobody in it records no contact at all: the
     *  rules stay as they were here when nobody is found. */
    @Test fun rulesThatNameNobodyHereStayAsTheyWere() {
        for ((people, why) in listOf(
            listOf(listOf("+380931234567")) to "the person in the file is not in your contacts",
            listOf(listOf("+380931234567"), listOf("103")) to "none of the people in the file are in your contacts",
            emptyList<List<String>>() to "the file has nobody JemRec can look for",
        )) {
            onlyThese(false, *people.toTypedArray())
            open()
            assertEquals(listOf("Whose calls to record stays as it was here: $why"), ui.notUsed)
            assertFalse("nothing to ask about", ui.asking)
            assertEquals(CallRules.Contacts.ALL, CallRules.contacts(app))
            assertTrue(CallRules.otherNumbers(app))
            assertTrue(ui.left.nobodyChosen)
            assertTrue(leftToDo(ui.left, vm.state.value, vm.answer.state.value).any { it.place == LeftToDo.Place.WHOSE_CALLS })
        }
    }

    /** This phone with people of its own, and none of the file's found: said,
     *  and still to do. "Nothing to change" was all it said (1.23's review). */
    @Test fun theFilesPeopleNotFoundAreNotTakenForThisPhones() {
        mum(1)
        book.add(2, "Neighbour", "0671234567" to "+380671234567")
        book.add(3, "Aunt", "0661234567" to "+380661234567")
        CallRules.setContacts(app, CallRules.Contacts.ONLY)
        choose(1, 2, 3)
        vm.refresh()
        settle(vm)
        onlyThese(true, listOf("+380931234567"), listOf("+380931234568"))
        open()
        assertEquals(0, ui.imported)
        assertEquals(CallRules.chosen(app).map { it.key }.toSet(), ui.left.chosen)
        assertEquals(listOf("Whose calls to record stays as it was here: none of the people in the file are in your contacts"), ui.notUsed)
        fun left() = leftToDo(ui.left, vm.state.value, vm.answer.state.value).map { it.title }
        assertEquals(listOf("Add 2 people missing from your contacts"), left())
        assertEquals(3, chosen().size)
    }

    /** The chosen here given up for the file's missing ones, as many or not:
     *  the missing are in, and the line goes. */
    @Test fun theMissingAreInWhoeverElseWent() {
        for (id in 1L..3L) book.add(id, "Here $id", "066123456$id" to "+38066123456$id")
        CallRules.setContacts(app, CallRules.Contacts.ONLY)
        choose(1, 2, 3)
        vm.refresh()
        settle(vm)
        onlyThese(true, listOf("+380931234567"), listOf("+380931234568"))
        open()
        fun left() = leftToDo(ui.left, vm.state.value, vm.answer.state.value).map { it.title }
        CallRules.chosen(app).forEach { CallRules.remove(app, it.key) }
        book.add(8, "New", "0931234567" to "+380931234567")
        book.add(9, "New too", "0931234568" to "+380931234568")
        choose(8)
        vm.refresh()
        settle(vm)
        assertEquals("one of two", listOf("Add 2 people missing from your contacts"), left())
        choose(9)
        vm.refresh()
        settle(vm)
        assertEquals(emptyList<String>(), left())
    }

    /** All but two who share their one number, imported where it was made:
     *  nothing changes, and their calls stay left out. */
    @Test fun twoWhoShareANumberStayTwo() {
        val shared = "0441112233" to "+380441112233"
        book.add(1, "Office", shared)
        book.add(2, "Office again", shared)
        CallRules.setContacts(app, CallRules.Contacts.ALL_BUT)
        choose(1, 2)
        export()
        open()
        assertEquals(0, ui.imported)
        assertEquals(emptyList<String>(), ui.notUsed)
        assertEquals(2, chosen().size)
    }

    /** The failed row is on a screen the user has left. */
    @Test fun aSaveThatFailsWithTheScreenLeftIsToldThere() {
        val gate = CountDownLatch(1)
        document.opening = { gate.await(20, TimeUnit.SECONDS); throw FileNotFoundException("no room") }
        vm.settingsFile.export(FakeDocument.uri)
        vm.back()
        gate.countDown()
        awaitMain("the export") { !ui.working }
        assertTrue(vm.state.value.log, "The settings file could not be saved" in vm.state.value.log)
    }

    /** The screen left while its file is read: the question does not wait
     *  there unasked. */
    @Test fun aFileReadWithTheScreenLeftIsLetGo() {
        changeEverything()
        export()
        anotherPhone()
        val gate = CountDownLatch(1)
        document.opening = { gate.await(20, TimeUnit.SECONDS) }
        vm.settingsFile.open(FakeDocument.uri)
        vm.back()
        gate.countDown()
        awaitMain("the file read") { !ui.working }
        settle(vm)
        assertEquals(SettingsFileUi(), ui)
    }

    /** The same with the contacts allowed there, and the screen left while
     *  the people are looked for. */
    @Test fun aLookAtThePeopleWithTheScreenLeftIsLetGo() {
        mum(1)
        onlyThese(false, listOf("+380501234567"))
        shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS)
        open()
        assertTrue(ui.asking && ui.needsContacts)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        val gate = CountDownLatch(1)
        book.asked = { gate.await(20, TimeUnit.SECONDS) }
        vm.settingsFile.permissionsAnswered()
        vm.back()
        gate.countDown()
        awaitMain("the people looked for") { !ui.working }
        settle(vm)
        assertEquals(SettingsFileUi(), ui)
    }

    /** Import tapped, the screen left, and something changed here since the
     *  look: nothing is imported, and it is told where the user is. */
    @Test fun anImportThatAsksAgainWithTheScreenLeftIsToldThere() {
        mum(1)
        vm.setQuality(RecordingQuality.HIGH)
        settle(vm)
        onlyThese(false, listOf("+380501234567"))
        vm.setQuality(RecordingQuality.STANDARD)
        settle(vm)
        open()
        BothEarsSetting.set(app, false)
        val gate = CountDownLatch(1)
        book.asked = { gate.await(20, TimeUnit.SECONDS) }
        vm.settingsFile.import()
        vm.back()
        gate.countDown()
        awaitMain("the import") { !ui.working }
        settle(vm)
        assertTrue(ui.asking && ui.lookedAgain)
        assertTrue(vm.state.value.log, "The settings are not imported yet" in vm.state.value.log)
        assertEquals(CallRules.Contacts.ALL, CallRules.contacts(app))
    }

    /** Two in the file who are one contact here, and one missing: done once
     *  that one is added, not at as many as the file has. */
    @Test fun theMissingAreDoneOnceTheyAreAdded() {
        book.add(1, "Mum", "0501234567" to "+380501234567", "0441112233" to "+380441112233")
        book.add(2, "Neighbour", "0671234567" to "+380671234567")
        onlyThese(false, listOf("+380501234567"), listOf("+380441112233"), listOf("+380931234567"))
        open()
        import()
        fun left() = leftToDo(ui.left, vm.state.value, vm.answer.state.value).map { it.title }
        assertEquals(listOf("Add 1 person missing from your contacts"), left())
        choose(2)
        vm.refresh()
        settle(vm)
        assertEquals(emptyList<String>(), left())
    }

    /** An old phone whose contacts JemRec could not read: the file says how
     *  many people there were, and so does the new one. */
    @Test fun peopleTheOldPhoneCouldNotReadAreSaidHere() {
        mum(1)
        CallRules.setContacts(app, CallRules.Contacts.ONLY)
        choose(1)
        shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS)
        export()
        anotherPhone()
        open()
        assertEquals(
            listOf("Whose calls to record stays as it was here: JemRec could not read the contacts when it made the file, so the person chosen then is not in it"),
            ui.notUsed,
        )
        assertEquals(CallRules.Contacts.ALL, CallRules.contacts(app))
    }

    /** A link from a notification lets the question go, as it does the
     *  others: it would be there unasked at the next visit. */
    @Test fun aLinkLetsTheQuestionGo() {
        changeEverything()
        export()
        anotherPhone()
        open()
        assertTrue(ui.asking)
        vm.open(DeepLink.Link(DeepLink.Kind.SETTINGS, null))
        assertEquals(SettingsFileUi(), ui)
    }

    /** The contacts not allowed: asked for with the file open, and looked at
     *  once they are; refused, the rest is imported without them. */
    @Test fun thePeopleWaitForTheContactsToBeAllowed() {
        mum(1)
        vm.setBothEars(false)
        settle(vm)
        onlyThese(false, listOf("+380501234567"))
        vm.setBothEars(true)
        shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS)
        open()
        assertTrue(ui.needsContacts)
        assertEquals(listOf("Both sides in both ears"), ui.changes.map { it.title })
        // Answered with a no: the same list.
        vm.onCallLogResult()
        settle(vm)
        assertTrue(ui.asking && ui.needsContacts)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        vm.onCallLogResult()
        settle(vm)
        assertFalse(ui.needsContacts)
        assertEquals(listOf("Whose calls to record", "Both sides in both ears"), ui.changes.map { it.title })
        shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS)
        open()
        // The row that asks says it before the import.
        assertEquals(emptyList<String>(), ui.notUsed)
        import()
        assertEquals(1, ui.imported)
        assertEquals(CallRules.Contacts.ALL, CallRules.contacts(app))
        assertTrue(ui.left.nobodyChosen)
        assertEquals(
            listOf("Whose calls to record stays as it was here: JemRec could not read your contacts. Allow them and import the file again"), ui.notUsed,
        )
    }

    /** Contacts that stop answering between the look and the end of the
     *  import: the rule and its people go in whole, or this phone's stay. */
    @Test fun contactsThatFailPartWayLeaveAllOrNothing() {
        mum(1)
        book.add(2, "Neighbour", "0671234567" to "+380671234567")
        onlyThese(false, listOf("+380501234567"))
        val ended = mutableSetOf<CallRules.Contacts>()
        for (answers in 0..14) {
            CallRules.setContacts(app, CallRules.Contacts.ALL)
            CallRules.chosen(app).forEach { CallRules.remove(app, it.key) }
            choose(2)
            open()
            assertTrue(ui.asking)
            book.answers = answers
            import()
            book.answers = Int.MAX_VALUE
            val went = CallRules.contacts(app) == CallRules.Contacts.ONLY
            assertEquals("after $answers", listOf(if (went) "Mum" else "Neighbour"), chosen())
            // Counted as changed only where they went in, and said where not.
            ui.imported?.let {
                assertEquals("after $answers", if (went) 1 else 0, it)
                assertEquals("after $answers: ${ui.notUsed}", went, ui.notUsed.isEmpty())
            }
            ended += CallRules.contacts(app)
            vm.settingsFile.cancel()
        }
        assertEquals(setOf(CallRules.Contacts.ALL, CallRules.Contacts.ONLY), ended)
    }

    /** At no moment of an import are there rules that are neither this
     *  phone's nor the file's: one of "all but" both lists left out a call
     *  that both of them record. */
    @Test fun aCallMeanwhileMeetsTheOldRulesOrTheNew() {
        mum(1)
        book.add(2, "Neighbour", "0671234567" to "+380671234567")
        onlyThese(false, listOf("+380501234567"))
        CallRules.setContacts(app, CallRules.Contacts.ALL_BUT)
        choose(2)
        fun now() = Triple(CallRules.contacts(app), CallRules.otherNumbers(app), ChosenPeople.links(app))
        val old = now()
        open()
        // At each question to the contacts, which is where an import takes
        // its time.
        val met = Collections.synchronizedList(mutableListOf(old))
        book.asked = { met += now() }
        import()
        book.asked = {}
        met += now()
        assertEquals(listOf("Mum"), chosen())
        val new = Triple(CallRules.Contacts.ONLY, false, ChosenPeople.links(app))
        assertEquals(listOf(old, new), met.distinct())
        // And in the save itself: on this thread, each change is told as it
        // is made.
        met.clear()
        val watch = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> met += now() }
        Prefs.of(app).registerOnSharedPreferenceChangeListener(watch)
        SettingsFile.saveRules(app, SettingsFile.Rules(old.first, old.second, null), old.third)
        Prefs.of(app).unregisterOnSharedPreferenceChangeListener(watch)
        assertEquals(listOf(old), met.distinct())
    }

    /** Two contacts chosen here and joined since are one, with two links: the
     *  file's list takes the place of both. */
    @Test fun theFilesListTakesThePlaceOfEveryLinkHere() {
        mum(1)
        book.add(2, "Mum (work)", "0671234567" to "+380671234567")
        book.add(3, "Neighbour", "0931234567" to "+380931234567")
        CallRules.setContacts(app, CallRules.Contacts.ONLY)
        choose(1, 2)
        book.join(1, 2)
        assertEquals(2, ChosenPeople.links(app).size)
        onlyThese(false, listOf("+380931234567"))
        CallRules.setContacts(app, CallRules.Contacts.ONLY)
        open()
        import()
        assertEquals(listOf("Neighbour"), chosen())
        assertEquals(1, ChosenPeople.links(app).size)
    }

    /** No numbers and no names in the log, which people paste into reports. */
    @Test fun theLogNamesNobody() {
        mum(1)
        onlyThese(false, listOf("+380501234567"), listOf("+380931234567"))
        ShadowLog.clear()
        open()
        import()
        export()
        val lines = ShadowLog.getLogs().filter { "settings file" in it.msg }.map { it.msg }
        assertTrue("$lines", lines.any { "imported, 1 changed" in it })
        assertTrue(lines.joinToString(), lines.none { "38050" in it || "38093" in it || "Mum" in it })
        assertFalse(vm.state.value.log, "38050" in vm.state.value.log || "Mum" in vm.state.value.log)
    }

    // ---- what this phone cannot do ----------------------------------------------

    @Test fun whatThisPhoneCannotDoIsSaidAndTheRestGoesIn() {
        changeEverything()
        CallRules.setContacts(app, CallRules.Contacts.ALL)
        export()
        edit { it.put("sharper_sound", 1).put("recording_quality", "PERFECT") }
        anotherPhone()
        SettingsPhone.messengers(false)
        shadowOf(app.packageManager).removePackage("com.hihonor.contacts")
        open()
        assertEquals(
            listOf(
                "Messenger calls: recording them needs Android 14 or later",
                "File names: this phone has no Honor Phone app",
                "2 settings in the file are not ones this version of JemRec can use",
            ),
            ui.notUsed,
        )
        import()
        assertEquals(FileNames.Format.DATE, FileNames.format(app))
        assertEquals(RecordingQuality.STANDARD, vm.state.value.quality)
        assertEquals(90, Retention.maxAgeDays(app))
        assertFalse(AfterCall.enabled(app))
        assertEquals(RecordingMode.ON_DEMAND, RecordingMode.of(app))
    }

    /** A messenger only a newer JemRec knows is left out; the others go on. */
    @Test fun anUnknownMessengerIsLeftOutAlone() {
        export()
        edit { it.put("voip_apps", JSONArray(listOf("com.whatsapp", "com.example.chat"))) }
        open()
        assertEquals(listOf("1 setting in the file is not one this version of JemRec can use"), ui.notUsed)
        import()
        assertEquals(setOf("com.whatsapp"), VoipApps.enabled(app))
    }

    /** Tracking off takes the answering machine with it, as the switch does,
     *  and says so before. */
    @Test fun trackingOffTakesTheMachineAndSaysSo() {
        export()
        edit { it.put("call_tracking", false) }
        AnsweringMachine.setEnabled(app, true)
        open()
        assertEquals("The answering machine goes off with it", ui.changes.single().note)
        import()
        assertFalse(CallTracking.enabled(app))
        assertFalse(AnsweringMachine.enabled(app))
    }

    /** What removes recordings is said to, whichever way it goes. */
    @Test fun autoDeleteSaysWhatItRemoves() {
        fun note(days: Int, to: Int): String? {
            Retention.setMaxAgeDays(app, to)
            export()
            Retention.setMaxAgeDays(app, days)
            open()
            return ui.changes.single().note
        }
        assertNotNull(note(days = 0, to = 365))
        assertNotNull(note(days = 90, to = 30))
        assertNull(note(days = 30, to = 90))
        assertNull(note(days = 30, to = 0))
    }

    // ---- the file --------------------------------------------------------------

    @Test fun aLongerFileSavedOverLeavesNothingOfItsOwn() {
        document.file.writeText("x".repeat(20_000))
        export()
        assertTrue(SettingsFile.read(document.file.readText()) is SettingsFile.Read.Ours)
        // Android's reader stops at the last bracket and says nothing of what
        // is after it.
        assertTrue(document.file.readText().endsWith("}"))
        assertFalse(document.deleted)
    }

    /** The storage full: a file begun and not finished is taken away, a
     *  longer one it was saved over with it - it was emptied to begin. */
    @Test fun aSaveThatStopsPartWayLeavesNoFile() {
        document.file.writeText("someone's file")
        document.full = true
        export()
        assertNotNull(ui.exportProblem)
        assertTrue(document.deleted)
    }

    /** A cloud that opens the file only after JemRec gave up on it: said to
     *  have failed, and no file is left to be taken for a good one. */
    @Test fun aSaveGivenUpOnLeavesNoFile() {
        val gate = CountDownLatch(1)
        document.opening = { gate.await(20, TimeUnit.SECONDS) }
        impatiently { state, impatient ->
            impatient.export(FakeDocument.uri)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
            awaitMain("given up", timeoutMs = 5_000) { !state.value.settingsFile.working }
            assertNotNull(state.value.settingsFile.exportProblem)
            gate.countDown()
            awaitMain("the late file taken away", timeoutMs = 5_000) { document.deleted }
        }
    }

    /** A file that cannot be opened is not deleted unless it is the empty
     *  one the picker made: it may be one the user had. */
    @Test fun aSaveThatFailsSaysSoAndDeletesNoOneElsesFile() {
        document.opening = { throw FileNotFoundException("read only") }
        document.file.writeText("someone's file")
        export()
        assertNotNull(ui.exportProblem)
        assertFalse(document.deleted)
        document.file.writeText("")
        export()
        assertNotNull(ui.exportProblem)
        assertTrue(document.deleted)
    }

    @Test fun exportedWithoutThePeopleIsSaid() {
        mum(1)
        CallRules.setContacts(app, CallRules.Contacts.ONLY)
        choose(1)
        shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS)
        export()
        assertNull(ui.exportProblem)
        assertTrue(vm.state.value.log, "not the people in Whose calls to record" in vm.state.value.log)
        assertNull((SettingsFile.read(document.file.readText()) as SettingsFile.Read.Ours).contents.rules!!.people)
    }

    @Test fun aFileThatIsNotOursOrCannotBeReadIsRefused() {
        fun problem(): String? {
            open()
            assertFalse(ui.asking)
            assertNull(ui.imported)
            return ui.importProblem
        }
        document.file.writeText("{}")
        assertEquals("That is not a JemRec settings file", problem())
        document.file.writeText("x".repeat(SettingsFile.MAX_BYTES + 5))
        assertEquals("That is not a JemRec settings file", problem())
        document.file.writeText("""{"app":"JemRec","format":2,"settings":{}}""")
        assertEquals("A newer JemRec made that file. Update JemRec on this phone first", problem())
        document.opening = { throw SecurityException("no longer yours") }
        assertEquals("That file could not be read. Copy it to the phone and try again", problem())
    }

    /** A cloud's file that never comes is given up on. */
    @Test fun aFileThatNeverComesIsGivenUpOn() {
        val gate = CountDownLatch(1)
        document.opening = { gate.await(20, TimeUnit.SECONDS) }
        impatiently { state, impatient ->
            try {
                impatient.open(FakeDocument.uri)
                // Its wait is on the main looper's clock, which stands until moved.
                shadowOf(android.os.Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
                awaitMain("given up", timeoutMs = 5_000) { !state.value.settingsFile.working }
                assertNotNull(state.value.settingsFile.importProblem)
            } finally {
                gate.countDown()
            }
        }
    }

    /** [test] with the same work as the screen's, which gives a file 200 ms. */
    private fun impatiently(test: (kotlinx.coroutines.flow.MutableStateFlow<UiState>, SettingsFileActions) -> Unit) {
        val state = kotlinx.coroutines.flow.MutableStateFlow(UiState(screen = Screen.SETTINGS_FILE))
        val log = ActionLog(state)
        test(state, SettingsFileActions(app, state, log, Actions(state, vm.viewModelScope, log), readingOf(vm), switchesOf(vm), timeoutMs = 200))
    }

    // ---- what comes of it --------------------------------------------------------

    /** What the list promises of auto-delete: older ones go at once, a kept
     *  one stays, and the lists show it. */
    @Test fun anImportedAutoDeleteRunsAtOnce() {
        fun name(daysAgo: Long, end: String) =
            LocalDateTime.now().minusDays(daysAgo).format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")) + end
        // An earlier test's folders, or the list passes over these.
        FakeStorage.forgetFileProviderFolders()
        val gone = FakeStorage.appFile(app, name(100, "_in.ogg"))
        val kept = FakeStorage.appFile(app, name(101, "_in.ogg"))
        RecordingMarks.Keep.set(app, listOf(kept.name), true)
        val new = FakeStorage.appFile(app, name(1, "_in.ogg"))
        try {
            export()
            edit { it.put("auto_delete_after_days", 90) }
            open()
            assertEquals("Older ones here go to Recently deleted for 30 days. Kept ones stay", ui.changes.single().note)
            assertTrue("not before Import", gone.exists())
            import()
            assertFalse(gone.exists())
            assertTrue(kept.exists() && new.exists())
            assertEquals(listOf(gone.name), vm.state.value.trashed.map { it.name })
        } finally {
            FakeStorage.appFolder(app).deleteRecursively()
        }
    }

    /** JemRec closed from Recents right after Import: the rest still goes in. */
    @Test fun anImportBegunIsFinishedWithTheScreenGone() {
        mum(1)
        choose(1)
        changeEverything()
        val old = settings()
        export()
        anotherPhone()
        open()
        vm.settingsFile.import()
        vm.viewModelScope.cancel()
        outlivingEnds()
        assertEquals(old, settings())
    }

    /** A setting an older JemRec did not have is not in its file: this
     *  phone's stays, and nothing is said of it. */
    @Test fun aSettingTheFileDoesNotHaveStays() {
        export()
        edit { it.remove("off_reminder"); it.put("both_ears", false) }
        vm.setOffReminder(false)
        settle(vm)
        open()
        assertEquals(listOf("Both sides in both ears"), ui.changes.map { it.title })
        assertEquals(emptyList<String>(), ui.notUsed)
        import()
        assertFalse(vm.state.value.offReminder)
    }

    /** A tablet has no earpiece to play through, and says so of a choice
     *  made on a phone - not of the one JemRec comes with. */
    @Test fun aPhoneWithNoEarpieceSaysSo() {
        for ((choice, said) in listOf(
            PlayThrough.EARPIECE to listOf("Play recordings: this phone has no earpiece"),
            PlayThrough.LOUDSPEAKER_AND_EAR to emptyList(),
        )) {
            SettingsPhone.earpiece(app, has = true)
            vm.setPlayThrough(choice)
            settle(vm)
            export()
            SettingsPhone.earpiece(app, has = false)
            open()
            assertEquals(said, ui.notUsed)
            assertEquals(emptyList<SettingsChange>(), ui.changes)
        }
    }

    private fun field(of: Any, name: String): Any? = of.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(of)
    private fun readingOf(vm: MainViewModel) = field(vm.settingsFile, "reading") as Reading
    private fun switchesOf(vm: MainViewModel) = field(vm.settingsFile, "switches") as SettingsFile.Switches
}
