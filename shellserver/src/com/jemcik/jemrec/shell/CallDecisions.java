package com.jemcik.jemrec.shell;

/**
 * What the recorder decides about a call, in plain Java: whether a call
 * starting is recorded, asked about or left out; the rules' skip window; a
 * wake for a call already over; what becomes of a message the user took
 * over, and of a recording as its call ends; and what a quit or debugging
 * off waits out. The call state and what is done about each decision are
 * Calls'; these are the rules alone, so daemon-tests holds each to a table.
 */
final class CallDecisions {

    private CallDecisions() {
    }

    /**
     * How calls are recorded: from the environment at spawn, then pushed by
     * the app whenever the user changes it.
     *   OFF       - captures nothing (the recorder switch is off).
     *   AUTOMATIC - records from off-hook, every call.
     *   ON_DEMAND - records NOTHING until the user answers a start-of-call
     *               prompt with yes, which arrives as Wire.COMMAND_START. So a
     *               declined call is never written to disk at all.
     *   ..._APPS  - the same two for messenger calls alone: the app's Phone
     *               calls switch is off, for a phone whose own recorder has
     *               its phone calls (discussion #147). A phone call's audio is
     *               never opened, unless the answering machine takes it or a
     *               question already up is answered Record: two recorders
     *               on one call can cost it a side, or its sound (BCR's
     *               author, BCR #524).
     * What a mode means for one call, forCall says.
     *
     * OFF UNTIL TOLD OTHERWISE. This defaulted to AUTOMATIC, with the app
     * pushing the real mode over the socket a moment after the spawn - and
     * that push is best-effort. A call in the gap, or after a push that did
     * not land, was recorded whatever the user had chosen, including "ask me
     * first" and "off". A recorder that fails must fail towards not
     * recording: a missed call gets noticed and fixed, a call recorded
     * against the user's setting is neither. So the mode now arrives in the
     * environment with the token, and a daemon that has not been told
     * anything captures nothing.
     */
    static final int MODE_OFF = 0;
    static final int MODE_AUTOMATIC = 1;
    static final int MODE_ON_DEMAND = 2;
    static final int MODE_AUTOMATIC_APPS = 3;
    static final int MODE_ON_DEMAND_APPS = 4;

    /** A mode this recorder knows; anything else is not taken. */
    static boolean isMode(int value) {
        return value >= MODE_OFF && value <= MODE_ON_DEMAND_APPS;
    }

    /** What [mode] means for one call, a [messenger] app's or a phone call:
     *  off, automatic or on demand. A mode this recorder does not know is
     *  off. */
    static int forCall(int mode, boolean messenger) {
        switch (mode) {
            case MODE_AUTOMATIC:
            case MODE_ON_DEMAND:
                return mode;
            case MODE_AUTOMATIC_APPS:
                return messenger ? MODE_AUTOMATIC : MODE_OFF;
            case MODE_ON_DEMAND_APPS:
                return messenger ? MODE_ON_DEMAND : MODE_OFF;
            default:
                return MODE_OFF;
        }
    }

    /** A skip is for the call starting now, not for one an hour later. */
    static final long SKIP_VALID_MS = 60_000L;
    static final long SKIP_CURRENT_MS = 8_000L;

    /** A call starting, before the mode is looked at. */
    enum Start {
        /** Another call is up, a messenger's or this one a messenger's: one
         *  at a time, the first one's recording runs on. */
        IGNORED,
        /** A phone call this process answered: the recording is the message,
         *  whatever the mode. */
        MESSAGE,
        /** The rules said no to it while it rang or was dialled. */
        SKIPPED,
        /** Recorded, asked about or not, by the mode. */
        BY_MODE,
    }

    /**
     * [callUp]: a call was up already; [messenger]: this one is a messenger
     * app's; [messengerUp]: a messenger app's call is up; [takingMessage]:
     * the answering machine is taking a message; [skipOpen]: the rules' skip
     * window is open. The last two count for a phone call only.
     */
    static Start start(boolean callUp, boolean messenger, boolean messengerUp, boolean takingMessage,
            boolean skipOpen) {
        if (callUp && (messenger || messengerUp)) {
            return Start.IGNORED;
        }
        if (!messenger && takingMessage) {
            return Start.MESSAGE;
        }
        if (!messenger && skipOpen) {
            return Start.SKIPPED;
        }
        return Start.BY_MODE;
    }

