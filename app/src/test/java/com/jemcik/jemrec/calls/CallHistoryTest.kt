package com.jemcik.jemrec.calls

import android.net.Uri
import android.provider.CallLog
import com.jemcik.jemrec.calls.CallHistory.Kind
import com.jemcik.jemrec.calls.CallHistory.Logged
import com.jemcik.jemrec.calls.CallHistory.Status
import com.jemcik.jemrec.calls.CoverageHistory.State
import com.jemcik.jemrec.recordings.PlacesAnswered
import com.jemcik.jemrec.recordings.Recording
import com.jemcik.jemrec.recordings.RecordingStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.util.Date

/** What the Calls tab says about each call, and what it must not claim. */
class CallHistoryTest {

    private val uri: Uri = Mockito.mock(Uri::class.java)
    private val t = 1_795_000_000_000L
    private val minute = 60_000L

    private fun rec(at: Long, incoming: Boolean = true, seconds: Long = 120) = Recording(
        name = RecordingStore.nameFor(Date(at), incoming), uri = uri, whenLabel = "", incoming = incoming,
        durationLabel = "", sizeLabel = "", durationMillis = seconds * 1000,
    )

    private fun call(at: Long, kind: Kind = Kind.INCOMING, seconds: Int = 120, logged: Long = 0L) =
        Logged(at, seconds, kind, "Someone", "+100", logged = logged)

    private fun classify(
        calls: List<Logged>,
        recordings: List<Recording> = emptyList(),
        trashed: List<Recording> = emptyList(),
        ledger: List<CallLedger.Recorded> = emptyList(),
        history: List<Pair<Long, State>> = listOf(0L to State.AUTOMATIC),
        skipped: List<CallLedger.Recorded> = emptyList(),
        now: Long = t + minute,
        answered: PlacesAnswered = PlacesAnswered(),
    ) = CallHistory.classify(calls, recordings, trashed, CallLedger.Ledger(ledger, emptySet(), skipped), history, now, answered = answered)

    @Test fun aRecordedCallPlays() {
        // Rang 20 s before it was answered and the recording began.
        val recording = rec(t + 20_000)
        val result = classify(listOf(call(t)), recordings = listOf(recording)).single()
        assertEquals(Status.RECORDED, result.status)
        assertEquals(recording, result.recording)
    }

    @Test fun aMissedCallJustBeforeNeverStealsTheAnsweredOnesRecording() {
        val missed = call(t, Kind.MISSED, seconds = 0)
        val answered = call(t + minute)
        val recording = rec(t + minute + 10_000)
        val result = classify(listOf(missed, answered), recordings = listOf(recording))
        assertEquals(Status.RECORDED, result.single { it.kind == Kind.INCOMING }.status)
        val m = result.single { it.kind == Kind.MISSED }
        assertEquals(Status.NOT_CONNECTED, m.status)
        assertNull(m.recording)
    }

    @Test fun twoAnsweredCallsAMinuteApartEachKeepTheirOwn() {
        val first = call(t)
        val second = call(t + minute)
        val r1 = rec(t + 5_000)
        val r2 = rec(t + minute + 5_000)
        val result = classify(listOf(first, second), recordings = listOf(r1, r2))
        assertEquals(r1, result.single { it.at == t }.recording)
        assertEquals(r2, result.single { it.at == t + minute }.recording)
    }

    @Test fun aCallTakenOverAndRecordedShowsItsMessage() {
        // Ask first: the message up to the takeover, and the rest of the call
        // recorded at the prompt - two recordings of one call, the list newest
        // first. The one shown is the message, which the user did not hear.
        val message = rec(t + 20_000).copy(message = true)
        val rest = rec(t + 50_000)
        assertEquals(message, classify(listOf(call(t)), recordings = listOf(rest, message)).single().recording)
    }

    @Test fun anOutgoingCallNobodyAnsweredIsNotARecordingQuestion() {
        assertEquals(Status.NOT_CONNECTED, classify(listOf(call(t, Kind.OUTGOING, seconds = 0))).single().status)
    }

    @Test fun aCallInTheTrashSaysSo() {
        assertEquals(Status.IN_TRASH, classify(listOf(call(t)), trashed = listOf(rec(t + 5_000))).single().status)
    }

    @Test fun aRecordingDeletedForGoodIsStillKnownForAWeek() {
        val ledger = listOf(CallLedger.Recorded(t + 5_000, true, 115))
        assertEquals(Status.DELETED, classify(listOf(call(t)), ledger = ledger).single().status)
    }

    /** The same with a place that did not answer - a chosen folder lost,
     *  MediaStore silent - noted before 1.19.1, with no place: the recording
     *  may be there still, so it is out of reach, not deleted (1.19's lows,
     *  E1). */
    @Test fun aRecordingMissingWhileAPlaceDidNotAnswerIsOutOfReach() {
        val ledger = listOf(CallLedger.Recorded(t + 5_000, true, 115))
        assertEquals(Status.OUT_OF_REACH, classify(listOf(call(t)), ledger = ledger, answered = PlacesAnswered(folder = false)).single().status)
    }

