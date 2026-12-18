package com.jemcik.jemrec.calls

import com.jemcik.jemrec.calls.CallLedger.Recorded
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shared rules for which call a recording is, written once (CallMatch). */
class CallMatchTest {

    private val t = 1_795_000_000_000L

    @Test fun theWindowIsThreeMinutesBackAndHalfAMinuteOn() {
        assertTrue(CallMatch.sameCall(t - CallMatch.BEFORE_MS, t))
        assertFalse(CallMatch.sameCall(t - CallMatch.BEFORE_MS - 1, t))
        assertTrue(CallMatch.sameCall(t + CallMatch.AFTER_MS, t))
        assertFalse(CallMatch.sameCall(t + CallMatch.AFTER_MS + 1, t))
    }

    @Test fun theClosestOfTheSameWayInsideTheWindow() {
        data class Call(val at: Long, val incoming: Boolean)
        val calls = listOf(Call(t - 60_000, true), Call(t - 10_000, false), Call(t - 20_000, true), Call(t + 40_000, true))
        assertEquals(Call(t - 20_000, true), CallMatch.closest(calls, t, true, { it.at }, { it.incoming }))
        assertEquals(Call(t - 10_000, false), CallMatch.closest(calls, t, false, { it.at }, { it.incoming }))
        assertNull(CallMatch.closest(calls.filter { it.at > t }, t, true, { it.at }, { it.incoming }))
    }

    /** Part 1 of a call, saved after its own joined part 55 s in: the call's
     *  entry is part 1's - the joined part's start is no nearer to it - not
     *  claimed by it, part 1 left unnamed and unruled (review round 11). A
     *  recording nearer an entry still claims it: the call before. */
    @Test fun aLaterPartOfTheSameCallDoesNotClaimItsEntry() {
        val call = CallLogLookup.Entry(t, incoming = false, "477", number = "477", seconds = 120)
        // As 1.2 saves it: with its call's start (review round 15: without
        // it, the test held a part 1.2 never saves).
        val joined = Recorded(t + 55_000, false, 65, callAt = t)
        assertEquals(call, CallMatch.unclaimed(listOf(call), t + 300, incoming = false, listOf(joined)))
        val before = Recorded(t - 2_000, false, 10)
        assertNull(CallMatch.unclaimed(listOf(call), t + 60_000, incoming = false, listOf(before)))
    }

    /** A logged call, for [accounted]. */
    /** [logged]: when its row was written (LAST_MODIFIED); 0 unknown. */
    private data class Call(val at: Long, val incoming: Boolean, val seconds: Int, val logged: Long = 0L)

    private fun accounted(entries: List<Recorded>, vararg calls: Call): Set<Call> =
        CallMatch.accounted(entries, calls.toList(), { it.at }, { it.seconds }, { it.incoming }, { it.logged })

    /** A waiting call ringing 15 s after the answer of a call that rang
     *  25 s is nearer that call's entry than its own date - its ring start -
     *  but dated after the recording began: not its call (AOSP
     *  CallLogManager dates a call by its creation). It took the entry, and
     *  the call answered was "not recorded" (review round 13). */
    @Test fun aCallDatedAfterARecordingBeganIsTakenOnlyWithNoneBefore() {
        val c = Call(t, true, 60)
        val w = Call(t + 40_000, true, 30)
        assertEquals(c, CallMatch.closest(listOf(c, w), t + 25_000, true, { it.at }, { it.incoming }))
        assertEquals(setOf(c, w), accounted(listOf(Recorded(t + 25_000, true, 60), Recorded(t + 50_000, true, 30)), c, w))
        assertEquals("none before it: the later one", w, CallMatch.closest(listOf(w), t + 25_000, true, { it.at }, { it.incoming }))
    }

    /** A part saved from a recorder joined mid-call also holds the other
     *  call up at its start - call waiting's, whose audio after the swap is
     *  in it; a joined file waiting on the recorder picks no call by its own
     *  start and guessed way (review round 13). */
    @Test fun aJoinedPartHoldsTheOtherCallUpAtItsStart() {
        val held = Call(t, true, 400)
        val waiting = Call(t + 100_000, false, 60)
        val part = Recorded(t + 120_000, false, 100, callAt = t + 100_000)
        assertEquals(setOf(waiting, held), accounted(listOf(part), held, waiting))
        val before = Call(t - 90_000, false, 20)
        val pending = Recorded(t, false, -1, joined = true)
        assertEquals(emptySet<Call>(), accounted(listOf(pending), before))
    }

