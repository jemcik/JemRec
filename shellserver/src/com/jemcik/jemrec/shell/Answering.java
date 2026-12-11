package com.jemcik.jemrec.shell;

import com.genymobile.scrcpy.audio.AudioConfig;
import com.genymobile.scrcpy.util.Ln;

import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.telecom.TelecomManager;

import java.io.FileOutputStream;

/**
 * The answering machine's place in the recorder: the machine itself, its
 * settings, the greeting's player, the level of each chunk it hears, the
 * microphone given back, and the hop to the main looper it lives on.
 */
final class Answering {

    private Answering() {
    }

    static volatile AnswerSettings answerSettings = AnswerSettings.OFF;
    /** The microphone can be muted from here (the audio context rebound).
     *  Without that, nothing is answered: the caller would hear the room. */
    static volatile boolean muteReady;
    /** Made by the call watch's start, on the main thread, after the port is
     *  open: read on the sessions' threads too. */
    static volatile @Nullable AnswerMachine answerMachine;

    static final GreetingPlayer greetingPlayer = new GreetingPlayer();
    /** The greetings played, counted on the main looper: what a greeting's
     *  player says, and its test's check, are that greeting's alone - never
     *  the one played again after it (AnswerEffects.playGreeting). */
    static int greetingSeq;

    /** This phone's own side of the recording - the uplink, left - is not
     *  silent in the chunk being looked at. Muted, it is silent unless the
     *  phone mixes the greeting into the recording: see AnswerEffects.greetingLoud. */
    static volatile boolean ownSideSounds;

    /** Every captured chunk of a phone call this process answered: a level
     *  for the message's start, and in a test, a look for the check tone on
     *  the uplink side (left). */
    // testToneRun++ below is not atomic, and need not be: only this thread
    // counts, and the TEST command zeroes it only while no test is running.
    @SuppressWarnings("NonAtomicVolatileUpdate")
    static void onChunk(short[] pcm, int frames, long atMs, String form) {
        long chunkMs = frames * 1000L / AudioConfig.SAMPLE_RATE;
        if (Calls.captureStartedAt == 0) {
            Calls.captureStartedAt = atMs - chunkMs;
        }
        AnswerMachine machine = answerMachine;
        if (machine == null || !machine.answeredThisCall()) {
            return;
        }
        double rms = Checks.rms(pcm, AudioConfig.CHANNELS, frames);
        // Before the level is looked at: AnswerEffects.greetingLoud asks it.
        ownSideSounds = Checks.channelRms(pcm, AudioConfig.CHANNELS, 0, frames) >= AnswerMachine.SOUND_RMS;
        machine.level(rms, chunkMs);
        if (machine.testing()) {
            AnswerTest.testForm = form;
            double share = Checks.toneShare(pcm, AudioConfig.CHANNELS, 0, frames, GreetingPlayer.CHECK_TONE_HZ,
                    AudioConfig.SAMPLE_RATE);
            if (share >= AnswerTest.TONE_MIN_SHARE && rms >= AnswerTest.TONE_MIN_RMS) {
                AnswerTest.testToneRun++;
                AnswerTest.testToneBest = Math.max(AnswerTest.testToneBest, AnswerTest.testToneRun);
            } else {
                AnswerTest.testToneRun = 0;
            }
        }
    }

    /** The recording of a call this process answered has stopped: the
     *  machine hangs up on a message it can no longer keep. */
    static void recordingStopped() {
        AnswerMachine machine = answerMachine;
        if (machine != null && machine.answeredThisCall()) {
            machine.recordingStopped();
        }
    }

    /** It reads again: forgotten (AnswerMachine.recordingBack). */
    static void recordingBack() {
        AnswerMachine machine = answerMachine;
        if (machine != null && machine.answeredThisCall()) {
            machine.recordingBack();
        }
    }

