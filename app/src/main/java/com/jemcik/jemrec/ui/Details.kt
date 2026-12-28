package com.jemcik.jemrec.ui

import android.app.Application
import com.jemcik.jemrec.recordings.Recording
import com.jemcik.jemrec.recordings.SoundFacts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What the details sheet shows: [recording] as the row it was opened from has
 * it - on the Calls tab that call's name and time - and what its file says of
 * its [sound], once [read].
 *
 * As they were at the tap, as Share's is: a recording deleted or renamed
 * under the open sheet leaves it as it is.
 */
data class RecordingDetails(
    val recording: Recording,
    /** Whether the file has answered, one way or the other. */
    val read: Boolean = false,
    /** Null with [read]: the file could not be read, or is not Opus. */
    val sound: SoundFacts? = null,
)

/** Reads a recording's file for its details. A test's stand-in holds one up,
 *  as a cloud's folder does. */
internal var readSound: (Application, Recording) -> SoundFacts? = SoundFacts.Companion::of

/**
 * A recording's details, from the player on either tab: the sheet up at once
 * with what the list knows, and the file asked for the rest - a cloud's folder
 * may take seconds to give its first bytes.
 */
internal class Details(
    private val app: Application,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<UiState>,
) {
    private var reading: Job? = null

    fun open(recording: Recording) {
        reading?.cancel()
        state.update { it.copy(details = RecordingDetails(recording)) }
        reading = scope.launch {
            // Closed meanwhile, this ends at withContext: its answer is for a
            // sheet no longer there, or for another recording's.
            val sound = withContext(Dispatchers.IO) { readSound(app, recording) }
            state.update { it.copy(details = it.details?.copy(read = true, sound = sound)) }
        }
    }

    fun dismiss() {
        reading?.cancel()
        reading = null
        state.update { it.copy(details = null) }
    }
}
