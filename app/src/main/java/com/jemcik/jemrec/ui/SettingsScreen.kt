package com.jemcik.jemrec.ui

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jemcik.jemrec.R
import com.jemcik.jemrec.calls.CallRules
import com.jemcik.jemrec.calls.VoipApps
import com.jemcik.jemrec.playback.PlayThrough
import com.jemcik.jemrec.recordings.FileNames
import com.jemcik.jemrec.recordings.RecordingQuality
import com.jemcik.jemrec.recordings.Retention
import com.jemcik.jemrec.recordings.Trash
import com.jemcik.jemrec.setup.Setup
import com.jemcik.jemrec.system.AutoStart
import com.jemcik.jemrec.ui.theme.JemRecColors
import com.jemcik.jemrec.ui.theme.LocalLookChoice
import com.jemcik.jemrec.ui.theme.lookMono

/** Which of Settings' dialogs is open. Saved by name, so a rotation keeps it. */
private enum class SettingsDialog { FOLDER, FILE_NAMES, QUALITY, OLD, SHORT, TRACKING_OFF, PLAY_THROUGH }

/**
 * The things that are not the answer to "would a call be recorded right now".
 *
 * ONE SCREEN THAT CAN BE READ AT A GLANCE. It was fourteen cards, each a
 * paragraph with its control somewhere inside, about eight screens of
 * scrolling with the current values buried in the prose. Now it is Android's
 * settings list (source.android.com/docs/core/settings/settings-guidelines):
 * four groups, every row its name and what it is set to, a switch where on and
 * off is the whole question, and anything longer one tap away - a dialog for a
 * choice, a screen of its own (Whose calls to record, Messenger calls,
 * Diagnostics) where the explanation is worth keeping, in a footer there.
 *
 * Configuration only. Deleting recordings briefly lived here and should not
 * have: settings are where you change how the app behaves, not where you act
 * on its contents. Recently deleted is reached from here, beside the
 * auto-delete rules that fill it, because it is somewhere you go now and then
 * to take something back - not part of the list you use every day.
 */
