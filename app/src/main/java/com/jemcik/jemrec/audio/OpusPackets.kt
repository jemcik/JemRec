package com.jemcik.jemrec.audio

/**
 * Opus packets of one frame each, joined into packets of several (RFC 6716,
 * 3.2.5: a "code 3" packet) - up to 120 ms of sound, the most one packet may
 * hold.
 *
 * WHY. Android's decoder runs in a process of its own, and every packet
 * handed to it is a trip there and back. A 20 ms packet at a time, a
 * 58-second call took 1.0 s to decode on the Honor; six to a packet, 0.33 s
 * (2026-10-23) - the same sound, so two thirds of the time had been the
 * trips. The frames themselves are not touched: their bytes are copied,
 * framed differently, and decode to the same samples - measured on the
 * Honor, CRC for CRC: a messenger call's whole file once its first 312
 * samples a channel are left out (2026-10-22), and two phone calls' middle
 * stretches (2026-10-23). Those 312 are the encoder's delay at the start,
 * 6.5 ms, which the decoder trims from a single frame and keeps from a
 * joined one; over a whole phone call they moved the waveform's levels
 * where speech starts, never by a bar - each is 16 ms or more.
 *
 * Only frames that may share a packet are joined: one frame each, the same
 * configuration and channels (the TOC byte, its last two bits apart), and not
 * empty. Anything else is passed on as it came.
 */
internal object OpusPackets {

    /** The most a packet may hold, in 2.5 ms units: 120 ms. */
    private const val MAX_UNITS = 48

    /** The most frames one packet may hold. */
    const val MAX_FRAMES = 48

    /** How long each frame of a packet with this TOC byte lasts, in 2.5 ms
     *  units: SILK 10, 20, 40, 60 ms; hybrid 10, 20; CELT 2.5, 5, 10, 20. */
    fun frameUnits(toc: Int): Int {
        val config = (toc and 0xff) shr 3
        return when {
            config < 12 -> intArrayOf(4, 8, 16, 24)[config and 3]
            config < 16 -> intArrayOf(4, 8)[config and 1]
            else -> intArrayOf(1, 2, 4, 8)[config and 3]
        }
    }

    /** The 48 kHz samples a packet plays, from its first two bytes (RFC 6716,
     *  3.1): its frames' length by the TOC byte's configuration, times how
     *  many it holds - one (code 0), two (codes 1 and 2), or the count in its
     *  second byte (code 3). An Ogg Opus position is counted in these
     *  (RFC 7845, 4). */
    fun samples(toc: Int, second: Int): Int {
        val frames = when (toc and 3) {
            0 -> 1
            1, 2 -> 2
            else -> second and 0x3f
        }
        return frames * frameUnits(toc) * SAMPLES_PER_UNIT
    }

    /** 2.5 ms at 48 kHz. */
    private const val SAMPLES_PER_UNIT = 120

    /** The most bytes one frame may hold (RFC 6716 3.4 [R2]). */
    private const val MAX_FRAME_BYTES = 1275

