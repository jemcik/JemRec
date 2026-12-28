package com.jemcik.jemrec.recordings

import android.content.Context
import com.jemcik.jemrec.audio.OggPages
import com.jemcik.jemrec.audio.OpusHead
import java.io.InputStream
import kotlin.math.roundToInt

/**
 * What only a recording's file says of its sound, for its details: [channels]
 * and the [sampleRate] in Hz, 0 where the file does not say.
 *
 * Read from the file and not taken for granted, though every recording of
 * JemRec's is Opus in stereo at 48 kHz: a chosen folder lists any .ogg in it.
 * The rate is that of the sound the encoder was given - Opus is played at 48
 * kHz whatever it says, and 0 is allowed (RFC 7845, 5.1).
 *
 * THE FIRST PAGE AND NO MORE: OpusHead is alone on it (RFC 7845, 3). bcr-gui
 * made its player ready to show a recording, which took about a minute for an
 * hour's call (its issues 130 and 162).
 */
data class SoundFacts(val channels: Int, val sampleRate: Int) {

    internal companion object {
        /** The [recording]'s own; null where its file cannot be read, or is
         *  not Opus. Opens it: off the main thread. */
        fun of(context: Context, recording: Recording): SoundFacts? =
            runCatching { recording.location.read(context).use(::read) }.getOrNull()

        /** The same of the file starting with [input]. */
        fun read(input: InputStream): SoundFacts? {
            val first = OggPages.readPage(input) ?: return null
            val head = runCatching { OpusHead.parse(first.body()) }.getOrNull() ?: return null
            return SoundFacts(head.channels, head.inputRate.coerceAtLeast(0)).takeIf { it.channels > 0 }
        }

        /**
         * What a recording of [bytes] and [millis] comes to, in kbps; null
         * where either is not known. An average, and not the quality it was
         * recorded at, which is not in the file: at 32 Opus gives quiet
         * stretches fewer bits - 23.4 for a phone call - while at 128 one came
         * to 129.4, and before 1.2 to about 140 (the Honor, 2026-11-16;
         * ARCHITECTURE, Quality and size).
         */
        fun averageKbps(bytes: Long, millis: Long): Int? =
            if (bytes <= 0 || millis <= 0) null else (bytes * 8.0 / millis).roundToInt().takeIf { it > 0 }
    }
}