    /** By the mode, for a call that was not left out. */
    enum ByMode {
        /** Recorded at once, and the app told its name. */
        RECORD,
        /** Asked first, and said yes to already in this call: the app is
         *  told the recording's name, not asked again. */
        RECORDING_ALREADY,
        /** Asked first: the app puts up the Record prompt. */
        ASK,
        /** Switched off, or a phone call with those switched off. */
        OFF,
    }

    static ByMode byMode(int mode, boolean messenger, boolean recording) {
        switch (forCall(mode, messenger)) {
            case MODE_AUTOMATIC:
                return ByMode.RECORD;
            case MODE_ON_DEMAND:
                return recording ? ByMode.RECORDING_ALREADY : ByMode.ASK;
            default:
                return ByMode.OFF;
        }
    }

    /** The skip window, at [now]. */
    static boolean skipOpen(long skipUntil, long now) {
        return skipUntil > now;
    }

    /** What 'K' does. */
    enum Skip {
        /** Taken back: the window closes. */
        CANCELLED,
        /** The phone call recorded a moment ago, which dialling started:
         *  stopped and deleted now. */
        CURRENT,
        /** The next phone call starting, within the window. */
        NEXT,
    }

    /** [value] the byte sent; [phoneRecording] a phone call is being
     *  recorded, started [ageMs] ago. */
    static Skip skip(int value, boolean phoneRecording, long ageMs) {
        if (value != 1) {
            return Skip.CANCELLED;
        }
        if (phoneRecording && ageMs < SKIP_CURRENT_MS) {
            return Skip.CURRENT;
        }
        return Skip.NEXT;
    }

    /** 'S': the user's yes to the Record prompt starts a recording only while
     *  a call is up and recording is not switched off. Phone calls switched
     *  off since the prompt came up do not refuse it: that switch is for the
     *  calls after this one, and this is a yes to this one. */
    static boolean startOnDemand(boolean callUp, int mode) {
        return callUp && mode != MODE_OFF;
    }

    /** A capture outside a call's recording - the self-test's, a greeting
     *  take - opens only with no call up and none being recorded: never
     *  beside a call's own (SideCapture). */
    static boolean sideCaptureAllowed(boolean recording, boolean callUp) {
        return !recording && !callUp;
    }

    /**
     * A wake still queued, or being retried, for a call already over: a start
     * - the call's, a message's, a message taken - is dropped once a later
     * end has been seen ([endedSeq] the last call ended, [seq] the call the
     * wake was for), or it would put up a prompt, a "Recording" or a "Taking
     * a message" for a call that has ended, until the next one did.
     */
    static boolean staleStart(boolean start, long endedSeq, long seq) {
        return start && endedSeq >= seq;
    }

    /** What becomes of a call the answering machine answered as the user
     *  takes it. */
    enum Taken {
        /** Recorded on, whole: the app is told the message was taken. A test
         *  call's too, and one with JemRec switched off since, whose
         *  recording goes at its end. */
        RECORDED_ON,
        /** Ask first: the message is split off, and the prompt put up about
         *  the rest. */
        SPLIT_AND_ASK,
        /** Phone calls switched off: the message is split off, the rest not
         *  recorded nor asked about, and the app told it was taken. */
        SPLIT,
    }

    static Taken taken(int mode, boolean testing) {
        if (testing || mode == MODE_OFF) {
            return Taken.RECORDED_ON;
        }
        switch (forCall(mode, false)) {
            case MODE_AUTOMATIC:
                return Taken.RECORDED_ON;
            case MODE_ON_DEMAND:
                return Taken.SPLIT_AND_ASK;
            default:
                return Taken.SPLIT;
        }
    }

    /** What the split does with the recording so far. */
    enum Split {
        /** The call ended as it was taken: its end has named it. */
        NOTHING,
        /** There was no recording to split. */
        NO_RECORDING,
        /** Taken before a word was left: the recording goes. */
        DROP,
        /** Kept as a message. */
        MESSAGE,
    }