    /** Noted with its place since 1.19.1: by that place's answer alone. One
     *  saved in the standard folder, gone from it, is deleted while the
     *  chosen folder is silent; one saved in the folder is out of reach. */
    @Test fun aRecordingMissingIsReadByItsOwnPlace() {
        val inStandard = listOf(CallLedger.Recorded(t + 5_000, true, 115, place = "media"))
        val inApp = listOf(CallLedger.Recorded(t + 5_000, true, 115, place = "app"))
        val folderSilent = PlacesAnswered(folder = false)
        assertEquals(Status.DELETED, classify(listOf(call(t)), ledger = inStandard, answered = folderSilent).single().status)
        assertEquals(Status.DELETED, classify(listOf(call(t)), ledger = inApp, answered = PlacesAnswered(folder = false, standard = false)).single().status)
        assertEquals(Status.OUT_OF_REACH, classify(listOf(call(t)), ledger = inStandard, answered = PlacesAnswered(standard = false)).single().status)
    }

    /** Deleted for good by JemRec: deleted, whatever place answers now -
     *  its folder no longer the one chosen (1.19.1's review, round 2). */
    @Test fun aRecordingMarkedGoneIsDeletedWhereverItWas() {
        val gone = listOf(CallLedger.Recorded(t + 5_000, true, 115, place = PlacesAnswered.GONE))
        assertEquals(Status.DELETED, classify(listOf(call(t)), ledger = gone, answered = PlacesAnswered(folder = false, standard = false)).single().status)
    }

    /** A call in two parts, one where it may be still: not said deleted. */
    @Test fun aCallWithAPartOutOfReachIsOutOfReach() {
        val ledger = listOf(
            CallLedger.Recorded(t + 5_000, true, 50, place = "media"),
            CallLedger.Recorded(t + 60_000, true, 60, place = "media", callAt = t),
            CallLedger.Recorded(t + 125_000, true, 60, place = null, callAt = t),
        )
        assertEquals(Status.OUT_OF_REACH, classify(listOf(call(t, seconds = 190)), ledger = ledger, answered = PlacesAnswered(folder = false)).single().status)
    }

    @Test fun aCallWithNoCallAudioIsNotRecordedNotDeleted() {
        // Its notice said no call audio came through: "Not recorded", in
        // red, and run the self-test - never "Recording deleted" (1.16.1).
        val ledger = CallLedger.Ledger(emptyList(), emptySet(), noAudio = listOf(CallLedger.Recorded(t + 5_000, true, 0)))
        fun status(mode: State, seconds: Int = 120) = CallHistory.classify(
            listOf(call(t, seconds = seconds)), emptyList(), emptyList(), ledger, listOf(0L to mode), t + minute,
        ).single().status
        assertEquals(Status.NOT_RECORDED, status(State.AUTOMATIC))
        // In Ask first too: the user said Record, and no call audio came
        // (review round 2: it read "Ask first, not recorded").
        assertEquals(Status.NOT_RECORDED, status(State.ASK_FIRST))
        assertEquals(Status.NOT_RECORDED, status(State.ASK_FIRST, seconds = MissedCalls.MIN_SECONDS - 1))
    }

    @Test fun aCallTheRulesLeftOutSaysSo() {
        val skipped = listOf(CallLedger.Recorded(t + 5_000, true, 115))
        assertEquals(Status.SKIPPED, classify(listOf(call(t)), skipped = skipped).single().status)
    }

    @Test fun pastTheLedgersWeekAMissingRecordingIsNotCalledMissed() {
        // Deleted or left out more than a week ago looks exactly like missed:
        // the ledger that told them apart has let it go.
        val now = t + CallLedger.KEEP_MS + minute
        assertEquals(Status.NO_RECORDING, classify(listOf(call(t)), now = now).single().status)
        assertEquals(Status.NOT_RECORDED, classify(listOf(call(now - minute)), now = now).single().status)
    }

    @Test fun aCallTooShortToCountSaysThat() {
        assertEquals(
            Status.TOO_SHORT,
            classify(listOf(call(t, seconds = MissedCalls.MIN_SECONDS - 1))).single().status,
        )
    }

    @Test fun theSwitchAtTheTimeExplainsTheRest() {
        val history = listOf(t - 3 * minute to State.AUTOMATIC, t - 2 * minute to State.OFF, t - minute to State.ASK_FIRST)
        // Calls of 10 s: one still up as the switch went off says so
        // (aCallDuringWhichRecordingWasSwitchedOffSaysSo).
        fun at(time: Long) = classify(listOf(call(time, seconds = 10)), history = history).single().status
        assertEquals(Status.NOT_RECORDED, at(t - 170_000))
        assertEquals(Status.RECORDING_OFF, at(t - 90_000))
        assertEquals(Status.ASK_FIRST, at(t))
    }

