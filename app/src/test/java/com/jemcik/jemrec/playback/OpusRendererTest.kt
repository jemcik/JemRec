package com.jemcik.jemrec.playback

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.OpusUtil
import androidx.media3.exoplayer.RendererConfiguration
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.drm.DrmSessionEventListener
import androidx.media3.exoplayer.drm.DrmSessionManager
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.test.utils.FakeSampleStream
import androidx.media3.test.utils.FakeSampleStream.FakeSampleStreamItem
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The renderer's own rule for its decoder (OpusRenderer): a seek told it was
 * not sent its pre-roll lets the decoder go, and the renderer then says it
 * has not decoded until the next one has; any other reset of the position
 * keeps the decoder, flushed. Driven as Media3's own renderer tests drive
 * theirs - enable, render, reset the position - on this thread, so each step
 * is seen before the next: in a whole player (RecordingPlayerTest) the
 * playback thread makes the next decoder while the test looks. The decoder
 * is Robolectric's (ShadowMediaCodecConfig), the sink a stand-in that takes
 * every buffer.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class OpusRendererTest {

    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private var made = 0
    private val events = object : AudioRendererEventListener {
        override fun onAudioDecoderInitialized(decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
            made++
        }
    }
    private val sink: AudioSink = Mockito.mock(AudioSink::class.java).also {
        Mockito.`when`(it.handleBuffer(any(), anyLong(), anyInt())).thenReturn(true)
    }
    private val renderer = OpusRenderer(RuntimeEnvironment.getApplication(), Handler(Looper.getMainLooper()), events, sink)

    /** Two channels at 48 kHz with the encoder's 312-sample pre-skip, as a
     *  recording's OpusHead says (RFC 7845, 5.1). */
    private val format = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_OPUS)
        .setChannelCount(2)
        .setSampleRate(48_000)
        .setInitializationData(
            OpusUtil.buildInitializationData(
                ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
                    .put("OpusHead".toByteArray()).put(1).put(2).putShort(312).putInt(48_000).putShort(0).put(0)
                    .array(),
            ),
        )
        .build()

    private val stream = FakeSampleStream(
        DefaultAllocator(true, 1024),
        null,
        DrmSessionManager.DRM_UNSUPPORTED,
        DrmSessionEventListener.EventDispatcher(),
        format,
        (0 until 500).map { FakeSampleStreamItem.oneByteSample(it * 20_000L, C.BUFFER_FLAG_KEY_FRAME) } +
            FakeSampleStreamItem.END_OF_STREAM_ITEM,
    ).apply { writeData(0) }

    @After fun release() {
        renderer.stop()
        renderer.disable()
        renderer.release()
    }

    private fun playing() {
        renderer.init(0, PlayerId.UNSET, Clock.DEFAULT)
        renderer.enable(
            RendererConfiguration.DEFAULT, arrayOf(format), stream, 0, false, true, 0, 0,
            MediaSource.MediaPeriodId(Any()),
        )
        renderer.start()
        untilDecoded()
    }

    /** Rendered until the decoder has decoded - its output comes on the
     *  codec's own thread - with a cap. */
    private fun untilDecoded() {
        val until = SystemClock.uptimeMillis() + 5_000
        var at = 0L
        while (!renderer.decoded) {
            check(SystemClock.uptimeMillis() < until) { "the decoder never decoded" }
            renderer.render(at, SystemClock.elapsedRealtime() * 1000)
            shadowOf(Looper.getMainLooper()).idle()
            at += 1_000
            Thread.sleep(1)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** A seek as RecordingPlayer sends one: its word first, then the reset. */
    private fun seek(preRolled: Boolean?, positionUs: Long) {
        preRolled?.let { renderer.handleMessage(OpusRenderer.MSG_PRE_ROLLED, it) }
        stream.seekToUs(positionUs, true)
        renderer.resetPosition(positionUs, true)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Not sent its pre-roll: the decoder goes, and until the next has
     *  decoded the renderer says so - a seek in that gap is sent fresh, not
     *  its pre-roll, which a decoder with no headers would not drop (1.4's
     *  review round 2, #13). */
    @Test fun aSeekNotSentItsPreRollLetsTheDecoderGo() {
        playing()
        assertEquals(1, made)
        seek(preRolled = false, positionUs = 1_000_000)
        assertFalse("let go: not decoded", renderer.decoded)
        untilDecoded()
        assertEquals("a fresh one made", 2, made)
    }

    /** Sent its pre-roll: the same decoder, flushed, which drops it. */
    @Test fun aSeekSentItsPreRollKeepsTheDecoder() {
        playing()
        seek(preRolled = true, positionUs = 3_000_000)
        assertTrue("kept: decoded", renderer.decoded)
        untilDecoded()
        assertEquals(1, made)
    }

    /** Told once: the next reset no seek told it of - Media3's own - keeps
     *  the decoder, as Media3 would. */
    @Test fun aResetNotToldOfKeepsTheDecoder() {
        playing()
        seek(preRolled = false, positionUs = 1_000_000)
        untilDecoded()
        assertEquals(2, made)
        seek(preRolled = null, positionUs = 5_000_000)
        assertTrue("kept: decoded", renderer.decoded)
        untilDecoded()
        assertEquals(2, made)
    }
}
