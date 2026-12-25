package com.jemcik.jemrec.ui

import com.jemcik.jemrec.calls.CallRules
import com.jemcik.jemrec.calls.CallRules.Contacts
import com.jemcik.jemrec.calls.VoipApps
import com.jemcik.jemrec.recorder.OffMode
import com.jemcik.jemrec.recorder.asksFirst
import com.jemcik.jemrec.recordings.FileNames
import com.jemcik.jemrec.text.EnglishText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** What Settings says a setting is set to: the summaries are the overview now,
 *  so a wrong one is a wrong answer at a glance. */
class SettingsSummaryTest {
    @get:Rule val english = EnglishText()

    private companion object {
        /** JemRec's own port number, as picked on one phone (StartWithoutWifi). */
        const val OWN = 62_817
    }

    private val allowed = UiState(canReadCallLog = true, canReadContacts = true)
    private fun chosen(vararg names: String) = names.map { CallRules.Chosen(it, it, null) }

    @Test fun withoutPermissionEveryCallIsRecorded() {
        // The rules cannot apply without knowing who called - so whatever is
        // stored, the row must not claim a choice is in force.
        val state = UiState(ruleContacts = Contacts.NONE, ruleOtherNumbers = false)
        assertEquals("Every call", rulesSummary(state).text)
        assertFalse(rulesSummary(state).nothing)
        assertTrue(rulesWithoutPermission(state), rulesWithoutPermission(state).startsWith("No call is left out."))
    }

    /**
     * Ask first asks about every call, whoever it is with, and the rules are
     * the answering machine's alone: nothing on their screen may say a call
     * is recorded, or none, by them (1.17.1).
     */
    @Test fun inAskFirstTheyAreTheAnsweringMachinesAlone() {
        for (contacts in Contacts.entries) for (others in listOf(true, false)) for (n in 0..1) {
            for (access in listOf(true, false)) {
                val state = UiState(
                    automatic = false, canReadCallLog = access, canReadContacts = access,
                    ruleContacts = contacts, ruleOtherNumbers = others, ruleChosen = chosen("A").take(n),
                )
                val case = "$contacts, others $others, $n chosen, access $access"
                assertEquals(case, "Not used for recording while Automatic recording is off", rulesSummary(state).text)
                assertFalse(case, rulesSummary(state).nothing)
                val sentence = "JemRec asks about each call, so for now this decides only whom the answering " +
                    "machine answers, if it is on."
                assertEquals(case, sentence, rulesSentence(state).text)
                assertFalse(case, rulesSentence(state).nothing)
                assertTrue(case, rulesWithoutPermission(state).startsWith(sentence))
                assertEquals(case, "With Automatic recording on, this also decides which calls are recorded.", rulesFooter(state))
            }
        }
    }

    /** With phone calls off too, whatever the mode. */
    @Test fun withPhoneCallsOffTheyAreTheAnsweringMachinesAlone() {
        for (automatic in listOf(true, false)) for (access in listOf(true, false)) {
            val state = UiState(
                automatic = automatic, phoneCalls = false, canReadCallLog = access, canReadContacts = access,
                ruleContacts = Contacts.NONE, ruleOtherNumbers = false,
            )
            val case = "automatic $automatic, access $access"
            assertEquals(case, "Not used for recording while Phone calls is off", rulesSummary(state).text)
            assertFalse(case, rulesSummary(state).nothing)
            val sentence = "Phone calls are not recorded, so for now this decides only whom the answering machine answers, if it is on."
            assertEquals(case, sentence, rulesSentence(state).text)
            assertTrue(case, rulesWithoutPermission(state).startsWith(sentence))
            val both = if (automatic) "" else " and Automatic recording"
            assertEquals(case, "With Phone calls$both on, this also decides which calls are recorded.", rulesFooter(state))
            assertEquals(
                case, "The answering machine should not answer these contacts",
                rulesListLine(state.copy(ruleContacts = Contacts.ALL_BUT, ruleChosen = chosen("A"))),
            )
        }
    }

