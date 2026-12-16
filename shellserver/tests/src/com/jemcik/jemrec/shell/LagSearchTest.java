package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * LagSearch: where their voice comes back into your microphone, by GCC-PHAT
 * (EchoLineUp lines the two sides up by it). The voices are speech-like -
 * syllables of changing pitch with a noisy start, pauses between - since a
 * voice that repeats exactly (one pitch, bursts on a beat) matches itself at
 * many lags, as no talker does (the emulators' stand-in did, 2026-12-15).
 */
public class LagSearchTest {

    private static final int RATE = LagSearch.RATE;
    private static final int N = LagSearch.SIZE;

    /**
     * [n] samples of a talker at about [dbfs] RMS while talking: syllables of
     * 80 to 300 ms, each at its own pitch (100 to 250 Hz) gliding by up to
     * 20% and wandering, six harmonics falling 4 dB each over breath, the
     * first 15 ms noise; pauses of 50 to 400 ms. Seeded.
     */
    static double[] talker(int n, double dbfs, long seed) {
        return talker(n, dbfs, seed, RATE);
    }

    /** The same talker at [rate]: 48 kHz for EchoLineUpTest. */
    static double[] talker(int n, double dbfs, long seed, int rate) {
        java.util.Random r = new java.util.Random(seed);
        double[] x = new double[n];
        double a = 32768 * Math.pow(10, dbfs / 20) * 0.9;
        int i = r.nextInt(rate / 5);
        while (i < n) {
            int len = rate * (80 + r.nextInt(220)) / 1000;
            double f0 = 100 + 150 * r.nextDouble();
            double glide = 1 + (r.nextDouble() - 0.5) * 0.4;
            double phase = 0;
            int noisy = rate * 15 / 1000;
            double jitter = 0;
            for (int k = 0; k < len && i + k < n; k++) {
                double env = Math.min(1, Math.min(k, len - 1 - k) / (rate * 0.01));
                // A voice's pitch wanders from period to period (jitter), as
                // a synthesiser's does not: without it two talkers match at
                // lags no echo has (EchoLineUpTest, 2026-12-15).
                jitter = 0.995 * jitter + 0.002 * r.nextGaussian();
                double f = f0 * (1 + (glide - 1) * k / len) * (1 + jitter);
                phase += 2 * Math.PI * f / rate;
                double v = 0;
                for (int h = 1; h <= 6; h++) {
                    v += Math.pow(10, -4 * (h - 1) / 20.0) * Math.sin(h * phase);
                }
                // Breath through the voice, and a consonant's noise at its start.
                v += 0.15 * r.nextGaussian();
                if (k < noisy) {
                    v = v * 0.3 + r.nextGaussian();
                }
                x[i + k] = a * env * v / 1.6;
            }
            i += len + rate * (50 + r.nextInt(350)) / 1000;
        }
        return x;
    }

    /** [x] [lagMs] later (earlier if negative), [db] under, flipped if [invert]. */
    static double[] echo(double[] x, double lagMs, double db, boolean invert) {
        return echo(x, lagMs, db, invert, RATE);
    }

    static double[] echo(double[] x, double lagMs, double db, boolean invert, int rate) {
        int lag = (int) Math.round(lagMs * rate / 1000);
        double g = Math.pow(10, -db / 20) * (invert ? -1 : 1);
        double[] y = new double[x.length];
        for (int i = 0; i < y.length; i++) {
            int j = i - lag;
            if (j >= 0 && j < x.length) {
                y[i] = g * x[j];
            }
        }
        return y;
    }

    static double[] noise(int n, double dbfs, long seed) {
        java.util.Random r = new java.util.Random(seed);
        double a = 32768 * Math.pow(10, dbfs / 20);
        double[] x = new double[n];
        for (int i = 0; i < n; i++) {
            x[i] = a * r.nextGaussian();
        }
        return x;
    }

    static double[] plus(double[]... parts) {
        double[] y = new double[parts[0].length];
        for (double[] p : parts) {
            for (int i = 0; i < y.length; i++) {
                y[i] += p[i];
            }
        }
        return y;
    }

    private static LagSearch.Estimate find(double[] mic, double[] copy) {
        LagSearch.Estimate e = new LagSearch().search(mic, copy);
        assertNotNull("their copy held sound", e);
        return e;
    }

    @Test
    public void theirVoiceBackAfterItsCopyIsFoundToTheSample() {
        // 22 ms, just past MIN_LAG; 75, the Honor's earpiece, inverted as it
        // came there (2026-12-15); 150; 240, near MAX_BEHIND. 14 dB under,
        // as the duck left it, over a room's noise.
        double[][] cases = {{22, 0}, {75, 1}, {150, 0}, {240, 1}};
        for (double[] c : cases) {
            double[] copy = talker(N, -20, 1);
            double[] mic = plus(echo(copy, c[0], 14, c[1] > 0), noise(N, -60, 2));
            LagSearch.Estimate e = find(mic, copy);
            assertTrue(c[0] + " ms: " + e, e.strong());
            assertEquals(c[0] + " ms: " + e, c[0] * RATE / 1000, e.lag, 1);
            assertEquals("its sign: " + e, c[1] > 0, e.peak < 0);
        }
    }

    @Test
    public void theirVoiceBackBeforeItsCopyIsFoundToo() {
        // The copy read late: waiting in Voip.Capture, up to 200 ms.
        for (double ms : new double[] {-40, -150, -195}) {
            double[] copy = talker(N, -20, 3);
            double[] mic = plus(echo(copy, ms, 14, false), noise(N, -60, 4));
            LagSearch.Estimate e = find(mic, copy);
            assertTrue(ms + " ms: " + e, e.strong());
            assertEquals(ms + " ms: " + e, ms * RATE / 1000, e.lag, 1);
        }
    }

    @Test
    public void aFaintEchoIsFoundAsLongAsItIsTheStrongestCopy() {
        // 30 dB under, past what the duck leaves: GCC-PHAT finds a copy at
        // any level over the noise; whether it is heard is MicLevel's.
        double[] copy = talker(N, -20, 5);
        double[] mic = plus(echo(copy, 75, 30, false), noise(N, -70, 6));
        LagSearch.Estimate e = find(mic, copy);
        assertTrue(e.toString(), e.strong());
        assertEquals(75 * RATE / 1000, e.lag, 1);
    }

    @Test
    public void yourVoiceOverTheirsLeavesTheirEchoFound() {
        // You talk through their whole turn, 6 dB over their echo.
        double[] copy = talker(N, -20, 7);
        double[] mic = plus(echo(copy, 75, 14, true), talker(N, -28, 8), noise(N, -60, 9));
        LagSearch.Estimate e = find(mic, copy);
        assertTrue(e.toString(), e.strong());
        assertEquals(75 * RATE / 1000, e.lag, 1);
    }

    @Test
    public void aCopyUnderTwentyMsIsOneVoiceAndItsReflectionsAreNotEchoes() {
        // The Honor's speaker: their voice back 4.4 ms after its copy, and a
        // room's reflection of it 30 ms on, 10 dB under: the strongest copy
        // is the near one, so nothing is to be lined up (on the speaker
        // call the far picks were weaker than the near copy each time,
        // 2026-12-15).
        double[] copy = talker(N, -20, 10);
        double[] mic = plus(echo(copy, 4.4, 6, false), echo(copy, 34.4, 16, false), noise(N, -60, 11));
        LagSearch.Estimate e = find(mic, copy);
        assertFalse(e.toString(), e.strong());
        assertTrue(e.toString(), e.near > Math.abs(e.peak));
    }

    @Test
    public void noEchoNoLag() {
        // A headset: your microphone holds only you and your room.
        double[] copy = talker(N, -20, 12);
        double[] mic = plus(talker(N, -25, 13), noise(N, -60, 14));
        assertFalse(find(mic, copy).strong());
    }

    @Test
    public void aSteadyToneGivesNoLag() {
        // A 425 Hz tone through the whole window, back 75 ms late: whitened,
        // one frequency is a sinusoid across every lag.
        double[] copy = new double[N];
        double[] back = new double[N];
        int lag = 75 * RATE / 1000;
        for (int i = 0; i < N; i++) {
            copy[i] = 0.1 * 32768 * Math.sin(2 * Math.PI * 425 * i / RATE);
            back[i] = 0.05 * 32768 * Math.sin(2 * Math.PI * 425 * (i - lag) / RATE);
        }
        double[] mic = plus(back, noise(N, -60, 15));
        LagSearch.Estimate e = find(mic, copy);
        assertFalse(e.toString(), e.strong());
        assertTrue(e.toString(), e.prominence < LagSearch.MIN_PROMINENCE);
    }

    @Test
    public void aRingThatStartsAndStopsGivesItsOwnLag() {
        // Its edges hold every frequency: found at its lag, which is their
        // voice's, the ring coming back the way their voice will (the
        // Honor's WhatsApp ring: 74.0 to 74.1 ms at the earpiece, as the
        // voice, 2026-12-15).
        double[] copy = new double[N];
        for (int i = 0; i < RATE; i++) {
            copy[i + RATE / 2] = 0.1 * 32768 * Math.sin(2 * Math.PI * 425 * i / RATE);
        }
        double[] mic = plus(echo(copy, 75, 6, false), noise(N, -60, 15));
        LagSearch.Estimate e = find(mic, copy);
        assertEquals(e.toString(), 75 * RATE / 1000, e.lag, 1);
    }

    @Test
    public void theirCopyTooQuietIsNotSearched() {
        double[] copy = talker(N, -55, 16);
        double[] mic = echo(copy, 75, 0, false);
        assertNull(new LagSearch().search(mic, copy));
    }

    @Test
    public void oneSearchAfterAnotherGivesTheSameAnswer() {
        // The arrays are kept between searches: nothing of one left in the next.
        LagSearch search = new LagSearch();
        double[] copy = talker(N, -20, 17);
        double[] mic = plus(echo(copy, 75, 14, false), noise(N, -60, 18));
        LagSearch.Estimate first = search.search(mic, copy);
        double[] other = talker(N, -20, 19);
        search.search(plus(echo(other, 150, 14, false), noise(N, -60, 20)), other);
        LagSearch.Estimate again = search.search(mic, copy);
        assertNotNull(first);
        assertNotNull(again);
        assertEquals(first.lag, again.lag);
        assertEquals(first.prominence, again.prominence, 1e-9);
    }

    @Test
    public void theFftGivesBackWhatWentIn() {
        LagSearch.Fft fft = new LagSearch.Fft(1024);
        double[] re = noise(1024, -10, 21);
        double[] keep = re.clone();
        double[] im = new double[1024];
        fft.transform(re, im, false);
        // A sinusoid's energy, Parseval: sum |X|^2 = n sum |x|^2.
        double time = 0;
        double freq = 0;
        for (int i = 0; i < 1024; i++) {
            time += keep[i] * keep[i];
            freq += re[i] * re[i] + im[i] * im[i];
        }
        assertEquals(1.0, freq / (1024 * time), 1e-9);
        fft.transform(re, im, true);
        for (int i = 0; i < 1024; i++) {
            assertEquals(keep[i], re[i], 1e-6);
            assertEquals(0, im[i], 1e-6);
        }
    }

    @Test
    public void theFftPutsASineInItsBin() {
        LagSearch.Fft fft = new LagSearch.Fft(256);
        double[] re = new double[256];
        double[] im = new double[256];
        for (int i = 0; i < 256; i++) {
            re[i] = Math.cos(2 * Math.PI * 10 * i / 256);
        }
        fft.transform(re, im, false);
        assertEquals(128, re[10], 1e-9);
        assertEquals(128, re[246], 1e-9);
        assertEquals(0, re[11], 1e-9);
    }
}
