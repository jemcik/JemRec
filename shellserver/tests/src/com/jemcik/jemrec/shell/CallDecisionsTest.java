package com.jemcik.jemrec.shell;

import static com.jemcik.jemrec.shell.CallDecisions.MODE_AUTOMATIC;
import static com.jemcik.jemrec.shell.CallDecisions.MODE_AUTOMATIC_APPS;
import static com.jemcik.jemrec.shell.CallDecisions.MODE_OFF;
import static com.jemcik.jemrec.shell.CallDecisions.MODE_ON_DEMAND;
import static com.jemcik.jemrec.shell.CallDecisions.MODE_ON_DEMAND_APPS;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/**
 * The recorder's decisions about a call, as tables: each row the inputs and
 * what the recorder did with them before these rules had a class of their own
 * (read from 0.30's Main.java: a call's start and end, the split, a
 * recording's stop, the wake queue, 'K', 'S' and busy). '*' is either value;
 * every combination is checked, each against the first row it matches.
 */
public class CallDecisionsTest {

    private static final String ANY = "*";

    /** Every combination of [n] booleans, as arrays. */
    private static List<boolean[]> all(int n) {
        List<boolean[]> out = new ArrayList<>();
        for (int bits = 0; bits < 1 << n; bits++) {
            boolean[] row = new boolean[n];
            for (int i = 0; i < n; i++) {
                row[i] = (bits & (1 << i)) != 0;
            }
            out.add(row);
        }
        return out;
    }

    /** Whether [inputs] match [pattern], "T", "F" or "*" for each. */
    private static boolean matches(String[] pattern, boolean[] inputs) {
        for (int i = 0; i < inputs.length; i++) {
            if (!pattern[i].equals(ANY) && pattern[i].equals("T") != inputs[i]) {
                return false;
            }
        }
        return true;
    }

    private static String describe(boolean[] inputs) {
        StringBuilder s = new StringBuilder();
        for (boolean b : inputs) {
            s.append(b ? 'T' : 'F').append(' ');
        }
        return s.toString().trim();
    }

    // A call starting, before the mode. Columns: a call was up, this one is a
    // messenger's, a messenger's call is up, a message is being taken, the
    // skip window is open.
    private static final Object[][] START = {
        // One at a time: a messenger call during any call, any call during a
        // messenger call, is not recorded.
        {"T", "T", "*", "*", "*", CallDecisions.Start.IGNORED},
        {"T", "*", "T", "*", "*", CallDecisions.Start.IGNORED},
        // A phone call this process answered is the message, whatever the
        // mode - and before the skip window is looked at.
        {"*", "F", "*", "T", "*", CallDecisions.Start.MESSAGE},
        {"*", "F", "*", "F", "T", CallDecisions.Start.SKIPPED},
        // A messenger call (none up before it) is never a message or skipped.
        {"*", "*", "*", "*", "*", CallDecisions.Start.BY_MODE},
    };

    @Test
    public void aCallStartingIsLeftOutTakenAsTheMessageOrGoesByTheMode() {
        for (boolean[] in : all(5)) {
            Object expected = null;
            for (Object[] row : START) {
                String[] pattern = {(String) row[0], (String) row[1], (String) row[2], (String) row[3], (String) row[4]};
                if (matches(pattern, in)) {
                    expected = row[5];
                    break;
                }
            }
            assertEquals(describe(in), expected, CallDecisions.start(in[0], in[1], in[2], in[3], in[4]));
        }
    }

    @Test
    public void byTheModeACallIsRecordedAskedAboutOrNot() {
        for (boolean messenger : new boolean[] {false, true}) {
            assertEquals(CallDecisions.ByMode.RECORD, CallDecisions.byMode(MODE_AUTOMATIC, messenger, false));
            // A second off-hook in a call being recorded - call waiting - is
            // still "record": beginRecording hands back the running one's name.
            assertEquals(CallDecisions.ByMode.RECORD, CallDecisions.byMode(MODE_AUTOMATIC, messenger, true));
            assertEquals(CallDecisions.ByMode.ASK, CallDecisions.byMode(MODE_ON_DEMAND, messenger, false));
            // Said yes to already in this call: told, not asked again.
            assertEquals(CallDecisions.ByMode.RECORDING_ALREADY, CallDecisions.byMode(MODE_ON_DEMAND, messenger, true));
            assertEquals(CallDecisions.ByMode.OFF, CallDecisions.byMode(MODE_OFF, messenger, false));
            assertEquals(CallDecisions.ByMode.OFF, CallDecisions.byMode(MODE_OFF, messenger, true));
            // A mode the recorder does not know records nothing.
            assertEquals(CallDecisions.ByMode.OFF, CallDecisions.byMode(5, messenger, false));
            assertEquals(CallDecisions.ByMode.OFF, CallDecisions.byMode(-1, messenger, true));
        }
    }

