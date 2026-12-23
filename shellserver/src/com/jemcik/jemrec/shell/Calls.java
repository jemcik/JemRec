package com.jemcik.jemrec.shell;

import android.os.SystemClock;

import com.genymobile.scrcpy.util.Ln;

import java.io.File;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The call and recording state, and what is done about a call as it starts
 * and ends - the rules being CallDecisions'. One lock for all of it (LOCK).
 */
final class Calls {

    private Calls() {
    }

    /**
     * The one lock of the call and recording state. Its holders: a call's
     * start and end, a recording begun and stopped, a message split off,
     * 'S', 'K' and LIST, a quit's and debugging off's look at busy, and the
     * debugging-off wait. It was Main.class, which Main's synchronized
     * methods held too; every holder takes this one. (The refusals' log held
     * it too, until it was given its own: LoopbackServer.refuse.)
     */
    static final Object LOCK = new Object();

    /**
     * Mid-call - recording, ringing with an answer on its way, or waiting on
     * an ask-first answer - or a file being fetched, or a call's row being
     * marked missed: what a QUIT, or debugging off, waits out. A fetch cut
     * short by the exit is told from a finished one and fetched again
     * (Wire.FETCH_LENGTH), the copy made twice; a mark cut short leaves the
     * call answered (1.16's review). Call with LOCK held.
     */
    static boolean busyLocked() {
        AnswerMachine machine = Answering.answerMachine;
        return CallDecisions.busy(activeRecording != null, callActive, fetches.get() + marks.get(),
                machine == null ? null : machine.state(), Answering.cutSettling());
    }

    /** The mode in force: one of CallDecisions.MODE_*, OFF until told
     *  otherwise (see there). */
    static volatile int recordingMode = CallDecisions.MODE_OFF;

    /** The call being recorded right now, or null between calls. */
    static volatile @Nullable RecordingSession activeRecording;

    /** Whether a call is up, and its direction - so an on-demand yes that
     *  arrives mid-call knows what it is starting. */
    static volatile boolean callActive;
    /** Calls begun, and the latest of them that has ended: a CALL_STARTED
     *  still being retried for a call already over is dropped (see Wakes.wake). */
    static volatile long callSeq;
    static volatile long endedSeq;
    static volatile boolean callIncoming;
    /** The phone call in progress was up already when this recorder began
     *  to watch (CallStates: its first state was off-hook, a ring over a
     *  call already up, or an idle with a phone call in Telecom and the
     *  audio in a call, or it was found off-hook on the SIMs at the watch's
     *  start): which way it went is not known, and the app matches its recording to the call up
     *  at its start (the "_joined" tag, Checks.recfileTag). */
    static volatile boolean callJoined;

    /** The app was told of the call up, by a start's wake: its end is told
     *  too (CallDecisions.endWakes). A message's own wake is AnswerEffects',
     *  and its outcome says as much. */
    private static volatile boolean callTold;

    /** The wake extras that say a call was joined mid-call, or none. */
    static String[] joinedExtra() {
        return callJoined ? new String[] {"--ez", "joined", "true"} : new String[0];
    }

    /** The messenger app of the call in progress; null for a phone call or none. */
    static volatile @Nullable String callVoipApp;
    /** Which way that app's call went, where Telecom said (Google Meet's);
     *  null where it did not, or for a phone call. */
    static volatile @Nullable Boolean callAppIncoming;

    /** Until when a skip the app asked for holds, on
     *  SystemClock.elapsedRealtime: on the wall clock, one set back would
     *  hold it open for a call that never came, and leave out a later one. */
    static volatile long skipUntil;

    /** When the recording in progress captured its first sample, on the
     *  answering machine's clock (SystemClock.elapsedRealtime): the
     *  message's start is counted from here, as the app places it - by the
     *  packets' own stamps, from the first (PacketClock's fromFirst). Those
     *  run on the monotonic clock (System.nanoTime), this on elapsedRealtime:
     *  the two keep the same pace while the phone is awake, as it is in a
     *  call, and part only over a sleep (Voip). */
    static volatile long captureStartedAt;