    /** A saved joined part claims a log entry from its call's start, as it
     *  accounts for it - from its own, a call created soon after the revive
     *  was claimed, its recording saved unnamed (review round 14). */
    @Test fun aJoinedPartClaimsFromItsCallsStart() {
        val joinedCall = CallLogLookup.Entry(t, incoming = true, "1", number = "1", seconds = 400)
        val next = CallLogLookup.Entry(t + 310_000, incoming = true, "2", number = "2", seconds = 30)
        val part = Recorded(t + 300_000, true, 100, callAt = t)
        assertEquals(next, CallMatch.unclaimed(listOf(joinedCall, next), t + 330_000, incoming = true, listOf(part)))
    }

    /** A part joined 5 minutes into a call - the call's only recording -
     *  accounts for it by the call's start the saver found, the same way;
     *  not for another call (review rounds 11 and 12). */
    @Test fun aJoinedPartAccountsForItsCallByTheCallsStart() {
        // Its way decided by the saver from the call: incoming, as the call.
        val joined = Recorded(t + 5 * 60_000L, true, 120, callAt = t)
        val call = Call(t, true, 420)
        assertEquals(setOf(call), accounted(listOf(joined), call, Call(t + 8 * 60_000L, true, 60)))
        assertEquals("the other way, over before it began", emptySet<Call>(), accounted(listOf(joined), Call(t, false, 200)))
    }

    /** A redial's recording is its own call's, not the call before's too -
     *  two minutes before, inside the window; nor, begun 20 s after the
     *  call before's logged end - the log's length leaves out its ringing -
     *  is it that call's by its span: it gave the call before its status and
     *  silenced its missed-call alarm (review round 12). */
    @Test fun aRedialsRecordingIsNotTheCallBefores() {
        val before = Call(t, false, 120)
        val redial = Call(t + 130_000L, false, 60)
        assertEquals(setOf(redial), accounted(listOf(Recorded(t + 140_000L, false, 60)), before, redial))
        val long = Call(t, false, 600)
        val after = Call(t + 610_000L, false, 60)
        assertEquals(setOf(after), accounted(listOf(Recorded(t + 620_000L, false, 60)), long, after))
    }

    /** A file joined mid-call still on the recorder: its way a guess, its
     *  call not decided - counted for a call it began during, either way,
     *  while it waits; not by its start alone (review round 12: its call
     *  was "not recorded" while its only recording waited). */
    @Test fun aPendingJoinedFileCountsForTheCallItBeganIn() {
        val pending = CallMatch.pendingRecorded(listOf("jemrec_rec_${t}_in.dat", "jemrec_rec_${t + 5 * 60_000L}_joined_out.dat"))
        assertEquals(listOf(Recorded(t, true, -1), Recorded(t + 5 * 60_000L, false, -1, joined = true)), pending)
        val joined = pending[1]
        val call = Call(t, true, 420)
        assertEquals(setOf(call), accounted(listOf(joined), call, Call(t + 6 * 60_000L, false, 60)))
    }

    /** The ledger keeps where a recording was saved (1.19.1), a folder's
     *  tree with its colons and slashes too, with a part's call start or
     *  none, and reads entries from before as having no place. */
    @Test fun theLedgerKeepsWhereARecordingWasSaved() {
        val tree = "content://com.android.externalstorage.documents/tree/primary%3ACalls"
        val inFolder = Recorded(t, true, 120, place = tree)
        val joined = Recorded(t + 5 * 60_000L, false, 60, callAt = t, place = "media")
        assertEquals("r:$t:in:120:-1:content%3A%2F%2Fcom.android.externalstorage.documents%2Ftree%2Fprimary%253ACalls",
            CallLedger.encodeRecording(inFolder))
        assertEquals("r:${t + 300_000}:out:60:$t:media", CallLedger.encodeRecording(joined))
        assertEquals(
            listOf(joined, inFolder, Recorded(t - 1, false, 30)),
            CallLedger.parse(setOf(CallLedger.encodeRecording(inFolder), CallLedger.encodeRecording(joined), "r:${t - 1}:out:30"))
                .recordings.sortedByDescending { it.startMillis },
        )
    }