    static Split split(boolean callUp, boolean recording, boolean wordLeft) {
        if (!callUp) {
            return Split.NOTHING;
        }
        if (!recording) {
            return Split.NO_RECORDING;
        }
        return wordLeft ? Split.MESSAGE : Split.DROP;
    }

    /**
     * What a recorder started after Android's framework restarted does about
     * a message the recorder before it was taking (Answering.cutMessageStart),
     * by the call states it is told. Telecom adopts the radio's call unmuted
     * (AOSP CallAudioRouteStateMachine.getInitialAudioState,
     * android12-release; measured on the Android 12 AVD, 2026-12-07), and
     * nothing of the machine that answered it is left.
     */
    enum Cut {
        /** Nothing handed over, or settled already. */
        NONE,
        /** At the start, or told idle: not settled, the mute kept.
         *  TelephonyRegistry tells a new listener the state it holds for the
         *  phone at once, where the phone's id is valid (validatePhoneId) -
         *  idle until the phone process, started afresh with the framework,
         *  has told it (AOSP TelephonyRegistry.listen, android12-release) -
         *  so idle is that, or the radio dropped the call: the two cannot be
         *  told apart, and given back then, the call Telecom adopts after
         *  had the microphone on (the review of round 3's fixes). Never
         *  seen: the first state was off-hook in every run, 0.002 to 5.1 s
         *  after the watch registered (the Android 12 and 17 AVDs,
         *  2026-12-07; on the 16, 6.8 s, run 20261208-201739). */
        WAIT,
        /** Off-hook, first or after an idle: taken as the message's call,
         *  muted again and hung up, as the machine hangs up a message it can
         *  no longer keep (Answering.recordingStopped). A call the user
         *  places by then reads the same - the home screen was up 0.45 s
         *  after the fresh recorder started (the 12 AVD, run
         *  20261208-215814) - so before each ask Telecom's list says which
         *  it is, and the user's own is never hung up (HangUp.USERS). */
        HANG_UP,
        /** Ringing, or no off-hook or ringing within CUT_WAIT_MS: the mute
         *  given back as at any start, kept while a call's audio is up
         *  unless Telecom's list has a call of the user's own
         *  (Answering.giveBackSettled). Never hung up: Telecom's endCall
         *  ends its foreground call, and with only a ringing call up that is
         *  a new caller's, rejected. */
        GIVE_BACK,
        /** An emergency call is up: never muted nor hung up from here. The
         *  mute given back at once, call up or not, as Telecom turns the
         *  mute off as an emergency call dials and mutes none while one is
         *  up (AOSP CallsManager.maybeTurnOffMute, CallAudioManager.mute,
         *  android12-release); Telecom refuses to end one anyway
         *  (TelecomServiceImpl.endCallInternal). A mute set straight on
         *  AudioManager, as this recorder's is, gets past Telecom's rule
         *  (the review of round 4). */
        EMERGENCY,
    }

    /** What a fresh recorder is told of the call up, for a message cut. */
    enum Told {
        /** Nothing yet: the recorder's start (Answering.cutMessageStart). */
        START,
        IDLE,
        RINGING,
        OFF_HOOK,
        /** No off-hook or ringing within CUT_WAIT_MS of the start. */
        NOTHING_IN_TIME,
    }

    /** Where a message handed over stands in the fresh recorder. Not
     *  settled - waiting, or its call being hung up - it is handed over
     *  again if the framework ends again (handsOver). */
    enum CutStage {
        /** None handed over, or settled. */
        NONE,
        /** Muted, waiting for the call state that settles it. */
        WAITING,
        /** Telecom asked to hang its call up, again while it finds none. */
        HANGING_UP,
    }

