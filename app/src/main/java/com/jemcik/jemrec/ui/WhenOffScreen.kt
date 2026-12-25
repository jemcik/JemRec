package com.jemcik.jemrec.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jemcik.jemrec.R
import com.jemcik.jemrec.recorder.OffMode
import com.jemcik.jemrec.text.words

/** A choice's name: the row in Settings shows it as the setting's value, the
 *  screen as the choice - one wording, so the two cannot drift. */
internal fun offModeTitle(mode: OffMode): String = when (mode) {
    OffMode.KEEP_DEBUGGING -> words(R.string.settings_off_keep)
    OffMode.HIDE_DEVELOPER_OPTIONS -> words(R.string.settings_off_hide)
    OffMode.ALL_DEBUGGING_OFF -> words(R.string.settings_off_all)
}

/**
 * Each choice's two facts, worded the same way for all three so they read
 * across: what goes off with JemRec, and what turning it back on takes. The
 * user read an earlier draft three times and could not tell the second choice
 * from the third (2026-10-26) - one said "Wireless debugging goes off too",
 * the other "All of it" - and the difference is exactly these two lines.
 * Wireless debugging is named in none of them since 1.5: it is off already
 * while JemRec runs (Revive.askWirelessOff), and the footer says so - with
 * the one case left, a Wireless debugging the user switched on, which the
 * last two still switch off (DebugSwitchesOff.switchOff). [portSet]: adbd is
 * on Start without Wi-Fi's port, so the third comes back with no Wi-Fi too.
 * Until 1.14 the third's also said "No answering machine until then", which
 * took it to four lines at 360 dp, past Material's three (SettingsLinesTest):
 * turning off away from Wi-Fi asks first, and says so (TurnOffAwayFromWifiDialog).
 */
internal fun offModeLines(mode: OffMode, portSet: Boolean): List<Pair<String, String>> = when (mode) {
    OffMode.KEEP_DEBUGGING -> listOf(
        words(R.string.settings_off_label_switches) to words(R.string.settings_off_switches_nothing),
        words(R.string.settings_off_label_back) to words(R.string.settings_off_back_instantly),
    )
    OffMode.HIDE_DEVELOPER_OPTIONS -> listOf(
        words(R.string.settings_off_label_switches) to words(R.string.settings_off_switches_hide),
        words(R.string.settings_off_label_back) to words(R.string.settings_off_back_instantly),
    )
    OffMode.ALL_DEBUGGING_OFF -> listOf(
        words(R.string.settings_off_label_switches) to words(R.string.settings_off_switches_all),
        words(R.string.settings_off_label_back) to
            words(if (portSet) R.string.settings_off_back_anywhere else R.string.settings_off_back_wifi),
    )
}

/**
 * When JemRec is off (DebugSwitchesOff): what else goes off with it, for the
 * apps - banking ones mostly - that will not open while Developer options or
 * debugging is on (issue #37). Picked in place, as Android's settings
 * guidelines allow a single choice on a screen of its own. And whether a
 * JemRec left off says so after an hour (OffReminder).
 */
@Composable
fun WhenOffScreen(state: UiState, vm: MainViewModel, modifier: Modifier = Modifier) {
    Column(modifier) {
        // One group to TalkBack, as the choice dialogs' radios are: it then
        // says "1 of 3" with each, so they are heard as one choice.
        Column(Modifier.selectableGroup()) {
            SettingsGroup {
                OffMode.entries.forEach { mode ->
                    row(mode) {
                        ChoiceRow(
                            title = offModeTitle(mode),
                            selected = mode == state.offMode,
                            onSelect = { vm.setOffMode(mode) },
                            lines = offModeLines(mode, state.portSet),
                        )
                    }
                }
            }
        }
        // Its own block: not a fourth choice, and it holds with any of them.
        Column(Modifier.padding(top = 16.dp)) {
            SettingsGroup {
                row {
                    SwitchRow(
                        title = words(R.string.settings_off_remind_title),
                        summary = words(R.string.settings_off_remind_summary),
                        checked = state.offReminder,
                        onCheckedChange = vm::setOffReminder,
                    )
                }
            }
        }
        SettingsFooter(*whenOffFooter(state).toTypedArray())
    }
}

/**
 * The When JemRec is off screen's footer. The port is adbd's, and adbd runs
 * while USB debugging is on: the first two choices leave it open - Hide
 * Developer options, the one tried first for a bank, included
 * (StartWithoutWifi). Said with the switch on, and with it off while the port
 * is open all the same - a computer's `adb tcpip`, or a close that did not
 * take - where pointing at the switch would contradict the lines above,
 * which say Back on: anywhere; someone else's port the same way with the
 * switch on, as it is not the switch's. Named by its number, as Settings
 * names it. The choice applies at the next off: On puts back what the last
 * off switched off, whatever this says by then.
 */
internal fun whenOffFooter(state: UiState): List<String> = listOfNotNull(
    words(R.string.settings_off_foot_banks),
    words(R.string.settings_off_foot_wireless),
    when {
        // Not "is open": with all debugging off adbd is stopped, and nothing
        // listens until On (as the Settings summary says). Someone else's
        // port first: open until a restart whatever the switch says.
        state.portSet && (!state.portOurs || !state.startWithoutWifi) ->
            state.portNumber?.let { words(R.string.settings_off_foot_port, it) } ?: words(R.string.settings_off_foot_port_unnamed)
        state.startWithoutWifi ->
            state.portNumber?.let { words(R.string.settings_off_foot_no_wifi, it) } ?: words(R.string.settings_off_foot_no_wifi_unnamed)
        else -> words(R.string.settings_off_foot_away)
    },
    if (state.enabled) null else words(R.string.settings_off_foot_next_time),
)