    /** Off, Phone calls' row says what is still recorded, and is red only
     *  where nothing is - with the header (Marks.nothingOn). */
    @Test fun phoneCallsRowSaysWhatIsStillRecorded() {
        val app = VoipApps.KNOWN.first { it.pkg == "com.whatsapp" }
        val off = UiState(phoneCalls = false, voipSupported = true, voipInstalled = listOf(app))
        val on = off.copy(voipEnabled = setOf(app.pkg))
        val set = on.copy(phoneCalls = true)
        assertEquals("Recorded. Turn off if your phone records them itself", phoneCallsSummary(set, answering = false).text)
        assertEquals("Asked about. Turn off if your phone records them itself", phoneCallsSummary(set.copy(automatic = false), answering = false).text)
        assertEquals("Not recorded. Messenger calls still are", phoneCallsSummary(on, answering = true).text)
        assertEquals("Not recorded. The answering machine still takes messages", phoneCallsSummary(off, answering = true).text)
        val nothing = phoneCallsSummary(off, answering = false)
        assertEquals("No call will be recorded", nothing.text)
        assertTrue(nothing.nothing)
        // Android 12 and 13 record no messenger's calls, one switched on or not.
        assertTrue(phoneCallsSummary(on.copy(voipSupported = false), answering = false).nothing)
        // Before the first reading, no messenger is known, and no alarm.
        assertFalse(phoneCallsSummary(off.copy(listUnread = true), answering = false).nothing)
        for (messengers in listOf(on, off)) for (answering in listOf(true, false)) {
            assertEquals(marks(messengers, answering).nothingOn, phoneCallsSummary(messengers, answering).nothing)
        }
    }

    /** How it is done is tracking's to say: a call left out is never recorded
     *  with it, and recorded then deleted without it. */
    @Test fun theFooterSaysWhatTrackingMakesOfIt() {
        assertTrue(rulesFooter(allowed).contains("one left out here leaves no recording"))
        val off = rulesFooter(allowed.copy(callTracking = false))
        assertTrue(off, off.contains("recorded all the same, and deleted as it ends"))
    }

    @Test fun theListSaysWhatItsContactsAreFor() {
        val but = allowed.copy(ruleContacts = Contacts.ALL_BUT)
        val only = allowed.copy(ruleContacts = Contacts.ONLY)
        assertEquals("Add the contacts whose calls to leave out.", rulesListLine(but))
        assertEquals("Add the contacts whose calls to record.", rulesListLine(only))
        assertEquals("Calls with these contacts are not recorded", rulesListLine(but.copy(ruleChosen = chosen("A"))))
        assertEquals("Calls with these contacts are recorded", rulesListLine(only.copy(ruleChosen = chosen("A"))))
        val (asksBut, asksOnly) = listOf(but, only).map { it.copy(automatic = false) }
        assertEquals("Add the contacts the answering machine should not answer.", rulesListLine(asksBut))
        assertEquals("Add the contacts the answering machine should answer.", rulesListLine(asksOnly))
        assertEquals(
            "The answering machine should not answer these contacts",
            rulesListLine(asksBut.copy(ruleChosen = chosen("A"))),
        )
        assertEquals("The answering machine should answer these contacts", rulesListLine(asksOnly.copy(ruleChosen = chosen("A"))))
    }

    /** Access taken back after a choice was made: the rules stand down for
     *  recording, and the answering machine answers nobody it cannot name. */
    @Test fun aChoiceWithoutAccessSaysWhatTheMachineDoes() {
        val waits = "Until it can, the answering machine answers nobody."
        for (automatic in listOf(true, false)) {
            val state = UiState(automatic = automatic)
            assertFalse(rulesWithoutPermission(state).contains(waits))
            assertTrue(rulesWithoutPermission(state.copy(ruleOtherNumbers = false)).endsWith(waits))
            assertTrue(rulesWithoutPermission(state.copy(ruleContacts = Contacts.NONE)).endsWith(waits))
        }
    }