    /** Start capturing the current call to a file. Returns its name, or null if
     *  it could not start or one is already running. Does NOT wake the app. */
    static @Nullable String beginRecording(boolean incoming, @Nullable String app,
            @Nullable Boolean appIncoming) {
        synchronized (LOCK) {
            if (activeRecording != null) {
                Ln.w("recording: a call is already being recorded");
                return activeRecording.name;
            }
            endSideCapturesLocked();
            try {
                captureStartedAt = 0;
                activeRecording = RecordingSession.start(incoming, app, appIncoming, callJoined && app == null);
            } catch (Throwable t) {
                Ln.e("recording: could not start", t);
                activeRecording = null;
                return null;
            }
            return activeRecording.name;
        }
    }

    /** Captures open outside a call's recording (SideCapture): the
     *  self-test's, a greeting take. Under LOCK. */
    private static final java.util.List<SideCapture> sideCaptures = new java.util.ArrayList<>();

    /** Whether [side] may open its capture: not while a call is up or being
     *  recorded (CallDecisions.sideCaptureAllowed). Claimed, a call's
     *  recording that begins ends it first. */
    static boolean claimSideCapture(SideCapture side) {
        synchronized (LOCK) {
            if (!CallDecisions.sideCaptureAllowed(activeRecording != null, callActive)) {
                return false;
            }
            sideCaptures.add(side);
            return true;
        }
    }

    /** [side]'s capture is over, by itself or ended. */
    static void releaseSideCapture(SideCapture side) {
        synchronized (LOCK) {
            sideCaptures.remove(side);
        }
    }

    /** Each capture open outside a call's recording ended, its capture
     *  released, as a call comes up and before a call's capture opens beside
     *  it: a second capture there can cost the call a side (SideCapture). All
     *  are stopped first, then waited for, SideCapture.END_WAIT_MS at most
     *  for them all. An owner releases (SideCapture.released) before it takes
     *  LOCK to leave, so this wait cannot hold it. Call with LOCK held. */
    private static void endSideCapturesLocked() {
        if (sideCaptures.isEmpty()) {
            return;
        }
        java.util.List<SideCapture> held = SideCapture.endAll(sideCaptures, SideCapture.END_WAIT_MS);
        for (SideCapture side : sideCaptures) {
            Ln.i("recording: " + side.what + " ended - a call began"
                    + (held.contains(side) ? "; it did not let go within " + SideCapture.END_WAIT_MS + " ms" : ""));
        }
        sideCaptures.clear();
    }

    /** Off-hook handling, by mode: automatic records at once; on-demand asks
     *  first and records nothing until the yes comes back as Wire.COMMAND_START. */
    static void onCallStart(boolean incoming, boolean joined) {
        onCallStart(incoming, joined, null, null);
    }