    @Test
    public void withPhoneCallsOffOnlyAMessengersCallIsRecordedOrAskedAbout() {
        for (boolean recording : new boolean[] {false, true}) {
            assertEquals(CallDecisions.ByMode.OFF, CallDecisions.byMode(MODE_AUTOMATIC_APPS, false, recording));
            assertEquals(CallDecisions.ByMode.OFF, CallDecisions.byMode(MODE_ON_DEMAND_APPS, false, recording));
        }
        assertEquals(CallDecisions.ByMode.RECORD, CallDecisions.byMode(MODE_AUTOMATIC_APPS, true, false));
        assertEquals(CallDecisions.ByMode.ASK, CallDecisions.byMode(MODE_ON_DEMAND_APPS, true, false));
        assertEquals(CallDecisions.ByMode.RECORDING_ALREADY, CallDecisions.byMode(MODE_ON_DEMAND_APPS, true, true));
    }

    @Test
    public void whatAModeMeansForOneCall() {
        // Columns: the mode, for a phone call, for a messenger's.
        int[][] table = {
            {MODE_OFF, MODE_OFF, MODE_OFF},
            {MODE_AUTOMATIC, MODE_AUTOMATIC, MODE_AUTOMATIC},
            {MODE_ON_DEMAND, MODE_ON_DEMAND, MODE_ON_DEMAND},
            {MODE_AUTOMATIC_APPS, MODE_OFF, MODE_AUTOMATIC},
            {MODE_ON_DEMAND_APPS, MODE_OFF, MODE_ON_DEMAND},
            {5, MODE_OFF, MODE_OFF},
            {-1, MODE_OFF, MODE_OFF},
        };
        for (int[] row : table) {
            assertEquals("mode " + row[0], row[1], CallDecisions.forCall(row[0], false));
            assertEquals("mode " + row[0], row[2], CallDecisions.forCall(row[0], true));
        }
    }

    @Test
    public void theSkipWindowIsOpenUntilItsTimeOnly() {
        assertTrue(CallDecisions.skipOpen(1_001, 1_000));
        assertFalse(CallDecisions.skipOpen(1_000, 1_000));
        assertFalse(CallDecisions.skipOpen(0, 1_000));
    }

    @Test
    public void aSkipTakesBackStopsTheCallJustRecordedOrWaitsForTheNext() {
        // Anything but 1 takes a skip back, a recording or not. The command
        // lets only 0 or 1 reach this (Wire.isOffOrOn): a -1, a byte that
        // never came, is refused there and takes nothing back.
        for (int value : new int[]{0, 2, -1}) {
            assertEquals(CallDecisions.Skip.CANCELLED, CallDecisions.skip(value, true, 0));
            assertEquals(CallDecisions.Skip.CANCELLED, CallDecisions.skip(value, false, 0));
        }
        // A phone call recorded for less than eight seconds - dialling went
        // off-hook before the app could say - is the one skipped.
        assertEquals(CallDecisions.Skip.CURRENT, CallDecisions.skip(1, true, 0));
        assertEquals(CallDecisions.Skip.CURRENT, CallDecisions.skip(1, true, 7_999));
        assertEquals(CallDecisions.Skip.NEXT, CallDecisions.skip(1, true, 8_000));
        // A messenger call's recording, or none, leaves it to the next call.
        assertEquals(CallDecisions.Skip.NEXT, CallDecisions.skip(1, false, 0));
        assertEquals(60_000L, CallDecisions.SKIP_VALID_MS);
    }