    /** Phone calls switched off (PhoneCallsSetting): neither missed nor off. */
    @Test fun aCallWithPhoneCallsSwitchedOffSaysSo() {
        // Rang for 30 s, then 120 s of talk, its row written as it ended.
        fun status(vararg history: Pair<Long, State>, recordings: List<Recording> = emptyList(), kind: Kind = Kind.INCOMING) =
            classify(
                listOf(call(t, kind, seconds = 120, logged = t + 150_000)), recordings = recordings, history = history.toList(),
            ).single().status
        assertEquals(Status.PHONE_CALLS_OFF, status(0L to State.PHONE_CALLS_OFF))
        // Switched on during it: the recorder decided at its start.
        assertEquals(Status.PHONE_CALLS_OFF, status(0L to State.PHONE_CALLS_OFF, t + 60_000 to State.AUTOMATIC))
        // Off while it rang, before a recording began - and in Ask first,
        // which asked or not, as it says of itself.
        assertEquals(Status.PHONE_CALLS_OFF, status(0L to State.AUTOMATIC, t + 5_000 to State.PHONE_CALLS_OFF))
        assertEquals(Status.ASK_FIRST, status(0L to State.ASK_FIRST, t + 5_000 to State.PHONE_CALLS_OFF))
        // Off during the talk: its recording goes on, so nothing kept is a
        // loss. And a call out was dialled, and begun, before the switch.
        assertEquals(Status.NOT_RECORDED, status(0L to State.AUTOMATIC, t + 40_000 to State.PHONE_CALLS_OFF))
        assertEquals(Status.NOT_RECORDED, status(0L to State.AUTOMATIC, t + 5_000 to State.PHONE_CALLS_OFF, kind = Kind.OUTGOING))
        // Off, then JemRec off: off is the last word.
        assertEquals(Status.RECORDING_OFF, status(0L to State.AUTOMATIC, t + 5_000 to State.PHONE_CALLS_OFF, t + 6_000 to State.OFF))
        // A recording under way as they were switched off is kept, and a
        // message the machine took is one too.
        assertEquals(
            Status.RECORDED,
            status(0L to State.AUTOMATIC, t + 60_000 to State.PHONE_CALLS_OFF, recordings = listOf(rec(t + 5_000))),
        )
    }

    /** After Start fresh, until setup is done again: not owed, so not red,
     *  and not switched off. Cut by it, the same, read at the call's end as
     *  offAtEnd reads an off: a loss more than that slack before it stays
     *  red, and a call begun off or in Ask first reads as that. */
    @Test fun aCallWhileSetupWasUndoneHasNoRecordingInGrey() {
        fun status(history: List<Pair<Long, State>>, logged: Long = 0L) =
            classify(listOf(call(t, seconds = 120, logged = logged)), history = history).single().status
        val end = t + 120_000
        assertEquals(Status.NO_RECORDING, status(listOf(0L to State.AUTOMATIC, t - 60_000 to State.SETUP)))
        // Cut by Start fresh, nothing kept: grey too.
        assertEquals(Status.NO_RECORDING, status(listOf(0L to State.AUTOMATIC, t + 60_000 to State.SETUP)))
        // No stamp: the log's end may be the ring's, so within the slack.
        assertEquals(Status.NO_RECORDING, status(listOf(0L to State.AUTOMATIC, end + 5_000 to State.SETUP)))
        // Cut, and still up when setup is done again: the recorder then
        // joins it, so nothing kept is a loss, in red.
        assertEquals(
            Status.NOT_RECORDED,
            status(listOf(0L to State.AUTOMATIC, t + 30_000 to State.AUTOMATIC, t + 30_001 to State.SETUP, t + 90_000 to State.AUTOMATIC)),
        )
        // Done after the call: a loss of JemRec's, in red.
        assertEquals(Status.NOT_RECORDED, status(listOf(0L to State.AUTOMATIC, end + CallMatch.AFTER_MS + 1 to State.SETUP)))
        // Stamped: its end is known, no slack.
        assertEquals(Status.NOT_RECORDED, status(listOf(0L to State.AUTOMATIC, end + 1 to State.SETUP), logged = end))
        // Switched off during it, then Start fresh: switched off, first.
        // Start fresh while off notes the off again (the mode set, the
        // switch still off), the on, then the setup undone.
        fun freshWhileOff(at: Long) = listOf(at to State.OFF, at + 1 to State.AUTOMATIC, at + 2 to State.SETUP)
        assertEquals(
            Status.RECORDING_OFF,
            status(listOf(0L to State.AUTOMATIC, t + 60_000 to State.OFF) + freshWhileOff(end + 5_000)),
        )
        // Begun off, or in Ask first, and cut by it: as it began.
        assertEquals(Status.RECORDING_OFF, status(listOf(0L to State.OFF) + freshWhileOff(t + 60_000)))
        assertEquals(
            Status.ASK_FIRST,
            status(listOf(0L to State.ASK_FIRST, t + 60_000 to State.AUTOMATIC, t + 60_001 to State.SETUP)),
        )
    }

