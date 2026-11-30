package com.jemcik.jemrec.shell;

/**
 * The phone's call state, as telephony reports it, made into the start and
 * end of each call and which way it went. Plain Java, nothing of Android, so
 * it can be tested (shellserver/tests: CallStatesTest); CallWatch feeds
 * it the events and does what it says through {@link Effects}.
 *
 * AN IDLE IS A CLAIM, NOT A FACT.
 *
 * Ending a recording is destructive - the app closes the socket, the encoder
 * dies of ECONNRESET mid-frame, and whatever was left of the call is gone - so
 * it must not be done on one unconfirmed signal.
 *
 * Measured on this phone: a twenty-second outgoing call recorded six seconds.
 * The daemon's own log shows off-hook, the client connecting on VOICE_CALL,
 * and then "idle" arriving while the call was still up, followed immediately
 * by the encoder's ECONNRESET. The call was not over; the state said it was.
 *
 * So an idle before any off-hook ends nothing - that one is just the current
 * state being handed over at registration, which used to fire a CALL_ENDED
 * at every daemon start (as the first state, with a phone call in Telecom
 * and the audio in a call, it is a call on the other SIM, joined: idle()).
 * And a real idle is confirmed against the AUDIO MODE rather than the call
 * state - see {@link #endCheck}.
 *
 * NOT EVERY CALL THE STATE REPORTS IS A PHONE CALL.
 *
 * An app can put its calls through Telecom, Android's call service, and the
 * call state then rings and goes off-hook for them as for a phone call.
 * Google Meet does (its own "self-managed" account; so do Gmail and Slack):
 * on an Honor, Android 17, 2026-10-26, every Meet call and a meeting was taken
 * for a phone call and recorded as one, with no switch for it. And when the
 * other person declined a Meet call and phoned back at once, their call rang
 * before the state ever went idle - so the declined Meet call and their phone
 * call were one recording, and their side of the phone call was not in it.
 * Telecom knows which calls are the phone's own ("managed"), so a ring or an
 * off-hook while it holds a call, and none of them the phone's, is another
 * app's call (appsCall): left to the messenger watch (Voip), which records it
 * only if the user switched that app on.
 */
final class CallStates {

    /** What the call states do to the world. */
    interface Effects {
        /** A call went off-hook: record it (or ask), as [incoming] or not.
         *  [joined]: it was up already when this recorder began to watch -
         *  its first state was off-hook, a ring over a call already up (call
         *  waiting), or an idle with a phone call in Telecom and the audio in
         *  a call (the other SIM) - so which way it went is not known (no
         *  ring of its own was there to see), and the recording starts
         *  mid-call. */
        void callStarted(boolean incoming, boolean joined);

        /** The call is over. */
        void callEnded();

        /** Run {@link #endCheck} once, [delayMs] from now. */
        void scheduleEndCheck(long delayMs);

        /** The scheduled end check is not to run. */
        void cancelEndCheck();

        /** Whether telecom still holds a call's audio mode. */
        boolean audioInCall();

        /** Whether the audio mode is back to normal (MODE_NORMAL): no call's
         *  mode, nor a ring's or a screening's. */
        boolean audioNormal();

        /** Whether Telecom holds a phone call - the phone's own, not an
         *  app's (TelecomManager.isInManagedCall); null when it cannot be
         *  asked, which counts as yes, as everything did before. */
        @Nullable Boolean phoneCallInTelecom();

        /** Whether Telecom holds any call, an app's through it included
         *  (TelecomManager.isInCall); null when it cannot be asked. */
        @Nullable Boolean callInTelecom();

        /** An idle came, and the call is still up after it: whatever else
         *  took that idle for the end can think again. */
        void callGoesOn();

        void log(String message);
    }

    /** How long after an idle the end is checked, and checked again: long
     *  enough to outlast a momentary idle, short enough not to leave a
     *  finished call recording into silence. */
    static final long END_CHECK_MS = 2000L;