    @Test
    public void aYesToThePromptRecordsOnlyDuringACallWithRecordingOn() {
        assertTrue(CallDecisions.startOnDemand(true, MODE_ON_DEMAND));
        assertTrue(CallDecisions.startOnDemand(true, MODE_AUTOMATIC));
        // A yes to this call's prompt, phone calls switched off since: the
        // switch is for the calls after it.
        assertTrue(CallDecisions.startOnDemand(true, MODE_ON_DEMAND_APPS));
        assertTrue(CallDecisions.startOnDemand(true, MODE_AUTOMATIC_APPS));
        assertFalse(CallDecisions.startOnDemand(true, MODE_OFF));
        assertFalse(CallDecisions.startOnDemand(false, MODE_ON_DEMAND));
    }

    @Test
    public void aStartWakeForACallAlreadyOverIsDropped() {
        // Call 3 has ended (endedSeq 3): a start wake for it, or an earlier
        // one, is stale; one for call 4 is not.
        assertTrue(CallDecisions.staleStart(true, 3, 3));
        assertTrue(CallDecisions.staleStart(true, 3, 2));
        assertFalse(CallDecisions.staleStart(true, 3, 4));
        // An end, the cable's or a background kill's wake is never dropped.
        assertFalse(CallDecisions.staleStart(false, 3, 3));
        assertFalse(CallDecisions.staleStart(false, 3, 2));
    }

    @Test
    public void aMessageTakenOverIsSplitOffUnlessTheCallIsRecordedOn() {
        assertEquals(CallDecisions.Taken.RECORDED_ON, CallDecisions.taken(MODE_AUTOMATIC, false));
        assertEquals(CallDecisions.Taken.SPLIT_AND_ASK, CallDecisions.taken(MODE_ON_DEMAND, false));
        // Phone calls switched off: the message kept, the rest not recorded
        // and not asked about, whatever a messenger's call would be.
        assertEquals(CallDecisions.Taken.SPLIT, CallDecisions.taken(MODE_AUTOMATIC_APPS, false));
        assertEquals(CallDecisions.Taken.SPLIT, CallDecisions.taken(MODE_ON_DEMAND_APPS, false));
        // JemRec switched off since: its recording goes at the call's end.
        assertEquals(CallDecisions.Taken.RECORDED_ON, CallDecisions.taken(MODE_OFF, false));
        // A test call's message is the test's.
        for (int mode = MODE_OFF; mode <= MODE_ON_DEMAND_APPS; mode++) {
            assertEquals("mode " + mode, CallDecisions.Taken.RECORDED_ON, CallDecisions.taken(mode, true));
        }
    }

    @Test
    public void theSplitKeepsAMessageWithWordsDropsOneWithoutOrFindsNothing() {
        // Columns: the call is up, a recording runs, a word was left.
        Object[][] table = {
            {"F", "*", "*", CallDecisions.Split.NOTHING},
            {"T", "F", "*", CallDecisions.Split.NO_RECORDING},
            {"T", "T", "F", CallDecisions.Split.DROP},
            {"T", "T", "T", CallDecisions.Split.MESSAGE},
        };
        for (boolean[] in : all(3)) {
            Object expected = null;
            for (Object[] row : table) {
                if (matches(new String[]{(String) row[0], (String) row[1], (String) row[2]}, in)) {
                    expected = row[3];
                    break;
                }
            }
            assertEquals(describe(in), expected, CallDecisions.split(in[0], in[1], in[2]));
        }
    }

    @Test
    public void aRecordingEndsPlainAsATestAsAMessageOrAsTaken() {
        // Columns: the machine answered, a test, still a message.
        Object[][] table = {
            {"F", "*", "*", CallDecisions.Ending.PLAIN},
            {"T", "T", "*", CallDecisions.Ending.TEST},
            {"T", "F", "T", CallDecisions.Ending.MESSAGE},
            {"T", "F", "F", CallDecisions.Ending.TAKEN},
        };
        for (boolean[] in : all(3)) {
            Object expected = null;
            for (Object[] row : table) {
                if (matches(new String[]{(String) row[0], (String) row[1], (String) row[2]}, in)) {
                    expected = row[3];
                    break;
                }
            }
            assertEquals(describe(in), expected, CallDecisions.ending(in[0], in[1], in[2]));
        }
    }