    /** How long an off-hook or a ring is waited for. The first state came
     *  0.002 to 5.1 s after the watch registered (the Android 12 and 17
     *  AVDs, 2026-12-07), 6.8 s on the 16 (run 20261208-201739). Not
     *  longer: an off-hook within it is taken for the message's call, and
     *  the microphone muted, until Telecom's list says it is the user's
     *  own (Cut.HANG_UP). */
    static final long CUT_WAIT_MS = 15_000L;
    /** Telecom's endCall finds no call until Telecom has adopted it - at
     *  once to about 1 s after the off-hook on the Android 12 AVD, 4.6 s on
     *  17 (2026-12-07): asked again this often, this many times at least
     *  (hangUpTries). */
    static final long CUT_HANG_UP_EVERY_MS = 500L;
    static final int CUT_HANG_UP_TRIES = 20;

    /**
     * How many times a hang-up begun [sinceStartMs] after the call watch's
     * start asks Telecom: CUT_HANG_UP_TRIES, and more where those would stop
     * before CUT_WAIT_MS from the start - so the last ask comes after it. A
     * call found on the SIMs at the start (CallStates.startLook, 4 s in at
     * the earliest) may be one Telecom is still adopting: Telecom's
     * isInCall counts it only once its connection is made, 4.8 s after
     * Telecom created it on the 16 AVD (20:27:43.630 to 48.387, run
     * 20261208-201739). A told off-hook - Telecom's own, at its adoption -
     * up to CUT_WAIT_MS would have been hung up at its first ask: so is the
     * same call found earlier. A told off-hook early asks as long: it may
     * be the registry's, before Telecom has the call - endCall found none
     * for 4.6 s on the 17 (above). Not more asks for every hang-up: the
     * latest settle, a told off-hook at CUT_WAIT_MS, stays CUT_WAIT_MS and
     * CUT_HANG_UP_TRIES asks (the app's wedge window, QuitTest), and the
     * latest ask over every path stays where it was, 24.5 s from the start,
     * and the read of Telecom's list before it.
     * The asks after the first go on only while Telecom holds no call or
     * its list is not read, as the first ends one it holds: to 15.5 s from the start for a hang-up
     * begun by 5.5 s, to 21.5 s for a call found at the last look. A call
     * the user places by then stops them (HangUp.USERS). Until 1.17 it was
     * hung up, as an ask ends whatever call Telecom has in front.
     */
    static int hangUpTries(long sinceStartMs) {
        long beforeCap = CUT_WAIT_MS - Math.max(0L, sinceStartMs);
        int toPastCap = beforeCap < 0 ? 0 : (int) (beforeCap / CUT_HANG_UP_EVERY_MS) + 2;
        return Math.max(CUT_HANG_UP_TRIES, toPastCap);
    }

    /** At [stage], what [told] settles, with an emergency call up or not
     *  ([emergency], Telecom's isInEmergencyCall). Only a message waiting is
     *  settled. */
    static Cut cut(CutStage stage, Told told, boolean emergency) {
        if (stage != CutStage.WAITING) {
            return Cut.NONE;
        }
        if (emergency) {
            return Cut.EMERGENCY;
        }
        switch (told) {
            case OFF_HOOK:
                return Cut.HANG_UP;
            case START:
            case IDLE:
                return Cut.WAIT;
            case RINGING:
            case NOTHING_IN_TIME:
            default:
                return Cut.GIVE_BACK;
        }
    }

    /** The stage after [cut]: hanging up until the asks are done
     *  (Answering.hangUpCut), settled by a give-back. */
    static CutStage after(CutStage stage, Cut cut) {
        switch (cut) {
            case HANG_UP:
                return CutStage.HANGING_UP;
            case GIVE_BACK:
            case EMERGENCY:
                return CutStage.NONE;
            case WAIT:
            case NONE:
            default:
                return stage;
        }
    }

    /** Whether a recorder at [stage] hands the message over to the one it
     *  starts after the framework ends again. */
    static boolean handsOver(CutStage stage) {
        return stage != CutStage.NONE;
    }

    /** Whether the audio [mode] is a call's - MODE_IN_CALL or
     *  MODE_IN_COMMUNICATION: the "call up" a mute a message left is kept
     *  for (Answering.giveBackStaleMute), and the call watch's. */
    static boolean callMode(int mode) {
        return mode == Checks.MODE_IN_CALL || mode == Checks.MODE_IN_COMMUNICATION;
    }