    private final Effects effects;
    /** The call starting now rang first: it is incoming. */
    private boolean sawRinging;
    /** Any state told yet. Android tells the default SIM's state as the
     *  watch registers (TelephonyRegistry's notifyNow, per phoneId):
     *  off-hook first is a call this recorder joined - one started again
     *  mid-call (RecorderWatch's revive, review round 10); a call on the
     *  other SIM is read from Telecom and the audio mode instead (idle). */
    private boolean told;
    /** The first state told was a ring over a call already up - call
     *  waiting (CALL_STATE_RINGING is "ringing or waiting", TelephonyManager):
     *  the next off-hook is still the call this recorder joined, its way
     *  unknown (review round 11). */
    private boolean joinedPending;
    private boolean inCall;
    private boolean endCheckPending;
    /** The end check pending is the normal mode's, standing in for an idle
     *  where Telecom cannot be asked (audioModeChanged): confirmed by the
     *  mode still normal, not by "no call's mode" - a ring's or a call
     *  screening's mode would pass that, and a live call can be in either.
     *  A flag, not the idle's own check, because a real idle's must stay as
     *  it is: a waiting call's ring after a hang-up IS that call's end. */
    private boolean normalModeEnd;
    /** Another app's call through Telecom rang, and has not gone off-hook. */
    private boolean appRang;
    /** Which way the app's call that is up went: whether it rang first. Null
     *  with none up since the last idle. */
    private @Nullable Boolean appCallIncoming;

    CallStates(Effects effects) {
        this.effects = effects;
    }

    /** What Telecom held at one look (telecomLook): a phone call; another
     *  app's call alone; no call; or not known - a look Telecom would not
     *  answer, which counts as a phone call, as everything did before
     *  Telecom was asked. */
    static final int TELECOM_UNKNOWN = 0;
    static final int TELECOM_PHONE = 1;
    static final int TELECOM_APP = 2;
    static final int TELECOM_NONE = 3;

    /** One look at Telecom: [phoneCall] its isInManagedCall, [anyCall] its
     *  isInCall, each null if it would not say. */
    static int telecomLook(@Nullable Boolean phoneCall, @Nullable Boolean anyCall) {
        if (phoneCall == null || phoneCall) {
            return phoneCall == null ? TELECOM_UNKNOWN : TELECOM_PHONE;
        }
        return anyCall == null ? TELECOM_UNKNOWN : anyCall ? TELECOM_APP : TELECOM_NONE;
    }

    /** Whether a ring is another app's call (appsCall). One that is, rang. */
    boolean appsRinging(int telecomAtArrival) {
        if (!appsCall("ringing", telecomAtArrival)) {
            return false;
        }
        appRang = true;
        return true;
    }

    /** Whether an off-hook is another app's call (appsCall), and if it is,
     *  which way it went: incoming if Telecom rang for it first. */
    boolean appsOffHook(int telecomAtArrival) {
        if (!appsCall("off-hook", telecomAtArrival)) {
            return false;
        }
        appCallIncoming = appRang;
        appRang = false;
        return true;
    }

    /**
     * Which way the app's call that is up went - for Google Meet, which the
     * app's own notifications cannot say: its ring names the caller by one
     * name and its in-call notification by another (the Honor, 2026-10-26),
     * and an incoming call read as a missed ring and a call placed to someone
     * else. Null for none, and for an app's call that began during a phone
     * call: the state, off-hook already, said nothing of it. Incoming, too,
     * while an app's ring is up and its off-hook not yet heard: the
     * messenger watch could find the call answered - the audio mode, the app
     * playing and capturing - before telephony's off-hook reaches this
     * thread, the two coming from different system services (read in the
     * code, not seen: on the Honor, 2026-10-26, the off-hook came first in
     * every Meet call), and a call it finds while the app's ring is up is
     * that ring, answered.
     */
    @Nullable Boolean appCallIncoming() {
        if (appCallIncoming != null) {
            return appCallIncoming;
        }
        return appRang ? Boolean.TRUE : null;
    }

