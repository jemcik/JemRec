package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/**
 * The daemon's call states: what a run of telephony's events means - which
 * calls started, which way they went, and when they ended.
 */
public class CallStatesTest {

    /** Notes what the states did; the end check runs when a test says. */
    private static final class World implements CallStates.Effects {
        final List<String> did = new ArrayList<>();
        boolean audioInCall;
        boolean checkScheduled;

        /** Each start's joined flag, in order. */
        final List<Boolean> joined = new ArrayList<>();

        @Override
        public void callStarted(boolean incoming, boolean joined) {
            did.add(incoming ? "start in" : "start out");
            this.joined.add(joined);
        }

        @Override
        public void callEnded() {
            did.add("end");
        }

        /** End checks scheduled and not yet cancelled: never more than one,
         *  or a stale one would end the next call. */
        int checksPending;

        @Override
        public void scheduleEndCheck(long delayMs) {
            assertEquals(CallStates.END_CHECK_MS, delayMs);
            checkScheduled = true;
            checksPending++;
        }

        @Override
        public void cancelEndCheck() {
            checkScheduled = false;
            if (checksPending > 0) {
                checksPending--;
            }
        }

        @Override
        public boolean audioInCall() {
            return audioInCall;
        }

        /** The mode, when not a call's: normal unless a test says it is a
         *  ring's or a screening's. */
        boolean audioScreeningOrRing;

        @Override
        public boolean audioNormal() {
            return !audioInCall && !audioScreeningOrRing;
        }

        /** Telecom's answer to "is a phone call up?": null, it cannot be
         *  asked - as everything behaved before it was asked. */
        Boolean phoneCallInTelecom;
        /** And to "is any call up?" (isInCall): an app's call through it
         *  counts. Unset, a call is up wherever Telecom can be asked - a
         *  phone call, or with none, an app's (as the tests written before
         *  it was asked mean by "no phone call"); noCall() says none. */
        Boolean callInTelecom;

        /** Telecom's asks, in order. */
        final List<String> asked = new ArrayList<>();

        @Override
        public Boolean phoneCallInTelecom() {
            asked.add("phone");
            return phoneCallInTelecom;
        }

        @Override
        public Boolean callInTelecom() {
            asked.add("any");
            return callInTelecom != null ? callInTelecom : phoneCallInTelecom == null ? null : Boolean.TRUE;
        }

        @Override
        public void callGoesOn() {
            did.add("goes on");
        }

        @Override
        public void log(String message) {
        }
    }

    private final World world = new World();
    private final CallStates states = new CallStates(world);

    /** The scheduled end check comes due. */
    private void checkDue() {
        assertTrue("no end check was scheduled", world.checkScheduled);
        world.checkScheduled = false;
        states.endCheck();
    }

    private static final int PHONE = CallStates.TELECOM_PHONE;
    private static final int APP = CallStates.TELECOM_APP;
    private static final int NONE = CallStates.TELECOM_NONE;
    private static final int UNKNOWN = CallStates.TELECOM_UNKNOWN;

    /** Telecom now, as a look (CallStates.telecomLook). */
    private int lookNow() {
        return CallStates.telecomLook(world.phoneCallInTelecom, world.callInTelecom());
    }

    /** A ring, as CallWatch hands it on: not if it is another app's. Handled
     *  as it arrived: Telecom the same at both looks. */
    private void ring() {
        ring(lookNow());
    }

    /** A ring that arrived while Telecom held [atArrival] (CallStates.TELECOM_*). */
    private void ring(int atArrival) {
        if (!states.appsRinging(atArrival)) {
            states.ringing();
        }
    }

    /** An off-hook, the same way. */
    private void pickUp() {
        pickUp(lookNow());
    }

    private void pickUp(int atArrival) {
        if (!states.appsOffHook(atArrival)) {
            states.offHook();
        }
    }

    /** An app's call through Telecom (Meet), and no phone call. */
    private void appCallOnly() {
        world.phoneCallInTelecom = false;
        world.callInTelecom = true;
    }

    /** No call at all in Telecom. */
    private void noCall() {
        world.phoneCallInTelecom = false;
        world.callInTelecom = false;
    }

    private void assertDid(String... what) {
        assertEquals(Arrays.asList(what), world.did);
    }

    @Test
    public void anIncomingCall() {
        states.ringing();
        states.offHook();
        states.idle();
        checkDue();
        assertDid("start in", "end");
    }

    @Test
    public void anOutgoingCall() {
        states.offHook();
        states.idle();
        checkDue();
        assertDid("start out", "end");
    }

