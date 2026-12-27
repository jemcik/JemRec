package com.jemcik.jemrec.shell;

/**
 * THE ANSWERING MACHINE: answer a call nobody took, play the user's greeting
 * to the caller with this phone's microphone muted, and let the recording run
 * as the message. Plain Java, nothing of Android, so it can be tested
 * (shellserver/tests: AnswerMachineTest); CallWatch feeds it the call's events and
 * does what it says through {@link Effects}.
 *
 * THE APP DECIDES WHO, THIS DECIDES WHEN. The app's call tracker knows the
 * caller while the phone rings and applies the user's rules; it sends a
 * go-ahead with the delay. This process runs the timer, because the app can be
 * frozen while the dialer is in front, and a call is answered only on a
 * go-ahead for the ring in progress. No go-ahead, nothing is answered: the
 * failure mode is the carrier's voicemail, never a call answered against the
 * user's rules.
 *
 * Measured on an Honor (Snapdragon, Android 17), 2026-10-22, with a probe that
 * did these steps by hand: the shell's acceptRingingCall answers; a media
 * track aimed at the call's uplink plays as Qualcomm's in-call music, which the
 * caller hears; setMicrophoneMute keeps the room out without muting that
 * track; Telecom adopts the mute and shows it on the call screen, keeps it
 * through a switch to speaker and back, and clears it when the call ends.
 */
final class AnswerMachine {

    /** A go-ahead may land before the ring reaches this process; it holds
     *  this long. */
    static final long GO_AHEAD_EARLY_MS = 3_000L;
    /** After answering, how long to wait for Telecom to put the call's audio
     *  up, and how often to look. */
    static final long AUDIO_WAIT_MS = 8_000L;
    static final long AUDIO_POLL_MS = 50L;
    /** How often the mute is looked at during a message: an unmute from the
     *  call screen's own button means the user took the call. */
    static final long MUTE_WATCH_MS = 500L;
    /** A message starts this long before the caller's first words. */
    static final long PRE_ROLL_MS = 500L;
    /**
     * Words, not a blip: a run of sound - its loud moments no more than
     * RUN_GAP_MS apart - with at least SPEECH_MS of sound in it. On the Honor,
     * 2026-10-22, a sound as the call connected started a message there, and
     * the caller's ten silent seconds of listening to the greeting were kept.
     */
    static final long RUN_GAP_MS = 1_500L;
    static final long SPEECH_MS = 500L;
    /** Levels in the first moments after the mute may still be the room. */
    static final long SETTLE_MS = 300L;

    /** The pause between the greeting and its beep - played without the beep
     *  too (GreetingPlayer.run). */
    static final long BEFORE_BEEP_MS = 500L;
    /** A greeting cut off as the call moved (greetingInterrupted, pathApplied)
     *  is played again at most this often in a call: one that keeps moving is
     *  no call to take a message on. */
    static final int GREETING_RESTARTS = 2;
    /** After a greeting played again, the mute is held this long: where
     *  Android has not said which mode it applied (pathApplied), the mode
     *  read as back is the one asked for (AOSP AudioService.getMode()),
     *  applied later - on a Galaxy S23 (its log, 2026-11-12) 0.50 s after
     *  Telecom's setMode, 0.39 s after getMode() began to give it, its
     *  handler added 0.11 s after the call - which may drop the mute again.
     *  As long as the 1.5 s of silence the greeting begins with
     *  (GreetingPlayer.LEAD_IN_MS). */
    static final long REPLAY_MUTE_HOLD_MS = 1_500L;
    /** A mode asked for that Android has not said it applied by now is taken
     *  as it was before 0.31, by the asking alone: on a Galaxy S23 the mode
     *  applied came 0.3 to 1.7 s behind as a call moved (2026-11-12,
     *  2026-11-13), and a listener's word lost must cost no greeting. */
    static final long APPLIED_WAIT_MS = 2_000L;
    /** Whether communication mode is the phone call's (Effects.
     *  phoneCallOnMixer) is asked of Telecom at most this often while a
     *  greeting waits on it - binder calls, on the looper the call watch
     *  shares; on Android 14 its list, read elsewhere and waited on at most
     *  Platform.MAIN_LIST_WAIT_MS - and afresh at each mode Android applies. */
    static final long MIXER_ASK_MS = 500L;
    /** A move to the mixer Telecom's list had not answered for yet
     *  (Effects.phoneCallOnMixer null) is looked at again after this, up to
     *  LIST_LOOKS times: the list took 57 to 253 ms to read on a Galaxy S23
     *  (2026-12-01), and its answer stays fresh for a second
     *  (Platform.LIST_FRESH_MS) - so a read up to about 1.3 s long still
     *  answers, without a timing taken from one phone (review round 2). */
    static final long LIST_LOOK_MS = 400L;
    static final int LIST_LOOKS = 3;
    /** -45 dBFS, the level JemRec's silence check calls speech. */
    static final double SOUND_RMS = 32768 * Math.pow(10, -45 / 20.0);
    /** With no limit on the message, it ends after this long without a sound
     *  from the caller - a pocket dial or a line left open would otherwise
     *  hold the phone in the call for as long as it lasted. Looked at every
     *  SILENCE_CHECK_MS. */
    static final long SILENCE_HANGUP_MS = 30_000L;
    static final long SILENCE_CHECK_MS = 1_000L;
    /**
     * An idle from telephony that the call outlives by this long was not its
     * end: some dialers report one mid-call, and it stays (Google Phone - see
     * CallStates, where it was measured). A real end's audio mode lingers a
     * moment - a third of a second on the Honor, 2026-10-22 - or up to four
     * seconds for a busy or congestion tone, the longest AOSP's Telecom waits
     * for one (InCallController, read 2026-10-22), which this is past.
     */
    static final long FALSE_IDLE_MS = 6_000L;
    /** A test call's message part: long enough to say something. */
    static final long TEST_MESSAGE_MS = 20_000L;

    enum State {
        /** No call this machine is part of. */
        IDLE,
        /** A call is ringing; no go-ahead for it yet. */
        RINGING,
        /** Ringing, with a go-ahead: the answer timer runs. */
        ARMED,
        /** Answered; waiting for the call's audio. */
        ANSWERING,
        /** The greeting is playing. */
        GREETING,
        /** After the beep: the caller is leaving the message. */
        MESSAGE,
        /** The user took the call over; a normal call from here on. */
        TALKING,
    }

    interface Effects {
        /** The machine's clock, in ms: SystemClock.elapsedRealtime on the
         *  phone, which a wall-clock step mid-call does not move. Every time
         *  here, and the recording's start it is measured against, is on it. */
        long now();

        /** The wall clock, in ms, for the phone's call log, which dates a
         *  call by it (MissedMark): read at the ring, so a time correction
         *  mid-call cannot move where the call's row is looked for, and again
         *  at the end, for a row written after a correction (1.16's
         *  reviews). */
        long wallNow();

        Object schedule(Runnable task, long delayMs);

        void cancel(Object handle);

        /** A call is already up: off-hook, its end not confirmed. */
        boolean callUp();

        /** Another app is in a call - a messenger, VoIP or a meeting. Answering
         *  would take the user out of it, and the mute is the whole phone's:
         *  it would silence them in that call too. */
        boolean otherAppCallUp();

        /** The phone waits for an emergency service to call back: never
         *  answer for the user then. */
        boolean emergencyCallback();

        /** The greeting is here to be played - this process's copy, not the
         *  app's, which can be there while an upload of it failed. */
        boolean greetingPresent();

        /** Accept the ringing call. False if that could not even be asked;
         *  true says only that it was asked - Telecom says nothing when
         *  there was no ringing call left to accept. */
        boolean answer();

        void hangUp();

        /** Telecom holds the call's audio mode. */
        boolean audioInCall();

        /**
         * The answered call's audio is up: audioInCall, or the communication
         * mode of a phone call that plays through the mixer (Checks.
         * phoneCallInMixer) - a Wi-Fi Calling call on a Galaxy S23, which
         * never takes MODE_IN_CALL, and was hung up as one whose audio never
         * came (2026-10-24). Asked only once this has answered: while it
         * rings, communication mode is a messenger's call.
         */
        boolean callAudioUp();

        /** Whether the audio mode is any call's now, in call or communication
         *  - the second a phone call's on Wi-Fi too, which callAudioUp does
         *  not count before Android 14. */
        boolean anyCallsMode();

        /** The way the call's audio takes by the mode Telecom asked for
         *  (Checks.phoneCallPath): its voice path, the mixer, or none - none
         *  exactly where callAudioUp is false. */
        int callPath();