    /** Switched off during an automatic call and still off at its end, with
     *  no drop noted - made before drops were noted (1.16), or no recording
     *  began: it read "Not recorded", in red, by the switch at its start
     *  (review round 2). Off and on again before the call ended, the
     *  recording is kept, and reads as one - or, lost for another reason,
     *  "Not recorded", in red: the switch did not drop it (the review of
     *  round 2's fixes). A drop noted reads by itself
     *  (aRecordingDroppedAsSwitchedOffReadsOffWhateverItsStamp). */
    @Test fun aCallDuringWhichRecordingWasSwitchedOffSaysSo() {
        val history = listOf(0L to State.AUTOMATIC, t + 60_000 to State.OFF)
        assertEquals(Status.RECORDING_OFF, classify(listOf(call(t, seconds = 120)), history = history).single().status)
        // Its log's end, the ring or the dialling left out: AFTER_MS on.
        assertEquals(
            Status.RECORDING_OFF,
            classify(listOf(call(t, seconds = 40)), history = history).single().status,
        )
        // Switched off after the call: not its business.
        val after = listOf(0L to State.AUTOMATIC, t + 120_000 + CallMatch.AFTER_MS + 1 to State.OFF)
        assertEquals(Status.NOT_RECORDED, classify(listOf(call(t, seconds = 120)), history = after).single().status)
        val toggled = listOf(0L to State.AUTOMATIC, t + 30_000 to State.OFF, t + 40_000 to State.AUTOMATIC)
        assertEquals(
            Status.RECORDED,
            classify(listOf(call(t)), recordings = listOf(rec(t + 5_000)), history = toggled).single().status,
        )
        assertEquals(Status.NOT_RECORDED, classify(listOf(call(t)), history = toggled).single().status)
        // A ring of 50 s: its row's stamp is its end, past the log's by the
        // ring - off during the ring, after the log's end and its slack, is
        // off at the end (the review of round 3's fixes).
        val inTheRing = listOf(0L to State.AUTOMATIC, t + 40_000 + 40_000 to State.OFF)
        assertEquals(
            Status.RECORDING_OFF,
            classify(listOf(call(t, seconds = 40, logged = t + 90_000)), history = inTheRing).single().status,
        )
        // Unstamped, the log's end and its slack: that off is after them.
        assertEquals(Status.NOT_RECORDED, classify(listOf(call(t, seconds = 40)), history = inTheRing).single().status)
        // Stamped, no slack after it: off and on again just after a call
        // with nothing recorded is not why (the review of round 5).
        val justAfter = listOf(
            0L to State.AUTOMATIC, t + 90_000 + 5_000 to State.OFF, t + 90_000 + 15_000 to State.AUTOMATIC,
        )
        assertEquals(
            Status.NOT_RECORDED,
            classify(listOf(call(t, seconds = 40, logged = t + 90_000)), history = justAfter).single().status,
        )
        // A stamp at the log's end itself is a stamp: no slack either (the
        // review of round 5's fixes).
        val atTheLogsEnd = listOf(
            0L to State.AUTOMATIC, t + 40_000 + 5_000 to State.OFF, t + 40_000 + 15_000 to State.AUTOMATIC,
        )
        assertEquals(
            Status.NOT_RECORDED,
            classify(listOf(call(t, seconds = 40, logged = t + 40_000)), history = atTheLogsEnd).single().status,
        )
        // Unstamped, the same off within the slack after the log's end: off.
        val justAfterTheLog = listOf(0L to State.AUTOMATIC, t + 40_000 + 5_000 to State.OFF)
        assertEquals(Status.RECORDING_OFF, classify(listOf(call(t, seconds = 40)), history = justAfterTheLog).single().status)
    }

    @Test fun beforeTheHistoryBeganNothingIsGuessed() {
        val history = listOf(t to State.AUTOMATIC)
        assertEquals(Status.NO_RECORDING, classify(listOf(call(t - minute)), history = history).single().status)
    }

    /** A redial 20 s after the call before's logged end: its recording is
     *  its own, not the call before's - whose own was deleted - which it
     *  played, RECORDED (review round 12). */
    @Test fun aRedialsRecordingIsNotTheCallBefores() {
        val before = call(t, Kind.OUTGOING)
        val redial = call(t + 140_000, Kind.OUTGOING)
        val recording = rec(t + 140_000 + 2_000, incoming = false)
        val result = classify(listOf(before, redial), recordings = listOf(recording), now = t + 10 * minute)
        assertEquals(recording, result.single { it.at == redial.at }.recording)
        assertNull(result.single { it.at == t }.recording)
        assertEquals(Status.NOT_RECORDED, result.single { it.at == t }.status)
    }

    /** A part joined mid-call, 5 minutes into its call, plays for it - by
     *  the call's start the ledger has - and a redial's recording does not
     *  take its place (review round 12). */
    @Test fun aJoinedPartPlaysForItsCall() {
        val joinedAt = t + 5 * minute
        val joined = rec(joinedAt, incoming = false).copy(callAt = t)
        val redial = rec(t + 8 * minute, incoming = false)
        val result = classify(
            listOf(call(t, Kind.OUTGOING, seconds = 400), call(t + 8 * minute - 2_000, Kind.OUTGOING)),
            recordings = listOf(redial, joined),
            ledger = listOf(CallLedger.Recorded(joinedAt, false, 100, callAt = t)),
            now = t + 20 * minute,
        )
        assertEquals(joined, result.single { it.at == t }.recording)
        assertEquals(redial, result.single { it.at != t }.recording)
    }

    /** Call waiting at the revive: the held call's part, from its first
     *  packet minutes in, is nearer the waiting call by its own start - it
     *  played on the waiting call's row, that call's own part on none. By
     *  its call's start only (review round 13). */
    @Test fun aJoinedPartIsNeverTakenByItsOwnStart() {
        val held = call(t, seconds = 600)
        val waiting = call(t + 170_000, seconds = 90)
        val heldPart = rec(t + 300_000, seconds = 60).copy(callAt = t)
        val waitingPart = rec(t + 180_000, seconds = 50).copy(callAt = t + 170_000)
        val result = classify(
            listOf(held, waiting),
            recordings = listOf(heldPart, waitingPart),
            ledger = listOf(
                CallLedger.Recorded(t + 300_000, true, 60, callAt = t),
                CallLedger.Recorded(t + 180_000, true, 50, callAt = t + 170_000),
            ),
            now = t + 20 * minute,
        )
        assertEquals(heldPart, result.single { it.at == t }.recording)
        assertEquals(waitingPart, result.single { it.at == waiting.at }.recording)
    }

