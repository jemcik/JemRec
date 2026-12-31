package com.jemcik.jemrec.calls

import android.content.Context
import android.net.Uri
import android.provider.CallLog
import android.util.Log
import com.jemcik.jemrec.capture.CaptureDaemon
import com.jemcik.jemrec.recordings.PlacesAnswered
import com.jemcik.jemrec.recordings.Recording

/**
 * The phone's call log, each call matched to its recording or told why it has
 * none: the Calls tab.
 *
 * The Recordings tab lists files. This lists calls, which is what a person
 * remembers - "the call with the bank on Tuesday" - and is the only place a
 * call that was NOT recorded can show up at all. Matching a call to a
 * recording is the same time-and-direction rule the recordings list uses to
 * name a caller (CallMatch.sameCall), in reverse.
 *
 * WHY A CALL HAS NO RECORDING, AND ONLY WHERE THAT IS KNOWN:
 *   - the recording is in Recently deleted (Trash);
 *   - it was recorded and then deleted - known for a week, from the ledger
 *     the missed-call check keeps (CallLedger);
 *   - the user's rules on whose calls to record left it out (CallRules) -
 *     known for a week, from the same ledger;
 *   - it was too short to count (the missed-call check's own threshold);
 *   - recording was off, phone calls were switched off, or it was in
 *     ask-first mode, at the time (CoverageHistory);
 *   - made while setup was being done again after Start fresh, or begun
 *     recording automatically and ended during that setup: "No recording",
 *     in grey - the user's reset (CoverageHistory.State.SETUP, 1.21);
 *   - none of those, with recording on and automatic, within that week: NOT
 *     RECORDED, the one the user should worry about, said in the error
 *     colour. Older than the ledger, a recording deleted or a call left out
 *     looks exactly like a call that was missed, so it is not said;
 *   - before any of that was being kept, or older: "No recording", and no
 *     guess why.
 * Missed, declined, blocked and unanswered calls never went off-hook, so
 * nothing about them is a recording question - but for a call the
 * answering machine took, which the recorder marks missed (1.16): with no
 * message, shown as missed, as the phone's own call log shows it, with "Hung
 * up during the greeting" or "Greeting could not play"; with one, as its
 * recording's row, as any recording.
 */
object CallHistory {

    private const val TAG = "JemRec"

    enum class Kind { INCOMING, OUTGOING, MISSED, DECLINED, BLOCKED, VOICEMAIL, OTHER }

    enum class Status {
        RECORDED, IN_TRASH, DELETED, SKIPPED, TOO_SHORT, RECORDING_OFF, ASK_FIRST, NOT_RECORDED, NO_RECORDING,
        /** Phone calls switched off in Settings (PhoneCallsSetting). */
        PHONE_CALLS_OFF,
        /** Recorded, and in neither list while the place it was saved in
         *  did not answer - a chosen folder's access lost, a folder chosen
         *  before, MediaStore silent: it may be there still, so not
         *  "Recording deleted" (1.19.1). The ledger keeps that place since
         *  1.19.1; an entry from before has none, and asks every place. */
        OUT_OF_REACH,
        /** Recorded, and still on the recorder: not collected yet (a reboot
         *  off Wi-Fi, a wake that did not land). Not a failure. */
        PENDING,
        /** Missed, declined, blocked, voicemail, or an outgoing call nobody answered. */
        NOT_CONNECTED,
        /** The answering machine took it, and the caller left before the beep. */
        GREETING_HANGUP,
        /** The answering machine took it, and the user ended it with Hang up
         *  during the greeting: answered in the call log, where the caller's
         *  is missed (1.16), so the words say who. */
        HUNG_UP_BY_YOU,
        /** The answering machine took it and hung up: the greeting would not
         *  play. Said in the error colour, like NOT_RECORDED. */
        GREETING_FAILED,
        /** A test call of the answering machine. */
        TEST_CALL,
    }

    data class Call(
        val at: Long,
        val seconds: Int,
        val kind: Kind,
        val label: String,
        val number: String?,
        val photo: Uri? = null,
        val favorite: Boolean = false,
        /** The recording to play, when there is one. */
        val recording: Recording? = null,
        val status: Status,
    ) {
        val incoming: Boolean get() = kind != Kind.OUTGOING
    }

