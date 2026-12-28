package com.jemcik.jemrec.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jemcik.jemrec.answering.AnswerDiagnostics
import com.jemcik.jemrec.answering.AnswerDiagnostics.MessageCheck
import com.jemcik.jemrec.answering.AnswerDiagnostics.Messages
import com.jemcik.jemrec.answering.AnswerDiagnostics.Verdict
import com.jemcik.jemrec.calls.VoipApps
import com.jemcik.jemrec.recorder.OffMode
import com.jemcik.jemrec.setup.Setup
import com.jemcik.jemrec.system.AutoStart
import com.jemcik.jemrec.ui.AnswerUi
import com.jemcik.jemrec.ui.ChoiceRow
import com.jemcik.jemrec.ui.SettingsGroup
import com.jemcik.jemrec.ui.SettingsIcons
import com.jemcik.jemrec.ui.SettingsRow
import com.jemcik.jemrec.ui.SwitchRow
import com.jemcik.jemrec.ui.UiState
import com.jemcik.jemrec.ui.grantProblem
import com.jemcik.jemrec.ui.keepPairedSummary
import com.jemcik.jemrec.ui.offModeLines
import com.jemcik.jemrec.ui.startWithoutWifiSummary
import com.jemcik.jemrec.ui.surviveSummary
import com.jemcik.jemrec.ui.testedSummary
import com.jemcik.jemrec.ui.theme.Look
import com.jemcik.jemrec.ui.theme.LookChoice
import com.jemcik.jemrec.text.SwitchedText
import com.jemcik.jemrec.text.TextFiles
import com.jemcik.jemrec.text.Words
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