    @Test
    public void anEndWithNothingRecordedTellsTheAppUnlessRecordingIsOff() {
        for (boolean messenger : new boolean[] {false, true}) {
            for (boolean told : new boolean[] {false, true}) {
                assertTrue(CallDecisions.endWakes(false, MODE_ON_DEMAND, messenger, told));
                assertTrue(CallDecisions.endWakes(false, MODE_AUTOMATIC, messenger, told));
                assertFalse(CallDecisions.endWakes(false, MODE_OFF, messenger, told));
                // A recording's own end wakes the app with its name (stopRecording).
                for (int mode = MODE_OFF; mode <= MODE_ON_DEMAND_APPS; mode++) {
                    assertFalse("mode " + mode, CallDecisions.endWakes(true, mode, messenger, told));
                }
            }
        }
    }

    @Test
    public void withPhoneCallsOffAPhoneCallsEndIsToldOnlyIfTheAppHeardOfIt() {
        for (int mode : new int[] {MODE_AUTOMATIC_APPS, MODE_ON_DEMAND_APPS}) {
            // None of the app's business: no wake, no notification.
            assertFalse(CallDecisions.endWakes(false, mode, false, false));
            // A message taken over, or a prompt up before the switch.
            assertTrue(CallDecisions.endWakes(false, mode, false, true));
            assertTrue(CallDecisions.endWakes(false, mode, true, false));
            assertTrue(CallDecisions.endWakes(false, mode, true, true));
        }
    }

    @Test
    public void aQuitWaitsOutARecordingACallAFetchOrTheMachinePastRinging() {
        assertFalse(CallDecisions.busy(false, false, 0, null, false));
        assertFalse(CallDecisions.busy(false, false, 0, AnswerMachine.State.IDLE, false));
        assertFalse(CallDecisions.busy(false, false, 0, AnswerMachine.State.RINGING, false));
        assertTrue(CallDecisions.busy(true, false, 0, null, false));
        assertTrue(CallDecisions.busy(false, true, 0, null, false));
        assertTrue(CallDecisions.busy(false, false, 1, null, false));
        for (AnswerMachine.State state : AnswerMachine.State.values()) {
            boolean waits = state != AnswerMachine.State.IDLE && state != AnswerMachine.State.RINGING;
            assertEquals(state.name(), waits, CallDecisions.busy(false, false, 0, state, false));
        }
    }

    @Test
    public void aQuitAndDebuggingOffWaitOutAMessageHandedOverStillSettling() {
        // No call up by the states told - Telecom not told of the radio's
        // call yet - and the machine idle: the message handed over alone.
        assertTrue(CallDecisions.busy(false, false, 0, null, true));
        assertTrue(CallDecisions.busy(false, false, 0, AnswerMachine.State.IDLE, true));
        assertTrue(CallDecisions.handsOver(CallDecisions.CutStage.WAITING));
        assertTrue(CallDecisions.handsOver(CallDecisions.CutStage.HANGING_UP));
        assertFalse(CallDecisions.handsOver(CallDecisions.CutStage.NONE));
    }

    @Test
    public void onlyTheFiveModesAreTaken() {
        assertTrue(CallDecisions.isMode(MODE_OFF));
        assertTrue(CallDecisions.isMode(MODE_AUTOMATIC));
        assertTrue(CallDecisions.isMode(MODE_ON_DEMAND));
        assertTrue(CallDecisions.isMode(MODE_AUTOMATIC_APPS));
        assertTrue(CallDecisions.isMode(MODE_ON_DEMAND_APPS));
        // Never guessed: 'E' keeps the mode in force, the environment means off.
        assertFalse(CallDecisions.isMode(-1));
        assertFalse(CallDecisions.isMode(5));
        assertFalse(CallDecisions.isMode(255));
    }

    @Test
    public void theModesAreTheWiresAndTheEnvironments() {
        // The app sends these over 'E' and in JEMREC_MODE (DaemonClient.MODE_*).
        assertEquals(0, MODE_OFF);
        assertEquals(1, MODE_AUTOMATIC);
        assertEquals(2, MODE_ON_DEMAND);
    }

    @Test
    public void aTestsMidGreetingCheckIsItsTestsAlone() {
        // Its test, under way: run, and what it read kept.
        assertTrue(CallDecisions.testCheckApplies(7, 7, true));
        // Its test over by the check's time: the next call would be read.
        assertFalse(CallDecisions.testCheckApplies(7, 7, false));
        // Another test armed since: not its results, under way or not.
        assertFalse(CallDecisions.testCheckApplies(8, 7, true));
        assertFalse(CallDecisions.testCheckApplies(8, 7, false));
    }

