package com.jemcik.jemrec.calls

import com.jemcik.jemrec.recordings.DaemonFile
import com.jemcik.jemrec.recordings.Recording

/**
 * Which call a recording is, and which recording a call has: the rules the
 * call log's names for recordings (CallLogLookup), the Calls tab
 * (CallHistory) and the missed-call check (MissedCalls) share, each written
 * once. No phone in it: what to match against is handed in.
 */
internal object CallMatch {

    /** Ringing can be long. Being answered cannot happen before dialling. */
    const val BEFORE_MS = 3 * 60 * 1000L
    const val AFTER_MS = 30 * 1000L

    /** How far past a recording's end, as it is noted, a call in it can end
     *  ([upWhileItRan]): a length is noted in whole seconds, cut down, and a
     *  start in an old file's name is too. */
    const val SPAN_SLACK_MS = 5_000L

    /** Whether a call the log dates at [callAt] can be the one a recording
     *  started at [recordingAt] belongs to. The same window labels the list. */
    fun sameCall(callAt: Long, recordingAt: Long): Boolean =
        callAt in (recordingAt - BEFORE_MS)..(recordingAt + AFTER_MS)

    /**
     * Of [items], the closest to [at] that went the same way and is inside
     * the window, [time] and [incomingOf] saying when each was and which way.
     * Direction matters: two calls a minute apart are common, and one of
     * them being the wrong way round is the obvious way to label a recording
     * with the wrong person. A call dated after [at] - [LATE_MS] on - only
     * when none dated before it is in the window: the log dates a call by
     * its creation (AOSP CallLogManager: the creation time, or a connect
     * time only when that is earlier), before its recording begins - an
     * incoming call's ring start. Nearest alone, a waiting call ringing 15 s
     * after the answer took the entry of a call answered after a 25 s ring,
     * the call then "not recorded" (review round 13).
     */
    fun <T> closest(items: List<T>, at: Long, incoming: Boolean, time: (T) -> Long, incomingOf: (T) -> Boolean): T? =
        items
            .filter { incomingOf(it) == incoming && sameCall(time(it), at) }
            .minWithOrNull(compareBy<T>({ time(it) > at + LATE_MS }, { kotlin.math.abs(time(it) - at) }))

    /** How far after a recording's start its own call's date can be: the
     *  clocks' noise, and a name's start cut to the second. */
    const val LATE_MS = 3_000L

    /** The closest call-log entry for a recording at [at] (see [closest]). */
    fun closest(entries: List<CallLogLookup.Entry>, at: Long, incoming: Boolean): CallLogLookup.Entry? =
        closest(entries, at, incoming, { it.at }, { it.incoming })

    /**
     * Closest entry for a recording at [at], leaving out the entries that are
     * other recordings' calls.
     *
     * Asked right after a hang-up, the log may not have this call yet, and
     * then the closest entry inside the window is the call BEFORE it - up to
     * three minutes earlier. Naming this call after that one, or keeping or
     * deleting it by that one's rule, is the mistake: so an entry another
     * recording's start matches better is not this call's, and with nothing
     * else in the window the answer is "not yet".
     */
    fun unclaimed(
        entries: List<CallLogLookup.Entry>,
        at: Long,
        incoming: Boolean,
        others: List<CallLedger.Recorded>,
    ): CallLogLookup.Entry? {
        // Claimed only by a start nearer the entry than this one is, as said
        // above: closest alone, a recording joined mid-call - the rest of
        // this very call, saved before it - took this call's entry from the
        // recording of its start, kept then unnamed and unruled (review
        // round 11).
        // A part joined mid-call claims from its call's start, as it
        // accounts for it (review round 14) - but nothing from a recording
        // begun inside that call, before it: the call's own first part,
        // which it beat from 0 ms off the log's date (round 11's bug, back
        // in round 14; review round 15).
        val claimed = others
            .filter { it.startMillis != at }
            .filterNot { it.callAt >= 0 && at in (it.callAt - LATE_MS)..it.startMillis }
            .mapNotNullTo(HashSet()) { other ->
                val from = if (other.callAt >= 0) other.callAt else other.startMillis
                closest(entries, from, other.incoming)
                    ?.takeIf { kotlin.math.abs(it.at - from) < kotlin.math.abs(it.at - at) }
            }
        return closest(entries.filterNot { it in claimed }, at, incoming)
    }