    @Test
    public void aMissedCallLeavesNoRingForTheNextOutgoingOne() {
        states.ringing();
        states.idle();
        assertFalse(world.checkScheduled);
        states.offHook();
        assertDid("start out");
    }

    /** Android tells the state there is as the watch registers: idle, then
     *  a call's off-hook, is a call seen from its start (review round 10). */
    @Test
    public void aCallAfterTheRegistrationsIdleIsNotJoined() {
        states.idle();
        states.offHook();
        assertDid("start out");
        assertEquals(List.of(false), world.joined);
    }

    /** Off-hook as the first state told: a recorder started mid-call - the
     *  watch's revive - joined the call, its way not known. A ring first
     *  is a call seen ringing. */
    @Test
    public void offHookAsTheFirstStateIsACallJoined() {
        states.offHook();
        assertEquals(List.of(true), world.joined);
        states.idle();
        checkDue();
        states.ringing();
        states.offHook();
        assertEquals("the next call, seen ringing", List.of(true, false), world.joined);
    }

    /** A ring as the first state, no call up: a call seen ringing, not
     *  joined (review round 11: no test held it). */
    @Test
    public void aRingFirstWithNoCallUpIsNotJoined() {
        states.ringing();
        states.offHook();
        assertDid("start in");
        assertEquals(List.of(false), world.joined);
    }

    /** A ring as the first state over a call already up - call waiting:
     *  the next off-hook is still the call this recorder joined (review
     *  round 11). */
    @Test
    public void aRingFirstOverACallUpIsStillJoined() {
        world.audioInCall = true;
        world.phoneCallInTelecom = true;
        states.ringing();
        states.offHook();
        assertEquals(List.of(true), world.joined);
    }

    /** A change of mode that stays in a call - a hold, Samsung's Wi-Fi
     *  Calling between its modes - is no end of the call up: the next
     *  off-hook is still joined (review round 13: no test held it). */
    @Test
    public void aModeChangeStillInACallKeepsTheRingJoined() {
        world.audioInCall = true;
        world.phoneCallInTelecom = true;
        states.ringing();
        states.audioModeChanged();
        states.offHook();
        assertEquals(List.of(true), world.joined);
    }

    /** Telecom that cannot be asked takes the ring for a call of its own,
     *  as idle() does (review round 12). */
    @Test
    public void aRingFirstWithTelecomUnsureIsNotJoined() {
        world.audioInCall = true;
        states.ringing();
        states.offHook();
        assertEquals(List.of(false), world.joined);
    }

    /** The waiting call never answered, and nothing up after it: the next
     *  call, hours later, is a call of its own - kept, it was "joined"
     *  (review round 12). */
    @Test
    public void aRingFirstOverACallThenIdleLeavesTheNextCallItsOwn() {
        world.audioInCall = true;
        world.phoneCallInTelecom = true;
        states.ringing();
        world.audioInCall = false;
        states.idle();
        states.offHook();
        assertDid("start out");
        assertEquals(List.of(false), world.joined);
    }

    /** The call up at the ring hangs up while it still rings - the state
     *  stays ringing, the mode leaves the call - and the ring is answered:
     *  a call of its own, incoming (review round 12; AOSP's
     *  CallAudioModeStateMachine, read, not produced). */
    @Test
    public void theCallUpAtTheRingEndingFirstLeavesTheRingItsOwn() {
        world.audioInCall = true;
        world.phoneCallInTelecom = true;
        states.ringing();
        world.audioInCall = false;
        states.audioModeChanged();
        world.audioInCall = true;
        states.offHook();
        assertDid("start in");
        assertEquals(List.of(false), world.joined);
    }

    /** Idle as the first state, but Telecom holds a phone call and the
     *  audio is in a call: a call on the other SIM, joined (review round
     *  11; read from AOSP). Idle with Telecom unsure is no call. */
    @Test
    public void anIdleFirstWithAPhoneCallInTelecomIsJoined() {
        world.audioInCall = true;
        world.phoneCallInTelecom = true;
        states.idle();
        assertEquals(List.of(true), world.joined);
    }

    @Test
    public void anIdleFirstWithTelecomUnsureIsNoCall() {
        world.audioInCall = true;
        states.idle();
        assertEquals(List.of(), world.joined);
    }

    @Test
    public void anIdleBeforeAnyCallIsIgnored() {
        // The state handed over at registration.
        states.idle();
        assertFalse(world.checkScheduled);
        assertDid();
    }