    @Test
    public void aWifiReadingThatCouldNotTellLeavesTheOneBefore() {
        // Read on LTE, then on Wi-Fi after the move: the latest.
        assertEquals(1, CallDecisions.wifiAfter(0, 1));
        assertEquals(0, CallDecisions.wifiAfter(1, 0));
        // Could not tell - no call listed by then: what was read stays.
        assertEquals(1, CallDecisions.wifiAfter(1, -1));
        assertEquals(0, CallDecisions.wifiAfter(0, -1));
        assertEquals(-1, CallDecisions.wifiAfter(-1, -1));
    }

    @Test
    public void aDoneTestIsRunningUntilItsReadingsAreKept() {
        assertEquals("running", CallDecisions.testStateToSay("done", 1));
        assertEquals("done", CallDecisions.testStateToSay("done", 0));
        // Only "done" waits: the app reads it once; the others it reads again.
        assertEquals("running", CallDecisions.testStateToSay("running", 2));
        assertEquals("armed", CallDecisions.testStateToSay("armed", 1));
        assertEquals("none", CallDecisions.testStateToSay("none", 0));
    }

    @Test
    public void aGreetingsCheckIsItsOwn() {
        // The test's arming and its greeting both still the ones checked for.
        assertTrue(CallDecisions.greetingCheckApplies(7L, 7L, 3, 3, true, false));
        // A greeting played again since: the old one's check reads the new track.
        assertFalse(CallDecisions.greetingCheckApplies(7L, 7L, 4, 3, true, false));
        // Another test armed, or this one over before it was read.
        assertFalse(CallDecisions.greetingCheckApplies(8L, 7L, 3, 3, true, false));
        assertFalse(CallDecisions.greetingCheckApplies(7L, 7L, 3, 3, false, false));
        // Read while its greeting is cut off, the call moving: neither way's.
        assertFalse(CallDecisions.greetingCheckApplies(7L, 7L, 3, 3, true, true));
    }

    @Test
    public void aTestsMixerMarkIsItsGreetingsWay() {
        assertEquals(1, CallDecisions.mixerOf(Checks.PATH_MIXER));
        assertEquals(0, CallDecisions.mixerOf(Checks.PATH_VOICE));
        assertEquals(-1, CallDecisions.mixerOf(Checks.PATH_NONE));
        // As each greeting begins, until a check kept one with the readings.
        assertEquals(1, CallDecisions.mixerAsGreetingBegins(false, 0, Checks.PATH_MIXER));
        assertEquals(0, CallDecisions.mixerAsGreetingBegins(false, -1, Checks.PATH_VOICE));
        assertEquals(0, CallDecisions.mixerAsGreetingBegins(true, 0, Checks.PATH_MIXER));
        assertEquals(1, CallDecisions.mixerAsGreetingBegins(true, 1, Checks.PATH_VOICE));
    }

    @Test
    public void aCallThroughTheMixerGetsTheCallScreeningRouteWhateverTheAppsIs() {
        // On a Galaxy S23: in-call music over VoLTE, call-screening over
        // Wi-Fi Calling, which goes through the mixer there.
        assertEquals("screening", CallDecisions.greetingRoute("music", Checks.PATH_MIXER));
        assertEquals("screening", CallDecisions.greetingRoute("screening", Checks.PATH_MIXER));
        // The call's voice path takes the app's, either.
        assertEquals("music", CallDecisions.greetingRoute("music", Checks.PATH_VOICE));
        assertEquals("screening", CallDecisions.greetingRoute("screening", Checks.PATH_VOICE));
        // No call mode read: the app's, as before the way was looked at.
        assertEquals("music", CallDecisions.greetingRoute("music", Checks.PATH_NONE));
    }

    @Test
    public void aVoiceTypeReadMidGreetingReplacesTheOneBeforeIfItNamesOne() {
        // On Wi-Fi as the message began (IWLAN, 18), on LTE mid-greeting.
        assertEquals(13, CallDecisions.voiceAfter(18, 13));
        // Unknown (0) or not read (-1) then: the one before stays.
        assertEquals(18, CallDecisions.voiceAfter(18, 0));
        assertEquals(18, CallDecisions.voiceAfter(18, -1));
        assertEquals(-1, CallDecisions.voiceAfter(-1, -1));
    }