    /** Each choice, as the row and as the sentence. */
    @Test fun eachChoiceInWords() {
        fun says(contacts: Contacts, others: Boolean, n: Int, row: String, sentence: String) {
            val state = allowed.copy(
                ruleContacts = contacts, ruleOtherNumbers = others, ruleChosen = chosen("A", "B").take(n),
            )
            assertEquals(row, rulesSummary(state).text)
            assertEquals(sentence, rulesSentence(state).text)
        }
        says(Contacts.ALL, true, 0, "Every call", "Every call is recorded.")
        says(
            Contacts.ALL, false, 0, "Your contacts, not other numbers",
            "Calls with your contacts are recorded. Other numbers are not.",
        )
        says(
            Contacts.ALL_BUT, false, 2, "Your contacts but 2 contacts, not other numbers",
            "Calls with your contacts are recorded, except 2 contacts. Other numbers are not.",
        )
        says(
            Contacts.NONE, true, 0, "Only numbers not in your contacts",
            "Only calls with numbers not in your contacts are recorded.",
        )
        says(
            Contacts.ONLY, true, 1, "1 contact, and numbers not in your contacts",
            "Calls with 1 contact, and with numbers not in your contacts, are recorded.",
        )
        says(Contacts.ONLY, false, 2, "Only 2 contacts", "Only calls with 2 contacts are recorded.")
    }

    @Test fun allButNobodyIsAll() {
        // It read "Every call is kept, except calls with 0 contacts". The
        // line was about keeping until 1.17.1 (CallRules).
        val state = allowed.copy(ruleContacts = Contacts.ALL_BUT)
        assertEquals("Every call", rulesSummary(state).text)
        assertEquals("Every call is recorded.", rulesSentence(state).text)
        val noStrangers = state.copy(ruleOtherNumbers = false)
        assertEquals("Your contacts, not other numbers", rulesSummary(noStrangers).text)
    }

    @Test fun allButSomeNamesHowMany() {
        val one = allowed.copy(ruleContacts = Contacts.ALL_BUT, ruleChosen = chosen("A"))
        assertEquals("Everyone but 1 contact", rulesSummary(one).text)
        val two = one.copy(ruleChosen = chosen("A", "B"))
        assertEquals("Every call is recorded, except calls with 2 contacts.", rulesSentence(two).text)
    }

    @Test fun settingsThatRecordNothingAreFlagged() {
        val none = allowed.copy(ruleContacts = Contacts.NONE, ruleOtherNumbers = false)
        assertTrue(rulesSummary(none).nothing)
        assertTrue(rulesSentence(none).nothing)
        assertEquals("No call will be recorded", rulesSummary(none).text)
        assertEquals("As set, no call will be recorded.", rulesSentence(none).text)
        val onlyNobody = allowed.copy(ruleContacts = Contacts.ONLY, ruleOtherNumbers = false)
        assertTrue(rulesSummary(onlyNobody).nothing)
        // Strangers still recorded: something is.
        assertFalse(rulesSummary(onlyNobody.copy(ruleOtherNumbers = true)).nothing)
        assertEquals("Only numbers not in your contacts", rulesSummary(onlyNobody.copy(ruleOtherNumbers = true)).text)
    }

    @Test fun messengerRowSaysWhyBeforeWhat() {
        assertEquals("Needs Android 14 or later", messengerSummary(UiState(voipSupported = false)))
        assertEquals("None of the supported apps is installed", messengerSummary(UiState(voipSupported = true)))
        val installed = UiState(voipSupported = true, voipInstalled = VoipApps.KNOWN.filter { it.tag != "signal" })
        assertEquals("Off", messengerSummary(installed))
        val on = installed.copy(voipEnabled = setOf("com.viber.voip", "com.whatsapp"))
        // In the order the apps are listed, not the order they were switched on.
        assertEquals("WhatsApp, Viber", messengerSummary(on))
        assertEquals(
            "WhatsApp, Google Meet",
            messengerSummary(installed.copy(voipEnabled = setOf("com.google.android.apps.tachyon", "com.whatsapp"))),
        )
        // Two Telegrams on, told apart as on their screen (issue #93).
        assertEquals(
            "Telegram, Telegram (telegram.org)",
            messengerSummary(installed.copy(voipEnabled = setOf("org.telegram.messenger.web", "org.telegram.messenger"))),
        )
    }

