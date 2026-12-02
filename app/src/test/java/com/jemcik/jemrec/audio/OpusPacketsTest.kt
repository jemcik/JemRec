package com.jemcik.jemrec.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/** Opus frames joined six to a packet, for the waveform's decoding: framed
 *  as RFC 6716 says, and every frame's bytes kept as they were. */
class OpusPacketsTest {

    /** The recorder's packets: CELT, fullband, 20 ms (config 31), stereo,
     *  one frame (code 0). */
    private val toc = (31 shl 3) or (1 shl 2)

    private fun packet(size: Int, toc: Int = this.toc, fill: Int = 7) =
        ByteArray(size) { if (it == 0) toc.toByte() else (fill + it).toByte() }

    /** [packets] joined as the decoder joins them: read back to back into
     *  one array, then written by joinInto - into a buffer of the room it
     *  says it needs, so writing more fails the test. */
    private fun join(packets: List<ByteArray>): ByteArray {
        val all = ByteArray(packets.sumOf { it.size })
        var at = 0
        for (p in packets) {
            p.copyInto(all, at)
            at += p.size
        }
        val out = ByteBuffer.allocate(2 + packets.sumOf { it.size + 1 })
        OpusPackets.joinInto(all, packets.map { it.size }.toIntArray(), packets.size, out)
        return out.array().copyOf(out.position())
    }

    private fun fits(first: ByteArray, frames: Int, units: Int, packet: ByteArray) =
        OpusPackets.fits(first[0].toInt(), frames, units, packet[0].toInt(), packet.size)

    private fun joinable(packet: ByteArray) = OpusPackets.joinable(packet[0].toInt(), packet.size)

    /** A code 3 packet read back as RFC 6716, 3.2.5 lays it out: its frames,
     *  each with the TOC byte it would have alone. Written from the RFC, not
     *  from OpusPackets. */
    private fun frames(packet: ByteArray): List<ByteArray> {
        val tocByte = packet[0].toInt() and 0xff
        assertEquals("code 3", 3, tocByte and 3)
        val count = packet[1].toInt() and 0xff
        val vbr = count and 0x80 != 0
        assertFalse("no padding", count and 0x40 != 0)
        val m = count and 0x3f
        var at = 2
        val sizes = IntArray(m)
        if (vbr) {
            for (i in 0 until m - 1) {
                val first = packet[at++].toInt() and 0xff
                sizes[i] = if (first < 252) first else first + 4 * (packet[at++].toInt() and 0xff)
            }
            sizes[m - 1] = packet.size - at - sizes.take(m - 1).sum()
        } else {
            assertEquals("CBR frames share the rest evenly", 0, (packet.size - 2) % m)
            sizes.fill((packet.size - 2) / m)
        }
        return sizes.map { size ->
            ByteArray(size + 1).also {
                it[0] = (tocByte and 0xfc).toByte()
                packet.copyInto(it, 1, at, at + size)
                at += size
            }
        }
    }

    @Test fun eachConfigurationHasItsFrameLength() {
        // In 2.5 ms units: SILK 10/20/40/60, hybrid 10/20, CELT 2.5/5/10/20.
        assertEquals(listOf(4, 8, 16, 24), (0..3).map { OpusPackets.frameUnits(it shl 3) })
        assertEquals(listOf(4, 8), (12..13).map { OpusPackets.frameUnits(it shl 3) })
        assertEquals(listOf(1, 2, 4, 8), (28..31).map { OpusPackets.frameUnits(it shl 3) })
        assertEquals(8, OpusPackets.frameUnits(toc))
    }

    @Test fun sixFramesOfTheRecordersAreOnePacket() {
        val six = List(6) { packet(320, fill = it) }
        var units = 0
        six.forEachIndexed { i, p ->
            assertTrue("frame $i fits", fits(six[0], i, units, p))
            units += OpusPackets.frameUnits(p[0].toInt())
        }
        // A seventh would be past 120 ms.
        assertFalse(fits(six[0], 6, units, packet(320)))
        val joined = join(six)
        // All the same size: no sizes written, the frames shared evenly.
        assertEquals(2 + 6 * 319, joined.size)
        assertEquals(0, joined[1].toInt() and 0x80)
        frames(joined).forEachIndexed { i, frame -> assertArrayEquals("frame $i", six[i], frame) }
    }

