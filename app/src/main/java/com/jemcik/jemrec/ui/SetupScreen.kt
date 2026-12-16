package com.jemcik.jemrec.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.jemcik.jemrec.adb.AdbTransport
import com.jemcik.jemrec.setup.PairingNotification
import com.jemcik.jemrec.setup.Setup
import com.jemcik.jemrec.setup.SetupStep
import com.jemcik.jemrec.system.AutoStart
import com.jemcik.jemrec.system.DeviceSkin
import com.jemcik.jemrec.system.GlobalSettings
import com.jemcik.jemrec.system.ShellGrant

/**
 * Setup, as three things the user does by hand and nothing else.
 *
 * Allow two ordinary permissions; turn on Wireless debugging; type a six-digit
 * code. The app then grants itself the one PRIVILEGED permission it needs by
 * running `pm grant` over its own ADB session, and starts the recorder. No
 * computer is involved at any point.
 *
 * Before any of it, one question: what stays switched on, and whether to hide
 * Android's notification saying so. See SetupStep.NEEDS_DEBUGGING_CHOICE.
 *
 * The pairing PORT is never asked for. It changes every time the dialog opens
 * and means nothing to anyone, so it is discovered over mDNS instead.
 *
 * STEP 3 OFFERS ONE ROUTE, NOT TWO
 *
 * It used to lead with a code box on this screen and mention the notification
 * shade underneath as the easier option. That had it backwards. Typing the code
 * here means leaving Settings, and leaving Settings closes the pairing dialog
 * and kills the code - so the box worked only in split screen, and a user who
 * did not know that typed six correct digits and was told pairing failed. The
 * shade is not the easier route, it is the one that works, so it is now the
 * only one offered. The code box is gone entirely, diagnostics included: a
 * control that cannot work is worse than no control at all.
 */
