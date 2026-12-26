package com.jemcik.jemrec.answering

import com.jemcik.jemrec.answering.AnswerDiagnostics.Verdict
import com.jemcik.jemrec.capture.CaptureDaemon
import com.jemcik.jemrec.text.EnglishText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** What the diagnostics make of the recorder's measurements. */
class AnswerDiagnosticsTest {
    @get:Rule val english = EnglishText()

    /** As the Honor answered stage one, 2026-10-22. */
    private val honor = CaptureDaemon.fields(
        "DIAG 1 perms=ok incallmusic=1 screening=1 greeting=0 route=music sdk=37 voice=13 soc=SM8850 maker=HONOR model=BKQ-N49",
        "DIAG 1",
    )!!

    /** The arming a result is for, as a recorder from 0.31 names it; none
     *  from an older one, or one that is not a number. */
    @Test fun aResultNamesItsArming() {
        val result = CaptureDaemon.fields(
            "RESULT 1 state=done route=1 realms=9416 audioms=9539 tone=0 tonechunks=0 mute=1 voice=16 played=1 arming=1762000180000",
            "RESULT 1",
        )!!
        assertEquals(1762000180000L, AnswerDiagnostics.arming(result))
        assertNull(AnswerDiagnostics.arming(result - "arming"))
        assertNull(AnswerDiagnostics.arming(result + ("arming" to "x")))
    }

    @Test fun theHonorPassesTheNoCallChecks() {
        val stage = AnswerDiagnostics.stageOne(honor)
        assertTrue(stage.possible)
        assertNull(stage.problem)
        assertEquals("HONOR BKQ-N49 (SM8850) Android API 37", stage.describe)
    }

    @Test fun noInCallMusicAndNoScreeningIsNotAvailable() {
        val stage = AnswerDiagnostics.stageOne(honor + mapOf("incallmusic" to "0", "screening" to "0"))
        assertFalse(stage.possible)
        assertTrue(stage.problem!!.contains("no in-call music"))
        // The call-screening route alone is still worth a test call.
        assertTrue(AnswerDiagnostics.stageOne(honor + mapOf("incallmusic" to "0")).possible)
        assertFalse(AnswerDiagnostics.stageOne(honor + mapOf("perms" to "MODIFY_PHONE_STATE")).possible)
    }

    @Test fun anAudioSetupThatCouldNotBeReadIsNoNo() {
        // dumpsys failed, or printed what the check cannot read: not a
        // certain "no" that blocks the switch - the test call tells.
        val stage = AnswerDiagnostics.stageOne(honor + mapOf("incallmusic" to "-1", "screening" to "0"))
        assertTrue(stage.audioUnread)
        assertTrue(stage.possible)
        assertNull(stage.problem)
    }

    @Test fun whatTheRecorderLacksIsSaidPlainly() {
        // No mute: not a permission anyone can grant.
        assertTrue(AnswerDiagnostics.stageOne(honor + mapOf("perms" to "mute")).problem!!.contains("mute your microphone"))
        // Cannot see other apps' calls: it would refuse every ring.
        assertTrue(AnswerDiagnostics.stageOne(honor + mapOf("perms" to "calls")).problem!!.contains("never answer"))
        assertEquals(
            "The recorder lacks a permission it needs here.",
            AnswerDiagnostics.stageOne(honor + mapOf("perms" to "RECORD_AUDIO")).problem,
        )
    }

    private fun result(line: String) = CaptureDaemon.fields(line, "RESULT 1")!!

    @Test fun theHonorTestCallIsLikely() {
        // Measured on the Honor, 2026-10-22, a 2G test call: on the output,
        // 9.4 s played in 9.5 s, no tone.
        val r = result("RESULT 1 state=done route=1 realms=9416 audioms=9539 tone=0 tonechunks=0 mute=1 voice=16")
        assertEquals(Verdict.LIKELY, AnswerDiagnostics.verdict(r))
    }

    @Test fun theToneInTheRecordingProvesIt() {
        val r = result("RESULT 1 state=done route=1 realms=9416 audioms=9539 tone=1 mute=1 voice=13")
        assertEquals(Verdict.WORKS, AnswerDiagnostics.verdict(r))
    }

