package com.jemcik.jemrec.playback

import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import com.google.common.collect.ImmutableList
import com.jemcik.jemrec.recordings.OggSamples
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * RecordingPlayer at its speeds, by what the phone's audio is given: as
 * RecordingPlayerTest, on Media3's own player off the
 * phone, but with a stand-in codec that hands on what each packet holds, and
 * packets that hold sound. What a speed does to the sound is SpeedSoundTest's;
 * here it is the player round it.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class RecordingPlayerSoundTest {

    @get:Rule val codecs: ShadowMediaCodecConfig =
        ShadowMediaCodecConfig.withCodecs(ImmutableList.of(ShadowMediaCodecConfig.CODEC_INFO_OPUS), ImmutableList.of())

    private val context = RuntimeEnvironment.getApplication()
    private val fakeClock = FakeClock(/* isAutoAdvancing = */ true)

    /** What the phone's audio is given: how many samples since each flush. The
     *  tee says flush at the sound's end too, and when it is let go. */
    private val given = mutableListOf(0)

    private val player = RecordingPlayer(context).apply {
        forTests = { it.setClock(fakeClock) }
        time = fakeClock
        tee = TeeAudioProcessor(
            object : TeeAudioProcessor.AudioBufferSink {
                override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
                    given += 0
                }

                override fun handleBuffer(buffer: ByteBuffer) {
                    given[given.size - 1] += buffer.remaining() / 2
                }
            },
        )
    }
    private var toldAt = -1
    private var finished = 0
    private var failed = 0

    @After fun tearDown() = player.close()

    /** The last stretch of sound there was, in ms. */
    private val givenMs: Int get() = given.last { it > 0 } / 2 / 48

    private fun near(what: String, expected: Int, actual: Int, within: Int = 30) =
        assertTrue("$what: about $expected expected, $actual", abs(expected - actual) <= within)

    private fun open(uri: Uri, fromMs: Int = 0, speed: Float = 1f, skipSilence: Boolean = false) = player.open(
        uri, Output.SPEAKER, PlayedAs(bothEars = true, speed, skipSilence),
        onChanged = { toldAt = player.positionMs }, onFinished = { finished++ }, onFailed = { failed++ }, fromMs = fromMs,
    )

    private fun exo() = checkNotNull(player.exoPlayer)

    /**
     * A recording that sounds as said: [parts] of sound and of silence by
     * turns, sound first, in ms. Each packet is the 20 ms of samples it stands
     * for, which the stand-in codec passes through as they are - but for the
     * packet's first byte, its TOC (0xFC, 20 ms in stereo), quiet enough to be
     * silence.
     */
    private fun sounding(vararg parts: Int): Uri {
        val headers = OggSamples.honorHeaders
        val serial = ByteBuffer.wrap(headers, 14, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val packets = parts.flatMapIndexed { i, ms -> List(ms / 20) { i % 2 == 0 } }
        val file = File(context.cacheDir, "sounding-${parts.joinToString("-")}.ogg")
        file.outputStream().use { out ->
            out.write(headers)
            packets.forEachIndexed { i, loud ->
                val samples = ByteBuffer.allocate(PACKET_BYTES).order(ByteOrder.LITTLE_ENDIAN)
                while (samples.hasRemaining()) samples.putShort(if (loud) 8_000 else 0)
                val body = samples.array().also { it[0] = 0xFC.toByte(); it[1] = 0 }
                out.write(OggSamples.page(serial, seq = i + 2, granule = 960L * (i + 1), type = if (i == packets.size - 1) 4 else 0, body = body))
            }
        }
        return Uri.fromFile(file)
    }

    /** At each speed none of it is left out - heard here before Media3's
     *  speed change, which comes last - and its end is said once. */
    @Test fun atEachSpeedItIsPlayedToItsEnd() {
        val uri = sounding(4_000)
        for ((i, speed) in PlaySpeed.entries.map { it.times }.withIndex()) {
            assertTrue(open(uri, speed = speed))
            assertTrue(player.start())
            TestPlayerRunHelper.advance(exo()).untilState(Player.STATE_ENDED)
            assertEquals(speed, exo().playbackParameters.speed)
            near("$speed: what was given", 4_000, givenMs)
            near("$speed: its place at the end", 4_000, player.positionMs)
            assertEquals(i + 1, finished)
        }
        assertTrue(ShadowLog.getLogsForTag("JemRec").any { it.msg == "player: open, both sides in both ears, 1.5 times as fast" })
    }

    /** With skipping on the recording is read for its pauses, once: opened
     *  again - at another speed, for the earpiece - it is read on, and another
     *  opened, or this one closed or played as recorded, stops it. */
    @Test fun aRecordingIsReadForItsPausesOnceWhileItIsOpen() {
        val read = LinkedBlockingQueue<Uri>()
        val stopped = LinkedBlockingQueue<Uri>()
        player.readForPauses = { uri, _, goOn ->
            read += uri
            while (goOn()) Thread.sleep(5)
            stopped += uri
        }
        fun next(of: LinkedBlockingQueue<Uri>) = of.poll(5, TimeUnit.SECONDS)
        val first = sounding(1_000)
        val second = sounding(1_200)
        assertTrue(open(first))
        assertTrue(open(first, skipSilence = true))
        assertEquals(first, next(read))
        assertTrue(open(first, speed = 2f, skipSilence = true, fromMs = 500))
        assertTrue(ShadowLog.getLogsForTag("JemRec").any { it.msg == "player: open, both sides in both ears, 2.0 times as fast, long pauses skipped" })
        assertTrue(open(second, skipSilence = true))
        assertEquals("the first stopped", first, next(stopped))
        assertEquals("read once", second, next(read))
        assertTrue(open(second))
        assertEquals(second, next(stopped))
        assertTrue(open(second, skipSilence = true))
        assertEquals(second, next(read))
        player.close()
        assertEquals(second, next(stopped))
        assertTrue(read.isEmpty())
    }

    /** Media3's word that the sound is under way, which Robolectric's audio
     *  track never gives (RecordingPlayerTest). */
    private fun underWay() {
        exo().analyticsCollector.onAudioPositionAdvancing(fakeClock.currentTimeMillis())
        ShadowLooper.idleMainLooper()
    }

    /** Played on to [ms], its sound under way, and held there by Media3's
     *  helper until it is next run. Only ready, it plays on while the test
     *  looks - its clock moves by itself - and a stall of 400 ms there put it
     *  almost two seconds further on (2027-01-02). Held, the clock may still
     *  go on once, by up to a second, to the timer of Media3's wake lock, so
     *  a test asks which side of a pause the place shown is on, not how near
     *  to [ms]. */
    private fun playTo(ms: Int) {
        TestPlayerRunHelper.play(exo()).untilPosition(0, ms.toLong())
        underWay()
    }

    /** The recording said to be silent from [fromMs] until [untilMs], once
     *  [found] is let go. Gives when that has been told. */
    private fun silent(fromMs: Int, untilMs: Int, found: CountDownLatch = CountDownLatch(0)): CountDownLatch {
        val told = CountDownLatch(1)
        player.readForPauses = { _, finder, _ ->
            found.await()
            finder.feed(ShortBuffer.wrap(ShortArray(fromMs * 48 * 2) { 9_000 }), 0)
            finder.feed(ShortBuffer.wrap(ShortArray(2) { 9_000 }), untilMs * 1_000L)
            told.countDown()
        }
        return told
    }

    private fun told(of: CountDownLatch) {
        assertTrue(of.await(5, TimeUnit.SECONDS))
        ShadowLooper.idleMainLooper()
    }

    /** A pause found only as it plays: it goes to half a second before the
     *  next word, and says so. */
    @Test fun inALongPauseItGoesOnToTheNextWord() {
        val found = CountDownLatch(1)
        val told = silent(200, 9_000, found)
        assertTrue(open(sounding(200, 8_800, 2_000), fromMs = 3_000, skipSilence = true))
        assertTrue(player.start())
        playTo(3_200)
        assertTrue("not found yet, it plays on: ${player.positionMs}", player.positionMs in 200..8_000)
        toldAt = -1
        found.countDown()
        told(told)
        assertEquals(8_500, player.positionMs)
        assertEquals("the system's controls are told of the new place", 8_500, toldAt)
        playTo(8_700)
        assertTrue("and plays on from there: ${player.positionMs}", player.positionMs >= 8_500)
    }

    /** Played from inside one that is known, it goes at once: the sound under
     *  way is said seconds later on an earbud, and never here. */
    @Test fun playedFromInsideALongPauseItGoesAtOnce() {
        val told = silent(200, 9_000)
        assertTrue(open(sounding(200, 8_800, 2_000), fromMs = 3_000, skipSilence = true))
        told(told)
        assertEquals("not playing, it stays", 3_000, player.positionMs)
        assertTrue(player.start())
        TestPlayerRunHelper.advance(exo()).untilState(Player.STATE_READY)
        ShadowLooper.idleMainLooper()
        // As it was told when it went: it may have played on since.
        assertEquals(8_500, toldAt)
        assertFalse(player.clockUnderWay)
    }

    /** Paused there it stays: what is shown is where Play goes on from. */
    @Test fun pausedInALongPauseItStays() {
        val found = CountDownLatch(1)
        val told = silent(200, 9_000, found)
        assertTrue(open(sounding(200, 8_800, 2_000), fromMs = 3_000, skipSilence = true))
        assertTrue(player.start())
        playTo(3_200)
        player.pause()
        val held = player.positionMs
        assertTrue("$held", held in 200..8_000)
        found.countDown()
        told(told)
        assertEquals(held, player.positionMs)
        assertTrue(player.start())
        ShadowLooper.idleMainLooper()
        assertEquals("played on, it goes", 8_500, toldAt)
    }

    /** Before one it is looked at again when the sound will be there: half
     *  a second into it, sooner the faster it plays. */
    @Test fun beforeALongPauseItComesAgainWhenTheSoundIsThere() {
        for (speed in listOf(1f, 2f)) {
            val found = CountDownLatch(1)
            val told = silent(4_000, 9_000, found)
            assertTrue(open(sounding(4_000, 5_000, 2_000), speed = speed, skipSilence = true))
            assertTrue(player.start())
            playTo(200)
            found.countDown()
            told(told)
            val at = player.positionMs
            assertTrue("$at", at in 0..3_500)
            // The last of what this thread has waiting, seconds ahead of the
            // rest: the next may be a message of Media3's own, due now, which
            // its playback thread sent meanwhile (GitHub's runner, 2027-01-02).
            val inMs = Shadows.shadowOf(Looper.getMainLooper()).lastScheduledTaskTime.toMillis() - SystemClock.uptimeMillis()
            near("at $speed, from $at", ((4_500 - at) / speed).toInt(), inMs.toInt())
            player.close()
        }
    }

    private companion object {
        /** 20 ms of 48 kHz in stereo, 16 bits a sample. */
        const val PACKET_BYTES = 960 * 2 * 2
    }
}