    /** A recording deleted for good: its entry, found by its start, keeps
     *  its call start and takes the place GONE; another's, another kind's
     *  (a skipped call's by the same start) and one marked already are left
     *  as they are (1.19.1's review, round 2). */
    @Test fun anEntryDeletedForGoodIsMarkedGone() {
        val joined = Recorded(t, true, 60, callAt = t - 60_000, place = "media")
        assertEquals("r:$t:in:60:${t - 60_000}:gone", CallLedger.markedGone(CallLedger.encodeRecording(joined), setOf(t)))
        assertEquals("r:$t:out:30:-1:gone", CallLedger.markedGone("r:$t:out:30", setOf(t)))
        assertEquals(null, CallLedger.markedGone("r:$t:out:30", setOf(t + 1)))
        assertEquals(null, CallLedger.markedGone("s:$t:out:30", setOf(t)))
        assertEquals(null, CallLedger.markedGone("r:$t:out:30:-1:gone", setOf(t)))
    }

    /** A place that will not decode - a stray "%" - is read as none, and
     *  the rest of the ledger with it: never the end of the read. */
    @Test fun aPlaceThatWillNotDecodeIsReadAsNone() {
        val ledger = CallLedger.parse(setOf("r:$t:in:30:-1:%zz", "r:${t + 1}:out:20:-1:media"))
        assertEquals(
            listOf(Recorded(t + 1, false, 20, place = "media"), Recorded(t, true, 30)),
            ledger.recordings.sortedByDescending { it.startMillis },
        )
    }

    /** The ledger keeps a joined part's call start, and reads its older
     *  entries as before. */
    @Test fun theLedgerKeepsAJoinedPartsCallStart() {
        val joined = Recorded(t + 5 * 60_000L, true, 120, callAt = t)
        assertEquals("r:${t + 300_000}:in:120:$t", CallLedger.encodeRecording(joined))
        assertEquals(
            listOf(joined, Recorded(t, false, 30)),
            CallLedger.parse(setOf(CallLedger.encodeRecording(joined), "r:$t:out:30")).recordings.sortedByDescending { it.startMillis },
        )
    }

    @Test fun aCallWithNoCallAudioIsAccountedAndNoRecording() {
        // Told at the hang-up (AfterSave's noteEmpty): the missed-call check
        // must not tell it again, and the Calls tab must not read it as a
        // recording the user deleted (1.16.1; it was "r" of 0 s before).
        val ledger = CallLedger.parse(setOf("e:$t:in:0", "r:${t + 600_000}:out:30"))
        assertEquals(listOf(CallLedger.Recorded(t, true, 0)), ledger.noAudio)
        assertEquals(listOf(CallLedger.Recorded(t + 600_000, false, 30)), ledger.recordings)
        assertTrue(CallLedger.Recorded(t, true, 0) in ledger.accounted)
    }

    @Test fun aCallWhoseRecordingWasSwitchedOffIsAccountedAndNoRecording() {
        // Dropped as recording was switched off (the review of round 4): the
        // missed-call check must not tell it, nor the Calls tab read it as a
        // recording the user deleted.
        val ledger = CallLedger.parse(setOf("o:$t:out:0", "r:${t + 600_000}:out:30"))
        assertEquals(listOf(CallLedger.Recorded(t, false, 0)), ledger.switchedOff)
        assertEquals(listOf(CallLedger.Recorded(t + 600_000, false, 30)), ledger.recordings)
        assertTrue(CallLedger.Recorded(t, false, 0) in ledger.accounted)
        assertEquals("o:$t:out:0", CallLedger.encodeRecording(CallLedger.Recorded(t, false, 0), kind = "o"))
    }