    /** Call waiting at a revive, tracking off: the part matched to the
     *  waiting call holds the held one's audio too - it plays for that call,
     *  and in the trash says so; it read DELETED, nothing to play (review
     *  round 14). A call over before the revive is not held. */
    @Test fun aHeldCallPlaysTheJoinedPartItIsIn() {
        val held = call(t, seconds = 400)
        val waiting = call(t + 100_000, Kind.OUTGOING, seconds = 60)
        val before = call(t - 200_000, seconds = 150)
        val part = rec(t + 120_000, incoming = false, seconds = 100).copy(callAt = t + 100_000)
        val ledger = listOf(CallLedger.Recorded(t + 120_000, false, 100, callAt = t + 100_000))
        val result = classify(listOf(held, waiting, before), recordings = listOf(part), ledger = ledger, now = t + 20 * minute)
        assertEquals(part, result.single { it.at == t }.recording)
        assertEquals(part, result.single { it.at == waiting.at }.recording)
        assertNull(result.single { it.at == before.at }.recording)
        val binned = classify(listOf(held), trashed = listOf(part), ledger = ledger, now = t + 20 * minute).single()
        assertEquals(Status.IN_TRASH, binned.status)
    }

    /** Saved in another time zone, its name's time hours off: matched by
     *  the start the saver noted (review round 13). */
    @Test fun aRecordingIsMatchedByItsNotedStartNotItsName() {
        val recording = rec(t + 2 * 60 * minute).copy(startUtc = t + 20_000)
        val result = classify(listOf(call(t)), recordings = listOf(recording)).single()
        assertEquals(recording, result.recording)
    }

    @Test fun aCallThatCameInDuringARecordingIsInIt() {
        // Call waiting: an incoming call 30 s into an outgoing recording.
        val outgoing = rec(t, incoming = false, seconds = 300)
        val waiting = call(t + 30_000, Kind.INCOMING)
        val result = classify(listOf(waiting), recordings = listOf(outgoing)).single()
        assertEquals(Status.RECORDED, result.status)
        assertEquals(outgoing, result.recording)
    }

    @Test fun aMessengerRecordingIsNoPhoneCallsRecording() {
        // A Viber call five seconds after the log's outgoing call: somebody
        // else entirely, however close in time.
        val viber = Recording(
            name = "20261020_165705_out_viber.ogg".let { n ->
                java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
                    .format(java.util.Date(t + 5_000)) + n.drop(15)
            },
            uri = uri, whenLabel = "", incoming = false, durationLabel = "", sizeLabel = "",
            durationMillis = 120_000,
        )
        val result = classify(listOf(call(t, Kind.OUTGOING)), recordings = listOf(viber)).single()
        assertNull(result.recording)
    }

    @Test fun theCallLogsTypesMapToKinds() {
        assertEquals(Kind.INCOMING, CallHistory.kindOf(CallLog.Calls.INCOMING_TYPE))
        assertEquals(Kind.OUTGOING, CallHistory.kindOf(CallLog.Calls.OUTGOING_TYPE))
        assertEquals(Kind.MISSED, CallHistory.kindOf(CallLog.Calls.MISSED_TYPE))
        assertEquals(Kind.DECLINED, CallHistory.kindOf(CallLog.Calls.REJECTED_TYPE))
        assertEquals(Kind.BLOCKED, CallHistory.kindOf(CallLog.Calls.BLOCKED_TYPE))
        assertEquals(Kind.OTHER, CallHistory.kindOf(CallLog.Calls.ANSWERED_EXTERNALLY_TYPE))
    }

    /**
     * A reading of the Calls tab while the call's recording is saved: the
     * save publishes the recording, writes the ledger, then has the recorder
     * delete its file; the tab takes the recorder's list and the ledger, then
     * the recordings (CallHistory.before, then RecordingLibrary.read). At
     * every point the save's three steps can fall among the reading's three,
     * the call is PENDING or RECORDED. Read the recordings first, as until
     * 1.16.1, and a save between them gave DELETED - "Recording deleted",
     * with the bin icon, for a second - (the Android 12 and 17 emulators,
     * 2026-12-07).
     */
    @Test fun aReadingDuringTheSaveSaysPendingOrRecorded() {
        val reads = listOf("pending", "ledger", "library")
        val steps = listOf("publish", "ledger write", "delete")
        val seen = mutableSetOf<Status>()
        for (order in merges(reads, steps)) {
            fun before(a: String, b: String) = order.indexOf(a) < order.indexOf(b)
            val held = before("pending", "delete")
            val inLedger = before("ledger write", "ledger")
            val published = before("publish", "library")
            val result = CallHistory.classify(
                listOf(call(t)),
                recordings = if (published) listOf(rec(t + 5_000)) else emptyList(),
                trashed = emptyList(),
                ledger = CallLedger.Ledger(
                    if (inLedger) listOf(CallLedger.Recorded(t + 5_000, true, 115)) else emptyList(), emptySet(), emptyList(),
                ),
                history = listOf(0L to State.AUTOMATIC),
                now = t + minute,
                pending = if (held) CallMatch.pendingRecorded(listOf(recorderFile(t + 5_000))) else emptyList(),
            ).single().status
            seen += result
            assertTrue("${order.joinToString(", ")}: $result", result == Status.PENDING || result == Status.RECORDED)
        }
        assertEquals(setOf(Status.PENDING, Status.RECORDED), seen)
    }