    /**
     * A call starting - a phone call ([app] null), or a messenger call in
     * [app]. One at a time: a phone call during a messenger call, or the other
     * way round, leaves the first one's recording running and is not recorded
     * itself, and neither one's end can stop the other's recording.
     * [appIncoming]: which way an app's call went, where Telecom said.
     */
    static void onCallStart(boolean incoming, boolean joined, @Nullable String app, @Nullable Boolean appIncoming) {
        synchronized (LOCK) {
            AnswerMachine machine = Answering.answerMachine;
            CallDecisions.Start start = CallDecisions.start(callActive, app != null, callVoipApp != null,
                    machine != null && machine.takingMessage(),
                    CallDecisions.skipOpen(skipUntil, SystemClock.elapsedRealtime()));
            if (start == CallDecisions.Start.IGNORED) {
                Ln.w("recording: a " + (app != null ? "messenger" : "phone") + " call started during "
                        + (callVoipApp != null ? "a messenger call" : "a phone call") + "; not recording it");
                return;
            }
            if (!callActive) {
                callSeq++;
                callTold = false;
            }
            callActive = true;
            // A call up ends every capture of the recorder's own, recorded or
            // not: in Off, in Ask first before Record, and for a call the
            // rules leave out, a greeting take ran on through it (1.13.1's
            // review). A recording asked for later finds none (beginRecording).
            endSideCapturesLocked();
            callIncoming = incoming;
            callJoined = joined && app == null;
            callVoipApp = app;
            callAppIncoming = app != null ? appIncoming : null;
            if (start == CallDecisions.Start.MESSAGE) {
                // A call this process answered: the recording IS the message,
                // whatever the mode - switching the answering machine on is
                // the consent to record one. No start-of-call wake: the
                // message's own (MESSAGE_STARTED) follows with the greeting.
                // Not once the user took the call: an off-hook then - a
                // waiting call - is theirs, asked about as in any call.
                beginRecording(incoming, null, null);
                return;
            }
            if (start == CallDecisions.Start.SKIPPED) {
                skipUntil = 0;
                Ln.i("recording: the rules leave this call out; not recording it");
                return;
            }
        }
        RecordingSession running = activeRecording;
        switch (CallDecisions.byMode(recordingMode, app != null, running != null)) {
            case RECORD:
                String name = beginRecording(incoming, app, appIncoming);
                if (name != null) {
                    // The app shows a "recording" notification; no audio needed.
                    callTold = true;
                    Wakes.wake(Wakes.ACTION_CALL_STARTED, incoming, name, app, joinedExtra());
                }
                break;
            case RECORDING_ALREADY:
                // Already said yes to, and recording: a second off-hook
                // in the same call (call waiting) is not a new question -
                // asked again, "Not now" would stop nothing. (It runs: the
                // decision is this only while one does.)
                if (running != null) {
                    callTold = true;
                    Wakes.wake(Wakes.ACTION_CALL_STARTED, incoming, running.name, app, joinedExtra());
                }
                break;
            case ASK:
                // Nothing is captured yet. Ask; an empty rec-file says "prompt".
                Ln.i("recording: on-demand, asking before recording");
                callTold = true;
                Wakes.wake(Wakes.ACTION_CALL_STARTED, incoming, "", app, joinedExtra());
                break;
            default:
                Ln.i(recordingMode == CallDecisions.MODE_OFF ? "recording: switched off, not recording this call"
                        : "recording: phone calls are switched off, not recording this one");
                break;
        }
    }

    /**
     * The user took over a call the answering machine answered, in Ask first
     * or with phone calls switched off: the recording so far is the message -
     * kept as one, or dropped with no word in it - and nothing more is
     * recorded unless the user says so at the Record prompt this puts up
     * ([asks]: Ask first). A recording started there is the user's own: at the
     * call's end it is named as taken, from before its first sample
     * (Checks.takenRecfile: "_from0"), and kept whole.
     */
    static void splitOffMessage(AnswerMachine.Outcome part, boolean asks) {
        synchronized (LOCK) {
            RecordingSession rec = activeRecording;
            CallDecisions.Split split = CallDecisions.split(callActive, rec != null, part.speechAt != 0);
            if (split == CallDecisions.Split.NOTHING) {
                // The call ended as it was taken: its end has named it.
                Ln.i("answer: the call was taken as it ended; nothing to split");
                return;
            }
            if (rec == null) {
                // NO_RECORDING
                Ln.w("answer: the call was taken; there was no recording of it to split");
            } else {
                rec.stop();
                File file = new File(Paths.REC_DIR, rec.name);
                if (split == CallDecisions.Split.DROP) {
                    Ln.i("answer: the call was taken before a word was left; " + rec.name + " dropped -> "
                            + file.delete());
                } else {
                    // Lost under the caller before the takeover, the message
                    // is named so too (Checks.earlyRecfile), first.
                    String base = rec.missedMs > 0 ? Checks.earlyRecfile(rec.name, rec.missedMs) : rec.name;
                    String renamed = Checks.messageRecfile(base, part.messageStart(), captureStartedAt, false,
                            false, false);
                    if (file.renameTo(new File(Paths.REC_DIR, renamed))) {
                        Paths.syncNames();
                        Ln.i("answer: the call was taken; the message so far -> " + renamed);
                    } else {
                        Ln.w("answer: the call was taken; could not name " + rec.name + " as a message");
                    }
                }
                activeRecording = null;
            }
        }
        // Even with nothing recorded - a recording that could not start: the
        // prompt is what tells the app the message is over, or, with nothing
        // to ask, that it was taken.
        if (asks) {
            Wakes.wake(Wakes.ACTION_CALL_STARTED, callIncoming, "", null);
        } else {
            Wakes.wake(Wakes.ACTION_MESSAGE_TAKEN, true, "", null);
        }
    }