    /**
     * The call with [number] that a recording starting at [at] fell inside:
     * from the log's date to its end, the way Honor's Phone app matches its
     * own recordings (see FileNames.build). Compared digit for digit, as
     * PhoneNumbers.digits wrote the number into the name.
     */
    fun withNumber(entries: List<CallLogLookup.Entry>, number: String, at: Long): CallLogLookup.Entry? {
        val wanted = PhoneNumbers.digits(number) ?: return null
        return entries
            .filter { PhoneNumbers.digits(it.number) == wanted }
            .filter { at in (it.at - AFTER_MS)..(it.at + it.seconds * 1000L + AFTER_MS) }
            .minByOrNull { kotlin.math.abs(it.at - at) }
    }

    /**
     * The calls of [calls] that ledger entries [entries] account for, [time],
     * [seconds] and [incomingOf] saying when each call was, how long the log
     * says it lasted and which way. Each entry its own call: the closest of
     * its way inside the window ([closest]) - from the call's start where
     * the saver found one (a part joined mid-call,
     * [CallLedger.Recorded.callAt]), else its own - one call, as [assign]
     * gives a recording one. Taking every call of its way inside the window,
     * a redial's entry accounted for the call before it, two minutes
     * earlier, and so did any entry begun in a call's span: its status
     * taken, its missed-call alarm silenced (review round 12). And any call
     * that began while an entry ran ([holds]) - for a recorder's file not
     * saved yet, whose length is not known, as [waitingHolds] says. Not a
     * file still open: its call is up, with no row until it ends (Telecom's
     * CallLogManager writes it at DISCONNECTED), so the closest of its way
     * was the call before it, minutes earlier, which read "Recorded, not
     * saved yet" until the save, whatever had become of it (review round
     * 2); what an open file holds, [waitingHolds] says, [logged] saying
     * when each call's row was written (0 unknown). A call with a file to
     * itself, in [own], is in no other call's.
     */
    fun <T> accounted(
        entries: List<CallLedger.Recorded>,
        calls: List<T>,
        time: (T) -> Long,
        seconds: (T) -> Int,
        incomingOf: (T) -> Boolean,
        logged: (T) -> Long = { 0L },
        own: Own<T> = Own(),
    ): Set<T> {
        // Not a joined file still waiting: its way a guess, its start no
        // call's - it holds the call it began in, either way (holds). Nor a
        // file still open (above).
        val out = entries.filterNot { it.joined || it.open }.mapNotNullTo(HashSet<T>()) { r ->
            closest(calls, if (r.callAt >= 0) r.callAt else r.startMillis, r.incoming, time, incomingOf)
        }
        // A file still open, by waitingHolds alone: by its span, a part
        // joined mid-call took the call ended just before it (openOwn).
        calls.filterTo(out) { call ->
            entries.any {
                !it.open && holds(it, time(call), seconds(call), logged(call), call in own.files, call in own.parts)
            }
        }
        out += waitingHolds(entries, calls, time, seconds, incomingOf, logged, own)
        return out
    }

    /** The calls with a file of their own ([ownCalls]): [files], one from
     *  the call's answer; [parts], one joined mid-call. */
    class Own<T>(val files: Set<T> = emptySet(), val parts: Set<T> = emptySet())