    @Test fun eatenTooFastOrTheWrongOutputFails() {
        // The redirect route: 6.5 s of greeting gone in 3.4.
        assertEquals(Verdict.FAILS, AnswerDiagnostics.verdict(result("RESULT 1 state=done route=1 realms=3400 audioms=6500 tone=0")))
        assertEquals(Verdict.FAILS, AnswerDiagnostics.verdict(result("RESULT 1 state=done route=0 realms=9400 audioms=9500 tone=0")))
        // The route is unknown off the in-call music route: pace decides.
        assertEquals(Verdict.LIKELY, AnswerDiagnostics.verdict(result("RESULT 1 state=done route=-1 realms=9400 audioms=9500 tone=0")))
    }

    @Test fun aMuteThatDidNotHoldFails() {
        // The recorder hung up as the mute failed: nothing else was measured,
        // and the caller would have heard the room.
        val r = result("RESULT 1 state=done route=-1 realms=0 audioms=0 tone=0 tonechunks=0 mute=0 voice=16 played=-1")
        assertEquals(Verdict.FAILS, AnswerDiagnostics.verdict(r))
    }

    @Test fun aGreetingThatCouldNotPlayFails() {
        assertEquals(Verdict.FAILS, AnswerDiagnostics.verdict(result("RESULT 1 state=done route=-1 realms=0 audioms=0 played=0")))
    }

    @Test fun aTestThatNeverPlayedIsInconclusive() {
        assertEquals(Verdict.INCONCLUSIVE, AnswerDiagnostics.verdict(result("RESULT 1 state=done route=-1 realms=0 audioms=0")))
    }

    @Test fun callTypesByNetwork() {
        assertEquals("2G", AnswerDiagnostics.callType(16, -1))
        assertEquals("3G", AnswerDiagnostics.callType(3, -1))
        assertEquals("VoLTE", AnswerDiagnostics.callType(13, -1))
        assertEquals("Wi-Fi Calling", AnswerDiagnostics.callType(18, -1))
        assertEquals("VoNR", AnswerDiagnostics.callType(20, -1))
        assertEquals("an unknown call type", AnswerDiagnostics.callType(-1, -1))
    }

    /** Telecom's Wi-Fi mark names the call whatever the voice network type
     *  says - a Galaxy S23 said LTE (13) for a call on Wi-Fi - and its
     *  absence takes nothing away: the voice type says, as before. */
    @Test fun aCallTelecomMarkedWifiIsWifiCalling() {
        assertEquals("Wi-Fi Calling", AnswerDiagnostics.callType(13, 1))
        assertEquals("Wi-Fi Calling", AnswerDiagnostics.callType(-1, 1))
        assertEquals("VoLTE", AnswerDiagnostics.callType(13, 0))
        assertEquals("2G", AnswerDiagnostics.callType(16, 0))
        assertEquals("Wi-Fi Calling", AnswerDiagnostics.callType(18, 0))
        assertEquals("VoLTE", AnswerDiagnostics.callType(13, 2))
    }

    @Test fun theSummarySaysWhatWasTested() {
        assertNull(AnswerDiagnostics.summary(emptyMap()))
        assertEquals(
            "Works on 2G; Very likely works on VoLTE",
            AnswerDiagnostics.summary(mapOf("VoLTE" to Verdict.LIKELY, "2G" to Verdict.WORKS)),
        )
        // One clause per verdict, in the verdicts' order, whatever the map's.
        assertEquals(
            "Works on 2G, VoLTE and Wi-Fi Calling; Does not work on 3G",
            AnswerDiagnostics.summary(
                mapOf("Wi-Fi Calling" to Verdict.WORKS, "3G" to Verdict.FAILS, "VoLTE" to Verdict.WORKS, "2G" to Verdict.WORKS),
            ),
        )
        assertEquals(
            "Test on VoNR did not finish",
            AnswerDiagnostics.summary(mapOf("VoNR" to Verdict.INCONCLUSIVE)),
        )
        assertEquals(
            "Very likely works on 2G and VoLTE; Tests on VoNR and Wi-Fi Calling did not finish",
            AnswerDiagnostics.summary(
                mapOf(
                    "VoNR" to Verdict.INCONCLUSIVE, "VoLTE" to Verdict.LIKELY,
                    "Wi-Fi Calling" to Verdict.INCONCLUSIVE, "2G" to Verdict.LIKELY,
                ),
            ),
        )
    }

