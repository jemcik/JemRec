package com.jemcik.jemrec.recordings

import android.content.Context
import androidx.core.content.edit
import com.jemcik.jemrec.Prefs

/**
 * Settings' "Phone calls in mono": how the recorder asks Android for a phone
 * call's sound (its CallForm.java), for calls recorded from then on. Off,
 * the call capture is asked for in stereo at 48 kHz, as every call was until
 * 1.13; on, in mono at 16 kHz, as BCR and ShizuCallRecorder ask for it.
 *
 * WHY A CHOICE. Some phones hand over only their owner's voice in stereo:
 * a OnePlus Nord CE 2 Lite (issue #145, 2026-11-27) did so with JemRec, and
 * a OnePlus Nord CE 5G and a Galaxy S20+ did so with ShizuCallRecorder, whose
 * users then got both sides in mono (its issues #57 and #130, October 2026).
 * Others work the other way round - a Sony gave silence in mono and both sides
 * in stereo (BCR #943) - and nothing a recording holds tells a phone that
 * mixed both sides into one signal from one that gave only the uplink. So it
 * is the person who heard the call who chooses, and stereo stays the default.
 */
internal object MonoCallsSetting {

    const val KEY = "phone_calls_mono"

    fun of(context: Context): Boolean = Prefs.of(context).getBoolean(KEY, false)

    fun set(context: Context, on: Boolean) {
        Prefs.of(context).edit { putBoolean(KEY, on) }
    }

    /** What the recorder is told, at spawn and on a change: "mono" or
     *  "stereo" (its CallForm.parse). */
    fun wire(context: Context): String = if (of(context)) "mono" else "stereo"
}
