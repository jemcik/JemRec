package com.jemcik.jemrec.recordings

import com.jemcik.jemrec.calls.CallLedger.Recorded
import com.jemcik.jemrec.calls.CallTracking.Tracked
import com.jemcik.jemrec.calls.CoverageHistory.State
import com.jemcik.jemrec.recordings.SavePlan.Drop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the saver decides before it fetches a recording, and how it cuts a kept one. */
class SavePlanCutTest {

    private val t = 1_795_000_000_000L
    private fun file(tag: String = "") = DaemonFile.parse("jemrec_rec_${t}${tag}_in.dat")

    @Test fun aRecordingIsDroppedByTheLedgerFirstThenByItsMessage() {
        val accounted = listOf(Recorded(t, true, 30))
        assertEquals(Drop.DUPLICATE, SavePlan.drop(file("_msgfail"), t, accounted))
        assertEquals(Drop.GREETING_FAILED, SavePlan.drop(file("_msgfail"), t, emptyList()))
        assertEquals(Drop.GREETING_HANG_UP, SavePlan.drop(file("_msgnone"), t, emptyList()))
        assertNull(SavePlan.drop(file("_msg100"), t, emptyList()))
        // The answering machine's test call: nothing to keep - unless noted
        // already, a delete that did not get through (1.16.1).
        assertEquals(Drop.TEST_CALL, SavePlan.drop(file("_test41250"), t, emptyList()))
        assertEquals(Drop.DUPLICATE, SavePlan.drop(file("_test41250"), t, accounted))
        assertNull(SavePlan.drop(file(), t, listOf(Recorded(t + 1, true, 30))))
    }

    /** The fate a file's name carries, apart from the ledger: what the
     *  hang-up asks before it drops a file as switched off. */
    @Test fun aFileNamesItsFateWhateverTheLedgerSays() {
        assertEquals(Drop.GREETING_FAILED, SavePlan.fateInName(file("_msgfail")))
        assertEquals(Drop.GREETING_HANG_UP, SavePlan.fateInName(file("_msgnone")))
        assertEquals(Drop.TEST_CALL, SavePlan.fateInName(file("_test41250")))
        assertNull(SavePlan.fateInName(file("_msg100")))
        assertNull(SavePlan.fateInName(file()))
    }

    /** A recording dropped as switched off, noted as a save notes its
     *  parts: the own call from the file's start, another from its answer,
     *  each to Telecom's end (the review of round 5's fixes). */
    @Test fun aSwitchedOffDropIsNotedCallByCallToTelecomsEnd() {
        // Rang 5 s, answered, call waiting's second call answered at 25 s.
        val own = Tracked(t - 2_000, true, null, listOf(t + 5_000), t + 60_000)
        val second = Tracked(t + 20_000, false, null, listOf(t + 25_000), t + 50_000)
        assertEquals(
            listOf(Recorded(t, true, 60), Recorded(t + 25_000, false, 25)),
            SavePlan.switchedOffNotes(listOf(own, second), t, joined = false),
        )
        // Never answered: 0 s, as the saver notes it (NotAnswered) - its
        // dialling held a redial seconds after it.
        assertEquals(
            listOf(Recorded(t, false, 0)),
            SavePlan.switchedOffNotes(listOf(Tracked(t - 1_000, false, null, emptyList(), t + 30_000)), t, joined = false),
        )
        // Telecom has not said the end yet (the hang-up): to [until].
        assertEquals(
            listOf(Recorded(t, true, 70)),
            SavePlan.switchedOffNotes(listOf(own.copy(endedAt = 0)), t, joined = false, until = t + 70_000),
        )
    }

    /** Joined mid-call: from the revive, not the answer - noted from the
     *  answer, its span ran twenty minutes past the call's end and held
     *  calls after it - each by its call's start (the review of round 5's
     *  fixes; as for a call left out, review round 14). */
    @Test fun aJoinedDropIsNotedFromTheReviveByItsCallsStart() {
        val revive = t
        // Answered, put on hold for a second call, taken off hold before the
        // revive - the last made active, so the file's own; the second
        // taken off hold again a minute into the file, so in it too. As
        // callsIn gives them, so the input cannot drift from it.
        val own = Tracked(t - 20 * 60_000, true, null, listOf(t - 20 * 60_000 + 5_000, t - 3 * 60_000), t + 10 * 60_000)
        val held = Tracked(t - 5 * 60_000, false, null, listOf(t - 4 * 60_000, t + 60_000), t + 2 * 60_000)
        val tracked = com.jemcik.jemrec.calls.CallTracking.callsIn(listOf(own, held), revive, false, joined = true)
        assertEquals(listOf(own, held), tracked)
        assertEquals(
            listOf(Recorded(revive, true, 600, callAt = own.id), Recorded(revive + 1_000, false, 119, callAt = held.id)),
            SavePlan.switchedOffNotes(tracked, revive, joined = true),
        )
    }

