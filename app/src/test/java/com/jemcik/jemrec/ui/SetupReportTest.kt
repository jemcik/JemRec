package com.jemcik.jemrec.ui

import com.jemcik.jemrec.adb.AdbTransport
import com.jemcik.jemrec.adb.AdbdCheck
import com.jemcik.jemrec.adb.AdbdFinder
import com.jemcik.jemrec.adb.LoopbackProbe
import com.jemcik.jemrec.setup.SetupStep
import com.jemcik.jemrec.system.AdbdState
import com.jemcik.jemrec.system.GlobalSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Setup's Copy a report (#140, whose report came empty): what a phone stuck
 * on Finish connecting would hand over, and nothing personal in it.
 */
class SetupReportTest {

    private val stuck = AdbTransport.Attempt(
        atMs = 1_000_000,
        outcome = AdbTransport.ConnectOutcome.NOT_FOUND,
        found = AdbdFinder.Found(
            null, null,
            listOf(AdbdFinder.Candidate(36_467, AdbdCheck.Answer.CLOSED)),
            LoopbackProbe.Result(null, 28_232, 1, 0, 1_219),
        ),
        port = 0,
        failure = null,
        classic = listOf(AdbTransport.ClassicTry(5_555, "ConnectException: failed to connect to /127.0.0.1 (port 5555): ECONNREFUSED")),
    )

    private val allOn = SetupReport.Read("1", "1", "1", AdbdState.State.RUNNING, markedHiding = false)

    private fun report(
        attempts: List<AdbTransport.Attempt>,
        finishFailed: String? = null,
        step: SetupStep = SetupStep.NEEDS_CONNECTION,
        usb: GlobalSettings.Reading = GlobalSettings.Reading.ON,
        wireless: GlobalSettings.Reading = GlobalSettings.Reading.ON,
        read: SetupReport.Read = allOn,
    ) = SetupReport.text(
        appVersion = "1.9",
        phone = "motorola motorola edge 50 neo",
        android = "Android 15 (API 35), build V1UI35H.11-27-5",
        step = step,
        paired = true,
        usb = usb,
        wireless = wireless,
        onWifi = true,
        finishFailed = finishFailed,
        attempts = attempts,
        nowMs = 1_012_000,
        read = read,
    )

    @Test fun aPhoneStuckOnFinishConnecting() {
        assertEquals(
            """
            JemRec 1.9 - setup report
            Phone: motorola motorola edge 50 neo, Android 15 (API 35), build V1UI35H.11-27-5
            Step: NEEDS_CONNECTION, paired
            Switches: USB debugging on, Wireless debugging on; Wi-Fi on
            Read: development_settings_enabled=1, adb_enabled=1, adb_wifi_enabled=1; adbd running; marked as hiding Developer options: no
            Connects, newest first:
            - 12 s ago: NOT_FOUND; mDNS gave 36467 (closed); probe: 28232 ports in 1219 ms, adbd not among them, 1 other listener; port 5555: ConnectException: failed to connect to /127.0.0.1 (port 5555): ECONNREFUSED
            """.trimIndent(),
            report(listOf(stuck)),
        )
    }

    /** The same phone line as the call report (ThisPhone.line). */
    @Test fun itsPhoneLineIsTheCallReportsToo() {
        val callReport = com.jemcik.jemrec.capture.LastCallReport.text(
            "1.9", "motorola motorola edge 50 neo", "Android 15 (API 35), build V1UI35H.11-27-5",
            automatic = true, phoneCalls = true, whoseCalls = "every call", messengerApps = emptyList(), tracking = false, answering = false, monoCalls = false, recorder = null,
        )
        assertEquals(callReport.lines()[1], report(emptyList()).lines()[1])
    }

    @Test fun beforeAnyConnectAndAfterAFailedLastStep() {
        val text = report(emptyList(), finishFailed = "Android would not let JemRec change debugging settings.")
        assertEquals("Last step failed: Android would not let JemRec change debugging settings.", text.lines()[5])
        assertEquals("Connects: none yet", text.lines().last())
    }

    /** #208: a phone held on the Developer options card - the settings as
     *  JemRec is given them, unset ones said so, and the mark: never set
     *  while that card shows, as a marked phone's 0 counts as on there. */
    @Test fun aPhoneHeldOnTheDeveloperOptionsCard() {
        val text = report(
            emptyList(),
            step = SetupStep.NEEDS_DEVELOPER_OPTIONS,
            usb = GlobalSettings.Reading.UNKNOWN,
            wireless = GlobalSettings.Reading.OFF,
            read = SetupReport.Read("0", "0", null, AdbdState.State.RUNNING, markedHiding = false),
        )
        // An UNKNOWN is said as such: the cause may be Android 17, a ROM, a
        // module, or a wrong tap (review round 1).
        assertEquals("Switches: USB debugging cannot tell, Wireless debugging off; Wi-Fi on", text.lines()[3])
        assertEquals(
            "Read: development_settings_enabled=0, adb_enabled=0, adb_wifi_enabled=unset; adbd running; " +
                "marked as hiding Developer options: no",
            text.lines()[4],
        )
        assertEquals(
            "Read: development_settings_enabled=2, adb_enabled=1, adb_wifi_enabled=0; adbd stopped; " +
                "marked as hiding Developer options: yes",
            SetupReport.Read("2", "1", "0", AdbdState.State.STOPPED, markedHiding = true).line(),
        )
    }

    /** Android 17 QPR2 hides Wireless debugging too (#244). */
    @Test fun aHiddenWirelessDebuggingIsSaidAsNotTold() {
        val text = report(emptyList(), usb = GlobalSettings.Reading.UNKNOWN, wireless = GlobalSettings.Reading.UNKNOWN)
        assertEquals("Switches: USB debugging cannot tell, Wireless debugging cannot tell; Wi-Fi on", text.lines()[3])
    }

    /** The cards: a hidden switch is on where something answered for it at
     *  the last connect, and its refusal then has its own words. */
    @Test fun aHiddenSwitchIsOnForTheCardsWhereSomethingAnswered() {
        fun on(wireless: GlobalSettings.Reading, outcome: AdbTransport.ConnectOutcome) =
            UiState(wirelessDebugging = wireless, connectOutcome = outcome).wirelessDebuggingOn
        val answered = setOf(AdbTransport.ConnectOutcome.REFUSED, AdbTransport.ConnectOutcome.UNPROVED)
        for (outcome in AdbTransport.ConnectOutcome.entries) {
            assertEquals("$outcome", outcome in answered, on(GlobalSettings.Reading.UNKNOWN, outcome))
            assertTrue(on(GlobalSettings.Reading.ON, outcome))
            assertFalse(on(GlobalSettings.Reading.OFF, outcome))
        }
    }

    /** No address, no network name: the loopback's, and ports, only. */
    @Test fun nothingPersonal() {
        val text = report(listOf(stuck))
        assertFalse(text, Regex("""\b(?!127\.0\.0\.1)\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3}\b""").containsMatchIn(text))
        assertFalse(text, text.contains("adb-"))
    }
}