    /** Whether a mute a message left, kept for its call's end, is looked at
     *  again as the audio mode changes to [mode] (Answering.modeChanged):
     *  once out of a call's mode with no phone call up by the call states
     *  ([phoneCallUp]) - a live call can pass through a ring's mode
     *  (CallStates.audioModeChanged; AOSP's CallAudioModeStateMachine takes
     *  a held call to MODE_RINGTONE for a new ring), and a radio call Telecom
     *  has not adopted sits at MODE_NORMAL - Telecom sets the mode (the
     *  Android 12 AVD, 2026-12-08: mode 0 through such a call, to its end)
     *  - and only a mute this recorder
     *  does not hold itself: not while a message handed over settles
     *  ([stage]), nor while the answering machine has the call
     *  ([machineHasCall]), whose own end gives its mute back. Whichever
     *  comes last, this or the call's end (Calls.endCall), gives it back. */
    static boolean lookAtMuteAgain(int mode, boolean phoneCallUp, CutStage stage, boolean machineHasCall) {
        return !callMode(mode) && !phoneCallUp && stage == CutStage.NONE && !machineHasCall;
    }

    /** How many one-second looks debugging off gives a mute kept for a
     *  call's end, once nothing else is in progress (offWaitsForMute). */
    static final int OFF_MUTE_LOOKS = 10;

    /** Whether debugging off, with nothing else in progress, waits one more
     *  second for a mute kept for a call's end ([muteKept]), waited [looks]
     *  times already: Telecom holds the call's audio mode while its
     *  disconnect tone plays - 2 s on the Android 12 AVD, the call states
     *  confirming the end inside it (2026-12-08) - and once adbd stops,
     *  nothing gives the mute back until the next start. Up to
     *  OFF_MUTE_LOOKS: a call of the user's still up after them keeps it,
     *  for that start. */
    static boolean offWaitsForMute(boolean muteKept, int looks) {
        return muteKept && looks < OFF_MUTE_LOOKS;
    }

    /** One ask to hang a cut message's call up (Answering.hangUpCut). */
    enum HangUp {
        /** No phone call up: the message's call ended by itself. */
        OVER,
        /** An emergency call is up: the mute given back, nothing hung up
         *  (Cut.EMERGENCY). */
        EMERGENCY,
        /** A call rang during it: the call up may be that one by now, so
         *  nothing is hung up, and the mute stays until the call ends. */
        RANG,
        /** A call of the user's own is being placed, or an app's is in
         *  front, by Telecom's list: the hang-up would end it, so nothing is
         *  hung up, and the microphone is theirs. */
        USERS,
        /** Telecom's list could not be read: what a hang-up would end is not
         *  known, so none is asked this time. */
        UNSURE,
        /** Telecom to be asked now. */
        ASK,
        /** Telecom ended the call. */
        ENDED,
        /** Telecom found no call - not adopted yet: asked again. */
        AGAIN,
        /** None found in the tries, or none asked as the list could not be
         *  read: the mute stays until the call ends. */
        NOT_FOUND;

        /** Whether the message is settled at this step. */
        boolean settles() {
            return this != UNSURE && this != ASK && this != AGAIN;
        }

        /** Whether Telecom is asked to hang up at this step: never unsure
         *  whose call it would end. */
        boolean asks() {
            return this == ASK;
        }
    }

    /** Before an ask: [emergency] Telecom has an emergency call, the call
     *  watch's call or not - given back first, whatever else is up; [callUp]
     *  a phone call is up, or cannot be told; [rang] a call rang during it. */
    static HangUp beforeAsk(boolean callUp, boolean emergency, boolean rang) {
        if (emergency) {
            return HangUp.EMERGENCY;
        }
        if (!callUp) {
            return HangUp.OVER;
        }
        return rang ? HangUp.RANG : HangUp.ASK;
    }

    /** [step], beforeAsk's, with Telecom's list read: [usersCall] whether the
     *  hang-up could end a call of the user's own (Checks.usersCall), null
     *  where it cannot be told. */
    static HangUp withList(HangUp step, @Nullable Boolean usersCall) {
        if (step != HangUp.ASK) {
            return step;
        }
        if (usersCall == null) {
            return HangUp.UNSURE;
        }
        return usersCall ? HangUp.USERS : HangUp.ASK;
    }

