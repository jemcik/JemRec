package com.jemcik.jemrec.calls

import android.content.Context
import androidx.core.content.edit
import com.jemcik.jemrec.Prefs

/**
 * Every call the app already knows about, for the missed-call check.
 *
 * WHY NOT JUST LOOK AT THE RECORDINGS ON DISK
 *
 * Because the user deletes them. A call recorded at 14:05 and deleted from
 * the after-call notification at 14:06 is not on disk by the time the check
 * runs at 14:15, and a check that read the disk would then report it as a call
 * that went unrecorded - an alarm about a recording the user threw away on
 * purpose. So the check asks this instead, and this is written at the moment a
 * call is saved or reported, before anyone has had the chance to delete
 * anything.
 *
 * The kinds of entry:
 *
 *   - a RECORDING: when the daemon started it, which way the call went, and
 *     how long it ran. Written for every save, and for every call the app
 *     already told the user it could not save - one notification per failure
 *     is enough.
 *   - a REPORTED call: the call log's own date for a call the missed-call
 *     check has already told the user about, so it is never told twice.
 *   - a SKIPPED call: one the user's rules on whose calls to record left out
 *     (see CallRules). Not recorded, or deleted before it was saved, so it is
 *     not a missed call - and the Calls tab can say why it has nothing.
 *   - the answering machine's: a call whose caller hung up during the
 *     greeting, one the user hung up during it, one whose greeting could
 *     not be played, and its test calls.
 *   - a call with NO CALL AUDIO: recorded, nothing came through, and the
 *     user told so at the hang-up (AfterSave's noteEmpty): each call the
 *     file held, as the saver found it (RecordingSaver.Outcome.Empty), not
 *     a messenger's. Not a recording:
 *     the Calls tab reads it "Not recorded", as its notice said. Until
 *     1.16.1 it was a recording of 0 s, which the tab read as "Recording
 *     deleted".
 *   - a call SWITCHED OFF: its recording dropped as recording was switched
 *     off, noted as it is dropped (1.16.1), as a save notes its parts: the
 *     Calls tab reads "Recording was off" by it, not by a guess at when the
 *     call ended.
 *   - a MESSENGER call's recording, saved: not a phone call's, so none of
 *     the above asks about it - only the saver, so that a recorder's copy
 *     that outlived its save is not saved again.
 *
 * Kept for [KEEP_MS] and no longer: the check never looks further back than
 * that, so older entries are dead weight in a preferences file that is read
 * on every call.
 */
internal object CallLedger {

    private const val KEY = "call_ledger"

    /** How far back the missed-call check looks, and so how long this keeps. */
    const val KEEP_MS = 7L * 24 * 60 * 60 * 1000

    /**
     * A call's recording, or its fate. [callAt]: for a part whose recording
     * began after its call did - one joined mid-call, the recorder started
     * again during it - the call's own start as the saver found it
     * (Telecom's, or the log's date), which is what matches it to its call:
     * its own start is minutes in. -1 for a part that began with its call.
     * Matched instead by any start inside a call's logged span, a redial's
     * recording was taken for the call before (review round 12). [joined]:
     * a recorder's file joined mid-call, not saved yet - its call not
     * decided, its way a guess (CallMatch.pendingRecorded); never stored.
     * [open]: a recorder's file still being written (its LIST's "open"
     * line, 1.16.1): its call, up at its start, and every call begun since
     * are in it (CallMatch.waitingHolds); never stored.
     */
    data class Recorded(
        val startMillis: Long,
        val incoming: Boolean,
        val seconds: Int,
        val callAt: Long = -1,
        val joined: Boolean = false,
        val open: Boolean = false,
    )

