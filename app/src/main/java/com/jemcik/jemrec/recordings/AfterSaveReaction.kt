package com.jemcik.jemrec.recordings

import android.content.Context
import android.util.Log
import com.jemcik.jemrec.calls.AfterCall
import com.jemcik.jemrec.calls.CallLedger
import com.jemcik.jemrec.calls.MissedCallNotice
import com.jemcik.jemrec.calls.MissedCalls
import com.jemcik.jemrec.recordings.RecordingSaver.Outcome
import com.jemcik.jemrec.rethrowingCancellation

/**
 * Do what [by]'s row of the table (AfterSave.row) says for [outcome] of
 * [recfile], a call [incoming] or not; [tell] is how the user hears that a
 * call went unrecorded - the hang-up's own notification says so as well
 * (CallMonitorService). Blocking: the after-call notice decodes the file.
 * [alertUp]: "Call not recorded" posted already by this call's reaction.
 * [call]: every recording of the call saved, this one among them - its
 * notice is the call's (reactToCall); null, this one alone.
 * True when this row told.
 */
internal suspend fun AfterSave.react(
    context: Context,
    outcome: Outcome,
    recfile: String,
    incoming: Boolean,
    by: AfterSave.Collector,
    alertUp: Boolean = false,
    call: List<Outcome.Saved>? = null,
    tell: (String) -> Unit,
): Boolean {
    val row = row(kindOf(outcome), by)
    if (row.failing == AfterSave.Failing.CLEAR) RecordingSaver.noLongerFailing(context, recfile)
    row.log?.let { line -> if (row.warn) Log.w(TAG, line(recfile)) else Log.i(TAG, line(recfile)) }
    // Saved after all: a failure told of this file goes (review round 15:
    // "Call not recorded" stayed up after a later collection saved it).
    if (outcome is Outcome.Saved) AfterCall.savedAfterAll(context, recfile)
    // Dropped: never to be saved, so no longer among them either (review
    // round 19). Not Gone - another collector's save, whose own
    // savedAfterAll takes it out and the alert down - nor Busy.
    if (outcome is Outcome.Empty || outcome in DROPPED) AfterCall.neverSaved(context, recfile)
    if (row.notice && outcome is Outcome.Saved) {
        // The saved part's own call - with call waiting, the last of them -
        // not the recording's.
        runCatching { AfterCall.saved(context, outcome, outcome.incoming, outcome.startMillis, call ?: listOf(outcome)) }
            .onFailure { Log.w(TAG, "${by.tag}: after-call notice failed", it) }
    }
    if (row.missedCheck) {
        runCatching { MissedCalls.check(context) }.rethrowingCancellation()
            .onFailure { Log.w(TAG, "${by.tag}: missed-call check failed", it) }
    }
    // What a failure told is about: taken down if it is saved after all.
    if (row.tell != null) {
        AfterCall.notRecordedAbout(context, recfile, retried = row.tell == AfterSave.Tell.REASON, upAlready = alertUp)
    }
    when (row.tell) {
        AfterSave.Tell.REASON -> tell((outcome as Outcome.Failed).reason)
        AfterSave.Tell.NO_AUDIO -> tell(AfterCall.NO_AUDIO)
        AfterSave.Tell.GREETING_FAILED -> tell(AfterCall.GREETING_FAILED)
        null -> Unit
    }
    // After the recorder's copy is gone (the save deleted it): the call
    // reads "Not recorded" before the note and after it, the note being one
    // of no call audio, not a recording (CallLedger). Each call the file
    // held, as the saver found it: a part joined mid-call by its call's
    // start and way, not its own start and the recorder's guess; a
    // messenger's none, no phone call's (the review of round 5).
    if (row.noteEmpty) {
        (outcome as? Outcome.Empty)?.calls?.forEach { CallLedger.noteNoAudio(context, it.startMillis, it.incoming, it.callAt) }
    }
    if (row.missedCall) {
        // Just ended at the hang-up: its call-log entry may not be written yet.
        val tries = if (by == AfterSave.Collector.HANG_UP) RecordingSaver.IDENTIFY_TRIES else 1
        runCatching { MissedCallNotice.post(context, recfile, tries) }.rethrowingCancellation()
            .onFailure { Log.w(TAG, "${by.tag}: missed-call notice failed", it) }
    }
    if (row.failing == AfterSave.Failing.COUNT) RecordingSaver.failedAgain(context, recfile, outcome as Outcome.Failed)
    return row.tell != null
}