    @Test
    public void aMessageCutByARestartIsHungUpOnlyWhenItsCallIsTheOneUp() {
        CallDecisions.CutStage waiting = CallDecisions.CutStage.WAITING;
        // Off-hook: the call up as the fresh recorder watches, the message's.
        assertEquals(CallDecisions.Cut.HANG_UP, CallDecisions.cut(waiting, CallDecisions.Told.OFF_HOOK, false));
        // Ringing or nothing in time: the mute given back as at any start -
        // never a hang-up, which would reject a new caller's ring.
        assertEquals(CallDecisions.Cut.GIVE_BACK, CallDecisions.cut(waiting, CallDecisions.Told.RINGING, false));
        assertEquals(CallDecisions.Cut.GIVE_BACK, CallDecisions.cut(waiting, CallDecisions.Told.NOTHING_IN_TIME, false));
        // The start: muted, waiting for a call state.
        assertEquals(CallDecisions.Cut.WAIT, CallDecisions.cut(waiting, CallDecisions.Told.START, false));
        // Nothing handed over, or settled already: nothing to do.
        for (CallDecisions.Told told : CallDecisions.Told.values()) {
            assertEquals(CallDecisions.Cut.NONE, CallDecisions.cut(CallDecisions.CutStage.NONE, told, false));
            assertEquals(CallDecisions.Cut.NONE, CallDecisions.cut(CallDecisions.CutStage.HANGING_UP, told, false));
        }
    }

    @Test
    public void anIdleToldAtTheStartKeepsTheMuteForTheCallStateAfter() {
        // The registry's own value before the phone process has told it, or
        // the call dropped: not settled, and an off-hook after is the
        // message's, hung up.
        CallDecisions.CutStage stage = CallDecisions.CutStage.WAITING;
        CallDecisions.Cut cut = CallDecisions.cut(stage, CallDecisions.Told.IDLE, false);
        assertEquals(CallDecisions.Cut.WAIT, cut);
        stage = CallDecisions.after(stage, cut);
        assertEquals(CallDecisions.CutStage.WAITING, stage);
        assertEquals(CallDecisions.Cut.HANG_UP, CallDecisions.cut(stage, CallDecisions.Told.OFF_HOOK, false));
    }

    @Test
    public void anEmergencyCallIsNeverMutedNorHungUp() {
        // Whatever is told, the start included: the mute given back, the
        // message settled (Telecom turns the mute off as one dials).
        for (CallDecisions.Told told : CallDecisions.Told.values()) {
            CallDecisions.Cut cut = CallDecisions.cut(CallDecisions.CutStage.WAITING, told, true);
            assertEquals(told.name(), CallDecisions.Cut.EMERGENCY, cut);
            assertFalse(CallDecisions.handsOver(CallDecisions.after(CallDecisions.CutStage.WAITING, cut)));
            // Settled already: nothing.
            assertEquals(CallDecisions.Cut.NONE, CallDecisions.cut(CallDecisions.CutStage.NONE, told, true));
        }
        // And between the hang-up's asks: given back, nothing asked.
        assertEquals(CallDecisions.HangUp.EMERGENCY, CallDecisions.beforeAsk(true, true, false));
        assertEquals(CallDecisions.HangUp.EMERGENCY, CallDecisions.beforeAsk(true, true, true));
    }

    @Test
    public void theHangUpAsksUntilPastTheCapFromTheStartAndNeverLonger() {
        long every = CallDecisions.CUT_HANG_UP_EVERY_MS;
        long cap = CallDecisions.CUT_WAIT_MS;
        for (long since = 0; since <= cap + 5_000; since += 100) {
            int tries = CallDecisions.hangUpTries(since);
            long lastAsk = since + (tries - 1) * every;
            // Past the cap, wherever it began.
            assertTrue("begun at " + since + ": last ask at " + lastAsk, lastAsk > cap);
            // Never fewer than CUT_HANG_UP_TRIES (a hang-up begun past
            // 5.5 s), and no ask later than a told off-hook at the cap
            // makes (the app's wedge window, QuitTest): one more than the
            // cap's reach would be.
            assertTrue(tries >= CallDecisions.CUT_HANG_UP_TRIES);
            assertTrue("begun at " + since + ": last ask at " + lastAsk,
                    lastAsk <= Math.max(since + (CallDecisions.CUT_HANG_UP_TRIES - 1) * every, cap + every));
        }
        // Begun 6 s in or later, the tries are as they always were.
        assertEquals(CallDecisions.CUT_HANG_UP_TRIES, CallDecisions.hangUpTries(6_000));
        assertEquals(CallDecisions.CUT_HANG_UP_TRIES, CallDecisions.hangUpTries(cap));
        // A clock read before the start counts from the start.
        assertEquals(CallDecisions.hangUpTries(0), CallDecisions.hangUpTries(-1_000));
    }