    data class Ledger(
        val recordings: List<Recorded>,
        val reported: Set<Long>,
        val skipped: List<Recorded> = emptyList(),
        /** Answering-machine calls where the caller left before the beep. */
        val greetingHangUps: List<Recorded> = emptyList(),
        /** The answering machine's test calls: answered, and not the user's
         *  to keep. */
        val testCalls: List<Recorded> = emptyList(),
        /** Answering-machine calls whose greeting could not be played: the
         *  recorder hung up, and the user was told. */
        val greetingFailures: List<Recorded> = emptyList(),
        /** Messenger calls' recordings, saved: not in [accounted], which is
         *  the phone's calls'. */
        val messengerRecordings: List<Recorded> = emptyList(),
        /** Answering-machine calls the user ended with Hang up during the
         *  greeting: apart from [greetingHangUps], as the call log keeps them
         *  apart since 1.16 (answered, not missed), and the Calls tab says
         *  who hung up. */
        val hungUpByYou: List<Recorded> = emptyList(),
        /** Calls recorded with no call audio, the user told so at the
         *  hang-up: accounted, so not told again, and no recording. */
        val noAudio: List<Recorded> = emptyList(),
        /** Calls whose recording was dropped as recording was switched
         *  off - at the hang-up, by the switch then, or at the save, by its
         *  record, before the write (SavePlan.switchedOff) or after the read
         *  (SavePlan.offAt) - each noted as a save notes its parts (1.16.1):
         *  "Recording was off" by what was done, not by a guess at when the
         *  call ended (CallHistory.classify). Not a part joined mid-call
         *  dropped at the hang-up with no account from Telecom: its way and
         *  its call a guess there. */
        val switchedOff: List<Recorded> = emptyList(),
    ) {
        /** Every phone call this knows the fate of - recorded, left out, the
         *  answering machine's, with no call audio, or switched off - so none
         *  is taken for a missed call, or
         *  its call-log entry for another recording's. Not messenger
         *  recordings: no phone call is theirs. */
        val accounted: List<Recorded>
            get() = recordings + skipped + greetingHangUps + hungUpByYou + greetingFailures + testCalls + noAudio +
                switchedOff
    }

    fun read(context: Context): Ledger =
        parse(Prefs.of(context).getStringSet(KEY, emptySet()) ?: emptySet())

    /** A call the daemon recorded, saved or not; [callAt] (see [Recorded]). */
    fun noteRecording(context: Context, startMillis: Long, incoming: Boolean, seconds: Int, callAt: Long = -1) =
        add(context, encodeRecording(Recorded(startMillis, incoming, seconds, callAt)))

    /** A call recorded with no call audio, the user told so: not a
     *  recording (see the kinds above); [callAt] as a save notes it. */
    fun noteNoAudio(context: Context, startMillis: Long, incoming: Boolean, callAt: Long = -1) =
        add(context, encodeRecording(Recorded(startMillis, incoming, 0, callAt), kind = "e"))

    /** A call whose recording was dropped as recording was switched off
     *  (see [Ledger.switchedOff]), [seconds] of it and [callAt] as a save
     *  notes them ([noteRecording]): so call waiting's other call, begun
     *  while it ran, is accounted with it. */
    fun noteSwitchedOff(context: Context, startMillis: Long, incoming: Boolean, seconds: Int = 0, callAt: Long = -1) =
        add(context, encodeRecording(Recorded(startMillis, incoming, seconds, callAt), kind = "o"))

    /** A call the rules left out: not recorded, or deleted unsaved. */
    fun noteSkipped(context: Context, startMillis: Long, incoming: Boolean, seconds: Int, callAt: Long = -1) =
        add(context, encodeRecording(Recorded(startMillis, incoming, seconds, callAt), kind = "s"))

    /** A call the answering machine took, hung up during the greeting:
     *  answered, recorded, and nothing kept. [byYou]: by the user's own Hang
     *  up, as the recorder named the file (DaemonFile.byUser). */
    fun noteGreetingHangUp(context: Context, startMillis: Long, incoming: Boolean, byYou: Boolean = false) =
        add(context, encodeRecording(Recorded(startMillis, incoming, 0), kind = if (byYou) "u" else "g"))

