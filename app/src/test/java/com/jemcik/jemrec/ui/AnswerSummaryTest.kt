package com.jemcik.jemrec.ui

import com.jemcik.jemrec.answering.AnswerDiagnostics
import com.jemcik.jemrec.calls.CallRules
import com.jemcik.jemrec.text.EnglishText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

/** The answering machine's row in Settings, and why its switch may be off. */
class AnswerSummaryTest {
    @get:Rule val english = EnglishText()

    private val passed = AnswerDiagnostics.StageOne(permissions = true, inCallMusic = true, screening = false, describe = "")
    private val failed = passed.copy(inCallMusic = false)

    @Test fun theRowSaysWhatItDoes() {
        assertEquals("Off", answerSummary(AnswerUi()))
        assertEquals(
            "After 20 seconds - not tested on this phone yet",
            answerSummary(AnswerUi(enabled = true, stageOne = passed)),
        )
        assertEquals(
            "After 10 seconds",
            answerSummary(AnswerUi(enabled = true, delay = 10, results = mapOf("2G" to AnswerDiagnostics.Verdict.LIKELY))),
        )
        assertEquals("Not available on this phone", answerSummary(AnswerUi(stageOne = failed)))
        assertEquals("Paused after an emergency call", answerSummary(AnswerUi(enabled = true, pausedUntil = 1L)))
        // Off, it is just off.
        assertEquals("Off", answerSummary(AnswerUi(pausedUntil = 1L)))
    }

    private val told = UiState(canReadCallLog = true, canReadContacts = true)
    private val atOnce = AnswerUi(enabled = true, strangersAtOnce = true, results = mapOf("2G" to AnswerDiagnostics.Verdict.WORKS))

    /** The row says what happens to a stranger now, not only what was chosen. */
    @Test fun theStrangersRowSaysWhatHappensToThem() {
        fun said(a: AnswerUi, state: UiState) = strangersSummary(a, state).let { it.text to it.problem }
        assertEquals("The same delay" to false, said(AnswerUi(), told))
        assertEquals("The same delay" to false, said(AnswerUi(), UiState()))
        assertEquals("At once" to false, said(atOnce, told))
        val needs = "Needs your call log and contacts. The same delay until then." to true
        // Contacts left out too: any caller may be one, so none is answered.
        assertEquals(
            "Needs your call log and contacts. Not answered until then." to true,
            said(AnswerUi(enabled = true, strangersAtOnce = true), UiState(ruleContacts = CallRules.Contacts.NONE)),
        )
        assertEquals(needs, said(atOnce, UiState()))
        assertEquals(needs, said(atOnce, told.copy(canReadCallLog = false)))
        assertEquals(needs, said(atOnce, told.copy(canReadContacts = false)))
        val leftOut = "Not answered: Whose calls to record leaves them out" to false
        assertEquals(leftOut, said(atOnce, told.copy(ruleOtherNumbers = false)))
        assertEquals(leftOut, said(AnswerUi(), told.copy(ruleOtherNumbers = false)))
    }

    /** And the summaries say "at once" only where it is so. */
    @Test fun strangersAtOnceIsSaidOnlyWhereItIsSo() {
        assertEquals("After 20 seconds, callers you don't know at once", answerSummary(atOnce, strangersAtOnce(atOnce, told)))
        assertEquals(
            "After 20 seconds, callers you don't know at once - not tested on this phone yet",
            answerSummary(atOnce.copy(results = emptyMap()), strangersAtOnce = true),
        )
        assertEquals("Off", answerSummary(atOnce.copy(enabled = false), strangersAtOnce = true))
        for (state in listOf(
            UiState(), told.copy(canReadCallLog = false), told.copy(canReadContacts = false), told.copy(ruleOtherNumbers = false),
        )) {
            assertEquals("After 20 seconds", answerSummary(atOnce, strangersAtOnce(atOnce, state)))
        }
        assertEquals("After 20 seconds", answerSummary(atOnce, strangersAtOnce(atOnce.copy(strangersAtOnce = false), told)))
    }

