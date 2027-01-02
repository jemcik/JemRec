package com.jemcik.jemrec.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jemcik.jemrec.DeepLink
import com.jemcik.jemrec.R
import com.jemcik.jemrec.answering.GreetingFile
import com.jemcik.jemrec.calls.CallLogLookup
import com.jemcik.jemrec.capture.CaptureDaemon
import com.jemcik.jemrec.recordings.RecordingLibrary
import com.jemcik.jemrec.setup.SetupStep
import com.jemcik.jemrec.text.words
import com.jemcik.jemrec.ui.theme.LocalLook
import com.jemcik.jemrec.ui.theme.Look
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlin.system.exitProcess

/**
 * Routes between setup and the running app.
 *
 * There is no "settings" concept here on purpose. Either the phone can record a
 * call or it cannot, and whichever is true is what the screen shows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: MainViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()

    // Re-checked every time the screen comes forward, not once when it is
    // created. Everything shown here lives outside this process - the daemon,
    // the pairing, the recordings on disk - and the interesting moment is
    // exactly the one where the user returns from somewhere else: from Settings
    // after pairing, or from a call that just produced a recording.
    //
    // Doing this only on first composition is why a finished call showed
    // nothing until "Check" was pressed. Making the user ask is not a refresh
    // strategy.
    LifecycleResumeEffect(Unit) {
        vm.refreshSetup()
        // JemRec seen: an alert said silently in a call is not said again
        // with its sound after it (RecorderHealth.seen; review round 14).
        vm.alertSeen()
        onPauseOrDispose { }
    }

    // Out of sight, the scrubber is not driven and the waveform fill-in stops;
    // a recording plays on, under the system's media controls. Back in sight,
    // the screen shows what played on meanwhile. See Playback.hidden and
    // WaveformFill.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.screenHidden() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { vm.screenShown() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.fillInWaveforms() }
    }

    // Listening at the ear only while JemRec is in front: in a pocket, or
    // under a call's screen, the proximity sensor moves nothing (EarWatch).
    // The screen going dark at the ear does not pause it (measured on the
    // Honor, 2026-11-15). A turn of the phone remakes the screen, pausing
    // the old one: not a leaving - counted as one, it took the cover off at
    // the ear until the new screen read the sensor again (the 1.1 review).
    // Turned at the ear on the Honor, 2026-11-16: it played on in the
    // earpiece, the screen dark, until the phone came down.
    val activity = LocalActivity.current
    LifecycleResumeEffect(Unit) {
        vm.screenResumed(true)
        onPauseOrDispose { if (activity?.isChangingConfigurations != true) vm.screenResumed(false) }
    }

    // A recording saved while this screen is up - by the per-call service
    // seconds after a hang-up, or by the keep-alive's reconcile right after an
    // open - would otherwise wait for the next resume to appear. Measured: the
    // file was in the folder and not in the list until the app was reopened.
    // Conflated behind a short pause, so a reconcile saving several files is
    // one refresh.
    LaunchedEffect(Unit) {
        RecordingLibrary.changed.conflate().collect {
            delay(250)
            vm.refresh()
        }
    }

    // A notification's button - play this call, share it, run the self-test,
    // pair again. The activity hands the link over; this acts on it once.
    val link by DeepLink.pending.collectAsStateWithLifecycle()
    LaunchedEffect(link) { link?.let(vm::open) }

    // The recorder coming back is the other change that happens out of sight:
    // the keep-alive revives it when Wi-Fi returns, and the header kept saying
    // "needs Wi-Fi" until the next resume. Measured, after a reboot.
    LaunchedEffect(Unit) {
        CaptureDaemon.changed.collect { vm.refresh() }
    }

    // And Wi-Fi arriving while this screen is up starts the revive from here,
    // so the header goes to "Starting..." at once rather than waiting for the
    // keep-alive job to be scheduled, run, and report back. The ViewModel
    // decides whether there is anything to revive.
    val appContext = LocalContext.current.applicationContext
    DisposableEffect(Unit) {
        val cm = appContext.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = vm.onWifiAvailable()
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        runCatching { cm?.registerNetworkCallback(request, callback) }
        onDispose { runCatching { cm?.unregisterNetworkCallback(callback) } }
    }

    // MediaStore will occasionally not take our word for it that a recording
    // is ours to delete, and hands back a request for the user to approve.
    // Launching it needs an Activity, so it lives here, above both screens -
    // deleting one recording happens on the home screen and deleting all of
    // them happens in settings, and they should not each own a copy.
    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result -> vm.onDeleteConsentResult(result.resultCode == Activity.RESULT_OK) }

    LaunchedEffect(state.deleteConsent) {
        state.deleteConsent?.let {
            consentLauncher.launch(IntentSenderRequest.Builder(it).build())
            vm.onDeleteConsentShown()
        }
    }

    // Reset revokes this app's own permissions, and the system only applies
    // that once the app is out of the way. Closing is part of the operation,
    // not a courtesy.
    LaunchedEffect(state.resetDone) {
        if (!state.resetDone) return@LaunchedEffect
        activity?.finishAndRemoveTask()
        // Handing back a permission only takes effect when the process dies,
        // and Android decides when that is - for a cached process it can be a
        // long while. Ending it here is what makes "start fresh" mean now
        // rather than eventually, and the dialog promised the app would close.
        delay(300)
        exitProcess(0)
    }

    AppScaffold(state, vm)
}

/**
 * The app as it is drawn for a given state: the header, Back, and whichever
 * screen is showing - with none of MainScreen's reaching out to the device
 * (resume checks, Wi-Fi, deep links), so the screen tests can draw exactly
 * this from a UiState of their own.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppScaffold(state: UiState, vm: MainViewModel) {
    // The call log and the contacts, asked for from five places - the
    // Recordings tab's offer, the Calls tab, Settings, Whose calls and the
    // answering machine - through one request, registered here above them all: the answer is
    // read back from Android in each case (onCallLogResult).
    val callLogPermission = rememberPermissionRequest { vm.onCallLogResult() }
    val askForCallLog = { callLogPermission.launch(CallLogLookup.PERMISSIONS) }
    // Android's folder picker, the same way, for Settings' Saving to and file
    // names and home's lost-folder notice. Registered here, whatever screen
    // is up, as Android's guide asks ("must be unconditionally registered"):
    // the app's process can be ended while the picker is open, and its answer
    // comes back to a new one - registered only in Settings, it went to home,
    // where nothing took it.
    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri -> if (uri != null) vm.onFolderChosen(uri) }
    // Each picker is another app's, and a phone may have it missing or
    // switched off: Android throws then, and the tap ended JemRec.
    val choose: (Int, () -> Unit) -> Unit = { noApp, open ->
        try {
            open()
        } catch (_: ActivityNotFoundException) {
            vm.noAppToChoose(noApp)
        }
    }
    val pickFolder: (android.net.Uri?) -> Unit = { start -> choose(R.string.pick_no_app_folder) { folderPicker.launch(start) } }
    // A notification's Choose again (DeepLink.Kind.CHOOSE_FOLDER).
    LaunchedEffect(vm) { vm.folderPickRequests.collect { start -> pickFolder(start) } }
    // And Whose calls' contact picker, for the same reason.
    val contactPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickContact(),
    ) { uri -> if (uri != null) vm.addRuleContact(uri) }
    val pickContact = { choose(R.string.pick_no_app_contact) { contactPicker.launch(null) } }
    // And the answering machine's, for a greeting from an audio file.
    val greetingPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) vm.answer.useFile(uri) }
    val pickGreeting = { choose(R.string.pick_no_app_file) { greetingPicker.launch(GreetingFile.TYPES) } }
    // And Export or import settings' two. Opened with every type: a file
    // sent through a messenger or a cloud can come back without its own, and
    // Android's picker greys what does not match. What is in it decides.
    val settingsSaver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(SettingsFile.TYPE),
    ) { uri -> if (uri != null) vm.settingsFile.export(uri) }
    val settingsPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) vm.settingsFile.open(uri) }
    val saveSettings = { choose(R.string.pick_no_app_place) { settingsSaver.launch(settingsFileName()) } }
    val pickSettings = { choose(R.string.pick_no_app_file) { settingsPicker.launch(arrayOf("*/*")) } }
    // The record control's question, when turning off would leave JemRec
    // needing Wi-Fi it has not got (MainViewModel.toggleRecording). Here, not
    // in MainScreen, so the screen tests draw it as the app does.
    if (state.askingToTurnOff) {
        TurnOffAwayFromWifiDialog(
            onTurnOff = { vm.answerTurnOff(true) },
            onCancel = { vm.answerTurnOff(false) },
        )
    }
    val ready = state.step == SetupStep.READY
    // A link's row asked into view while setup shows instead of the list -
    // the pairing lost, say - is let go: kept, the list jumped to it
    // whenever it next showed. Not while the opening's check still works out
    // which to show.
    LaunchedEffect(state.reveal, state.step) {
        val name = state.reveal ?: return@LaunchedEffect
        if (!ready && state.step != SetupStep.CHECKING) vm.onRevealed(name)
    }
    val offHome = ready && state.screen != Screen.HOME
    val inTrash = ready && state.screen == Screen.TRASH
    val inDiagnostics = ready && state.screen == Screen.DIAGNOSTICS
    val selecting = ready && !offHome && state.selecting

    // Back unwinds one layer at a time, innermost first: out of selection, then
    // out of a screen reached from Settings, then out of Settings, then out of
    // the app. Selection has to come first - Back is how Android users leave a
    // selection, and dropping them to the home screen instead would lose the
    // picking they had just done. And from one person's calls to all of them:
    // "All calls with ..." is a step in, where a chip is only a switch.
    val oneOnly = ready && !offHome && state.person != null
    BackHandler(enabled = selecting || offHome || oneOnly) {
        when {
            selecting -> vm.clearSelection()
            offHome -> vm.back()
            else -> vm.showEveryone()
        }
    }

    val snackbars = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        vm.notices.collect { snackbars.showSnackbar(it) }
    }
    // The window's own size, not the screen's: in split screen the two differ.
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.let { DpSize(it.width.toDp(), it.height.toDp()) } }
    val aside = ready && !offHome && headerAside(window.width.value.toInt(), window.height.value.toInt())

    val turnOnNotifications = rememberTurnOnNotifications(state, vm)
    CompositionLocalProvider(
        LocalCallerColours provides state.callerColours,
        LocalTurnOnNotifications provides turnOnNotifications,
    ) {
        Scaffold(
            // Under the cover at the ear, nothing for TalkBack either: a cheek
            // exploring the screen would read out and reach the rows.
            modifier = if (state.earCovered) Modifier.clearAndSetSemantics { } else Modifier,
            snackbarHost = { SnackbarHost(snackbars) },
            topBar = {
                // No bar during setup. There is nothing to configure yet and no
                // second screen to reach, so a gear there would be a dead end.
                // Nor on top on a phone on its side: home's header is beside the
                // list then.
                if (ready && !aside) {
                    AppHeader(state, vm)
                }
            },
        ) { padding ->
            // Share's sheet, Details' and the player's speed, over whichever
            // tab asked for it.
            if (ready) {
                ShareSheets(state, vm)
                DetailsSheet(state, vm)
                SpeedSheet(state, vm)
            }
            // Settings keeps its place while a screen opened from it is up -
            // Recently deleted included, which is drawn by a different branch
            // below, so this lives above them all - and Back lands where the tap
            // was. Each of those screens starts at its own top.
            val settingsScroll = rememberScrollState()
            // Above the screens below, so it runs whichever is showing: in the
            // branch with Settings, a result that came in while home or Recently
            // deleted was up waited, and jumped Diagnostics to the bottom when it
            // was next opened.
            val subScroll = key(state.screen) { rememberScrollState() }
            // Setup's own: Settings' brought back after the process ended was
            // laid out over the checking card first, cut to its height, and
            // Settings came back at its top (review, 2026-11-18).
            val setupScroll = rememberScrollState()
            val scrollState = when {
                !ready -> setupScroll
                state.screen == Screen.SETTINGS -> settingsScroll
                else -> subScroll
            }
            // A self-test's result lands in the log at the very bottom of
            // Diagnostics - below the fold on a long log, so the user pressed
            // the button and saw nothing move. Run the scroll to the end, so
            // the answer is on screen instead of under a thumb.
            LaunchedEffect(state.selfTestShown) {
                // A self-test's result only: any other log line - a switch
                // flipped with the recorder down, a folder chosen - jumped the
                // page to the bottom, away from what the user was doing. And
                // only one that lands on Diagnostics: a result that arrives
                // after the user left is marked seen, not saved up to jump the
                // page the next time Diagnostics opens.
                if (state.selfTestShown > 0L && !inDiagnostics) vm.selfTestSeen()
                if (inDiagnostics && state.selfTestShown > 0L) {
                    // The log is added/grown in this same frame and only
                    // measured after it, so the scroll range does not yet include
                    // it - reading maxValue now gives the OLD bottom, and the
                    // scroll goes nowhere. Wait two frames for layout to settle,
                    // then run to the real end.
                    withFrameNanos {}
                    withFrameNanos {}
                    scrollState.animateScrollTo(scrollState.maxValue)
                    vm.selfTestSeen()
                }
            }
            // The home screen is its own scrolling list (a LazyColumn with a pinned
            // header), so it must NOT be nested in a vertical scroll - two vertical
            // scrolls inside each other is both a crash and the wrong behaviour. It
            // takes the padding and fills the area itself. Setup and Settings are
            // short, static content, so they keep the plain page scroll.
            if (ready && !offHome) {
                // Each tab's place in its list, held here, above the two ways
                // the list is drawn below - upright, and beside the header on
                // a phone on its side - so turning the phone, which remakes
                // the screen and restores what it saved, finds the list where
                // it was. Held in each of them, it was a place of each
                // branch's, and a turn brought the list back to its top. A
                // place per tab, as before: another tab, or Settings and back,
                // starts at the top.
                //
                // And until the list is read, a place of its own: laid out
                // over the empty list, the place brought back after the
                // process ended - row 45, say - was cut to the empty list's
                // end and lost (Compose's LazyListState keeps no index past
                // the items it has). With the rows there, it is where it was
                // (review, 2026-11-18).
                val kept = key(state.homeTab) { rememberLazyListState() }
                val unread = remember { LazyListState() }
                val listState = if (state.listUnread) unread else kept
                val list = @Composable { modifier: Modifier, narrowingAside: Boolean ->
                    if (state.homeTab == HomeTab.CALLS) {
                        CallsScreen(state, vm, askForCallLog, listState, modifier = modifier, narrowingAside = narrowingAside)
                    } else {
                        HomeScreen(state, vm, askForCallLog, listState, modifier = modifier, narrowingAside = narrowingAside, pickFolder = pickFolder)
                    }
                }
                if (aside) {
                    // A phone on its side: the header in a column of its own at
                    // the left, at its portrait width where there is room (it is
                    // laid out for 360 dp: at 320, Multitrack's LEDs wrapped onto
                    // a second line), and the list beside
                    // it at the full height. On top, the header and the chips
                    // took half of a landscape screen and left about one row in
                    // view (800 x 360 dp, every look, 2026-10-23). Android's
                    // window size classes: compact height is "99.78% of phones in
                    // landscape", where its example shows the top app bar only
                    // from medium height up - the width is what there is room in.
                    //
                    // The header is the side panel, its ground the full height
                    // (option B of the landscape sketches, the user's pick): the
                    // state at the top, the list's chips and search in the middle -
                    // named, as the row has no room to - and the tabs at the foot,
                    // under the left thumb. Under a header on top, the column was
                    // two-thirds empty on the Honor. The bottom is kept clear too:
                    // the tabs sit over the gesture bar.
                    val direction = LocalLayoutDirection.current
                    Row(Modifier.fillMaxSize()) {
                        CompositionLocalProvider(
                            LocalBarSides provides WindowInsetsSides.Top + WindowInsetsSides.Start + WindowInsetsSides.Bottom,
                        ) {
                            Box(
                                Modifier
                                    .width((window.width * 0.45f).coerceIn(300.dp, 360.dp))
                                    .fillMaxHeight(),
                            ) { AppHeader(state, vm, panel = { NarrowingPanel(state, vm) }) }
                        }
                        list(
                            Modifier
                                .weight(1f)
                                .padding(
                                    top = padding.calculateTopPadding(),
                                    bottom = padding.calculateBottomPadding(),
                                    end = padding.calculateEndPadding(direction),
                                ),
                            true,
                        )
                    }
                } else {
                    list(Modifier.padding(padding), false)
                }
            } else if (ready && state.listUnread) {
                // Nothing read yet - the window just opened, or made again
                // after the process ended: that, and no screen drawn from defaults it
                // has not read - Recently deleted said "Nothing here", and
                // Settings' rows read with the rest (the recorder, the folder,
                // the earpiece) would show defaults - nor its place, brought
                // back, laid out over them and lost. Home is the exception,
                // above: its header is the app's state (reviews, 2026-11-18).
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { StillReading() }
            } else if (inTrash) {
                // A list too, with its own scroll, for the same reason.
                TrashScreen(state, vm, modifier = Modifier.padding(padding))
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        // verticalScroll BEFORE the 16dp, so the scroll viewport
                        // reaches up to the header rule and content clips exactly
                        // there as it scrolls under it.
                        .verticalScroll(scrollState)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Only during setup, where there is no header rule to animate.
                    if (state.busy && !ready) {
                        LeftToRight { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
                    }

                    if (!ready) {
                        SetupScreen(state, vm)
                    } else {
                        when (state.screen) {
                            Screen.THEME -> ThemeScreen(vm)
                            Screen.WHOSE_CALLS -> WhoseCallsScreen(state, vm, askForCallLog, pickContact)
                            Screen.MESSENGER_CALLS -> MessengerCallsScreen(state, vm)
                            Screen.DIAGNOSTICS -> DiagnosticsScreen(state, vm)
                            Screen.ANSWERING_MACHINE -> AnsweringMachineScreen(state, vm, askForCallLog, pickGreeting)
                            Screen.WHEN_OFF -> WhenOffScreen(state, vm)
                            Screen.SETTINGS_FILE -> SettingsFileScreen(state, vm, askForCallLog, saveSettings, pickSettings, pickFolder)
                            else -> SettingsScreen(state, vm, askForCallLog, pickFolder)
                        }
                    }
                }
            }
        }
        // Over everything, while a recording plays at the earpiece held to
        // the ear (EarCover).
        if (state.earCovered) EarCover()
    }
}

