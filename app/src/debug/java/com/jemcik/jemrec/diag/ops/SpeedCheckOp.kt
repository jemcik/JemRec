package com.jemcik.jemrec.diag.ops

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import com.jemcik.jemrec.playback.Output
import com.jemcik.jemrec.playback.PlayedAs
import com.jemcik.jemrec.playback.RecordingPlayer
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

// Recordings played faster and with their long pauses skipped, on the phone's
// own decoder and audio: the release check speed_and_pauses
// (tools/emulator_checks.py). What is done to the sound is unit-tested, and the
// player round it; what no test off a phone can say is time - whether the
// pauses are found before the sound comes to them, and how long going over one
// takes - and where the player says the sound is while it is heard (PlayClock
// runs only on a real audio track).
//
// A recording is made once: talk (noise) with pauses of half a minute, 0.7 s and
// five minutes in it, the line's hiss at -60 dBFS in them. RecordingPlayer
// plays it all with its pauses skipped, or its last six seconds as recorded.
// Every 20 ms the player is asked where it is, and that is set against where
// the sound must be: the time since its stretch began, by the speed. How long
// each pause was heard is from the end of the talk before it to the start of
// the next, as the player said them.
//   --es op speedcheck --es speed <times> --ez skip <true|false>, one run each:
//   a broadcast has a minute; --ez inside true plays it from inside the pause
//   of five minutes; --ez done true removes the recording
// Out: "speed <times> <skipping|whole> heard <ms> place <earliest> to
// <latest> ms, <n> read, pauses <of ms>:<heard ms> ..."; or "inside: first at
// <ms>, its end <ms> after Play".
internal object SpeedCheckOp : DiagOp {
    private const val RATE = 48_000

    /** Talk and pauses by turns, talk first, in ms. */
    private val PARTS = listOf(3_000, 30_000, 3_000, 700, 2_000, 300_000, 3_000)
    private val STARTS = PARTS.runningFold(0) { at, ms -> at + ms }

    /** The shortest pause gone over, and what is left at each end of it
     *  (Pauses). */
    private const val LEAST = 1_250
    private const val LEFT = 500

    /** Inside the pause of five minutes; and how long the recording may take
     *  to be read before it is played from there: 3.3 s at most on the
     *  emulators (2027-01-01). */
    private const val INSIDE = 100_000
    private const val READ_S = 30L

    override suspend fun run(appContext: Context, intent: Intent) {
        val file = File(appContext.cacheDir, "speedcheck.ogg")
        if (intent.getBooleanExtra("done", false)) {
            file.delete()
            report(appContext, "speedcheck", "speedcheck: removed")
            return
        }
        if (!file.exists()) {
            val random = java.util.Random(1)
            EncodedSound.write(file, STARTS.last() * (RATE / 1_000)) { samples, from ->
                for (i in samples.indices) {
                    val ms = (from + i / 2) / (RATE / 1_000)
                    val part = PARTS.indices.firstOrNull { ms < STARTS[it + 1] } ?: PARTS.lastIndex
                    samples[i] = (random.nextGaussian() * if (part % 2 == 0) 4_000 else 20).roundToInt().coerceIn(-32_000, 32_000).toShort()
                }
            }
        }
        val speed = intent.getStringExtra("speed")?.toFloat() ?: 1f
        val skip = intent.getBooleanExtra("skip", false)
        if (intent.getBooleanExtra("inside", false)) {
            val heard = listen(appContext, file, PlayedAs(bothEars = true, skipSilence = true), INSIDE, readFirst = true)
            report(appContext, "speedcheck", "inside: first at ${heard.read.first().second}, its end ${heard.endedAt - heard.playedAt} ms after Play")
            return
        }
        report(appContext, "speedcheck", play(appContext, file, speed, skip, fromMs = if (skip) 0 else STARTS.last() - 6_000))
    }

    /** When it was played and was over, and every reading while the sound was
     *  under way: when, and where the player said it was. */
    private class Heard(val read: List<Pair<Long, Int>>, val playedAt: Long, val endedAt: Long)