    private static void stopRecording(@Nullable AnswerMachine.Outcome outcome) {
        synchronized (LOCK) {
            RecordingSession rec = activeRecording;
            if (rec == null) {
                return;
            }
            rec.stop();
            CallDecisions.Ending ending = endingOf(outcome);
            String name = nameAtEnd(rec, outcome, ending);
            // ONLY NOW. LIST hides the active recording so the app never collects
            // a file that is still being written - and until stop() has returned,
            // it still is. Clearing this first, as it used to, opened a window in
            // which a list from the app's reconcile would have offered it a
            // truncated file, and a truncated file reads as a complete one.
            activeRecording = null;
            if (ending == CallDecisions.Ending.TEST) {
                // The app is still told when the call began: an app whose
                // save does not know the name is gone by the next start.
                Wakes.wake(Wakes.ACTION_CALL_ENDED, rec.incoming, name == null ? "" : name, null,
                        "--ez", "test", "true", "--el", "started", String.valueOf(rec.startedAt));
                return;
            }
            // Now the file is complete and at rest, tell the app to come and get it.
            Wakes.wake(Wakes.ACTION_CALL_ENDED, rec.incoming, name == null ? "" : name, rec.app);
        }
    }

    /** Whether the answering machine was taking a message - or a test call -
     *  as Android's framework ended (endForRestart): handed to the fresh
     *  recorder, which hangs that call up (FrameworkWatch.startSuccessor,
     *  Answering.cutMessageStart). */
    static volatile boolean messageAtRestart;

    /**
     * Android's framework ended under this process (FrameworkRestart): the
     * recording in progress closed - listed, for the app to collect from the
     * fresh recorder - and nothing else of a call's end: its wake, the
     * answering machine's end and the missed-call mark each go through a
     * service that went with the framework. Named as at a call's end
     * (nameAtEnd), by the answering machine's call as it stands: a test
     * call's for the app to drop (the restarted app no longer knows a test
     * was armed), a message's with where it starts, a call taken over from
     * when it was. A message still being taken is handed over: Android's
     * audio restarts without its mute, and the fresh recorder mutes again
     * and hangs that call up.
     */
    static void endForRestart() {
        // Before the lock, which a call's end on the main looper may hold.
        AnswerMachine machine = Answering.answerMachine;
        AnswerMachine.Outcome outcome = restartOutcome(machine);
        // Where the machine did not say: a test call still named as one,
        // from what it keeps for any thread (answered, testCall and state
        // are volatile).
        boolean test = outcome != null ? outcome.test
                : machine != null && machine.answeredThisCall() && machine.testing();
        CallDecisions.Ending ending = CallDecisions.ending(outcome != null || test, test,
                outcome != null && outcome.isMessage());
        synchronized (LOCK) {
            RecordingSession rec = activeRecording;
            if (rec == null) {
                Ln.i("framework: no recording to close");
                return;
            }
            rec.stop();
            String name = nameAtEnd(rec, outcome, ending);
            activeRecording = null;
            if (name != null) {
                Ln.i("framework: closed " + name + " for the app to collect");
            }
        }
    }

