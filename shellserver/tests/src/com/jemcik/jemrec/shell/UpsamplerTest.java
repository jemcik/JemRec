package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * The upsampler against what interpolation by 3 must do: the level of what
 * it passes, the images it must take out, the same output in any chunking,
 * three frames out for each in, both channels alike.
 */
public class UpsamplerTest {

    private static final int IN_RATE = 16_000;
    private static final int OUT_RATE = 48_000;

    /** [seconds] of a [hz] tone at 16 kHz, at [amplitude]. */
    private static short[] tone(double hz, double seconds, double amplitude) {
        short[] s = new short[(int) (IN_RATE * seconds)];
        for (int i = 0; i < s.length; i++) {
            s[i] = (short) Math.round(amplitude * Math.sin(2 * Math.PI * hz * i / IN_RATE));
        }
        return s;
    }

    private static short[] upsampleWhole(short[] in) {
        short[] out = new short[in.length * Upsampler.FACTOR * 2];
        assertEquals(in.length * Upsampler.FACTOR, new Upsampler().upsample(in, in.length, out));
        return out;
    }

    /** The left channel of interleaved [stereo], past the filter's start-up. */
    private static double[] left(short[] stereo, int skipFrames) {
        int frames = stereo.length / 2 - skipFrames;
        double[] l = new double[frames];
        for (int i = 0; i < frames; i++) {
            l[i] = stereo[2 * (i + skipFrames)];
        }
        return l;
    }

    /** The amplitude of [hz] in [x] at 48 kHz: a single-bin DFT, Hann-windowed. */
    private static double amplitudeAt(double[] x, double hz) {
        double re = 0;
        double im = 0;
        double windowSum = 0;
        for (int n = 0; n < x.length; n++) {
            double w = 0.5 - 0.5 * Math.cos(2 * Math.PI * n / (x.length - 1));
            re += w * x[n] * Math.cos(2 * Math.PI * hz * n / OUT_RATE);
            im -= w * x[n] * Math.sin(2 * Math.PI * hz * n / OUT_RATE);
            windowSum += w;
        }
        return 2 * Math.hypot(re, im) / windowSum;
    }

    private static double db(double ratio) {
        return 20 * Math.log10(ratio);
    }

    @Test
    public void threeFramesOutForEachInBothChannelsAlike() {
        short[] in = tone(440, 0.1, 8000);
        short[] out = upsampleWhole(in);
        assertEquals(in.length * 3 * 2, out.length);
        for (int f = 0; f < out.length / 2; f++) {
            assertEquals("frame " + f, out[2 * f], out[2 * f + 1]);
        }
    }

    @Test
    public void aSteadyLevelComesThroughAsItWas() {
        short[] in = new short[1600];
        java.util.Arrays.fill(in, (short) 10_000);
        double[] l = left(upsampleWhole(in), Upsampler.TAPS);
        for (double v : l) {
            assertEquals(10_000, v, 1.0);
        }
    }

    @Test
    public void aOneKilohertzToneKeepsItsLevelAndLosesItsImages() {
        double[] l = left(upsampleWhole(tone(1000, 1.0, 8000)), Upsampler.TAPS);
        double tone = amplitudeAt(l, 1000);
        assertEquals("1 kHz level, dB", 0, db(tone / 8000), 0.1);
        // Zero-stuffing puts copies at 16 and 32 kHz, either side of the tone.
        for (double image : new double[] {15_000, 17_000, 31_000, 33_000}) {
            double down = db(amplitudeAt(l, image) / tone);
            assertTrue("image at " + image + " Hz only " + down + " dB down", down < -60);
        }
    }

    @Test
    public void theTopOfTheCallsBandPassesAndItsImageIsGone() {
        // 7 kHz, AMR-WB's top: its first image falls at 16 - 7 = 9 kHz,
        // where the stop band starts.
        double[] l = left(upsampleWhole(tone(7000, 1.0, 8000)), Upsampler.TAPS);
        double tone = amplitudeAt(l, 7000);
        assertEquals("7 kHz level, dB", 0, db(tone / 8000), 0.5);
        double image = db(amplitudeAt(l, 9000) / tone);
        assertTrue("the 9 kHz image only " + image + " dB down", image < -60);
    }

    @Test
    public void anyChunkingGivesTheSameOutputAsTheWhole() {
        short[] in = tone(1234, 0.2, 12_000);
        short[] whole = upsampleWhole(in);
        Upsampler u = new Upsampler();
        short[] chunked = new short[whole.length];
        short[] buf = new short[MonoChunks.MAX * 6];
        int at = 0;
        int o = 0;
        int[] sizes = {320, 1, 7, 320, 33, 200};
        int k = 0;
        while (at < in.length) {
            int n = Math.min(sizes[k++ % sizes.length], in.length - at);
            short[] piece = java.util.Arrays.copyOfRange(in, at, at + n);
            int frames = u.upsample(piece, n, buf);
            System.arraycopy(buf, 0, chunked, o, frames * 2);
            o += frames * 2;
            at += n;
        }
        assertArrayEquals(whole, chunked);
    }

    @Test
    public void aFullScaleSignalIsClippedNotWrapped() {
        // A square wave at full scale overshoots in any band-limited filter
        // (Gibbs): the overshoot must clip, never wrap round to the other sign.
        short[] in = new short[800];
        for (int i = 0; i < in.length; i++) {
            in[i] = (i / 20) % 2 == 0 ? Short.MAX_VALUE : Short.MIN_VALUE;
        }
        short[] out = upsampleWhole(in);
        for (int f = Upsampler.TAPS; f < out.length / 2; f++) {
            int inputIndex = Math.max(0, (int) ((f - Upsampler.DELAY_FRAMES) / 3));
            boolean high = (inputIndex / 20) % 2 == 0;
            // Away from the edges the sign follows the input.
            int phase = inputIndex % 20;
            if (phase > 3 && phase < 17) {
                assertEquals("frame " + f, high, out[2 * f] > 0);
            }
        }
    }

    @Test
    public void theDelayIsHalfTheFilter() {
        assertEquals((Upsampler.TAPS - 1) / 2.0, Upsampler.DELAY_FRAMES, 0);
        assertTrue("under 1.2 ms", Upsampler.DELAY_FRAMES / OUT_RATE < 0.0012);
    }

    @Test
    public void besselOfZeroIsOne() {
        assertEquals(1.0, Upsampler.bessel0(0), 0);
        // I0(1) = 1.2660658777520082 (Abramowitz and Stegun, table 9.8).
        assertEquals(1.2660658777520082, Upsampler.bessel0(1), 1e-12);
    }

    /** The largest chunk the tests feed. */
    private static final class MonoChunks {
        static final int MAX = 320;
    }
}