    @Test fun startWithoutWifiAlwaysSaysThePortIsOpenToTheNetwork() {
        // The cost is the summary, whichever way it is set.
        val off = UiState(startWithoutWifi = false)
        val waiting = UiState(startWithoutWifi = true)
        val open = waiting.copy(portSet = true, portOurs = true, portNumber = OWN)
        // Named a debugging port, or under the Debugging heading by its number.
        listOf(off, waiting).forEach { assertTrue("debugging port" in startWithoutWifiSummary(it)) }
        assertTrue(startWithoutWifiSummary(open).startsWith("Port $OWN "))
        assertTrue("any network" in startWithoutWifiSummary(off))
        assertTrue("any network" in startWithoutWifiSummary(open))
        // Open until a reboot, which only Wi-Fi undoes once.
        assertTrue("Each restart needs Wi-Fi once" in startWithoutWifiSummary(open))
        assertTrue("next time JemRec starts on Wi-Fi" in startWithoutWifiSummary(waiting))
        // Before a port exists, no number to name (1.11: JemRec's own is
        // picked at its first open).
        assertFalse(Regex("[0-9]").containsMatchIn(startWithoutWifiSummary(off)))
        assertFalse(Regex("[0-9]").containsMatchIn(startWithoutWifiSummary(waiting)))
    }

    @Test fun startWithoutWifiSaysWhenThePhoneWouldNotOpenIt() {
        val failed = UiState(startWithoutWifi = true, portFailed = true, ownPort = OWN)
        assertEquals("Port $OWN would not open. JemRec asks again after a restart", startWithoutWifiSummary(failed))
        assertTrue(startWithoutWifiFailed(failed))
        // No number picked to name (a restored backup, say): the port itself.
        assertEquals(
            "The port would not open. JemRec asks again after a restart",
            startWithoutWifiSummary(failed.copy(ownPort = null)),
        )
        // Switched off, a failure from earlier this boot is not news.
        assertFalse("would not" in startWithoutWifiSummary(failed.copy(startWithoutWifi = false)))
        assertFalse(startWithoutWifiFailed(failed.copy(startWithoutWifi = false)))
    }

    @Test fun anOpenPortOutranksAnEarlierFailure() {
        // An adbd slow to come back was taken for a failure, then the port
        // was there after all: the switch must not deny it, in red.
        val open = UiState(startWithoutWifi = true, portFailed = true, portSet = true, portOurs = true, portNumber = OWN)
        assertTrue(startWithoutWifiSummary(open).startsWith("Port $OWN is open"))
        assertFalse(startWithoutWifiFailed(open))
    }

    @Test fun switchedOffThePortItOpenedIsStillSaid() {
        // The close waits for a Wi-Fi that allows Wireless debugging - not one
        // Android refuses it on, where the revive comes over the port itself -
        // and for JemRec back on if its off took debugging; until then the
        // port is open.
        val closing = UiState(startWithoutWifi = false, portSet = true, portOurs = true, portNumber = OWN)
        assertEquals(
            "Port $OWN stays open until JemRec is next on Wi-Fi, or a restart",
            startWithoutWifiSummary(closing),
        )
    }