    @Test
    public void anIdleWhileTheAudioIsStillInACallIsNotTheEnd() {
        // Google Phone: idle mid-call, and it stays idle.
        states.offHook();
        states.idle();
        world.audioInCall = true;
        checkDue();
        assertDid("start out", "goes on");
        world.audioInCall = false;
        checkDue();
        assertDid("start out", "goes on", "end");
    }

    @Test
    public void offHookBeforeTheEndCheckIsTheSameCallGoingOn() {
        states.offHook();
        states.idle();
        states.offHook();
        assertFalse("the end check should be off", world.checkScheduled);
        // An end check already on its way when it was taken back does nothing.
        states.endCheck();
        assertFalse(world.did.contains("end"));
    }

    @Test
    public void whatIsUpCanBeAsked() {
        // Calls asks, when a messenger call gives way to a phone call.
        assertFalse(states.inCall());
        states.ringing();
        states.offHook();
        assertTrue(states.inCall());
        assertTrue(states.rang());
        states.idle();
        checkDue();
        assertFalse(states.inCall());
    }

    @Test
    public void aCallRingingInsideTheEndCheckIsIncoming() {
        // Measured on the emulator, 2026-10-21: an outgoing call ended, the
        // next call rang inside the two-second end check, and the check's
        // end then forgot that ring - the incoming call was recorded as
        // outgoing, and the saver took the call before for it.
        states.offHook();
        states.idle();
        states.ringing();
        checkDue();
        states.offHook();
        assertDid("start out", "end", "start in");
    }

    @Test
    public void aSecondIdleReplacesTheEndCheckRatherThanAddingOne() {
        states.offHook();
        states.idle();
        states.idle();
        assertEquals(1, world.checksPending);
    }

    @Test
    public void anOutgoingCallDidNotRing() {
        states.offHook();
        assertFalse(states.rang());
    }

    // --- another app's calls through Telecom: Google Meet's ------------------

    @Test
    public void aMeetCallIsNoPhoneCall() {
        // The Honor, 2026-10-26: the state rang and went off-hook for Meet's
        // calls, and each was recorded as a phone call.
        world.phoneCallInTelecom = false;
        ring();
        pickUp();
        states.idle();
        assertFalse(states.inCall());
        assertFalse(world.checkScheduled);
        assertDid();
    }

    @Test
    public void aPhoneCallBackAfterADeclinedMeetCallIsItsOwnCall() {
        // The same day: a Meet call the other person declined, and their phone
        // call back, which rang before the state ever went idle - one
        // recording of both, and their side of the phone call not in it.
        world.phoneCallInTelecom = false;
        pickUp();
        world.phoneCallInTelecom = true;
        ring();
        // Meet's call ends while theirs rings: the state goes on ringing.
        pickUp();
        states.idle();
        checkDue();
        assertDid("start in", "end");
    }

    @Test
    public void aPhoneCallThatEndsIntoAMeetCallEndsThere() {
        // Hung up for a Meet call that goes on: the state stays off-hook for
        // it, and only the audio mode changes.
        world.phoneCallInTelecom = true;
        ring();
        pickUp();
        world.audioInCall = true;
        world.phoneCallInTelecom = false;
        states.audioModeChanged();
        checkDue();
        assertDid("start in", "end");
    }

    /** The idle that never came (a watch that lost its callback): the mode
     *  leaving the call, with Telecom holding none, ends it all the same. */
    @Test
    public void aCallWhoseIdleNeverCameEndsAtTheModeChange() {
        world.phoneCallInTelecom = true;
        world.audioInCall = true;
        pickUp();
        world.audioInCall = false;
        world.phoneCallInTelecom = false;
        states.audioModeChanged();
        checkDue();
        assertDid("start out", "end");
        assertFalse(states.inCall());
    }

    /** The same where Telecom cannot be asked: before 1.13.1 nothing ended
     *  it, and the call stayed up for good. */
    @Test
    public void aCallWhoseIdleNeverCameEndsWithTelecomUnknown() {
        world.audioInCall = true;
        pickUp();
        world.audioInCall = false;
        states.audioModeChanged();
        checkDue();
        assertDid("start out", "end");
        assertFalse(states.inCall());
    }

    /** A mode that leaves the call for a moment, Telecom unknown: the end
     *  check finds it back, and the call goes on. */
    @Test
    public void aMomentaryModeChangeWithTelecomUnknownKeepsTheCall() {
        world.audioInCall = true;
        pickUp();
        world.audioInCall = false;
        states.audioModeChanged();
        world.audioInCall = true;
        checkDue();
        assertDid("start out", "goes on");
        assertTrue(states.inCall());
    }