@Composable
fun SettingsScreen(
    state: UiState,
    vm: MainViewModel,
    askForCallLog: () -> Unit,
    pickFolder: (android.net.Uri?) -> Unit,
    modifier: Modifier = Modifier,
) {

    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    var dialog by rememberSaveable { mutableStateOf<SettingsDialog?>(null) }
    // Read with the rest of the state, on IO (Reading): both mean resolving
    // a dozen activities through the package manager.
    val autoStart = state.autoStartLabel
    // The row a tap elsewhere sends the user to brought into view: at its
    // top Settings showed nothing of it (review round 9).
    val spots = remember { SettingsSpot.entries.associateWith { BringIntoViewRequester() } }
    // Once the row is drawn - the background's only on a phone with such a
    // screen, its name read on IO, which may land after the tap - and laid
    // out: asked before the first layout, the request does nothing (review
    // round 10; the narrowing row waits a frame the same way).
    androidx.compose.runtime.LaunchedEffect(state.settingsSpot, autoStart) {
        val spot = state.settingsSpot
        if (spot != null && (spot != SettingsSpot.BACKGROUND || autoStart != null)) {
            androidx.compose.runtime.withFrameNanos { }
            runCatching { spots.getValue(spot).bringIntoView() }
            vm.spotShown()
        }
    }
    // Left before then - no such screen on this phone: not revealed the
    // next time Settings opens.
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { vm.spotShown() } }


    if (state.confirmingReset) {
        AlertDialog(
            onDismissRequest = vm::cancelReset,
            title = { Text("Start fresh?") },
            text = {
                Text(startFreshWords(handsBack = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU))
            },
            confirmButton = {
                TextButton(onClick = { haptics.confirm(); vm.confirmReset() }) { Text("Start fresh") }
            },
            dismissButton = { TextButton(onClick = vm::cancelReset) { Text("Cancel") } },
        )
    }

    when (dialog) {
        SettingsDialog.FOLDER -> FolderDialog(
            state,
            change = { dialog = null; pickFolder(vm.folderPickerStart()) },
            useDefault = { dialog = null; vm.useDefaultFolder() },
            dismiss = { dialog = null },
        )
        SettingsDialog.FILE_NAMES -> FileNamesDialog(
            state, vm,
            allow = askForCallLog,
            chooseHonorFolder = { pickFolder(FileNames.honorFolderUri) },
            dismiss = { dialog = null },
        )
        SettingsDialog.QUALITY -> ChoiceDialog(
            title = "Quality",
            intro = "For calls recorded from now on. Recordings already made keep theirs.",
            choices = RecordingQuality.entries,
            selected = state.quality,
            label = ::qualityLabel,
            detail = ::qualityDetail,
            detailIsExample = false,
            onChoose = vm::setQuality,
            onDismiss = { dialog = null },
        )
        SettingsDialog.OLD -> ChoiceDialog(
            title = "Auto-delete old recordings",
            intro = KEPT_AND_TRASH,
            choices = Retention.AGE_CHOICES,
            selected = state.autoDeleteAfterDays,
            label = ::ageChoice,
            onChoose = { vm.setAutoDelete(afterDays = it) },
            onDismiss = { dialog = null },
            enabled = !state.busy,
        )
        SettingsDialog.SHORT -> ChoiceDialog(
            title = "Auto-delete short calls",
            intro = KEPT_AND_TRASH,
            choices = Retention.SHORT_CHOICES,
            selected = state.autoDeleteShorterThan,
            label = ::shortSummary,
            onChoose = { vm.setAutoDelete(shorterThan = it) },
            onDismiss = { dialog = null },
            enabled = !state.busy,
        )
        SettingsDialog.PLAY_THROUGH -> ChoiceDialog(
            title = "Play recordings",
            intro = "Headphones or Bluetooth, when they are in, always come first. The player's " +
                "button moves the recording playing, until the next.",
            choices = PlayThrough.entries.filter { it != PlayThrough.LOUDSPEAKER_AND_EAR || state.raiseAvailable },
            selected = state.playThrough.takeIf { it != PlayThrough.LOUDSPEAKER_AND_EAR || state.raiseAvailable }
                ?: PlayThrough.LOUDSPEAKER,
            label = { playThroughLabel(it, state.raiseAvailable) },
            detail = ::playThroughDetail,
            detailIsExample = false,
            onChoose = vm::setPlayThrough,
            onDismiss = { dialog = null },
        )
        // Exact call tracking switched off with the answering machine on: the
        // machine goes off with it, and did without a word (the user found it,
        // 2026-10-24). Asked first - Material's dialog "to provide
        // confirmation of a choice before committing to it" - with the
        // question itself as the headline and a confirm named for what it
        // does. Cancel leaves both on.
        SettingsDialog.TRACKING_OFF -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Turn off the answering machine too?") },
            text = {
                Text(
                    "The answering machine needs exact call tracking to answer calls, so it goes " +
                        "off with it. Turning tracking back on leaves the machine off: switch it on " +
                        "again in Answering machine."
                )
            },
            confirmButton = {
                TextButton(onClick = { haptics.confirm(); dialog = null; vm.setCallTracking(false) }) { Text("Turn both off") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
        null -> Unit
    }

    Column(modifier) {

        // Only while it is worth offering. Once granted there is nothing to
        // do here, and the recordings list shows the result better than a
        // settings row saying "on" ever could.
        if (!state.canReadCallLog) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.padding(bottom = 8.dp),
            ) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Show who called", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Each recording labelled with the contact's name and photo, or " +
                            "the number, and a warning if a call ever goes by unrecorded. " +
                            "Needs your call log and contacts. Applies to recordings " +
                            "you already have.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    FilledTonalButton(
                        onClick = { haptics.tap(); askForCallLog() },
                        modifier = Modifier.align(Alignment.End),
                    ) { Text("Allow") }
                }
            }
        }

        // The four settings the header marks carry its mark here, where their
        // icon would be: one function decides both (headerMark).
        val answer by vm.answer.state.collectAsState()
        // Phone calls off is said by its own row, not in the messengers' mark
        // ("MSG ONLY", too wide for it) nor by the mode's, set all the same.
        val headerFacts = rowMarks(state, answer.enabled)
        val status = rowStatus(state)
        SettingsGroup("Recording") {
            row {
                SwitchRow(
                    title = "Automatic recording",
                    summary = if (state.automatic) {
                        "Without asking"
                    } else {
                        "Asks with a notification as a call starts. Its first seconds are lost"
                    },
                    mark = headerMark(Marked.MODE, headerFacts, status),
                    checked = state.automatic,
                    onCheckedChange = vm::setAutomatic,
                )
            }
            // Ask first's, under what turns it on (CallButton). With Android's
            // permission gone it reads on, and says it is not shown: off puts
            // the words away, and on again asks for it. On, it is here in
            // Automatic recording too: its permission is, until it is off.
            if (!state.automatic || state.callButton) {
                val refused = state.callButton && !state.automatic && state.overlayAllowed == false
                row {
                    Box(Modifier.bringIntoViewRequester(spots.getValue(SettingsSpot.RECORD_BUTTON))) {
                        SwitchRow(
                            title = "Record button over calls",
                            summary = when {
                                !state.callButton -> "Asks with a button on the call screen instead of a pop-up"
                                state.automatic -> "Only while Automatic recording is off"
                                refused -> "Not shown: needs Display over other apps. Switch off and on to allow it"
                                else -> "Stays on the call screen until you answer it or the call ends"
                            },
                            summaryColor = if (refused) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            icon = SettingsIcons.RecordButton,
                            checked = state.callButton,
                            onCheckedChange = vm::setCallButton,
                        )
                    }
                }
            }
            row {
                val phone = phoneCallsSummary(state, answer.enabled)
                Box(Modifier.bringIntoViewRequester(spots.getValue(SettingsSpot.PHONE_CALLS))) {
                    SwitchRow(
                        title = "Phone calls",
                        summary = phone.text,
                        summaryColor = if (phone.nothing) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        icon = SettingsIcons.Dialpad,
                        checked = state.phoneCalls,
                        onCheckedChange = vm::setPhoneCalls,
                    )
                }
            }
            row {
                val rules = rulesSummary(state)
                SettingsRow(
                    title = "Whose calls to record",
                    summary = rules.text,
                    summaryColor = if (rules.nothing) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    icon = Icons.Filled.Person,
                    onClick = { vm.showScreen(Screen.WHOSE_CALLS) },
                )
            }
            row {
                SettingsRow(
                    title = "Answering machine",
                    summary = answerSummary(answer, strangersAtOnce(answer, state)),
                    mark = headerMark(Marked.ANSWERING, headerFacts, status),
                    onClick = { vm.showScreen(Screen.ANSWERING_MACHINE) },
                )
            }
            row {
                SettingsRow(
                    title = "Messenger calls",
                    summary = messengerSummary(state),
                    mark = headerMark(Marked.MESSENGERS, headerFacts, status),
                    onClick = { vm.showScreen(Screen.MESSENGER_CALLS) },
                )
            }
            // Telecom's own account of each call. Its switch is on unless turned
            // off, and off is exactly how JemRec worked before it. See CallTracking.
            row {
                SwitchRow(
                    title = "Exact call tracking",
                    summary = if (state.callTracking) {
                        "Starts each recording at the answer, and skips calls nobody answered"
                    } else {
                        "Recordings start when a call does, ringing included"
                    },
                    icon = Icons.Filled.Phone,
                    checked = state.callTracking,
                    // Off with the answering machine on turns that off too:
                    // asked first (SettingsDialog.TRACKING_OFF).
                    onCheckedChange = { on ->
                        if (!on && vm.trackingOffTakesTheMachine()) dialog = SettingsDialog.TRACKING_OFF else vm.setCallTracking(on)
                    },
                )
            }
        }

        SettingsGroup("Look") {
            row {
                SettingsRow(
                    title = "Theme",
                    summary = LocalLookChoice.current.let { "${lookName(it.look)} · ${lightDarkSummary(it.lightDark)}" },
                    icon = SettingsIcons.Palette,
                    onClick = { vm.showScreen(Screen.THEME) },
                )
            }
        }

        // Where recordings play (AtTheEar): only on a phone with an earpiece -
        // a tablet has none - and the earpiece at the ear only with a
        // proximity sensor to know when it is there. Both sides in both ears
        // everywhere: headphones are everywhere.
        SettingsGroup("Playing") {
            if (state.earpieceAvailable) {
                row {
                    SettingsRow(
                        title = "Play recordings",
                        summary = playThroughLabel(state.playThrough, state.raiseAvailable),
                        icon = EarpieceIcons.Ear,
                        onClick = { dialog = SettingsDialog.PLAY_THROUGH },
                    )
                }
            }
            row {
                SwitchRow(
                    title = "Both sides in both ears",
                    summary = if (state.bothEars) {
                        "Each ear hears the whole call"
                    } else {
                        "Each side of the call in its own ear, as recorded"
                    },
                    icon = SettingsIcons.Headset,
                    checked = state.bothEars,
                    onCheckedChange = vm::setBothEars,
                )
            }
        }

        SettingsGroup("Saving") {
            row {
                SettingsRow(
                    title = "Saving to",
                    summary = state.folder,
                    icon = SettingsIcons.Folder,
                    onClick = { dialog = SettingsDialog.FOLDER },
                )
            }
            row {
                val problem = fileNamesProblem(state)
                SettingsRow(
                    title = "File names",
                    summary = problem ?: fileNamesLabel(state.fileNames),
                    summaryColor = if (problem != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    icon = Icons.Filled.Edit,
                    onClick = { dialog = SettingsDialog.FILE_NAMES },
                )
            }
            row {
                SettingsRow(
                    title = "Quality",
                    summary = "${qualityLabel(state.quality)}, about ${state.quality.mbPerHour} MB an hour",
                    icon = SettingsIcons.GraphicEq,
                    onClick = { dialog = SettingsDialog.QUALITY },
                )
            }
            // Both rules off until chosen. Nothing they remove is gone: it waits
            // in Recently deleted, said in their dialogs so nobody picks a rule
            // fearing it.
            row {
                SettingsRow(
                    title = "Auto-delete old recordings",
                    summary = oldSummary(state.autoDeleteAfterDays),
                    mark = headerMark(Marked.AUTO_DELETE, headerFacts, status),
                    onClick = { dialog = SettingsDialog.OLD },
                )
            }
            row {
                SettingsRow(
                    title = "Auto-delete short calls",
                    summary = shortSummary(state.autoDeleteShorterThan),
                    icon = SettingsIcons.Timer,
                    onClick = { dialog = SettingsDialog.SHORT },
                )
            }
            row {
                SettingsRow(
                    title = "Recently deleted",
                    summary = when (val count = state.trashed.size) {
                        0 -> "Empty"
                        1 -> "1 recording, restorable for ${Trash.DAYS} days"
                        else -> "$count recordings, restorable for ${Trash.DAYS} days"
                    },
                    icon = Icons.Filled.Delete,
                    onClick = vm::showTrash,
                )
            }
        }

        SettingsGroup("Notifications and shortcuts") {
            // The notification that follows each call. Its switch is only about
            // the everyday one: a recording that came out silent is reported
            // either way, because that is the news nobody should miss.
            row {
                SwitchRow(
                    title = "Show each call when it ends",
                    summary = if (state.afterCallNotice) {
                        "A notification with Play, Share and Delete"
                    } else {
                        "Only when a recording comes out silent"
                    },
                    icon = Icons.Filled.Notifications,
                    checked = state.afterCallNotice,
                    onCheckedChange = vm::setAfterCallNotice,
                )
            }
            // The tile is the same switch as the one in the header. Android 13
            // and later can add it for the user; before that, all this row can
            // do is say where it is. Once it is in the panel the row says so -
            // it used to go on offering to add it, and a tap then met nothing,
            // because Android answers a tile already added without a word. The
            // row stays tappable: if the tile was taken out since, Android asks
            // again; if not, its answer is said back.
            row {
                SettingsRow(
                    title = "Quick Settings tile",
                    summary = when {
                        state.tileAdded -> "In your Quick Settings panel"
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                            "Turn recording on and off from the panel. Tap to add it."
                        else -> "Edit the Quick Settings panel and drag JemRec into place"
                    },
                    icon = SettingsIcons.Tile,
                    onClick = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        { addTile(context, vm::onTileAddAnswer) }
                    } else {
                        null
                    },
                )
            }
        }

        // Debugging, and what JemRec does with it: Android's reminder that it is
        // on, and what else goes off when JemRec does (issue #37).
        SettingsGroup("Debugging") {
            row {
                SettingsRow(
                    title = "When JemRec is off",
                    summary = offModeTitle(state.offMode),
                    icon = SettingsIcons.Power,
                    onClick = { vm.showScreen(Screen.WHEN_OFF) },
                )
            }
            // StartWithoutWifi. What it costs is in the summary whichever way
            // it is set: an open port is not a detail to find out later.
            row {
                Box(Modifier.bringIntoViewRequester(spots.getValue(SettingsSpot.START_WITHOUT_WIFI))) {
                    SwitchRow(
                        title = "Start without Wi-Fi",
                        summary = startWithoutWifiSummary(state),
                        summaryColor = if (startWithoutWifiFailed(state)) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        icon = SettingsIcons.WifiOff,
                        checked = state.startWithoutWifi,
                        onCheckedChange = vm::setStartWithoutWifi,
                    )
                }
            }
            // Setup's debugging question, answerable again. USB debugging is
            // not a choice while JemRec is on - the recorder needs it - so the
            // summary says what stays on whichever way the switch is set, and
            // the switch is only about Android's reminder of it. Wireless
            // debugging is on only while a start needs it (Revive.askWirelessOff).
            // See DebugNotificationCleaner.
            row {
                SwitchRow(
                    title = "Hide the debugging notification",
                    summary = state.debugNotificationProblem?.let(::grantProblem)
                        ?: "USB debugging stays on to record: an allowed computer can connect",
                    summaryColor = if (state.debugNotificationProblem != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    icon = SettingsIcons.Hidden,
                    checked = state.debugNotificationHidden,
                    onCheckedChange = vm::setHideDebugNotification,
                )
            }
            // Setup's pairing question, answerable again (KeepPaired). The
            // switch shows Android's setting as read, whoever set it.
            row {
                SwitchRow(
                    title = "Keep JemRec paired",
                    summary = keepPairedSummary(state),
                    summaryColor = if (state.keepPairedRefused) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    icon = SettingsIcons.Link,
                    checked = state.pairingKept,
                    onCheckedChange = vm::setKeepPaired,
                )
            }
        }

        // The settings themselves, taken to another phone or past a reinstall
        // (SettingsFile). With an import's list not done, how much of it is
        // left: the screen is where the user comes back to it.
        SettingsGroup("Your settings") {
            row {
                SettingsRow(
                    title = "Export or import settings",
                    summary = when (val left = if (state.settingsFile.imported != null) leftToDo(state.settingsFile.left, state, answer).size else 0) {
                        0 -> "For a new phone, or after a reinstall"
                        1 -> "1 thing left to do here"
                        else -> "$left things left to do here"
                    },
                    icon = SettingsIcons.Transfer,
                    onClick = { vm.showScreen(Screen.SETTINGS_FILE) },
                )
            }
        }

        SettingsGroup("Troubleshooting") {
            // ONLY WHERE THERE IS SOMETHING TO OPEN. On a phone with no launch
            // manager this row would be an offer to fix something that is not
            // broken, which is worse than saying nothing - so AutoStart answers
            // whether the screen exists before the row is drawn at all.
            if (autoStart != null) {
                row {
                    SettingsRow(
                        title = "Survive a restart",
                        summary = surviveSummary(autoStart),
                        icon = Icons.Filled.Refresh,
                        onClick = { AutoStart.open(context) },
                        modifier = Modifier.bringIntoViewRequester(spots.getValue(SettingsSpot.BACKGROUND)),
                    )
                }
            }
            // For a phone whose calls come out with only its owner's voice
            // (issue #145): off is how every call was recorded before 1.13.
            // And for the answering machine: on a Redmi Note 10T it worked
            // only with this on, while calls answered by hand recorded both
            // voices in stereo (discussion #74, 2026-12-01 to 12-04;
            // ARCHITECTURE) - its test call names this switch since 1.15.
            // See MonoCallsSetting for why it is a choice.
            row {
                Box(Modifier.bringIntoViewRequester(spots.getValue(SettingsSpot.MONO))) {
                    SwitchRow(
                        title = "Phone calls in mono",
                        summary = if (state.monoCalls) {
                            "Both sides in one channel. Turn off if calls come out silent"
                        } else {
                            "Turn on if phone calls have only your voice"
                        },
                        icon = SettingsIcons.CallMerge,
                        checked = state.monoCalls,
                        onCheckedChange = vm::setMonoCalls,
                    )
                }
            }
            row {
                SettingsRow(
                    title = "Diagnostics",
                    summary = recorderLine(state),
                    summaryColor = if (state.daemonRunning || state.recorderUnread) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    icon = Icons.Filled.Build,
                    onClick = { vm.showScreen(Screen.DIAGNOSTICS) },
                )
            }
            // In the destructive colour, so a glance tells it apart, and it
            // still asks before doing anything.
            row {
                SettingsRow(
                    title = "Start fresh",
                    summary = "Set JemRec up again from the first step. Your " +
                        "recordings are kept.",
                    titleColor = MaterialTheme.colorScheme.error,
                    iconTint = MaterialTheme.colorScheme.error,
                    icon = SettingsIcons.Restore,
                    // Live while the app checks: it only asks, and the
                    // yes waits its turn (START_FRESH, QUEUED).
                    onClick = vm::askReset,
                )
            }
        }

        // What is installed, and the way to the newest beside it (discussion
        // #91): JemRec asks no server itself.
        SettingsGroup("About") {
            row {
                SettingsRow(
                    title = "JemRec version",
                    summary = state.appVersion,
                    icon = Icons.Filled.Info,
                )
            }
            row {
                SettingsRow(
                    title = "Newest version",
                    summary = "On GitHub, in your browser",
                    icon = SettingsIcons.OpenInNew,
                    onClick = vm::openNewestVersion,
                )
            }
        }
    }
}