    /** One row of the call log, before it is matched. [machine]: a call the
     *  answering machine took, which the recorder marked missed
     *  (CallLogRows.answeredByMachine). */
    internal data class Logged(
        val at: Long,
        val seconds: Int,
        val kind: Kind,
        val label: String,
        val number: String?,
        val machine: Boolean = false,
        /** When its row was last written (CallLogRows.Row.logged); 0 unknown. */
        val logged: Long = 0L,
    ) {
        /** Went off-hook here, so it can have a recording: answered,
         *  outgoing, or the machine's - missed in the phone's own call log,
         *  and matched here as the answered call it was. */
        val offHook: Boolean get() = kind == Kind.INCOMING || kind == Kind.OUTGOING || machine
        val incoming: Boolean get() = kind != Kind.OUTGOING
    }

    /**
     * Debug builds only: invented calls for screenshots, the way
     * Recordings.override invents recordings. Nothing in a release sets it.
     */
    @Volatile
    var override: ((Context) -> List<Call>)? = null

    /**
     * What a reading takes BEFORE the recordings (RecordingLibrary.read): the
     * recorder's files not collected yet - the one being written among them
     * - and the ledger, in that order. A save publishes the file, then notes
     * it in the ledger, then deletes the recorder's copy (RecordingSaver), so
     * a ledger entry read here has its file there for the read after it, and
     * a file gone from the recorder's list was published before it went: no
     * save can fall between them and leave a call with neither. The other
     * way round, a save inside a reading - the file not in the library yet, its
     * entry in the ledger already - read "Recording deleted" for that
     * reading, on the Android 12 and 17 emulators (2026-12-07, the check
     * after_call_status).
     */
    class Before internal constructor(
        internal val pending: List<CallLedger.Recorded>,
        internal val ledger: CallLedger.Ledger,
        /** Whether the call log may be read: asked once, here, for the whole
         *  reading. Asked again by [load], a grant landing between the two
         *  classified the real log with no recorder list and no ledger - a
         *  call not saved yet read "Not recorded" - and took the tab out of
         *  unread with it (review round 2). */
        val withLog: Boolean,
    )

    /** [Before], read now - nothing, where [load] reads no call log (the
     *  debug build's invented calls, or no permission): the recorder is
     *  not asked for a list nothing reads. Blocking: call off the main
     *  thread. */
    suspend fun before(context: Context): Before {
        val withLog = CallLogLookup.granted(context)
        if (override != null || !withLog) return Before(emptyList(), CallLedger.Ledger(emptyList(), emptySet()), withLog)
        // The daemon's files not collected yet: their calls were recorded.
        // Without them, each read as "Not recorded", in red. The one being
        // written marked so: call waiting's other call is in it too
        // (CallMatch.waitingHolds).
        val listing = CaptureDaemon.listingOrNull(context)
        return Before(
            CallMatch.pendingRecorded(listing?.held.orEmpty(), listing?.open.orEmpty()),
            CallLedger.read(context),
            withLog,
        )
    }

    /** Every call the log holds, newest first, matched, with [before] read
     *  before [recordings] and [trashed] were (see [Before]). Blocking: call
     *  off the main thread. */
    suspend fun load(
        context: Context,
        before: Before,
        recordings: List<Recording>,
        trashed: List<Recording>,
        answered: PlacesAnswered = PlacesAnswered(),
    ): List<Call> {
        override?.let { return it(context) }
        if (!before.withLog) return emptyList()
        CoverageHistory.start(context)
        val logged = runCatching { query(context) }
            .onFailure { Log.w(TAG, "calls: could not read the call log", it) }
            .getOrDefault(emptyList())
        val matched = classify(
            logged = logged,
            recordings = recordings,
            trashed = trashed,
            ledger = before.ledger,
            history = CoverageHistory.read(context),
            now = System.currentTimeMillis(),
            pending = before.pending,
            answered = answered,
        )
        // Names and photos from the contacts provider, one lookup per number.
        val contacts = mutableMapOf<String, CallLogLookup.Contact>()
        return matched.map { call ->
            val contact = CallLogLookup.contactFor(context, call.number, contacts)
            call.copy(
                label = contact.name ?: call.label,
                photo = contact.photo,
                favorite = contact.starred,
            )
        }
    }