    /** Normal for a moment, then a ring's or a screening's mode by the end
     *  check, Telecom unknown: a live call passing through - not the end. */
    @Test
    public void aNormalBlipIntoAScreeningModeWithTelecomUnknownIsNotTheEnd() {
        world.audioInCall = true;
        pickUp();
        world.audioInCall = false;
        states.audioModeChanged();
        world.audioScreeningOrRing = true;
        checkDue();
        assertDid("start out", "goes on");
        assertTrue(states.inCall());
        assertFalse(world.checkScheduled);
    }

    /** A real idle after the normal mode's stand-in is confirmed as any
     *  idle is: a ring's mode then (a waiting call) is the first call's end. */
    @Test
    public void aRealIdleAfterTheStandInIsConfirmedAsAnIdle() {
        world.audioInCall = true;
        pickUp();
        world.audioInCall = false;
        states.audioModeChanged();
        states.idle();
        world.audioScreeningOrRing = true;
        checkDue();
        assertDid("start out", "end");
    }

    /** Telecom unknown and the mode a call screening's (or a ring's), which
     *  a live call can pass through for longer than the end check waits:
     *  not taken for the end. */
    @Test
    public void aScreeningModeWithTelecomUnknownIsNotTheEnd() {
        world.audioInCall = true;
        pickUp();
        world.audioInCall = false;
        world.audioScreeningOrRing = true;
        states.audioModeChanged();
        assertFalse(world.checkScheduled);
        assertDid("start out");
        assertTrue(states.inCall());
    }

    /** Telecom unknown and the mode still a call's (a mode change between
     *  two call modes): nothing to check. */
    @Test
    public void aModeChangeStillInACallWithTelecomUnknownChecksNothing() {
        world.audioInCall = true;
        pickUp();
        states.audioModeChanged();
        assertFalse(world.checkScheduled);
        assertDid("start out");
    }

    @Test
    public void aPhoneCallHungUpIntoAMessengerCallEndsThere() {
        // WhatsApp's call is not Telecom's, so the state does go idle - but
        // its audio mode is a call's, which kept this one recording on.
        world.phoneCallInTelecom = true;
        pickUp();
        states.idle();
        world.audioInCall = true;
        world.phoneCallInTelecom = false;
        checkDue();
        assertDid("start out", "end");
    }

    @Test
    public void aModeChangeInAPhoneCallIsNotItsEnd() {
        world.phoneCallInTelecom = true;
        pickUp();
        world.audioInCall = true;
        states.audioModeChanged();
        assertFalse(world.checkScheduled);
        states.idle();
        checkDue();
        assertTrue("still in the call: no end yet", states.inCall());
        assertDid("start out", "goes on");
    }

    @Test
    public void aModeChangeDuringAnEndCheckAddsNone() {
        world.phoneCallInTelecom = true;
        pickUp();
        states.idle();
        world.phoneCallInTelecom = false;
        states.audioModeChanged();
        assertEquals(1, world.checksPending);
    }

    @Test
    public void whenTelecomCannotBeAskedEveryCallIsAPhoneCall() {
        ring();
        pickUp();
        world.audioInCall = true;
        states.audioModeChanged();
        states.idle();
        checkDue();
        assertDid("start in", "goes on");
    }

    @Test
    public void aMeetCallThatRangIsIncomingAndOneThatDidNotIsOutgoing() {
        // Meet's ring and in-call notifications name the caller differently
        // (the Honor, 2026-10-26), so only the ring Telecom reports says.
        world.phoneCallInTelecom = false;
        ring();
        pickUp();
        assertEquals(Boolean.TRUE, states.appCallIncoming());
        states.idle();
        assertEquals("nothing is up after an idle", null, states.appCallIncoming());
        pickUp();
        assertEquals(Boolean.FALSE, states.appCallIncoming());
    }

    @Test
    public void aMeetRingDeclinedIsNotTheNextCallsRing() {
        world.phoneCallInTelecom = false;
        ring();
        states.idle();
        pickUp();
        assertEquals(Boolean.FALSE, states.appCallIncoming());
    }

    @Test
    public void aPhoneCallsRingIsNotAnAppCallsRing() {
        world.phoneCallInTelecom = true;
        ring();
        assertEquals(null, states.appCallIncoming());
        assertTrue(states.rang());
    }