    /**
     * The calls of [calls] with a file of their own among [entries]: the
     * closest of each entry's way, as [accounted] gives an entry its call.
     * Such a call reads by that file alone, whatever call was up as it rang:
     * a waiting call picked up as the first ended, or answered while it was
     * up and cut out of its file (SavePlan), read as recorded with the first
     * one's recording once its own was deleted, or was left out by the rules
     * (1.30's review). One with a part joined mid-call is in no other call's
     * part, up at the revive or begun since: each call has its own there. It
     * may be in another's file: what came before the recorder was lost.
     * With call tracking off, the recorder lost twice during call waiting,
     * a part can hold a call that has a later one: with that one gone, the
     * call reads by it.
     */
    fun <T> ownCalls(
        entries: List<CallLedger.Recorded>,
        calls: List<T>,
        time: (T) -> Long,
        seconds: (T) -> Int,
        incomingOf: (T) -> Boolean,
        logged: (T) -> Long,
    ): Own<T> {
        val (parts, files) = entries.filterNot { it.joined || it.open }.partition { it.callAt >= 0 }
        return Own(
            files.mapNotNullTo(HashSet()) { r ->
                closest(calls, r.startMillis, r.incoming, time, incomingOf)
                    ?.takeIf { begunByItsEnd(r.startMillis, time(it), seconds(it), logged(it)) }
            },
            parts.mapNotNullTo(HashSet()) { closest(calls, it.callAt, it.incoming, time, incomingOf) },
        )
    }

    /** Whether a file begun at [start] can be the own one of the call the
     *  log dates [at], [callSeconds] long, its row written at [logged]: not
     *  one begun after that call was over ([endOf]), which is a later call's
     *  whose row is not in the log. With no stamp to go by, up to [AFTER_MS]
     *  past the log's end, as its length leaves the ring out. */
    fun begunByItsEnd(start: Long, at: Long, callSeconds: Int, logged: Long): Boolean =
        start <= endOf(at, callSeconds, logged) + if (stamped(at, callSeconds, logged)) 0L else AFTER_MS

    /**
     * The calls in a recorder's files not saved yet besides each file's own:
     * call waiting puts every call begun while one is up into the file of
     * the call it began in, and the recorder records until the last of
     * them is over. Such a file's entry has no length ([pendingRecorded]),
     * so [holds] counts nothing into it, and call waiting's other call read
     * "Not recorded", in red, until the save - or the reconcile, the app
     * gone or the recorder lost (1.16.1's review). From what is known:
     * - a file still open (the recorder's LIST says so), joined mid-call or
     *   not: every call begun since its start, as the recorder writes one
     *   file at a time, and its own call ([openOwn]) - in the log only once
     *   it ends, which may come a moment before the file closes. No way is
     *   needed, and none is guessed;
     * - a file closed: each call begun during a call it holds, by the call
     *   log's spans and [AFTER_MS] on (a call's length in the log leaves
     *   its ring or its dialling out, [begunDuring]), and so on down the
     *   chain.
     * Not a closed file joined mid-call: its way a guess, it holds the call
     * it began in ([holds]). Nor, in a closed one, a call with a file of
     * its own ([own]).
     */
    fun <T> waitingHolds(
        entries: List<CallLedger.Recorded>,
        calls: List<T>,
        time: (T) -> Long,
        seconds: (T) -> Int,
        incomingOf: (T) -> Boolean,
        logged: (T) -> Long = { 0L },
        own: Own<T> = Own(),
    ): Set<T> {
        val waiting = entries.filter { it.seconds < 0 && (it.open || !it.joined) }
        if (waiting.isEmpty()) return emptySet()
        val held = calls.filterTo(HashSet<T>()) { call ->
            waiting.any { it.open && (time(call) > it.startMillis || openOwn(it, time(call), seconds(call), logged(call))) }
        }
        var reached = waiting.filterNot { it.open }
            .mapNotNullTo(HashSet<T>()) { r -> closest(calls, r.startMillis, r.incoming, time, incomingOf) }
        while (reached.isNotEmpty()) {
            val next = calls.filterTo(HashSet<T>()) { call ->
                call !in held && call !in own.files && reached.any { begunDuring(time(call), time(it), seconds(it)) }
            }
            held += next
            reached = next
        }
        return held
    }