/**
 * Whether home's header goes beside the list rather than over it: a window
 * of compact height - under 480 dp, Android's line - that is wider than it
 * is tall, as a phone on its side is.
 */
internal fun headerAside(widthDp: Int, heightDp: Int): Boolean = heightDp < 480 && widthDp > heightDp

/**
 * The bar over every screen once setup is done: on home, the look's own
 * header (DeckHeader, MemoHeader, MultitrackHeader); elsewhere the look's
 * own bar, with the screen's name and Back (SettingsBar).
 *
 * WHAT THE OLD HOME HEADER DID, AND WHERE EACH NOW IS. It was one TopAppBar
 * for every look; each look's header now does all of it in its own way:
 * - the state as the headline (Off, Starting..., Checking..., Ready to
 *   record, Cannot record), one line at any text size, green, coral or grey:
 *   each header's word, from recorderStatus, auto-sized;
 * - "Recording every call" / "Asks before each call" under it: the AUTO or
 *   ASK mark (Deck, Multitrack) and Memo's first mark, its dot and words;
 * - what brings the recorder back, when it is down: "Join any Wi-Fi",
 *   or a tap - to Android's question for this Wi-Fi, to pairing again, to
 *   starting it again, to turning notifications on, to App info for the
 *   Battery setting - each look's words for it (Instruction), and the
 *   same tap, haptic and label (instructionTap);
 * - the on/off switch: each record control (recordToggle). It was disabled
 *   while busy, which showed; the controls looked the same and dropped the
 *   tap, so now a tap while busy applies at once and the recorder follows
 *   at once, in the process's own scope (setEnabled);
 * - the gear, and Recordings | Calls: on each header;
 * - the gradient rule, moving while busy: each look's own busy signal in
 *   its status instead (Deck's LCD segments, Memo's ring, Multitrack's
 *   LEDs) - and only while recording is switching on, not on the check each
 *   opening of the app makes, which moved the line for nothing the user did:
 *   that check is CHECKING, drawn still (RecorderStatus).
 *   At rest each header ends on its own edge.
 *
 * Its own composable so the screen tests can draw it without MainScreen, whose
 * resume effects reach the recorder and the device.
 */