    @Test fun framesOfDifferentSizesSayTheirSizes() {
        // One under 252, one of 252 itself and one over: the one- and
        // two-byte forms, and the last frame's size left to the rest.
        val three = listOf(packet(200), packet(253), packet(700), packet(90))
        val joined = join(three)
        assertEquals(0x80, joined[1].toInt() and 0x80)
        frames(joined).forEachIndexed { i, frame -> assertArrayEquals("frame $i", three[i], frame) }
    }

    @Test fun theLargestFrameStillFits() {
        val big = listOf(packet(1276), packet(1276), packet(10))
        frames(join(big)).forEachIndexed { i, frame -> assertArrayEquals(big[i], frame) }
    }

    @Test fun onlyFramesThatMayShareAPacketAreJoined() {
        val first = packet(320)
        // Another configuration (CELT 10 ms), or mono: not with these.
        assertFalse(fits(first, 1, 8, packet(320, toc = (30 shl 3) or (1 shl 2))))
        assertFalse(fits(first, 1, 8, packet(320, toc = 31 shl 3)))
        // A packet of two frames already (code 1), or an empty one - silence
        // the encoder left out: each goes as it came.
        assertFalse(joinable(packet(320, toc = toc or 1)))
        assertFalse(joinable(ByteArray(1) { toc.toByte() }))
        assertTrue(joinable(first))
    }

    @Test fun onePacketIsPassedOnAsItIs() {
        val one = packet(320)
        assertArrayEquals(one, join(listOf(one)))
    }

    // The edges PIT found no test standing on (2026-11-01).

    @Test fun hybridEndsAndCeltBeginsAtConfigSixteen() {
        // Hybrid 20 ms, then CELT 2.5 ms. (At config 12, SILK 10 ms and hybrid
        // 10 ms are both 4 units, so that edge cannot be told apart.)
        assertEquals(8, OpusPackets.frameUnits(15 shl 3))
        assertEquals(1, OpusPackets.frameUnits(16 shl 3))
    }

    @Test fun fortyEightFramesFillAPacket() {
        // CELT 2.5 ms frames, so the count runs out before the 120 ms do.
        val short = (16 shl 3) or (1 shl 2)
        val first = packet(40, toc = short)
        assertTrue(fits(first, 47, 47, packet(40, toc = short)))
        assertFalse(fits(first, 48, 10, packet(40, toc = short)))
    }

    @Test fun aTocAndOneByteOfSoundIsAFrameToJoin() {
        assertTrue(joinable(packet(2)))
    }

    @Test fun theJoinedTocKeepsTheFramesConfiguration() {
        // Not the recorder's TOC: its bits are all set where the mask keeps
        // them, which would hide a mask that kept nothing.
        val mono = 16 shl 3
        val joined = join(listOf(packet(40, toc = mono), packet(40, toc = mono)))
        assertEquals((mono and 0xfc) or 3, joined[0].toInt() and 0xff)
    }

    @Test fun nothingToJoinIsRefused() {
        assertThrows(IllegalArgumentException::class.java) {
            OpusPackets.joinInto(ByteArray(0), IntArray(0), 0, ByteBuffer.allocate(8))
        }
    }

    @Test fun aPacketPlaysItsFramesTimesTheirLength() {
        // RFC 6716 3.1: code 0 one frame, codes 1 and 2 two, code 3 the count
        // in the second byte; at 48 kHz, as an Ogg Opus position counts.
        assertEquals(960, OpusPackets.samples(0xFC, 0))          // CELT FB 20 ms
        assertEquals(1920, OpusPackets.samples(0xFC or 1, 0))
        assertEquals(1920, OpusPackets.samples(0xFC or 2, 0))
        assertEquals(5760, OpusPackets.samples(0xFC or 3, 6))     // six of the recorder's, joined
        assertEquals(480, OpusPackets.samples(0x00, 0))          // SILK NB 10 ms
        assertEquals(2880, OpusPackets.samples(0x18, 0))         // SILK NB 60 ms
        assertEquals(120, OpusPackets.samples(0x80, 0))          // CELT NB 2.5 ms
        assertEquals(0, OpusPackets.samples(0xFC or 3, 0))       // a code 3 packet with no frames
    }