/** What auto-delete promises, said wherever one of its rules is chosen. */
private const val KEPT_AND_TRASH = "Recordings you mark to keep are never removed. " +
    "Anything removed waits in Recently deleted for ${Trash.DAYS} days first."

/** An age to choose, in the header's words for it (ageWords) - or Never. */
private fun ageChoice(days: Int): String = if (days == 0) "Never" else ageWords(days)

/** The two auto-delete rows' summaries. */
internal fun oldSummary(days: Int): String = if (days == 0) "Never" else "Older than ${ageChoice(days)}"

internal fun shortSummary(seconds: Int): String = if (seconds == 0) "Off" else "Shorter than $seconds seconds"

/** "Play recordings" in Settings' words. Without a proximity sensor the
 *  earpiece at the ear is not offered, and the default reads as the
 *  loudspeaker it is there (AtTheEar watches no sensor). */
internal fun playThroughLabel(playThrough: PlayThrough, raiseAvailable: Boolean): String = when (playThrough) {
    PlayThrough.LOUDSPEAKER -> "Loudspeaker"
    PlayThrough.LOUDSPEAKER_AND_EAR -> if (raiseAvailable) "Loudspeaker, earpiece at your ear" else "Loudspeaker"
    PlayThrough.EARPIECE -> "Earpiece"
}