    @Test fun switchedOffAPortSomeoneElseOpenedIsSaidToo() {
        // A computer's `adb tcpip 5555`, or Tasker's ADB Wifi: not JemRec's to
        // close, but open to every network, and JemRec starts over it. Until
        // 1.10 this said the plain off text - "Opens debugging port 5555" as if
        // shut - while When JemRec is off said "Back on: anywhere" (the Honor,
        // 2026-11-26, discussion #144).
        val theirs = UiState(startWithoutWifi = false, portSet = true, portOurs = false, portNumber = 5555)
        assertEquals(
            "Port 5555 is not JemRec's: open to any network until a restart",
            startWithoutWifiSummary(theirs),
        )
        // With all debugging off adbd is stopped: shut until On, then open.
        assertEquals(
            "Port 5555 is not JemRec's. Debugging opens it until a restart",
            startWithoutWifiSummary(theirs.copy(debuggingOff = true)),
        )
        // Nothing JemRec failed at: never in red, a close failure from earlier
        // in the boot included.
        listOf(theirs, theirs.copy(debuggingOff = true), theirs.copy(portCloseFailed = true)).forEach {
            assertFalse(startWithoutWifiFailed(it))
        }
        // Gone again (`adb usb`, a restart): the off text.
        assertTrue(startWithoutWifiSummary(theirs.copy(portSet = false, portNumber = null)).startsWith("Turn JemRec on with no Wi-Fi"))
    }

    @Test fun switchedOnAPortSomeoneElseOpenedIsSaidAndUsed() {
        // 1.11: switched on with Tasker's port open on its own number, JemRec
        // starts over that one and leaves it - adbd listens on one at a time,
        // and opening JemRec's would take Tasker's away. The line says whose
        // it is, as it does with the switch off.
        val tasker = UiState(startWithoutWifi = true, portSet = true, portOurs = false, portNumber = 6_000)
        assertEquals(
            "Port 6000 is not JemRec's: open to any network until a restart",
            startWithoutWifiSummary(tasker),
        )
        assertFalse(startWithoutWifiFailed(tasker.copy(portFailed = true)))
        assertTrue(whenOffFooter(tasker).any { it.startsWith("Debugging port 6000 stays open until the phone restarts") })
    }

    /**
     * The port as all five places that go by it say it: Settings' line, When
     * JemRec is off's Back on and footer, the header's "turn on over Wi-Fi",
     * and the question before turning off away from Wi-Fi. Whether adbd will
     * be on a port ([UiState.portSet]) is one fact, and each must agree with
     * it for every state - JemRec's port or not, the switch on or off,
     * debugging off or on, a failed open or close. Settings alone said "shut"
     * for a port someone else opened from 0.25 to 1.9, beside a screen that
     * said "anywhere" for it. Since 1.11 each names the port by its number
     * ([UiState.portNumber]) - JemRec's own, a computer's 5555, Tasker's
     * own - and each names the same one.
     */
    @Test fun everyPlaceThatSaysThePortAgrees() {
        // Every line Settings can say, each with what it says of the port:
        // open now, shut while debugging is off but opening with it, or none
        // there. A new line fails here until it is put in one of the three.
        fun open(n: Int) = setOf(
            "Port $n would not close. It stays open until a restart",
            "Port $n stays open until JemRec is next on Wi-Fi, or a restart",
            "Port $n is not JemRec's: open to any network until a restart",
            "Port $n is open to any network. Each restart needs Wi-Fi once",
        )
        fun withDebugging(n: Int) = setOf(
            "Port $n would not close. Debugging opens it until a restart",
            "Port $n opens with debugging until JemRec is next on Wi-Fi",
            "Port $n is not JemRec's. Debugging opens it until a restart",
            "Port $n opens again as JemRec turns on, with or without Wi-Fi",
        )
        val none = setOf(
            "Turn JemRec on with no Wi-Fi. Opens a debugging port to any network",
            "Port $OWN would not open. JemRec asks again after a restart",
            "The port would not open. JemRec asks again after a restart",
            "Opens a debugging port the next time JemRec starts on Wi-Fi",
        )
        // JemRec's own, a computer's `adb tcpip`, Tasker's ADB Wifi.
        val numbers = listOf(OWN, 5555, 6_000)
        val bools = listOf(false, true)
        val seen = mutableSetOf<String>()
        for (number in numbers) for (own in listOf(null, OWN)) for (switch in bools) for (set in bools) for (ours in bools) {
            for (off in bools) for (failed in bools) for (closeFailed in bools) {
                val state = UiState(
                    startWithoutWifi = switch, portSet = set, portOurs = ours, debuggingOff = off,
                    portFailed = failed, portCloseFailed = closeFailed, portNumber = number.takeIf { set }, ownPort = own,
                )
                val said = "port=$number own=$own switch=$switch set=$set ours=$ours debuggingOff=$off " +
                    "failed=$failed closeFailed=$closeFailed"
                val settings = startWithoutWifiSummary(state)
                seen += settings
                val expected = when {
                    !set -> none
                    off -> withDebugging(number)
                    else -> open(number)
                }
                assertTrue("Settings: \"$settings\" | $said", settings in expected)
                assertEquals(
                    "Back on | $said", set,
                    offModeLines(OffMode.ALL_DEBUGGING_OFF, set).toMap().getValue("Back on:").startsWith("anywhere"),
                )
                // The footer names the open port, by the number Settings
                // names: the switch off, or someone else's with it on. Switched
                // on with JemRec's, it says what the switch costs.
                val footer = whenOffFooter(state)
                assertEquals(
                    "footer | $said", set && (!switch || !ours),
                    footer.any { "port $number stays open until the phone restarts" in it },
                )
                if (switch && set && ours) {
                    assertTrue("footer | $said", footer.any { "With Start without Wi-Fi on, debugging port $number stays open" in it })
                }
                // No other number anywhere: one port, named the same.
                (footer + settings).forEach { line ->
                    Regex("port ([0-9]+)").findAll(line).forEach {
                        assertTrue("another number | $said | $line", it.groupValues[1].toInt() in setOfNotNull(number.takeIf { set }, own))
                    }
                }
                assertEquals("header | $said", off && !set, onNeedsWifi(state))
                assertEquals("Off question | $said", !set, OffMode.ALL_DEBUGGING_OFF.asksFirst(onWifi = false) { set })
            }
        }
        // Every line reached by some state: none listed above for nothing.
        assertEquals(numbers.flatMap { open(it) + withDebugging(it) }.toSet() + none, seen)
    }

