package com.jemcik.jemrec.answering

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.jemcik.jemrec.sumOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The answering machine's greeting, from the app's side.
 *
 * The recorder records it - the app holds no microphone permission (see
 * docs/ARCHITECTURE.md) - or the user picks an audio file ([GreetingFile]),
 * and the recorder plays it into calls. The app trims it, evens its level,
 * keeps the master copy here, and sends the result to the recorder, again
 * whenever a recorder is built that does not have it.
 *
 * Raw 16-bit little-endian mono PCM at 48 kHz, as the recorder plays it.
 */
object Greeting {

    const val RATE = 48_000
    private const val FILE = "greeting.pcm"

    /** Thirty seconds at most, as the recorder records it. */
    const val MAX_SECONDS = 30

    /**
     * The take that may have the microphone, for the whole process: nothing
     * JemRec plays starts meanwhile - not from any of its screens, not from
     * the media notification - as over the loudspeaker it would go into the
     * greeting. Left in the background, a take records on, and a recording
     * played from the notification then would have. Held by one take and let
     * go by that one only: a hold left from a screen closed since, or from a
     * second window, let go of another's.
     */
    private val takeHolder = MutableStateFlow<Any?>(null)

    /** The take holding the microphone, null if none, for a screen to show:
     *  another window's take greys this one's Record, Delete and preview, as
     *  its own does - a preview would go into the take, and a delete take the
     *  greeting it may replace. */
    val holder: StateFlow<Any?> = takeHolder.asStateFlow()

    /** A take may have the microphone ([hold]). */
    val takeListening: Boolean get() = takeHolder.value != null

    /** [take] may have the microphone; false if another holds it. A take
     *  that takes it stops the greeting's preview, in whichever window it
     *  plays: over the loudspeaker it would go into the take. */
    fun hold(take: Any): Boolean {
        if (maker.value.let { it != null && it !== take }) return false
        if (!takeHolder.compareAndSet(null, take) && takeHolder.value !== take) return false
        stopPreview()
        ending.set(null)
        return true
    }

    /**
     * The take stopped and being made a greeting of - fetched from the
     * recorder, evened, saved and sent back - in whichever window it began,
     * which may close meanwhile: no take starts then, as it would overwrite
     * the file being read, and the greeting is not deleted, which the saving
     * would undo. A preview may play: the microphone is shut.
     */
    private val maker = MutableStateFlow<Any?>(null)

    /** The take being made a greeting of ([make]), null if none. */
    val making: StateFlow<Any?> = maker.asStateFlow()

    /** [take], stopped, is being made a greeting of. */
    fun make(take: Any) {
        maker.value = take
    }

    /**
     * [file], a pick of an audio file, is being made a greeting of, as a
     * stopped take is: false where a take has the microphone or something
     * else is being made one, in another window - each would replace the
     * other's. Asked on the main thread, as [hold] is, so neither comes
     * between the other's look and its hold.
     */
    fun makeOfFile(file: Any): Boolean {
        if (takeListening || !maker.compareAndSet(null, file)) return false
        ending.set(null)
        return true
    }

    /** [take] is a greeting now, or will not be. */
    fun made(take: Any) {
        maker.compareAndSet(take, null)
    }

    /** [take] no longer may: let go, if it is the one that holds it. */
    fun letGo(take: Any) {
        takeHolder.compareAndSet(take, null)
    }

    /** Between tests, whatever a test left holding. */
    internal fun letGoOfAnyTake() {
        takeHolder.value = null
        maker.value = null
        previewStop.set(null)
        ending.set(null)
    }

    /** How the last take made past its screen ended, when not as a
     *  greeting: for the screen opened since, which showed the old greeting
     *  with no word of it. Shown once; a new take makes it moot. */
    private val ending = AtomicReference<(() -> String)?>(null)

    /** [words], said as they are shown: the language may have changed. */
    fun ended(words: () -> String) = ending.set(words)

    /** The ending kept, once; null if none. */
    fun takeEnding(): String? = ending.getAndSet(null)?.invoke()