    /** A marker left mid-message - by this process's predecessor, dead: the
     *  microphone may still be muted. Give it back. False while a call is up
     *  and the mute is left for its end; true when this process has nothing
     *  more to wait for - given back, or the unmute threw (or there is no
     *  audio service) and the marker is kept for the next look (a recorder's
     *  start, a call's end) unless the custodian cleans up after an
     *  uninstall (Custodian.cleanUpAfterApp). */
    static boolean giveBackStaleMute() {
        if (!Paths.MUTE_MARKER.exists()) {
            return true;
        }
        if (Platform.callAudio == null) {
            Ln.w("answer: a mute left by a message, and no audio service to give it back; the marker kept");
            return true;
        }
        try {
            if (CallDecisions.callMode(Platform.callAudio.getMode())) {
                // A call is up: the message this mute was for, its caller
                // still on - muted, the room stays out - or a call of the
                // user's, muted by them. Not this process's to unmute: the
                // marker is looked at again as the audio mode leaves the call
                // (modeChanged), and at a phone call's end (Calls.endCall).
                Ln.i("answer: a mute left by a message, and a call up; the microphone stays until it ends");
                return false;
            }
        } catch (Throwable ignored) {
            // Cannot tell: as before, give it back.
        }
        try {
            Platform.callAudio.setMicrophoneMute(false);
        } catch (Throwable t) {
            // The marker stays: the framework this unmute went to may have
            // ended, and the next look - this recorder's call end, or the
            // fresh recorder's start - gives the mute back (review round 4).
            Ln.e("answer: could not unmute the microphone a previous run muted; the marker kept", t);
            return true;
        }
        Ln.w("answer: the microphone was left muted by a message; unmuted it");
        Paths.MUTE_MARKER.delete();
        return true;
    }

    /** The audio mode is [mode] - changed, or as read when the listener was
     *  registered (CallWatch, on the main looper): a mute kept for its
     *  call's end is looked at again once the mode has left the call and
     *  the call states have it over (CallDecisions.lookAtMuteAgain).
     *  Calls.endCall's look can come first, while Telecom still holds
     *  MODE_IN_CALL for its disconnect tone - 2 s on the Android 12 AVD,
     *  the end confirmed 50 ms before it let go, the mute kept (2026-12-08)
     *  - and another app's call, not recorded, has no end there at all:
     *  nothing looked again until the next start. The mode is the one
     *  signal every kind of call ends with. Where its listener could not be
     *  registered, those two looks are what remain. */
    static void modeChanged(int mode) {
        AnswerMachine machine = answerMachine;
        CallWatch watch = CallWatch.callWatch;
        if (CallDecisions.lookAtMuteAgain(mode, watch != null && watch.phoneCallUp(), cutStage,
                machine != null && machine.answeredThisCall())) {
            giveBackStaleMute();
        }
    }

    /** A message handed over by the recorder before this one, not settled
     *  yet: what a quit and debugging off wait out (CallDecisions.busy) -
     *  not Start fresh, which, refused, stops the recorder over ADB where
     *  the app has a session (RecorderLifecycle.endForReset). */
    static boolean cutSettling() {
        return CallDecisions.handsOver(cutStage);
    }

    /** Whether giveBackStaleMute would keep a mute now: its marker there, and
     *  the audio mode a call's. Quiet - what debugging off waits out before
     *  adbd goes (DebuggingOff). False where the mode cannot be read, as the
     *  give-back then goes ahead. */
    static boolean muteKeptForCall() {
        AudioManager audio = Platform.callAudio;
        if (audio == null || !Paths.MUTE_MARKER.exists()) {
            return false;
        }
        try {
            return CallDecisions.callMode(audio.getMode());
        } catch (Throwable t) {
            return false;
        }
    }

    /** Where a message the recorder before this one was taking as Android's
     *  framework ended under it (Launch.MESSAGE_CUT) stands: waiting for
     *  the call state that settles it, or its call being hung up. Set by
     *  Main before the call watch starts; moved on the main looper. */
    private static volatile CallDecisions.CutStage cutStage = CallDecisions.CutStage.NONE;
    /** When the call watch started settling a message handed over
     *  (cutMessageStart, uptime): its hang-up asks until past CUT_WAIT_MS
     *  from then (CallDecisions.hangUpTries). Main thread only. */
    private static long cutStartedAt;