    @Test fun switchedOffIsWhatTheSwitchWasWhenTelecomSaysTheCallEnded() {
        val history = listOf(0L to State.AUTOMATIC, t + 10_000 to State.OFF)
        fun call(ended: Long) = listOf(Tracked(t, true, null, listOf(t), ended))
        assertTrue(SavePlan.switchedOff(call(t + 20_000), history))
        assertFalse(SavePlan.switchedOff(call(t + 5_000), history))
        assertFalse("not ended", SavePlan.switchedOff(call(0), history))
        assertFalse("no account", SavePlan.switchedOff(emptyList(), history))
        assertFalse("no history", SavePlan.switchedOff(call(t + 20_000), emptyList()))
        val onAgain = history + (t + 15_000 to State.AUTOMATIC)
        assertFalse("on again before the end", SavePlan.switchedOff(call(t + 20_000), onAgain))
        // Start fresh is no Off: what a recorder it could not stop goes on
        // recording is kept.
        val startedFresh = listOf(0L to State.AUTOMATIC, t + 10_000 to State.SETUP)
        assertFalse("setup undone", SavePlan.switchedOff(call(t + 20_000), startedFresh))
        assertFalse("setup undone", SavePlan.offAt(startedFresh, t + 20_000))
    }

    private val own = RecordingSaver.Part("own.ogg", true, t, listOf(0L until 500L))
    private val waiting = RecordingSaver.Part("waiting.ogg", true, t + 10_000, listOf(500L until 750L))
    private val tracked = listOf(Tracked(t - 10_000, true, null, listOf(t), t + 20_000, clockOffset = 42))

    @Test fun aCallIsWrittenAsDecidedOnTheClocksOffset() {
        val cut = SavePlan.cut(SavePlan.Decision.Save(listOf(own), emptyList()), file(), t, tracked)
        assertEquals(listOf(own), cut.parts)
        assertFalse(cut.message)
        assertEquals(42L, cut.clockOffset)
        assertFalse(cut.fromFirst)
        assertEquals(listOf(0L until Long.MAX_VALUE), cut.orWhole!!.packets)
        assertEquals(0, cut.notKept)
    }

    @Test fun aMessageKeepsItsOwnCallFromItsStartAndCounts() {
        val cut = SavePlan.cut(SavePlan.Decision.Save(listOf(own, waiting), emptyList()), file("_msg2000"), t, tracked)
        assertEquals(listOf(100L until 500L), cut.parts.single().packets)
        assertEquals("own.ogg", cut.parts.single().name)
        assertTrue(cut.message)
        assertNull(cut.clockOffset)
        // Reckoned from the first packet's stamp, as its start was.
        assertTrue(cut.fromFirst)
        assertNull(cut.orWhole)
        assertEquals(1, cut.notKept)
    }

    @Test fun aCallTakenOverIsTrimmedButNoMessage() {
        val cut = SavePlan.cut(SavePlan.Decision.Save(listOf(own, waiting), emptyList()), file("_from2000"), t, tracked)
        assertEquals(listOf(listOf(100L until 500L), listOf(500L until 750L)), cut.parts.map { it.packets })
        assertFalse(cut.message)
        assertNull(cut.clockOffset)
        assertTrue(cut.fromFirst)
        assertNull(cut.orWhole)
        assertEquals(0, cut.notKept)
    }

    // A trimmed part is told of with its own call's notices alone
    // (AfterSave.reactToCall), so the cut keeps whose call it is.
    @Test fun aTrimmedPartKeepsItsCall() {
        val joined = RecordingSaver.Part("own.ogg", true, t, listOf(0L until 500L), callAt = t - 10_000, call = 7)
        val other = RecordingSaver.Part("waiting.ogg", true, t + 10_000, listOf(500L until 750L), call = 8)
        for (tag in listOf("_from2000", "_msg2000")) {
            val parts = SavePlan.cut(SavePlan.Decision.Save(listOf(joined, other), emptyList()), file(tag), t, tracked).parts
            assertEquals(tag, listOf(7L, 8L).take(parts.size), parts.map { it.call })
            assertEquals(tag, t - 10_000, parts.first().callAt)
        }
    }
}