    /**
     * How to stop the greeting's preview now playing, in whichever window:
     * one at a time for the whole process, as within a screen, and none
     * under a take. A preview in a second window played on under the first
     * one's take, into the new greeting (read from the code).
     */
    private val previewStop = AtomicReference<(() -> Unit)?>(null)

    /** A preview started, [stop] stopping it: one playing in another window
     *  stops. */
    fun previewing(stop: () -> Unit) {
        previewStop.getAndSet(stop)?.takeIf { it !== stop }?.invoke()
    }

    /** The preview [stop] stops has ended. */
    fun previewEnded(stop: () -> Unit) {
        previewStop.compareAndSet(stop, null)
    }

    private fun stopPreview() {
        previewStop.getAndSet(null)?.invoke()
    }

    /**
     * Which greeting it is, for the app's to be told from the recorder's: its
     * length in bytes, 0 for none, and the start of its SHA-256 (sumOf), null
     * for none, for one that cannot be read, and from a recorder that does
     * not say it, as one before 1.22.
     *
     * By the length alone, until 1.22, a new greeting as long as the old one
     * was taken for it: one whose sending failed was never sent again, and
     * callers went on hearing the old one - and a file chosen with the
     * recorder stopped would have gone the same way. Lengths go in steps of
     * 20 ms ([WINDOW]), so a sentence said again is as long as before now and
     * then.
     */
    data class Id(val bytes: Long, val sum: String?) {

        /** The same greeting on both sides: by the length alone where a side
         *  says no more. */
        fun same(other: Id): Boolean =
            bytes == other.bytes && (sum == null || other.sum == null || sum == other.sum)
    }

    fun idOf(pcm: ByteArray): Id = Id(pcm.size.toLong(), if (pcm.isEmpty()) null else sumOf(pcm.inputStream()))

    /** The app's greeting's. Read whole, up to 2.9 MB: not on the main
     *  thread. */
    fun id(context: Context): Id {
        if (!present(context)) return idOf(ByteArray(0))
        val file = file(context)
        return Id(file.length(), runCatching { file.inputStream().use(::sumOf) }.getOrNull())
    }

    fun file(context: Context): File = File(context.filesDir, FILE)

    fun present(context: Context): Boolean = file(context).let { it.isFile && it.length() > 0 }

    fun seconds(context: Context): Double = file(context).length() / 2.0 / RATE

    fun save(context: Context, pcm: ByteArray) {
        val next = File(context.filesDir, "$FILE.new")
        next.writeBytes(pcm)
        check(next.renameTo(file(context))) { "could not keep the greeting" }
    }

    fun delete(context: Context) {
        file(context).delete()
    }

    /** What processing a take, or a file, came to: a greeting, or why there
     *  is none. */
    sealed interface Take {
        data class Usable(val pcm: ByteArray, val seconds: Double) : Take
        data object Silent : Take
        data object TooShort : Take

        /** A file's alone: the recorder ends a take at its thirty seconds. */
        data object TooLong : Take
    }

    /** The most the recorder takes, its Greeting.MAX_BYTES as samples: thirty
     *  seconds and a half. An MP3 of thirty runs a little over them, its
     *  encoder's own silence around it. */
    internal const val MAX_SAMPLES = MAX_SECONDS * RATE + RATE / 2

    /** Twenty milliseconds: the window levels are measured over. */
    private const val WINDOW = RATE / 50
    /** Kept before the first word and after the last. */
    private const val LEAD_MS = 150
    private const val TAIL_MS = 300
    /** Shorter than this is a cough, not a greeting. */
    private const val MIN_MS = 800
    /** Speech level: the call's uplink plays at full volume with no control
     *  over it, so the greeting brings its own level. */
    private const val TARGET_RMS_DB = -20.0
    private const val PEAK_DB = -3.0
    private const val MAX_GAIN = 8.0
    /** Below this nothing is heard, in a take or a file. */
    private const val SILENCE_DB = -50.0