    @Test fun theReportHoldsNothingAboutCalls() {
        val report = AnswerDiagnostics.report("perms=ok incallmusic=1", mapOf("2G" to Verdict.WORKS), "music", "0.17")
        assertTrue(report.contains("0.17"))
        assertTrue(report.contains("Test call on 2G: WORKS"))
        assertTrue(report.contains("incallmusic=1"))
        // Which tests went to a call through the mixer, whose route is not the one above.
        val both = AnswerDiagnostics.report(
            null, mapOf("VoLTE" to Verdict.WORKS, "Wi-Fi Calling" to Verdict.WORKS), "music", "0.31",
            setOf("Wi-Fi Calling"),
        )
        assertTrue(both, both.contains("Test call on VoLTE: WORKS\n"))
        assertTrue(both, both.endsWith("Test call on Wi-Fi Calling: WORKS (through the mixer)"))
    }

    private fun line(text: String): Map<String, String> =
        text.split(' ').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }

    private val done = "state=done route=1 realms=4000 audioms=4000 tone=0 tonechunks=0 mute=1 voice=13 played=1"

    /** What a test call says of a message's recording (1.15): a stop first,
     *  then the caller's sound after the beep; nothing from a recorder that
     *  does not say, nor of an outgoing test with no sound, where nobody was
     *  asked to speak. */
    @Test fun aTestSaysWhetherAMessageWouldBeRecorded() {
        assertNull(AnswerDiagnostics.messages(line(done), true, "stereo"))
        assertEquals(
            AnswerDiagnostics.Messages(AnswerDiagnostics.MessageCheck.STOPPED, "stereo"),
            AnswerDiagnostics.messages(line("$done lost=1 aftersound=900 form=stereo"), true, "mono"),
        )
        // No audio at all: the form the setting asked for.
        assertEquals(
            AnswerDiagnostics.Messages(AnswerDiagnostics.MessageCheck.STOPPED, "mono"),
            AnswerDiagnostics.messages(line("$done lost=1 aftersound=-1 form=none"), false, "mono"),
        )
        assertEquals(
            AnswerDiagnostics.Messages(AnswerDiagnostics.MessageCheck.RECORDED, "mono"),
            AnswerDiagnostics.messages(line("$done lost=0 aftersound=500 form=mono"), true, "mono"),
        )
        assertEquals(
            AnswerDiagnostics.Messages(AnswerDiagnostics.MessageCheck.NONE, "stereo"),
            AnswerDiagnostics.messages(line("$done lost=0 aftersound=480 form=stereo"), true, "stereo"),
        )
        // An outgoing test: sound says recorded, none says nothing.
        assertEquals(
            AnswerDiagnostics.MessageCheck.RECORDED,
            AnswerDiagnostics.messages(line("$done lost=0 aftersound=8000 form=stereo"), false, "stereo")?.check,
        )
        assertNull(AnswerDiagnostics.messages(line("$done lost=0 aftersound=0 form=stereo"), false, "stereo"))
        // No beep, or the call not over when read.
        assertNull(AnswerDiagnostics.messages(line("$done lost=0 aftersound=-1 form=stereo"), true, "stereo"))
        assertNull(AnswerDiagnostics.messages(line("$done lost=-1 aftersound=-1 form=none"), true, "stereo"))
    }

    private fun msgs(check: AnswerDiagnostics.MessageCheck, form: String) = AnswerDiagnostics.Messages(check, form)

    /** The Messages row: what the test found, and the switch the other way;
     *  none to name through the mixer or where mono was refused; gone once
     *  the switch no longer asks the form tested. */
    @Test fun theMessagesRowNamesTheSwitchToTry() {
        val stopped = AnswerDiagnostics.MessageCheck.STOPPED
        val none = AnswerDiagnostics.MessageCheck.NONE
        val problem = AnswerDiagnostics::MessagesProblem
        assertEquals(
            problem("Recording stopped in the VoLTE test. Switch on Phone calls in mono, then test again.", true),
            AnswerDiagnostics.messagesProblem(mapOf("VoLTE" to msgs(stopped, "stereo")), emptySet(), monoNow = false),
        )
        assertEquals(
            problem("Silent after your greeting in the 2G test. If the caller spoke, switch off Phone calls in mono.", true),
            AnswerDiagnostics.messagesProblem(mapOf("2G" to msgs(none, "mono")), emptySet(), monoNow = true),
        )
        assertEquals(
            problem("Recording stopped in the VoLTE test, and this phone would not record it in mono.", false),
            AnswerDiagnostics.messagesProblem(mapOf("VoLTE" to msgs(stopped, "stereo-refused")), emptySet(), monoNow = true),
        )
        assertEquals(
            problem("Silent after your greeting in the Wi-Fi test. Phone calls in mono is not used for these calls.", false),
            AnswerDiagnostics.messagesProblem(
                mapOf("Wi-Fi Calling" to msgs(none, "stereo")), setOf("Wi-Fi Calling"), monoNow = false,
            ),
        )
        assertEquals(
            problem("Recording stopped in the ? test. Switch on Phone calls in mono, then test again.", true),
            AnswerDiagnostics.messagesProblem(mapOf("an unknown call type" to msgs(stopped, "stereo")), emptySet(), monoNow = false),
        )
        // Switched since: the next test tells.
        assertNull(AnswerDiagnostics.messagesProblem(mapOf("VoLTE" to msgs(stopped, "stereo")), emptySet(), monoNow = true))
        assertNull(AnswerDiagnostics.messagesProblem(mapOf("VoLTE" to msgs(stopped, "stereo-refused")), emptySet(), monoNow = false))
        // Recorded: nothing to say; a type that failed is said beside it.
        assertNull(
            AnswerDiagnostics.messagesProblem(
                mapOf("VoLTE" to msgs(AnswerDiagnostics.MessageCheck.RECORDED, "stereo")), emptySet(), false,
            ),
        )
        assertTrue(
            AnswerDiagnostics.messagesProblem(
                mapOf("2G" to msgs(AnswerDiagnostics.MessageCheck.RECORDED, "stereo"), "VoLTE" to msgs(none, "stereo")),
                emptySet(), false,
            )!!.text.contains("VoLTE"),
        )
        assertNull(AnswerDiagnostics.messagesProblem(emptyMap(), emptySet(), false))
    }

    /** A newer test's own result wins; a stop is dropped once a newer test
     *  ran through, though it could not judge the caller's sound; a silence
     *  stays then, and anything stays where the recorder said nothing. */
    @Test fun aStopIsForgottenOnceANewerTestRanThrough() {
        val stopped = msgs(AnswerDiagnostics.MessageCheck.STOPPED, "stereo")
        val none = msgs(AnswerDiagnostics.MessageCheck.NONE, "stereo")
        val recorded = msgs(AnswerDiagnostics.MessageCheck.RECORDED, "mono")
        assertEquals(recorded, AnswerDiagnostics.messagesAfter(stopped, recorded, "0"))
        assertNull(AnswerDiagnostics.messagesAfter(stopped, null, "0"))
        assertEquals(none, AnswerDiagnostics.messagesAfter(none, null, "0"))
        assertEquals(stopped, AnswerDiagnostics.messagesAfter(stopped, null, null))
        assertEquals(stopped, AnswerDiagnostics.messagesAfter(stopped, null, "-1"))
        assertNull(AnswerDiagnostics.messagesAfter(null, null, "0"))
    }

    @Test fun theReportSaysWhatTheTestFoundOfAMessage() {
        val report = AnswerDiagnostics.report(
            null, mapOf("2G" to Verdict.WORKS, "VoLTE" to Verdict.INCONCLUSIVE), "music", "1.15", emptySet(),
            mapOf(
                "2G" to msgs(AnswerDiagnostics.MessageCheck.RECORDED, "stereo"),
                "VoLTE" to msgs(AnswerDiagnostics.MessageCheck.STOPPED, "stereo"),
            ),
        )
        assertTrue(report, report.contains("Test call on 2G: WORKS; caller's side after the greeting recorded (stereo)\n"))
        assertTrue(report, report.endsWith("Test call on VoLTE: INCONCLUSIVE; recording stopped (stereo)"))
    }

    @Test fun theSimListParses() {
        val sims = CaptureDaemon.parseSims("SIMS default=8938003 8938003|Kyivstar 8938005|life:)")!!
        assertEquals("8938003", sims.defaultId)
        assertEquals(listOf("8938003" to "Kyivstar", "8938005" to "life:)"), sims.all)
        assertNull(CaptureDaemon.parseSims(null))
        assertEquals(CaptureDaemon.Sims(null, emptyList()), CaptureDaemon.parseSims("SIMS default="))
    }
}