    /**
     * Whether ledger entry [r] holds a call the log dates [at], [callSeconds]
     * long, its row written at [logged] (0 unknown), that is not its own:
     * one that began while it ran, from its first millisecond, and was up
     * while it did - call waiting puts the second call into the first one's
     * recording ([upWhileItRan]); or, joined mid-call - a recorder's file not saved
     * yet ([CallLedger.Recorded.joined]), or a part saved from one
     * ([CallLedger.Recorded.callAt]) - a call it began during, either way:
     * call waiting's other call, up at the revive, is in the file too
     * (review round 13). A file not saved yet by [joinedOwn], as while it
     * was open: by the log's span alone, a call with a long ring read "Not
     * recorded" from the file's close to its save (the review of round 4).
     * With a file of its own ([ownFile], [ownCalls]), it is not one begun
     * while [r] ran; with a part of its own ([ownPart]), not in [r] where
     * that is a part.
     */
    fun holds(
        r: CallLedger.Recorded,
        at: Long,
        callSeconds: Int,
        logged: Long = 0L,
        ownFile: Boolean = false,
        ownPart: Boolean = false,
    ): Boolean =
        (!ownFile && !(ownPart && r.callAt >= 0) && r.seconds > 0 && at >= r.startMillis &&
            upWhileItRan(r.startMillis + r.seconds * 1000L, at, callSeconds, logged)) ||
            (r.joined && joinedOwn(r.startMillis, at, callSeconds, logged)) ||
            // Saved, by the log's span alone: kept a week, the slack took a
            // call over before the revive for a held one (review round 14).
            (!ownPart && r.callAt >= 0 && begunDuring(r.startMillis, at, callSeconds, slackMs = 0))

    /**
     * Whether the call the log dates [at], [callSeconds] long, its row
     * written at [logged], was up while a recording that ended at [end] still
     * ran - begun after its start, which the caller asks. The recorder never
     * closes a file with a call up, so a call in it, call waiting's, was over
     * as the file was: its talk fits before the end. Where it does not, the
     * file was cut short under it, the recorder lost, and the start of it is
     * there if it was answered before the end - by the row's stamp ([endOf]),
     * less the talk; with no stamp nothing says when, and it counts as in it.
     * So does a short one picked up as the file ended, whose talk would have
     * fitted too: a stamp of after the end may be of a later write (a dialer
     * caching the name, [openOwnCalls]), and a call taken out of its
     * recording for that would read "Not recorded", in red. One with a file
     * of its own is not asked about ([ownCalls]).
     *
     * [end] is the file's start and the length of its sound, so too early
     * where the capture left some out: on the Pixel of issue #40, all of the
     * ringing. A call answered after that end then reads as not in the file.
     * It takes call waiting in a file saved whole, which only call tracking
     * off or Telecom silent leaves; and there nothing says how far the file's
     * stamps are from the clock (PacketClock), so its end is not known.
     *
     * By its beginning alone, to 5 s past the end, as until 1.30, a call back
     * right after a hang-up, or a waiting call picked up once the first was
     * over, read as recorded and played the call before - and one that was
     * not recorded at all was never told of (the Android 16 AVD, 2026-12-30;
     * QuickRedialTest).
     */
    fun upWhileItRan(end: Long, at: Long, callSeconds: Int, logged: Long): Boolean {
        val talk = callSeconds * 1000L
        return at <= end &&
            (at + talk <= end + SPAN_SLACK_MS || !stamped(at, callSeconds, logged) || logged - talk <= end)
    }

    /** Where the call the log dates [at], [callSeconds] long, its row
     *  written at [logged], ended: the stamp - Telecom writes the row as the
     *  call ends - where it lies from the log's end to [BEFORE_MS] past it,
     *  as the log's length leaves the ring or the dialling out (its date is
     *  the call's creation, its length from the answer: Telecom's
     *  CallLogManager); else the log's end. A write after the call's own can
     *  put it later, within [BEFORE_MS] ([openOwn] says which writes). */
    fun endOf(at: Long, callSeconds: Int, logged: Long): Long =
        if (stamped(at, callSeconds, logged)) logged else at + callSeconds * 1000L

    /** Whether [endOf] reads the call's end by its row's stamp: one from
     *  the log's end to [BEFORE_MS] past it, the log's end itself too. */
    fun stamped(at: Long, callSeconds: Int, logged: Long): Boolean {
        val logEnd = at + callSeconds * 1000L
        return logged in logEnd..(logEnd + BEFORE_MS)
    }