@Composable
fun SetupScreen(state: UiState, vm: MainViewModel, modifier: Modifier = Modifier) {
    // The Settings screens are opened from HERE - each step's card, with the
    // foreground Activity (LocalContext) - not through the ViewModel's
    // Application context. A brand-new install has no adb yet - that is the
    // very thing this screen sets up - and MagicOS blocks an app that starts
    // an activity from a non-Activity context until it does, so "Open
    // settings" silently did nothing until a cable was plugged in. A launch
    // from the resumed Activity is a foreground launch, always allowed.
    val context = LocalContext.current
    // Whatever the user chooses, re-derive the step from what is actually
    // granted rather than from the result callback - "denied" and "denied
    // permanently" need different words, and only the real state knows.
    val permissionLauncher = rememberPermissionRequest { vm.refreshSetup() }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {

        // An install set up before the debugging question existed lands here
        // for that one question, and is not setting anything up - so it is
        // not greeted as if it were.
        val askingAfterSetup = (state.step == SetupStep.NEEDS_DEBUGGING_CHOICE ||
            state.step == SetupStep.NEEDS_KEEP_PAIRED_CHOICE) &&
            remember(state.step) { Setup.isComplete(context) }

        // titleLarge, the same style the app bar gives every other screen's
        // title - setup has no app bar of its own, but its heading should not be
        // a size the rest of the app never uses.
        Text(
            if (askingAfterSetup) "One question" else "Set up JemRec",
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            if (askingAfterSetup) "JemRec now asks this once of everyone."
            else "A few short steps, all on this phone.",
            style = MaterialTheme.typography.bodyMedium,
        )

        when (state.step) {
            // Full width like every other card here. Wrapping its content left
            // a small box hugging the left edge, which read as a stray label
            // rather than as this step's card.
            SetupStep.CHECKING -> CheckingCard()

            SetupStep.NEEDS_PERMISSIONS -> PermissionsCard(state, permissionLauncher)

            // What setup leaves switched on, said BEFORE anything is switched
            // on, and the one part of it that is the user's to decide. Neither
            // answer is preselected or styled as the expected one: hiding
            // Android's reminder that debugging is on is a real trade, and the
            // app used to make it for everyone. See NEEDS_DEBUGGING_CHOICE.
            SetupStep.NEEDS_DEBUGGING_CHOICE -> DebuggingChoiceCard(state, vm)

            // Keeping the pairing, which turns Android's own timeout off: the
            // user's to decide, the same way. See NEEDS_KEEP_PAIRED_CHOICE.
            SetupStep.NEEDS_KEEP_PAIRED_CHOICE -> KeepPairedCard(state, vm)

            // Only reached on a phone with a vendor auto-start screen (the gate
            // folds in AutoStart.available), whose name and instruction the
            // setup check found off the main thread (UiState). The fallback is
            // for a screen gone between the step's look and that one. See
            // SetupStep.NEEDS_BACKGROUND_CHOICE.
            SetupStep.NEEDS_BACKGROUND_CHOICE -> BackgroundCard(state, vm)

            SetupStep.NEEDS_DEVELOPER_OPTIONS -> DeveloperOptionsCard(state, vm)

            // Both debugging switches AND pairing, on one screen and one trip to
            // Settings - all of it happens in Developer options, so there was
            // never a reason to bounce back to the app between them.
            //
            // THE TWO SWITCHES ARE ONE STEP, AND ORDER DOES NOT MATTER. Both must
            // be on: Wireless debugging is the channel, USB debugging (no cable
            // involved) is what keeps adbd - and with it Wireless debugging -
            // from stopping. The steps once prescribed an order, Wireless first
            // then USB, because one run held that way; the next runs needed
            // several attempts in that order too. The toggles simply do not
            // hold reliably on this phone, in either order. What made pairing
            // land is PairingService: after the code it WATCHES both switches,
            // says which one is off, and connects the moment both are on. So
            // the card says "both, any order" and leaves the sequencing to the
            // service. See Setup.usbDebuggingOn.
            SetupStep.NEEDS_PAIRING -> PairingCard(state, vm)

            // Paired already - adbd trusts our key - so this is NOT the pairing
            // flow again, only the session that went missing: one or both
            // switches dropped (this phone turns them off by itself), and the
            // app connects on its own once both are back. Shorter than the
            // pairing card, because there is much less left to do.
            SetupStep.NEEDS_CONNECTION -> ConnectionCard(state, vm)

            SetupStep.FINISHING -> FinishingCard(state, vm)

            SetupStep.READY -> Unit // HomeScreen takes over.
        }

        if (state.log.isNotEmpty()) {
            Card {
                Text(
                    state.log.trim().lines().takeLast(4).joinToString("\n"),
                    modifier = Modifier.padding(12.dp).fillMaxWidth(),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        // NO DIAGNOSTICS HERE. Setup is the one screen guaranteed to be read by
        // someone who has never seen this app, and "Show diagnostics" asks them
        // to have an opinion about a word that means nothing yet. It is still
        // in Settings, where a person goes looking for it on purpose.
    }
}

@Composable
private fun CheckingCard() {
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(16.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator()
            Text("Checking...", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun PermissionsCard(state: UiState, permissionLauncher: PermissionRequest) {
    val haptics = LocalHapticFeedback.current
    Card {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Allow permissions",
                style = MaterialTheme.typography.titleMedium)
            // The first screen of setup, so the first impression of how
            // much work this is going to be. It was four paragraphs to
            // say "tap Allow three times" - a paragraph per permission,
            // each explaining itself to someone who has not agreed to
            // anything yet and only wants to know what happens next.
            //
            // The action goes in the body. Why, and the one fact worth
            // volunteering about a call recorder, go in the small print
            // underneath - same shape as every other card here.
            // No count. It was "both questions", which stopped being
            // true the moment audio access joined them, and is a
            // different number again on an older Android.
            Text(
                "Tap Allow below, then Allow to each question Android asks.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "They let JemRec show you when a call is being recorded, " +
                    "and find recordings it made before. " +
                    "It never uses your microphone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = { haptics.tap(); permissionLauncher.launch(Setup.ASK_PERMISSIONS) },
                enabled = !state.busy,
            ) { Text("Allow") }

        }
    }
}

@Composable
private fun DebuggingChoiceCard(state: UiState, vm: MainViewModel) {
    val haptics = LocalHapticFeedback.current
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("USB debugging stays on",
                style = MaterialTheme.typography.titleMedium)
            Text(
                "JemRec records through Android's debugging tools, so USB " +
                    "debugging stays on for as long as it is installed. If it " +
                    "is turned off, JemRec turns it back on. Wireless debugging " +
                    "is on only for the few seconds JemRec takes to start its " +
                    "recorder; if you switch it on yourself, JemRec leaves it on.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "While USB debugging is on, a computer you have allowed before " +
                    "can connect over a cable; while Wireless debugging is on, a " +
                    "computer paired with this phone can connect on the same " +
                    "Wi-Fi. To switch debugging off for good, uninstall JemRec first.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()
            Text(
                "Android shows a notification each time JemRec connects to " +
                    "start its recorder, and while a computer's cable is in. " +
                    "Should JemRec hide it?",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "Hidden, nothing on screen reminds you that debugging is on. " +
                    "You can change this later in Settings.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ButtonPair(listOf("Keep it", "Hide it")) { i, modifier ->
                FilledTonalButton(
                    onClick = { haptics.tap(); vm.setHideDebugNotification(i == 1) },
                    enabled = !state.busy,
                    modifier = modifier,
                ) { ButtonLabel(if (i == 0) "Keep it" else "Hide it") }
            }
        }
    }
}

/** [days] as words: "1 day", "7 days". */
internal fun pairingDays(days: Int): String = if (days == 1) "1 day" else "$days days"

@Composable
private fun KeepPairedCard(state: UiState, vm: MainViewModel) {
    val haptics = LocalHapticFeedback.current
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Keep JemRec paired", style = MaterialTheme.typography.titleMedium)
            // What happens without it, in the user's terms: not "the key
            // expires" but a pairing to do again, and when.
            Text(
                "Android forgets JemRec's pairing ${pairingDays(state.pairingDays)} after it is " +
                    "made. Calls are still recorded, but the next time the recorder has to " +
                    "start again - after the phone restarts, say - you would have to pair again.",
                style = MaterialTheme.typography.bodyMedium,
            )
            // Its name where a phone's Developer options show it - the
            // Honor's do not (its Settings' resources, 2026-11-15) - and what
            // else it keeps: a computer's approval is not JemRec's to extend
            // without saying so.
            Text(
                "JemRec can turn Android's pairing timeout off - Disable adb " +
                    "authorization timeout, in Developer options on phones that show " +
                    "it - so no pairing is forgotten, nor a computer you allowed for " +
                    "USB debugging. You can change this later in Settings.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Two equal buttons, neither styled as the expected one, as the
            // debugging question's.
            ButtonPair(listOf("Leave it", "Keep it paired")) { i, modifier ->
                FilledTonalButton(
                    onClick = { haptics.tap(); vm.setKeepPaired(i == 1) },
                    enabled = !state.busy,
                    modifier = modifier,
                ) { ButtonLabel(if (i == 0) "Leave it" else "Keep it paired") }
            }
        }
    }
}

@Composable
private fun BackgroundCard(state: UiState, vm: MainViewModel) {
    val haptics = LocalHapticFeedback.current
    Card(Modifier.fillMaxWidth()) {
        val generic = AutoStart.screenFor(null, null)
        val launch = state.backgroundLabel ?: generic.label
        val instruction = state.backgroundInstruction ?: generic.instruction
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Let JemRec keep running",
                style = MaterialTheme.typography.titleMedium)
            // What it is, before where to tap: the worry is "will this
            // drain my battery or do something odd", and the answer is
            // that it only lets JemRec come back after the phone puts it
            // to sleep, which is what a call recorder has to do.
            Text(
                "This phone can stop apps in the background to save power. " +
                    "If it stops JemRec, a call can go unrecorded until you " +
                    "open the app again.",
                style = MaterialTheme.typography.bodyMedium,
            )
            // The middle step is this phone's own: what to do on the
            // screen the button opens, in its words (AutoStart).
            Steps(
                "Tap $launch below.",
                instruction,
                "Come back to JemRec - it moves on by itself.",
            )
            Text(
                "JemRec cannot check this setting, so it only asks once. " +
                    "You can change it later from Settings.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // ONE ROW, TWO EQUAL BUTTONS, as the debugging card just
            // before this one - the user found a lone button over a
            // full-width pair unbalanced (2026-10-25). The destination
            // is the label, as on the Developer options card. There is
            // no "Done": opening the screen IS the answer (JemRec cannot
            // read the setting either way), so coming back moves setup
            // on, the way Developer options does. "Not now" skips; the
            // warning built for a background kill brings the ask back.
            val labels = listOf("Not now", launch)
            ButtonPair(labels) { i, modifier ->
                FilledTonalButton(
                    onClick = {
                        haptics.tap()
                        if (i == 1) vm.openBackgroundSettings() else vm.confirmBackgroundChoice()
                    },
                    enabled = !state.busy,
                    modifier = modifier,
                ) { ButtonLabel(labels[i]) }
            }
        }
    }
}

@Composable
private fun DeveloperOptionsCard(state: UiState, vm: MainViewModel) {
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Turn on Developer options",
                style = MaterialTheme.typography.titleMedium)
            // "Developer options" is the most alarming phrase in this
            // whole flow to someone who is not one. The reassurance goes
            // FIRST, before the instructions, because a person who is
            // worried about breaking their phone does not read step 1.
            // The reassurance earns its line; the explanation of what
            // Developer options are does not. She is not deciding whether
            // to want them, she is deciding whether this is safe.
            Text(
                "This sounds technical. It is not, and nothing about your " +
                    "phone changes.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Steps(
                "Tap About phone below.",
                // Where Build number lives is the one instruction here
                // that is certainly wrong on another make of phone: it is
                // loose in About phone on this one, tucked inside Software
                // information on a Samsung, inside Version on a OnePlus -
                // and on a Xiaomi there is no "Build number" row at all,
                // you tap "OS version". Naming the likely places, and the
                // one alternate label, beats naming a single path.
                "Find Build number and tap it seven times. On some phones " +
                    "it sits inside Software information or Version, or the " +
                    "row itself is called OS version.",
                "Type your PIN if asked.",
                // No button to tap here any more. The app re-derives the
                // step every time it returns to the foreground, so coming
                // back from Settings is itself what advances this - the old
                // "I have done it" only re-ran that same check, and sat
                // greyed while it ran.
                "Come back to JemRec - it notices on its own.",
            )
            Text(
                "A message saying you are now a developer means it worked.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // One button, because there is nothing to confirm - see the
            // last step. The destination is the label; "Open" was doing
            // nothing the button shape does not.
            Button(onClick = { haptics.tap(); Setup.openAboutPhone(context) }) {
                Text("About phone")
            }
            // Some phones will not tell apps whether Developer options
            // are on - Android 17 on Pixels; #208's OnePlus 9R on Android
            // 14 stayed here while its user says they were on, cause not
            // known - so "it notices on its
            // own" cannot happen until Wireless debugging is on as well.
            // The user knows; let them say so, on every phone, since no
            // Android version tells which phones those are. If they are
            // wrong, the next card's first step is opening Developer
            // options, and that is where they find out. A report too:
            // this is the card such a phone stops on, and #208 came with
            // none.
            Text(
                "Some phones do not tell JemRec when Developer options are " +
                    "on. If yours are on and this card is still here, carry on.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(
                    onClick = { haptics.tap(); vm.confirmDeveloperOptions() },
                    enabled = !state.busy,
                ) { Text("They are on already") }
                CopySetupReport(vm)
            }
        }
    }
}