    /** A message handed over to this recorder, or none (Main). */
    static void handedOver(boolean cut) {
        cutStage = cut ? CallDecisions.CutStage.WAITING : CallDecisions.CutStage.NONE;
    }

    /** Whether a recorder started now is to take the message over too:
     *  this one's not settled - its call state not told yet, or its call
     *  still being hung up (FrameworkWatch). */
    static boolean cutPending() {
        return CallDecisions.handsOver(cutStage);
    }

    /**
     * At the call watch's start, for a message handed over: the microphone
     * muted again at once - Android's audio restarted without the mute, and
     * Telecom adopts the radio's call unmuted - with the marker, so the
     * give-back at the call's end unmutes it (Calls.endCall); with an
     * emergency call up, given back instead (CallDecisions.Cut.EMERGENCY).
     * Settled by the call states told (callStateTold), or CUT_WAIT_MS from
     * now. False if none was handed over: the start's give-back is then the
     * usual one. On the main looper.
     */
    static boolean cutMessageStart(Handler handler) {
        if (cutStage != CallDecisions.CutStage.WAITING) {
            return false;
        }
        cutStartedAt = SystemClock.uptimeMillis();
        Ln.i("answer: the recorder before this one was taking a message as Android's framework ended; "
                + "settled by the call states told");
        if (settleCut(CallDecisions.Told.START) != CallDecisions.Cut.WAIT) {
            return true;
        }
        muteAgain();
        settleInTime(handler, "no call up within " + CallDecisions.CUT_WAIT_MS / 1000 + " s of the start");
        return true;
    }

    /** The cap posted, and where: main thread only. */
    private static @Nullable Runnable cap;
    private static @Nullable Handler capHandler;

    /** The cap: still waiting CUT_WAIT_MS from now, the message is settled
     *  as by no call state in time, [why] said. One at a time: a later one
     *  replaces the one before, so the line names the latest cause - the
     *  call watch failing just after the start's cap was posted said "no
     *  call up within 15 s of the start" (the review of round 5's fixes). */
    private static void settleInTime(Handler handler, String why) {
        Runnable before = cap;
        Handler beforeOn = capHandler;
        if (before != null && beforeOn != null) {
            beforeOn.removeCallbacks(before);
        }
        Runnable next = () -> {
            cap = null;
            capHandler = null;
            if (cutStage == CallDecisions.CutStage.WAITING) {
                Ln.w("answer: " + why + "; the message's mute handled as at any start");
                settleCut(CallDecisions.Told.NOTHING_IN_TIME);
            }
        };
        cap = next;
        capHandler = handler;
        handler.postDelayed(next, CallDecisions.CUT_WAIT_MS);
    }

    /** The call watch did not start (CallWatch.startCallWatcher): no call
     *  state will settle a message handed over, so the cap does, as at a
     *  start with no call up - not at once: a throw may be Android's
     *  framework ending again under the registration, and the message is
     *  then handed on to the recorder that follows (the review of round
     *  5). On the main thread, its looper prepared (Main). */
    static void callWatchDown() {
        if (cutStage == CallDecisions.CutStage.WAITING) {
            Ln.w("answer: no call watch to settle the message handed over; settled in "
                    + CallDecisions.CUT_WAIT_MS / 1000 + " s unless Android's framework ends again first");
            settleInTime(new Handler(Looper.getMainLooper()), "no call watch");
        }
    }

    /** A call state this recorder is told, once the call watch has taken it
     *  in (CallWatch): settles a message handed over. On the main looper. */
    static void callStateTold(CallDecisions.Told told) {
        if (cutStage == CallDecisions.CutStage.WAITING) {
            settleCut(told);
        }
    }

