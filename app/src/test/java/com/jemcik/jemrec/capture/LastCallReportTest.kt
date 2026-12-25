package com.jemcik.jemrec.capture

import com.jemcik.jemrec.calls.CallRules
import com.jemcik.jemrec.calls.CallRules.Contacts
import com.jemcik.jemrec.text.EnglishText
import com.jemcik.jemrec.ui.UiState
import com.jemcik.jemrec.ui.rulesSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LastCallReportTest {
    @get:Rule val english = EnglishText()

    private val recorder = "Recorder: build ce05cfc6\n" +
        "Last call: a phone call, incoming. Recorded for 21.5 s."

    @Test
    fun thePhoneTheSettingsAndTheRecordersAccount() {
        val text = LastCallReport.text(
            appVersion = "0.24",
            phone = "samsung SM-M346B",
            android = "Android 16 (API 36), build BP2A.250605.031",
            automatic = true,
            phoneCalls = false,
            whoseCalls = "some left out",
            messengerApps = listOf("com.google.android.apps.tachyon", "com.whatsapp"),
            tracking = true,
            answering = false,
            monoCalls = false,
            recorder = recorder,
        )
        assertEquals(
            "JemRec 0.24 - call report\n" +
                "Phone: samsung SM-M346B, Android 16 (API 36), build BP2A.250605.031\n" +
                "Settings: automatic recording on; phone calls off; whose calls to record: some left out; " +
                "messenger calls com.google.android.apps.tachyon, com.whatsapp; " +
                "exact call tracking on; answering machine off; phone calls in mono off\n" +
                recorder,
            text,
        )
    }

    @Test
    fun noRecorderToAskSaysSo() {
        val text = LastCallReport.text("0.24", "Google Pixel 9", "Android 17 (API 37), build X",
            automatic = false, phoneCalls = true, whoseCalls = "every call", messengerApps = emptyList(), tracking = false, answering = true, monoCalls = true, recorder = null)
        assertTrue(text, text.contains("Settings: automatic recording off; phone calls on; whose calls to record: every call; " +
            "messenger calls off; exact call tracking off; answering machine on; phone calls in mono on\n"))
        assertTrue(text, text.endsWith("Recorder: could not be asked - it is not running, or it is older than " +
            "this app."))
    }

    /**
     * "Every call", and "no call", exactly where Settings' own row says it,
     * however the rules are set: told one thing by the phone's owner and
     * another by the report, issue #186 would have taken as long again.
     */
    @Test
    fun whoseCallsAsSettingsSaysIt() {
        for (contacts in Contacts.entries) for (others in listOf(true, false)) for (n in 0..2) {
            for (callLog in listOf(true, false)) for (people in listOf(true, false)) {
                val state = UiState(
                    automatic = true, canReadCallLog = callLog, canReadContacts = people,
                    ruleContacts = contacts, ruleOtherNumbers = others,
                    ruleChosen = List(n) { CallRules.Chosen("$it", "$it", null) },
                )
                val allowed = callLog && people
                val said = LastCallReport.whoseCalls(automatic = true, phoneCalls = true, contacts, others, { n }, allowed)
                val case = "$contacts, others $others, $n chosen, call log $callLog, contacts $people"
                assertEquals("$case: $said", rulesSummary(state).text == "Every call", said.startsWith("every call"))
                assertEquals("$case: $said", rulesSummary(state).nothing, said == "no call")
                assertEquals(case, "asks about each", LastCallReport.whoseCalls(false, true, contacts, others, { n }, allowed))
                assertEquals(case, "not used for recording", LastCallReport.whoseCalls(true, false, contacts, others, { n }, allowed))
            }
        }
        // A stored choice that waits for access says so; none has nothing to.
        assertEquals(
            "every call (no call log or contacts access)",
            LastCallReport.whoseCalls(automatic = true, phoneCalls = true, Contacts.ONLY, true, { 1 }, allowed = false),
        )
        assertEquals("every call", LastCallReport.whoseCalls(automatic = true, phoneCalls = true, Contacts.ALL, true, { 0 }, allowed = false))
        assertEquals(
            "some left out",
            LastCallReport.whoseCalls(automatic = true, phoneCalls = true, Contacts.ALL_BUT, true, { 2 }, allowed = true),
        )
    }
}
