package com.jemcik.jemrec.diag.ops

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.jemcik.jemrec.calls.CallHistory
import com.jemcik.jemrec.recordings.RecordingLibrary
import com.jemcik.jemrec.recordings.Waveforms
import kotlinx.coroutines.delay

/**
 * The Calls tab's reading of the newest call begun at or after `since`
 * (wall clock, ms), taken as the tab takes it (Reading: CallHistory.before,
 * RecordingLibrary.read, CallHistory.load), 150 ms after each reading for
 * at most `ms`, until that call reads `until` (RECORDED unless given: the
 * answering machine's test call ends as TEST_CALL). Each change of what it
 * read is one line:
 * "<ms in> <STATUS>", or "<ms in> none" before the call log has the call's
 * row. The emulator check after_call_status sends it just before a recorded
 * call's hang-up: from the row's write to the save, a reading must say
 * PENDING or RECORDED, nothing else - it said NOT_RECORDED, then DELETED,
 * until 1.16.1 (the Android 12 and 17 emulators, 2026-12-07). The check
 * test_call_wifi sends it before its test call's end: PENDING, then
 * TEST_CALL - it read NOT_RECORDED until the app's wake landed (1.16.1's
 * review).
 */
internal object CallStatusOp : DiagOp {
    override suspend fun run(appContext: Context, intent: Intent) {
        val since = intent.getLongExtra("since", 0L)
        val forMs = intent.getIntExtra("ms", 15_000).toLong()
        val until = intent.getStringExtra("until") ?: CallHistory.Status.RECORDED.name
        val start = SystemClock.elapsedRealtime()
        val changes = mutableListOf<String>()
        var last: String? = null
        var lastSeen: String? = null
        while (SystemClock.elapsedRealtime() - start < forMs) {
            // In the tab's own order (CallHistory.Before).
            val before = CallHistory.before(appContext)
            val library = RecordingLibrary.read(appContext)
            val (recordings, trashed) = library
            val newest = CallHistory.load(appContext, before, recordings, trashed, library.answered).firstOrNull { it.at >= since }
            val now = newest?.status?.name ?: "none"
            if (now != last) {
                changes += "${SystemClock.elapsedRealtime() - start} $now"
                last = now
            }
            // What the reading was made of, in the log only (not the report,
            // which the check parses): the newest recording listed, as the
            // match takes it, and the call - to trace a status that is wrong.
            val listed = recordings.firstOrNull()?.let {
                "${it.name} start=${it.matchedStart} in=${it.incoming} ms=${it.durationMillis} " +
                    "writing=${Waveforms.isBeingWritten(it.name)}"
            } ?: "nothing"
            val seen = "$now: call at=${newest?.at} in=${newest?.incoming}; ${recordings.size} listed, newest $listed"
            if (seen != lastSeen) {
                Log.i("JemRec", "callstatus: ${SystemClock.elapsedRealtime() - start} $seen")
                lastSeen = seen
            }
            if (now == until) break
            delay(150)
        }
        report(appContext, "callstatus", changes.joinToString("\n"))
    }
}
