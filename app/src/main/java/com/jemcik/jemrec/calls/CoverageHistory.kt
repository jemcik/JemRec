package com.jemcik.jemrec.calls

import android.content.Context
import androidx.core.content.edit
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.capture.PhoneCallsSetting
import com.jemcik.jemrec.capture.RecordingMode
import com.jemcik.jemrec.recorder.RecorderSwitch

/**
 * Whether calls were being recorded, and how, at any moment since this was
 * first kept - so the Calls tab can say why a call has no recording instead
 * of only that it has none.
 *
 * Of PHONE calls: those are what the call log lists. Four states, from the
 * three settings that decide it: the recorder switch (off records nothing),
 * Phone calls (off leaves them to the phone's own recorder) and the mode
 * (ask-first records only what the user taps Record for). Every change is
 * noted with its time, at the place the settings report to
 * (MissedCalls.coverageChanged) - and a fifth, [State.SETUP], by Start fresh,
 * with what the settings are noted again as setup is done (Setup.markComplete).
 *
 * ONLY FROM NOW ON. A phone's earlier history was never kept, so a call from
 * before the first entry gets null, "not known" - and the Calls tab says
 * nothing about why, rather than guess. The first entry is the state at the
 * moment this was first asked for ([start]), or as setup was first done.
 *
 * Bounded: [KEEP] changes, the newest. A switch flipped hundreds of times
 * loses its oldest flips, and the calls they covered become "not known"
 * again, which is honest.
 */
internal object CoverageHistory {

    enum class State {
        OFF, ASK_FIRST, AUTOMATIC,

        /** Recording on, and phone calls switched off (PhoneCallsSetting),
         *  whatever the mode. Not [OFF], by which the saver drops a recording:
         *  one begun before the switch is kept. A build before 1.24 drops it
         *  ([parse]). */
        PHONE_CALLS_OFF,

        /** Setup undone by Start fresh, until it is done again: nothing is
         *  recorded on purpose, so a call then is no loss to show in red.
         *  Not the user's Off, by which the saver drops a recording
         *  (SavePlan.offAt): a recorder Start fresh could not stop - busy
         *  with a call, and no ADB session to end it - goes on recording, and
         *  setup's end starts one before setup is noted done (round 3 of
         *  1.21's review). Never [current]; a build before 1.21 drops it
         *  ([parse]). Noted once setup is marked undone, after the reset's
         *  stop of a busy recorder (Setup.resetSteps): a call with its end
         *  known that hangs up in those seconds still reads red. Noted first,
         *  a failed reset would leave it noted, every call grey until the
         *  switch or the mode next changes: setup, still done, notes nothing. */
        SETUP,
    }

    private const val KEY = "coverage_history"
    private const val KEEP = 300

    fun current(context: Context): State = when {
        !RecorderSwitch.isOn(context) -> State.OFF
        !PhoneCallsSetting.of(context) -> State.PHONE_CALLS_OFF
        RecordingMode.of(context) == RecordingMode.ON_DEMAND -> State.ASK_FIRST
        else -> State.AUTOMATIC
    }

    /** Phone calls recorded without asking: recording on, Phone calls on, and
     *  Automatic recording on. Asked this way everywhere. */
    fun automatic(context: Context): Boolean = current(context) == State.AUTOMATIC

    /** The settings just changed: note what they are now - or [state], where
     *  they do not say it: Start fresh's [State.SETUP] (Setup.resetSteps). */
    @Synchronized
    fun note(context: Context, now: Long = System.currentTimeMillis(), state: State = current(context)) {
        val prefs = Prefs.of(context)
        val entries = parse(prefs.getStringSet(KEY, emptySet()) ?: emptySet()).toMutableList()
        // Each note in a millisecond of its own: the entries are a set of
        // "time:STATE", so two notes in one millisecond were one entry when
        // their states matched, and in no known order when they did not -
        // seen 2026-11-03, once in a full run of the app's tests, when one
        // saved the switch three times in a row and found two entries.
        var at = now
        while (entries.any { it.first == at }) at++
        entries += at to state
        val kept = entries.sortedBy { it.first }.takeLast(KEEP)
        prefs.edit { putStringSet(KEY, kept.map { "${it.first}:${it.second.name}" }.toSet()) }
    }

    /** Begins the history if it has not begun: everything before now stays unknown. */
    fun start(context: Context) {
        if (Prefs.of(context).getStringSet(KEY, null).isNullOrEmpty()) note(context)
    }

    fun read(context: Context): List<Pair<Long, State>> =
        parse(Prefs.of(context).getStringSet(KEY, emptySet()) ?: emptySet())

    /** The state in force at [at], or null before the history begins. Pure. */
    internal fun stateAt(history: List<Pair<Long, State>>, at: Long): State? =
        history.filter { it.first <= at }.maxByOrNull { it.first }?.second

    /** Whether recording was off as a call ended, for a call with no
     *  recording and no drop noted (CallLedger.switchedOff): off at [end] -
     *  where it ended, by its row's stamp or the call log's end of it
     *  (CallMatch.endOf) - or switched off within [slackMs] after, where
     *  the real end may lie when only the log's end is known: the log's
     *  length leaves the ring or the dialling out (CallHistory.offAtEnd
     *  gives none with a stamp). Off and on again before the end: not
     *  this. Pure. */
    internal fun offAtEnd(history: List<Pair<Long, State>>, end: Long, slackMs: Long): Boolean =
        inAtEnd(State.OFF, history, end, slackMs)

    /** [offAtEnd], for Start fresh: a call it cut, setup undone at its end.
     *  Pure. */
    internal fun undoneAtEnd(history: List<Pair<Long, State>>, end: Long, slackMs: Long): Boolean =
        inAtEnd(State.SETUP, history, end, slackMs)

    private fun inAtEnd(state: State, history: List<Pair<Long, State>>, end: Long, slackMs: Long): Boolean =
        stateAt(history, end) == state || history.any { it.first in end..(end + slackMs) && it.second == state }

    internal fun parse(entries: Set<String>): List<Pair<Long, State>> =
        entries.mapNotNull { entry ->
            val time = entry.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
            val state = runCatching { State.valueOf(entry.substringAfter(':')) }.getOrNull() ?: return@mapNotNull null
            time to state
        }.sortedBy { it.first }
}