    @Test fun aLedgerEntryAccountsForItsOwnCallAndForOneDuringIt() {
        val r = Recorded(t, true, 60)
        val own = Call(t - 20_000, true, 60)
        assertEquals("its own, rung 20 s before", setOf(own), accounted(listOf(r), own))
        assertEquals("the other way, outside its span", emptySet<Call>(), accounted(listOf(r), Call(t - 20_000, false, 60)))
        val during = Call(t + 30_000, false, 20)
        assertEquals("during it, either way", setOf(own, during), accounted(listOf(r), own, during))
        val atTheEdge = Call(t + 60_000 + CallMatch.SPAN_SLACK_MS, false, 20)
        assertEquals(setOf(atTheEdge), accounted(listOf(r), atTheEdge))
        assertEquals(emptySet<Call>(), accounted(listOf(r), Call(t + 60_000 + CallMatch.SPAN_SLACK_MS + 1, false, 20)))
        // A pending one, length unknown, with no call of its own in the log:
        // nothing (waitingHolds goes from its own call).
        assertEquals(emptySet<Call>(), accounted(listOf(Recorded(t, true, -1)), Call(t + 30_000, false, 20)))
    }

    /** Call waiting: the first call's file holds the second, begun while it
     *  was up - not saved yet, its length unknown (1.16.1's review: the
     *  second read "Not recorded" until the save). */
    @Test fun aFileStillOpenHoldsEveryCallBegunSinceItsStart() {
        val open = Recorded(t, true, -1, open = true)
        val before = Call(t - 600_000, true, 30)
        val waiting = Call(t + 90_000, false, 20)
        // The first call still up: not in the log yet.
        assertEquals(setOf(waiting), accounted(listOf(open), before, waiting))
        // Closed, the same file holds nothing past its own call without it.
        assertEquals(emptySet<Call>(), accounted(listOf(open.copy(open = false)), before, waiting))
    }

    /** A call hung up during the greeting, and called again two minutes
     *  later, that one recorded: its file open, its call not in the log
     *  yet, it took the call before it - the closest of its way - which
     *  read "Recorded, not saved yet" until the save, not "Hung up during
     *  the greeting" (review round 2). With no write stamp (a provider that
     *  leaves LAST_MODIFIED 0): by the span. */
    @Test fun anOpenFileHoldsNotTheCallBeforeIt() {
        val open = Recorded(t, true, -1, open = true)
        val before = Call(t - 120_000, true, 40) // over 80 s before the file began
        assertEquals(emptySet<Call>(), accounted(listOf(open), before))
        // Its own call, in the log as it ends - a moment before the file
        // closes: up at its start, by its span, the ring or the dialling
        // left out of its length (AFTER_MS).
        val own = Call(t - 25_000, true, 10)
        assertEquals(setOf(own), accounted(listOf(open), before, own))
        // A call over more than AFTER_MS before the file began is not its own.
        val redial = Call(t - 40_000, true, 5)
        assertEquals(emptySet<Call>(), accounted(listOf(open), redial))
    }

    /** The callback seconds after a hang-up during the greeting (the review
     *  of round 2's fixes): the call before ended 5 s before the callback's
     *  answer, inside the span's slack, and was taken for the open file's
     *  own. By when each row was written - the own call's as it ends, after
     *  the file began - it is not; and the own call is, its ring however
     *  long, up to BEFORE_MS. */
    @Test fun anOpenFileTellsItsOwnCallFromTheOneBeforeByWhenItsRowWasWritten() {
        val open = Recorded(t, true, -1, open = true)
        // Rang 20 s, answered by the machine, hung up 5 s in: over at t-5 s.
        val before = Call(t - 30_000, true, 5, logged = t - 4_000)
        assertEquals(emptySet<Call>(), accounted(listOf(open), before))
        // The same call with no stamp: the span's slack takes it.
        assertEquals(setOf(before.copy(logged = 0L)), accounted(listOf(open), before.copy(logged = 0L)))
        // The own call, in the log as it ends, a moment before the file closes.
        val own = Call(t - 20_000, true, 30, logged = t + 31_000)
        assertEquals(setOf(own), accounted(listOf(open), before, own))
        // Rung 50 s, talked 10: past the span, its own by the stamp...
        val longRing = Call(t - 50_000, true, 10, logged = t + 11_000)
        assertEquals(setOf(longRing), accounted(listOf(open), longRing))
        assertEquals(emptySet<Call>(), accounted(listOf(open), longRing.copy(logged = 0L)))
        // ...and up to BEFORE_MS before the file's start, as closest looks.
        val atTheEdge = Call(t - CallMatch.BEFORE_MS, true, 10, logged = t + 11_000)
        assertEquals(setOf(atTheEdge), accounted(listOf(open), atTheEdge))
        assertEquals(emptySet<Call>(), accounted(listOf(open), atTheEdge.copy(at = t - CallMatch.BEFORE_MS - 1)))
    }

