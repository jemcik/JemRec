package com.jemcik.jemrec.ui

import android.app.Application
import android.media.AudioTrack
import android.net.Uri
import android.util.Log
import com.jemcik.jemrec.answering.AnswerConditions
import com.jemcik.jemrec.answering.AnswerDiagnostics
import com.jemcik.jemrec.answering.AnsweringMachine
import com.jemcik.jemrec.answering.EmergencyPause
import com.jemcik.jemrec.answering.Greeting
import com.jemcik.jemrec.answering.GreetingFile
import com.jemcik.jemrec.calls.CallTracking
import com.jemcik.jemrec.capture.CaptureDaemon
import com.jemcik.jemrec.recorder.DaemonClient
import com.jemcik.jemrec.recorder.DaemonClient.TestArming
import com.jemcik.jemrec.recorder.SettingsSync
import com.jemcik.jemrec.recordings.MonoCallsSetting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A test call being armed, by any screen - one whose arming outlived it
 *  included: one at a time. */
internal val testArming = java.util.concurrent.atomic.AtomicBoolean(false)

/** Each arming's number, counted as it begins: the one under way is the
 *  last counted. */
internal val armingsBegun = java.util.concurrent.atomic.AtomicLong()

/** Why an arming armed nothing, by its number - the words its own screen was
 *  told - for a screen that waited for it: they went to that screen, which
 *  may be gone. The last few only. */
internal val refusals = java.util.concurrent.ConcurrentHashMap<Long, String>()

/** What the answering machine's screen shows. */
data class AnswerUi(
    val enabled: Boolean = false,
    val delay: Int = AnsweringMachine.DEFAULT_DELAY,
    val dndShort: Boolean = true,
    val strangersAtOnce: Boolean = false,
    val longest: Int = AnsweringMachine.DEFAULT_LONGEST,
    /** The beep after the greeting. */
    val beep: Boolean = true,
    val sim: String = AnsweringMachine.SIM_DEFAULT,
    /** The phone's SIMs, as the recorder lists them; shown with two or more. */
    val sims: List<Pair<String, String>> = emptyList(),
    val defaultSim: String? = null,
    /** Seconds of greeting, or null with none recorded. */
    val greetingSeconds: Double? = null,
    val recordingTake: Boolean = false,
    /** A take stopped, and being fetched, made a greeting of and saved. */
    val processingTake: Boolean = false,
    /** A picked file being read and made a greeting of. */
    val readingFile: Boolean = false,
    /** The recorder's microphone may be open for a take: from Record until
     *  it has answered Stop, or the start has failed. */
    val takeListening: Boolean = false,
    val takeStartedAt: Long = 0L,
    val playing: Boolean = false,
    val greetingProblem: String? = null,
    val callTracking: Boolean = true,
    /** The no-call checks: null until run once. */
    val stageOne: AnswerDiagnostics.StageOne? = null,
    val checking: Boolean = false,
    val results: Map<String, AnswerDiagnostics.Verdict> = emptyMap(),
    /** Why an update cleared test results here, until a test is filed. */
    val cleared: AnswerDiagnostics.Cleared? = null,
    /** What each call type's last test showed of a message's recording,
     *  and the types whose last test went through the mixer. */
    val messages: Map<String, AnswerDiagnostics.Messages> = emptyMap(),
    val mixer: Set<String> = emptySet(),
    /** A test call: "arming" (the recorder asked), "armed", "running" or
     *  null; and until when it is armed. */
    val test: String? = null,
    val testIncoming: Boolean = true,
    val testUntil: Long = 0L,
    /** The test just finished needs the user's word: did they hear it? */
    val askHeard: String? = null,
    /** The carrier's no-reply forwarding: "off 0", "on 25 *1234", null unknown. */
    val carrier: String? = null,
    /** Standing down after an emergency call until then (EmergencyPause), or null. */
    val pausedUntil: Long? = null,
    val checkingCarrier: Boolean = false,
) {
    /** Why the switch cannot be turned on, or null when it can. */
    val blocked: String?
        get() = when {
            stageOne == null -> "Run the checks below first"
            // Which check failed is on the Checks row below, in full: said
            // here too, it took four lines of a switch row (1.14).
            !stageOne.possible -> "This phone failed the checks below"
            !callTracking -> "Needs exact call tracking, in Settings"
            greetingSeconds == null -> "Add a greeting first"
            else -> null
        }

    /** Standing down after an emergency call, and switched on: until when. */
    val paused: Long?
        get() = pausedUntil?.takeIf { enabled }

    /** The carrier's no-reply timer in seconds, when forwarding is on. */
    val carrierSeconds: Int?
        get() = carrier?.split(' ')?.takeIf { it.firstOrNull() == "on" }?.getOrNull(1)?.toIntOrNull()
}

/**
 * The answering machine's settings, greeting and diagnostics, for the
 * screens. Owned by MainViewModel; its own state flow, so the eighty fields of
 * the app's UiState do not grow by twenty.
 */