    /**
     * Match and explain. Pure, for the tests.
     *
     * Each recording goes to ONE call: the closest of the same direction
     * inside the window, chosen from the recording's side, as the recordings
     * list names its caller. Matching from the call's side let a missed call
     * a minute before an answered one claim the answered call's recording.
     * Then, as the missed-call check allows, a call that began DURING a
     * recording and was up while it ran (call waiting) shares it
     * (CallMatch.upWhileItRan). Missed, declined and blocked calls
     * never went off-hook and are never matched, but for the machine's
     * (Logged.machine).
     */
    internal fun classify(
        logged: List<Logged>,
        recordings: List<Recording>,
        trashed: List<Recording>,
        ledger: CallLedger.Ledger,
        history: List<Pair<Long, CoverageHistory.State>>,
        now: Long,
        pending: List<CallLedger.Recorded> = emptyList(),
        /** Which places answered the reading [recordings] and [trashed]
         *  come from. */
        answered: PlacesAnswered = PlacesAnswered(),
    ): List<Call> {
        val calls = logged.sortedByDescending { it.at }
        val connectable = calls.filter { it.offHook }
        // Phone calls only (Recording.phoneCall). Messenger calls are not in
        // the call log; their recordings belong to none of these calls,
        // however close in time. Nor does another app's file in the chosen
        // folder: until 1.29.1 one that began by a call's start played for
        // it, over JemRec's own, or hid that the call was not recorded.
        @Suppress("NAME_SHADOWING") val recordings = recordings.filter { it.phoneCall }
        @Suppress("NAME_SHADOWING") val trashed = trashed.filter { it.phoneCall }
        // A part joined mid-call - its start minutes into its call - by its
        // call's start alone (Recording.callAt): by any start in a call's
        // span a redial's recording played for the call before (review round
        // 12), and by its own start, call waiting's other call took it
        // (round 13).
        fun isJoined(r: Recording) = r.callAt != null
        fun assign(of: List<Recording>) =
            CallMatch.assign(of.filterNot(::isJoined), connectable, { it.at }, { it.incoming })
        fun assignJoined(of: List<Recording>) =
            CallMatch.assign(of.filter(::isJoined), connectable, { it.at }, { it.incoming }) { it.callAt }
        val recorded = assign(recordings)
        val binned = assign(trashed)
        val joinedIn = assignJoined(recordings)
        val binnedJoined = assignJoined(trashed)
        // A call with a file or a part of its own - by the ledger, so for its
        // week, on the recorder, listed or in the bin - is not in another
        // call's of the same kind: read as recorded, it played the call
        // before (CallMatch.ownCalls). A file of its own that is listed needs
        // no place here: it is asked for first (recorded).
        val noted = CallMatch.ownCalls(ledger.accounted + pending, connectable, { it.at }, { it.seconds }, { it.incoming }, { it.logged })
        val own = CallMatch.Own(
            noted.files + binned.filter { (call, r) ->
                r.matchedStart?.let { CallMatch.begunByItsEnd(it, call.at, call.seconds, call.logged) } == true
            }.keys,
            noted.parts + joinedIn.keys + binnedJoined.keys,
        )
        // Each entry its own call, and any begun while it ran (CallMatch.accounted).
        fun accounted(entries: List<CallLedger.Recorded>) =
            CallMatch.accounted(entries, connectable, { it.at }, { it.seconds }, { it.incoming }, { it.logged }, own)
        val pendingFor = accounted(pending)
        // Which call a file still open is - or a part joined mid-call, open
        // or closed, not saved yet: a guess, by the row's write stamp or the
        // log's span (CallMatch.openOwn) - a call before written again after
        // the file began reads as its own - so a fate the ledger noted wins
        // over it, stamped or not: "Hung up during the greeting" for the
        // call before a callback, not "Recorded, not saved yet" (the reviews
        // of round 2's, round 3's and round 4's fixes). Not every call begun
        // since an open file's start: those are in it, whatever was noted.
        val openOwnFor = CallMatch.openOwnCalls(pending, connectable, { it.at }, { it.seconds }, { it.logged }) -
            accounted(pending.filterNot { it.open || it.joined })
        val hungUpFor = accounted(ledger.greetingHangUps)
        val youHungUpFor = accounted(ledger.hungUpByYou)
        val failedFor = accounted(ledger.greetingFailures)
        val testFor = accounted(ledger.testCalls)
        val skippedFor = accounted(ledger.skipped)
        // A recording in no list is deleted where the place it was saved in
        // answered; where it did not, or is a folder chosen before, it may
        // be there still (1.19's lows, E1; 1.19.1's review). An entry from
        // before 1.19.1 says no place: by every place.
        val (reachable, unreachable) = ledger.recordings.partition { answered.answered(it.place) }
        val deletedFor = accounted(reachable)
        val outOfReachFor = accounted(unreachable)
        // Its notice said no call audio came through: "Not recorded" in
        // every mode - in Ask first, read by the mode alone, a call the user
        // chose to record read "Ask first, not recorded" (review round 2).
        val noAudioFor = accounted(ledger.noAudio)
        // Its recording dropped as recording was switched off, by what the
        // drop read: the switch at the hang-up, or its record at the save
        // (CallLedger.switchedOff).
        val switchedOffFor = accounted(ledger.switchedOff)
        return calls.map { call ->
            val canHaveOne = call.offHook
            fun during(of: List<Recording>) = if (call in own.files) null else {
                CallMatch.during(if (call in own.parts) of.filterNot(::isJoined) else of, call.at, call.seconds, call.logged)
            }
            // Call waiting's other call, up at the revive: in the part.
            fun joinedDuring(of: List<Recording>) =
                if (call in own.parts) null else CallMatch.joinedDuring(of, call.at, call.seconds)
            val recording = if (canHaveOne) {
                recorded[call] ?: during(recordings) ?: joinedIn[call] ?: joinedDuring(recordings)
            } else {
                null
            }
            val status = when {
                recording != null -> Status.RECORDED
                !canHaveOne -> Status.NOT_CONNECTED
                call.kind == Kind.OUTGOING && call.seconds == 0 -> Status.NOT_CONNECTED
                binned[call] != null || binnedJoined[call] != null || during(trashed) != null ||
                    joinedDuring(trashed) != null -> Status.IN_TRASH
                call in pendingFor && call !in openOwnFor -> Status.PENDING
                call in hungUpFor -> Status.GREETING_HANGUP
                call in youHungUpFor -> Status.HUNG_UP_BY_YOU
                call in failedFor -> Status.GREETING_FAILED
                call in testFor -> Status.TEST_CALL
                call in skippedFor -> Status.SKIPPED
                // Out of reach first: a call in parts with one part where
                // it may be still is not said deleted.
                call in outOfReachFor -> Status.OUT_OF_REACH
                call in deletedFor -> Status.DELETED
                call in switchedOffFor -> Status.RECORDING_OFF
                call in noAudioFor -> Status.NOT_RECORDED
                call in openOwnFor -> Status.PENDING
                call.seconds < MissedCalls.MIN_SECONDS -> Status.TOO_SHORT
                // No drop noted, and off as the call ended: switched off
                // before its recording began - during the ring, the
                // dialling, or in Ask first before the tap - or a drop not
                // noted (a joined part's at the hang-up with no account from
                // Telecom, one before 1.16.1).
                // By the switch at its start it read "Not recorded", in red,
                // for a week (review round 2). Off and on again during it, a
                // recording is kept: one lost after reads red (the review of
                // round 2's fixes). See offAtEnd for its end.
                offAtEnd(history, call) -> Status.RECORDING_OFF
                // Phone calls switched off while it rang: only one that
                // would have recorded automatically, as asked first it says so.
                CoverageHistory.stateAt(history, call.at) == CoverageHistory.State.AUTOMATIC &&
                    phoneCallsOffAtAnswer(history, call) -> Status.PHONE_CALLS_OFF
                // Begun automatic and cut by Start fresh, nothing kept: the
                // user's reset, no loss of JemRec's to say in red. Begun off
                // or in Ask first, it reads as that below.
                CoverageHistory.stateAt(history, call.at) == CoverageHistory.State.AUTOMATIC &&
                    undoneAtEnd(history, call) -> Status.NO_RECORDING
                else -> when (CoverageHistory.stateAt(history, call.at)) {
                    CoverageHistory.State.OFF -> Status.RECORDING_OFF
                    CoverageHistory.State.ASK_FIRST -> Status.ASK_FIRST
                    CoverageHistory.State.PHONE_CALLS_OFF -> Status.PHONE_CALLS_OFF
                    // Set up again after Start fresh: nothing owed, nothing
                    // switched off.
                    CoverageHistory.State.SETUP -> Status.NO_RECORDING
                    // Only while the ledger still covers it: see above.
                    CoverageHistory.State.AUTOMATIC ->
                        if (call.at > now - CallLedger.KEEP_MS) Status.NOT_RECORDED else Status.NO_RECORDING
                    null -> Status.NO_RECORDING
                }
            }
            Call(call.at, call.seconds, call.kind, call.label, call.number, recording = recording, status = status)
        }
    }

