package com.jemcik.jemrec.shell;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * PCM in a capture's or a codec's buffer: 16-bit samples in the platform's
 * byte order. MediaCodec's reference, Raw Audio Buffers: each sample "in
 * native byte order"; AudioRecord.read(ByteBuffer): the data "will be native
 * endian". Every reader and writer of the recorder's PCM goes through here -
 * the mono capture's writes, LevelTap's reads, Checks.stereo - so they cannot
 * disagree. Until 1.13.1 the first two named little-endian outright: the same
 * bytes on every Android ABI there is, but not what the platform says
 * (1.13's review, round 2). Plain Java, tested (PcmTest).
 */
final class Pcm {

    private Pcm() {
    }

    /** The order PCM samples are in, in a capture's or a codec's buffer. */
    static final ByteOrder ORDER = ByteOrder.nativeOrder();

    /** A view of [buffer] to read or write its samples through: its own
     *  position and limit, in the platform's order, leaving [buffer]'s alone. */
    static ByteBuffer view(ByteBuffer buffer) {
        return buffer.duplicate().order(ORDER);
    }

    /**
     * The greeting's PCM is little-endian by its own format (Greeting: the
     * take, the app's trimming, the tones, Checks.loudBlocks). At its two
     * edges with Android it is samples, not bytes - AudioRecord.read(short[])
     * for the take, AudioTrack.write(short[]) to play - as Android's
     * reference asks of 16-bit PCM in arrays (its byte[] forms are for 8-bit
     * and give no byte order), and the file's bytes are made here, in the
     * order the format says (1.13.1, 1.13's byte-order low and its review).
     */
    static void toLittleEndian(short[] samples, int n, byte[] out) {
        for (int i = 0; i < n; i++) {
            out[2 * i] = (byte) samples[i];
            out[2 * i + 1] = (byte) (samples[i] >> 8);
        }
    }

    /** The samples of little-endian [pcm]: an odd last byte is no sample. */
    static short[] fromLittleEndian(byte[] pcm) {
        short[] samples = new short[pcm.length / 2];
        for (int i = 0; i < samples.length; i++) {
            samples[i] = (short) ((pcm[2 * i] & 0xff) | (pcm[2 * i + 1] << 8));
        }
        return samples;
    }
}
