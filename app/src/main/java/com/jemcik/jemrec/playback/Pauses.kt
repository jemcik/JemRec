package com.jemcik.jemrec.playback

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import com.jemcik.jemrec.audio.PcmDecoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ShortBuffer
import java.util.concurrent.CopyOnWriteArrayList

/** A stretch of a recording, in its own ms: [untilMs] is the first after it. */
internal data class Stretch(val fromMs: Long, val untilMs: Long)

/**
 * The long pauses of a recording, for the player to go over with Skip silence
 * on (RecordingPlayer): each is left a second of itself, the half after the
 * last word and the half before the next. Shorter ones play as recorded, so
 * talk keeps its rhythm.
 *
 * Found ahead of the sound, in its order, as the recording is read by the
 * decoder the waveforms use: 30 minutes took it 6.9 s on the Honor
 * (2026-10-23, Waveforms), so what plays is far behind it.
 *
 * Not Media3's SilenceSkippingAudioProcessor, which cuts the sound on its way
 * to the phone's audio. With its own numbers it cut inside talk, about 2,100
 * times an hour in the user's 49 recordings (2026-12-31) - what AntennaPod's
 * users call abrupt (#4229). With these, built and measured on the Android 12
 * and 17 emulators (2027-01-01, Media3 1.11.1), a pause of five minutes
 * stopped the recording for good: the player loads 50 s past the place heard,
 * the cutter took them in and gave nothing out, and the place stood still. A
 * pause of 30 s took 0.7 to 0.8 s to get through, and the sound ran dry. Sent
 * over it, the player does nothing it does not do for a tap on the waveform.
 * Tubular goes over SponsorBlock's segments so, on the same player.
 */
internal class Pauses {

    private val stretches = CopyOnWriteArrayList<Stretch>()

    /** How many there are to go over. */
    val count: Int get() = stretches.size

    /** Nobody heard from [fromMs] until [untilMs]. Said in their order. */
    fun found(fromMs: Long, untilMs: Long) {
        if (untilMs - fromMs < LEFT_MS + LEAST_SAVED_MS) return
        stretches += Stretch(fromMs + LEFT_MS / 2, untilMs - LEFT_MS / 2)
    }

    /** The stretch to go over next, with the sound at [atMs] and [speed]
     *  times as fast as recorded: the one it is in, or the first after it. Not
     *  one it is so far into that going over the rest would save nothing. */
    fun next(atMs: Long, speed: Float = 1f): Stretch? =
        stretches.firstOrNull { it.untilMs - maxOf(atMs, it.fromMs) >= LEAST_SAVED_MS * speed }

    companion object {
        /** What is left of a long pause, half of it at each end. */
        const val LEFT_MS = 1_000L

        /** The least going over a pause is worth, in time heard: sent
         *  somewhere, the player is silent itself, for about a tenth of a
         *  second on the emulators and 0.2 to 0.3 s on the Honor (2027-01-02),
         *  at any speed. At twice, half a second of the recording. */
        const val LEAST_SAVED_MS = 250L
    }
}

/**
 * Where nobody is heard, in a sound fed to it from its start ([feed]): told
 * [found] of each stretch between two sounds, and of the last, to the end
 * ([finish]).
 *
 * Both sides have to be quiet, and every sample of them: a click, a breath, a
 * noisy line or music on hold is sound, and is played. [QUIET] is -40 dBFS, ten
 * decibels stricter than Media3's own limit (1024): the end of a word is
 * quiet, and so is a voice far from its phone.
 */
internal class PauseFinder(private val found: (fromMs: Long, untilMs: Long) -> Unit) {

    private var rate = 48_000
    private var channels = 2
    private var chunk = ShortArray(0)

    /** When the last sound was, and how far the recording has been read. */
    private var soundUs = 0L
    private var readUs = 0L

    fun format(sampleRate: Int, channels: Int) {
        rate = sampleRate.coerceAtLeast(1)
        this.channels = channels.coerceAtLeast(1)
    }

    /** [pcm], every channel by turns, from [atUs] in the recording on. */
    fun feed(pcm: ShortBuffer, atUs: Long) {
        // Copied out whole, as the waveforms do: a sample at a time from the
        // decoder's buffer is a call a sample.
        val n = pcm.remaining()
        if (chunk.size < n) chunk = ShortArray(n)
        pcm.get(chunk, 0, n)
        fun at(i: Int) = atUs + i / channels * MICROS / rate
        // Counted in samples, and a time worked out only for a pause: a second
        // of a call is 96,000 of them.
        val told = TOLD_US * rate / MICROS * channels
        var last = NONE
        for (i in 0 until n) {
            val sample = chunk[i].toInt()
            if (sample in -QUIET..QUIET) continue
            if (last == NONE) {
                if (at(i) - soundUs >= TOLD_US) found(soundUs / 1_000, at(i) / 1_000)
            } else if (i - last >= told) {
                found(at(last) / 1_000, at(i) / 1_000)
            }
            last = i
        }
        if (last != NONE) soundUs = at(last)
        readUs = at(n)
    }

    /** That was all of it. */
    fun finish() {
        if (readUs - soundUs >= TOLD_US) found(soundUs / 1_000, readUs / 1_000)
    }

    companion object {
        const val QUIET = 327
        private const val MICROS = 1_000_000L
        private const val NONE = -1

        /** Shorter is not told: what is done with a pause is Pauses'. */
        private const val TOLD_US = 500_000L
    }
}

/**
 * One recording read for its pauses, in the background, from when it is made:
 * [pauses] fills as it goes, and [onFound] is told of more, on that thread.
 * One that cannot be read has none, and plays as recorded.
 */
internal class PauseReading(
    val uri: Uri,
    /** Reads it through, asking whether to go on. The tests' stand in. */
    read: (Uri, PauseFinder, goOn: () -> Boolean) -> Unit,
    onFound: () -> Unit,
) {
    val pauses = Pauses()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        scope.launch {
            val began = SystemClock.elapsedRealtime()
            val finder = PauseFinder { from, until ->
                val before = pauses.count
                pauses.found(from, until)
                if (pauses.count > before) onFound()
            }
            try {
                read(uri, finder) { isActive }
                if (isActive) finder.finish()
            } catch (e: Exception) {
                Log.w(TAG, "player: pauses not looked for: $e")
            }
            Log.i(TAG, "player: ${pauses.count} long pauses, read in ${SystemClock.elapsedRealtime() - began} ms${if (isActive) "" else ", stopped"}")
        }
    }

    fun stop() = scope.cancel()

    companion object {
        private const val TAG = "JemRec"

        /** With Android's own decoder, packets joined (PcmDecoder). Asked at
         *  every turn whether to go on, not with each sound alone: a decoder
         *  that gives none would be read for a player long gone. */
        fun decoding(context: Context): (Uri, PauseFinder, () -> Boolean) -> Unit = { uri, finder, goOn ->
            PcmDecoder.decode(
                { it.setDataSource(context, uri, null) },
                onFormat = finder::format,
                onPcm = { pcm, atUs ->
                    finder.feed(pcm, atUs)
                    true
                },
                join = true,
                goOn = goOn,
            )
        }
    }
}
