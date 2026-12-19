package com.jemcik.jemrec.ui

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import com.jemcik.jemrec.recordings.Recording
import com.jemcik.jemrec.recordings.Recordings
import com.jemcik.jemrec.recordings.Waveforms
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/** How often the fill-in looks at the rows again though none came or went:
 *  one it passed over for the moment - its half hour not up, its file still
 *  being written - is seen to without a scroll. */
private const val LOOK_AGAIN_MS = 60_000L

/** How long a recording the waveform fill-in could not decode waits before
 *  it is tried again: long enough that a file that will not decode does not
 *  log its warning at every refresh, short enough that one that failed for
 *  the moment gets its waveform the same day. */
private const val RETRY_UNDECODABLE_MS = 30 * 60_000L

/**
 * Rows of the list draw each recording's waveform, from its cache (see
 * rememberRowLevels). A call saved since the waveform player has one
 * (AfterCall); one recorded before has none until it is played - so they
 * are worked out here, for the rows on screen that have none
 * (RowsWithoutWaveform), newest first, one at a time. Measured on the Honor
 * (2026-10-23): 0.14 s a minute-long call, 2.5 s a half-hour one - once each,
 * then read from the cache.
 *
 * ONLY WHAT IS LOOKED AT. Until 1.19.2 it went over the whole library after
 * every reading of the list, newest first: ten minutes and more for 2,000
 * recordings, up to four decoders at a time, while a row scrolled to waited
 * its turn behind every newer one - and whatever else read files then took
 * the longer for it, the next reading's opening of them 43% (the OnePlus 13,
 * 2026-12-18; issue #211).
 *
 * Only while the app is on screen ([whileShown], MainScreen): it ran on when
 * the app was left, with up to four decoders a call, during the next call
 * too. One that cannot be decoded is tried again after half an hour
 * (RETRY_UNDECODABLE_MS) - or at once by a new view model's fill-in, after
 * JemRec was closed from Recents or its process ended. The levels of
 * recordings no longer kept go at each reading ([prune]).
 */
internal class WaveformFill(
    private val app: Application,
    private val scope: CoroutineScope,
    private val state: StateFlow<UiState>,
) {
    /** Recordings the fill-in could not decode, or not keep the waveform of -
     *  the phone's storage full - and when: tried each time
     *  one came up, each logged its warning again and again; never again for
     *  the life of the process, one that failed only for the moment - its
     *  codec not to be had while AfterCall decoded another - kept no
     *  waveform for days. Tried again after RETRY_UNDECODABLE_MS. */
    private val undecodable = ConcurrentHashMap<Tried, Long>()

    /** One tried: by its address too, another folder's file of the same name
     *  being another. */
    private data class Tried(val name: String, val uri: Uri)
    private val Recording.tried get() = Tried(name, uri)

    /** Works out what the rows on screen are without, for as long as it is
     *  let run: it ends only by being stopped, and the recording under way
     *  is then left, nothing of it kept. */
    suspend fun whileShown() = withContext(Dispatchers.IO) {
        while (true) {
            val rows = withTimeoutOrNull(LOOK_AGAIN_MS) { RowsWithoutWaveform.rows.first { next(it) != null } }
            val row = rows?.let(::next) ?: continue
            Waveforms.levels(app, row.name, row.uri, keepGoing = { isActive })
            // By what is kept, not by what came back: levels worked out and
            // not written - a full phone - came back at once from memory, and
            // the same row was next again, without end (review round 1).
            if (isActive && !Waveforms.isBeingWritten(row.name) && !Waveforms.has(app, row.name)) {
                undecodable[row.tried] = SystemClock.elapsedRealtime()
            }
        }
    }

    /** The newest of [rows] to work out: not one kept since its row asked,
     *  nor one that failed lately. */
    private fun next(rows: List<Recording>): Recording? = rows
        .filter { row ->
            val failedAt = undecodable[row.tried]
            (failedAt == null || SystemClock.elapsedRealtime() - failedAt >= RETRY_UNDECODABLE_MS) &&
                !Waveforms.isBeingWritten(row.name) && !Waveforms.has(app, row.name)
        }
        .maxByOrNull { it.startedAtMillis ?: 0L }

    /** A reading landed: the levels of recordings no longer kept go. */
    fun prune(): Job = scope.launch(Dispatchers.IO) {
        val now = state.value
        // Not over a list that is not the phone's: the debug build's
        // invented calls, or none for want of the audio permission -
        // every waveform would go, to be worked out again. Nor over one a
        // place did not answer: a chosen folder lost a while had every
        // waveform of its recordings worked out again when it came back
        // (1.19's lows, E1).
        if (Recordings.override == null && now.canReadAudio && now.everyPlaceAnswered) {
            Waveforms.prune(app, (now.recordings + now.trashed).map { it.name })
        } else if (!now.everyPlaceAnswered) {
            Log.i("JemRec", "waveforms: none forgotten, a place did not answer")
        }
    }
}