    /** Call waiting: both calls in one file of the recorder's, not saved
     *  yet. Each reads "Recorded, not saved yet" - the second read "Not
     *  recorded", in red, until the save (1.16.1's review). */
    @Test fun callWaitingsOtherCallIsPendingWithItsFile() {
        val first = call(t)
        val second = call(t + 60_000, Kind.OUTGOING, seconds = 30)
        fun statuses(open: Boolean, calls: List<Logged>): List<Status> {
            val file = recorderFile(t + 5_000)
            return CallHistory.classify(
                calls, emptyList(), emptyList(), CallLedger.Ledger(emptyList(), emptySet()),
                listOf(0L to State.AUTOMATIC), t + 10 * minute,
                pending = CallMatch.pendingRecorded(listOf(file), if (open) listOf(file) else emptyList()),
            ).sortedBy { it.at }.map { it.status }
        }
        // The second over, the first still up and its file open: not in the log yet.
        assertEquals(listOf(Status.PENDING), statuses(open = true, listOf(second)))
        // Both over, the file closed and waiting.
        assertEquals(listOf(Status.PENDING, Status.PENDING), statuses(open = false, listOf(first, second)))
    }

    /** A caller hung up during the greeting and called back a minute
     *  later, that call recorded and still up: the first reads what became
     *  of it, not "Recorded, not saved yet" - the open file took it, the
     *  closest call of its way with its own not in the log yet (review
     *  round 2). The same for every status the ledger keeps. */
    @Test fun aFileStillOpenLeavesTheCallBeforeItsOwnStatus() {
        val before = call(t - 2 * minute, seconds = 30)
        val file = recorderFile(t)
        fun status(ledger: CallLedger.Ledger) = CallHistory.classify(
            listOf(before), emptyList(), emptyList(), ledger, listOf(0L to State.AUTOMATIC), t + minute,
            pending = CallMatch.pendingRecorded(listOf(file), listOf(file)),
        ).single().status
        val entry = listOf(CallLedger.Recorded(t - 2 * minute + 5_000, true, 25))
        val none = CallLedger.Ledger(emptyList(), emptySet())
        assertEquals(Status.GREETING_HANGUP, status(none.copy(greetingHangUps = entry)))
        assertEquals(Status.SKIPPED, status(none.copy(skipped = entry)))
        assertEquals(Status.DELETED, status(none.copy(recordings = entry)))
        assertEquals(Status.NOT_RECORDED, status(none))
    }

    /** The callback seconds after a hang-up during the greeting (the review
     *  of round 2's fixes): the call before ended 5 s before the callback's
     *  answer, and read "Recorded, not saved yet" through the callback. By
     *  the stamp of its row, written before the open file began, it is not
     *  the file's; with no stamp, the ledger's fate wins over the guess. */
    @Test fun aCallbackSecondsAfterLeavesTheCallBeforeItsOwnStatus() {
        val file = recorderFile(t)
        fun status(call: Logged, ledger: CallLedger.Ledger = CallLedger.Ledger(emptyList(), emptySet())) =
            CallHistory.classify(
                listOf(call), emptyList(), emptyList(), ledger, listOf(0L to State.AUTOMATIC), t + minute,
                pending = CallMatch.pendingRecorded(listOf(file), listOf(file)),
            ).single().status
        val before = call(t - 30_000, seconds = 5, logged = t - 4_000)
        val hungUp = CallLedger.Ledger(emptyList(), emptySet(), greetingHangUps = listOf(CallLedger.Recorded(t - 10_000, true, 3)))
        assertEquals(Status.GREETING_HANGUP, status(before, hungUp))
        assertEquals(Status.NOT_RECORDED, status(before))
        // No stamp: the span takes it for the open file's, and the fate wins.
        assertEquals(Status.GREETING_HANGUP, status(before.copy(logged = 0L), hungUp))
        assertEquals(Status.PENDING, status(before.copy(logged = 0L)))
        // The open file's own call, in the log a moment before the file
        // closes: "Recorded, not saved yet", a ring of 50 s too.
        assertEquals(Status.PENDING, status(call(t - 20_000, seconds = 30, logged = t + 31_000)))
        assertEquals(Status.PENDING, status(call(t - 50_000, seconds = 10, logged = t + 11_000)))
    }