    /** [file] played through as [playedAs], opened at [fromMs] - and left
     *  there until it has been read for its pauses, with [readFirst]. */
    private fun listen(context: Context, file: File, playedAs: PlayedAs, fromMs: Int, readFirst: Boolean = false): Heard = OwnThread("speedcheck").use { thread ->
        val ended = CountDownLatch(1)
        val known = CountDownLatch(1)
        var endedAt = 0L
        val player = thread.on {
            RecordingPlayer(context).apply {
                val reads = readForPauses
                readForPauses = { uri, finder, goOn ->
                    reads(uri, finder, goOn)
                    known.countDown()
                }
                check(
                    open(
                        Uri.fromFile(file), Output.SPEAKER, playedAs,
                        onChanged = {},
                        onFinished = {
                            endedAt = SystemClock.elapsedRealtime()
                            ended.countDown()
                        },
                        onFailed = { ended.countDown() },
                        fromMs = fromMs,
                    ),
                ) { "the player did not open" }
            }
        }
        val read = mutableListOf<Pair<Long, Int>>()
        var asked = 0L
        try {
            if (readFirst) check(known.await(READ_S, TimeUnit.SECONDS)) { "the recording was not read in $READ_S s" }
            asked = SystemClock.elapsedRealtime()
            check(thread.on { player.start() }) { "the player would not start" }
            while (!ended.await(20, TimeUnit.MILLISECONDS)) {
                val (now, place) = thread.on { SystemClock.elapsedRealtime() to if (player.clockUnderWay) player.positionMs else -1 }
                if (place >= 0) read += now to place
                check(now - asked < 50_000) { "not at its end after 50 s, at $place" }
            }
        } finally {
            thread.on { player.close() }
        }
        check(endedAt > 0) { "the player failed" }
        check(read.size > 50) { "${read.size} readings" }
        Heard(read, asked, endedAt)
    }

    private fun play(context: Context, file: File, speed: Float, skip: Boolean, fromMs: Int): String {
        val heard = listen(context, file, PlayedAs(bothEars = true, speed, skipSilence = skip), fromMs)
        val read = heard.read
        val endedAt = heard.endedAt
        // The talk it went over, each stretch from its first reading.
        val talk = PARTS.indices.filter { it % 2 == 0 && STARTS[it + 1] > fromMs }
        // When the sound was at a place, by the first reading after it: the
        // player's word that a start is under way may come a second after the
        // start itself (the emulators, 2027-01-01).
        fun whenAt(ms: Int): Long {
            val after = read.firstOrNull { it.second >= ms } ?: return endedAt
            return after.first - ((after.second - ms) / speed).toLong()
        }
        val off = mutableListOf<Int>()
        for (stretch in stretches(skip, fromMs)) {
            val began = whenAt(stretch.first)
            for ((now, place) in read) if (place in stretch) off += place - (stretch.first + ((now - began) * speed).toInt())
        }
        val pauses = talk.zipWithNext { a, b -> "${STARTS[b] - STARTS[a + 1]}:${whenAt(STARTS[b]) - whenAt(STARTS[a + 1])}" }
        return "speed $speed ${if (skip) "skipping" else "whole"} heard ${endedAt - whenAt(fromMs)} " +
            "place ${off.min()} to ${off.max()} ms, ${read.size} read, pauses ${pauses.joinToString(" ")}"
    }

    /** What is played in one go, in the recording's ms: from one pause gone
     *  over to the next, what is left of each with it. */
    private fun stretches(skip: Boolean, fromMs: Int): List<IntRange> {
        val all = mutableListOf<IntRange>()
        var from = fromMs
        for (i in PARTS.indices) if (skip && i % 2 == 1 && PARTS[i] >= LEAST) {
            all += from until STARTS[i] + LEFT
            from = STARTS[i + 1] - LEFT
        }
        return all.apply { add(from until STARTS.last()) }
    }
}