/** Each choice's line in the dialog: what holding the phone does. */
private fun playThroughDetail(playThrough: PlayThrough): String = when (playThrough) {
    PlayThrough.LOUDSPEAKER -> "Holding the phone to your ear changes nothing"
    PlayThrough.LOUDSPEAKER_AND_EAR -> "Hold the phone to your ear for the earpiece, lower it for the loudspeaker"
    PlayThrough.EARPIECE -> "Never moves to the loudspeaker by itself"
}

/** Survive a restart's line, in the phone's own name for the screen it opens
 *  (AutoStart.label) - the longest, "the app's start-up settings", within
 *  three lines too (SettingsLinesTest). */
internal fun surviveSummary(autoStart: String): String =
    "Allow JemRec in $autoStart, so it starts after a reboot and keeps running"

/**
 * Why a switch that needs notification access was not turned on
 * (Setup.grantNotificationAccess), in one wording for both. It said "it
 * needs Wi-Fi" for every failure, on Wi-Fi too, where what was missing was
 * Wireless debugging, and the recorder grants it now without either.
 */
internal fun grantProblem(problem: Setup.GrantProblem): String = when (problem) {
    Setup.GrantProblem.NO_ANSWER -> "Not turned on: the recorder did not answer. Try again once it runs"
    Setup.GrantProblem.REFUSED -> "Not turned on: Android refused it"
}

/**
 * Keep JemRec paired's summary: what Android does with the pairing as the
 * switch stands, and what keeping it costs - a computer's approval is kept
 * too, and turning it off can cost the pairing at once. A choice no recorder
 * has carried out says when it will be; one the recorder could not, says so,
 * in red, until a try works.
 */
internal fun keepPairedSummary(state: UiState): String = when {
    state.keepPairedRefused -> "Could not change this: Android refused it"
    state.keepPairedWaiting == true && !state.pairingKept ->
        "Turns on when the recorder is running again"
    state.keepPairedWaiting == false && state.pairingKept ->
        "Turns off when the recorder is running again"
    // Turned off, Android deletes a pairing older than its days at once:
    // its own check runs as the setting changes (AdbDebuggingManager).
    state.pairingKept -> "Keeps every pairing and allowed computer. Off drops old ones at once"
    else -> "Android forgets JemRec's pairing ${pairingDays(state.pairingDays)} after it is made: pair again"
}

/** Settings' names for [RecordingQuality]: plain words, the rate in the detail. */
internal fun qualityLabel(quality: RecordingQuality): String = when (quality) {
    RecordingQuality.SMALLEST -> "Smallest"
    RecordingQuality.STANDARD -> "Standard"
    RecordingQuality.HIGH -> "High"
    RecordingQuality.HIGHEST -> "Highest"
}

/** What each choice costs, and the one thing the smallest gives up: in a
 *  blind test its messenger call "sounds in mono" (RecordingQuality). */
private fun qualityDetail(quality: RecordingQuality): String {
    val size = "${quality.bitRate / 1000} kbps, about ${quality.mbPerHour} MB an hour"
    return when (quality) {
        RecordingQuality.SMALLEST -> "$size. The two sides of a call may blend into one."
        RecordingQuality.HIGHEST -> "$size, as every recording was before JemRec 1.2."
        else -> "$size."
    }
}

/** A format's name - the same words in the dialog and on the row, so the row
 *  shows the option that was picked. */
internal fun fileNamesLabel(format: FileNames.Format): String = when (format) {
    FileNames.Format.DATE -> "Date and time"
    FileNames.Format.DATE_AND_CALLER -> "With the caller"
    FileNames.Format.DATE_AND_NUMBER -> "With the phone number"
    FileNames.Format.HONOR -> "For Honor's Phone app"
}

/** What stops the chosen format from working yet, or null. */
internal fun fileNamesProblem(state: UiState): String? = when {
    state.fileNames != FileNames.Format.DATE && !state.canReadCallLog ->
        "Needs your call log. Named by date and time until then."
    state.fileNames == FileNames.Format.HONOR && !state.inHonorFolder ->
        "Not saving to ${FileNames.HONOR_FOLDER} yet"
    else -> null
}

/** The rules in a few words, for the row, or as a sentence for the top of
 *  their screen; [nothing] when no call would be recorded. Tested, with the
 *  others below, in SettingsSummaryTest. */
internal class RulesSummary(val text: String, val nothing: Boolean = false)

/**
 * What the rules come to, decided once for both the row and the sentence, so
 * the two cannot disagree - they were two copies of this, and a fix to one
 * (all but nobody read "except calls with 0 contacts") had to be made twice.
 */