        /** No app's call of its own is up, and Telecom holds a phone call (or
         *  cannot say): communication mode is then the phone call's, gone
         *  through the mixer, not another app's call - the capture's
         *  questions (Checks.mixerAfterModeChange), though where Telecom
         *  cannot be asked whether an app is in a call of its own, that counts
         *  as no app's call here, and as one for the capture
         *  (AnswerEffects.phoneCallOnMixer). Null: Telecom said an app is in
         *  a call, and its list has not said yet whether that call is in
         *  front - an app's call for now, looked at again (LIST_LOOK_MS).
         *  Telecom's list is taken only as read at or after [sinceMs] (now()'s
         *  clock): when Android applied the mode asked about. */
        @Nullable Boolean phoneCallOnMixer(long sinceMs);

        /** Mute or unmute the microphone - and remember holding the mute,
         *  so a restart can undo it. */
        void setMuted(boolean on);

        boolean muted();

        /** Start the greeting: lead-in, [checkTone] first if asked, the
         *  greeting, [beep] after it if wanted - on the route for a call
         *  whose audio takes [path] (CallDecisions.greetingRoute).
         *  Asynchronous; calls back checkToneDone (only with a check tone),
         *  then greetingDone - or greetingFailed, or greetingInterrupted for
         *  one cut off part-way. */
        void playGreeting(boolean checkTone, boolean beep, int path);

        void stopGreeting();

        /** The greeting is making a sound about now, and this phone's own
         *  side of the recording - muted - is not silent: a phone that mixes
         *  the greeting into the call's recording. That sound is not the
         *  caller. On the Honor its side was all zeros while muted
         *  (2026-10-22). */
        boolean greetingLoud();

        /** A message is being left: the app shows "Taking a message". */
        void messageStarted();

        /** The user took the call over - Talk to them, unmuting on the call
         *  screen, or answering a second call: the app's "Taking a message"
         *  is over, and in Ask first the message with it (Calls). */
        void callTaken();

        void log(String message);
    }

    /** What happened in the call this machine answered, for the recording's
     *  name and the app. Millis on the machine's clock; 0 for "did not
     *  happen". */
    static final class Outcome {
        final long mutedAt;
        final long beepEndedAt;
        final long firstSoundAt;
        final boolean talked;
        final boolean test;
        /** The machine hung up without taking a message: the greeting could
         *  not be played, the microphone would not mute, or the call's audio
         *  never came (failAndHangUp). */
        final boolean greetingFailed;
        /** The machine hung up because the recording stopped
         *  (stoppedRecording), or its recording was closed under it as
         *  Android's framework ended (soFar): not the caller's hang-up,
         *  whatever was said by then - what was kept is saved, a message,
         *  its early stop told (review round 10: filed as "hung up during
         *  the greeting"). */
        final boolean lostRecording;
        /** The recording stopped at some point of the call, whether or not
         *  it came back or the machine hung up for it: what a test call
         *  says, as a recording that stops as the machine answers is one
         *  way a call capture's form fails an answered call (a Redmi Note
         *  10T's greeting "did not work correctly" in stereo and did in mono,
         *  discussion #74, 2026-12-01). */
        final boolean recordingStopped;
        /** The sound counted after the beep (see level): the caller's side
         *  of a message, as the recording got it. */
        final long soundAfterBeepMs;

        /** When the caller's first words began (see SPEECH_MS); 0 if none. */
        final long speechAt;
        /** When the user took the call over; 0 if they did not. */
        final long talkedAt;
        /** When the call began to ring, the machine answered it, and it
         *  ended - for messageSoFar, was taken over: where the phone's call
         *  log is looked for its row, to mark a call the user never took
         *  missed (MissedMark). */
        final long ringAt;
        final long answeredAt;
        final long endedAt;
        /** The wall clock at the ring (Effects.wallNow); 0 if unknown. */
        final long ringWall;
        /** The wall clock at the call's end (Effects.wallNow). */
        final long wallAtEnd;
        /** Who ended a message (hangUpNow), or null: the caller, or the
         *  machine at its limit. */
        final @Nullable EndedBy endedBy;

        /** The call as the machine leaves it, at its end. */
        Outcome(AnswerMachine m) {
            this(m, m.talked, false);
        }

        /** As the machine leaves it, [talked] or not; [cut]: its recording
         *  closed under it, as a recording that stopped (soFar). */
        private Outcome(AnswerMachine m, boolean talked, boolean cut) {
            mutedAt = m.mutedAt;
            beepEndedAt = m.beepEndedAt;
            firstSoundAt = m.firstSoundAt;
            speechAt = m.speechAt;
            talkedAt = m.talkedAt;
            ringAt = m.ringAt;
            answeredAt = m.answeredAt;
            endedAt = m.effects.now();
            ringWall = m.ringWall;
            wallAtEnd = m.effects.wallNow();
            endedBy = m.endedBy;
            this.talked = talked;
            test = m.testCall;
            greetingFailed = m.greetingFailed;
            lostRecording = m.hungUpLost || cut;
            recordingStopped = m.recordingEverLost;
            soundAfterBeepMs = m.soundAfterBeepMs;
        }

        /** The caller's side after the beep, as a test call says it: ms of
         *  sound, or -1 where no beep ended - nothing to tell. */
        long soundAfterBeepToSay() {
            return beepEndedAt > 0 ? soundAfterBeepMs : -1;
        }

        /**
         * Where the message starts: half a second before the caller's first
         * words, and never later than the end of the beep - so the silent
         * greeting is cut and words said over it are kept. A blip (a click as
         * the call connects) does not move it. 0 if neither happened.
         */
        long messageStart() {
            return earliest(words(), beepEndedAt);
        }

        /** A message, as the app shows it - not a call the user took, which
         *  is saved as an ordinary recording, and not a test. */
        boolean isMessage() {
            return !talked && !test;
        }

        /** A call the user never took and never saw through: marked missed in
         *  the phone's call log (MissedMark). Not a call they took over or
         *  hung up themselves, nor a test - those they knew of - nor one ended
         *  as JemRec was removed: someone is at the phone. */
        boolean missedByUser() {
            return isMessage() && endedBy == null;
        }

        /** The user's own Hang up ended it: the file says so (Checks.
         *  messageRecfile), for the app, which posts no Missed call for it. */
        boolean hungUpByUser() {
            return endedBy == EndedBy.USER;
        }

        /** Why a call this machine answered is left answered in the call
         *  log, in a few words; null for one that is marked (missedByUser). */
        @Nullable String leftAnsweredBecause() {
            if (test) {
                return "a test call";
            }
            if (talked) {
                return "taken over";
            }
            if (endedBy == null) {
                return null;
            }
            return endedBy == EndedBy.USER ? "hung up by the user" : "ended as JemRec was removed";
        }

        /**
         * Where a call the user took over starts: half a second before they
         * took it, or before the caller's first words if those came first -
         * not at the answer, which kept the user listening to their own
         * greeting, in silence, on the Honor (2026-10-22). 0 if neither is
         * known: all of it.
         */
        long takenStart() {
            return earliest(words(), talkedAt > 0 ? talkedAt - PRE_ROLL_MS : 0);
        }

        /**
         * Nothing was left: the greeting went out, and the caller hung up
         * before the beep without a word - a click as the call connected is
         * not one (see SPEECH_MS). Never for a call the user took, or one the
         * greeting never reached - there, all of the recording is the call.
         */
        boolean nothingLeft() {
            return !talked && !greetingFailed && !lostRecording && mutedAt > 0 && beepEndedAt == 0 && speechAt == 0;
        }

        private long words() {
            return speechAt > 0 ? speechAt - PRE_ROLL_MS : 0;
        }

        /** The earlier of two times, either 0 for unknown. */
        private static long earliest(long a, long b) {
            return Math.max(0, a > 0 && b > 0 ? Math.min(a, b) : Math.max(a, b));
        }
    }

    private final Effects effects;

    /** Read by level(), on the encoder's thread. */
    private volatile State state = State.IDLE;
    private boolean enabled;
    private long maxMessageMs = 60_000L;

