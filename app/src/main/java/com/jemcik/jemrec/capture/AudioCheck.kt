package com.jemcik.jemrec.capture

import android.content.Context
import android.net.Uri
import android.util.Log
import com.jemcik.jemrec.audio.PcmDecoder
import kotlin.math.sqrt

/**
 * Did a saved recording actually catch anyone talking?
 *
 * WHY THE SAVE ITSELF CANNOT TELL
 *
 * The saver counts packets, and a packet is not a voice. On a phone whose
 * audio HAL mutes the call to third parties - always, or only on Wi-Fi
 * calling, or only on speaker - the capture still opens and the encoder still
 * produces twenty-millisecond packets for the whole call. They are packets of
 * silence. The file has the right length and plays, and the user finds out it
 * holds nothing on the day they need it. That is the most expensive way for a
 * call recorder to fail, and every recorder's issue tracker has it: "files
 * have bytes but play silent".
 *
 * So the finished file is decoded and measured, once, right after it is saved.
 *
 * WHAT IT MEASURES
 *
 * Twenty-millisecond frames, per channel, and whether each is louder than
 * [ACTIVE_RMS] - roughly -45 dBFS, well under speech and well over the
 * near-zero a muted capture produces. Then:
 *
 *   - SILENT: almost no frame on any channel had sound in it.
 *   - ONE_SIDE: the two channels carry DIFFERENT audio, one has sound and
 *     the other has none. MEASURED, NEVER REPORTED. It reads like "one side
 *     of the call is missing" and on the phone this was built on it is not:
 *     a 27-second call there had one channel at 10 active frames out of 1352
 *     and the other at 726 - and played back, both voices were in it. The
 *     Honor's capture can put the whole call in one channel. So a dead
 *     channel is logged, for the day the two sides are split on purpose,
 *     and the user is told only about a recording with no sound at all.
 *   - FINE, or UNKNOWN for a recording too short to judge: under ten
 *     seconds, unless a channel has already had three seconds of sound
 *     (then judged - never silent). The first seconds after an answer often
 *     hold no voice, and
 *     half a second of it - the floor below - is easily not there yet: a
 *     5.5 s part a lost recorder left of a WhatsApp call held 4.5 s of live
 *     line (-62 to -73 dB) and then about a second of voice, and was told
 *     "silent" (the Honor, 2026-11-19). A capture muted on every call is said
 *     at the next call of ten seconds or more; one muted only on some calls -
 *     Wi-Fi calling, on some phones - goes unsaid on a call under ten.
 *
 * A call recorded in parts (a recorder lost and brought back mid-call) is
 * judged as one: silent only if every part long enough to judge is
 * ([ofCall]).
 *
 * It stops as soon as every channel has had a few seconds of sound, which for
 * an ordinary call is within its first minute, and never reads more than
 * [MAX_FRAMES] - ten minutes - so a silent hour-long file costs seconds, not a
 * minute of decoding.
 *
 * The thresholds are measured guesses, not facts about every phone, so every
 * verdict is logged with the numbers it came from.
 */
internal object AudioCheck {

    private const val TAG = "JemRec"

    /** About -45 dBFS in 16-bit samples. */
    internal const val ACTIVE_RMS = 180.0

    /** Three seconds of sound on every channel and the call is plainly fine. */
    internal const val ENOUGH_ACTIVE = 150

    /** Shorter than this - ten seconds - and there is too little to judge:
     *  three seconds until 1.4, and a part with a second of voice at its end
     *  was called silent (see above). */
    internal const val MIN_FRAMES = 500

    /** Ten minutes. A file still silent after that is silent. */
    internal const val MAX_FRAMES = 30_000

    /** Half a second of sound in the whole call reads as none. */
    internal const val SILENT_FLOOR = 25

    /** A channel with a fiftieth of the other's sound is a dead side. */
    internal const val DEAD_RATIO = 50

    /** Channels whose difference carries this share of their energy are two
     *  different signals, not one mix copied twice. */
    internal const val SEPARATE_RATIO = 0.5

    enum class Verdict { FINE, SILENT, ONE_SIDE, UNKNOWN }

    /** What the decode found, before any judgement. */
    data class Levels(
        val frames: Int,
        val active: IntArray,
        val separate: Boolean,
    )

    /**
     * Where each measurement goes besides the log. Null in a shipped build;
     * the debug build points it at a file, because MagicOS 11 encrypts a
     * third-party app's log lines in logcat, and these numbers are the ones
     * worth reading on a real phone when tuning the thresholds above.
     */
    @Volatile
    var onMeasured: ((String) -> Unit)? = null

    /** A verdict in place of the decode, for tests of what follows it
     *  (AfterCallNotificationTest): Robolectric has no decoder. */
    @androidx.annotation.VisibleForTesting
    @Volatile
    internal var override: ((Uri) -> Verdict)? = null