private enum class RulesCase { PHONE_CALLS_OFF, ASKS, EVERY, CONTACTS, ALL_BUT, CONTACTS_BUT, STRANGERS, SOME_AND_STRANGERS, SOME, NOTHING }

/** The rules decide only whom the answering machine answers: phone calls are
 *  not recorded, or JemRec asks about each (CallRules.applies). */
private fun rulesForMachineOnly(state: UiState): Boolean = !state.phoneCalls || !state.automatic

private fun rulesCase(state: UiState): RulesCase {
    if (!state.phoneCalls) return RulesCase.PHONE_CALLS_OFF
    // Ask first asks about every call, whoever it is with (CallRules.applies):
    // none of what follows is true of it, "no call" least of all.
    if (!state.automatic) return RulesCase.ASKS
    // They cannot apply without knowing who called.
    if (!state.canReadCallLog || !state.canReadContacts) return RulesCase.EVERY
    val n = state.ruleChosen.size
    val other = state.ruleOtherNumbers
    when (CallRules.lets(state.ruleContacts, other, n)) {
        CallRules.Lets.ALL -> return RulesCase.EVERY
        CallRules.Lets.NONE -> return RulesCase.NOTHING
        CallRules.Lets.SOME -> Unit
    }
    return when (state.ruleContacts) {
        // All but nobody - until someone is added - is all, and is said so.
        CallRules.Contacts.ALL -> RulesCase.CONTACTS
        CallRules.Contacts.ALL_BUT -> when {
            n == 0 -> RulesCase.CONTACTS
            other -> RulesCase.ALL_BUT
            else -> RulesCase.CONTACTS_BUT
        }
        CallRules.Contacts.ONLY -> when {
            n == 0 -> RulesCase.STRANGERS
            other -> RulesCase.SOME_AND_STRANGERS
            else -> RulesCase.SOME
        }
        CallRules.Contacts.NONE -> RulesCase.STRANGERS
    }
}

private fun people(state: UiState): String =
    state.ruleChosen.size.let { if (it == 1) "1 contact" else "$it contacts" }

/** Phone calls' row: on, what is done with them and what the switch is for,
 *  and off what is still
 *  recorded - in red where nothing is, as the header then says it cannot
 *  record (Marks.nothingOn). */
internal fun phoneCallsSummary(state: UiState, answering: Boolean): RulesSummary = when {
    state.phoneCalls -> RulesSummary((if (state.automatic) "Recorded" else "Asked about") + ". Turn off if your phone records them itself")
    // The messengers installed come with the first reading.
    state.listUnread -> RulesSummary("Not recorded")
    marks(state, answering).messengers -> RulesSummary("Not recorded. Messenger calls still are")
    answering -> RulesSummary("Not recorded. The answering machine still takes messages")
    else -> RulesSummary("No call will be recorded", nothing = true)
}

internal fun rulesSummary(state: UiState): RulesSummary {
    val people = people(state)
    return when (rulesCase(state)) {
        RulesCase.PHONE_CALLS_OFF -> RulesSummary("Not used for recording while Phone calls is off")
        RulesCase.ASKS -> RulesSummary("Not used for recording while Automatic recording is off")
        RulesCase.EVERY -> RulesSummary("Every call")
        RulesCase.CONTACTS -> RulesSummary("Your contacts, not other numbers")
        RulesCase.ALL_BUT -> RulesSummary("Everyone but $people")
        RulesCase.CONTACTS_BUT -> RulesSummary("Your contacts but $people, not other numbers")
        RulesCase.STRANGERS -> RulesSummary("Only numbers not in your contacts")
        RulesCase.SOME_AND_STRANGERS -> RulesSummary("$people, and numbers not in your contacts")
        RulesCase.SOME -> RulesSummary("Only $people")
        RulesCase.NOTHING -> RulesSummary("No call will be recorded", nothing = true)
    }
}

/** The rules as a sentence, at the top of their screen. */
internal fun rulesSentence(state: UiState): RulesSummary {
    val people = people(state)
    return when (rulesCase(state)) {
        RulesCase.PHONE_CALLS_OFF -> RulesSummary(
            "Phone calls are not recorded, so for now this decides only whom the answering machine " +
                "answers, if it is on.",
        )
        RulesCase.ASKS -> RulesSummary(
            "JemRec asks about each call, so for now this decides only whom the answering machine " +
                "answers, if it is on.",
        )
        RulesCase.EVERY -> RulesSummary("Every call is recorded.")
        RulesCase.CONTACTS -> RulesSummary("Calls with your contacts are recorded. Other numbers are not.")
        RulesCase.ALL_BUT -> RulesSummary("Every call is recorded, except calls with $people.")
        RulesCase.CONTACTS_BUT ->
            RulesSummary("Calls with your contacts are recorded, except $people. Other numbers are not.")
        RulesCase.STRANGERS -> RulesSummary("Only calls with numbers not in your contacts are recorded.")
        RulesCase.SOME_AND_STRANGERS ->
            RulesSummary("Calls with $people, and with numbers not in your contacts, are recorded.")
        RulesCase.SOME -> RulesSummary("Only calls with $people are recorded.")
        RulesCase.NOTHING -> RulesSummary("As set, no call will be recorded.", nothing = true)
    }
}

/** What is asked for, or said, over the chosen contacts. In Ask first, or with
 *  phone calls off, what the list still decides: whom the answering machine answers. */
internal fun rulesListLine(state: UiState): String {
    val leaveOut = state.ruleContacts == CallRules.Contacts.ALL_BUT
    return when {
        rulesForMachineOnly(state) -> when {
            state.ruleChosen.isEmpty() && leaveOut -> "Add the contacts the answering machine should not answer."
            state.ruleChosen.isEmpty() -> "Add the contacts the answering machine should answer."
            leaveOut -> "The answering machine should not answer these contacts"
            else -> "The answering machine should answer these contacts"
        }
        state.ruleChosen.isEmpty() && leaveOut -> "Add the contacts whose calls to leave out."
        state.ruleChosen.isEmpty() -> "Add the contacts whose calls to record."
        leaveOut -> "Calls with these contacts are not recorded"
        else -> "Calls with these contacts are recorded"
    }
}

/**
 * How it is done, at the foot of the rules' screen: not recorded at all with
 * exact call tracking, which names the caller as the phone rings, and deleted
 * at the call's end without it. One footer said the second of both from 0.14,
 * when tracking came, to 1.17.
 */
internal fun rulesFooter(state: UiState): String = when {
    !state.phoneCalls && !state.automatic -> "With Phone calls and Automatic recording on, this also decides which calls are recorded."
    !state.phoneCalls -> "With Phone calls on, this also decides which calls are recorded."
    !state.automatic -> "With Automatic recording on, this also decides which calls are recorded."
    state.callTracking ->
        "JemRec looks up who a call is with as it rings, and one left out here leaves no recording. " +
            "If the lookup fails, the call is recorded."
    else ->
        "Who a call was with is only known once it ends, from the call log. So one left out here is " +
            "recorded all the same, and deleted as it ends, before it is saved. If the call log has no " +
            "entry for it, or another call came during it, the recording stays."
}