    /**
     * Whether the call the state speaks of now - [event], "ringing" or
     * "off-hook" - is another app's, not a phone call: Telecom showed an
     * app's call, and no phone call, as the state arrived [telecomAtArrival]
     * (CallWatch's Arrivals) or now. Asked before the event goes anywhere,
     * the answering machine included. Said once each time, in the log, as
     * nothing else will.
     *
     * One look alone misreads a phone call, and "no phone call" alone too.
     * Now alone: a state handled late, after its call ended - an answered call
     * taken for an app's (the Android 13 AVD, 2026-11-30). At arrival alone, or
     * by no phone call: a ring told before Telecom has added its call (the same
     * AVD, 5 ms before). So a phone call seen at either look is the phone's,
     * and an app's call needs Telecom to hold one (review round 1 of 1.13.3).
     * A look Telecom would not answer counts as a phone call, as everything
     * did before it was asked: a phone call taken for an app's goes
     * unrecorded.
     */
    private boolean appsCall(String event, int telecomAtArrival) {
        // Any call first, as at arrival (CallWatch): a phone call added between
        // the two asks reads as the phone's.
        Boolean anyCall = effects.callInTelecom();
        int now = telecomLook(effects.phoneCallInTelecom(), anyCall);
        if (telecomAtArrival == TELECOM_PHONE || now == TELECOM_PHONE
                || telecomAtArrival == TELECOM_UNKNOWN || now == TELECOM_UNKNOWN) {
            if (telecomAtArrival == TELECOM_PHONE && (now == TELECOM_NONE || now == TELECOM_APP)) {
                // Worded, as below, so that the checks' counts never take it
                // for a state of its own.
                effects.log("callwatch: Telecom held a phone call as this " + event
                        + " came, and none now: the phone call's, ended since");
            }
            return false;
        }
        if (telecomAtArrival != TELECOM_APP && now != TELECOM_APP) {
            if (telecomAtArrival == TELECOM_NONE && now == TELECOM_NONE) {
                effects.log("callwatch: no call in Telecom as this " + event
                        + " came, nor now: taken for the phone call's");
            }
            return false;
        }
        // Worded so that tools/emulator_checks.py, counting "callwatch:
        // ringing" and "off-hook (", never takes it for a phone call's.
        effects.log("callwatch: another app's call through Telecom is " + event + " - not a phone call");
        return true;
    }

    void ringing() {
        // Telecom must answer, as for idle(): one that cannot be asked takes
        // the ring for a call of its own, as before round 11 (review round
        // 12). It counts the ringing call itself (isInManagedCall: dialing,
        // ringing, active or holding), so the audio mode is what says a call
        // was up already.
        if (!told && effects.audioInCall() && Boolean.TRUE.equals(effects.phoneCallInTelecom())) {
            joinedPending = true;
        }
        told = true;
        sawRinging = true;
        effects.log("callwatch: ringing");
    }

    void offHook() {
        cancelEndCheck();
        boolean joined = !told || joinedPending;
        told = true;
        joinedPending = false;
        inCall = true;
        if (joined) {
            // Whole, as the release check waits for it (LogLinesTest).
            effects.log("callwatch: off-hook (joined mid-call)");
        } else {
            effects.log("callwatch: off-hook (" + (sawRinging ? "incoming" : "outgoing") + ")");
        }
        effects.callStarted(sawRinging, joined);
    }

    void idle() {
        // A real idle's end check is confirmed as every idle's is.
        normalModeEnd = false;
        // Idle as the first state told, with a phone call in Telecom and the
        // audio in a call: a call on the other SIM - the state told at
        // registration is the default SIM's own (AOSP TelephonyRegistry,
        // notifyNow per phoneId), and Telecom's for the other is stored
        // nowhere a new listener is told. Joined, or the rest of that call
        // went unrecorded while the watch said it recorded (review round 11;
        // read from AOSP, not produced - no dual-SIM phone measured).
        if (!told && !inCall && effects.audioInCall() && Boolean.TRUE.equals(effects.phoneCallInTelecom())) {
            told = true;
            inCall = true;
            effects.log("callwatch: off-hook (joined mid-call)");
            effects.callStarted(false, true);
            return;
        }
        told = true;
        // The call joined at a ring is over, and the ring with it: the next
        // off-hook is a call of its own. Kept, it made a call hours later
        // "joined" (review round 12).
        joinedPending = false;
        // Nothing is up, an app's call included: its ring and its way go.
        appRang = false;
        appCallIncoming = null;
        if (!inCall) {
            if (sawRinging) {
                // It rang and was never answered - missed, or declined.
                // Forget the ring, or the next OUTGOING call is labelled
                // incoming: the flag only ever cleared when a call ended.
                sawRinging = false;
                effects.log("callwatch: ringing ended without a call");
            } else {
                effects.log("callwatch: idle before any call, ignoring");
            }
            return;
        }
        // The ring was this call's, and this is its end: forget it now, not
        // when the end is confirmed. The next call can ring inside those two
        // seconds - and the confirmation then cleared ITS ring, and an
        // incoming call was recorded as outgoing (emulator, 2026-10-21: the
        // saver then took the call before for it).
        sawRinging = false;
        cancelEndCheck();
        endCheckPending = true;
        effects.scheduleEndCheck(END_CHECK_MS);
    }