    /** The answering machine's call as it stands, and whether it takes a
     *  message (messageAtRestart), read on the main looper, where the
     *  machine keeps it - the looper runs on through the framework's end
     *  (FrameworkRestart.loopThrough). Null where the machine had no part
     *  in the call, or did not answer in time (Hop.WAIT_MS): then a message
     *  being taken is still handed over - its state is kept for any thread -
     *  and the recording named as a call's the machine had no part in, a
     *  test's excepted (endForRestart). */
    private static @Nullable AnswerMachine.Outcome restartOutcome(@Nullable AnswerMachine machine) {
        if (machine == null) {
            return null;
        }
        AnswerMachine.Outcome outcome = null;
        try {
            outcome = Answering.onMain(machine::soFar);
        } catch (Exception e) {
            Ln.w("framework: the answering machine did not say how its call stands: " + e);
        }
        messageAtRestart = machine.takingMessage();
        if (messageAtRestart) {
            Ln.i("framework: the answering machine was taking a message; handed to the fresh recorder");
        }
        return outcome;
    }

    private static CallDecisions.Ending endingOf(@Nullable AnswerMachine.Outcome outcome) {
        return CallDecisions.ending(outcome != null, outcome != null && outcome.test,
                outcome != null && outcome.isMessage());
    }

    /**
     * The name a stopped recording leaves with, by what the answering
     * machine says of its call ([outcome], null where it had no part, and
     * [ending] from it) - one rule at a call's end (stopRecording) and as
     * Android's framework ends (endForRestart). A test's, for the app to
     * drop. Any other stopped before its call, as stopped early; then a
     * message, named with where it starts, so whichever collector takes it
     * - the hang-up's, or a reconcile days later - trims it the same way and
     * knows it for a message; a call the user took over, theirs, an
     * ordinary recording from when they took it - or the caller's first
     * words, if earlier; in Ask first, all of what they said Record to (see
     * splitOffMessage). The name it has now; null for a test's that could
     * not be named so, and was deleted. Call with LOCK held, the recording
     * stopped.
     */
    private static @Nullable String nameAtEnd(RecordingSession rec, @Nullable AnswerMachine.Outcome outcome,
                                              CallDecisions.Ending ending) {
        if (ending == CallDecisions.Ending.TEST) {
            return nameTest(rec);
        }
        String name = nameEarly(rec);
        if (outcome == null) {
            return name;
        }
        boolean taken = ending == CallDecisions.Ending.TAKEN;
        String renamed = taken
                ? Checks.takenRecfile(name, outcome.takenStart(), captureStartedAt)
                : Checks.messageRecfile(name, outcome.messageStart(), captureStartedAt, outcome.nothingLeft(),
                        outcome.greetingFailed, outcome.hungUpByUser());
        if (new File(Paths.REC_DIR, name).renameTo(new File(Paths.REC_DIR, renamed))) {
            name = renamed;
            Paths.syncNames();
        } else {
            Ln.w("answer: could not name " + name + (taken ? " with where the call was taken" : " as a message"));
        }
        Ln.i(taken ? "answer: the user took the call - " + name + " is an ordinary recording"
                : "answer: message recorded -> " + name);
        return name;
    }

    /** A stopped recording that ended before its call did, said in its
     *  name, which every collector reads - the hang-up's, or a reconcile
     *  days later - for the app to say it stopped early
     *  (RecordingSession.Ending). The name it has now. Call with LOCK held. */
    private static String nameEarly(RecordingSession rec) {
        String name = rec.name;
        if (rec.missedMs > 0) {
            String early = Checks.earlyRecfile(name, rec.missedMs);
            if (new File(Paths.REC_DIR, name).renameTo(new File(Paths.REC_DIR, early))) {
                Paths.syncNames();
                return early;
            }
            Ln.w("recording: could not name " + name + " as stopped early");
        }
        return name;
    }

    /**
     * A diagnostics test's recording, stopped: what the test showed is kept
     * for 'X' 'R'; the recording is not the user's. Kept under a name that
     * says so, with the call's length, for the app's save to note in its
     * ledger and then delete, as every recording it drops: deleted here, the
     * call read "Not recorded" in the Calls tab until the wake landed, and
     * for a week where it never did - with a "Call not recorded" from the
     * missed-call check (1.16.1's review). Its name now, or null where it
     * could not be named so, and was deleted. Call with LOCK held.
     */
    private static @Nullable String nameTest(RecordingSession rec) {
        String test = Checks.testRecfile(rec.name, System.currentTimeMillis() - rec.startedAt);
        if (new File(Paths.REC_DIR, rec.name).renameTo(new File(Paths.REC_DIR, test))) {
            Paths.syncNames();
            Ln.i("answer: test call over, its recording left for the app to drop -> " + test);
            return test;
        }
        boolean gone = new File(Paths.REC_DIR, rec.name).delete();
        Ln.w("answer: test call over, its recording could not be named a test's, so deleted -> " + gone);
        return null;
    }