    /** The call before written again after the open file began - the
     *  answering machine's MissedMark marks its row within about 15 s of
     *  the call, a dialer caches the caller's name (the review of round 3's
     *  fixes): stamped after the file's start, and the ledger's fate wins.
     *  With no fate it reads as the open file's until the file closes - the
     *  limit CallMatch.openOwn states. */
    @Test fun aCallBeforeWrittenAgainAfterTheFileBeganKeepsItsFate() {
        val file = recorderFile(t)
        fun status(call: Logged, ledger: CallLedger.Ledger = CallLedger.Ledger(emptyList(), emptySet())) =
            CallHistory.classify(
                listOf(call), emptyList(), emptyList(), ledger, listOf(0L to State.AUTOMATIC), t + minute,
                pending = CallMatch.pendingRecorded(listOf(file), listOf(file)),
            ).single().status
        val before = call(t - 30_000, seconds = 5, logged = t + 3_000)
        val hungUp = CallLedger.Ledger(emptyList(), emptySet(), greetingHangUps = listOf(CallLedger.Recorded(t - 10_000, true, 3)))
        assertEquals(Status.GREETING_HANGUP, status(before, hungUp))
        assertEquals(Status.PENDING, status(before))
    }

    /** The wall clock stepped back since the file began (network time): the
     *  own call's row stamped before the file's start, and before its own
     *  logged end, which no write at a call's end is. Read by the span, not
     *  the stamp - "Not recorded", in red, for the moment before the file
     *  closes (the review of round 3's fixes). */
    @Test fun aStampBeforeTheRowsOwnEndIsReadByTheSpan() {
        val file = recorderFile(t)
        fun status(call: Logged) = CallHistory.classify(
            listOf(call), emptyList(), emptyList(), CallLedger.Ledger(emptyList(), emptySet()),
            listOf(0L to State.AUTOMATIC), t + minute,
            pending = CallMatch.pendingRecorded(listOf(file), listOf(file)),
        ).single().status
        // Rang 3 s, talked 10 s - ended at t + 10 s - the clock 15 s back
        // by its end.
        assertEquals(Status.PENDING, status(call(t - 3_000, seconds = 10, logged = t + 10_000 - 15_000)))
    }

    /** The same step back under a part joined mid-call, open or closed:
     *  read by the span and its slack, as with no stamp (CallMatch.joinedOwn),
     *  not taken as a row written before the part began. */
    @Test fun aJoinedPartsStampBeforeTheRowsOwnEndIsReadByTheSpan() {
        val file = "jemrec_rec_${t}_joined_in.dat"
        for (open in listOf(listOf(file), emptyList())) {
            val status = CallHistory.classify(
                // Rang 5 s from t - 60 s, talked 70 s - ended at t + 15 s,
                // its log's end t + 10 s - the clock 30 s back by its end:
                // stamped at t - 15 s, before the part began and before the
                // row's own end.
                listOf(call(t - 60_000, seconds = 70, logged = t + 15_000 - 30_000)), emptyList(), emptyList(),
                CallLedger.Ledger(emptyList(), emptySet()), listOf(0L to State.AUTOMATIC), t + minute,
                pending = CallMatch.pendingRecorded(listOf(file), open),
            ).single().status
            assertEquals("open: $open", Status.PENDING, status)
        }
    }

    /** A part joined mid-call, its call's row stamped after it began: the
     *  file's own up to BEFORE_MS past the log's end - a call's length in
     *  the log leaves its ring out, and a ring over AFTER_MS longer than the
     *  talk read red for the moment before the file closed (the review of
     *  round 3's fixes) - and so too once it has closed, until its save
     *  (the review of round 4). */
    @Test fun aJoinedPartsCallWithALongRingIsItsOwn() {
        val file = "jemrec_rec_${t}_joined_in.dat"
        for (open in listOf(listOf(file), emptyList())) {
            fun status(call: Logged) = CallHistory.classify(
                listOf(call), emptyList(), emptyList(), CallLedger.Ledger(emptyList(), emptySet()),
                listOf(0L to State.AUTOMATIC), t + minute,
                pending = CallMatch.pendingRecorded(listOf(file), open),
            ).single().status
            // Rang 70 s from t - 100 s, talked 45 s: its log ends 55 s
            // before the revive, and it ended 15 s after.
            assertEquals("open: $open", Status.PENDING,
                status(call(t - 100_000, seconds = 45, logged = t + 15_000)))
            // Written before the part began: over by then, not its own -
            // with no stamp, by the span and AFTER_MS, as before.
            assertEquals("open: $open", Status.NOT_RECORDED,
                status(call(t - 100_000, seconds = 45, logged = t - 1_000)))
            assertEquals("open: $open", Status.PENDING,
                status(call(t - 60_000, seconds = 45, logged = 0L)))
        }
    }

    /** A call before, its recording deleted, written again after a part
     *  joined mid-call began (a dialer caching its name): the part's guess
     *  takes it for its own, and the fate wins - open or closed, until the
     *  part's save (the review of round 5). */
    @Test fun aFateWinsOverAJoinedPartsGuessOpenOrClosed() {
        val file = "jemrec_rec_${t}_joined_in.dat"
        // Rang at t - 180 s, its recording saved and deleted; ended at
        // t - 120 s, its row written again at t + 30 s.
        val before = call(t - 180_000, seconds = 60, logged = t + 30_000)
        val ledger = CallLedger.Ledger(listOf(CallLedger.Recorded(t - 175_000, true, 55)), emptySet())
        for (open in listOf(listOf(file), emptyList())) {
            val status = CallHistory.classify(
                listOf(before), emptyList(), emptyList(), ledger, listOf(0L to State.AUTOMATIC), t + minute,
                pending = CallMatch.pendingRecorded(listOf(file), open),
            ).single().status
            assertEquals("open: $open", Status.DELETED, status)
        }
    }