    private long ringAt;
    /** The wall clock at that ring (Effects.wallNow). */
    private long ringWall;
    /** Who hung up from "Taking a message" (hangUpNow), or null. */
    private @Nullable EndedBy endedBy;
    /** When a ring last ended without this machine answering it: the user
     *  answered, or the caller gave up. A go-ahead for a ring older than that
     *  is that ring's, come late, and never the next caller's. */
    private long ringEndedAt;
    /** The ring in progress is one this machine will not answer - it rang
     *  over a messenger or meeting call - so no go-ahead may arm it. */
    private boolean refused;
    /** When a ring began that came while a call was up, and the wall clock
     *  then; 0 for none. Kept, with the app's go-ahead for it, until it ends
     *  or is answered: that call may be over already, its end confirmed only
     *  CallStates.END_CHECK_MS later, and then this ring is one to answer
     *  (stillRinging). Until 1.20 it was refused for good, however long it
     *  went on: on the Android 12 and 16 AVDs (2026-12-19) no call that rang
     *  within a second of another's end was ever answered. */
    private long heldRingAt;
    private long heldRingWall;
    /** A call's audio mode was up as the ring began, and has not left since:
     *  the call before this one's, kept by a busy tone (AOSP
     *  InCallTonePlayer, 4 s), and not the user answering. With the ringer
     *  on, the ring's own mode takes it at once; silent, nothing does. */
    private boolean modeKept;
    private long goAheadAt;
    private long goAheadDelayMs;
    private boolean goAheadBeep;
    private @Nullable Object answerTimer;
    private @Nullable Object audioPoll;
    private long answeredAt;
    private @Nullable Object muteWatch;
    private @Nullable Object messageLimit;
    private @Nullable Object silenceWatch;

    /** Armed by the diagnostics: answer the next ring, or take the next call
     *  this phone places, before [testUntil]. */
    private long testUntil;
    private boolean testIncoming;
    private boolean testBeep;
    private volatile boolean testCall;

    /** Whether the greeting of the call being answered ends in the beep, as
     *  the app said with its go-ahead or its test: for each call and not a
     *  setting kept here, so one that rings goes by what was set as it began
     *  to, and a greeting played again as its call moves ends as the first. */
    private boolean beep = true;

    private volatile long mutedAt;
    private volatile long beepEndedAt;
    private volatile long firstSoundAt;
    private volatile long lastSoundAt;
    /** The caller listened to again after the call was said over (overEnds):
     *  no sound of theirs was counted meanwhile, so the silence counts from
     *  here. */
    private long heardAgainAt;
    /** The run of sound under way (see RUN_GAP_MS), and how much sound it
     *  has held; and when the first run long enough to be words began. */
    private volatile long runStartAt;
    private volatile long runSoundMs;
    private volatile long speechAt;
    private boolean talked;
    private long talkedAt;
    /** This machine asked for the hang-up: what follows is the call ending,
     *  not the user taking it - the Honor clears the mute as a call ends. */
    private boolean ending;
    private boolean unmutedSeen;
    private volatile boolean answered;
    /** An off-hook came after the answer: there is a call, and its end will
     *  come. Without one, the answer took nothing (see idleSignal), and no
     *  greeting starts. */
    private boolean offHookSeen;
    /** Telephony says the call this machine answered is over: what the
     *  recording hears from here on is the line going down, not a caller -
     *  unless the call outlives the claim (see FALSE_IDLE_MS). */
    private volatile boolean over;
    /** The recording stopped and is not back: no message can be kept. */
    private volatile boolean recordingLost;
    /** It stopped at some point of this call, back since or not. */
    private volatile boolean recordingEverLost;
    /** Sound after the beep, as level counts it. */
    private volatile long soundAfterBeepMs;
    /** Hung up for it (stoppedRecording): the call's Outcome says so. */
    private boolean hungUpLost;
    private long overAt;
    private boolean greetingFailed;
    /** The test's check tone has gone out: a greeting played again leaves it
     *  out. */
    private boolean toneDone;
    /** Greetings played again in this call, and when the last was cut. */
    private int greetingRestarts;
    private long interruptedAt;
    /** Why the last cut came (cut), for the hang-up a cut too many ends in. */
    private String cutWhy = "";
    /** A mode applied after the beep while telephony said the call was over
     *  (pathApplied), its mute to hold if the call goes on (overEnds). */
    private boolean movedWhileOver;
    /** When the last greeting played again began, for REPLAY_MUTE_HOLD_MS. */
    private long replayAt;
    /** The way the call's audio took as the greeting playing began
     *  (Checks.phoneCallPath), and whether one is playing - not cut and
     *  waiting to play again, nor done. */
    private int greetingPath;
    private boolean playing;
    /** Android had applied that way as the greeting began, or had said
     *  nothing at all, as where its listener could not be had - not begun
     *  on the APPLIED_WAIT_MS fallback (pathSaid); and a greeting through
     *  the mixer, begun so or not (play). Unconfirmed, it plays again on the
     *  word (lookAtPath). */
    private boolean pathSaid;
    private boolean pathConfirmed;
    /** Telecom's last answer to phoneCallOnMixer, and when (MIXER_ASK_MS). */
    private boolean mixerIsPhoneCall;
    private long mixerAskedAt;
    /** The look again at a mode applied whose answer waited on Telecom's
     *  list (LIST_LOOK_MS), and how many were had: LIST_LOOKS a mode
     *  applied, never more. */
    private @Nullable Object listLook;
    private int listLooks;
    /** When Android last applied a mode (pathApplied), or 0: the list of
     *  Telecom's calls is taken only as read since (Effects.phoneCallOnMixer). */
    private long appliedAt;
    /** The way the mode Android last applied gives a phone call (pathApplied),
     *  or PATH_UNKNOWN before it has said: on any call, not only this
     *  machine's, as the listener is the call watch's. */
    private int appliedPath = PATH_UNKNOWN;
    static final int PATH_UNKNOWN = -1;
    /** The way the mode asked for gave, as the polls last saw it, and since
     *  when (APPLIED_WAIT_MS). */
    private int askedPath = PATH_UNKNOWN;
    private long askedSince;

    AnswerMachine(Effects effects) {
        this.effects = effects;
    }

    State state() {
        return state;
    }

    /** The user's switch and the longest message, 0 for no limit. Off
     *  disarms a waiting answer, and nothing else: a message under way is
     *  left to finish. */
    void configure(boolean on, long maxMessageMs) {
        this.enabled = on;
        this.maxMessageMs = maxMessageMs;
        if (!on) {
            goAheadAt = 0;
            if (state == State.ARMED && !testCall) {
                disarm("switched off");
            }
        }
    }

    void ringing() {
        if (state == State.RINGING || state == State.ARMED || heldRingAt > 0) {
            return;
        }
        if (state != State.IDLE || effects.callUp()) {
            // Call waiting: answering would put the call in progress on hold.
            // Or that call has just ended (heldRingAt).
            heldRingAt = effects.now();
            heldRingWall = effects.wallNow();
            effects.log("answer: a call rings while another is up; not answering it unless that one is over");
            return;
        }
        ring(effects.now(), effects.wallNow(), false);
    }

    /** The call that was up has ended - callEnded came first - and the ring
     *  that came meanwhile goes on: from here it is a ring like any other,
     *  its delay counted from when it began. */
    void stillRinging() {
        if (heldRingAt > 0 && state == State.IDLE) {
            effects.log("answer: the other call is over; taking up the one that rings");
            ring(heldRingAt, heldRingWall, true);
        }
    }

    /** This machine's call is over, by telephony's word, the audio's or its
     *  own hang-up, and another call rings: a call's audio from here is the
     *  user's answer to that one, its off-hook on the way (offHook) - nothing
     *  to mute, and an end call would reject it. */
    private boolean anotherCallRings() {
        return (over || ending) && heldRingAt > 0;
    }

    /** The held ring ended, or the user answered it. */
    private void dropHeldRing() {
        if (heldRingAt > 0) {
            heldRingAt = 0;
            goAheadAt = 0;
            ringEndedAt = effects.now();
        }
    }

    /** A ring this machine may answer, begun at [at]; [wall], the wall clock
     *  then. [held]: it came while another call counted as up, so it is no
     *  test's - a test is armed with no call there, and one armed since would
     *  take a caller who rang before it. */
    private void ring(long at, long wall, boolean held) {
        heldRingAt = 0;
        boolean testRing = !held && testIncoming && effects.now() < testUntil;
        // Asked only when the answer can matter: up to five calls into the
        // audio service (the players' list may be read three times,
        // WholeList), on every ring of a machine that is off unless switched on.
        boolean otherAppCall = (enabled || testRing) && effects.otherAppCallUp();
        reset();
        state = State.RINGING;
        ringAt = at;
        ringWall = wall;
        if (otherAppCall || (!enabled && !testRing)) {
            if (otherAppCall) {
                effects.log("answer: a call rings during a messenger or meeting call; not answering it");
            }
            // Ringing, as far as go-aheads go: the app may say yes to it -
            // the ring can take the audio mode from the messenger before the
            // app looks, and a machine switched on mid-ring was not asked -
            // and a go-ahead held for "a ring about to come" would answer the
            // next caller instead.
            refused = true;
            goAheadAt = 0;
            return;
        }
        modeKept = effects.audioInCall();
        if (testRing) {
            testCall = true;
            testUntil = 0;
            arm(TEST_ANSWER_MS, testBeep, "test call");
            return;
        }
        boolean early = goAheadAt > 0 && ringAt - goAheadAt <= GO_AHEAD_EARLY_MS;
        goAheadAt = 0;
        if (early) {
            arm(goAheadDelayMs, goAheadBeep, held ? "go-ahead" : "go-ahead came before the ring");
        }
    }