    private static CallDecisions.Cut settleCut(CallDecisions.Told told) {
        CallDecisions.Cut cut = CallDecisions.cut(cutStage, told, Platform.inEmergencyCall(Platform.telecom));
        cutStage = CallDecisions.after(cutStage, cut);
        if (cut == CallDecisions.Cut.HANG_UP) {
            Ln.i("answer: the message's call is up; muting again and hanging it up");
            muteAgain();
            hangUpCut(CallDecisions.hangUpTries(SystemClock.uptimeMillis() - cutStartedAt));
        } else if (cut == CallDecisions.Cut.GIVE_BACK) {
            Ln.i("answer: no call up as the message's; its mute handled as at any start");
            giveBackSettled();
        } else if (cut == CallDecisions.Cut.EMERGENCY) {
            Ln.w("answer: an emergency call is up; nothing muted or hung up, the microphone given back");
            giveBackNow();
        } else if (cut == CallDecisions.Cut.WAIT && told == CallDecisions.Told.IDLE) {
            Ln.i("answer: told idle - before Android has said, or the call dropped; the mute kept until "
                    + "a call state says which");
        }
        return cut;
    }

    /** The microphone muted, the marker first (as AnswerEffects.setMuted),
     *  saying what it was before. */
    private static void muteAgain() {
        AudioManager audio = Platform.callAudio;
        if (!muteReady || audio == null) {
            Ln.w("answer: the microphone cannot be muted from here");
            return;
        }
        try {
            new FileOutputStream(Paths.MUTE_MARKER).close();
        } catch (Throwable t) {
            Ln.e("answer: could not leave the mute marker", t);
        }
        try {
            boolean before = audio.isMicrophoneMute();
            audio.setMicrophoneMute(true);
            Ln.i("answer: the microphone muted again (found " + (before ? "muted" : "unmuted") + ") -> "
                    + audio.isMicrophoneMute());
        } catch (Throwable t) {
            Ln.e("answer: could not mute the microphone for the message's call", t);
        }
    }

    /** The microphone unmuted with a call up, for an emergency call or one of
     *  the user's own: as giveBackStaleMute, which keeps the mute while a
     *  call is up, does not. The marker kept if the unmute throws. */
    private static void giveBackNow() {
        AudioManager audio = Platform.callAudio;
        if (audio == null) {
            return;
        }
        try {
            audio.setMicrophoneMute(false);
        } catch (Throwable t) {
            Ln.e("answer: could not unmute the microphone with a call up; the marker kept", t);
            return;
        }
        Paths.MUTE_MARKER.delete();
    }

    /** The mute of a message settled with no phone call up by the call
     *  states: as at any start (giveBackStaleMute), but where that keeps it
     *  - the audio mode a call's - given back all the same if Telecom's list
     *  has a call of the user's own. The mode is a call's from the moment
     *  one is being placed, and off-hook is told only as it dials, 0.7 s
     *  later on the Android 12 AVD and 5.8 s on the 16 (2026-12-10), so one
     *  placed near CUT_WAIT_MS was muted to its end; an app's call is never
     *  a phone call by the call states (1.17's review, round 1). */
    private static void giveBackSettled() {
        Handler handler = Platform.mainHandler;
        if (giveBackStaleMute() || handler == null) {
            return;
        }
        Platform.readUsersCall(usersCall -> handler.post(() -> {
            if (Boolean.TRUE.equals(usersCall)) {
                Ln.w("answer: the call up is the user's own; the microphone given back");
                giveBackNow();
            }
        }));
    }

    /** Telecom's endCall, again every CUT_HANG_UP_EVERY_MS while it finds
     *  no call to end - Telecom adopting the radio's call - [tries] times,
     *  and only while a call is up, none of them an emergency call, no call
     *  has rung during it (CallDecisions.beforeAsk), and Telecom's list has
     *  none of the user's own in the way (CallDecisions.withList). Telecom
     *  ends its foreground call (TelecomServiceImpl.endCallInternal), an
     *  active one ahead of one ringing (CallAudioManager), but a call that
     *  rang may be the one up by now. Done - hung up, over, an emergency
     *  call, a ring, a call of the user's, or none found in time - the
     *  message is settled, and no longer handed on. */
    private static void hangUpCut(int tries) {
        CallDecisions.HangUp step = beforeAsk();
        if (step != CallDecisions.HangUp.ASK) {
            hangUpStep(step);
            return;
        }
        long began = SystemClock.uptimeMillis();
        Handler handler = Platform.mainHandler;
        if (handler == null) {
            // Never: the call watch sets it before a message is settled.
            askToHangUp(tries, began, null);
            return;
        }
        Platform.readUsersCall(usersCall -> handler.post(() -> askToHangUp(tries, began, usersCall)));
    }