    /** Call end handling. A recording that ran is finished and handed over; an
     *  on-demand call that was never said yes to just tells the app to clear its
     *  prompt, with nothing to fetch. */
    static void onCallEnd() {
        if (callVoipApp != null) {
            Ln.i("callwatch: a phone call ended during a messenger call; that recording carries on");
            return;
        }
        endCall();
        // The other way round from onVoipCallEnd: a messenger or Meet call
        // that began during the phone call - taken as the phone call was hung
        // up - was turned away while that one ran; it is the call now.
        String app = Voip.followedApp();
        if (app != null) {
            Ln.i("recording: the phone call gave way to a call in " + app + "; recording that");
            onAppCallStart(app);
        }
    }

    /** A messenger or Meet call starting, and which way it went: known for an
     *  app whose calls go through Telecom - Meet's ring reaches the call
     *  watch - and for no other. */
    static void onAppCallStart(String app) {
        CallWatch watch = CallWatch.callWatch;
        Boolean incoming = watch != null ? watch.appCallIncoming() : null;
        onCallStart(Boolean.TRUE.equals(incoming), false, app, incoming);
    }

    /** A messenger call's end. Only ends a messenger call. */
    static void onVoipCallEnd() {
        if (callVoipApp == null) {
            return;
        }
        endCall();
        // A phone call answered during the messenger call - which is what
        // ended it - was turned away while that one ran; it is the call now.
        CallWatch watch = CallWatch.callWatch;
        if (watch != null && watch.phoneCallUp()) {
            Ln.i("recording: the messenger call gave way to a phone call");
            onCallStart(watch.phoneCallRang(), false, null, null);
        }
    }

    private static void endCall() {
        boolean wasRecording;
        String app;
        // The answering machine first: it gives the microphone back, and says
        // what became of the message. Only a phone call is ever its business.
        AnswerMachine machine = Answering.answerMachine;
        AnswerMachine.Outcome outcome = callVoipApp == null && machine != null ? machine.callEnded() : null;
        if (outcome == null) {
            // Not a call this process answered: a mute marker now is one a
            // predecessor left, kept while this call was up.
            Answering.giveBackStaleMute();
        }
        // Under the same lock as an on-demand start, so a Record tap landing as
        // the call ends either starts before the end - and is stopped here - or
        // finds the call over and is refused. Between the two, a recording
        // would start with nothing left to ever stop it: this end has already
        // happened, and the next one is a whole call away.
        CallReport report;
        synchronized (LOCK) {
            callActive = false;
            endedSeq = callSeq;
            app = callVoipApp;
            callVoipApp = null;
            callAppIncoming = null;
            RecordingSession ending = activeRecording;
            wasRecording = ending != null;
            report = ending == null ? null : ending.report;
            if (wasRecording) {
                stopRecording(outcome);
            }
            // Busy from here, under the lock that ends the call: a
            // debugging-off or QUIT waiting on the call never finds the gap
            // between its end and the mark's start (markMissed lets go).
            if (outcome != null && outcome.missedByUser()) {
                marks.incrementAndGet();
            }
        }
        if (outcome != null && outcome.test) {
            // Recorded or not: its results are complete - these two first,
            // as the app reads them once it sees "done".
            AnswerTest.testLost = outcome.recordingStopped ? 1 : 0;
            AnswerTest.testAfterBeepMs = outcome.soundAfterBeepToSay();
            // No chunk of it was recorded - a capture that never delivered:
            // the form asked for now, which only a change of the setting in
            // the seconds since could make wrong; the app, reading it later,
            // could be minutes out (1.15's review).
            if ("none".equals(AnswerTest.testForm)) {
                AnswerTest.testForm = CallForm.current.wire;
            }
            AnswerTest.testState = "done";
        }
        if (CallDecisions.endWakes(wasRecording, recordingMode, app != null, callTold || outcome != null)) {
            Wakes.wake(Wakes.ACTION_CALL_ENDED, callIncoming, "", app);
        }
        if (outcome != null) {
            if (outcome.missedByUser()) {
                markMissed(outcome, report);
            } else {
                // Whole, as the emulator checks wait for it (LogLinesTest).
                Ln.i("missed: left answered in the call log: " + outcome.leftAnsweredBecause());
            }
        }
    }