    /** A test call answers after three seconds, whoever it is. */
    static final long TEST_ANSWER_MS = 3_000L;

    /** The app's word for the ringing call: answer it [delayMs] after the
     *  ring began, its greeting with the [wantsBeep] or without. [rangAt] is
     *  when the app saw that ring, on this machine's clock (elapsedRealtime,
     *  the app's too); 0 if it did not say. */
    void goAhead(long delayMs, long rangAt, boolean wantsBeep) {
        if (!enabled) {
            effects.log("answer: go-ahead while switched off, ignored");
            return;
        }
        if (rangAt > 0 && rangAt < ringEndedAt) {
            // Decided for a ring that has ended since - the caller gave up
            // while the app looked them up. The ring now, if any, is someone
            // else's, whom the app has not judged.
            effects.log("answer: a go-ahead for a ring that is over, ignored");
            return;
        }
        if (state == State.RINGING && refused) {
            effects.log("answer: a go-ahead for a ring it will not answer, ignored");
        } else if (state == State.RINGING) {
            arm(delayMs, wantsBeep, "go-ahead");
        } else if (state == State.IDLE || over) {
            // For a ring about to be told, or held: the app may see it before
            // telephony says so, a message's caller just gone (over) too.
            goAheadAt = effects.now();
            goAheadDelayMs = delayMs;
            goAheadBeep = wantsBeep;
        } else {
            effects.log("answer: go-ahead in state " + state + ", ignored");
        }
    }

    /** The app takes its go-ahead back. */
    void cancelGoAhead() {
        goAheadAt = 0;
        if (state == State.ARMED) {
            disarm("go-ahead withdrawn");
        }
    }

    private void arm(long delayMs, boolean wantsBeep, String why) {
        state = State.ARMED;
        beep = wantsBeep;
        long wait = Math.max(0, ringAt + delayMs - effects.now());
        answerTimer = effects.schedule(this::answerNow, wait);
        effects.log("answer: " + why + " - answering in " + wait + " ms");
    }

    private void disarm(String why) {
        cancel(answerTimer);
        answerTimer = null;
        state = State.RINGING;
        effects.log("answer: not answering - " + why);
    }

    private void answerNow() {
        answerTimer = null;
        if (state != State.ARMED) {
            return;
        }
        boolean audioInCall = effects.audioInCall();
        if (effects.callUp() || (audioInCall && !modeKept)) {
            // Off-hook already: the user answered it, in the moment before -
            // the call's audio comes up a moment before telephony says so,
            // and accepting a call that is no longer ringing does nothing
            // that can be seen, so the greeting would go into their call.
            state = State.IDLE;
            effects.log("answer: the call was answered already");
            return;
        }
        if (effects.otherAppCallUp()) {
            // A messenger or meeting call that began while this one rang.
            state = State.IDLE;
            effects.log("answer: a messenger or meeting call is up - not answering");
            return;
        }
        if (audioInCall) {
            // Up since before the ring (modeKept), so it says nothing of this
            // call: looked at again, or a caller who rings on would never be
            // answered. The user's answer meanwhile is an off-hook, which
            // ends this.
            answerTimer = effects.schedule(this::answerNow, MODE_LOOK_MS);
            effects.log("answer: the audio is still in the call before; looking again");
            return;
        }
        if (effects.emergencyCallback()) {
            // Not even a test: whoever rings in its window is answered.
            state = State.IDLE;
            effects.log("answer: emergency callback mode - not answering");
            return;
        }
        if (!effects.greetingPresent()) {
            // Answered with nothing to say, the caller is hung up on and
            // loses the carrier's voicemail too. A test plays the same file.
            state = State.IDLE;
            effects.log("answer: no greeting here - not answering");
            return;
        }
        effects.log("answer: answering");
        if (!effects.answer()) {
            state = State.IDLE;
            effects.log("answer: could not ask Telecom to answer");
            return;
        }
        answered = true;
        answeredAt = effects.now();
        state = State.ANSWERING;
        audioPoll = effects.schedule(this::pollAudio, AUDIO_POLL_MS);
    }

    /** How soon a ring to be answered is looked at again while a call's audio
     *  mode is up (answerNow). */
    static final long MODE_LOOK_MS = 500L;

    private void pollAudio() {
        audioPoll = null;
        if (state != State.ANSWERING) {
            return;
        }
        if (anotherCallRings()) {
            audioPoll = effects.schedule(this::pollAudio, AUDIO_POLL_MS);
            return;
        }
        // One look at the mode: whether the audio is up, and its way.
        int asked = effects.callPath();
        if (asked != Checks.PATH_NONE && !testCall && mutedAt == 0) {
            // The room out as soon as the call's audio is up: on the Honor
            // that is before the network connects the call (see idleSignal).
            // A test plays its check tone unmuted - the phone's own recording
            // can only carry it before the mute - and mutes after it.
            mute();
        }
        int path = applied(asked);
        if (path != Checks.PATH_NONE && offHookSeen && !ending) {
            // Not before the off-hook: a greeting, and the app's "Taking a
            // message", are for a call that is there. The mute put back
            // first if Android dropped it applying the mode, as for a greeting
            // played again (pollMoved) - before the mute watch, which takes a
            // dropped mute seen twice for the user taking the call.
            if (mutedAt > 0 && !effects.muted()) {
                effects.setMuted(true);
                if (!effects.muted()) {
                    failAndHangUp("the microphone did not mute");
                    return;
                }
            }
            startGreeting(path);
        } else if (!over && effects.now() - answeredAt >= AUDIO_WAIT_MS && !waitingForAndroid(asked, path)) {
            // Not while telephony says the call is over: its end comes, and
            // an end call would reject the next one ringing.
            if (!offHookSeen) {
                // Nothing went off-hook: there was no call left to answer.
                nothingAnswered("no call came up after answering");
            } else if (!ending) {
                // Answered, and the audio never came: no greeting can be
                // played into it, and the caller would hear the room.
                failAndHangUp("the call's audio never came up");
            }
        } else {
            audioPoll = effects.schedule(this::pollAudio, AUDIO_POLL_MS);
        }
    }

    private void startGreeting(int path) {
        if (recordingLost && !ending) {
            // Its recording stopped as the call was answered: no message
            // could be kept, so none is asked for (review, 2026-11-18). Not
            // played: the greeting failed, as the app then says - not the
            // caller hanging up during it (review round 10).
            effects.log("answer: the recording stopped before the greeting - nothing could be kept; hanging up");
            greetingFailed = true;
            ending = true;
            effects.hangUp();
            return;
        }
        state = State.GREETING;
        play(testCall, path);
        effects.messageStarted();
        muteWatch = effects.schedule(this::watchMute, MUTE_WATCH_MS);
    }

    /** The greeting, on the route for [path], the way the call's audio
     *  takes now. */
    private void play(boolean checkTone, int path) {
        greetingPath = path;
        // Through the mixer, the call-screening route's track is no output a
        // mode applied picks: it is injected into the call, and released as
        // the mode applied leaves its family - which comes as a cut. Only a
        // greeting on the voice path, whichever route, is played again on a
        // late word.
        boolean said = appliedPath == path || appliedPath == PATH_UNKNOWN;
        pathSaid = said;
        pathConfirmed = said || path == Checks.PATH_MIXER;
        if (!said) {
            effects.log("answer: Android has not said it applied the call's mode; the greeting goes by the mode asked for");
        }
        playing = true;
        effects.playGreeting(checkTone, beep, path);
    }

    /**
     * [asked], the way the mode Telecom asked for gives the call, once
     * Android has applied a mode giving the same - else none. A track is made
     * for the mode asked for (AudioManager.getCallUplinkInjectionAudioTrack
     * reads getMode, which gives that one), and released, or given in-call
     * music's output, by the modes Android applies, which on a Galaxy S23
     * came 0.3 to 1.7 s later as a call moved (2026-11-12, 2026-11-13): a
     * call-screening track made before a mode in between is applied goes as
     * that mode leaves its family (AOSP's CallInjectionModeChangedListener,
     * told the modes applied after the track is made), and an in-call music
     * track made before in call is applied may get no in-call music output,
     * chosen as the track is made and only while in call is applied
     * (AudioPolicyManager.isCallAudioAccessible). Waiting for the mode asked
     * to be the one applied covers both. Before Android has said
     * (pathApplied), or once it has not for APPLIED_WAIT_MS, the asked one,
     * as before 0.31.
     */
    private int applied(int asked) {
        long now = effects.now();
        if (asked != askedPath) {
            askedPath = asked;
            askedSince = now;
        }
        if (asked == Checks.PATH_NONE || appliedPath == PATH_UNKNOWN || appliedPath == asked
                || now - askedSince >= APPLIED_WAIT_MS) {
            return asked;
        }
        return Checks.PATH_NONE;
    }