    @Test
    public void aMeetRingIsNotAPhoneCallsRing() {
        // CallWatch hands a ring on - to this watch and to the answering machine -
        // only when appsRinging says no: the machine could not play a
        // greeting into an app's call. The watch's side is what shows here.
        world.phoneCallInTelecom = false;
        ring();
        assertFalse(states.rang());
    }

    @Test
    public void anOffHookHandledAfterItsCallEndedIsStillThePhoneCalls() {
        // The Android 13 AVD, 2026-11-30: the answering machine's mute held
        // the main thread 1.7 s; Telecom held the answered call as the
        // off-hook arrived, and none by the time it was handled.
        world.phoneCallInTelecom = true;
        ring(PHONE);
        noCall();
        pickUp(PHONE);
        states.idle();
        checkDue();
        assertDid("start in", "end");
        assertEquals(null, states.appCallIncoming());
    }

    @Test
    public void aRingHandledAfterTheCallerGaveUpIsStillThePhoneCalls() {
        noCall();
        ring(PHONE);
        assertTrue(states.rang());
        states.idle();
        assertDid();
    }

    @Test
    public void aRingToldBeforeTelecomAddedItsCallIsThePhoneCalls() {
        // Telephony tells the ring before Telecom adds the call (the same
        // AVD: RINGING at 18:17:29.962, the call added at .967) - whether
        // Telecom has it by the time the ring is handled or not.
        world.phoneCallInTelecom = true;
        ring(NONE);
        assertTrue(states.rang());
        pickUp(PHONE);
        assertDid("start in");
    }

    @Test
    public void noCallInTelecomAtEitherLookIsNoAppsCall() {
        // Both looks inside those 5 ms (review round 1 of 1.13.3): an app's
        // call needs Telecom to hold one.
        noCall();
        ring(NONE);
        assertTrue(states.rang());
        pickUp(NONE);
        assertDid("start in");
    }

    @Test
    public void anAppsCallIsTheAppsAtArrivalOrNow() {
        appCallOnly();
        ring(APP);
        assertFalse(states.rang());
        pickUp(APP);
        assertEquals(Boolean.TRUE, states.appCallIncoming());
        assertDid();
    }

    @Test
    public void anAppsCallHandledAfterItEndedIsStillTheApps() {
        // The mirror of the phone call's: Telecom held the app's call as its
        // off-hook arrived, nothing now.
        noCall();
        pickUp(APP);
        assertEquals(Boolean.FALSE, states.appCallIncoming());
        assertDid();
    }

    @Test
    public void aPhoneCallAtEitherLookIsThePhones() {
        appCallOnly();
        pickUp(PHONE);
        assertDid("start out");
        states.idle();
        world.phoneCallInTelecom = true;
        world.callInTelecom = true;
        checkDue();
        world.did.clear();
        ring(APP);
        assertTrue(states.rang());
    }

    @Test
    public void aLookTelecomWouldNotAnswerIsThePhones() {
        // As everything was before Telecom was asked: a phone call taken for
        // an app's goes unrecorded.
        appCallOnly();
        pickUp(UNKNOWN);
        assertDid("start out");
        states.idle();
        checkDue();
        world.did.clear();
        world.phoneCallInTelecom = null;
        world.callInTelecom = null;
        pickUp(APP);
        assertDid("start out");
    }

    @Test
    public void anyCallIsAskedBeforeAPhoneCall() {
        // A phone call Telecom adds between the two asks then reads as the
        // phone's, not an app's (review round 2 of 1.13.3).
        appCallOnly();
        world.asked.clear();
        pickUp(APP);
        assertEquals(Arrays.asList("any", "phone"), world.asked);
    }

    @Test
    public void aLookAtTelecom() {
        assertEquals(PHONE, CallStates.telecomLook(true, true));
        assertEquals(PHONE, CallStates.telecomLook(true, null));
        assertEquals(APP, CallStates.telecomLook(false, true));
        assertEquals(NONE, CallStates.telecomLook(false, false));
        assertEquals(UNKNOWN, CallStates.telecomLook(false, null));
        assertEquals(UNKNOWN, CallStates.telecomLook(null, true));
    }

    @Test
    public void aMeetCallFoundBeforeItsOffHookIsHeardIsIncoming() {
        // The messenger watch can find the call answered before telephony's
        // off-hook reaches the call watch's thread.
        world.phoneCallInTelecom = false;
        ring();
        assertEquals(Boolean.TRUE, states.appCallIncoming());
        pickUp();
        assertEquals(Boolean.TRUE, states.appCallIncoming());
    }
}