    @Test
    public void theHangUpAsksWhileACallIsUpAndSettlesOnEveryOtherOutcome() {
        // Before an ask: the call over, an emergency call, a ring during it -
        // settled with nothing asked; otherwise asked.
        assertEquals(CallDecisions.HangUp.OVER, CallDecisions.beforeAsk(false, false, false));
        // An emergency call in Telecom first, whatever else is up: the mute
        // given back.
        assertEquals(CallDecisions.HangUp.EMERGENCY, CallDecisions.beforeAsk(false, true, true));
        assertEquals(CallDecisions.HangUp.RANG, CallDecisions.beforeAsk(true, false, true));
        assertEquals(CallDecisions.HangUp.ASK, CallDecisions.beforeAsk(true, false, false));
        // After it: ended; none found, asked again while tries are left.
        assertEquals(CallDecisions.HangUp.ENDED, CallDecisions.afterAsk(true, 1));
        assertEquals(CallDecisions.HangUp.ENDED, CallDecisions.afterAsk(true, 20));
        assertEquals(CallDecisions.HangUp.AGAIN, CallDecisions.afterAsk(false, 2));
        assertEquals(CallDecisions.HangUp.NOT_FOUND, CallDecisions.afterAsk(false, 1));
        // Only an ask to come, or to come again, leaves it unsettled - and a
        // list not read, which makes one of those (afterAsk).
        for (CallDecisions.HangUp step : CallDecisions.HangUp.values()) {
            assertEquals(step.name(), step != CallDecisions.HangUp.ASK && step != CallDecisions.HangUp.AGAIN
                    && step != CallDecisions.HangUp.UNSURE, step.settles());
            // And Telecom is asked at one step alone: not where its list
            // could not be read.
            assertEquals(step.name(), step == CallDecisions.HangUp.ASK, step.asks());
        }
    }

    @Test
    public void aCallOfTheUsersIsNeverHungUpForAMessages() {
        // Telecom's list read before each ask: a call being placed, or an
        // app's in front - nothing asked, and settled; not read - nothing
        // asked this time; none of the user's - asked.
        assertEquals(CallDecisions.HangUp.USERS, CallDecisions.withList(CallDecisions.HangUp.ASK, true));
        assertTrue(CallDecisions.HangUp.USERS.settles());
        assertEquals(CallDecisions.HangUp.UNSURE, CallDecisions.withList(CallDecisions.HangUp.ASK, null));
        assertEquals(CallDecisions.HangUp.ASK, CallDecisions.withList(CallDecisions.HangUp.ASK, false));
        // What the call states already say stands, whatever the list does.
        for (CallDecisions.HangUp step : new CallDecisions.HangUp[] {CallDecisions.HangUp.OVER,
            CallDecisions.HangUp.EMERGENCY, CallDecisions.HangUp.RANG}) {
            for (Boolean usersCall : new Boolean[] {true, false, null}) {
                assertEquals(step, CallDecisions.withList(step, usersCall));
            }
        }
    }

    @Test
    public void aSlowReadOfTelecomsListMakesTheHangUpNoLonger() {
        long every = CallDecisions.CUT_HANG_UP_EVERY_MS;
        // A read inside the wait between asks costs nothing but itself.
        for (long readMs : new long[] {-1, 0, 13, every - 1}) {
            assertEquals(20, CallDecisions.triesAfterRead(20, readMs));
            assertEquals(every, Math.max(0, readMs) + CallDecisions.nextAskMs(readMs));
        }
        // dumpsys's own 2 s, every time: four waits each, so four tries.
        assertEquals(16, CallDecisions.triesAfterRead(20, 4 * every));
        assertEquals(1, CallDecisions.triesAfterRead(3, 4 * every));
        // The asks end when they would have, but for the last read.
        for (long readMs : new long[] {0, 13, 250, every, 777, 2_000}) {
            long at = 0;
            long lastAsk = 0;
            int tries = CallDecisions.hangUpTries(0);
            while (tries > 0) {
                lastAsk = at + readMs;
                int left = CallDecisions.triesAfterRead(tries, readMs);
                at += readMs + CallDecisions.nextAskMs(readMs);
                tries = left - 1;
            }
            long inTime = (CallDecisions.hangUpTries(0) - 1) * every;
            assertTrue("a read of " + readMs + " ms: the last ask at " + lastAsk, lastAsk <= inTime + readMs);
        }
    }