    /**
     * Android has applied an audio mode, which gives a phone call [path]
     * (Checks.phoneCallPath): told by AudioManager's mode listener (the call
     * watch's), as it tells its own call-screening tracks. The call moving
     * while its greeting plays, between its voice path and the mixer: each
     * takes its own route (CallDecisions.greetingRoute), and in-call music's
     * track is not released by a move - on a Galaxy S23, one played on
     * through its call's handover from LTE to Wi-Fi, its output left with no
     * device (2026-11-12, the phone's log) - so the greeting stops here, and
     * plays again from the start on the other's route once that mode is up
     * (pollMoved), as for a cut (greetingInterrupted), counted with those.
     * Communication mode is a move only where it is the phone call's
     * (Effects.phoneCallOnMixer), not another app's call. A mode that is
     * neither, as one gives way to the other, is no move; nor is any while
     * telephony says the call is over - the end's, or looked at again if
     * the call goes on (overEnds). A greeting begun on a way Android had
     * not said it applied (applied(), its fallback) plays again once it says
     * so, on its voice path: an in-call music track made before may have no
     * in-call music output, which only in call applied gives
     * (AudioPolicyManager). At best a greeting played again for nothing; as
     * a third cut in a call (GREETING_RESTARTS), the hang-up.
     */
    void pathApplied(int path) {
        cancel(listLook);
        listLook = null;
        listLooks = 0;
        modeApplied(path, true);
    }

    /** pathApplied's work - [told]: Android's word on it, said in the log;
     *  or not, for the look again at it once Telecom's list has landed. */
    private void modeApplied(int path, boolean told) {
        // Answered, and its audio perhaps not up yet: a ring's mode, or the
        // call before's, may be told late.
        boolean wasUp = state != State.ANSWERING
                || appliedPath == Checks.PATH_VOICE || appliedPath == Checks.PATH_MIXER;
        appliedPath = path;
        mixerAskedAt = 0;
        if (path == Checks.PATH_NONE) {
            modeKept = false;
        }
        if (told) {
            appliedAt = effects.now();
        }
        if (told && path == Checks.PATH_NONE && wasUp && heldRingAt > 0 && offHookSeen && !over
                && !effects.anyCallsMode()) {
            // The caller has gone while another call rings: telephony says
            // nothing, its one state ringing on (AOSP Telecom's
            // PhoneStateBroadcaster), but Android leaves a live call's mode
            // only with none active. Taken as an idle is, so that nothing from
            // here mutes or hangs up the one that rings.
            over = true;
            overAt = effects.now();
            effects.log("answer: the audio left the call while another rings; its caller has gone");
        }
        if (told && (state == State.ANSWERING || state == State.GREETING)) {
            // Whether a greeting waited for it, the log tells.
            effects.log("answer: Android applied the call's mode: " + (path == Checks.PATH_MIXER ? "the mixer"
                    : path == Checks.PATH_VOICE ? "its voice path" : "neither way"));
        }
        if (!ending && over && path != Checks.PATH_NONE
                && (state == State.MESSAGE || (state == State.GREETING && path != greetingPath))) {
            // The end's, most likely - an app's call the phone call ended
            // into is not this machine's to mute: looked at only if the call
            // goes on (overEnds), in the greeting or, if it has ended by
            // then, after the beep.
            movedWhileOver = true;
        } else if (state == State.MESSAGE && !ending) {
            messageModeApplied(path);
        }
        lookAtPath(path);
    }

    /** The playing greeting against [path], the way Android last applied
     *  (pathApplied): a move, or the word a fallback greeting waited for. */
    private void lookAtPath(int path) {
        if (state != State.GREETING || ending || over || !playing || path == Checks.PATH_NONE) {
            return;
        }
        if (path == greetingPath) {
            if (!pathConfirmed) {
                effects.stopGreeting();
                cut("Android applied the call's mode only after the greeting began");
            } else if (!pathSaid) {
                // Through the mixer, begun without the word: not played
                // again, but a mute Android drops applying the mode is put
                // back, and held, as for a greeting played again - before the
                // mute watch takes it for the user taking the call.
                pathSaid = true;
                replayAt = effects.now();
                cancel(audioPoll);
                holdMute();
            }
            return;
        }
        if (path == Checks.PATH_MIXER && !mixerIsPhoneCall()) {
            return;
        }
        effects.stopGreeting();
        cut("the call moved " + (path == Checks.PATH_MIXER ? "to the mixer" : "to its voice path"));
    }

    /** [asked], the way of the mode asked for, is another app's call through
     *  the mixer - not the phone call's (mixerIsPhoneCall). */
    private boolean appsCall(int asked) {
        return asked == Checks.PATH_MIXER && !mixerIsPhoneCall();
    }

    /** Effects.phoneCallOnMixer, asked at most each MIXER_ASK_MS - an
     *  answer still waiting on Telecom's list an app's call for now, and the
     *  mode applied looked at again once it has landed (lookAgain). */
    private boolean mixerIsPhoneCall() {
        long now = effects.now();
        if (mixerAskedAt == 0 || now - mixerAskedAt >= MIXER_ASK_MS) {
            Boolean said = effects.phoneCallOnMixer(appliedAt);
            mixerIsPhoneCall = Boolean.TRUE.equals(said);
            mixerAskedAt = now;
            if (said == null && listLook == null && listLooks < LIST_LOOKS) {
                listLook = effects.schedule(this::lookAgain, LIST_LOOK_MS);
            }
        }
        return mixerIsPhoneCall;
    }

    /** The mode applied looked at again for Telecom's list, which may have
     *  landed since: as Android applying it anew, asked afresh, but not said
     *  in the log as Android's word. Only for the mixer: the voice path asks
     *  nothing. */
    private void lookAgain() {
        listLook = null;
        listLooks++;
        if (appliedPath != Checks.PATH_MIXER || ending) {
            return;
        }
        effects.log("answer: the mixer looked at again, for Telecom's list of calls");
        modeApplied(appliedPath, false);
    }

    /** Mute - and hang up if that does not take: the caller would hear the
     *  room, and the mute watch would take it for the user taking the call. */
    private void mute() {
        effects.setMuted(true);
        mutedAt = effects.now();
        if (!effects.muted()) {
            failAndHangUp("the microphone did not mute");
        }
    }

    /** Hang up on a caller no message can be taken from. The recording is
     *  then the call's, not a message (Outcome.greetingFailed). */
    private void failAndHangUp(String why) {
        effects.log("answer: " + why + "; hanging up");
        greetingFailed = true;
        ending = true;
        effects.stopGreeting();
        effects.hangUp();
    }

    /** The test's check tone has gone out: mute now. */
    void checkToneDone() {
        if (state == State.GREETING && testCall) {
            toneDone = true;
            if (mutedAt == 0) {
                mute();
            }
        }
    }

    /**
     * The greeting could not be played. The caller hears a silent line, and
     * has not been told they are leaving a message: hang up - with the
     * call's audio up, where the greeting itself is why. With it away, or
     * telephony saying the call is over, a cut: the mode left between the
     * audio being seen up and the track's making, which AOSP refuses outside
     * the call's modes, or the end took it. After a hang-up already asked
     * for, nothing. True if it hung up for this.
     */
    boolean greetingFailed() {
        if (state != State.GREETING || ending || !playing) {
            return false;
        }
        if (over || !effects.callAudioUp()) {
            cut(LEFT);
            return false;
        }
        failAndHangUp("the greeting could not be played");
        return true;
    }

