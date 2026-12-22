package com.jemcik.jemrec.audio

import android.media.MediaFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class BlockCodecTest {
    /** An MP3's own words on its encoder's silence never reach a codec: on
     *  Android 12 to 14 cutting it off crashed the process. */
    @Test fun noCodecIsAskedToCutTheEncodersSilence() {
        val format = MediaFormat.createAudioFormat("audio/mpeg", 44_100, 2).apply {
            setInteger(MediaFormat.KEY_ENCODER_DELAY, 576)
            setInteger(MediaFormat.KEY_ENCODER_PADDING, 1_105)
        }
        val asked = BlockCodec.untrimmed(format)
        assertFalse(asked.containsKey(MediaFormat.KEY_ENCODER_DELAY))
        assertFalse(asked.containsKey(MediaFormat.KEY_ENCODER_PADDING))
        assertEquals(44_100, asked.getInteger(MediaFormat.KEY_SAMPLE_RATE))
        assertEquals(2, asked.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
    }
}