    /**
     * Whether the call the log dates [at], [callSeconds] long, its row
     * written at [logged], is the own call of [r], a file still open. Its
     * row is written as it ends (Telecom's CallLogManager, at DISCONNECTED),
     * so while the file is open it is there only in the moment between the
     * hang-up and the file's close - and written after the file began, which
     * Android's own stamp says (LAST_MODIFIED, CallLogRows.Row.logged). A row
     * last written before the file began is not its own: by the log's span
     * and [AFTER_MS] alone, a call ended seconds before a callback's answer
     * was taken for the callback's and read "Recorded, not saved yet"
     * through all of it (review of round 2's fixes). Stamped after, its
     * start up to [BEFORE_MS] before the file's, as [closest] looks - a
     * call's length in the log leaves its ring or its dialling out, and a
     * ring over [AFTER_MS] longer than the talk fell outside the span; a part
     * joined mid-call by [joinedOwn], its call begun any time before.
     *
     * By the span and [AFTER_MS] alone, as before, where the stamp says
     * nothing: 0, a provider that leaves it; or before the row's own logged
     * end, which no write at the call's end is - the wall clock stepped back
     * since (network time), and the file's start and the stamp, read on it
     * at two moments, cannot be compared (the review of round 3's fixes).
     * Only a step back past the ring or the dialling is caught so: a smaller
     * one can still put the own call's stamp before the file's start, and
     * the call reads as written before it (the wall clock "may jump
     * backwards or forwards unpredictably", SystemClock's docs).
     *
     * A guess either way. The provider stamps every write, not Telecom's
     * insert alone - the answering machine's MissedMark, and a dialer
     * caching the caller's name or marking missed calls read (AOSP Dialer's
     * CallLogCacheUpdater, CallLogQueryHandler) - so a call before, written
     * again after the file began, reads as the file's own until it closes:
     * nothing tells it from a long ring without the ring's length. A fate
     * the ledger noted wins over it, whatever the stamp (CallHistory.classify).
     *
     * The same guess, and the same precedence, for a part joined mid-call
     * that has closed and is not saved yet ([joinedOwn], as [holds] reads
     * it): taken as certain, a call before written again after the part
     * began read "Recorded, not saved yet" over its own fate from the
     * part's close to its save (the review of round 5).
     */
    fun <T> openOwnCalls(
        entries: List<CallLedger.Recorded>,
        calls: List<T>,
        time: (T) -> Long,
        seconds: (T) -> Int,
        logged: (T) -> Long,
    ): Set<T> = calls.filterTo(HashSet()) { call ->
        entries.any {
            (it.open || it.joined) && time(call) <= it.startMillis && openOwn(it, time(call), seconds(call), logged(call))
        }
    }

    /** Whether [r], a file still open, is the recording of the call the log
     *  dates [at], [callSeconds] long, its row written at [logged]
     *  ([openOwnCalls]). */
    fun openOwn(r: CallLedger.Recorded, at: Long, callSeconds: Int, logged: Long): Boolean = when {
        r.joined -> joinedOwn(r.startMillis, at, callSeconds, logged)
        logged <= 0L || logged < at + callSeconds * 1000L -> begunDuring(r.startMillis, at, callSeconds)
        logged < r.startMillis -> false
        else -> at in (r.startMillis - BEFORE_MS)..r.startMillis
    }

    /** Whether a part joined mid-call, begun at [start] and not saved yet,
     *  open or closed, began inside the call the log dates [at],
     *  [callSeconds] long, its row written at [logged]: written after the
     *  part began, by the span up to [BEFORE_MS] past the log's end - its
     *  ring or dialling may be that long; written before, never - the call
     *  was over by then; no stamp, or one before the row's own end (see
     *  [openOwn]), by the span and [AFTER_MS], as before. */
    fun joinedOwn(start: Long, at: Long, callSeconds: Int, logged: Long): Boolean = when {
        logged <= 0L || logged < at + callSeconds * 1000L -> begunDuring(start, at, callSeconds)
        logged < start -> false
        else -> begunDuring(start, at, callSeconds, BEFORE_MS)
    }