    /** A recording dropped as recording was switched off, noted: "Recording
     *  was off" by the drop, whatever its row's stamp says - written again
     *  after the call, the stamp lies past the switch turned on again, and
     *  the call read "Not recorded", in red (the review of round 4). */
    @Test fun aRecordingDroppedAsSwitchedOffReadsOffWhateverItsStamp() {
        val history = listOf(0L to State.AUTOMATIC, t + 60_000 to State.OFF, t + 150_000 to State.AUTOMATIC)
        // Rang 10 s from t, talked 120 s - ended at t + 130 s - its row
        // written again at t + 200 s.
        val logged = call(t, seconds = 120, logged = t + 200_000)
        fun status(ledger: CallLedger.Ledger) = CallHistory.classify(
            listOf(logged), emptyList(), emptyList(), ledger, history, t + 10 * minute,
        ).single().status
        val dropped = CallLedger.Ledger(emptyList(), emptySet(),
            switchedOff = listOf(CallLedger.Recorded(t + 10_000, true, 120)))
        assertEquals(Status.RECORDING_OFF, status(dropped))
        // Call waiting's other call, begun while the dropped file ran: in
        // it, so off too, by the note's length.
        val waiting = call(t + 60_000, seconds = 30, logged = t + 100_000)
        assertEquals(
            Status.RECORDING_OFF,
            CallHistory.classify(listOf(logged, waiting), emptyList(), emptyList(), dropped, history, t + 10 * minute)
                .single { it.at == waiting.at }.status,
        )
        // Nothing noted - no recording began: by the stamp, a guess.
        assertEquals(Status.NOT_RECORDED, status(CallLedger.Ledger(emptyList(), emptySet())))
    }

    /** The tab and the debug build's check read in that order. */
    @Test fun theTabReadsTheRecorderAndTheLedgerBeforeTheRecordings() {
        for (path in listOf(
            "app/src/main/java/com/jemcik/jemrec/ui/Reading.kt",
            "app/src/debug/java/com/jemcik/jemrec/diag/ops/CallStatusOp.kt",
        )) {
            val code = com.jemcik.jemrec.contract.Repo.text(path)
            val before = code.indexOf("CallHistory.before(")
            val recordings = code.indexOf("RecordingLibrary.read(")
            assertTrue("$path reads the recordings first", before in 0 until recordings)
        }
    }

    /** The call log's permission asked once per reading, by before(): asked
     *  again by load, or by the reading, a grant landing between the two
     *  classified the real log with no recorder list and no ledger, and took
     *  the tab out of unread (review round 2, A8). */
    @Test fun aReadingAsksForTheCallLogOnce() {
        fun body(path: String, start: String): String {
            val code = com.jemcik.jemrec.contract.Repo.text(path)
            val at = code.indexOf(start)
            assertTrue("$start in $path", at >= 0)
            return code.substring(at, code.indexOf("\n    }\n", at))
        }
        val history = "app/src/main/java/com/jemcik/jemrec/calls/CallHistory.kt"
        assertTrue(body(history, "suspend fun before(").contains("CallLogLookup.granted("))
        assertTrue("load asks again", "granted(" !in body(history, "suspend fun load("))
        val reading = body("app/src/main/java/com/jemcik/jemrec/ui/Reading.kt", "private suspend fun phone(")
        assertTrue("the reading asks again", "CallLogLookup.granted(" !in reading)
        assertTrue(reading.contains("before.withLog"))
    }

    /** The recorder's name for a call's file begun at [at] (Calls.java). */
    private fun recorderFile(at: Long) = "jemrec_rec_${at}_in.dat"

    /** Every way two sequences' steps can fall among each other, each
     *  sequence's own order kept. */
    private fun merges(a: List<String>, b: List<String>): List<List<String>> = when {
        a.isEmpty() -> listOf(b)
        b.isEmpty() -> listOf(a)
        else -> merges(a.drop(1), b).map { listOf(a[0]) + it } + merges(a, b.drop(1)).map { listOf(b[0]) + it }
    }
}

/** The record of how calls were being recorded, read back. */
class CoverageHistoryTest {

    @Test fun theStateInForceIsTheLatestAtOrBefore() {
        val history = listOf(10L to State.AUTOMATIC, 20L to State.OFF, 30L to State.ASK_FIRST)
        assertNull(CoverageHistory.stateAt(history, 9))
        assertEquals(State.AUTOMATIC, CoverageHistory.stateAt(history, 10))
        assertEquals(State.AUTOMATIC, CoverageHistory.stateAt(history, 19))
        assertEquals(State.OFF, CoverageHistory.stateAt(history, 25))
        assertEquals(State.ASK_FIRST, CoverageHistory.stateAt(history, 99))
    }

    @Test fun storedEntriesParseInOrderAndRubbishIsDropped() {
        val parsed = CoverageHistory.parse(setOf("30:OFF", "10:AUTOMATIC", "x:OFF", "20:NOPE", "20:ASK_FIRST"))
        assertEquals(listOf(10L to State.AUTOMATIC, 20L to State.ASK_FIRST, 30L to State.OFF), parsed)
    }
}