    @Test
    public void aMessageIsHandedOnUntilItsHangUpIsDone() {
        // Android's framework ending again while the fresh recorder waits,
        // or asks Telecom to hang up: the next one takes the message over.
        assertTrue(CallDecisions.handsOver(CallDecisions.CutStage.WAITING));
        CallDecisions.CutStage hangingUp = CallDecisions.after(CallDecisions.CutStage.WAITING,
                CallDecisions.Cut.HANG_UP);
        assertEquals(CallDecisions.CutStage.HANGING_UP, hangingUp);
        assertTrue(CallDecisions.handsOver(hangingUp));
        // Given back: settled, nothing handed on.
        assertFalse(CallDecisions.handsOver(CallDecisions.after(CallDecisions.CutStage.WAITING,
                CallDecisions.Cut.GIVE_BACK)));
        assertFalse(CallDecisions.handsOver(CallDecisions.CutStage.NONE));
    }

    @Test
    public void onlyACallsAudioModeKeepsAMuteALeftMessageLeft() {
        // MODE_NORMAL, MODE_RINGTONE, MODE_IN_CALL, MODE_IN_COMMUNICATION,
        // MODE_CALL_SCREENING.
        assertFalse(CallDecisions.callMode(0));
        assertFalse(CallDecisions.callMode(1));
        assertTrue(CallDecisions.callMode(2));
        assertTrue(CallDecisions.callMode(3));
        assertFalse(CallDecisions.callMode(4));
    }

    @Test
    public void aMuteKeptForItsCallIsLookedAtAgainOnceTheModeHasLeftTheCall() {
        CallDecisions.CutStage none = CallDecisions.CutStage.NONE;
        // Out of the call - back to normal after Telecom's disconnect tone,
        // or a ring after the call's end - the call states having it over,
        // and nothing of this recorder's holding the mute: looked at again.
        assertTrue(CallDecisions.lookAtMuteAgain(0, false, none, false));
        assertTrue(CallDecisions.lookAtMuteAgain(1, false, none, false));
        // Still in a call's mode: the disconnect tone's, or a call up.
        assertFalse(CallDecisions.lookAtMuteAgain(2, false, none, false));
        assertFalse(CallDecisions.lookAtMuteAgain(3, false, none, false));
        // A phone call up by the call states: a live call passes through a
        // ring's mode (a held call when another rings), and a radio call
        // Telecom has not adopted sits at normal; its end looks again.
        assertFalse(CallDecisions.lookAtMuteAgain(1, true, none, false));
        assertFalse(CallDecisions.lookAtMuteAgain(0, true, none, false));
        // A message handed over still settling holds its own mute, the call
        // not adopted by Telecom yet - nor hung up.
        assertFalse(CallDecisions.lookAtMuteAgain(0, false, CallDecisions.CutStage.WAITING, false));
        assertFalse(CallDecisions.lookAtMuteAgain(0, false, CallDecisions.CutStage.HANGING_UP, false));
        // The answering machine's own call: its end gives its mute back.
        assertFalse(CallDecisions.lookAtMuteAgain(0, false, none, true));
        assertFalse(CallDecisions.lookAtMuteAgain(1, false, none, true));
    }

    @Test
    public void debuggingOffWaitsOutAMuteKeptForItsCallUpToTenLooks() {
        assertFalse(CallDecisions.offWaitsForMute(false, 0));
        assertTrue(CallDecisions.offWaitsForMute(true, 0));
        assertTrue(CallDecisions.offWaitsForMute(true, 9));
        assertFalse(CallDecisions.offWaitsForMute(true, 10));
        assertFalse(CallDecisions.offWaitsForMute(true, 11));
        assertEquals(10, CallDecisions.OFF_MUTE_LOOKS);
    }
}