    /**
     * Whether a recording begun at [start] began inside a call the log dates
     * [at], [callSeconds] long - [slackMs] past the log's end, [AFTER_MS]
     * unless said, as a call's length in the log leaves its ring or its
     * dialling out. Never for a recording's own call where its start is
     * known: within that slack a redial's could be taken for the call
     * before (review round 12). For a part joined mid-call not saved yet
     * ([joinedOwn]), an open file's own call with no stamp to read
     * ([openOwn]), the calls a closed file holds down the chain
     * ([waitingHolds]), and, with no slack, a saved part's ([holds]).
     */
    fun begunDuring(start: Long, at: Long, callSeconds: Int, slackMs: Long = AFTER_MS): Boolean =
        callSeconds > 0 && start > at && start <= at + callSeconds * 1000L + slackMs

    /** Where [r] is matched to its call from: its call's start for a part
     *  joined mid-call ([Recording.callAt], noted with the file and in its
     *  tags - kept by the ledger alone, a week on or after a reinstall it
     *  was matched by its own start again; review round 14), else its own. */
    fun matchedFrom(r: Recording): Long? = r.callAt ?: r.matchedStart

    /** A part joined mid-call that began inside the call the log dates
     *  [at], [callSeconds] long - call waiting's other call, up at the
     *  revive (holds): its audio is in it (review round 14). By the log's
     *  span alone, no slack: a call over before the revive is not it. */
    fun joinedDuring(recordings: List<Recording>, at: Long, callSeconds: Int): Recording? =
        recordings.firstOrNull { r ->
            r.callAt != null && r.matchedStart?.let { begunDuring(it, at, callSeconds, slackMs = 0) } == true
        }

    /** The recording that holds a call the log dates [at], [callSeconds]
     *  long, its row written at [logged], begun while it ran: from just
     *  after its first millisecond - unlike a ledger entry ([holds]) - and
     *  up while it did ([upWhileItRan]). */
    fun during(recordings: List<Recording>, at: Long, callSeconds: Int, logged: Long): Recording? =
        recordings.firstOrNull { r ->
            val start = r.matchedStart ?: return@firstOrNull false
            r.durationMillis > 0 && at > start && upWhileItRan(start + r.durationMillis, at, callSeconds, logged)
        }

    /**
     * Each recording to the closest of [calls] of its direction inside the
     * window, [time] and [incomingOf] saying when each call was and which way.
     * A call that two recordings both choose keeps the first - or the
     * message, which the user has not heard: a call taken over in Ask first,
     * and recorded at the prompt, has both.
     */
    fun <T> assign(
        recordings: List<Recording>,
        calls: List<T>,
        time: (T) -> Long,
        incomingOf: (T) -> Boolean,
        startOf: (Recording) -> Long? = { it.matchedStart },
    ): Map<T, Recording> {
        val out = mutableMapOf<T, Recording>()
        recordings.forEach { r ->
            val start = startOf(r) ?: return@forEach
            val call = closest(calls, start, r.incoming, time, incomingOf) ?: return@forEach
            out.merge(call, r) { old, new -> if (new.message && !old.message) new else old }
        }
        return out
    }

    /** The recorder's files not collected yet, as the ledger's entries their
     *  calls would have: phone calls only, length unknown. A messenger's
     *  file is no phone call's recording. One joined mid-call is marked so
     *  ([CallLedger.Recorded.joined]): its way a guess, it is no call's to
     *  claim in a save - but it is still its call's recording, waiting
     *  (review round 12: "A call was not recorded" for a call whose only
     *  recording waited to be saved). One still being written, in [open],
     *  is marked so ([CallLedger.Recorded.open]: [waitingHolds]). */
    fun pendingRecorded(names: List<String>, open: Collection<String> = emptyList()): List<CallLedger.Recorded> =
        names.map { it to DaemonFile.parse(it) }
            .filter { (_, file) -> file.messenger == null }
            .mapNotNull { (name, file) ->
                file.start?.let { CallLedger.Recorded(it, file.incoming, -1, joined = file.joined, open = name in open) }
            }
}