    @Test fun aCloseThatDidNotTakeIsSaidInRed() {
        // Switched off, JemRec's port still set after it asked to close it:
        // open until a restart, and nothing in the off text would say so.
        val stuck = UiState(startWithoutWifi = false, portSet = true, portOurs = true, portCloseFailed = true, portNumber = OWN)
        assertEquals(
            "Port $OWN would not close. It stays open until a restart",
            startWithoutWifiSummary(stuck),
        )
        assertTrue(startWithoutWifiFailed(stuck))
        assertTrue(startWithoutWifiSummary(stuck.copy(debuggingOff = true)).contains("Debugging opens it until a restart"))
        // Closed after all, or a computer's port: nothing to say in red.
        assertFalse(startWithoutWifiFailed(stuck.copy(portSet = false)))
        assertFalse(startWithoutWifiFailed(stuck.copy(portOurs = false)))
        // Switched on again, the port it kept is simply open...
        assertTrue(startWithoutWifiSummary(stuck.copy(startWithoutWifi = true)).startsWith("Port $OWN is open"))
        assertFalse(startWithoutWifiFailed(stuck.copy(startWithoutWifi = true)))
        // ...and, gone meanwhile (a computer's `adb usb`), not blamed on an
        // open that was never tried.
        val reopening = stuck.copy(startWithoutWifi = true, portSet = false, portNumber = null)
        assertFalse("would not" in startWithoutWifiSummary(reopening))
        assertFalse(startWithoutWifiFailed(reopening))
    }

    @Test fun whenOffsFooterAgreesWithItsLinesAboutThePort() {
        val pointer = "switch on Start without Wi-Fi"
        val staysOpen = "JemRec is off"
        // No port: how to come back away from Wi-Fi.
        assertTrue(whenOffFooter(UiState()).any { pointer in it })
        // The switch on: the cost while off.
        val on = whenOffFooter(UiState(startWithoutWifi = true))
        assertTrue(on.any { staysOpen in it } && on.none { pointer in it })
        // A port open with the switch off - a computer's, or a close that did
        // not take: Back on says anywhere above, so no pointer to the switch,
        // and the open port said as for the switch.
        val open = whenOffFooter(UiState(startWithoutWifi = false, portSet = true, portNumber = 5555))
        assertTrue(offModeLines(OffMode.ALL_DEBUGGING_OFF, portSet = true).toMap().getValue("Back on:").startsWith("anywhere"))
        assertTrue(open.any { staysOpen in it } && open.none { pointer in it })
        // Never "is open": with all debugging off nothing listens.
        assertTrue((on + open).none { " is open" in it })
    }