class AnswerController(
    private val app: Application,
    private val scope: CoroutineScope,
    private val say: (String) -> Unit,
    initial: AnswerUi? = null,
    /** A recording playing paused, before a take or the greeting's preview.
     *  Since 0.19 one plays on past the home screen, and a take records the
     *  microphone: over the loudspeaker, the call would go into the greeting
     *  every caller hears. */
    private val quiet: () -> Unit = {},
    /** The greeting's player, made for each preview: a test counts them. */
    private val previewOf: (ByteArray) -> AudioTrack? = Greeting::preview,
    /** A snackbar as well as [say]'s line in Diagnostics' log: for what
     *  answers a tap on this screen, and - while this screen is shown
     *  ([shown]) - for a test call's settled ending (no call came, the
     *  recorder restarted, the verdict's words), why another screen's
     *  arming this one waited for armed nothing, and a setting that did not
     *  reach the recorder. The rest - the checks run on opening, a test kept
     *  for the next opening ("still going on", "could not be asked"), a take
     *  let go as the screen was left - is the log's alone, as every word
     *  here was until 0.30. */
    private val tell: (String) -> Unit = say,
    /** This screen is the one shown: a test call's ending is told then,
     *  and only logged over another. */
    private val shown: () -> Boolean = { true },
    /** How long a take may record on, unstopped: the recorder's own limit,
     *  and a second. A test shortens it. */
    private val takeLimitMs: Long = Greeting.MAX_SECONDS * 1000L + 1_000L,
    /** Milliseconds on a clock that only goes forward, whatever the phone's
     *  clock is set to, for timing the take's hold. A test sets it. */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    /** A picked file read and made a greeting of: a test gives its own. */
    private val readFile: suspend (Uri) -> GreetingFile.Read = { GreetingFile.read(app, it) },
) {
    private val _state = MutableStateFlow(initial ?: AnswerUi())
    val state: StateFlow<AnswerUi> = _state.asStateFlow()

    private var take: Job? = null
    @Volatile private var preview: AudioTrack? = null
    private var testWatch: Job? = null
    @Volatile private var previewing: Job? = null
    /** The take under way, its own token: a hold on the microphone is let
     *  go by its own take only (Greeting.hold). */
    @Volatile private var takeToken: Any? = null
    /** Left while the recorder was asked to start: stopped, and not kept,
     *  once it has started - a stop sent first was lost to the start. */
    private var dropWhenStarted = false
    /** When the take began recording, on [clock], which the user cannot set: the
     *  hold after an unanswered Stop is timed from it. On the wall clock, a
     *  clock set back mid-take would stretch the hold, and refuse every
     *  playing in the app that much longer. ([AnswerUi.takeStartedAt], the
     *  wall clock's, is for the screen's counter.) */
    @Volatile private var takeBegan: Long? = null
    /** This screen's preview stopped, from any window (Greeting.previewing). */
    private val stopThis: () -> Unit = { stopPreview() }
    /** Waiting for another screen's arming to note its answer (readPendingTest). */
    private var awaitingArming: Job? = null
    /** Tests seed the state; nothing is then read from disk over it. */
    private val seeded = initial != null

    /** Read everything back from the preferences. Cheap: no recorder calls. */
    fun reload() {
        if (seeded) return
        _state.update {
            it.copy(
                enabled = AnsweringMachine.enabled(app),
                delay = AnsweringMachine.delay(app),
                dndShort = AnsweringMachine.dndShort(app),
                strangersAtOnce = AnsweringMachine.strangersAtOnce(app),
                longest = AnsweringMachine.longest(app),
                beep = AnsweringMachine.beep(app),
                sim = AnsweringMachine.sim(app),
                defaultSim = AnswerConditions.defaultSim(app),
                greetingSeconds = if (Greeting.present(app)) Greeting.seconds(app) else null,
                callTracking = CallTracking.enabled(app),
                pausedUntil = EmergencyPause.pausedUntil(app),
                stageOne = AnswerDiagnostics.stageOne(app),
                results = AnswerDiagnostics.results(app),
                cleared = AnswerDiagnostics.cleared(app),
                messages = AnswerDiagnostics.messagesResults(app),
                mixer = AnswerDiagnostics.mixerTypes(app),
            )
        }
    }

    /** [ui] with the results as stored now, why an update cleared any, and
     *  what the tests showed of a message: read together wherever the
     *  results are. */
    private fun withResults(ui: AnswerUi, results: Map<String, AnswerDiagnostics.Verdict> = AnswerDiagnostics.results(app)) =
        ui.copy(
            results = results, cleared = AnswerDiagnostics.cleared(app),
            messages = AnswerDiagnostics.messagesResults(app), mixer = AnswerDiagnostics.mixerTypes(app),
        )

    /**
     * How a take made past its screen ended, when not as a greeting, kept
     * for the screen at the front (Greeting.takeEnding): shown once, here.
     * Not on any reload: one runs for a screen closed since too - Delete all
     * for good's reading outlives its screen - and took the ending to
     * nowhere; nor in a window behind another, which took it from the one
     * in front (AnsweringMachineScreen calls this at the front only).
     */
    fun readTakeEnding() {
        if (seeded) return
        Greeting.takeEnding()?.let { words -> _state.update { it.copy(greetingProblem = words) } }
    }

    /** The screen opened: the checks, if never run, and the SIMs - and a
     *  test call armed before, watched on to its end. */
    fun opened() {
        if (seeded) return
        reload()
        if (_state.value.stageOne == null) runChecks(asked = false)
        readPendingTest()
        scope.launch {
            CaptureDaemon.sims(app)?.let { sims ->
                AnswerConditions.remember(app, sims)
                _state.update { it.copy(sims = sims.all, defaultSim = sims.defaultId) }
            }
        }
    }

    /**
     * Where a test call kept past its screen stands, read as the screen opens
     * and each time it comes back to the front. A test from a screen that has
     * gone since - JemRec closed from Recents - is this one's now: the
     * recorder answers the call all the same, and only a screen reads how it
     * went (the verdict, the other route on a failure, "Did they hear it?").
     * Each went with the screen that armed it. Read again at the front: a
     * test kept when its watch ended unanswered, or still under way, is
     * asked about again.
     */
    fun readPendingTest() {
        // While this screen arms a test, the arming's answer says what it is:
        // an older test still kept would be taken up as this one's, and its
        // watch would end the new arming's state.
        if (seeded || _state.value.test == "arming") return
        // Another screen's arming under way - one closed, its arming past it -
        // read once it has noted its answer. Read now, nothing was there yet,
        // and this screen showed no test until it next came to the front.
        // And if it armed nothing, why: its words went to the screen that
        // armed it, gone if JemRec was closed and opened again meanwhile.
        if (testArming.get()) {
            if (awaitingArming?.isActive != true) {
                // That arming's words, and no other's: this screen may arm
                // its own as soon as that one is over, and says its own.
                val awaited = armingsBegun.get()
                awaitingArming = scope.launch {
                    while (testArming.get() && armingsBegun.get() == awaited) delay(250)
                    refusals[awaited]?.let(::told)
                    // Read now, and waited for again if another screen's
                    // arming has begun since: this wait is over.
                    awaitingArming = null
                    readPendingTest()
                }
            }
            return
        }
        when (val pending = AnswerDiagnostics.pendingTest(app)) {
            is AnswerDiagnostics.PendingTest.Armed -> if (testWatch?.isActive != true) {
                _state.update { it.copy(test = "armed", testIncoming = pending.incoming, testUntil = pending.until, askHeard = null) }
                watchTest(pending.until - System.currentTimeMillis())
            }
            is AnswerDiagnostics.PendingTest.Asking -> _state.update { it.copy(askHeard = pending.callType) }
            // Answered, or put aside, on another screen meanwhile.
            null -> _state.update { it.copy(askHeard = null) }
        }
    }

    /** The machine's settings sent to the recorder: told if they did not
     *  reach it, when [asked] by a tap here; only logged otherwise (the
     *  checks run on opening, a take whose upload was told already). Past
     *  the screen: a send can wait for another's (DaemonClient's
     *  settingSends), and JemRec closed from Recents meanwhile took the
     *  waiting send with it (1.14's review round 2). */
    private fun push(asked: Boolean = true) {
        outliving.launch {
            // The greeting first, as every push sends them: with the machine
            // off it is not kept in step (SettingsSync.stale), so switched on
            // the recorder has it before it can play it.
            val synced = !AnsweringMachine.enabled(app) || CaptureDaemon.syncGreeting(app)
            if (!CaptureDaemon.setAnswering(app) || !synced) {
                val words = "the recorder will pick up the answering machine ${SettingsSync.NEXT_CHECK}"
                if (asked) told(words) else say(words)
            }
        }
    }

    /** [take] no longer may have the microphone: let go for the whole
     *  process (Greeting.letGo: playing allowed again), and on this screen
     *  if it is still this screen's take. */
    private fun letGo(take: Any) {
        Greeting.letGo(take)
        if (takeToken === take) _state.update { it.copy(takeListening = false) }
    }

    /** Answer again before the day after an emergency call is out - the
     *  user's choice, made after the screen's warning. */
    fun resumeAfterEmergency() {
        EmergencyPause.resume(app)
        _state.update { it.copy(pausedUntil = null) }
    }

    fun setEnabled(on: Boolean) {
        if (on && _state.value.blocked != null) return
        AnsweringMachine.setEnabled(app, on)
        _state.update { it.copy(enabled = on) }
        push()
    }

    fun setDelay(seconds: Int) {
        AnsweringMachine.setDelay(app, seconds)
        _state.update { it.copy(delay = seconds) }
    }

    fun setDndShort(short: Boolean) {
        AnsweringMachine.setDndShort(app, short)
        _state.update { it.copy(dndShort = short) }
    }

    fun setStrangersAtOnce(atOnce: Boolean) {
        AnsweringMachine.setStrangersAtOnce(app, atOnce)
        _state.update { it.copy(strangersAtOnce = atOnce) }
    }

    fun setLongest(seconds: Int) {
        AnsweringMachine.setLongest(app, seconds)
        _state.update { it.copy(longest = seconds) }
        push()
    }

    /** Not sent: the recorder is told with each call it may answer
     *  (DaemonClient.goAhead) and each test. */
    fun setBeep(on: Boolean) {
        AnsweringMachine.setBeep(app, on)
        _state.update { it.copy(beep = on) }
    }

    fun setSim(sim: String) {
        AnsweringMachine.setSim(app, sim)
        _state.update { it.copy(sim = sim) }
    }

    /** Start recording a greeting - on the recorder, which may use the
     *  microphone; this app holds no permission to. */
    fun startTake() {
        if (take?.isActive == true || _state.value.processingTake || _state.value.takeListening) return
        // Another screen's take holding the microphone - a second window:
        // the recorder would answer "busy", and the hold is that take's.
        val mine = Any()
        if (!Greeting.hold(mine)) return
        stopPreview()
        quiet()
        takeToken = mine
        takeBegan = null
        dropWhenStarted = false
        _state.update { it.copy(takeListening = true) }
        take = scope.launch {
            val start = CaptureDaemon.startTake(app)
            if (start != DaemonClient.TakeStart.RECORDING) {
                letGo(mine)
                // The recorder takes none during a call (its SideCapture,
                // 1.13.1), and says so: said as the call's, not as a recorder
                // down - or, with no call on the phone, as the recorder
                // believing in one that is over.
                val why = when {
                    start != DaemonClient.TakeStart.CALL -> "The recorder could not start recording. Is it running?"
                    CaptureDaemon.callUp(app) ->
                        "Not during a call: the call keeps the microphone. Record it after the call."
                    else -> "The recorder thinks a call is still going on, and none is. Run Diagnostics' Self-test."
                }
                _state.update { it.copy(greetingProblem = why) }
                return@launch
            }
            if (dropWhenStarted) {
                // Left meanwhile: stopped now that it has started, not kept.
                stopOnTheRecorder(mine, since = clock())
                say("the greeting's take was stopped as its screen was left, and not kept")
                return@launch
            }
            takeBegan = clock()
            _state.update { it.copy(recordingTake = true, takeStartedAt = System.currentTimeMillis(), greetingProblem = null) }
            // The recorder stops by itself at thirty seconds; so does this. A
            // call stops it sooner (the recorder's SideCapture, 1.13.1) - and
            // a take cut off by one is no greeting: stopped and not kept, or
            // callers heard a greeting ending mid-word (1.13.1's review).
            // Counted in steps, not by the clock: a test's time is virtual.
            repeat(((Greeting.MAX_SECONDS * 1000L + 500) / CALL_LOOK_MS).toInt()) {
                if (!_state.value.recordingTake) return@launch
                delay(CALL_LOOK_MS)
                // A call's own modes only: a ring's or a screening's, which
                // another app can leave set, would stop every take
                // (DaemonLauncher.callUp; review round 2). The recorder ends
                // the take at the call's off-hook, in a call's mode too.
                if (CaptureDaemon.callUp(app) && _state.value.recordingTake) {
                    _state.update {
                        it.copy(
                            recordingTake = false,
                            greetingProblem = "The take stopped for a call, and was not kept. Record it again after the call.",
                        )
                    }
                    stopOnTheRecorder(mine, since = takeBegan)
                    say("the greeting's take was stopped by a call, and not kept")
                    return@launch
                }
            }
            if (_state.value.recordingTake) stopTake()
        }
    }

    fun stopTake() {
        if (!_state.value.recordingTake) return
        _state.update { it.copy(recordingTake = false) }
        // The take's thirty-second wait goes with it, or Record again would
        // be refused until then. Record stays refused while this fetches:
        // a new take would overwrite the file being read.
        take?.cancel()
        // Record and Delete are greyed meanwhile: a Delete then was undone
        // when the new greeting was saved, the machine left off.
        _state.update { it.copy(processingTake = true) }
        val mine = takeToken ?: Any()
        val since = takeBegan
        // Past the screen: closed from Recents while the take was fetched,
        // the greeting the user had stopped was never saved.
        Greeting.make(mine)
        take = outliving.launch {
            try {
                processTake(mine, since)
            } finally {
                Greeting.made(mine)
                _state.update { it.copy(processingTake = false) }
            }
        }
    }

    /** The stopped take fetched from the recorder, made a greeting of, saved
     *  and sent back. */
    private suspend fun processTake(mine: Any, since: Long?) {
        // Answered, the microphone is shut, and a preview cannot reach the
        // take; not answered, the recorder may record on to its own limit.
        val length = CaptureDaemon.stopTake(app)
        if (length != null) {
            letGo(mine)
        } else {
            holdUntilTheRecorderStopsByItself(mine, since)
        }
        // Answered with nothing: the stop came before the recorder's first
        // read, or its microphone would not open - not a take unsent.
        if (length == 0L) {
            ended("Nothing was recorded. Try again.")
            return
        }
        val pcm = CaptureDaemon.fetchTake(app)
        when (val processed = withContext(Dispatchers.Default) { pcm?.let(Greeting::process) }) {
            is Greeting.Take.Usable -> keep(processed)
            // Not sent - the recorder restarted, a socket cut, the wait out:
            // no word of the voice, which "Nothing was heard" blamed.
            null -> ended("The recorder did not send the take. Try again.")
            Greeting.Take.Silent -> ended("Nothing was heard. Hold the phone as for a call, and speak.")
            Greeting.Take.TooShort -> ended("That was too short for a greeting. Try again.")
            // Past the recorder's own limit: not one of its takes.
            Greeting.Take.TooLong -> ended("That was too long for a greeting. Try again.")
        }
    }

    /** [made], of a take or a file, saved as the greeting and sent to the
     *  recorder. */
    private suspend fun keep(made: Greeting.Take.Usable) {
        // A full disk, or a rename refused: said on the row, where a
        // throw here ended the app.
        val saved = withContext(Dispatchers.IO) { runCatching { Greeting.save(app, made.pcm) } }
        if (saved.isFailure) {
            Log.w(TAG, "answer: the greeting could not be saved", saved.exceptionOrNull())
            ended(NOT_SAVED)
            return
        }
        // A preview of the greeting this replaces, played while it
        // was made, ends with it: the row now tells of the new one.
        stopPreview()
        val sent = CaptureDaemon.uploadGreeting(app, made.pcm)
        _state.update { it.copy(greetingSeconds = made.seconds, greetingProblem = null) }
        // Not sent: said here, and in the log. Not kept for the next
        // screen, which showed it in red as a fault of the greeting -
        // it is saved, and shown - and kept it after the recorder,
        // restarted, had it.
        // On, the keep-alive sends it again; off, it is sent as the
        // machine is switched on (push), not kept in step before.
        if (!sent) {
            val whenSent = if (AnsweringMachine.enabled(app)) SettingsSync.NEXT_CHECK else "once the answering machine is on"
            tell("the recorder will get the new greeting $whenSent")
        }
        // Told once: a recorder that missed the greeting misses the
        // settings too.
        push(asked = sent)
    }

    /**
     * [uri], an audio file picked, made the greeting (GreetingFile). Past the
     * screen, as a take is made one: a reason it was not is kept for the next
     * screen, and until it is over nothing else becomes the greeting, in any
     * window. The recorder is not needed: it gets the greeting once it runs.
     */
    fun useFile(uri: Uri) {
        val mine = Any()
        // A take begun in another window while the picker was up: greyed
        // here, the picker cannot be opened during one.
        if (!Greeting.makeOfFile(mine)) {
            _state.update { it.copy(greetingProblem = "Another greeting was being made. Choose the file again.") }
            return
        }
        _state.update { it.copy(readingFile = true, greetingProblem = null) }
        outliving.launch {
            try {
                when (val read = readFile(uri)) {
                    is GreetingFile.Read.Made -> when (val made = read.take) {
                        is Greeting.Take.Usable -> keep(made)
                        Greeting.Take.Silent -> ended("Nothing can be heard in that file.")
                        Greeting.Take.TooShort -> ended("That file is too short for a greeting.")
                        Greeting.Take.TooLong -> ended("That file is longer than ${Greeting.MAX_SECONDS} seconds.")
                    }
                    GreetingFile.Read.NotAudio -> ended("This phone cannot play that file. Try an MP3 or WAV.")
                    GreetingFile.Read.TooBig ->
                        ended("That file is too big: a greeting is ${Greeting.MAX_SECONDS} seconds at most.")
                    GreetingFile.Read.Unreadable ->
                        ended("That file could not be read. Copy it to the phone and try again.")
                    GreetingFile.Read.NoRoom -> ended(NOT_SAVED)
                }
            } finally {
                Greeting.made(mine)
                _state.update { it.copy(readingFile = false) }
            }
        }
    }

    /** A take or a file that is no greeting, and why, on its row - and, its
     *  screen gone meanwhile, kept for the next one (Greeting.ended), which
     *  showed the old greeting with no word of it. */
    private fun ended(words: String) {
        _state.update { it.copy(greetingProblem = words) }
        if (!scope.isActive) Greeting.ended(words)
    }

    /** The microphone held for [mine], when its Stop went unanswered,
     *  until the recorder's own limit from [since] - the take's start, or
     *  now if it has none - and let go by this take only: a later one, or
     *  another screen's, keeps its own. */
    private fun holdUntilTheRecorderStopsByItself(mine: Any, since: Long?) {
        val limit = (since ?: clock()) + takeLimitMs
        outliving.launch {
            delay((limit - clock()).coerceAtLeast(0))
            letGo(mine)
        }
    }

    /** The take [mine], started at [since], stopped on the recorder from
     *  outside this screen's scope - the screen gone, or left - and the
     *  microphone held until it answers, or its own limit. */
    private fun stopOnTheRecorder(mine: Any, since: Long?) {
        outliving.launch {
            if (runCatching { CaptureDaemon.stopTake(app) }.getOrNull() != null) {
                letGo(mine)
            } else {
                holdUntilTheRecorderStopsByItself(mine, since)
            }
        }
    }

    /**
     * The screen left - Back, a link to another: the greeting's preview
     * stops, and a take still being started or recorded is stopped on the
     * recorder and not kept - one asked to start, once the recorder has
     * started it, as a stop sent first is lost to the start. Left recording,
     * it went on unseen, and anything played over the loudspeaker meanwhile
     * would have become the greeting (read from the code). A take stopped
     * and being made a greeting of finishes.
     */
    fun left() {
        stopPreview()
        if (take?.isActive != true || _state.value.processingTake) return
        if (!_state.value.recordingTake) {
            dropWhenStarted = true
            return
        }
        take?.cancel()
        // Timed from the take's start, read before recordingTake goes: from
        // now, every playing in the app was refused up to half a minute too
        // long.
        val since = takeBegan
        _state.update { it.copy(recordingTake = false) }
        takeToken?.let { stopOnTheRecorder(it, since) }
        say("the greeting's take was stopped as its screen was left, and not kept")
    }

    fun togglePreview() {
        if (_state.value.playing) {
            stopPreview()
            return
        }
        // One being started - its file still being read - is the one: a
        // second was made (the app's tests) and would play on under it,
        // never let go. Nor while the recorder's microphone may be open for a
        // take - asked to start, recording, or stopped and not yet answered:
        // over the loudspeaker the greeting would go into the new one. Once
        // it has answered Stop, a preview plays the greeting there is while
        // the take is made a greeting of.
        // And not while any screen's take does: a second window's preview
        // went into the first one's take.
        if (previewing?.isActive == true || _state.value.takeListening || Greeting.takeListening) return
        quiet()
        previewing = scope.launch {
            // Read where it may be gone: deleted just then, it threw (the
            // app's tests), and nothing caught it.
            val pcm = withContext(Dispatchers.IO) {
                runCatching { Greeting.file(app).takeIf { it.isFile }?.readBytes() }.getOrNull()
            } ?: return@launch
            val track = previewOf(pcm) ?: return@launch
            // Stopped while its player was made - which only a scope off the
            // main thread allows, as the tests' is - or a take begun
            // meanwhile, in any window: not started.
            if (!isActive || Greeting.takeListening) {
                runCatching { track.stop(); track.release() }
                return@launch
            }
            preview = track
            Greeting.previewing(stopThis)
            _state.update { it.copy(playing = true) }
            try {
                delay((pcm.size / 2.0 / Greeting.RATE * 1000).toLong() + 300)
            } finally {
                // At its end, or stopped - from another thread, a take's
                // processing: a stop between the check above and `preview`
                // set found nothing to let go, and the track played on to
                // its end, never released.
                if (preview === track) {
                    preview = null
                    Greeting.previewEnded(stopThis)
                    _state.update { it.copy(playing = false) }
                }
                runCatching { track.stop(); track.release() }
            }
        }
    }

    /**
     * The screen is gone for good: the greeting's preview stops and its
     * player is let go, and a take under way is stopped on the recorder.
     * Closed from Recents mid-preview, the preview played on to its end - the
     * wait that stops it went with the screen - and was never released;
     * mid-take, the recorder went on recording the microphone for up to
     * thirty seconds, and refused a new take until then. The take is told to
     * stop in a scope of its own, as this screen's has ended by now, and is
     * not kept: recording, or asked to start. A take whose Stop was tapped
     * is made a greeting of past the screen (stopTake), and stopped again
     * here, which its hold shrugs off. A stop sent before the recorder's yes
     * to Record can reach it before the start, and the take then runs to its
     * own limit.
     */
    fun close() {
        stopPreview()
        // Its hold on the whole process (Greeting.takeListening) is let go by
        // the stop's answer, or the recorder's own limit.
        if (_state.value.takeListening) {
            takeToken?.let { stopOnTheRecorder(it, if (_state.value.recordingTake) takeBegan else null) }
        }
    }

    private fun stopPreview() {
        // The preview's wait as well, and one still being started: left, it
        // held every tap off until its length was out, and a take could
        // start under it.
        previewing?.cancel()
        previewing = null
        preview?.let { runCatching { it.stop(); it.release() } }
        preview = null
        Greeting.previewEnded(stopThis)
        _state.update { it.copy(playing = false) }
    }

    fun deleteGreeting() {
        if (_state.value.processingTake || _state.value.takeListening || Greeting.takeListening ||
            Greeting.making.value != null
        ) {
            return
        }
        stopPreview()
        Greeting.delete(app)
        AnsweringMachine.setEnabled(app, false)
        _state.update { it.copy(greetingSeconds = null, enabled = false) }
        // Past the screen, as push is.
        outliving.launch {
            val dropped = CaptureDaemon.syncGreeting(app)
            val off = CaptureDaemon.setAnswering(app)
            // Missed, the recorder keeps the deleted greeting until the next
            // keep-alive run drops it (SettingsSync: a greeting gone is
            // compared with the machine off too) or its next start
            // (pushMode). It answers no call meanwhile: the app gives it no
            // go-ahead without a greeting (AnsweringMachine.decide).
            if (!dropped || !off) tell("the recorder will drop the greeting ${SettingsSync.NEXT_CHECK}")
        }
    }

    /** Stage one: the no-call checks, on the recorder - [asked] by a tap on
     *  their row, or run as the screen opens with none run yet. */
    fun runChecks(asked: Boolean = true) {
        if (_state.value.checking) return
        _state.update { it.copy(checking = true) }
        scope.launch {
            val fields = CaptureDaemon.stageOne(app)
            if (fields == null) {
                // Told only when asked: run on each opening (and each turn of
                // the phone, which opens the screen again), it was a snackbar
                // every time while the recorder was down.
                (if (asked) tell else say)("the answering machine's checks need the recorder running")
            } else {
                AnswerDiagnostics.rememberStageOne(app, fields)
                val stage = AnswerDiagnostics.stageOne(fields)
                AnswerDiagnostics.routeAfterChecks(stage, AnsweringMachine.route(app))?.let {
                    AnsweringMachine.setRoute(app, it)
                    push(asked)
                }
                _state.update { it.copy(stageOne = stage) }
            }
            _state.update { it.copy(checking = false) }
        }
    }

    /**
     * Stage two: a test call. Incoming - the next call in three minutes is
     * answered, whoever makes it; or outgoing - the recorder dials [number],
     * a line that answers by itself. The recorder plays the check tone and
     * the greeting, and measures.
     */
    fun startTest(incoming: Boolean, number: String = "") {
        // One at a time: the row takes no tap while a test is on, and a tap
        // that came as one began arms nothing more.
        if (_state.value.test != null) return
        // A test answers whoever calls in its three minutes: never in the day
        // after an emergency call, when that may be them calling back. Nor is
        // an emergency number ever called for one (the screen says so too).
        if (incoming && EmergencyPause.pausedUntil(app) != null) {
            tell("no test call for a day after an emergency call - unless you answer again now")
            return
        }
        if (!incoming && EmergencyPause.isEmergencyNumber(app, number)) {
            tell("an emergency number is never called for a test")
            return
        }
        // One arming at a time, whichever screen makes it - JemRec swiped
        // away and opened again while the recorder armed, say: the entry
        // keeps whichever answer came last, and the recorder whichever
        // arming reached it last, so two at once would be filed under each
        // other.
        if (!testArming.compareAndSet(false, true)) {
            tell("a test call is being armed already")
            // Shown here once it is - or why it was not.
            readPendingTest()
            return
        }
        val armingSeq = armingsBegun.incrementAndGet()
        // A test from before still to be read is read first. Armed by the
        // recorder and not answered, the new one would leave the old entry
        // to be read with its result (a recorder before 0.31 names no
        // arming in its results).
        if (AnswerDiagnostics.pendingTest(app) is AnswerDiagnostics.PendingTest.Armed) {
            testArming.set(false)
            tell("the last test call is read first; start the next one when it is")
            readPendingTest()
            return
        }
        // Shown at once: arming takes the recorder a moment - one before
        // 0.31 places an outgoing test's call before it answers - and the
        // greeting deleted meanwhile would leave the test nothing to play.
        _state.update { it.copy(test = "arming", testIncoming = incoming) }
        // Armed, and noted, in the background, not in the screen's scope:
        // with the screen closed meanwhile (from Recents) the recorder arms
        // all the same and answers the caller, and the next screen reads the
        // test only if it was noted.
        val armed = outliving.async {
            try {
                // The test plays the greeting the recorder has, on the route
                // the recorder has: both brought up to date first.
                CaptureDaemon.syncGreeting(app)
                CaptureDaemon.setAnswering(app)
                // The recorder's own windows: three minutes for a caller, and
                // fifteen seconds for the call it dials to go out. Their end
                // is the test's id too, sent with the arming: the recorder
                // names its results with it.
                val window = if (incoming) 180_000L else 15_000L
                val until = System.currentTimeMillis() + window
                val reply = CaptureDaemon.armTest(app, incoming, number, arming = until).let {
                    if (it == TestArming.UNANSWERED) afterNoAnswer(until) else it
                }
                if (reply == TestArming.ARMED) AnswerDiagnostics.noteTestArmed(app, incoming, until)
                val words = if (reply == TestArming.ARMED) null else refusal(reply, incoming)
                // Kept, before the flag goes, for a screen that waited for
                // this arming: its words go to this screen, which may be gone.
                if (words != null) {
                    refusals[armingSeq] = words
                    refusals.keys.removeIf { it <= armingSeq - 8 }
                }
                Triple(window, until, words)
            } finally {
                testArming.set(false)
            }
        }
        scope.launch {
            val (window, until, words) = armed.await()
            if (words != null) {
                _state.update { it.copy(test = null) }
                tell(words)
                return@launch
            }
            _state.update {
                it.copy(test = "armed", testIncoming = incoming, testUntil = until, askHeard = null)
            }
            watchTest(window)
        }
    }

    /** Why an arming armed nothing, in words, by the recorder's [reply]. */
    private fun refusal(reply: TestArming?, incoming: Boolean): String = when (reply) {
        TestArming.BAD_NUMBER -> "that number cannot be dialled"
        TestArming.EMERGENCY -> "an emergency number is never called for a test"
        TestArming.NO_GREETING -> "the recorder does not have your greeting yet - try again in a moment"
        TestArming.BUSY -> "the last test call is still going on"
        // It may have armed all the same, and the recorder cannot say whose
        // its results are - one before 0.31 - or cannot be asked: told, not
        // watched.
        TestArming.UNANSWERED -> if (incoming) {
            "the recorder did not answer, and may have armed the test all the same: " +
                "a call in the next three minutes may be answered with your greeting, unread"
        } else {
            "the recorder did not answer, and may be placing the call all the same; how it goes is not read"
        }
        else -> "the recorder could not arm a test call"
    }

    /**
     * An arming the recorder did not answer, told by its last test's
     * results: [TestArming.ARMED] when they name this arming ([until], the
     * id sent with it), null - not armed - when they name another; still
     * [TestArming.UNANSWERED] when it cannot be asked, or names none (a
     * recorder before 0.31).
     */
    private suspend fun afterNoAnswer(until: Long): TestArming? {
        val named = CaptureDaemon.testResult(app)?.let(AnswerDiagnostics::arming) ?: return TestArming.UNANSWERED
        return if (named == until) TestArming.ARMED else null
    }

    /**
     * The recorder asked how the test goes, at once and then every two
     * seconds - at least once, however late: a screen opened after the
     * window, the call long over, still finds the result the recorder keeps
     * until the next test. The test is done with on the recorder's word
     * only: its result, a recorder started since, or the window out with
     * no call. Anything else as the watch ends - the recorder not to be
     * asked, or the call still under way - keeps it for the next opening.
     */
    private fun watchTest(window: Long) {
        testWatch?.cancel()
        testWatch = scope.launch {
            val until = System.currentTimeMillis() + window + 120_000L
            var ending: String? = null
            // The state the last ask was answered with; null, not answered.
            var last: String? = null
            while (true) {
                val result = CaptureDaemon.testResult(app)
                last = result?.get("state")
                // Results that name another arming are not this test's: a
                // recorder from 0.31 on says whose they are.
                val another = result?.let(AnswerDiagnostics::arming)?.let { it != _state.value.testUntil } == true
                when {
                    // A recorder started since keeps no test: nothing will
                    // come, and it is said now, not when the window is out.
                    last == "none" -> {
                        ending = "the recorder restarted, so no test call is armed now"
                        break
                    }
                    another -> {
                        ending = "the recorder no longer has this test call"
                        break
                    }
                    last == "running" -> _state.update { it.copy(test = "running") }
                    last == "done" -> {
                        finishTest(result!!)
                        return@launch
                    }
                    // A call that rang in the window's last moment is
                    // answered three seconds on, and is "running" once its
                    // greeting starts (ANSWER_GRACE_MS).
                    last == "armed" -> if (System.currentTimeMillis() > _state.value.testUntil + ANSWER_GRACE_MS) {
                        ending = "no test call came"
                        break
                    }
                }
                if (System.currentTimeMillis() >= until) break
                delay(2_000)
            }
            // Taken meanwhile elsewhere: what was left is this screen's to
            // show, not this watch's ending (followOther).
            val ours = (AnswerDiagnostics.pendingTest(app) as? AnswerDiagnostics.PendingTest.Armed)?.until ==
                _state.value.testUntil
            when {
                !ours -> if (followOther()) return@launch
                ending != null -> if (AnswerDiagnostics.takeArmedTest(app, _state.value.testUntil, asking = null)) {
                    told(ending)
                } else if (followOther()) {
                    return@launch
                }
                // Still under way: its result comes when it ends.
                last == "running" -> say("the test call is still going on; how it went is read when this screen next opens")
                // The recorder not to be asked - down, say: the same one,
                // up again, still holds the result.
                else -> say("the recorder could not be asked how the test call went; it is asked again when this screen next opens")
            }
            _state.update { it.copy(test = null) }
        }
    }

    private fun finishTest(result: Map<String, String>) {
        val type = AnswerDiagnostics.callType(result["voice"]?.toIntOrNull() ?: -1, result["wifi"]?.toIntOrNull() ?: -1)
        val verdict = AnswerDiagnostics.verdict(result)
        val messages = AnswerDiagnostics.messages(
            result, _state.value.testIncoming, if (MonoCallsSetting.of(app)) "mono" else "stereo",
        )
        // Only someone who called can say. An outgoing test reached a
        // machine; its verdict is the measurements'. Nor after the recording
        // stopped: the greeting was not played into it, or cut short, and a
        // No would move the greeting's route, which is not what failed.
        val stopped = messages?.check == AnswerDiagnostics.MessageCheck.STOPPED
        val asking = if (_state.value.testIncoming && verdict != AnswerDiagnostics.Verdict.FAILS && !stopped) type else null
        // Taken elsewhere first: shown here, not acted on twice
        // (followOther).
        if (!AnswerDiagnostics.takeArmedTest(app, _state.value.testUntil, asking)) {
            followOther()
            return
        }
        Log.i(TAG, "answer: test on $type -> $verdict ($result)")
        // A recorder before 0.31 says nothing of the mixer, nor one whose
        // test played no greeting: as before, the app's route counts as the
        // one tested.
        AnswerDiagnostics.record(app, type, verdict, mixer = result["mixer"] == "1")
        AnswerDiagnostics.recordMessages(app, type, messages, result["lost"])
        if (stopped) told("the recording stopped during the test call, so a message could be cut short or lost")
        if (verdict == AnswerDiagnostics.Verdict.FAILS) {
            // A microphone that would not mute is this phone's, whichever way
            // the greeting goes: no reason to try the other. Said after a
            // stop too (1.15's review). The route is not moved for a greeting
            // a stopped recording cut short: that is not the route failing.
            if (result["mute"] == "0") {
                told("the microphone did not stay muted, so the caller would hear the room")
            } else if (!stopped) {
                tryTheOtherRoute(type, ::told)
            }
        }
        _state.update { withResults(it.copy(test = null, askHeard = asking)) }
    }

    /**
     * The test this screen watched, taken elsewhere: what was left is shown
     * here, as an opening would show it - the results put down, the question
     * if one is asked, and a newer test armed, watched on. True for a newer
     * test: called from the watch, which the new watch replaces, so the
     * caller returns. Since 0.30 JemRec's own ways in bring its one window
     * forward; a second screen is open only if the tile's long press started
     * one over a picker, or the launcher's intent came into another app's
     * task. Until then the tile, the media notification and a notification's
     * tap each could open one.
     */
    private fun followOther(): Boolean {
        val pending = AnswerDiagnostics.pendingTest(app)
        val results = AnswerDiagnostics.results(app)
        if (pending is AnswerDiagnostics.PendingTest.Armed && pending.until != _state.value.testUntil) {
            _state.update {
                withResults(it.copy(test = "armed", testIncoming = pending.incoming, testUntil = pending.until, askHeard = null), results)
            }
            watchTest(pending.until - System.currentTimeMillis())
            return true
        }
        _state.update {
            withResults(it.copy(test = null, askHeard = (pending as? AnswerDiagnostics.PendingTest.Asking)?.callType), results)
        }
        return false
    }

    /** A test call's ending: told on this screen, only logged over another
     *  (a watch runs on while the user is elsewhere in JemRec). */
    private fun told(text: String) = if (shown()) tell(text) else say(text)

    /** Stage three: what the caller heard. */
    fun heard(type: String, heard: Boolean) {
        // Answered on another screen already: that answer stands.
        if (AnswerDiagnostics.takeQuestion(app, type)) {
            AnswerDiagnostics.record(app, type, if (heard) AnswerDiagnostics.Verdict.WORKS else AnswerDiagnostics.Verdict.FAILS)
            // Unheard is as failed as measured wrong.
            if (!heard) tryTheOtherRoute(type, tell)
        }
        _state.update { withResults(it.copy(askHeard = null)) }
    }

    /** The route just failed on a [type] of call: the other one next time,
     *  where AnswerDiagnostics.routeAfterFailure says so. */
    private fun tryTheOtherRoute(type: String, speak: (String) -> Unit) {
        val other = AnswerDiagnostics.routeAfterFailure(
            AnsweringMachine.route(app), _state.value.stageOne, AnswerDiagnostics.results(app), type,
            AnswerDiagnostics.mixerTypes(app),
        ) ?: return
        AnsweringMachine.setRoute(app, other)
        push()
        speak("the greeting did not reach the call; the next test tries the other way")
    }

    /** The question put aside: not asked again. */
    fun dismissHeard() {
        _state.value.askHeard?.let { AnswerDiagnostics.takeQuestion(app, it) }
        _state.update { it.copy(askHeard = null) }
    }

    /** The carrier's own voicemail timer - slow: the network is asked. */
    fun checkCarrier() {
        if (_state.value.checkingCarrier) return
        _state.update { it.copy(checkingCarrier = true) }
        scope.launch {
            val answer = CaptureDaemon.forwarding(app)
            _state.update { it.copy(checkingCarrier = false, carrier = answer ?: "error") }
        }
    }

    /** Keep the carrier's voicemail, after 30 s - on the user's tap only. */
    fun carrierWaitLonger() {
        if (_state.value.checkingCarrier) return
        _state.update { it.copy(checkingCarrier = true) }
        scope.launch {
            val answer = CaptureDaemon.setForwarding(app, 30)
            _state.update {
                it.copy(checkingCarrier = false, carrier = answer?.removePrefix("set ")?.removePrefix("unchanged ") ?: "error")
            }
            carrierRefusal(answer)?.let(tell)
        }
    }

    /** The carrier's answer to Wait 30 seconds, in words; null when it took.
     *  Until 0.30 the recorder's own words went to the log: "null", "error
     *  3", "unchanged off 0". */
    internal fun carrierRefusal(answer: String?): String? {
        val code = answer?.removePrefix("error ")?.toIntOrNull()
        return when {
            // The app's own wait ran out, or no recorder: the change may have
            // gone through all the same.
            answer == null -> "no answer came from the recorder; ask your carrier again to see if it took"
            answer.startsWith("set ") -> null
            answer.startsWith("unchanged off") -> "your carrier's voicemail is off, so there was nothing to change"
            answer.startsWith("unchanged error") -> "the phone's forwarding could not be read, so nothing was changed"
            answer.startsWith("unchanged") -> "your carrier did not say when its voicemail answers, so nothing was changed"
            answer == "error timeout" -> "no answer came in time"
            // TelephonyManager.CallForwardingInfoCallback's results, read from
            // Android 16's framework classes (2026-11-08): 2 the fixed dialing
            // numbers' check, 3 not supported, 1 no reason given.
            code == 2 -> "the phone's fixed dialing numbers did not allow the change"
            code == 3 -> "this phone or carrier does not take this change"
            code != null -> "the change did not go through, and no reason was given"
            // Not a result of the call's at all: it could not be made - an
            // exception through the recorder's reflection, no telephony.
            else -> "the recorder could not make the change on this phone"
        }
    }

    fun copyReport() {
        val text = AnswerDiagnostics.report(
            AnswerDiagnostics.rawStageOne(app), AnswerDiagnostics.results(app), AnsweringMachine.route(app),
            appVersion(app), AnswerDiagnostics.mixerTypes(app), AnswerDiagnostics.messagesResults(app),
        )
        reportToClipboard(app, "JemRec answering machine report", text)
    }

    internal companion object {
        /** How often a take being recorded looks for a call. */
        private const val CALL_LOOK_MS = 500L

        /** For what has to reach the recorder after the screen is gone.
         *  The screen tests let each test's sends end before the next
         *  (ScreenTest.stopViewModels). */
        internal val outliving = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        const val TAG = "JemRec"

        private const val NOT_SAVED = "The greeting could not be saved. Is the phone's storage full?"

        /** The recorder's three seconds to answer a test, its wait of up to
         *  eight for the call's audio, two more for Android's word on a mode
         *  asked for late in it (its AnswerMachine.APPLIED_WAIT_MS), and a
         *  poll: 13 s, with 2 to spare. */
        const val ANSWER_GRACE_MS = 15_000L
    }
}
