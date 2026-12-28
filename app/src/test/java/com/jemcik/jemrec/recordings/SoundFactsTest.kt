package com.jemcik.jemrec.recordings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What a recording's first page says of its sound, and its average bitrate:
 *  a page as the Honor wrote it, and made ones. */
class SoundFactsTest {

    /** OpusHead's nineteen bytes, laid out as RFC 7845 5.1 has them. */
    private fun head(channels: Int, rate: Int): ByteArray =
        ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
            .put("OpusHead".toByteArray()).put(1).put(channels.toByte()).putShort(312).putInt(rate).putShort(0).put(0).array()

    private fun file(body: ByteArray) = OggSamples.page(serial = 7, seq = 0, granule = 0, type = 2, body = body)

    private fun read(bytes: ByteArray) = SoundFacts.read(bytes.inputStream())

    @Test fun aRecordingOfJemRecsIsStereoAt48kHz() =
        assertEquals(SoundFacts(channels = 2, sampleRate = 48_000), read(OggSamples.recording()))

    @Test fun anothersFileSaysItsOwn() {
        assertEquals(SoundFacts(1, 16_000), read(file(head(1, 16_000))))
        assertEquals(SoundFacts(2, 44_100), read(file(head(2, 44_100))))
    }

    /** RFC 7845, 5.1: 0 means the rate is not said. A rate no Int holds is
     *  not one either. */
    @Test fun aRateNotSaidIsZero() {
        assertEquals(SoundFacts(2, 0), read(file(head(2, 0))))
        assertEquals(SoundFacts(2, 0), read(file(head(2, -1))))
    }

    @Test fun whatIsNotOpusSaysNothing() {
        assertNull(read(ByteArray(0)))
        assertNull(read("not an Ogg file at all, but long enough".toByteArray()))
        // A Vorbis file is Ogg as well.
        assertNull(read(file(byteArrayOf(1) + "vorbis".toByteArray() + ByteArray(23))))
        // OpusHead too short, and one of no channels (which RFC 7845 forbids).
        assertNull(read(file(head(2, 48_000).copyOf(18))))
        assertNull(read(file(head(0, 48_000))))
        // Cut in the middle of its first page.
        assertNull(read(OggSamples.recording().copyOf(40)))
    }

    /** An hour's call is not read through to say what its first page does. */
    @Test fun nothingPastTheFirstPageIsRead() {
        val file = OggSamples.recording()
        val first = OggSamples.pages(file).first().size
        val input = object : ByteArrayInputStream(file) {
            fun at() = pos
        }
        SoundFacts.read(input)
        assertEquals(first, input.at())
    }

    @Test fun theAverageIsItsSizeOverItsLength() {
        // 1.05 MB a minute, the Honor's before 1.2: 139.9 kbps.
        assertEquals(140, SoundFacts.averageKbps(1_049_250, 60_000))
        // Quiet all through.
        assertEquals(1, SoundFacts.averageKbps(75, 600))
        // More bytes than an Int holds.
        assertEquals(1_000, SoundFacts.averageKbps(3_600_000_000, 28_800_000))
    }

    @Test fun withNoSizeOrLengthThereIsNoAverage() {
        assertNull(SoundFacts.averageKbps(0, 60_000))
        assertNull(SoundFacts.averageKbps(1_000, 0))
        assertNull(SoundFacts.averageKbps(-1, -1))
        // Rounded to nothing, it would read "0 kbps".
        assertNull(SoundFacts.averageKbps(1, 60_000))
    }
}