    /** MissedMark's effects: Android's own `content` run as a child, capped;
     *  what came of it said in the call's [report] too, for Copy a report,
     *  and kept with it while it is still the last call's. */
    private static MissedMark.Effects missedEffects(@Nullable CallReport report) {
        return new MissedMark.Effects() {
            @Override
            public @Nullable String read(String[] command) {
                return Shell.readLines(MissedMark.RUN_CAP_MS, command);
            }

            @Override
            public @Nullable String run(String[] command) {
                return Shell.runCapped(MissedMark.RUN_CAP_MS, command);
            }

            @Override
            public void sleep(long ms) {
                Shell.sleep(ms);
            }

            @Override
            public long now() {
                return SystemClock.elapsedRealtime();
            }

            @Override
            public void info(String line) {
                Ln.i(line);
            }

            @Override
            public void warn(String line) {
                Ln.w(line);
            }

            @Override
            public void report(String line) {
                if (report == null) {
                    return;
                }
                report.note(line);
                if (Reports.lastReport == report) {
                    Reports.keepReport(report);
                }
            }
        };
    }

    /**
     * A call the machine took and the user never did nor hung up
     * (Outcome.missedByUser) - a message, a caller gone during the greeting,
     * a greeting that could not play: its row in the phone's call log marked
     * missed (MissedMark), on a thread of its own, as Telecom writes the row
     * only once the call is over. Recorded or not: the call log is the
     * phone's, whatever became of the recording. Counted in [marks] by the
     * caller; let go of here, whatever comes of it.
     */
    private static void markMissed(AnswerMachine.Outcome outcome, @Nullable CallReport report) {
        if (outcome.ringAt <= 0 || outcome.answeredAt <= 0 || outcome.ringWall <= 0) {
            marks.decrementAndGet();
            Ln.w("missed: the call's ring or answer time is unknown; its call log row is left as it is");
            return;
        }
        // The ring on the wall clock, the log's, as it read then; the rest
        // by the machine's own clock from there, which a time correction
        // mid-call does not move (1.16's review). The row is written by the
        // clock at the end: from the ring worked back from there too, where a
        // correction set it back (review round 2).
        long ringWall = outcome.ringWall;
        long answeredWall = ringWall + (outcome.answeredAt - outcome.ringAt);
        long endedWall = ringWall + (outcome.endedAt - outcome.ringAt);
        long writtenFrom = MissedMark.writtenFrom(ringWall, outcome.wallAtEnd, outcome.endedAt - outcome.ringAt);
        MissedMark.Effects effects = missedEffects(report);
        try {
            new Thread(() -> {
                try {
                    MissedMark.mark(effects, ringWall, answeredWall, endedWall, writtenFrom);
                } finally {
                    marks.decrementAndGet();
                }
            }, "jemrec-missed").start();
        } catch (RuntimeException | OutOfMemoryError e) {
            marks.decrementAndGet();
            Ln.w("missed: could not start the mark: " + e);
        }
    }

    /** Calls' rows being marked missed (markMissed), which QUIT and
     *  debugging off wait out. */
    static final AtomicInteger marks = new AtomicInteger();

    /** Fetches under way, which QUIT waits out. */
    static final AtomicInteger fetches = new AtomicInteger();

    /** The name of the file being recorded into, or null. */
    static @Nullable String activeName() {
        RecordingSession active = activeRecording;
        return active == null ? null : active.name;
    }
}