@Composable
internal fun AppHeader(state: UiState, vm: MainViewModel, panel: (@Composable () -> Unit)? = null) {
    val haptics = LocalHapticFeedback.current
    if (state.screen == Screen.HOME) {
        // The answering machine has its own state (AnswerController); its
        // mark is the one fact here that UiState does not carry.
        val answer by vm.answer.state.collectAsStateWithLifecycle()
        HomeHeader(state, vm, answer.enabled, panel)
        return
    }
    SettingsBar(
        title = when (state.screen) {
            Screen.WHOSE_CALLS -> words(R.string.title_whose_calls)
            Screen.MESSENGER_CALLS -> words(R.string.title_messenger_calls)
            Screen.DIAGNOSTICS -> words(R.string.title_diagnostics)
            Screen.ANSWERING_MACHINE -> words(R.string.title_answering_machine)
            Screen.TRASH -> words(R.string.title_recently_deleted)
            Screen.THEME -> words(R.string.title_theme)
            Screen.WHEN_OFF -> words(R.string.title_when_off)
            Screen.SETTINGS_FILE -> words(R.string.title_settings_file)
            else -> words(R.string.title_settings)
        },
        busy = state.busy,
        onBack = { haptics.tap(); vm.back() },
    )
}

/** The home screen's header, in the look's own way: on home, and in the Theme
 *  screen's preview. With a [panel], the side panel of a phone on its side. */