    /**
     * The greeting stopped part-way: the audio mode left the one its track
     * was made in, and Android released the track (AudioManager's
     * CallInjectionModeChangedListener, for the call-screening route's) -
     * the call moving, or its end. A Galaxy S23's test call, answered on LTE,
     * was cut off 2.2 s after the greeting's track began, as the call was handed
     * over to Wi-Fi: its mode left
     * in-call, the track went with it, and, taken for a greeting that could
     * not play, the caller was hung up on (2026-11-12). Played again
     * instead, from the start, once the call's audio is back, the
     * microphone muted again first. "Back" is the mode asked for, once
     * Android has applied it too (applied): there Telecom had asked for
     * communication 0.13 s before the track died, and Android applied it
     * 0.37 s after - a track made between the two would go with the mode
     * applied in between. At most
     * GREETING_RESTARTS times in a call, and hung up as before if the audio
     * is not back within AUDIO_WAIT_MS. Telephony saying the call is over
     * makes the cut the end's: nothing plays, and the end follows
     * (callEnded) - or, for an idle the call outlives (callGoesOn), the
     * greeting plays then. Not the "message started" again: the message is
     * the same one.
     */
    void greetingInterrupted() {
        // Not while a cut is under way: a report of the greeting it stopped,
        // come between the cut and the greeting played again, is the same cut.
        if (state != State.GREETING || ending || !playing) {
            return;
        }
        cut(LEFT);
    }

    private static final String LEFT = "the call's audio left";

    /** The greeting playing is over, cut off for [why], a short cause: it
     *  plays again once the call's audio is up (pollMoved). */
    private void cut(String why) {
        playing = false;
        cutWhy = why;
        // The asked way's clock from here: one seen before the cut is no
        // wait for Android to apply what comes after it (applied()).
        askedPath = PATH_UNKNOWN;
        interruptedAt = effects.now();
        effects.log("answer: the greeting stopped (" + why + "); " + (greetingRestarts < GREETING_RESTARTS
                ? "it plays again once the call's audio is up"
                : "played again as often as a call may be, the call is hung up once its audio is up"));
        cancel(audioPoll);
        audioPoll = effects.schedule(this::pollMoved, AUDIO_POLL_MS);
    }

    private void pollMoved() {
        audioPoll = null;
        if (state != State.GREETING || ending) {
            return;
        }
        int asked = effects.callPath();
        // Another app's call through the mixer - a messenger call the user
        // took over the greeting: not this machine's to mute, nor to hang up
        // on. An unmute in it - Telecom's, for a call answered through it
        // (AOSP CallAudioManager.onIncomingCallAnswered), or the user's -
        // reaches the mute watch, which takes the call; one answered in its
        // own app, or placed, stays muted, as before 0.31. The wait for the
        // phone call's audio counts from when it is gone.
        boolean appsCall = appsCall(asked);
        if (appsCall) {
            interruptedAt = effects.now();
        }
        if (asked != Checks.PATH_NONE && !appsCall && mutedAt > 0 && !effects.muted()
                && !anotherCallRings()) {
            // Muted again as soon as the call's audio is up, not counted as
            // muted anew: whether the mute held through the move is the
            // platform's, and the mute watch is off while telephony says the
            // call is over. A tap on unmute in the moment before the cut
            // goes with it; a second takes the call (watchMute) - but while
            // telephony says the call is over, each is undone, the room kept
            // from a caller who may still be there: Talk to them takes it
            // then, or a tap once the call is seen to go on.
            effects.setMuted(true);
            if (!effects.muted()) {
                failAndHangUp("the microphone did not mute");
                return;
            }
            // Put back: an unmute seen before it was the platform's, not a
            // first of the user's two (watchMute).
            unmutedSeen = false;
            actOnLostRecording();
            if (ending) {
                return;
            }
        }
        int path = applied(asked);
        if (over) {
            // The end's cut, most likely: its end comes - or the call goes
            // on, and the audio is looked for again then, the wait counted
            // from there.
            interruptedAt = effects.now();
        } else if (path != Checks.PATH_NONE && !appsCall) {
            // Up as asked and as applied - and, through the mixer, the phone
            // call's, not another app's call (pathApplied).
            // Played again, counted: cuts are not - the end's, and a second
            // before the audio is back, play nothing.
            if (greetingRestarts >= GREETING_RESTARTS) {
                failAndHangUp("the greeting was cut off once more after playing again " + GREETING_RESTARTS
                        + " times (the last cut: " + cutWhy + ")");
                return;
            }
            greetingRestarts++;
            effects.log("answer: the call's audio is up; the greeting plays again");
            play(testCall && !toneDone, path);
            replayAt = effects.now();
            audioPoll = effects.schedule(this::holdMute, AUDIO_POLL_MS);
            return;
        } else if (effects.now() - interruptedAt >= AUDIO_WAIT_MS && !waitingForAndroid(asked, path)) {
            failAndHangUp("the call's audio did not come back after it moved");
            return;
        }
        audioPoll = effects.schedule(this::pollMoved, AUDIO_POLL_MS);
    }

    /** While a greeting played again begins - or one through the mixer gets
     *  Android's word late (lookAtPath), or the call moves after the beep
     *  (pathApplied) - a mute dropped as Android applies
     *  the call's mode is put back - within a poll, before the mute watch can
     *  see it twice and take it for the user taking the call. An unmute on
     *  the call screen then is undone with it; Talk to them takes the call. */
    private void holdMute() {
        audioPoll = null;
        if ((state != State.GREETING && state != State.MESSAGE) || ending) {
            return;
        }
        if (mutedAt > 0 && !effects.muted() && effects.callAudioUp() && !appsCall(effects.callPath())
                && !anotherCallRings()) {
            effects.setMuted(true);
            if (!effects.muted()) {
                if (state == State.MESSAGE) {
                    // What the caller has said is a message: kept, as at
                    // the longest message's end (limitReached) - not dropped
                    // as a call whose greeting could not play.
                    effects.log("answer: the microphone did not mute again after the call moved; hanging up");
                    ending = true;
                    effects.hangUp();
                } else {
                    failAndHangUp("the microphone did not mute");
                }
                return;
            }
            unmutedSeen = false;
            actOnLostRecording();
            if (ending) {
                return;
            }
        }
        if (effects.now() - replayAt < REPLAY_MUTE_HOLD_MS) {
            audioPoll = effects.schedule(this::holdMute, AUDIO_POLL_MS);
        }
    }

    /** The beep has finished playing - or, without one, the pause it would
     *  have come after: what is counted from the beep ([beepEndedAt]) is then
     *  counted from the greeting's own end, before that pause. A caller who
     *  hears no beep speaks as the words end. */
    void greetingDone() {
        // Not while a cut is under way: a stopped greeting's own end, come
        // between the cut and the greeting played again, is no beep heard.
        if (state != State.GREETING || !playing) {
            return;
        }
        long ended = effects.now() - (beep ? 0 : BEFORE_BEEP_MS);
        if (!beep) {
            // What the caller said in the pause already: a test's answer of a
            // second, given as the greeting ends, would lose half of it and be
            // told as silence. Of a run begun over the greeting, no more than
            // the pause's part.
            soundAfterBeepMs = runStartAt >= ended ? runSoundMs
                    : Math.min(runSoundMs, Math.max(0, lastSoundAt - ended));
        }
        beepEndedAt = ended;
        state = State.MESSAGE;
        if (!testCall && maxMessageMs <= 0) {
            silenceWatch = effects.schedule(this::watchSilence, SILENCE_CHECK_MS);
            effects.log("answer: greeting played; no limit - hanging up after "
                    + SILENCE_HANGUP_MS / 1000 + " s of silence");
            return;
        }
        long limit = testCall ? TEST_MESSAGE_MS : maxMessageMs;
        messageLimit = effects.schedule(this::limitReached, limit - (effects.now() - beepEndedAt));
        effects.log("answer: greeting played; up to " + limit / 1000 + " s of message");
    }

    /** No limit: the message ends when the caller has been silent too long,
     *  counted from the beep or from the last sound they made. */
    private void watchSilence() {
        silenceWatch = null;
        if (state != State.MESSAGE) {
            return;
        }
        if (over || anotherCallRings()) {
            // As in limitReached.
            silenceWatch = effects.schedule(this::watchSilence, SILENCE_CHECK_MS);
            return;
        }
        long quietSince = Math.max(Math.max(lastSoundAt, beepEndedAt), heardAgainAt);
        if (effects.now() - quietSince >= SILENCE_HANGUP_MS) {
            effects.log("answer: " + SILENCE_HANGUP_MS / 1000 + " s without a sound from the caller, hanging up");
            ending = true;
            effects.hangUp();
            return;
        }
        silenceWatch = effects.schedule(this::watchSilence, SILENCE_CHECK_MS);
    }