    /** Whether recording was off as [call] ended (CoverageHistory.offAtEnd).
     *  Its end by its row's stamp where there is one: the log's end leaves
     *  the ring or the dialling out, and a ring over the slack read an off
     *  during it as red (the review of round 3's fixes). A guess where the
     *  row was written again after the call (CallMatch.endOf); a drop never
     *  is - noted, it reads by what was done (the review of round 4). The
     *  slack after it only where the log's end is all there is: with a
     *  stamp it served the hang-up's own read of the switch alone, which a
     *  noted drop no longer needs - one not noted, a joined part's with no
     *  account from Telecom, was dropped though the switch was on as its
     *  call ended, and red is right for that loss (the hang-up's read; see
     *  ARCHITECTURE) - and it read a call with nothing recorded
     *  as switched off when the switch was turned off and on just after it
     *  - the alarm a user should see (the review of round 5). A drop made
     *  before 1.16.1 whose hang-up read the switch after the stamp reads
     *  red for the rest of its week. */
    private fun offAtEnd(history: List<Pair<Long, CoverageHistory.State>>, call: Logged): Boolean =
        CoverageHistory.offAtEnd(history, CallMatch.endOf(call.at, call.seconds, call.logged), slackOf(call))

    /** Setup undone by Start fresh as [call] ended, by [offAtEnd]'s reading. */
    private fun undoneAtEnd(history: List<Pair<Long, CoverageHistory.State>>, call: Logged): Boolean =
        CoverageHistory.undoneAtEnd(history, CallMatch.endOf(call.at, call.seconds, call.logged), slackOf(call))