@Composable
internal fun HomeHeader(state: UiState, vm: MainViewModel, answering: Boolean, panel: (@Composable () -> Unit)? = null) {
    when (LocalLook.current) {
        Look.MEMO -> MemoHeader(state, vm, answering, panel)
        Look.DECK -> DeckHeader(state, vm, answering, panel)
        Look.MULTITRACK -> MultitrackHeader(state, vm, answering, panel)
    }
}


/**
 * Text that must stay on one line and shrinks to fit, from [max] (which grows
 * with the phone's font size, as text should) down to [min] in dp (which does
 * not: an sp floor doubles at twice the size, and a line that cannot shrink
 * past it overflows - over the header's switch, out of a connected button).
 *
 * The text takes softWrap = false and no ellipsis with it. The size it settles
 * on can be a pixel wider than the line: allowed to wrap, the last letter went
 * to a line nobody sees - Memo's tab said "Recording" at 164% text, and
 * "Enregistré" at 200% on the Honor (2026-12-27) - and with an ellipsis the
 * last two gave way to it. OneLineTest.*KeepsItsLastLetter holds that.
 */
@Composable
@ReadOnlyComposable
internal fun oneLineAutoSize(min: Dp, max: TextUnit): TextAutoSize =
    with(LocalDensity.current) { TextAutoSize.StepBased(minFontSize = min.toSp(), maxFontSize = max) }