    private static CallDecisions.HangUp beforeAsk() {
        CallWatch watch = CallWatch.callWatch;
        return CallDecisions.beforeAsk(watch == null || watch.phoneCallUp(),
                Platform.inEmergencyCall(Platform.telecom), watch != null && watch.phoneCallRang());
    }

    /** hangUpCut's ask, Telecom's list read from [began] (uptime): the call
     *  states looked at again, as the read took its time on another thread. */
    @SuppressWarnings("deprecation")
    private static void askToHangUp(int tries, long began, @Nullable Boolean usersCall) {
        CallDecisions.HangUp step = CallDecisions.withList(beforeAsk(), usersCall);
        if (step == CallDecisions.HangUp.UNSURE) {
            Ln.w("answer: Telecom's list of calls could not be read; not asked to hang up, as the call it "
                    + "ended might be the user's own");
        }
        if (!step.settles()) {
            TelecomManager telecom = Platform.telecom;
            boolean ended = false;
            try {
                ended = step.asks() && telecom != null && telecom.endCall();
            } catch (Throwable t) {
                Ln.e("answer: endCall failed for the message's call", t);
            }
            long readMs = SystemClock.uptimeMillis() - began;
            Handler handler = Platform.mainHandler;
            int left = handler == null ? 1 : CallDecisions.triesAfterRead(tries, readMs);
            step = CallDecisions.afterAsk(ended, left);
            if (step == CallDecisions.HangUp.AGAIN && handler != null) {
                handler.postDelayed(() -> hangUpCut(left - 1), CallDecisions.nextAskMs(readMs));
            }
        }
        hangUpStep(step);
    }

    private static void hangUpStep(CallDecisions.HangUp step) {
        if (step.settles()) {
            cutStage = CallDecisions.CutStage.NONE;
        }
        switch (step) {
            case OVER:
                Ln.i("answer: the message's call ended before Telecom could hang it up");
                // Its end may have come, and the mode left the call, while
                // this was still asking - looked at by neither then.
                giveBackSettled();
                break;
            case EMERGENCY:
                Ln.w("answer: an emergency call is up; nothing hung up, the microphone given back");
                giveBackNow();
                break;
            case USERS:
                Ln.w("answer: a call of the user's own is in front; nothing hung up, the microphone given back");
                giveBackNow();
                break;
            case RANG:
                Ln.w("answer: a call rang during the message's; nothing hung up, the mute stays until the call ends");
                break;
            case ENDED:
                Ln.i("answer: the message's call hung up");
                break;
            case NOT_FOUND:
                Ln.w("answer: Telecom found no call to hang up, or its list could not be read; the microphone "
                        + "stays muted until the call ends");
                break;
            case UNSURE:
            case ASK:
            case AGAIN:
            default:
                break;
        }
    }

    /** Run [task] on the main looper, where the answering machine lives, and
     *  wait for it (Hop). */
    static @Nullable <T> T onMain(java.util.concurrent.Callable<T> task) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return task.call();
        }
        Handler handler = Platform.mainHandler;
        if (handler == null) {
            throw new IllegalStateException("the call watch is not up, so no answering machine");
        }
        return Hop.call(handler::post, task, Hop.WAIT_MS, true);
    }

    /** As [onMain], for a caller no app waits on - the custodian's hang-up
     *  of a message after an uninstall: waited for two seconds, and run when
     *  the looper comes to it if that is later, not called off. */
    static @Nullable <T> T onMainEventually(java.util.concurrent.Callable<T> task) throws Exception {
        Handler handler = Platform.mainHandler;
        if (handler == null) {
            throw new IllegalStateException("the call watch is not up, so no answering machine");
        }
        return Hop.call(handler::post, task, Hop.EVENTUALLY_WAIT_MS, false);
    }
}