    /**
     * CONFIRM THE END AGAINST THE AUDIO MODE, AND POLL - DO NOT TRUST ONE
     * IDLE.
     *
     * Measured on this phone: with some dialers (Google Phone here) telephony
     * CALL_STATE goes IDLE partway through a live call and STAYS idle - a 37s
     * call reported idle at 11s, a 30s call at 6s - so a single re-read of
     * getCallState() confirms an end that has not happened, and because the
     * state never leaves idle there is no later edge to correct it. The
     * recording was cut ~25s short, twice.
     *
     * Telecom, though, holds the audio mode at MODE_IN_CALL for the real
     * length of the call: its dumpsys setMode history lines up to the second
     * with the true spans. So the audio mode is the signal to trust, and
     * because telephony gives no second idle edge it is POLLED here rather
     * than checked once - re-armed until telecom actually leaves in-call, then
     * ended. A momentary idle with the audio still in-call simply keeps the
     * recording running, which is the whole point.
     */
    void endCheck() {
        if (!endCheckPending) {
            return;
        }
        endCheckPending = false;
        if (normalModeEnd) {
            normalModeEnd = false;
            if (!effects.audioNormal()) {
                // The mode moved on from normal: no end. A later return to
                // normal stands in again (audioModeChanged).
                effects.callGoesOn();
                return;
            }
            inCall = false;
            effects.log("callwatch: end confirmed (the audio mode stayed normal; Telecom cannot be asked)");
            effects.callEnded();
            return;
        }
        // The audio mode is also a messenger's, or Meet's: a phone call hung up
        // while one of those goes on leaves the mode in a call. Telecom saying
        // it holds no phone call any more is the end, whatever the mode.
        boolean audioUp = effects.audioInCall();
        if (audioUp && !Boolean.FALSE.equals(effects.phoneCallInTelecom())) {
            // Still up. Telephony won't tell us again; keep watching the
            // audio mode, which will.
            endCheckPending = true;
            effects.scheduleEndCheck(END_CHECK_MS);
            effects.callGoesOn();
            return;
        }
        inCall = false;
        // Which of the two, said: the audio mode's own line has just called
        // the call still up.
        effects.log(audioUp
                ? "callwatch: end confirmed (no phone call left in Telecom; the audio mode is another app's call)"
                : "callwatch: end confirmed (audio mode left in-call)");
        effects.callEnded();
    }

    /**
     * The audio mode changed. A phone call hung up while another app's call
     * goes on - Meet's, taken while the phone call was up - never gets an
     * idle: the state stays off-hook for the app's call, and the phone call's
     * recording would run on into it. So a change of mode with no phone call
     * left in Telecom stands in for that idle, confirmed as any idle is.
     */
    void audioModeChanged() {
        // The call joined at a ring hung up while the ring goes on - the
        // state stays ringing, so no idle says it. AOSP's
        // CallAudioModeStateMachine leaves the call's mode for the ring's
        // (RingingFocusState, MODE_RINGTONE) with no call left active: the
        // ring is a call of its own, and its answer is not the joined call
        // (review round 12; read from AOSP, not produced).
        if (joinedPending && !inCall && !effects.audioInCall()) {
            joinedPending = false;
            effects.log("callwatch: the call up at the ring is over; the ringing call is one of its own");
        }
        if (!inCall || endCheckPending) {
            return;
        }
        Boolean telecom = effects.phoneCallInTelecom();
        if (Boolean.FALSE.equals(telecom)) {
            effects.log("callwatch: no phone call left in Telecom, though the state is still off-hook");
            idle();
        } else if (telecom == null && effects.audioNormal()) {
            // Where Telecom cannot be asked, an idle that never came had
            // nothing else to end the call: it stayed up for good, and with it
            // every self-test refused, a quit and debugging off waited, and
            // the app left the call's saving for after it (1.13's review,
            // traced 2026-11-29; not seen). The mode back to normal - the
            // mode a phone returns to once its call is over, not a ring's or
            // a call screening's, which a live call can pass through -
            // stands in for that idle, confirmed by the end check as any idle
            // is: a mode back in the call by then keeps it.
            effects.log("callwatch: the audio mode is back to normal, and Telecom cannot be asked; checking the end");
            idle();
            normalModeEnd = true;
        }
    }

    /** A phone call is up: off-hook, its end not yet confirmed. */
    boolean inCall() {
        return inCall;
    }

    /** The call that is up rang first: it is incoming. */
    boolean rang() {
        return sawRinging;
    }

    private void cancelEndCheck() {
        if (endCheckPending) {
            endCheckPending = false;
            effects.cancelEndCheck();
        }
    }
}