    /**
     * A take made a greeting: the silence at both ends trimmed and the level
     * evened. Pure, for the tests.
     *
     * Speech is what stands 10 dB above the take's own quiet - its tenth
     * percentile, the room the microphone hears between the words - and above
     * -50 dBFS whatever that quiet is.
     */
    fun process(take: ByteArray): Take = made(toShorts(take)) { levels ->
        max(dbToLinear(SILENCE_DB) * 32768, levels.sorted()[levels.size / 10] * dbToLinear(10.0))
    }

    /**
     * A file's sound ([FileSound]) made a greeting. As a take, but for what
     * counts as silence: under -50 dBFS alone. A file has no room in it to
     * tell the words from, and may have no pauses: with a take's rule, music
     * at a steady level was no sound at all, speech over soft music lost the
     * music's 2 s before it, and music lost 1.5 s of its fade-in (made up on
     * a computer, 2026-12-21).
     */
    fun ofFile(samples: ShortArray): Take = made(samples) { dbToLinear(SILENCE_DB) * 32768 }

    /**
     * [samples] trimmed to what reaches [threshold], of the levels of their
     * windows, and evened: the level is set by those windows' RMS, then
     * limited so no peak goes past -3 dBFS.
     */
    private fun made(samples: ShortArray, threshold: (levels: DoubleArray) -> Double): Take {
        if (samples.size < WINDOW) return Take.Silent
        val levels = DoubleArray(samples.size / WINDOW) { w -> rms(samples, w * WINDOW, WINDOW) }
        val heard = threshold(levels)
        val first = levels.indexOfFirst { it >= heard }
        val last = levels.indexOfLast { it >= heard }
        if (first < 0) return Take.Silent
        val from = max(0, first * WINDOW - RATE * LEAD_MS / 1000)
        val to = min(samples.size, (last + 1) * WINDOW + RATE * TAIL_MS / 1000)
        if ((to - from) * 1000L / RATE < MIN_MS) return Take.TooShort
        if (to - from > MAX_SAMPLES) return Take.TooLong

        val speech = (first..last).map { levels[it] }.filter { it >= heard }
        val speechRms = sqrt(speech.sumOf { it * it } / speech.size)
        var peak = 1
        for (i in from until to) peak = max(peak, abs(samples[i].toInt()))
        val gain = min(
            min(dbToLinear(TARGET_RMS_DB) * 32768 / speechRms, dbToLinear(PEAK_DB) * 32768 / peak),
            MAX_GAIN,
        )
        val out = ShortArray(to - from) { i ->
            (samples[from + i] * gain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return Take.Usable(toBytes(out), out.size.toDouble() / RATE)
    }

    /** dBFS of a 16-bit RMS, for logs and tests. */
    internal fun db(linear: Double): Double = if (linear <= 0) -120.0 else 20 * log10(linear / 32768)

    private fun dbToLinear(db: Double): Double = 10.0.pow(db / 20)

    private fun rms(samples: ShortArray, from: Int, count: Int): Double {
        var sum = 0.0
        for (i in from until from + count) sum += samples[i].toDouble() * samples[i]
        return sqrt(sum / count)
    }

    internal fun toShorts(pcm: ByteArray): ShortArray = ShortArray(pcm.size / 2) { i ->
        ((pcm[2 * i].toInt() and 0xff) or (pcm[2 * i + 1].toInt() shl 8)).toShort()
    }

    internal fun toBytes(samples: ShortArray): ByteArray = ByteArray(samples.size * 2).also { out ->
        samples.forEachIndexed { i, s ->
            out[2 * i] = s.toInt().toByte()
            out[2 * i + 1] = (s.toInt() shr 8).toByte()
        }
    }

    /** Play [pcm] to the user, the way the caller will hear it but on the
     *  phone's own speaker. Returns the track, for stopping; null if the
     *  phone would not make one. */
    fun preview(pcm: ByteArray): AudioTrack? = runCatching {
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size)
            .build()
            .also { track ->
                track.write(pcm, 0, pcm.size)
                track.play()
            }
    }.getOrNull()
}