    /** Cleared by an update, it says so - not "not tested" - until a test is
     *  filed again. */
    @Test fun testsAnUpdateClearedAreSaidSo() {
        assertEquals(
            "After 20 seconds - test again after the update",
            answerSummary(AnswerUi(enabled = true, cleared = AnswerDiagnostics.Cleared.ROUTES)),
        )
        assertEquals(
            "After 20 seconds - test again after the update",
            answerSummary(
                AnswerUi(enabled = true, results = mapOf("2G" to AnswerDiagnostics.Verdict.WORKS), cleared = AnswerDiagnostics.Cleared.VOLTE),
            ),
        )
        assertEquals("Not tested on this phone yet", testedSummary(AnswerUi()))
        assertEquals("Works on 2G", testedSummary(AnswerUi(results = mapOf("2G" to AnswerDiagnostics.Verdict.WORKS))))
        assertEquals(
            "Works on 2G. Your VoLTE test was cleared by an update: test it again",
            testedSummary(AnswerUi(results = mapOf("2G" to AnswerDiagnostics.Verdict.WORKS), cleared = AnswerDiagnostics.Cleared.VOLTE)),
        )
        assertEquals(
            "Your VoLTE test was cleared by an update: test it again",
            testedSummary(AnswerUi(cleared = AnswerDiagnostics.Cleared.VOLTE)),
        )
        assertEquals(
            "Your tests were cleared by an update: test again",
            testedSummary(AnswerUi(cleared = AnswerDiagnostics.Cleared.ROUTES)),
        )
    }

    /** What 1.0's step clears, from the stored preferences. */
    @Test fun theVolteStepClearsTheResultItsMarkAndItsQuestion() {
        assertEquals(
            listOf("answer_result_VoLTE", "answer_mixer_VoLTE", "answer_test"),
            AnswerDiagnostics.volteKeys(
                mapOf("answer_result_VoLTE" to "WORKS", "answer_mixer_VoLTE" to true, "answer_test" to "asking VoLTE", "answer_result_2G" to "WORKS"),
            ),
        )
        assertEquals(listOf<String>(), AnswerDiagnostics.volteKeys(mapOf("answer_result_2G" to "WORKS", "answer_test" to "asking 2G")))
        assertEquals(listOf<String>(), AnswerDiagnostics.volteKeys(mapOf("answer_test" to "armed 1 1793000000000")))
        assertEquals(listOf("answer_result_VoLTE"), AnswerDiagnostics.volteKeys(mapOf("answer_result_VoLTE" to "FAILS")))
    }

    @Test fun theSwitchWaitsForTheChecksTrackingAndAGreeting() {
        assertEquals("Run the checks below first", AnswerUi().blocked)
        assertEquals("This phone failed the checks below", AnswerUi(stageOne = failed).blocked)
        assertEquals("Needs exact call tracking, in Settings", AnswerUi(stageOne = passed, callTracking = false).blocked)
        assertEquals("Add a greeting first", AnswerUi(stageOne = passed).blocked)
        assertNull(AnswerUi(stageOne = passed, greetingSeconds = 6.0).blocked)
    }

    @Test fun theCarriersTimerIsReadOnlyWhenOn() {
        assertEquals(25, AnswerUi(carrier = "on 25 *8250").carrierSeconds)
        assertNull(AnswerUi(carrier = "off 0").carrierSeconds)
        assertNull(AnswerUi(carrier = "error 3").carrierSeconds)
        assertNull(AnswerUi().carrierSeconds)
    }

    /**
     * The screen's times - a test call's "until", the end of a pause after an
     * emergency call - in Latin digits and English words, as the rest of the
     * app writes them: in the phone's language they came out in digits the
     * looks' fonts do not have (Arabic, Persian), or a month in another
     * language inside English text (Ukrainian).
     */
    @Test fun timesAreWrittenAsTheRestOfTheAppsAreInAnyLanguage() {
        val locale = Locale.getDefault()
        val zone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            for (language in listOf("ar", "fa", "uk")) {
                Locale.setDefault(Locale.forLanguageTag(language))
                // 3 November 2026, 14:30 UTC.
                assertEquals(language, "14:30", timeOfDay(1_793_716_200_000L))
                assertEquals(language, "3 Nov at 14:30", pauseEnd(1_793_716_200_000L))
                // The greeting's take, counting.
                assertEquals(language, "12 s", takeSeconds(12_400L))
            }
        } finally {
            Locale.setDefault(locale)
            TimeZone.setDefault(zone)
        }
    }
}