    // RFC 6716 3.4's rules, [R1] to [R7]: a packet that breaks one stops
    // Android's decoder for the whole recording (OpusPackets.problem).

    @Test fun theRecordersPacketsKeepTheRules() {
        assertEquals(null, OpusPackets.problem(packet(80)))
        assertEquals(null, OpusPackets.problem(packet(1)))  // a TOC alone: a frame of no bytes, a gap
    }

    @Test fun joinedPacketsKeepTheRules() {
        // What the decoder is handed: code 3, with lengths (VBR) or without.
        assertEquals(null, OpusPackets.problem(join(List(6) { packet(80) })))
        assertEquals(null, OpusPackets.problem(join(listOf(packet(40), packet(300), packet(2)))))
    }

    @Test fun eachRuleIsHeld() {
        assertEquals("empty [R1]", OpusPackets.problem(ByteArray(0)))
        assertTrue(OpusPackets.problem(packet(1277))!!.endsWith("[R2]"))
        // Code 1: two frames of one length, so an odd total.
        val code1 = toc or 1
        assertEquals(null, OpusPackets.problem(packet(81, code1)))
        assertTrue(OpusPackets.problem(packet(80, code1))!!.endsWith("[R3]"))
        // Code 2: its first frame's length, then both frames.
        val code2 = toc or 2
        assertEquals(null, OpusPackets.problem(byteArrayOf(code2.toByte(), 3, 1, 2, 3, 4, 5)))
        assertTrue(OpusPackets.problem(byteArrayOf(code2.toByte(), 9, 1, 2))!!.endsWith("[R4]"))
        assertTrue(OpusPackets.problem(byteArrayOf(code2.toByte()))!!.endsWith("[R4]"))
        // Code 3: at least one frame, no more than 120 ms (six of 20 ms).
        val code3 = toc or 3
        assertTrue(OpusPackets.problem(byteArrayOf(code3.toByte()))!!.contains("[R6]"))
        assertTrue(OpusPackets.problem(byteArrayOf(code3.toByte(), 0))!!.endsWith("[R5]"))
        assertTrue(OpusPackets.problem(byteArrayOf(code3.toByte(), 7, 1, 2, 3, 4, 5, 6, 7))!!.endsWith("[R5]"))
        // CBR: what is left splits into the frames evenly.
        assertEquals(null, OpusPackets.problem(byteArrayOf(code3.toByte(), 2, 1, 2, 3, 4)))
        assertTrue(OpusPackets.problem(byteArrayOf(code3.toByte(), 2, 1, 2, 3))!!.endsWith("[R6]"))
        // Padding: one byte saying 2, and two bytes of it; more than is there.
        assertEquals(null, OpusPackets.problem(byteArrayOf(code3.toByte(), 0x42, 2, 1, 2, 0, 0)))
        assertTrue(OpusPackets.problem(byteArrayOf(code3.toByte(), 0x42, 9, 1, 2))!!.endsWith("[R6]"))
        // VBR: the lengths of all frames but the last, then the frames.
        assertEquals(null, OpusPackets.problem(byteArrayOf(code3.toByte(), 0x82.toByte(), 2, 1, 2, 3)))
        assertTrue(OpusPackets.problem(byteArrayOf(code3.toByte(), 0x82.toByte(), 9, 1, 2))!!.endsWith("[R7]"))
        assertTrue(OpusPackets.problem(byteArrayOf(code3.toByte(), 0x83.toByte(), 2))!!.endsWith("[R7]"))
    }
}