    /**
     * The recording stopped mid-call (RecordingSession): what the caller
     * says from here is not kept, and the silence watch, which reads the
     * caller's sound from that recording, hears a caller still talking as
     * silent, and would hang up on it 30 s on (read in review, 2026-11-18;
     * not produced). A greeting or a message then ends at once: a caller
     * talking into nothing believes a message is being left, and can call
     * back; what was kept is saved. Stopped as the call is answered, before
     * the greeting, it is remembered, and the greeting not played into a
     * dead recording ([startGreeting]); back again, it is forgotten. Never
     * over a call the user is taking - unmuted on the call screen, or Talk
     * to them on its way - nor while telephony says the call is over, when
     * an end call would reject a ringing one. From the recording's thread:
     * acted on on the machine's.
     */
    void recordingStopped() {
        effects.schedule(this::stoppedRecording, 0);
    }

    /** The recording reads again (RecordingSession's back). */
    void recordingBack() {
        effects.schedule(() -> recordingLost = false, 0);
    }

    private void stoppedRecording() {
        // Not this machine's call: a stop posted as the call ended runs
        // after its reset, and left armed it hung up the next outgoing test
        // call's greeting (review round 10).
        if (!answered) {
            return;
        }
        recordingLost = true;
        // Not a stop told once the call is ending - telephony said idle
        // (over, up to FALSE_IDLE_MS before the end), or the machine hung
        // up: a capture that blocks as the line goes down is no recording
        // that failed the call, and a test would name the mono switch for it
        // (1.15's review).
        if (!over && !ending) {
            recordingEverLost = true;
        }
        actOnLostRecording();
    }

    /** A recording lost and not back, acted on now if it can be: its
     *  hang-up skipped while telephony said the call was over, or while a
     *  takeover might be under way, is looked at again when that clears -
     *  overEnds, the mute back with no takeover - not forgotten, the
     *  message running on into a dead recording until the silence watch
     *  hung up on a caller still talking (review round 10). */
    private void actOnLostRecording() {
        if (!recordingLost || (state != State.GREETING && state != State.MESSAGE) || ending || over) {
            return;
        }
        if (unmutedSeen || (mutedAt > 0 && !effects.muted())) {
            effects.log("answer: the recording stopped as the call was being taken; leaving it to the user");
            return;
        }
        effects.log("answer: the recording stopped - nothing more of the message can be kept; hanging up");
        hungUpLost = true;
        ending = true;
        effects.hangUp();
    }

    private void limitReached() {
        messageLimit = null;
        if (state == State.MESSAGE && (over || anotherCallRings())) {
            // The caller has gone, telephony says: Telecom's end call would
            // take whoever rings since, and reject them (TelecomManager
            // .endCall). Looked at again, should that idle prove false.
            messageLimit = effects.schedule(this::limitReached, SILENCE_CHECK_MS);
        } else if (state == State.MESSAGE) {
            effects.log("answer: longest message reached, hanging up");
            ending = true;
            effects.hangUp();
        }
    }

    private void watchMute() {
        muteWatch = null;
        if ((state != State.GREETING && state != State.MESSAGE) || ending) {
            return;
        }
        if (!over && mutedAt > 0 && !effects.muted() && effects.callAudioUp()) {
            // Unmuted, and seen so twice in a row with the call still up: the
            // user took the call from the call screen. Once could be the
            // caller hanging up - the Honor clears the mute as a call ends,
            // and the audio mode may follow a moment later; and after
            // telephony said the call is over, the unmute is the end's.
            if (unmutedSeen) {
                effects.log("answer: unmuted from the call screen - the user took the call");
                talk();
                return;
            }
            unmutedSeen = true;
        } else {
            unmutedSeen = false;
            actOnLostRecording();
            if (ending) {
                return;
            }
        }
        muteWatch = effects.schedule(this::watchMute, MUTE_WATCH_MS);
    }

    /** Talk to them: the greeting stops, the microphone opens, the limit
     *  goes, and the call carries on as a normal call. */
    void talk() {
        if (state != State.GREETING && state != State.MESSAGE && state != State.ANSWERING) {
            return;
        }
        effects.stopGreeting();
        cancelTimers();
        if (mutedAt > 0) {
            effects.setMuted(false);
        }
        talked = true;
        talkedAt = effects.now();
        state = State.TALKING;
        effects.callTaken();
    }

    /** The call as it stands, nothing undone - for a recording closed
     *  before its call ends, as Android's framework ended under this
     *  process (Calls.endForRestart) - or null if this machine had no part
     *  in it. A recording that stopped, as the machine's own rule has one
     *  (stoppedRecording): what was kept is the message, never a hang-up
     *  during the greeting - the caller hung up on nothing, and the fresh
     *  recorder hangs the call up (the review of round 3's fixes). Unless
     *  telephony had said the call over first: then the caller hung up, as
     *  at any end (the review of round 4). */
    @Nullable Outcome soFar() {
        return answered ? new Outcome(this, talked, !over) : null;
    }

    /** The message as it stands, as if the call ended here untaken: what a
     *  call taken over in Ask first keeps of it (Calls). */
    Outcome messageSoFar() {
        return new Outcome(this, false, false);
    }

    /** Who ends a message early (hangUpNow). */
    enum EndedBy {
        /** The notification's Hang up. */
        USER,
        /** The custodian, as JemRec was uninstalled. */
        REMOVAL,
    }

    /** Hang up now, keeping what was said - while a message is taken. A
     *  call the user took over is theirs to end. [by]: who asked. */
    void hangUpNow(EndedBy by) {
        if (takingMessage() && anotherCallRings()) {
            // As in limitReached: the hang-up would be the next caller's.
            effects.log("answer: not hanging up - the caller has gone, and another call rings");
        } else if (takingMessage()) {
            ending = true;
            endedBy = by;
            effects.hangUp();
        }
    }

    /** Off-hook. Before the answer timer fires, that is the user answering. */
    void offHook(boolean incoming) {
        boolean itsCallIsOver = over || anotherCallRings();
        dropHeldRing();
        if (answered) {
            offHookSeen = true;
            if (itsCallIsOver && !effects.muted()) {
                // The user's own call, one that rang since or one they
                // placed: Telecom takes a mute off as a ringing call is
                // answered (AOSP CallAudioManager.onIncomingCallAnswered) and
                // once no call is left. CallStates has mostly ended this
                // machine's call by the ring; not where the audio mode stays
                // in it, as measured on Android 16 while the phone rings
                // silently, nor for a call placed within its two seconds.
                // Listening on would mute the user in their own call and hang
                // up on it at the message's limit. Muted still, what rang
                // gave up and this machine's call goes on. As taken, also
                // where this machine or its Hang up ended the message: the
                // two calls are in one file, and of a message's the app
                // keeps the message alone (SavePlan.cut) - the user's call
                // would be in no recording.
                over = false;
                ending = false;
                effects.log("answer: a call of the user's as this one ended; leaving it to them");
                talk();
            } else if (over) {
                // Up again after telephony's idle (CallStates takes it for the
                // same call going on): what is heard is a caller again, and an
                // unmute the user's - or the limit would hang up a call that
                // goes on.
                overEnds("answer: off-hook again after the idle; listening on");
            }
        }
        if (state == State.IDLE && !incoming && testUntil > effects.now() && !testIncoming) {
            // The diagnostics' outgoing test: the far end answers by itself.
            testCall = true;
            testUntil = 0;
            beep = testBeep;
            answered = true;
            offHookSeen = true;
            answeredAt = effects.now();
            state = State.ANSWERING;
            audioPoll = effects.schedule(this::pollAudio, TEST_OUTGOING_WAIT_MS);
            return;
        }
        if (testUntil > 0 && !answered) {
            // Any other call while a test waits is the user's own - an
            // emergency call among them: the test is off, so a call back
            // after it is never answered as the test's caller.
            testUntil = 0;
            effects.log("answer: a call of the user's while a test waited; the test is off");
        }
        if (state == State.ARMED || state == State.RINGING) {
            cancel(answerTimer);
            answerTimer = null;
            state = State.IDLE;
            ringEndedAt = effects.now();
            effects.log("answer: the user answered");
        }
    }

    /** An outgoing test waits this long for the far end to pick up. */
    static final long TEST_OUTGOING_WAIT_MS = 4_000L;

    /** An idle from telephony. While ringing: the caller gave up, or the
     *  call was declined. A call's end is {@link #callEnded}. */
    void idleSignal() {
        dropHeldRing();
        if (state == State.RINGING || state == State.ARMED) {
            cancel(answerTimer);
            answerTimer = null;
            state = State.IDLE;
            goAheadAt = 0;
            ringEndedAt = effects.now();
            effects.log("answer: stopped ringing");
        } else if (answered && !offHookSeen) {
            // Answered as the ring ended - the caller gave up, or the
            // carrier's voicemail took it, in that moment. Nothing went
            // off-hook, so no end will come to undo the answer. On the Honor
            // the call's audio comes up as the answer is sent, before the
            // network connects it (2026-10-22, dumpsys telecom: 14 ms, and
            // 235 ms to connect), so the microphone may be muted already; no
            // greeting starts before the off-hook.
            nothingAnswered("the ring ended as it was answered");
        } else if (answered) {
            over = true;
            overAt = effects.now();
        }
    }