/**
 * Every way the settings' longer lines can read, each drawn in its kind of
 * row at 360 dp in every look and held to Material's three lines
 * (SUMMARY_TAG): the screen tests' own check (ScreenTest.snap) sees only the
 * states they draw. Start without Wi-Fi's ran to seven lines at 360 dp (1.10's
 * review round 2), and 27 screen tests found lines past three when the check
 * came in (1.14). A switch row is drawn with its icon, the narrower case, and
 * a messenger's with its 40 dp app icon; the numbers at their longest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36], qualifiers = ScreenTest.PHONE)
class SettingsLinesTest : ScreenTest() {

    private val port = 65_535
    private val off = UiState(portNumber = port, ownPort = port)
    private val startWithoutWifi get() = listOf(
        off.copy(portSet = true, portOurs = true, portCloseFailed = true, debuggingOff = true),
        off.copy(portSet = true, portOurs = true, portCloseFailed = true),
        off.copy(portSet = true, portOurs = true, debuggingOff = true),
        off.copy(portSet = true, portOurs = true),
        off.copy(portSet = true, debuggingOff = true),
        off.copy(portSet = true),
        off,
        off.copy(startWithoutWifi = true, portSet = true, portOurs = true, debuggingOff = true),
        off.copy(startWithoutWifi = true, portSet = true, portOurs = true),
        off.copy(startWithoutWifi = true, portFailed = true),
        off.copy(startWithoutWifi = true),
    ).map(::startWithoutWifiSummary)

    /** Android's limit at its most digits the setting takes in practice. */
    private val keepPaired get() = listOf(
        UiState(keepPairedRefused = true),
        UiState(keepPairedWaiting = true),
        UiState(pairingKept = true, keepPairedWaiting = false),
        UiState(pairingKept = true),
        UiState(pairingDays = 365),
    ).map(::keepPairedSummary)

    private val switches get() = startWithoutWifi + keepPaired + Setup.GrantProblem.entries.map(::grantProblem)

    private val messengers get() = VoipApps.KNOWN.mapNotNull { it.note }

    private val answering get() = listOf(
        // The realistic most: three call types, each its own verdict.
        testedSummary(AnswerUi(results = mapOf("2G" to Verdict.WORKS, "VoLTE" to Verdict.LIKELY, "Wi-Fi Calling" to Verdict.FAILS))),
        testedSummary(
            AnswerUi(
                results = mapOf("2G" to Verdict.WORKS, "Wi-Fi Calling" to Verdict.FAILS),
                cleared = AnswerDiagnostics.Cleared.VOLTE,
            ),
        ),
        testedSummary(AnswerUi(cleared = AnswerDiagnostics.Cleared.ROUTES)),
    ) + listOf(
        AnswerDiagnostics.StageOne(permissions = false, inCallMusic = true, screening = false, describe = "", missing = "mute"),
        AnswerDiagnostics.StageOne(permissions = false, inCallMusic = true, screening = false, describe = "", missing = "calls"),
        AnswerDiagnostics.StageOne(permissions = false, inCallMusic = true, screening = false, describe = ""),
        AnswerDiagnostics.StageOne(permissions = true, inCallMusic = false, screening = false, describe = ""),
    ).map { checkNotNull(it.problem) }

    /** What a test found wrong with the messages, of each type of call, and
     *  what to try. */
    private val messages get() = listOf(MessageCheck.STOPPED, MessageCheck.NONE).flatMap { check ->
        listOf("mono", "stereo", "stereo-refused").flatMap { form ->
            listOf("2G", "VoLTE", "Wi-Fi Calling", "an unknown call type").flatMap { call ->
                listOf(emptySet(), setOf(call)).map { mixer ->
                    val problem = AnswerDiagnostics.messagesProblem(mapOf(call to Messages(check, form)), mixer, monoNow = form != "stereo")
                    checkNotNull(problem).text
                }
            }
        }
    }.distinct()

    private val plain get() = answering + messages +
        (listOf("com.hihonor.systemmanager", "com.miui.securitycenter", "com.coloros.safecenter", "com.vivo.permissionmanager", "com.samsung.android.lool")
            .map { checkNotNull(AutoStart.labelFor(it)) } + AutoStart.ANY_LABEL).map(::surviveSummary)

    private val choices get() = OffMode.entries.flatMap { mode -> listOf(false, true).map { offModeLines(mode, it) } }.distinct()

    private fun draw(look: Look) {
        // In a group, on a page with the app's 16 dp all round (MainScreen),
        // as every settings screen draws its rows: drawn bare, a row was
        // 32 dp wider, and lines measured at three here were four there.
        show(look = LookChoice(look)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                SettingsGroup {
                    switches.forEach { row { Switch(it) } }
                    messengers.forEach {
                        row {
                            SwitchRow(title = "imo", checked = true, onCheckedChange = {}, summary = it, leading = { Box(Modifier.size(40.dp)) })
                        }
                    }
                    plain.forEach { row { SettingsRow(title = "Test call", summary = it, icon = SettingsIcons.WifiOff) } }
                    choices.forEach { row { ChoiceRow(title = "Turn all debugging off", selected = true, onSelect = {}, lines = it) } }
                }
            }
        }
    }

    @Composable
    private fun Switch(summary: String) =
        SwitchRow(title = "Start without Wi-Fi", checked = true, onCheckedChange = {}, summary = summary, icon = SettingsIcons.WifiOff)

    private fun check(look: Look) {
        draw(look)
        val all = switches.size + messengers.size + plain.size + choices.size
        val long = mutableListOf<String>()
        for (language in listOf(SwitchedText.Shown.English) + TextFiles.languages.map(SwitchedText.Shown::Translated)) {
            switched!!.shown = language
            compose.waitForIdle()
            val lines = summaryLines()
            assertEquals("every line drawn", all, lines.size)
            if (Words.language in TextFiles.RIGHT_TO_LEFT) assertEquals(emptyList<String>(), outOfOrder())
            long += lines.filter { it.second > 3 }.map { "$language, ${it.second}: ${it.first}" }
        }
        assertTrue("$look: past three lines:\n" + long.joinToString("\n"), long.isEmpty())
    }

    @Test fun memo() = check(Look.MEMO)

    @Test fun deck() = check(Look.DECK)

    @Test fun multitrack() = check(Look.MULTITRACK)
}
