package com.jemcik.jemrec.audio

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A WAV's or a FLAC's packets, read as the sound they are (PlainSound). */
class PlainSoundTest {

    private class Given(private val all: List<Pair<Long, ByteArray>>) : Packets {
        private var at = 0
        override val sampleTime get() = all.getOrNull(at)?.first ?: -1L
        override val sampleSize get() = all.getOrNull(at)?.second?.size?.toLong() ?: -1L
        override fun readSampleData(buffer: ByteBuffer, offset: Int): Int {
            val packet = all.getOrNull(at)?.second ?: return -1
            require(buffer.capacity() - offset >= packet.size) { "no room" }
            // As MediaExtractor: position and limit point at what was read.
            buffer.clear()
            buffer.position(offset)
            buffer.put(packet)
            buffer.position(offset)
            buffer.limit(offset + packet.size)
            return packet.size
        }

        override fun advance() = ++at < all.size
    }

    private fun shorts(vararg of: Int): ByteArray =
        ByteBuffer.allocate(of.size * 2).order(ByteOrder.nativeOrder()).also { b -> of.forEach { b.putShort(it.toShort()) } }.array()

    private fun read(
        packets: List<Pair<Long, ByteArray>>,
        untilUs: Long = Long.MAX_VALUE,
        most: Int = Int.MAX_VALUE,
        goOn: () -> Boolean = { true },
    ): List<Pair<Long, List<Int>>> {
        val heard = mutableListOf<Pair<Long, List<Int>>>()
        PlainSound(Given(packets)).read(untilUs, goOn) { pcm, atUs ->
            heard += atUs to List(pcm.remaining()) { pcm.get().toInt() }
            heard.size < most
        }
        return heard
    }

    @Test
    fun `each packet is its samples, a smaller one after a larger too`() {
        assertEquals(
            listOf(0L to listOf(1, -2, 32_767, -32_768), 20L to listOf(5)),
            read(listOf(0L to shorts(1, -2, 32_767, -32_768), 20L to shorts(5))),
        )
    }

    @Test
    fun `an empty packet is no end`() {
        assertEquals(listOf(0L to listOf(1), 40L to listOf(2)),
            read(listOf(0L to shorts(1), 20L to ByteArray(0), 40L to shorts(2), 60L to ByteArray(0))))
        assertEquals(emptyList<Any>(), read(emptyList()))
    }

    @Test
    fun `it stops where it is told to`() {
        val three = listOf(0L to shorts(1), 20L to shorts(2), 40L to shorts(3))
        assertEquals(2, read(three, untilUs = 40L).size)
        assertEquals(1, read(three, most = 1).size)
        var turns = 0
        assertEquals(2, read(three, goOn = { turns++ < 2 }).size)
    }
}