/** What the rules' screen says without the call log and the contacts, over
 *  the button that asks for them. With a choice made before they were taken
 *  back, the answering machine answers nobody: it cannot tell who is calling
 *  (AnsweringMachine.decide). */
internal fun rulesWithoutPermission(state: UiState): String {
    val needs = if (!rulesForMachineOnly(state)) {
        "No call is left out. To leave some out - record only your contacts' calls, say, or " +
            "everyone's but a few people's - JemRec needs to read your call log and contacts, to " +
            "tell who a call was with."
    } else {
        rulesSentence(state).text + " For that, JemRec needs to read your call log and contacts, to " +
            "tell who is calling."
    }
    val chosenBefore = state.ruleContacts != CallRules.Contacts.ALL || !state.ruleOtherNumbers
    return if (chosenBefore) "$needs Until it can, the answering machine answers nobody." else needs
}

/**
 * Start without Wi-Fi, as Settings says it: what it does while off, where it
 * stands while on - the port open, or waiting for the Wi-Fi it is opened over
 * - and, open or waiting, that the port is open to every network the phone
 * joins (StartWithoutWifi). Switched off with the port it opened still open
 * - the close waits for a Wi-Fi that allows Wireless debugging, a call's end, and
 * JemRec back on if its off switched debugging off (CaptureDaemon
 * .portChangeDue, portChangeOver) - it says that, not
 * the off text. An ask that left the port unopened is said too, unless the port is
 * open after all: the switch would otherwise claim a door that is not there,
 * or deny one that is. And while JemRec is off with all debugging, adbd is
 * stopped and nothing listens: a set port is closed until On, which is the
 * point of that choice for a bank. First of all, switched off with a close
 * that did not take (StartWithoutWifi.closeFailedThisBoot), in red: the port
 * stays open until a restart, which no other text would say.
 *
 * A port JemRec did not open - a computer's `adb tcpip`, or Tasker's ADB
 * Wifi, which its guide sets up that way - is said too, the switch on or off,
 * the port's state first as the other lines do. JemRec leaves it to whoever
 * opened it (StartWithoutWifi.portStep), but it is open to every network all
 * the same, and JemRec starts over it with no Wi-Fi (Revive: overPort).
 * Before 1.10 this said the plain off text, as if the port were shut, while
 * When JemRec is off said "Back on: anywhere" for the same port (the Honor,
 * 2026-11-26, discussion #144).
 *
 * Every line names the port's own number ([UiState.portNumber]): since 1.11
 * JemRec's is one picked for this phone, not 5555, and someone else's can be
 * any. Before a port exists, no number: "a debugging port". Since 1.14 "Port
 * 62817", not "Debugging port 62817": the row is under the Debugging heading,
 * and the word took a line in Deck's type.
 *
 * Each within Material's three lines at 360 dp in every look, the number at
 * its longest (SettingsLinesTest): they ran to seven before 1.14. What that left out is
 * in the manual's Start without Wi-Fi section - that the Wi-Fi which closes
 * the port is one that allows Wireless debugging, and that JemRec starts over
 * someone else's port with no Wi-Fi.
 */
internal fun startWithoutWifiSummary(state: UiState): String {
    val port = portName(state.portNumber)
    val theirs = state.portSet && !state.portOurs
    return when {
        !state.startWithoutWifi && state.portSet && state.portOurs && state.portCloseFailed ->
            if (state.debuggingOff) {
                "$port would not close. Debugging opens it until a restart"
            } else {
                "$port would not close. It stays open until a restart"
            }
        !state.startWithoutWifi && state.portSet && state.portOurs && state.debuggingOff ->
            "$port opens with debugging until JemRec is next on Wi-Fi"
        !state.startWithoutWifi && state.portSet && state.portOurs ->
            "$port stays open until JemRec is next on Wi-Fi, or a restart"
        theirs && state.debuggingOff -> "$port is not JemRec's. Debugging opens it until a restart"
        theirs -> "$port is not JemRec's: open to any network until a restart"
        !state.startWithoutWifi -> "Turn JemRec on with no Wi-Fi. Opens a debugging port to any network"
        state.portSet && state.debuggingOff -> "$port opens again as JemRec turns on, with or without Wi-Fi"
        state.portSet -> "$port is open to any network. Each restart needs Wi-Fi once"
        state.portFailed -> "${portName(state.ownPort)} would not open. JemRec asks again after a restart"
        else -> "Opens a debugging port the next time JemRec starts on Wi-Fi"
    }
}

/** A port as Start without Wi-Fi's lines name it, under the Debugging
 *  heading: by its number - "Port 62817" - or, none known, "The port". */
private fun portName(number: Int?): String = number?.let { "Port $it" } ?: "The port"

/** A port as When JemRec is off's footer names it: by its number, or -
 *  none known - "the debugging port". */
internal fun portWords(number: Int?): String = number?.let { "debugging port $it" } ?: "the debugging port"

/** The summaries said as an error: switched on and the port not opened, or
 *  switched off and JemRec's port not closed. */
internal fun startWithoutWifiFailed(state: UiState): Boolean =
    if (state.startWithoutWifi) {
        state.portFailed && !state.portSet
    } else {
        state.portCloseFailed && state.portSet && state.portOurs
    }

internal fun messengerSummary(state: UiState): String = when {
    !state.voipSupported -> "Needs Android 14 or later"
    state.voipInstalled.isEmpty() -> "None of the supported apps is installed"
    else -> state.voipInstalled.filter { it.pkg in state.voipEnabled }
        .joinToString(", ") { it.settingsName }
        .ifEmpty { "Off" }
}

/** Where recordings go, and the way to change it. */
@Composable
private fun FolderDialog(state: UiState, change: () -> Unit, useDefault: () -> Unit, dismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Saving to") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    state.folder,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    when {
                        state.usingDefaultFolder ->
                            "The phone's standard Recordings folder. Any file manager " +
                                "or music app can open these."
                        state.folderLost ->
                            "A folder you chose - but JemRec can no longer reach it: " +
                                "${com.jemcik.jemrec.recordings.FolderAccess.WHY_LOST}. Until you choose it again, " +
                                "new recordings go to the standard Recordings folder, and the " +
                                "ones in it do not show."
                        else -> "A folder you chose."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        },
        confirmButton = {
            // Live while the screen is busy: the folder picked is taken at
            // once (FOLDER_CHOSEN bypasses it), as the busy table has it.
            TextButton(onClick = change) { Text("Change") }
        },
        dismissButton = {
            Row {
                if (!state.usingDefaultFolder) {
                    TextButton(onClick = useDefault, enabled = !state.busy) { Text("Use default") }
                }
                TextButton(onClick = dismiss) { Text("Cancel") }
            }
        },
    )
}

/**
 * How new recordings are named (see FileNames), with an example under each so
 * nobody has to imagine it. The Honor format only on a phone with Honor's
 * Phone app, and with the one folder that app looks in a tap away.
 *
 * It stays open after a choice: what the choice needs - the call log, Honor's
 * folder - appears under it, with the button that gives it.
 */