/**
 * A call's files saved together (RecordingSaver.saveAll), reacted to as one
 * call: the one told (AfterSave.toldOf) by [by]'s rows, last - its notice is
 * the call's - and the rest by [partBy]'s (PART, a failure said by
 * [partTell]; PART_LATER, said nowhere). Told one by one, an empty part said "Call not recorded" of a call
 * with minutes saved, and the notice was whichever finished last (review
 * rounds 12 to 14). [outcomes]: each file, its way, its outcome.
 */
internal suspend fun AfterSave.reactToCall(
    context: Context,
    outcomes: List<Triple<String, Boolean, Outcome>>,
    own: String?,
    by: AfterSave.Collector,
    tell: (String) -> Unit,
    partBy: AfterSave.Collector = AfterSave.Collector.PART,
    partTell: (String) -> Unit = {},
) {
    if (outcomes.isEmpty()) return
    val told = AfterSave.toldOf(
        outcomes.map { (file, _, outcome) -> Triple(file, kindOf(outcome), (outcome as? Outcome.Saved)?.seconds ?: 0.0) },
        own,
    )
    // Its notice speaks for every part saved (1.4): the one told by - the
    // most audio - had its length alone, and Play and Delete on itself.
    // Every part of its own call, that is: a file the recorder kept through
    // call waiting is saved as one recording per call, its outcome the last
    // (RecordingSaver.write), and a group could tell two calls as one "in
    // 2 parts" (1.4's review round 1, #3; read, not produced). Telecom's
    // call, where one was tracked, says whose each is.
    val toldCall = (outcomes.firstOrNull { it.first == told }?.third as? Outcome.Saved)?.call ?: -1
    val saved = outcomes.mapNotNull { it.third as? Outcome.Saved }
        .filter { toldCall < 0 || it.call < 0 || it.call == toldCall }
    // After a tell the alert is up, listed by Android or not yet (react).
    var posted = false
    outcomes.sortedBy { it.first == told }.forEach { (file, way, outcome) ->
        val said = if (file == told) {
            react(context, outcome, file, way, by, posted, saved, tell)
        } else {
            react(context, outcome, file, way, partBy, posted, tell = partTell)
        }
        posted = posted || said
    }
    // Another call's recordings, left out above, are told as that call's,
    // after this one's notice: an earlier call only if silent
    // (AfterCall.Call.earlier), a later one as the last call. Grouped as
    // one call's until 1.14; left out, never told at all. Both collectors
    // that tell a call show a saved one's notice (AfterSave.row).
    outcomes.mapNotNull { it.third as? Outcome.Saved }.filterNot { it in saved }.groupBy { it.call }.values.forEach { other ->
        val last = other.maxBy { it.startMillis }
        runCatching { AfterCall.saved(context, last, last.incoming, last.startMillis, other) }
            .onFailure { Log.w(TAG, "${by.tag}: after-call notice failed", it) }
    }
}

/** What ends a file unsaved, its copy dropped from the recorder. */
private val DROPPED = setOf(Outcome.Skipped, Outcome.NotAnswered, Outcome.GreetingHangUp)

internal fun kindOf(outcome: Outcome): AfterSave.Kind = when (outcome) {
    is Outcome.Saved -> AfterSave.Kind.SAVED
    is Outcome.Empty -> AfterSave.Kind.EMPTY
    Outcome.Gone -> AfterSave.Kind.GONE
    Outcome.Busy -> AfterSave.Kind.BUSY
    Outcome.Skipped -> AfterSave.Kind.SKIPPED
    Outcome.NotAnswered -> AfterSave.Kind.NOT_ANSWERED
    Outcome.GreetingHangUp -> AfterSave.Kind.GREETING_HANG_UP
    Outcome.GreetingFailed -> AfterSave.Kind.GREETING_FAILED
    is Outcome.Failed -> AfterSave.Kind.FAILED
}

private const val TAG = "JemRec"