    /** The tries left, this one counted, of [tries] as Telecom's list has
     *  been read, [readMs] in: a read slower than the wait between asks uses
     *  up the tries it ran over, so the asks end when they would have. */
    static int triesAfterRead(int tries, long readMs) {
        return Math.max(1, tries - (int) (Math.max(0L, readMs) / CUT_HANG_UP_EVERY_MS));
    }

    /** How long until the next ask, the read before this one begun [readMs]
     *  ago: the asks keep to every CUT_HANG_UP_EVERY_MS. */
    static long nextAskMs(long readMs) {
        return CUT_HANG_UP_EVERY_MS - Math.max(0L, readMs) % CUT_HANG_UP_EVERY_MS;
    }

    /** After an ask: [ended] Telecom ended a call; [triesLeft] counting
     *  this one, none past it when nothing can post the next. */
    static HangUp afterAsk(boolean ended, int triesLeft) {
        if (ended) {
            return HangUp.ENDED;
        }
        return triesLeft > 1 ? HangUp.AGAIN : HangUp.NOT_FOUND;
    }

    /** A recording as its call ends. */
    enum Ending {
        /** An ordinary call's. */
        PLAIN,
        /** A diagnostics test's: deleted, not the user's. */
        TEST,
        /** A message: named with where it starts. */
        MESSAGE,
        /** A call the user took over: theirs, named from when they took it. */
        TAKEN,
    }

    /** [answered] the answering machine answered the call (it has an
     *  outcome); [test] it was a test; [message] it stayed a message. */
    static Ending ending(boolean answered, boolean test, boolean message) {
        if (!answered) {
            return Ending.PLAIN;
        }
        if (test) {
            return Ending.TEST;
        }
        return message ? Ending.MESSAGE : Ending.TAKEN;
    }

    /** At a call's end with nothing recorded, the app is told - to take its
     *  prompt down - unless recording is switched off. With phone calls
     *  switched off, of a phone call only if it heard of it ([told]): a
     *  message taken over, or a prompt put up before the switch. Else the
     *  wake would put up the app's notification for a call that is none of
     *  its business. */
    static boolean endWakes(boolean recorded, int mode, boolean messenger, boolean told) {
        if (recorded || mode == MODE_OFF) {
            return false;
        }
        return told || forCall(mode, messenger) != MODE_OFF;
    }

    /**
     * What a quit, or debugging off, waits out: a recording, a call, a file
     * being fetched (cut short, it would read as a complete, shorter
     * recording), the answering machine past ringing - answering, taking
     * a message, or waiting on an ask-first answer - or a message handed
     * over by a recorder before this one still settling ([cutSettling]):
     * its caller may still be on, Telecom not told of the call yet, so no
     * call counts as up; gone, this recorder would leave the call up and
     * the mute to whoever starts next. It settles within CUT_WAIT_MS and
     * the hang-up's tries - 25 s, Telecom's answers and the last read of
     * its list - inside the 30 s
     * the app gives a BUSY with no call's audio mode before it stops a
     * recorder as wedged (DaemonLauncher.WEDGE_RECHECKS; the review of the
     * emulator checks' fix, 2026-12-08). Settled is not idle: a call
     * Telecom has not adopted by the last try stays up by the call states
     * until the SIMs say it is over (CallStates.simLook), BUSY with the
     * mode normal (the Android 12 AVD, 2026-12-08), and an update before
     * then stops this recorder
     * after the 30 s; the next one reads the mode alone at its start and
     * gives the mute back with that call up (Answering.giveBackStaleMute;
     * a known limit, review r7). Start fresh does not wait: refused, it
     * stops the recorder over ADB where the app has a session, a call being
     * recorded too; with none, the recorder carries on, up and recording
     * until adbd or the phone restarts or the next setup's start finds it
     * (RecorderLifecycle.endForReset; a known limit, review r7d).
     */
    static boolean busy(boolean recording, boolean callUp, int fetches, @Nullable AnswerMachine.State machine,
            boolean cutSettling) {
        return recording || callUp || fetches > 0 || cutSettling
                || (machine != null && machine != AnswerMachine.State.IDLE
                    && machine != AnswerMachine.State.RINGING);
    }