@Composable
private fun FileNamesDialog(
    state: UiState,
    vm: MainViewModel,
    allow: () -> Unit,
    chooseHonorFolder: () -> Unit,
    dismiss: () -> Unit,
) {
    val formats = FileNames.Format.entries.filter {
        it != FileNames.Format.HONOR || state.honorDialer || state.fileNames == FileNames.Format.HONOR
    }
    val needsCallLog = state.fileNames != FileNames.Format.DATE && !state.canReadCallLog
    val needsHonorFolder = state.fileNames == FileNames.Format.HONOR && !state.inHonorFolder
    ChoiceDialog(
        title = "File names",
        choices = formats,
        selected = state.fileNames,
        label = ::fileNamesLabel,
        detail = { format ->
            val example = when (format) {
                FileNames.Format.DATE -> "20261020_165705_out.ogg"
                FileNames.Format.DATE_AND_CALLER -> "20261020_165705_out_Priya Raman.ogg"
                FileNames.Format.DATE_AND_NUMBER -> "20261020_165705_out_+447700900123.ogg"
                FileNames.Format.HONOR -> "Priya Raman@+447700900123_20261020165705.ogg"
            }
            // Free to wrap after a _ or an @, between the name's parts: with
            // no space in it, the number's example broke as "...123.o" over
            // "gg" (the screen tests, 360 dp, 2026-11-01).
            example.replace("_", "_\u200B").replace("@", "@\u200B")
        },
        onChoose = vm::setFileNames,
        onDismiss = dismiss,
        closeOnChoose = false,
        footer = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when (state.fileNames) {
                        FileNames.Format.DATE ->
                            "When the call began, and which way it went."
                        FileNames.Format.DATE_AND_CALLER ->
                            "The same, then the contact's name or the number - easier " +
                                "to find in a file manager or on a computer."
                        FileNames.Format.DATE_AND_NUMBER ->
                            "The same, then the number with its country code, even a " +
                                "contact's - for a program that sorts recordings by number. " +
                                "A hidden number leaves the date and time; a messenger call " +
                                "has no number, so its name ends with the app."
                        FileNames.Format.HONOR ->
                            "The name Honor's own recorder uses. Honor's Phone app then " +
                                "shows a play button on the call in its history - as long " +
                                "as the recordings are in ${FileNames.HONOR_FOLDER}."
                    } + " New recordings only: the ones you have keep their names.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (needsCallLog) {
                    Text(
                        "Needs your call log, to know who each call was with. Until " +
                            "then, recordings are named by date and time.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else if (needsHonorFolder) {
                    Text(
                        "Recordings are not going to ${FileNames.HONOR_FOLDER} yet. " +
                            "Choose it, then tap Use this folder and Allow.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        action = when {
            needsCallLog -> {
                { TextButton(onClick = allow) { Text("Allow") } }
            }
            needsHonorFolder -> {
                { TextButton(onClick = chooseHonorFolder) { Text("Choose the folder") } }
            }
            else -> null
        },
    )
}

/**
 * Whose calls to record (see CallRules): which contacts, and other numbers.
 *
 * Both questions need to know who a call was with, which only the call log
 * and the contacts can say - so without them the screen says what it would do
 * and offers the permission, rather than showing switches that cannot work.
 */
@Composable
fun WhoseCallsScreen(
    state: UiState,
    vm: MainViewModel,
    askForCallLog: () -> Unit,
    pickContact: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current

    Column(modifier) {
        if (!state.canReadCallLog || !state.canReadContacts) {
            Text(
                rulesWithoutPermission(state),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            FilledTonalButton(
                onClick = { haptics.tap(); askForCallLog() },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) { Text("Allow") }
            return@Column
        }

        val sentence = rulesSentence(state)
        Text(
            sentence.text,
            style = MaterialTheme.typography.bodyLarge,
            color = if (sentence.nothing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        SettingsHeading("Your contacts", top = 8.dp)
        ConnectedChoices(
            choices = CallRules.Contacts.entries,
            selected = state.ruleContacts,
            label = { contacts ->
                when (contacts) {
                    CallRules.Contacts.ALL -> "All"
                    CallRules.Contacts.ALL_BUT -> "All but"
                    CallRules.Contacts.ONLY -> "Only"
                    CallRules.Contacts.NONE -> "None"
                }
            },
            onChoose = vm::setRuleContacts,
        )

        if (state.ruleContacts == CallRules.Contacts.ALL_BUT || state.ruleContacts == CallRules.Contacts.ONLY) {
            Text(
                rulesListLine(state),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
            )
            SettingsGroup {
                state.ruleChosen.forEach { chosen ->
                    row(key = chosen.key) {
                        SettingsRow(
                            title = chosen.name,
                            leading = { CallerAvatar(caller = chosen.name, photo = chosen.photo) },
                            trailing = {
                                IconButton(
                                    onClick = { haptics.tap(); vm.removeRuleContact(chosen.key) },
                                ) {
                                    Icon(Icons.Filled.Close, contentDescription = "Remove ${chosen.name}")
                                }
                            },
                        )
                    }
                }
                row {
                    SettingsRow(
                        title = "Add a contact",
                        titleColor = MaterialTheme.colorScheme.primary,
                        iconTint = MaterialTheme.colorScheme.primary,
                        icon = Icons.Filled.Person,
                        onClick = { pickContact() },
                    )
                }
            }
        }

        SettingsGroup("Everyone else") {
            row {
                SwitchRow(
                    title = "Numbers not in your contacts",
                    summary = "And hidden numbers",
                    checked = state.ruleOtherNumbers,
                    onCheckedChange = vm::setRuleOtherNumbers,
                )
            }
        }

        SettingsFooter(rulesFooter(state))
    }
}

/**
 * Messenger calls (see VoipApps): one switch per supported app that is
 * installed, all off until turned on - with a line under it where the app's
 * own code shows why a recording may fail - and caller names from their call
 * notifications - which needs notification access, said plainly.
 */
@Composable
fun MessengerCallsScreen(state: UiState, vm: MainViewModel, modifier: Modifier = Modifier) {
    Column(modifier) {
        if (!state.voipSupported) {
            Text(
                "${VoipApps.names("and")} calls cannot be recorded " +
                    "on this phone: its Android does not let the recorder copy another app's " +
                    "call audio. Android allows it from version 14.",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            return@Column
        }
        if (state.voipInstalled.isEmpty()) {
            Text(
                "None of ${VoipApps.names("or")} is on this phone.",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            return@Column
        }

        SettingsGroup("Record calls in") {
            state.voipInstalled.forEach { app ->
                row {
                    SwitchRow(
                        title = app.settingsName,
                        summary = app.note,
                        checked = app.pkg in state.voipEnabled,
                        onCheckedChange = { vm.setVoipApp(app.pkg, it) },
                        leading = { AppIcon(app.pkg) },
                    )
                }
            }
        }

        if (state.voipEnabled.isNotEmpty()) {
            SettingsGroup("Caller names") {
                row {
                    SwitchRow(
                        title = "Show who called",
                        summary = state.voipNamesProblem?.let(::grantProblem)
                            ?: "From each app's call notification",
                        summaryColor = if (state.voipNamesProblem != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        checked = state.voipNames,
                        enabled = !state.busy,
                        onCheckedChange = vm::setVoipNames,
                    )
                }
            }
        }

        SettingsFooter(
            "Both sides are recorded, the way phone calls are. Each app is off until " +
                "you turn it on. An app can refuse to let its calls be recorded, and " +
                "Android honours that. Their recordings are in Recordings, marked with " +
                "the app's icon; Whose calls to record does not apply to them - the switch for " +
                "each app is the rule.",
            "These are not phone calls, so JemRec does not look them up in the call " +
                "log; only the app's own call notification says who it was. Reading it " +
                "takes notification access, which Android grants to all notifications - " +
                "JemRec keeps just the caller's name, from these apps' call notifications.",
        )
    }
}

/**
 * The installed app's own icon, so each switch is recognisable at a glance.
 * Falls back to a blank tile of the same size if the icon cannot be read.
 */
@Composable
private fun AppIcon(pkg: String) {
    val bitmap = rememberAppIcon(listOf(pkg), 40.dp)
    if (bitmap != null) {
        Image(bitmap, contentDescription = null, modifier = Modifier.size(40.dp))
    } else {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        )
    }
}

/** The recorder's state in words, on Settings' Diagnostics row and at the top
 *  of Diagnostics. Asked and not yet answered, that: both screens are up
 *  before the recorder is found to be down (UiState.recorderUnread). */
private fun recorderLine(state: UiState): String = when {
    state.recorderUnread -> "Checking the recorder"
    state.daemonRunning -> "Recorder running"
    else -> "Recorder not running"
}

/**
 * What a bug report needs, and nothing that only looks like it.
 *
 * This was the whole app while the transport was being proven, and it kept the
 * shape of that: two text fields for a pairing port and code, a Disconnect
 * button, and a line reading "ADB not connected" above all of it.
 *
 * Every one of those was misleading by the time anyone else saw it.
 *
 * "ADB NOT CONNECTED" was the worst, because it is the NORMAL state and it read
 * as a fault. ADB is a bootstrap here, not a transport: it exists to start the
 * shell-side daemon, and once that daemon is up it serves loopback and needs no
 * adbd, no mDNS and no Wi-Fi. A phone recording calls perfectly well on mobile
 * data has no ADB session and should not be told it is missing one. So the
 * screen answers the question that matters - is the recorder running - and
 * describes the ADB session as what it is.
 *
 * THE PORT AND CODE FIELDS ARE GONE. Typing a code into the app cannot work:
 * leaving Settings closes the pairing dialog, which is what generates the code
 * and listens for it. That is exactly why pairing moved to the notification
 * shade. A control that cannot work is worse than no control, and worse still
 * on a screen people open when something is already wrong.
 *
 * What is left is what someone would actually use: the state, the things that
 * test and repair it, and the log. Its own screen now, reached from Settings'
 * Troubleshooting group, where it used to sit at the foot of the one long page.
 */
@Composable
fun DiagnosticsScreen(state: UiState, vm: MainViewModel, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsGroup {
            row {
                SettingsRow(
                    title = recorderLine(state),
                    titleColor = if (state.daemonRunning || state.recorderUnread) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    summary = if (state.connected) {
                        "ADB session open. Only needed to start the recorder."
                    } else {
                        "No ADB session. Normal - it is only needed to start the " +
                            "recorder, which then runs without it."
                    },
                    leading = {
                        StatusDot(
                            when {
                                state.recorderUnread -> MaterialTheme.colorScheme.outline
                                state.daemonRunning -> JemRecColors.play
                                else -> MaterialTheme.colorScheme.error
                            },
                        )
                    },
                )
            }
        }

        // Two related actions, one language: tonal buttons sharing the row at
        // equal width, not a loud one beside a faint one.
        ButtonPair(listOf("Self-test", "Start recorder")) { i, modifier ->
            if (i == 0) {
                FilledTonalButton(
                    onClick = { haptics.tap(); vm.selfTest() },
                    enabled = !state.busy,
                    modifier = modifier,
                ) { ButtonLabel("Self-test") }
            } else {
                // Off when there is nothing to start: against a running
                // recorder it short-circuits on the first ping and reports
                // success, which is indistinguishable from doing nothing -
                // because it is.
                FilledTonalButton(
                    onClick = { haptics.tap(); vm.bootstrapDaemon() },
                    enabled = !state.busy && !state.daemonRunning && !state.recorderUnread,
                    modifier = modifier,
                ) { ButtonLabel("Start recorder") }
            }
        }

        // The answering machine's report row, for the last call: on when the
        // recorder is not, as that one is, and saying so in the report.
        SettingsGroup {
            row {
                SettingsRow(
                    title = "Copy a report",
                    summary = "This phone and how its last call was recorded, for a report on GitHub. No names or numbers",
                    icon = Icons.Filled.Share,
                    onClick = { haptics.tap(); vm.copyCallReport() },
                )
            }
        }

        if (state.log.isNotEmpty()) {
            // A block of its own: the log is output, set apart on the rows'
            // tone the way a code block is. Not the lowest container it wore
            // inside the old card: on the bare screen that is white on white.
            Text(
                text = state.log,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        MaterialTheme.colorScheme.surfaceContainerHigh,
                        RoundedCornerShape(20.dp),
                    )
                    .padding(12.dp),
                fontFamily = lookMono(),
                style = MaterialTheme.typography.bodySmall,
                overflow = TextOverflow.Clip,
            )
        }
    }
}

/** Android 13 and later: ask the system to add the tile, in its own dialog,
 *  and hand its answer to [answered]. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun addTile(context: Context, answered: (Int) -> Unit) {
    runCatching {
        context.getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(context, RecorderTile::class.java),
            "JemRec",
            Icon.createWithResource(context, R.drawable.ic_tile),
            context.mainExecutor,
        ) { result ->
            Log.i("JemRec", "tile: add request answered $result")
            answered(result)
        }
    }.onFailure { Log.w("JemRec", "tile: could not ask to add it", it) }
}

/**
 * What Start fresh does, and what it cannot: the permissions allowed are
 * handed back where Android lets an app do that ([handsBack]: Android 13 and
 * later), and what setup granted over debugging stays (Setup.reset says why).
 * It used to promise the permissions back on every version, and handed back
 * one.
 */
internal fun startFreshWords(handsBack: Boolean): String {
    val permissions = if (handsBack) {
        "JemRec will hand back the permissions you allowed, turn Wireless debugging off, "
    } else {
        "JemRec will turn Wireless debugging off, "
    }
    val stays = if (handsBack) {
        ""
    } else {
        "Android 12 does not let an app hand back the permissions you allowed: take them " +
            "back in Android's settings, App info, Permissions, if you want them gone. "
    }
    return permissions + "forget its pairing and stop the recorder. Setup starts again " +
        "from the first step.\n\n" + stays +
        "What setup granted over debugging - changing settings, and notification access - " +
        "stays until you uninstall JemRec, which does not use it until you set it up again.\n\n" +
        "The app will close. Open it again to set it up.\n\n" +
        "Your recordings are NOT deleted."
}