    /** A call the answering machine took and hung up on, its greeting not
     *  playable: nothing kept. */
    fun noteGreetingFailed(context: Context, startMillis: Long, incoming: Boolean) =
        add(context, encodeRecording(Recorded(startMillis, incoming, 0), kind = "f"))

    /** A test call of the answering machine's diagnostics: answered by the
     *  recorder, its recording deleted. */
    fun noteTestCall(context: Context, startMillis: Long, incoming: Boolean, seconds: Int) =
        add(context, encodeRecording(Recorded(startMillis, incoming, seconds), kind = "t"))

    /** A messenger call's recording, saved. */
    fun noteMessenger(context: Context, startMillis: Long, incoming: Boolean, seconds: Int) =
        add(context, encodeRecording(Recorded(startMillis, incoming, seconds), kind = "v"))

    /** A call log entry the user has been told was not recorded. */
    fun noteReported(context: Context, callDate: Long) = add(context, "c:$callDate")

    @Synchronized
    private fun add(context: Context, entry: String) {
        val prefs = Prefs.of(context)
        val now = System.currentTimeMillis()
        val kept = (prefs.getStringSet(KEY, emptySet()) ?: emptySet())
            .filter { (timeOf(it) ?: 0L) > now - KEEP_MS }
            .toMutableSet()
        kept += entry
        prefs.edit { putStringSet(KEY, kept) }
    }

    /** "r" for a recording, "s" for a call the rules skipped, "g" for a
     *  message call the caller left during the greeting, "u" for one the
     *  user hung up during the greeting (1.16), "f" for one whose
     *  greeting could not be played, "t" for a test call of the answering
     *  machine, "v" for a messenger call's recording, "e" for a call with
     *  no call audio, "o" for one whose recording was dropped as recording
     *  was switched off (both 1.16.1). A fifth field is a
     *  joined part's call start ([Recorded.callAt]). */
    internal fun encodeRecording(r: Recorded, kind: String = "r"): String =
        "$kind:${r.startMillis}:${if (r.incoming) "in" else "out"}:${r.seconds}" +
            if (r.callAt >= 0) ":${r.callAt}" else ""

    /** Tolerant of anything it does not understand: an unreadable entry is
     *  dropped, never a reason to stop checking. */
    internal fun parse(entries: Set<String>): Ledger {
        val recordings = mutableListOf<Recorded>()
        val skipped = mutableListOf<Recorded>()
        val hungUp = mutableListOf<Recorded>()
        val byYou = mutableListOf<Recorded>()
        val tests = mutableListOf<Recorded>()
        val failed = mutableListOf<Recorded>()
        val messenger = mutableListOf<Recorded>()
        val noAudio = mutableListOf<Recorded>()
        val switchedOff = mutableListOf<Recorded>()
        val reported = mutableSetOf<Long>()
        for (entry in entries) {
            val parts = entry.split(':')
            when (val kind = parts.firstOrNull()) {
                "r", "s", "g", "u", "f", "t", "v", "e", "o" -> if (parts.size == 4 || parts.size == 5) {
                    val start = parts[1].toLongOrNull() ?: continue
                    val seconds = parts[3].toIntOrNull() ?: continue
                    val callAt = if (parts.size == 5) parts[4].toLongOrNull() ?: continue else -1
                    val recorded = Recorded(start, parts[2] == "in", seconds, callAt)
                    when (kind) {
                        "r" -> recordings += recorded
                        "s" -> skipped += recorded
                        "g" -> hungUp += recorded
                        "u" -> byYou += recorded
                        "f" -> failed += recorded
                        "v" -> messenger += recorded
                        "e" -> noAudio += recorded
                        "o" -> switchedOff += recorded
                        else -> tests += recorded
                    }
                }
                "c" -> parts.getOrNull(1)?.toLongOrNull()?.let { reported += it }
            }
        }
        return Ledger(recordings, reported, skipped, hungUp, tests, failed, messenger, byYou, noAudio, switchedOff)
    }

    private fun timeOf(entry: String): Long? = entry.split(':').getOrNull(1)?.toLongOrNull()
}
