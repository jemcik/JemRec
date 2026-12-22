package com.jemcik.jemrec.answering

import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * An audio file's sound, up to [maxSeconds] of it, gathered as a decoder hands
 * it out and made into what a greeting is: one channel at [toRate]. The
 * channels are averaged, so a file with sound on one side alone is not half
 * lost - only quieter, which Greeting evens.
 *
 * Plain Kotlin, tested off the phone (FileSoundTest).
 */
internal class FileSound(private val toRate: Int, private val maxSeconds: Int) {
    private var rate = 0
    private var channels = 0
    private var mono = ShortArray(0)
    private var count = 0

    /** It runs past [maxSeconds]: no more of it is taken. */
    var tooLong = false
        private set

    /** What [take] is handed next. A decoder may correct what the file said -
     *  HE-AAC's gives twice the file's rate - before its first sound; a rate
     *  changed after it would play what came before at the wrong speed, and
     *  no such file is taken. */
    fun format(rate: Int, channels: Int) {
        require(rate in RATES && channels > 0) { "$rate Hz, $channels channels" }
        check(count == 0 || rate == this.rate) { "$rate Hz after ${this.rate}" }
        this.rate = rate
        this.channels = channels
    }

    /** The next of the sound, interleaved; false once it is too long, and
     *  the rest need not be decoded. */
    fun take(pcm: ShortBuffer): Boolean {
        val frames = pcm.remaining() / channels
        if (count + frames > maxSeconds * rate) {
            tooLong = true
            return false
        }
        if (mono.size < count + frames) {
            mono = mono.copyOf(maxOf(count + frames, min(mono.size * 2, maxSeconds * rate), rate))
        }
        repeat(frames) {
            var sum = 0
            repeat(channels) { sum += pcm.get() }
            mono[count++] = (sum / channels).toShort()
        }
        return true
    }

    /** All of it, at [toRate]. */
    fun samples(): ShortArray = resample(mono, count, rate, toRate)

    companion object {
        /** What a file's sound may be at: a telephone's 8 kHz, and half that
         *  to be safe, to a studio's 192. */
        private val RATES = 4_000..192_000

        /** The filter's zero crossings either side of its middle, and Kaiser's
         *  beta for about 70 dB (0.1102 * (A - 8.7)), as the recorder's
         *  Upsampler has it. */
        private const val CROSSINGS = 32
        private const val BETA = 0.1102 * (70 - 8.7)

        /** Where the filter is 6 dB down, of the lower of the two rates' own
         *  limit: with 64 taps it is flat to 0.86 of it - 3.4 kHz of a
         *  telephone's 4 - and about 70 dB down past it. */
        private const val CUTOFF = 0.93

        /**
         * The first [count] of [from]'s samples at [fromRate], as they sound at
         * [toRate]: a low-pass (a Kaiser-windowed sinc) read at each new
         * sample's place between the old ones. The places repeat, so the filter
         * is worked out once for each. Every one of them adds up to 1, so the
         * level stays; past either end the sound is silence.
         */
        internal fun resample(from: ShortArray, count: Int, fromRate: Int, toRate: Int): ShortArray {
            if (fromRate == toRate) return from.copyOf(count)
            val common = gcd(fromRate, toRate)
            val places = toRate / common
            val step = fromRate / common
            // In the old samples' spacing: wider where the new rate is the
            // lower one, whose limit is then the one to keep under.
            val limit = CUTOFF * min(1.0, toRate.toDouble() / fromRate)
            val half = ceil(CROSSINGS / limit).toInt()
            val filters = arrayOfNulls<FloatArray>(places)
            return ShortArray((count.toLong() * toRate / fromRate).toInt()) { n ->
                val at = n.toLong() * step
                val middle = (at / places).toInt()
                val place = (at % places).toInt()
                val filter = filters[place] ?: filter(place.toDouble() / places, limit, half).also { filters[place] = it }
                var sum = 0.0
                for (k in filter.indices) {
                    val i = middle + k - half + 1
                    if (i in 0 until count) sum += filter[k] * from[i]
                }
                Math.round(sum).coerceIn(Short.MIN_VALUE.toLong(), Short.MAX_VALUE.toLong()).toInt().toShort()
            }
        }

        /** The filter for a place [past] the old sample before it: what each
         *  of the 2 * [half] old samples around it counts for. */
        private fun filter(past: Double, limit: Double, half: Int): FloatArray {
            val taps = DoubleArray(2 * half) { k ->
                val x = k - half + 1 - past
                val r = x / half
                if (r <= -1 || r >= 1) 0.0 else sinc(limit * x) * bessel(BETA * sqrt(1 - r * r))
            }
            val sum = taps.sum()
            return FloatArray(taps.size) { (taps[it] / sum).toFloat() }
        }

        private fun sinc(x: Double): Double = if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)

        /** The modified Bessel function I0, by its series. */
        private fun bessel(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            var k = 1
            while (term > sum * 1e-12) {
                term *= (x / 2 / k) * (x / 2 / k)
                sum += term
                k++
            }
            return sum
        }

        private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
    }
}