@Composable
private fun PairingCard(state: UiState, vm: MainViewModel) {
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    Card {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val bothOn = state.usbDebugging != GlobalSettings.Reading.OFF &&
                state.wirelessDebuggingOn
            Text(
                if (bothOn) "Pair with this phone" else "Turn on debugging and pair",
                style = MaterialTheme.typography.titleMedium,
            )
            // Back here without asking: say why, and that nothing
            // else went with the pairing.
            if (state.pairingLost) {
                // Why, where the timeout is on - the usual cause - and the
                // switch that stops it (KeepPaired).
                val why = if (state.pairingKept) "" else
                    " Android deletes it ${pairingDays(state.pairingDays)} after it is made, " +
                        "unless Keep JemRec paired is on in Settings."
                Text(
                    "Wireless debugging no longer lets JemRec in, as happens once its " +
                        "pairing is deleted.$why Pair again to record calls; your " +
                        "recordings and settings stay as they are.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            // Why the code goes into a notification and not back here,
            // said once and plainly: a person told to type a code
            // somewhere other than where it appeared will otherwise
            // assume they have misread the instruction.
            Text(
                "Android shows the pairing code in a small window that " +
                    "closes if you leave Settings, so you type it into the " +
                    "JemRec notification instead.",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (!state.wirelessDebuggingOn) {
                Text(
                    "Be on Wi-Fi first: Wireless debugging only stays on with Wi-Fi.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            // Named here, where the user is about to be in Developer
            // options anyway, not once the grant has failed: issues
            // #61 and #64, a OnePlus each (ShellGrant).
            if (state.systemOptimizationSwitch) {
                Text(
                    "This phone will not let JemRec finish setting up until one more " +
                        "switch is on, in Developer options too: ${ShellGrant.SWITCH}. " +
                        "Leave it that way afterwards.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            // The one notification state that actually strands the user:
            // with notifications off there is nowhere for the code to
            // land, so say so and offer the fix before the steps that
            // assume a notification can appear. Whether it also POPS as a
            // heads-up is neither knowable nor needed here - the steps
            // say "swipe down".
            if (state.pairingNotificationsBlocked) {
                Text(
                    "JemRec's notifications are turned off, so the code box " +
                        "cannot appear. Turn them on first.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                FilledTonalButton(
                    onClick = {
                        haptics.tap()
                        PairingNotification.openNotificationSettings(context)
                    },
                ) { Text("Turn on notifications") }
            }

            val skin = DeviceSkin.current()
            Steps(
                *buildList {
                    if (bothOn) {
                        add(
                            "Tap Open settings below, open Wireless debugging " +
                                "(search Settings for it if needed) and tap Pair " +
                                "device with pairing code. Leave the code window open."
                        )
                    } else {
                        add(developerOptionsStep(skin, mayBeOff = state.developerOptionsHidden))
                        add(debuggingSwitchesStep(state.usbDebugging, state.wirelessDebuggingOn))
                        add(
                            "Open Wireless debugging and tap Pair device with " +
                                "pairing code. Leave the code window open."
                        )
                    }
                    add(
                        "Swipe down from the top of the screen, tap Enter code " +
                            "on the JemRec notification, type the six digits and send."
                    )
                    add(
                        "The notification says what happens next. If a switch " +
                            "went off, turn it back on - it connects by itself, " +
                            "no new code needed. When it says done, come back here."
                    )
                }.toTypedArray()
            )
            // How long the pairing lasts: for good only with Android's
            // timeout off (KeepPaired). Back for a lost pairing, the card
            // has said it above.
            val lasts = when {
                state.pairingKept || state.keepPairedWaiting == true ->
                    " You only do this once; the phone remembers it after restarts."
                state.pairingLost -> ""
                else -> " The phone remembers it after restarts, for ${pairingDays(state.pairingDays)} - " +
                    "unless Keep JemRec paired is on in Settings."
            }
            Text(
                "The JemRec notification is already waiting for you - if it " +
                    "slides away, swipe down again.$lasts",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        haptics.tap()
                        // Post the code field first, then open Settings -
                        // from the Activity, so it opens without adb.
                        vm.showPairingNotification()
                        Setup.openSettings(context)
                    },
                    enabled = !state.busy,
                ) { Text("Open settings") }
                TextButton(
                    onClick = { haptics.tap(); vm.startPairingNotification() },
                    enabled = !state.busy,
                ) { Text("Show the code field again") }
            }
        }
    }
}

@Composable
private fun ConnectionCard(state: UiState, vm: MainViewModel) {
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    Card {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Finish connecting",
                style = MaterialTheme.typography.titleMedium)
            // Not over a Pair again: the pairing was turned away.
            val bothOn = state.usbDebugging != GlobalSettings.Reading.OFF && state.wirelessDebuggingOn
            if (!(bothOn && state.connectOutcome == AdbTransport.ConnectOutcome.REFUSED)) {
                Text(
                    "Already paired - JemRec only needs to reach this phone " +
                        "once. You will not pair again.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (!bothOn) {
                val skin = DeviceSkin.current()
                Steps(
                    developerOptionsStep(skin, mayBeOff = state.developerOptionsHidden),
                    debuggingSwitchesStep(
                        state.usbDebugging, state.wirelessDebuggingOn,
                        mayLookOn = true,
                    ),
                    "Stay on that screen a few seconds so JemRec connects, " +
                        "then come back here.",
                )
                // Start connecting in the BACKGROUND, then open Settings -
                // so the connect lands while the user is still on the
                // Developer options screen (where the switches hold), not
                // after they return here (which can drop them).
                Button(
                    onClick = {
                        haptics.tap()
                        vm.reconnect()
                        Setup.openSettings(context)
                    },
                ) { Text("Open settings") }
            } else {
                // Both switches on but the session did not open - rarer.
                // What the last connect found decides the words (#140):
                // adbd turned JemRec's key away; nothing on this phone
                // answered as Wireless debugging - the look and the loopback
                // probe both found no adbd (AdbdFinder); or what answered was
                // not shown to be the phone's shell (UNPROVED, 1.14). The
                // last two have one remedy: Wireless debugging off and on.
                val usbHidden = state.usbDebugging == GlobalSettings.Reading.UNKNOWN
                when (state.connectOutcome) {
                    AdbTransport.ConnectOutcome.REFUSED -> {
                        Text(
                            "Wireless debugging answers, but turns JemRec away, as it " +
                                "does once a pairing is deleted. Pair again; nothing " +
                                "else is lost.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Button(
                                onClick = { haptics.tap(); vm.pairAgain() },
                                enabled = !state.busy,
                            ) { Text("Pair again") }
                            CopySetupReport(vm)
                        }
                    }
                    AdbTransport.ConnectOutcome.NOT_FOUND, AdbTransport.ConnectOutcome.UNPROVED -> {
                        Text(
                            (if (usbHidden) "Wireless debugging is on" else "Both switches are on") +
                                (
                                    if (state.connectOutcome == AdbTransport.ConnectOutcome.UNPROVED) {
                                        ", and something answers for Wireless debugging, but " +
                                            "JemRec could not confirm it is this phone's own."
                                    } else {
                                        ", but nothing on this phone answers for Wireless debugging."
                                    }
                                    ) +
                                " In Settings, turn Wireless debugging off and " +
                                "on again" + (if (usbHidden) ", and check that USB debugging is on" else "") +
                                " - JemRec connects while you are there - then come back.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            // As the card's other Open settings: the connect
                            // starts first, and lands while the user is there.
                            Button(
                                onClick = {
                                    haptics.tap()
                                    vm.reconnect()
                                    Setup.openSettings(context)
                                },
                            ) { Text("Open settings") }
                            CopySetupReport(vm)
                        }
                    }
                    else -> {
                        // Keep trying in the background for a while rather
                        // than taking a single shot.
                        Text(
                            if (usbHidden) {
                                "Wireless debugging is on, but JemRec could not reach " +
                                    "this phone just now. Check that USB debugging is on " +
                                    "too, then tap Try again."
                            } else {
                                "Both switches are on, but JemRec could not reach this " +
                                    "phone just now. Tap Try again."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FilledTonalButton(
                                onClick = { haptics.tap(); vm.reconnect() },
                                enabled = !state.busy,
                            ) { Text("Try again") }
                            CopySetupReport(vm)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Copy a report, on the setup cards that say something went wrong - Finish
 * connecting, and Almost done's failure: a user stuck in setup could reach
 * no report at all until 1.9 (#140, whose report came empty). And on the
 * Developer options card, where a phone that will not say they are on
 * holds a user (#208, whose report came empty too). Not on the pairing
 * card, every user's busiest, whose failures the notification says. One
 * composable, so the cards say it the same way.
 */
@Composable
private fun CopySetupReport(vm: MainViewModel) {
    val haptics = LocalHapticFeedback.current
    TextButton(onClick = { haptics.tap(); vm.copySetupReport() }) { Text("Copy a report") }
}

@Composable
private fun FinishingCard(state: UiState, vm: MainViewModel) {
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    Card {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val failed = state.finishFailed
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Only while it is working: failed, nothing is until
                // Try again, and a spinner then said otherwise.
                if (failed == null || state.busy) CircularProgressIndicator()
                Text("Almost done", style = MaterialTheme.typography.titleMedium)
            }
            if (failed == null) {
                Text(
                    "Paired. JemRec is starting the recorder now. This takes a " +
                        "few seconds, and there is nothing left for you to do.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                Text(
                    "Paired, but starting the recorder did not work: $failed",
                    style = MaterialTheme.typography.bodyMedium,
                )
                // Most failures are a switch to turn on first (ShellGrant).
                // A FlowRow: at twice the text size the pair does not fit
                // one line, and Open settings went to two inside its button.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Button(onClick = vm::retryFinish, enabled = !state.busy) { Text("Try again") }
                    TextButton(
                        onClick = { haptics.tap(); Setup.openSettings(context) },
                    ) { Text("Open settings") }
                    CopySetupReport(vm)
                }
            }
        }
    }
}

/**
 * One trip to Developer options.
 *
 * THE SEARCH LEADS AND THE PATH FOLLOWS, because only one of them is always
 * true. Settings' own search finds Developer options on every phone; the menu
 * it sits in is a guess from the maker's name, and a guess stated as an
 * instruction sends someone hunting for a menu their phone does not have -
 * reported from a OnePlus running LineageOS, which was told to look under
 * OxygenOS's "Additional settings". "Usually" is the honest word for it, and
 * DeviceSkin now recognises a custom ROM, but the wording should survive the
 * next phone that fools it.
 *
 * mayBeOff: the phone hides whether Developer options are on (see
 * Setup.developerOptions), so the user may have said "they are on already"
 * when they are not. Then this step is where they find out, and it says what
 * to do about it rather than sending them looking for a screen that is not
 * there.
 */
private fun developerOptionsStep(skin: DeviceSkin, mayBeOff: Boolean = false): String =
    "Tap Open settings below and search for Developer options - usually " +
        "${skin.developerOptionsHint}." +
        if (mayBeOff) " Not there? Turn them on first: About phone, then tap Build " +
            "number seven times." else ""

/**
 * The two debugging switches as ONE step. Both must be on - Wireless debugging
 * is the channel, USB debugging (no cable involved) is what keeps adbd, and
 * with it Wireless debugging, from stopping - and the order does not matter:
 * on this phone the toggles hold unreliably in either order, and it is
 * PairingService that watches them and connects once both are on. Names the
 * one still off when the other is already on, so nobody is told to turn on a
 * switch that is.
 *
 * mayLookOn: on the reconnect card the phone can SHOW a switch on that is not
 * (measured on this Honor), so the step says to flip it off and on.
 *
 * Where the phone may hide USB debugging from the app (UNKNOWN), the step asks
 * for it without claiming to know which way it is.
 */
private fun debuggingSwitchesStep(
    usb: GlobalSettings.Reading,
    wirelessOn: Boolean,
    mayLookOn: Boolean = false,
): String = buildString {
    val usbOff = usb == GlobalSettings.Reading.OFF
    val usbUnknown = usb == GlobalSettings.Reading.UNKNOWN
    append(
        when {
            usbOff && !wirelessOn ->
                "Turn on USB debugging and Wireless debugging - both, in any order. No cable needed."
            usbOff -> "Turn on USB debugging too - Wireless debugging is already on. No cable needed."
            usbUnknown && !wirelessOn ->
                "Turn on Wireless debugging, and USB debugging if it is not on yet - in any " +
                    "order. No cable needed."
            usbUnknown -> "Check that USB debugging is on too - Wireless debugging is. No cable needed."
            else -> "Turn on Wireless debugging too - USB debugging is already on."
        }
    )
    if (mayLookOn) append(" If a switch already looks on, turn it off and on once.")
    append(
        " Some phones switch USB debugging off each time Developer options opens - if it is " +
            "off again when you come back to that screen, turn it on again."
    )
    if (!wirelessOn) append(" If asked to allow this network, tick Always allow.")
}

/**
 * Numbered instructions.
 *
 * A paragraph is the wrong shape for something performed one action at a time,
 * in another app, against a dialog that closes if you dawdle. Numbers give the
 * user somewhere to put their finger and a place to come back to when they look
 * up from Settings and forget where they were.
 */
@Composable
private fun Steps(vararg lines: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        lines.forEachIndexed { index, line ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "${index + 1}.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(line, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
