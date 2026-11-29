package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.Test;

/** The recorder's PCM is in the platform's byte order, as MediaCodec and
 *  AudioRecord say theirs is - read and written through one view. */
public class PcmTest {

    @Test
    public void samplesAreInThePlatformsOrder() {
        assertEquals(ByteOrder.nativeOrder(), Pcm.ORDER);
        assertEquals(ByteOrder.nativeOrder(), Pcm.view(ByteBuffer.allocateDirect(4)).order());
    }

    /** A codec's buffer starts out big-endian, as every ByteBuffer does: the
     *  view's order, not the buffer's, is what samples go through. */
    @Test
    public void aSampleWrittenThroughTheViewIsReadBackAsThePlatformWritesIt() {
        ByteBuffer codec = ByteBuffer.allocateDirect(4);
        Pcm.view(codec).asShortBuffer().put(new short[] {0x1234, -2});
        ByteBuffer platform = codec.duplicate().order(ByteOrder.nativeOrder());
        assertEquals(0x1234, platform.getShort(0));
        assertEquals(-2, platform.getShort(2));
        short[] back = new short[2];
        Pcm.view(codec).asShortBuffer().get(back);
        assertEquals(0x1234, back[0]);
        assertEquals(-2, back[1]);
    }

    /** Through the view, the buffer's own position and limit stay as they
     *  were: LevelTap reads a chunk the encoder has yet to take. */
    @Test
    public void theViewLeavesTheBuffersPlaceAlone() {
        ByteBuffer codec = ByteBuffer.allocateDirect(8);
        codec.position(2).limit(6);
        ByteBuffer view = Pcm.view(codec);
        view.clear();
        view.putShort((short) 7);
        assertEquals(2, codec.position());
        assertEquals(6, codec.limit());
    }

    /** The take's samples become the greeting's little-endian bytes: low
     *  byte first, whatever order the platform keeps them in. */
    @Test
    public void samplesBecomeLittleEndianBytes() {
        byte[] out = new byte[6];
        Pcm.toLittleEndian(new short[] {0x1234, -2, 7}, 2, out);
        assertArrayEquals(new byte[] {0x34, 0x12, (byte) 0xfe, (byte) 0xff, 0, 0}, out);
    }

    /** And back, as the player reads the greeting: an odd last byte is none. */
    @Test
    public void littleEndianBytesBecomeSamples() {
        assertArrayEquals(new short[] {0x1234, -2}, Pcm.fromLittleEndian(new byte[] {0x34, 0x12, (byte) 0xfe, (byte) 0xff, 9}));
    }

    /** The two agree with each other, and with the app's own reading of a
     *  greeting (Greeting.toShorts: low byte, then high byte shifted). */
    @Test
    public void aRoundTripKeepsEverySample() {
        short[] samples = {Short.MIN_VALUE, -1, 0, 1, 0x7f, 0x80, Short.MAX_VALUE};
        byte[] bytes = new byte[samples.length * 2];
        Pcm.toLittleEndian(samples, samples.length, bytes);
        assertArrayEquals(samples, Pcm.fromLittleEndian(bytes));
        assertEquals(samples[4], ByteBuffer.wrap(bytes, 8, 2).order(ByteOrder.LITTLE_ENDIAN).getShort());
    }

    /** Checks.stereo's two sides, in the same order. */
    @Test
    public void theStereoPairIsInTheSameOrder() {
        ByteBuffer out = ByteBuffer.allocate(4);
        Checks.stereo(new short[] {5}, new short[] {9, 11}, 1, out);
        assertEquals(Pcm.ORDER, out.order());
        assertEquals(5, out.getShort(0));
        assertEquals(10, out.getShort(2));
    }
}