    @Test fun withAllDebuggingOffThePortIsSaidClosed() {
        // adbd is stopped then, so nothing listens on the port - what that
        // choice is for. Switched on, and switched off with JemRec's port to
        // close.
        val on = UiState(startWithoutWifi = true, portSet = true, portOurs = true, debuggingOff = true, portNumber = OWN)
        val closing = UiState(startWithoutWifi = false, portSet = true, portOurs = true, debuggingOff = true, portNumber = OWN)
        listOf(on, closing).forEach {
            assertTrue(startWithoutWifiSummary(it).startsWith("Port $OWN opens"))
            assertFalse(startWithoutWifiFailed(it))
        }
        assertTrue("with or without Wi-Fi" in startWithoutWifiSummary(on))
        assertTrue("until JemRec is next on Wi-Fi" in startWithoutWifiSummary(closing))
        // Not set, the off text is the same with debugging off or on.
        assertEquals(
            startWithoutWifiSummary(UiState(startWithoutWifi = false)),
            startWithoutWifiSummary(UiState(startWithoutWifi = false, debuggingOff = true)),
        )
    }

    /** Since 1.5 Wireless debugging is off while JemRec runs, so no choice
     *  names it among what it switches off (the user's pick, 2026-11-21);
     *  the footer says why, and the case left - one switched on by hand. */
    @Test fun noChoiceNamesWirelessDebuggingAndTheFooterSaysWhy() {
        OffMode.entries.forEach { mode ->
            listOf(false, true).forEach { portSet ->
                assertTrue("$mode", offModeLines(mode, portSet).none { "Wireless" in it.second })
            }
        }
        assertEquals("Developer options", offModeLines(OffMode.HIDE_DEVELOPER_OPTIONS, false).toMap().getValue("Switches off:"))
        assertEquals("Developer options, USB debugging", offModeLines(OffMode.ALL_DEBUGGING_OFF, false).toMap().getValue("Switches off:"))
        val footer = whenOffFooter(UiState())
        assertTrue(footer.any { "Wireless debugging is off while JemRec runs" in it && "switch it on yourself" in it })
    }

    @Test fun backOnAfterAllDebuggingOffIsAnywhereWithThePort() {
        val back = { portSet: Boolean -> offModeLines(OffMode.ALL_DEBUGGING_OFF, portSet).toMap().getValue("Back on:") }
        assertTrue(back(false).startsWith("needs Wi-Fi"))
        assertTrue(back(true).startsWith("anywhere"))
        // The other two are instant anywhere already.
        assertEquals(
            offModeLines(OffMode.HIDE_DEVELOPER_OPTIONS, portSet = false),
            offModeLines(OffMode.HIDE_DEVELOPER_OPTIONS, portSet = true),
        )
    }

    @Test fun fileNamesSayWhatIsMissing() {
        assertNull(fileNamesProblem(UiState(fileNames = FileNames.Format.DATE)))
        listOf(FileNames.Format.DATE_AND_CALLER, FileNames.Format.DATE_AND_NUMBER).forEach { format ->
            assertEquals(
                "Needs your call log. Named by date and time until then.",
                fileNamesProblem(UiState(fileNames = format)),
            )
            assertNull(fileNamesProblem(UiState(fileNames = format, canReadCallLog = true)))
        }
        val honor = UiState(fileNames = FileNames.Format.HONOR, canReadCallLog = true)
        assertEquals("Not saving to ${FileNames.HONOR_FOLDER} yet", fileNamesProblem(honor))
        assertNull(fileNamesProblem(honor.copy(inHonorFolder = true)))
    }
}