    fun check(context: Context, uri: Uri): Verdict {
        override?.let { return it(uri) }
        val levels = runCatching { measure(context, uri) }
            .onFailure { Log.w(TAG, "audiocheck: could not decode $uri", it) }
            .getOrNull() ?: return Verdict.UNKNOWN
        return classify(levels).also {
            val line = "audiocheck: frames=${levels.frames} active=${levels.active.joinToString("/")} " +
                "separate=${levels.separate} -> $it"
            Log.i(TAG, line)
            val _ = onMeasured?.let { sink -> runCatching { sink(line) } }
        }
    }

    /** A call's verdict from its parts' (each [check]ed): silent only if every
     *  part that could be judged is; nothing judged, unknown. */
    internal fun ofCall(parts: List<Verdict>): Verdict {
        val judged = parts.filter { it != Verdict.UNKNOWN }
        return when {
            judged.isEmpty() -> Verdict.UNKNOWN
            judged.all { it == Verdict.SILENT } -> Verdict.SILENT
            Verdict.FINE in judged -> Verdict.FINE
            else -> Verdict.ONE_SIDE
        }
    }

    internal fun classify(levels: Levels): Verdict {
        // Short, but with sound enough on its loudest channel: judged - it
        // cannot come out silent. The meter stops as soon as each channel has
        // had ENOUGH_ACTIVE, often within the first ten seconds, and the
        // Honor puts a whole call in one channel; either way such a part came
        // out UNKNOWN once MIN_FRAMES went to ten seconds, was left out of
        // the call's verdict, and a silent part made the call "silent"
        // (review rounds 2 and 3 of 1.4).
        if (levels.frames < MIN_FRAMES && (levels.active.maxOrNull() ?: 0) < ENOUGH_ACTIVE) return Verdict.UNKNOWN
        val most = levels.active.maxOrNull() ?: 0
        if (most < maxOf(SILENT_FLOOR, levels.frames / 200)) return Verdict.SILENT
        if (levels.active.size == 2 && levels.separate) {
            val least = levels.active.min()
            if (most >= ENOUGH_ACTIVE && least < maxOf(SILENT_FLOOR / 2, most / DEAD_RATIO)) {
                return Verdict.ONE_SIDE
            }
        }
        return Verdict.FINE
    }

    private fun measure(context: Context, uri: Uri): Levels {
        var meter: Meter? = null
        // Packets joined, as the waveform's are (OpusPackets): the same
        // samples, a third of the time - and the notification waits for
        // this. A call with one side near silent, as the Honor can give,
        // never stops early: a packet at a time, its first ten minutes took
        // about a second a minute (the Honor, 2026-10-23).
        PcmDecoder.decode(
            context, uri,
            onFormat = { rate, channels -> meter?.reshape(rate, channels) ?: run { meter = Meter(rate, channels) } },
            onPcm = { pcm, _ -> meter!!.run { feed(pcm); !done } },
            join = true,
        )
        return meter!!.levels()
    }

    /**
     * Frame-by-frame loudness per channel, plus how different the two
     * channels are. Fed interleaved 16-bit PCM in whatever chunks the decoder
     * hands out; frames straddle chunk boundaries.
     */
    private class Meter(sampleRate: Int, channels: Int) {
        private var perFrame = sampleRate / 50
        private var channels = channels.coerceIn(1, 2)
        private var squares = DoubleArray(this.channels)
        private var filled = 0
        private var difference = 0.0
        private var energy = 0.0
        var frames = 0
            private set
        private var active = IntArray(this.channels)

        val done: Boolean
            get() = frames >= MAX_FRAMES || active.all { it >= ENOUGH_ACTIVE }

        fun reshape(sampleRate: Int, channels: Int) {
            if (frames > 0 || filled > 0) return
            perFrame = sampleRate / 50
            this.channels = channels.coerceIn(1, 2)
            squares = DoubleArray(this.channels)
            active = IntArray(this.channels)
        }

        fun feed(pcm: java.nio.ShortBuffer) {
            while (pcm.remaining() >= channels && !done) {
                var previous = 0.0
                for (c in 0 until channels) {
                    val s = pcm.get().toDouble()
                    squares[c] += s * s
                    if (c == 1) difference += (s - previous) * (s - previous)
                    previous = s
                }
                if (++filled == perFrame) endFrame()
            }
        }

        private fun endFrame() {
            for (c in 0 until channels) {
                if (sqrt(squares[c] / filled) >= ACTIVE_RMS) active[c]++
                energy += squares[c] / channels
                squares[c] = 0.0
            }
            filled = 0
            frames++
        }

        fun levels() = Levels(
            frames = frames,
            active = active.copyOf(),
            separate = channels == 2 && energy > 0 && difference >= SEPARATE_RATIO * energy,
        )
    }
}