    /**
     * Telephony's idle was not the call's end: the audio mode still holds the
     * call (CallStates.endCheck). Once that has lasted FALSE_IDLE_MS, the
     * caller is listened to again - and an unmute is the user's again.
     */
    void callGoesOn() {
        // Not while another call rings: the mode may be kept for that one
        // (answerNow), and to listen on is to time a caller who has gone.
        if (over && heldRingAt == 0 && effects.now() - overAt >= FALSE_IDLE_MS) {
            overEnds("answer: the idle was not the call's end; listening on");
        }
    }

    /** Telephony's idle was not the end after all, as [said]: a move while it
     *  was said over was not looked at (pathApplied), and now it is. */
    private void overEnds(String said) {
        over = false;
        heardAgainAt = effects.now();
        effects.log(said);
        // A stop told while it was said over, not back: the call goes on
        // without its recording after all.
        if (recordingLost && !ending) {
            recordingEverLost = true;
        }
        actOnLostRecording();
        if (ending) {
            return;
        }
        if (movedWhileOver && state == State.GREETING && playing && !ending) {
            // A leg on the other way while it was said over, back since or
            // not: the greeting went through it - in-call music's output
            // gone with in call - and plays again, held.
            effects.stopGreeting();
            cut("the call moved while it was said to be over");
        } else if (appliedPath != PATH_UNKNOWN) {
            lookAtPath(appliedPath);
        }
        if (movedWhileOver && state == State.MESSAGE && !ending && appliedPath != PATH_UNKNOWN) {
            messageModeApplied(appliedPath);
        }
        movedWhileOver = false;
    }

    /** After the beep, a mode Android applied to the phone call - its own,
     *  not an app's call the user took through the mixer (mixerIsPhoneCall),
     *  whose unmuting is theirs: the mute watch takes it for the call taken,
     *  as before 0.31. */
    private void messageModeApplied(int path) {
        if (path == Checks.PATH_NONE || (path == Checks.PATH_MIXER && !mixerIsPhoneCall())) {
            return;
        }
        holdMessageMute();
    }

    /** After the beep a move plays nothing again, but a mute Android drops
     *  applying the mode is put back and held all the same, as in the
     *  greeting - or the mute watch takes it for the user taking the call,
     *  and the caller hears the room. */
    private void holdMessageMute() {
        replayAt = effects.now();
        cancel(audioPoll);
        holdMute();
    }

    /** The mode asked for is up, and only Android's word on it is awaited
     *  (applied()): it comes, or APPLIED_WAIT_MS gives the asked one, so an
     *  audio wait does not end on it - the answer's or a cut's would hang up
     *  on a call whose mode came up late, which the asking alone greeted
     *  before 0.31. */
    private static boolean waitingForAndroid(int asked, int path) {
        return asked != Checks.PATH_NONE && path == Checks.PATH_NONE;
    }

    /** An answer that took nothing: undone as at a call's end - the mute
     *  above all - and back to waiting, as if never answered. No greeting
     *  started, so the app heard of no message. */
    private void nothingAnswered(String why) {
        callEnded();
        ringEndedAt = effects.now();
        effects.log("answer: " + why + " - nothing was answered");
    }

    /**
     * The call's end, confirmed. Everything this machine started is undone -
     * the mute above all - and what happened is returned for the recording,
     * or null if this machine had no part in the call.
     */
    @Nullable Outcome callEnded() {
        cancelTimers();
        Outcome outcome = null;
        if (answered) {
            effects.stopGreeting();
            if (mutedAt > 0 && !talked) {
                effects.setMuted(false);
            }
            outcome = new Outcome(this);
        }
        reset();
        state = State.IDLE;
        return outcome;
    }

    /** Whether this machine answered the call in progress - taken over
     *  since, or not. */
    boolean answeredThisCall() {
        return answered;
    }

    /** Whether a message is being taken: answered, and not taken over. What
     *  the recording of the call is, until then (Calls). */
    boolean takingMessage() {
        return state == State.ANSWERING || state == State.GREETING || state == State.MESSAGE;
    }

    /** A greeting was cut off and waits to play again (cut, pollMoved): the
     *  call moving, its greeting stopped - a test's reading taken now is of
     *  neither way (CallDecisions.greetingCheckApplies). */
    boolean cutUnderWay() {
        return state == State.GREETING && !playing;
    }

    /** Whether a diagnostics test call is under way: its ring armed, or the
     *  call answered - not a test ring that ended unanswered. */
    boolean testing() {
        return testCall && state != State.IDLE;
    }

    /**
     * A chunk of the call's audio, as it is recorded: [rms] of 16-bit samples,
     * both sides together - this phone's side is muted, so a sound is the
     * caller's. [chunkMs] of audio. Called on the encoder's thread, often; it
     * notes the first words, for the message's start, the last sound, for a
     * message with no limit to end on silence, and the sound after the beep,
     * which a test call reports.
     */
    // runSoundMs and soundAfterBeepMs += below are not atomic, and need not
    // be: only this thread adds to them, and reset() - on the call watch's
    // thread, at a ring or a call's end - zeroes them while this one is not
    // counting (level returns at once until the greeting has muted the
    // phone, and reset clears that). greetingDone sets the second, on that
    // thread too, before beepEndedAt: until it sees that one, this adds none.
    @SuppressWarnings("NonAtomicVolatileUpdate")
    void level(double rms, long chunkMs) {
        if (mutedAt == 0 || over || rms < SOUND_RMS) {
            return;
        }
        if (state == State.GREETING && effects.greetingLoud()) {
            // The greeting itself, heard in the recording on this phone's
            // own side: what the caller says over it counts in its pauses,
            // and after the beep.
            return;
        }
        long now = effects.now();
        if (now - mutedAt < SETTLE_MS) {
            return;
        }
        if (lastSoundAt == 0 || now - lastSoundAt > RUN_GAP_MS) {
            runStartAt = now;
            runSoundMs = 0;
        }
        runSoundMs += chunkMs;
        if (speechAt == 0 && runSoundMs >= SPEECH_MS) {
            speechAt = runStartAt;
        }
        lastSoundAt = now;
        if (firstSoundAt == 0) {
            firstSoundAt = now;
        }
        // Not the beep's own tail, still on its way through the output and
        // the capture as the player says it is done: on a phone whose
        // recording carries the greeting it would count as the caller's
        // sound (1.15's review). The settle the mute gets, for the same
        // reason.
        if (beepEndedAt > 0 && now - beepEndedAt >= SETTLE_MS) {
            soundAfterBeepMs += chunkMs;
        }
    }

    /** Arm a diagnostics test: the next incoming call, or the next call this
     *  phone places, within [windowMs], its greeting with the [wantsBeep] or
     *  without. */
    void armTest(boolean incoming, long windowMs, boolean wantsBeep) {
        testIncoming = incoming;
        testBeep = wantsBeep;
        testUntil = effects.now() + windowMs;
        effects.log("answer: test armed for the next " + (incoming ? "incoming" : "outgoing")
                + " call in " + windowMs / 1000 + " s");
    }

    private void reset() {
        ringAt = 0;
        ringWall = 0;
        endedBy = null;
        answeredAt = 0;
        mutedAt = 0;
        beepEndedAt = 0;
        firstSoundAt = 0;
        lastSoundAt = 0;
        heardAgainAt = 0;
        runStartAt = 0;
        runSoundMs = 0;
        speechAt = 0;
        recordingLost = false;
        recordingEverLost = false;
        soundAfterBeepMs = 0;
        hungUpLost = false;
        talked = false;
        talkedAt = 0;
        ending = false;
        unmutedSeen = false;
        answered = false;
        offHookSeen = false;
        over = false;
        overAt = 0;
        refused = false;
        greetingFailed = false;
        testCall = false;
        toneDone = false;
        greetingRestarts = 0;
        interruptedAt = 0;
        askedPath = PATH_UNKNOWN;
        movedWhileOver = false;
        mixerAskedAt = 0;
    }

    private void cancelTimers() {
        cancel(answerTimer);
        cancel(audioPoll);
        cancel(muteWatch);
        cancel(messageLimit);
        cancel(silenceWatch);
        cancel(listLook);
        answerTimer = audioPoll = muteWatch = messageLimit = silenceWatch = listLook = null;
    }

    private void cancel(@Nullable Object handle) {
        if (handle != null) {
            effects.cancel(handle);
        }
    }
}