    /**
     * Which of RFC 6716 3.4's rules [R1] to [R7] [packet] breaks, in words, or
     * null for a packet a decoder must take. Android's own Opus decoder stops
     * the whole stream at one breaking [R2] to [R7] (C2SoftOpusDec sets its
     * error and decodes nothing more, android12-release), so the waveform, the
     * silence check and Share all lose the recording; [R1]'s empty one it
     * steps over (the 17 AVD, 2026-12-01). No encoder writes one;
     * a file torn by a power cut can read as one (1.13.5's review round 1).
     */
    fun problem(packet: ByteArray): String? {
        val n = packet.size
        if (n < 1) return "empty [R1]"
        val toc = packet[0].toInt() and 0xff
        when (toc and 3) {
            0 -> if (n - 1 > MAX_FRAME_BYTES) return "a frame over $MAX_FRAME_BYTES bytes [R2]"
            1 -> {
                if ((n - 1) % 2 != 0) return "code 1 with frames of two lengths [R3]"
                if ((n - 1) / 2 > MAX_FRAME_BYTES) return "a frame over $MAX_FRAME_BYTES bytes [R2]"
            }
            2 -> {
                val first = frameLength(packet, 1) ?: return "code 2 cut in its first frame's length [R4]"
                val rest = n - 1 - first.second
                if (first.first > rest) return "code 2's first frame longer than the packet [R4]"
                if (rest - first.first > MAX_FRAME_BYTES) return "a frame over $MAX_FRAME_BYTES bytes [R2]"
            }
            else -> {
                if (n < 2) return "code 3 without its frame count [R6], [R7]"
                val count = packet[1].toInt() and 0xff
                val frames = count and 0x3f
                if (frames == 0 || frames * frameUnits(toc) > MAX_UNITS) return "code 3 with $frames frames [R5]"
                var at = 2
                var padding = 0
                if (count and 0x40 != 0) {
                    while (true) {
                        if (at >= n) return "code 3 cut in its padding's length [R6], [R7]"
                        val b = packet[at++].toInt() and 0xff
                        if (b == 255) {
                            padding += 254
                        } else {
                            padding += b
                            break
                        }
                    }
                }
                if (count and 0x80 != 0) {
                    var lengths = 0
                    repeat(frames - 1) {
                        val f = frameLength(packet, at) ?: return "code 3 cut in its frames' lengths [R7]"
                        at += f.second
                        lengths += f.first
                    }
                    val last = n - at - padding - lengths
                    if (last < 0) return "code 3 shorter than its frames and padding [R7]"
                    if (last > MAX_FRAME_BYTES) return "a frame over $MAX_FRAME_BYTES bytes [R2]"
                } else {
                    val rest = n - at - padding
                    if (rest < 0) return "code 3 shorter than its padding [R6]"
                    if (rest % frames != 0 || rest / frames > MAX_FRAME_BYTES) return "code 3 of frames of unequal length [R6]"
                }
            }
        }
        return null
    }

    /** A frame's length coded at [at] (RFC 6716 3.2.1) and the bytes the
     *  code takes, or null where the packet ends first. */
    private fun frameLength(packet: ByteArray, at: Int): Pair<Int, Int>? {
        if (at >= packet.size) return null
        val first = packet[at].toInt() and 0xff
        if (first < 252) return first to 1
        if (at + 1 >= packet.size) return null
        return (packet[at + 1].toInt() and 0xff) * 4 + first to 2
    }

    /** Whether a packet [size] bytes long, with this [toc] byte, is one
     *  frame with sound in it: one that can be joined. */
    fun joinable(toc: Int, size: Int): Boolean = size >= 2 && toc and 3 == 0

    /** Whether a packet [size] bytes long, with this [toc] byte, may go into
     *  one that already holds [frames] of [firstToc]'s kind, [units] long. */
    fun fits(firstToc: Int, frames: Int, units: Int, toc: Int, size: Int): Boolean =
        joinable(toc, size) &&
            (toc and 0xfc) == (firstToc and 0xfc) &&
            frames < MAX_FRAMES &&
            units + frameUnits(toc) <= MAX_UNITS

    /**
     * The first [count] of [packets] - single-frame packets back to back,
     * [sizes] long, that [fits] said could share one - written into [buffer]
     * as one packet: the TOC byte with code 3, the frame count (with the
     * variable-size flag when their sizes differ), each frame's size but the
     * last's (one byte under 252, two from there), then the frames. One
     * packet is written as it is. At most 2 bytes, and a byte more than its
     * size for each packet, are written: what the buffer must have room for.
     *
     * From the packets as they were read, back to back in one array: joined
     * from a list of arrays, a half-hour call's decode made ninety thousand
     * of them - and, before that, a list, a stream and two copies a packet.
     */
    fun joinInto(packets: ByteArray, sizes: IntArray, count: Int, buffer: java.nio.ByteBuffer) {
        require(count > 0)
        if (count == 1) {
            buffer.put(packets, 0, sizes[0])
            return
        }
        var sameSize = true
        for (i in 1 until count) if (sizes[i] != sizes[0]) sameSize = false
        buffer.put(((packets[0].toInt() and 0xfc) or 3).toByte())
        buffer.put(((if (sameSize) 0 else 0x80) or count).toByte())
        if (!sameSize) {
            for (i in 0 until count - 1) {
                val size = sizes[i] - 1
                if (size < 252) {
                    buffer.put(size.toByte())
                } else {
                    val first = 252 + (size and 3)
                    buffer.put(first.toByte())
                    buffer.put(((size - first) / 4).toByte())
                }
            }
        }
        // Each frame without its own TOC byte.
        var at = 0
        for (i in 0 until count) {
            buffer.put(packets, at + 1, sizes[i] - 1)
            at += sizes[i]
        }
    }
}