    /**
     * Whether a test call's mid-greeting check is the test's - the one armed
     * as [armedThen], as its greeting began - with [armedNow] the arming
     * now: the same arming, and the test still under way ([testing]). Run
     * after it ended, a check would read whatever call came next, and keep
     * what it found as the finished test's. A reading taken in time is kept
     * however it ends meanwhile ([testing] true then), but never for a test
     * armed since: those are not its results.
     */
    static boolean testCheckApplies(long armedNow, long armedThen, boolean testing) {
        return armedNow == armedThen && testing;
    }

    /** A test's mid-greeting check (testCheckApplies), and the greeting it
     *  was for - [greetingThen] - still the latest, [greetingNow]: one cut
     *  off and played again has its own check, and the old one's, read after
     *  the new greeting began, would read its track as the old route's. Nor
     *  while a cut is under way ([cut], AnswerMachine.cutUnderWay): the call
     *  is moving then, its greeting stopped - a reading of it is of neither
     *  way, and the next greeting's check names the call. */
    static boolean greetingCheckApplies(long armedNow, long armedThen, int greetingNow, int greetingThen,
            boolean testing, boolean cut) {
        return testCheckApplies(armedNow, armedThen, testing) && greetingNow == greetingThen && !cut;
    }

    /** RESULT's mixer= for a greeting of [path] (Checks.phoneCallPath): 1
     *  the mixer - its route the call-screening one, whatever the app's - 0
     *  the call's voice path, -1 neither. */
    static int mixerOf(int path) {
        return path == Checks.PATH_MIXER ? 1 : path == Checks.PATH_VOICE ? 0 : -1;
    }

    /** A test's mixer= as a greeting of [path] begins: its way, so a greeting
     *  that fails before its check says which way it went - until a check
     *  has kept its own with the Wi-Fi mark and the voice type ([checked]):
     *  then [kept] stays, the readings naming one greeting. */
    static int mixerAsGreetingBegins(boolean checked, int kept, int path) {
        return checked ? kept : mixerOf(path);
    }

    /** A test's Wi-Fi reading (Checks.callOnWifi) over the one kept before
     *  ([before]): one that could tell replaces it, the latest naming the
     *  path the call is on now; one that could not (-1) leaves it. */
    static int wifiAfter(int before, int reading) {
        return reading >= 0 ? reading : before;
    }

    /** A test's voice network type read mid-greeting over the one read
     *  before ([before]: as its message began, or an earlier greeting's): a
     *  type it could name (TelephonyManager's NETWORK_TYPE_*, not 0, unknown,
     *  nor -1, not read) replaces it. */
    static int voiceAfter(int before, int reading) {
        return reading > 0 ? reading : before;
    }

    /**
     * The route a greeting takes into a call whose audio takes [path]
     * (Checks.phoneCallPath), with [configured] the app's: the call-screening
     * route for a call through the mixer, whatever the app's. In-call music
     * mixes into the modem's uplink, which such a call does not go through:
     * on a Galaxy S23 over Wi-Fi Calling it reached nobody (2026-10-24), and
     * as a call there moved from LTE to Wi-Fi, Android left the in-call
     * music output with no device (its log, 2026-11-12). The
     * call-screening route makes its track for the mixer's mode there, and
     * the caller heard it. The app's route is for the call's voice path,
     * where each phone differs: on that S23 over VoLTE only in-call music
     * reached the caller, the call-screening route's greeting playing out in
     * full to nobody (2026-11-13), as on an Honor on 2G (GreetingPlayer).
     */
    static String greetingRoute(String configured, int path) {
        return path == Checks.PATH_MIXER ? AnswerSettings.ROUTE_SCREENING : configured;
    }

    /** What 'R' says of a test in [state] with [inFlight] of its checks'
     *  readings still being taken: "running" for a "done" one until they are
     *  kept, as the app reads a done test once - a reading kept after that
     *  would be lost. */
    static String testStateToSay(String state, int inFlight) {
        return "done".equals(state) && inFlight > 0 ? "running" : state;
    }
}