    /** A part joined mid-call, still open: the call over just before the
     *  join is not its own, though the join falls in its span's slack -
     *  held, until the stamp, by holds' span for every file joined
     *  mid-call. */
    @Test fun anOpenJoinedFileTakesNotTheCallEndedBeforeIt() {
        val joined = Recorded(t, false, -1, joined = true, open = true)
        val before = Call(t - 40_000, true, 20, logged = t - 15_000)
        assertEquals(emptySet<Call>(), accounted(listOf(joined), before))
        assertEquals(setOf(before.copy(logged = 0L)), accounted(listOf(joined), before.copy(logged = 0L)))
        // Its own call, up at the join, its row written as it ends.
        val own = Call(t - 300_000, true, 320, logged = t + 25_000)
        assertEquals(setOf(own), accounted(listOf(joined), before, own))
    }

    /** Call waiting during a part joined mid-call: the file still open holds
     *  it, as one begun with its call does; it read "Not recorded" until
     *  the save (review round 2). */
    @Test fun anOpenJoinedFileHoldsItsCallAndTheCallsBegunSince() {
        val joined = Recorded(t, false, -1, joined = true, open = true)
        val waiting = Call(t + 60_000, true, 20)
        // Its own call up since before the revive: not in the log yet.
        assertEquals(setOf(waiting), accounted(listOf(joined), waiting))
        val ownLogged = Call(t - 300_000, true, 320)
        assertEquals(setOf(ownLogged, waiting), accounted(listOf(joined), ownLogged, waiting))
        // Closed, it holds only the call it began in (holds), as before.
        assertEquals(setOf(ownLogged), accounted(listOf(joined.copy(open = false)), ownLogged, waiting))
    }

    @Test fun aClosedFileHoldsTheCallsBegunDuringItsCallsDownTheChain() {
        val closed = Recorded(t, true, -1)
        val own = Call(t - 20_000, true, 120) // rung 20 s, then 2 minutes
        val second = Call(t + 60_000, true, 300) // rang during it
        val third = Call(t + 300_000, false, 30) // began during the second, the first over
        val after = Call(t + 360_000 + CallMatch.AFTER_MS + 1, false, 30) // the last over, and its slack
        assertEquals(setOf(own, second, third), accounted(listOf(closed), own, second, third, after))
        // A call's length leaves its ring or its dialling out: AFTER_MS past it.
        val atTheSlack = Call(t - 20_000 + 120_000 + CallMatch.AFTER_MS, false, 10)
        assertEquals(setOf(own, atTheSlack), accounted(listOf(closed), own, atTheSlack))
        // Joined mid-call: its way a guess, it holds only the call it began in.
        assertEquals(setOf(own), accounted(listOf(closed.copy(startMillis = t + 10_000, joined = true)), own, second))
    }

    @Test fun theRecordersOpenFileIsMarkedOpen() {
        val open = "jemrec_rec_${t + 5}_out.dat"
        assertEquals(
            listOf(Recorded(t, true, -1), Recorded(t + 5, false, -1, open = true)),
            CallMatch.pendingRecorded(listOf("jemrec_rec_${t}_in.dat", open), listOf(open)),
        )
    }

    @Test fun theRecordersFilesAsTheLedgerWouldHaveThem() {
        assertEquals(
            listOf(Recorded(t, true, -1), Recorded(t + 1, false, -1)),
            CallMatch.pendingRecorded(
                listOf(
                    "jemrec_rec_${t}_in.dat",
                    "jemrec_rec_${t + 1}_msg100_out.dat",
                    "jemrec_rec_${t + 2}_voip-com.whatsapp.dat",
                    "jemrec_rec_${t + 3}_in_voip-com.google.android.apps.tachyon.dat",
                    "not_a_recording.dat",
                ),
            ),
        )
    }
}