    /** Phone calls switched off as the recorder went by the switch: at the
     *  off-hook, which for a call in is its answer - its end less the log's
     *  length - and for a call out its dialling, the log's own date. Not by
     *  its end, as [offAtEnd]: switched off during the talk, the recording
     *  goes on, so one with nothing kept is a loss and reads red. With no
     *  stamp to end by the ring's length is not known, and it reads red too. */
    private fun phoneCallsOffAtAnswer(history: List<Pair<Long, CoverageHistory.State>>, call: Logged): Boolean =
        call.kind != Kind.OUTGOING && CoverageHistory.stateAt(
            history, CallMatch.endOf(call.at, call.seconds, call.logged) - call.seconds * 1000L,
        ) == CoverageHistory.State.PHONE_CALLS_OFF

    private fun slackOf(call: Logged): Long =
        if (CallMatch.stamped(call.at, call.seconds, call.logged)) 0L else CallMatch.AFTER_MS

    private fun query(context: Context): List<Logged> =
        CallLogRows.read(
            context,
            arrayOf(
                CallLog.Calls.DATE,
                CallLog.Calls.DURATION,
                CallLog.Calls.TYPE,
                CallLog.Calls.NUMBER,
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.PHONE_ACCOUNT_COMPONENT_NAME,
                CallLog.Calls.LAST_MODIFIED,
            ),
            // Every row: Meet's, in the call log too, are under Messenger
            // calls, and are left out with every other app's (CallLogRows).
            null, null,
            "${CallLog.Calls.DATE} DESC",
        ).map {
            Logged(
                it.at, it.seconds, kindOf(it.type), it.label, it.number,
                CallLogRows.answeredByMachine(it.type, it.seconds), it.logged,
            )
        }

    internal fun kindOf(type: Int): Kind = when (type) {
        CallLog.Calls.INCOMING_TYPE -> Kind.INCOMING
        CallLog.Calls.OUTGOING_TYPE -> Kind.OUTGOING
        CallLog.Calls.MISSED_TYPE -> Kind.MISSED
        CallLog.Calls.REJECTED_TYPE -> Kind.DECLINED
        CallLog.Calls.BLOCKED_TYPE -> Kind.BLOCKED
        CallLog.Calls.VOICEMAIL_TYPE -> Kind.VOICEMAIL
        // Answered on another device signed into the same number: not here.
        else -> Kind.OTHER
    }
}
