package com.jemcik.jemrec.shell;

import static com.jemcik.jemrec.shell.MicLevelTest.noise;
import static com.jemcik.jemrec.shell.MicLevelTest.pcm;
import static com.jemcik.jemrec.shell.MicLevelTest.voice;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * A recording raised as a whole (Loudness), against the plan
 * (tmp/issue-198-gate/PLAN.md, P8): its measure is BS.1770's - the EBU's
 * own test signals (Tech 3341, cases 1 to 5) read as they must - a quiet
 * call is brought to -18 LUFS, a loud one is left sample for sample (the
 * recording DELAY frames late), the raise waits for 3 s of sound, rises no
 * faster than 6 dB a second, stops at +15 dB, its noise raised to -50 LUFS at
 * most, the present never taken over -16 LUFS, no true peak past -2 dBTP in
 * either channel or the two mixed where it raises, and a move to another way
 * measures again with the gain held (round 1's re-plan, 2026-12-15), and the
 * limiter eases the gain down ahead of a peak, never in a step (P10).
 */
public class LoudnessTest {

    private static final int RATE = 48_000;
    /** The call capture's reads: 1024 frames. */
    private static final int READ = 1024;

    // The plan's figures, written out here.
    private static final double TARGET = -18;
    private static final double MAX_GAIN = 15;
    private static final double RISE_PER_S = 6;
    /** -2 dBTP: 32768 * 10^(-2/20). */
    private static final double CEILING = 26028.55;
    private static final double NOISE_MAX = -50;
    private static final double SHORT_MAX = -16;
    /** The interpolator's 6 frames and the limiter's 5 ms look-ahead less a
     *  frame: 6 + 240 - 1. */
    private static final int DELAY = 245;
    /** The most the gain may move between two frames, dB. The ease is a
     *  straight line in amplitude over the look-ahead's 240 frames, so its
     *  steepest step, at the end of a cut to c, is 20 log10(1 + (1 - c) /
     *  (240 c)): 0.25 dB for an 18 dB cut - the 15 dB raise on a peak that
     *  came in 3 dB over the ceiling, the deepest these tests make (review
     *  round 4). A deeper cut steps more: 0.32 dB at 20 dB, where both
     *  ears' mix of a raised peak reads 5 dB over the ceiling (review
     *  round 5). */
    private static final double STEP_MAX_DB = 0.25;

    /** A 1 kHz sine in both channels, [dbfs] its peak, [seconds] long, from
     *  sample [from] on: EBU Tech 3341's signals. */
    private static short[] sine(double seconds, double dbfs, long from) {
        int n = (int) Math.round(seconds * RATE);
        double a = 32768 * Math.pow(10, dbfs / 20);
        short[] s = new short[2 * n];
        for (int i = 0; i < n; i++) {
            short v = (short) Math.round(a * Math.sin(2 * Math.PI * 1000 * (from + i) / RATE));
            s[2 * i] = v;
            s[2 * i + 1] = v;
        }
        return s;
    }

    private static short[] then(short[]... parts) {
        int n = 0;
        for (short[] p : parts) {
            n += p.length;
        }
        short[] all = new short[n];
        int at = 0;
        for (short[] p : parts) {
            System.arraycopy(p, 0, all, at, p.length);
            at += p.length;
        }
        return all;
    }

    /** [pcm], interleaved stereo, measured in reads of READ frames. */
    private static double measured(short[] pcm) {
        Loudness.Meter m = new Loudness.Meter(RATE);
        short[] block = new short[2 * READ];
        for (int at = 0; at + 2 * READ <= pcm.length; at += 2 * READ) {
            System.arraycopy(pcm, at, block, 0, 2 * READ);
            m.measure(block, READ);
        }
        return m.integrated();
    }

    /** EBU Tech 3341, table 1, cases 1 to 5: integrated loudness within
     *  0.1 LU of what each must read. */
    @Test
    public void readsTheEbuSignals() {
        assertEquals(-23.0, measured(sine(20, -23, 0)), 0.1);
        assertEquals(-33.0, measured(sine(20, -33, 0)), 0.1);
        assertEquals(-23.0, measured(then(sine(10, -36, 0), sine(60, -23, 0), sine(10, -36, 0))), 0.1);
        assertEquals(-23.0, measured(then(sine(10, -72, 0), sine(10, -36, 0), sine(60, -23, 0), sine(10, -36, 0),
                sine(10, -72, 0))), 0.1);
        assertEquals(-23.0, measured(then(sine(20, -26, 0), sine(20.1, -20, 0), sine(20, -26, 0))), 0.1);
        // Its short-term loudness (Tech 3341: 3 s) and its quietest 50 ms,
        // once 3 s of a steady sine are in.
        Loudness.Meter m = new Loudness.Meter(RATE, 30);
        short[] pcm = then(sine(10, -30, 0), sine(5, -23, 0));
        m.measure(pcm, pcm.length / 2);
        assertEquals(-23.0, m.shortTerm(), 0.1);
        assertEquals(-30.0, m.floor(), 0.1);
    }

    /** A meter for its level alone reads as a full one does, and decides
     *  no way: gated speech a full one takes as often silent (#198's N7). */
    @Test
    public void aLevelOnlyMeterReadsAsAFullOneAndDecidesNothing() {
        short[] pcm = gatedCall(60, 40, 2.5, 1);
        Loudness.Meter full = new Loudness.Meter(RATE, 30);
        Loudness.Meter level = Loudness.Meter.levelOnly(RATE, 30);
        full.measure(pcm, pcm.length / 2);
        level.measure(pcm, pcm.length / 2);
        assertEquals(full.integrated(), level.integrated(), 0);
        assertEquals(full.windowSeconds(), level.windowSeconds(), 0);
        assertTrue(full.oftenSilent());
        assertFalse(level.oftenSilent());
    }

    /** BS.1770-4: a full-scale 997 Hz sine in one channel reads -3.01 LUFS. */
    @Test
    public void readsAFullScaleSineInOneChannel() {
        int n = 10 * RATE;
        short[] s = new short[2 * n];
        for (int i = 0; i < n; i++) {
            s[2 * i] = (short) Math.round(32767 * Math.sin(2 * Math.PI * 997 * i / RATE));
        }
        assertEquals(-3.01, measured(s), 0.05);
    }

    /** Silence, and nothing over -70 LUFS: no loudness at all. */
    @Test
    public void readsNothingInSilence() {
        assertTrue(Double.isNaN(measured(new short[2 * 5 * RATE])));
        assertTrue(Double.isNaN(measured(sine(5, -75, 0))));
    }

    /** A call in turns of [turn] s: your voice at [youDbfs] on the left, theirs
     *  at [themDbfs] on the right, the room's noise at -70 under both. A
     *  voice's dBFS is inside its bursts, which fill 5/8 of the time: such a
     *  call reads about 3 dB lower in LUFS. */
    static short[] call(double seconds, double turn, double youDbfs, double themDbfs, long seed) {
        return call(seconds, turn, youDbfs, themDbfs, -70, seed);
    }

    /** The same, the room's noise at [roomDbfs]. */
    static short[] call(double seconds, double turn, double youDbfs, double themDbfs, double roomDbfs, long seed) {
        double[] you = voice(seconds, youDbfs, roomDbfs, seed);
        double[] them = voice(seconds, themDbfs, roomDbfs, seed + 1);
        double[] roomL = noise(you.length, roomDbfs, seed + 2);
        double[] roomR = noise(you.length, roomDbfs, seed + 3);
        for (int i = 0; i < you.length; i++) {
            if (((int) (i / (turn * RATE))) % 2 == 0) {
                them[i] = roomR[i];
            } else {
                you[i] = roomL[i];
            }
        }
        short[] l = pcm(you);
        short[] r = pcm(them);
        short[] s = new short[2 * l.length];
        for (int i = 0; i < l.length; i++) {
            s[2 * i] = l[i];
            s[2 * i + 1] = r[i];
        }
        return s;
    }

    /** [pcm] through [loudness] read by read, in place; the gain after each
     *  read into [gains], if given. */
    private static void run(Loudness loudness, short[] pcm, double[] gains) {
        short[] block = new short[2 * READ];
        for (int b = 0; (b + 1) * 2 * READ <= pcm.length; b++) {
            System.arraycopy(pcm, b * 2 * READ, block, 0, 2 * READ);
            loudness.process(block, READ);
            System.arraycopy(block, 0, pcm, b * 2 * READ, 2 * READ);
            if (gains != null) {
                gains[b] = loudness.gainNowDb();
            }
        }
    }

    /** [pcm] as Loudness gives it back untouched, as far as run() reads it
     *  - whole reads: DELAY frames late, the first DELAY silent. */
    private static short[] late(short[] pcm) {
        int read = pcm.length / (2 * READ) * 2 * READ;
        short[] out = new short[read];
        System.arraycopy(pcm, 0, out, 2 * DELAY, read - 2 * DELAY);
        return out;
    }

    /** As much of [pcm] as run() reads. */
    private static short[] read(short[] pcm) {
        return java.util.Arrays.copyOf(pcm, pcm.length / (2 * READ) * 2 * READ);
    }

    /** [pcm]'s short-term loudness, read by read: the loudest from [fromS] s. */
    private static double loudestShortTerm(short[] pcm, double fromS) {
        Loudness.Meter m = new Loudness.Meter(RATE, 30);
        short[] block = new short[2 * READ];
        double most = Double.NEGATIVE_INFINITY;
        for (int at = 0; at + 2 * READ <= pcm.length; at += 2 * READ) {
            System.arraycopy(pcm, at, block, 0, 2 * READ);
            m.measure(block, READ);
            if (at / 2 >= fromS * RATE + 3 * RATE) {
                most = Math.max(most, m.shortTerm());
            }
        }
        return most;
    }

    /** The true peak of [pcm] - each channel, and the two as both ears mix
     *  them - read apart from Loudness's own: 16 points between each two
     *  samples, a 64-tap windowed sinc, around every frame within 6 dB of
     *  [near]. */
    static double truePeak(short[] pcm, double near) {
        int frames = pcm.length / 2;
        int half = 32;
        double most = 0;
        for (int f = half; f + half < frames; f++) {
            double sample = Math.max(Math.max(Math.abs(pcm[2 * f]), Math.abs(pcm[2 * f + 1])),
                    Math.abs(pcm[2 * f] + pcm[2 * f + 1]) * 0.70710677);
            most = Math.max(most, sample);
            if (sample < near / 2) {
                continue;
            }
            for (int k = 1; k < 16; k++) {
                double t = k / 16.0;
                double l = 0;
                double r = 0;
                for (int j = -half + 1; j <= half; j++) {
                    double x = j - t;
                    double w = 0.5 + 0.5 * Math.cos(Math.PI * x / half);
                    double c = (Math.abs(x) < 1e-12 ? 1 : Math.sin(Math.PI * x) / (Math.PI * x)) * w;
                    l += c * pcm[2 * (f + j)];
                    r += c * pcm[2 * (f + j) + 1];
                }
                most = Math.max(most, Math.max(Math.max(Math.abs(l), Math.abs(r)), Math.abs(l + r) * 0.70710677));
            }
        }
        return most;
    }

    /** The quietest 50 ms of [pcm] from [fromS] s, as Loudness measures noise. */
    private static double quietest(short[] pcm, double fromS) {
        Loudness.Meter m = new Loudness.Meter(RATE, 1000);
        short[] from = tail(pcm, fromS);
        m.measure(from, from.length / 2);
        return m.floor();
    }

    private static short[] tail(short[] pcm, double fromS) {
        int from = 2 * (int) (fromS * RATE);
        return java.util.Arrays.copyOfRange(pcm, from, pcm.length);
    }

    /** Issue #198's quiet WhatsApp call, about -24 LUFS: saved at -18. */
    @Test
    public void raisesAQuietCallToTheTarget() {
        short[] pcm = call(40, 4, -21, -21, 1);
        double came = measured(pcm);
        assertTrue("came in at " + came, came < -22 && came > -27);
        Loudness loudness = new Loudness(RATE);
        run(loudness, pcm, null);
        // Once it has risen: the last 30 s.
        assertEquals(TARGET, measured(tail(pcm, 10)), 1);
        assertEquals(TARGET, loudness.savedLufs(), 1.5);
        assertEquals(came, loudness.cameLufs(), 0.05);
        assertTrue(truePeak(pcm, CEILING) <= CEILING * 1.03);
    }

    /** A loud phone call, -15 LUFS, with a peak past -2 dBTP: untouched,
     *  sample for sample, 5.1 ms late - nothing is limited where nothing
     *  is raised. */
    @Test
    public void leavesALoudCallAsItCame() {
        short[] pcm = call(30, 4, -12, -12, 2);
        short[] tone = sine(0.05, -0.5, 0);
        System.arraycopy(tone, 0, pcm, 2 * 10 * RATE, tone.length);
        assertTrue(measured(pcm) > TARGET);
        short[] before = pcm.clone();
        Loudness loudness = new Loudness(RATE);
        run(loudness, pcm, null);
        assertArrayEquals(late(before), read(pcm));
        assertEquals(0, loudness.maxGainDb(), 0);
        assertEquals(0, loudness.limitedShare(), 0);
    }

    /** Nothing moves before 3 s of sound has passed the gates. */
    @Test
    public void waitsForThreeSecondsOfSound() {
        short[] pcm = call(20, 4, -32, -32, 3);
        short[] before = pcm.clone();
        Loudness loudness = new Loudness(RATE);
        run(loudness, pcm, null);
        // Every 400 ms block holds 250 ms of a burst, so all pass the gates:
        // the first at 0.4 s, the 30th - 3 s of them - at 3.3 s.
        int untouched = 2 * (int) (3.25 * RATE);
        assertArrayEquals(java.util.Arrays.copyOf(late(before), untouched), java.util.Arrays.copyOf(pcm, untouched));
        assertTrue(loudness.maxGainDb() > 10);
    }

    /** Up no faster than 6 dB a second; at most +15 dB: a call at about
     *  -34 LUFS asks for 16, its room quiet enough to allow it. */
    @Test
    public void risesSlowlyAndStopsAtFifteen() {
        short[] pcm = call(30, 4, -31, -31, -80, 4);
        double came = measured(pcm);
        assertTrue("came in at " + came, came < -33.5 && came > -35);
        Loudness loudness = new Loudness(RATE);
        double[] gains = new double[pcm.length / (2 * READ)];
        run(loudness, pcm, gains);
        double read = READ / (double) RATE;
        for (int b = 1; b < gains.length; b++) {
            assertTrue("rose " + (gains[b] - gains[b - 1]) + " dB in a read", gains[b] - gains[b - 1] <= RISE_PER_S * read + 1e-6);
        }
        assertTrue("raised by " + loudness.maxGainDb(), loudness.maxGainDb() <= MAX_GAIN + 1e-9);
        assertTrue("raised by " + loudness.maxGainDb(), loudness.maxGainDb() >= MAX_GAIN - 0.5);
    }

    /** Stereo hiss at [dbfs] in each channel, [seconds] long. */
    private static short[] hiss(double seconds, double dbfs, long seed) {
        short[] l = pcm(noise((int) (seconds * RATE), dbfs, seed));
        short[] r = pcm(noise((int) (seconds * RATE), dbfs, seed + 1));
        short[] pcm = new short[2 * l.length];
        for (int i = 0; i < l.length; i++) {
            pcm[2 * i] = l[i];
            pcm[2 * i + 1] = r[i];
        }
        return pcm;
    }

    /** Hiss alone, loud (-40 dBFS, about -34 LUFS): not raised at all - its
     *  noise is over -50 already (review, 2026-12-15: raised by 12 dB under
     *  "no more than it is over -50"). Faint (-60): raised no further than its
     *  noise reaching -50. A quiet call's room, at -70, ends at -50 or under. */
    @Test
    public void raisesNoNoiseOverMinusFifty() {
        short[] loud = hiss(20, -40, 5);
        short[] before = loud.clone();
        Loudness loudness = new Loudness(RATE);
        run(loudness, loud, null);
        assertArrayEquals(late(before), read(loud));
        assertEquals(0, loudness.maxGainDb(), 0);

        short[] faint = hiss(20, -60, 21);
        Loudness some = new Loudness(RATE);
        run(some, faint, null);
        assertTrue("raised by " + some.maxGainDb(), some.maxGainDb() > 3);
        assertTrue("its noise at " + quietest(faint, 10), quietest(faint, 10) <= NOISE_MAX + 0.5);

        short[] quiet = call(30, 4, -45, -45, 7);
        Loudness call = new Loudness(RATE);
        run(call, quiet, null);
        assertTrue(call.maxGainDb() > 10);
        assertTrue("its room at " + quietest(quiet, 15), quietest(quiet, 15) <= NOISE_MAX + 0.5);
    }

    /** The same loud hiss after 2 s of digital silence, as a capture's
     *  first reads give, and with a mute of a second in it: still not
     *  raised. Counted as the noise, the silence lifted the cap for the
     *  window's 30 s (review round 2, 2026-12-15). */
    @Test
    public void takesNoSilenceForItsNoise() {
        short[] pcm = then(new short[2 * 2 * RATE], hiss(10, -40, 31), new short[2 * RATE], hiss(10, -40, 32));
        short[] before = pcm.clone();
        Loudness loudness = new Loudness(RATE);
        run(loudness, pcm, null);
        assertArrayEquals(late(before), read(pcm));
        assertEquals(0, loudness.maxGainDb(), 0);
    }

    /** Hiss just over -50 with dropouts of 48 ms of digital silence once a
     *  second, each inside one 50 ms piece - a messenger's lost packets: not
     *  raised. Counted, such a piece reads 14 dB under the hiss. */
    @Test
    public void takesNoDropoutForItsNoise() {
        short[] pcm = hiss(20, -52, 33);
        for (int s = 1; s < 20; s++) {
            int from = s * RATE + RATE / 1000;
            java.util.Arrays.fill(pcm, 2 * from, 2 * (from + 48 * RATE / 1000), (short) 0);
        }
        short[] before = pcm.clone();
        Loudness loudness = new Loudness(RATE);
        run(loudness, pcm, null);
        assertArrayEquals(late(before), read(pcm));
        assertEquals(0, loudness.maxGainDb(), 0);
    }

    /** The same hiss broken by a second of a phone's quietest dither, not
     *  digital silence, its last 1 ms in a piece of the dither: not raised.
     *  The piece at the edge reads 17 dB under the hiss. */
    @Test
    public void takesNoEdgeOfAMuteForItsNoise() {
        short[] mute = new short[2 * RATE];
        java.util.Random r = new java.util.Random(35);
        for (int i = 0; i < RATE; i++) {
            mute[2 * i] = (short) (r.nextBoolean() ? 1 : -1);
        }
        int first = 10 * RATE + RATE / 1000;
        short[] pcm = then(java.util.Arrays.copyOf(hiss(11, -52, 34), 2 * first), mute, hiss(10, -52, 36));
        short[] before = pcm.clone();
        Loudness loudness = new Loudness(RATE);
        run(loudness, pcm, null);
        assertArrayEquals(late(before), read(pcm));
        assertEquals(0, loudness.maxGainDb(), 0);
    }

    /** Loud hiss with dropouts from its start, each across two or three
     *  pieces - 48 ms every 0.3 s, 100 ms every 0.5 s: bridged, held by the
     *  hiss, not raised. Up to round 3 the noise was dropped where silence
     *  passed 15% of the window: the first raised 15 dB (review round 3,
     *  2026-12-15). */
    @Test
    public void bridgesEveryDropout() {
        for (int[] drop : new int[][] {{48, 300}, {100, 500}}) {
            short[] pcm = hiss(60, -40, 37);
            int frames = drop[0] * RATE / 1000;
            for (int at = RATE / 10 + RATE / 40; at + frames < 60 * RATE; at += drop[1] * RATE / 1000) {
                java.util.Arrays.fill(pcm, 2 * at, 2 * (at + frames), (short) 0);
            }
            Loudness loudness = new Loudness(RATE);
            run(loudness, pcm, null);
            assertEquals(drop[0] + " ms every " + drop[1] + " ms", 0, loudness.maxGainDb(), 0);
        }
    }

    /** A mute near the start of loud hiss: not raised. A quiet call over a
     *  loud room, muted for 1 s at 4 s: held by the room, as with no mute,
     *  never falling 1 dB in a read. Round 3 raised the hiss 15 dB and the
     *  call 13.8 dB where 2.1 was due, falling 7 to 9 dB in a read as the
     *  mute left the window. */
    @Test
    public void takesNoMuteToLiftItsNoise() {
        // A mute of 1 s, and of 2 s - a third of the first 6 s - near the
        // start, counted in the call's share of silence only once 10 s are
        // in; and a mute of 2 s after 6 s of a capture's silent start, which
        // is not counted at all.
        for (double[] at : new double[][] {{0.3, 1}, {0.3, 2}, {6, 2}}) {
            short[] hiss = then(new short[2 * (int) (at[0] * RATE)], hiss(3.5, -40, 41),
                    new short[2 * (int) (at[1] * RATE)], hiss(15, -40, 42));
            Loudness loudness = new Loudness(RATE);
            run(loudness, hiss, null);
            assertEquals(at[0] + " s silent, a mute of " + at[1] + " s", 0, loudness.maxGainDb(), 0);
        }

        short[] call = call(30, 4, -40, -40, -58, 7);
        Loudness plain = new Loudness(RATE);
        run(plain, call.clone(), null);
        int at = 2 * 4 * RATE;
        short[] muted = then(java.util.Arrays.copyOfRange(call, 0, at), new short[2 * RATE],
                java.util.Arrays.copyOfRange(call, at, call.length));
        double[] gains = new double[muted.length / (2 * READ)];
        Loudness withMute = new Loudness(RATE);
        run(withMute, muted, gains);
        assertTrue("held by the room: " + plain.maxGainDb(), plain.maxGainDb() > 1 && plain.maxGainDb() < 4);
        assertEquals(plain.maxGainDb(), withMute.maxGainDb(), 0.3);
        assertTrue(largestFall(gains) < 1);
    }

    /** Your side silent throughout - no microphone, or Android silencing
     *  it - and theirs a voice over a room at -60, muted 4.6 s every 31 s:
     *  held by their room all along, as with no mute, never falling 1 dB in
     *  a read. Round 3: 15 dB while a mute was in the window, falling 5.3
     *  dB in a read as it left. */
    @Test
    public void holdsTheirRoomWithYourSideSilent() {
        double[] them = voice(130, -38, -60, 5);
        short[] plain = theirsOnly(them);
        for (double t = 8; t + 4.6 < 130; t += 31) {
            java.util.Arrays.fill(them, (int) (t * RATE), (int) ((t + 4.6) * RATE), 0);
        }
        short[] muted = theirsOnly(them);
        Loudness without = new Loudness(RATE);
        run(without, plain, null);
        double[] gains = new double[muted.length / (2 * READ)];
        Loudness with = new Loudness(RATE);
        run(with, muted, gains);
        assertTrue("held by their room: " + without.maxGainDb(), without.maxGainDb() > 5 && without.maxGainDb() < 10);
        assertEquals(without.maxGainDb(), with.maxGainDb(), 0.3);
        assertTrue(largestFall(gains) < 1);
    }

    /** Speech through a noise suppressor that gives zeros, both sides, one
     *  talking at a time: syllables 120 to 300 ms long and 12 dB apart,
     *  parted by 40 or 80 ms of silence, in runs of 1.5 to 2.5 s between
     *  pauses of 0.3 to 0.8 s. Raised as far as it goes. With runs of a
     *  second enough to be noise, the quietest syllable was taken for it
     *  and the call left as it came, at -35 LUFS (review round 4). */
    @Test
    public void raisesSpeechGatedToSilence() {
        for (double[] kind : new double[][] {{40, 2.5}, {80, 1.5}}) {
            short[] pcm = gatedCall(60, (int) kind[0], kind[1], 1);
            Loudness loudness = new Loudness(RATE);
            double[] gains = new double[pcm.length / (2 * READ)];
            run(loudness, pcm, gains);
            String which = (int) kind[0] + " ms in " + kind[1] + " s runs";
            // Taken as often silent once SHARE_AFTER_S is in, then risen.
            assertEquals(which + " by 14 s", MAX_GAIN, gains[14 * RATE / READ - 1], 0.1);
            assertEquals(which, MAX_GAIN, loudness.gainNowDb(), 0.1);
            assertTrue(which + ": " + loudness.latelyLufs(), loudness.latelyLufs() > -22);
        }
    }

    /** LONG_S is longer than gated speech runs between its pauses:
     *  runs of 4 to 6 s with 40 ms gaps are raised - in part, where a run
     *  of LONG_S forms across a turn (-22.8 LUFS as measured). With
     *  LONG_S 5.5 the same call was saved at -29.7, with 5 at -34.9
     *  (review 8, simulated). */
    @Test
    public void raisesSpeechInRunsOfAlmostLongS() {
        Loudness loudness = new Loudness(RATE);
        run(loudness, gatedCall(60, 40, 5, 1), null);
        assertTrue("" + loudness.savedLufs(), loudness.savedLufs() > TARGET - 7);
    }

    /** Loud hiss starting under such a call is held by its noise once it has
     *  run LONG_S: the cost of taking shorter runs for words. */
    @Test
    public void holdsHissThatStartsUnderASilentCall() {
        short[] pcm = call(50, 4, -32, -32, -200, 3);
        java.util.Random r = new java.util.Random(9);
        double hiss = 32768 * Math.pow(10, -40 / 20.0);
        for (int i = 30 * RATE; i < pcm.length / 2; i++) {
            pcm[2 * i] = (short) Math.round(pcm[2 * i] + hiss * r.nextGaussian());
            pcm[2 * i + 1] = (short) Math.round(pcm[2 * i + 1] + hiss * r.nextGaussian());
        }
        double[] gains = new double[pcm.length / (2 * READ)];
        run(new Loudness(RATE), pcm, gains);
        assertTrue("raised before the hiss", gains[29 * RATE / READ] > 14);
        assertEquals("held 7 s into it", 0, gains[37 * RATE / READ], 0);
    }

    /** Gated speech whose silence hovers around a quarter of the call:
     *  once taken as often silent, it stays so - its way changes once.
     *  With one threshold for both ways, such speech flipped between the
     *  two run lengths up to 66 times in 120 s, and a flip to RUN_S could
     *  take the whole raise away (review round 5, simulated). Three are
     *  round 5's calls whose silence dips lowest once taken as often
     *  silent, to 0.186, 0.194 and 0.199; two, the calls this test had
     *  before, flipped 15 and 5 times with one threshold (review 8). */
    @Test
    public void holdsItsWayNearAQuarterSilent() {
        double[][] calls = {{30, 3}, {30, 3.5}, {30, 4}, {35, 4}, {40, 3}};
        for (double[] c : calls) {
            short[] pcm = gatedCall(120, (int) c[0], c[1], 1);
            Loudness loudness = new Loudness(RATE);
            short[] block = new short[2 * READ];
            int changes = 0;
            boolean was = false;
            for (int b = 0; (b + 1) * 2 * READ <= pcm.length; b++) {
                System.arraycopy(pcm, b * 2 * READ, block, 0, 2 * READ);
                loudness.process(block, READ);
                if (loudness.oftenSilent() != was) {
                    changes++;
                    was = !was;
                }
            }
            assertEquals((int) c[0] + " ms gaps in " + c[1] + " s runs", 1, changes);
        }
    }

    /** A move between captures keeps the call's way: gated speech stays
     *  raised through it. Measured again from the move, it was taken for a
     *  call of words for 10 s and dropped to 0 dB for 6.3 to 6.7 s (review
     *  rounds 5 and 8, simulated). */
    @Test
    public void keepsItsWayAcrossAMove() {
        for (double[] kind : new double[][] {{40, 2.5}, {80, 1.5}}) {
            short[] pcm = gatedCall(90, (int) kind[0], kind[1], 1);
            Loudness loudness = new Loudness(RATE);
            short[] block = new short[2 * READ];
            double least = Double.POSITIVE_INFINITY;
            for (int b = 0; (b + 1) * 2 * READ <= pcm.length; b++) {
                if (b * READ <= 40 * RATE && 40 * RATE < (b + 1) * READ) {
                    loudness.restart();
                }
                System.arraycopy(pcm, b * 2 * READ, block, 0, 2 * READ);
                loudness.process(block, READ);
                double at = (b + 1) * READ / (double) RATE;
                if (at > 40 && at < 60) {
                    least = Math.min(least, loudness.gainNowDb());
                }
            }
            assertTrue((int) kind[0] + " ms gaps: " + least, least > MAX_GAIN - 1);
        }
    }

    /** RUN_S at work where the call is not often silent: hiss in
     *  stretches of 1.5 s parted by 150 ms of silence is its noise, held;
     *  the same in stretches of 0.5 s is taken for words, and raised - the
     *  cost of a rule that goes by how long a sound runs. */
    @Test
    public void tellsWordsFromNoiseByHowLongTheyRun() {
        for (double stretch : new double[] {1.5, 0.5}) {
            double[] l = noise(40 * RATE, -40, 21);
            double[] r = noise(40 * RATE, -40, 22);
            int every = (int) Math.round((stretch + 0.15) * RATE);
            for (int i = 0; i < l.length; i++) {
                // 25 ms off the 50 ms pieces, as a call is.
                if ((i + RATE / 40) % every >= stretch * RATE) {
                    l[i] = 0;
                    r[i] = 0;
                }
            }
            short[] left = pcm(l);
            short[] right = pcm(r);
            short[] pcm = new short[2 * left.length];
            for (int i = 0; i < left.length; i++) {
                pcm[2 * i] = left[i];
                pcm[2 * i + 1] = right[i];
            }
            Loudness loudness = new Loudness(RATE);
            run(loudness, pcm, null);
            if (stretch > 1) {
                assertEquals("held", 0, loudness.maxGainDb(), 0.1);
            } else {
                assertEquals("raised", MAX_GAIN, loudness.gainNowDb(), 0.1);
            }
        }
    }

    /** The way back: once the call's silence is under SILENT_SHARE_OFF,
     *  sound must run RUN_S again. Gated speech takes the call as often
     *  silent; hiss after it in 1.5 s stretches parted by 200 ms of silence
     *  (12%) is its noise again once the speech has left the window, and
     *  held. Kept often silent, those stretches were taken for words and
     *  raised for good. */
    @Test
    public void goesBackOnceItsSilenceIsGone() {
        short[] speech = gatedCall(30, 40, 2.5, 1);
        double[] l = noise(60 * RATE, -40, 21);
        double[] r = noise(60 * RATE, -40, 22);
        int every = (int) Math.round(1.7 * RATE);
        for (int i = 0; i < l.length; i++) {
            if (i % every >= 1.5 * RATE) {
                l[i] = 0;
                r[i] = 0;
            }
        }
        short[] left = pcm(l);
        short[] right = pcm(r);
        short[] pcm = new short[speech.length + 2 * left.length];
        System.arraycopy(speech, 0, pcm, 0, speech.length);
        for (int i = 0; i < left.length; i++) {
            pcm[speech.length + 2 * i] = left[i];
            pcm[speech.length + 2 * i + 1] = right[i];
        }
        Loudness loudness = new Loudness(RATE);
        double[] gains = new double[pcm.length / (2 * READ)];
        run(loudness, pcm, gains);
        assertEquals("raised in the speech", MAX_GAIN, gains[29 * RATE / READ], 0.1);
        assertEquals("held once it is past", 0, loudness.gainNowDb(), 0.1);
    }

    /** raisesSpeechGatedToSilence's call: [seconds] of gated speech, one
     *  side at a time in 4 s turns. */
    private static short[] gatedCall(double seconds, int gapMs, double runS, long seed) {
        double[] you = gated(seconds, -28, gapMs, runS, seed);
        double[] them = gated(seconds, -28, gapMs, runS, seed + 100);
        for (int i = 0; i < you.length; i++) {
            if (((int) (i / (4.0 * RATE))) % 2 == 0) {
                them[i] = 0;
            } else {
                you[i] = 0;
            }
        }
        short[] l = pcm(you);
        short[] r = pcm(them);
        short[] pcm = new short[2 * l.length];
        for (int i = 0; i < l.length; i++) {
            pcm[2 * i] = l[i];
            pcm[2 * i + 1] = r[i];
        }
        return pcm;
    }

    /** Syllables of a harmonic voice at [dbfs], parted by [gapMs] of
     *  silence, in runs of about [runS] between pauses. */
    private static double[] gated(double seconds, double dbfs, int gapMs, double runS, long seed) {
        java.util.Random r = new java.util.Random(seed);
        int n = (int) (seconds * RATE);
        double[] x = new double[n];
        double peak = 32768 * Math.pow(10, dbfs / 20) / Math.sqrt(5 / 2.0);
        int i = 0;
        while (i < n) {
            int runEnd = i + (int) (runS * RATE * (0.8 + 0.4 * r.nextDouble()));
            while (i < runEnd && i < n) {
                int syllable = (int) ((0.12 + 0.18 * r.nextDouble()) * RATE);
                double level = Math.pow(10, -12 * r.nextDouble() / 20);
                int fade = RATE / 50;
                double f0 = 110 + 80 * r.nextDouble();
                for (int t = 0; t < syllable && i + t < n; t++) {
                    double env = Math.min(1, Math.min(t, syllable - 1 - t) / (double) fade) * level;
                    double v = 0;
                    for (int h = 1; h <= 5; h++) {
                        v += Math.sin(2 * Math.PI * f0 * h * (i + t) / RATE + h);
                    }
                    x[i + t] = env * peak * v;
                }
                i += syllable + gapMs * RATE / 1000;
            }
            i += (int) ((0.3 + 0.5 * r.nextDouble()) * RATE);
        }
        return x;
    }

    /** [them] in the right channel, the left silent. */
    private static short[] theirsOnly(double[] them) {
        short[] r = pcm(them);
        short[] s = new short[2 * r.length];
        for (int i = 0; i < r.length; i++) {
            s[2 * i + 1] = r[i];
        }
        return s;
    }

    /** The largest fall of [gains] from one read to the next, dB. */
    private static double largestFall(double[] gains) {
        double worst = 0;
        for (int i = 1; i < gains.length; i++) {
            worst = Math.max(worst, gains[i - 1] - gains[i]);
        }
        return worst;
    }

    /** The limiter's cut gives way at 50 dB a second, MicLevel's: after a
     *  click that takes a raised call's gain down by about 11 dB, 0.1 s on it
     *  is back by 5 dB at most, and all of it by 0.5 s. */
    @Test
    public void givesTheCutBackAtFiftyDecibelsASecond() {
        short[] pcm = call(30, 4, -32, -32, -80, 37);
        int at = 25 * RATE;
        for (int i = 0; i < RATE / 500; i++) {
            short v = (short) Math.round(32768 * Math.pow(10, -3 / 20.0) * Math.sin(2 * Math.PI * 1000 * i / RATE));
            pcm[2 * (at + i)] = v;
            pcm[2 * (at + i) + 1] = v;
        }
        Loudness loudness = new Loudness(RATE);
        double[] gains = new double[pcm.length / (2 * READ)];
        run(loudness, pcm, gains);
        int click = at / READ;
        double before = gains[click - 1];
        double cut = gains[click];
        for (int b = click + 1; b < click + 3; b++) {
            cut = Math.min(cut, gains[b]);
        }
        assertTrue("raised by " + before + ", cut to " + cut, before > 10 && before - cut > 8);
        int tenth = click + RATE / 10 / READ;
        assertTrue("back to " + gains[tenth] + " from " + cut + " 0.1 s on", gains[tenth] <= cut + 5 + 1.2);
        assertEquals(before, gains[click + RATE / 2 / READ], 0.5);
    }

    /** A move to a louder way with clicks in it, the limiter cutting them
     *  under the raise still held: once the new way is heard, the gain falls
     *  to what it asks, the cut with it - nothing taken under how it came.
     *  Kept whole, the cut stacked on the fall: -5.9 dB, back only after
     *  130 ms (review round 2, 2026-12-15). */
    @Test
    public void takesTheCutDownWithTheGain() {
        Loudness loudness = new Loudness(RATE);
        run(loudness, call(20, 4, -30, -30, 19), null);
        assertTrue("held " + loudness.gainNowDb(), loudness.gainNowDb() > 10);
        loudness.restart();
        // A held voice asking +0.4 dB - a fall to just over 0, not to 0,
        // where the cut is dropped anyway - and a 1 ms click at -9 dBFS every
        // 200 ms: in both ears -6, under the ceiling as it came.
        int n = 3 * RATE;
        short[] next = new short[2 * n];
        double amp = 32768 * Math.pow(10, -21 / 20.0) / Math.sqrt(5 / 2.0);
        for (int i = 0; i < n; i++) {
            double v = 0;
            for (int h = 1; h <= 5; h++) {
                v += amp * Math.sin(2 * Math.PI * 180 * h * i / RATE + h);
            }
            int t = i % (RATE / 5);
            if (t < RATE / 1000) {
                v += 32768 * Math.pow(10, -9 / 20.0) * Math.sin(2 * Math.PI * 1000 * t / RATE);
            }
            short x = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(v)));
            next[2 * i] = x;
            next[2 * i + 1] = x;
        }
        double[] gains = new double[next.length / (2 * READ)];
        run(loudness, next, gains);
        double least = Double.POSITIVE_INFINITY;
        for (double g : gains) {
            least = Math.min(least, g);
        }
        assertTrue("down to " + least + " dB", least > -0.3);
        // Not the fall to 0, which drops the cut whatever it was.
        assertTrue("now " + loudness.gainNowDb(), loudness.gainNowDb() > 0.2);
    }

    /** Never a step in the gain: a raised call moving to a way at -8 dBFS,
     *  in reads of 1024 and of 960 frames, and a raised call with a click
     *  in every second at random places in its reads. Up to round 3 the
     *  gain stepped where a read's first frame needed the limiter: 5.8 dB
     *  between two samples (review round 2, simulated). */
    @Test
    public void neverStepsTheGain() {
        for (int read : new int[] {1024, 960}) {
            short[] pcm = then(call(20, 4, -30, -30, 19), call(10, 4, -8, -8, 20));
            short[] came = pcm.clone();
            Loudness loudness = new Loudness(RATE);
            int at = 20 * RATE;
            for (int f = 0; f + read <= pcm.length / 2; f += read) {
                if (f <= at && at < f + read) {
                    loudness.restart();
                }
                short[] block = java.util.Arrays.copyOfRange(pcm, 2 * f, 2 * (f + read));
                loudness.process(block, read);
                System.arraycopy(block, 0, pcm, 2 * f, 2 * read);
            }
            assertTrue(loudness.limitedShare() > 0);
            double step = largestStep(came, pcm, pcm.length / 2 / read * read);
            assertTrue("reads of " + read + ": a step of " + step + " dB", step <= STEP_MAX_DB);
        }
        short[] clicks = call(30, 4, -30, -30, -80, 42);
        java.util.Random r = new java.util.Random(43);
        for (int s = 5; s < 30; s++) {
            int at = s * RATE + r.nextInt(RATE / 2);
            for (int i = 0; i < RATE / 1000; i++) {
                short v = (short) Math.round(32768 * Math.pow(10, -8 / 20.0) * Math.sin(2 * Math.PI * 2000 * i / RATE));
                clicks[2 * (at + i)] = v;
                clicks[2 * (at + i) + 1] = (short) -v;
            }
        }
        short[] came = clicks.clone();
        Loudness loudness = new Loudness(RATE);
        run(loudness, clicks, null);
        assertTrue(loudness.limitedShare() > 0);
        double step = largestStep(came, clicks, clicks.length / 2 / READ * READ);
        assertTrue("clicks: a step of " + step + " dB", step <= STEP_MAX_DB);
    }

    /** The largest change of gain between two frames out, dB, of the first
     *  [frames]: out over in, DELAY frames before, where in is loud enough
     *  for its rounding not to count (|in| over 3000). */
    private static double largestStep(short[] came, short[] out, int frames) {
        double worst = 0;
        double before = Double.NaN;
        for (int i = DELAY; i < frames; i++) {
            int in = came[2 * (i - DELAY)];
            if (Math.abs(in) < 3000) {
                before = Double.NaN;
                continue;
            }
            double g = out[2 * i] / (double) in;
            if (!Double.isNaN(before)) {
                worst = Math.max(worst, Math.abs(20 * Math.log10(g / before)));
            }
            before = g;
        }
        return worst;
    }

    /** A quiet call whose pauses are digital silence - no room noise on
     *  either side - raised to the target; and the same with your side
     *  silent throughout, as from a microphone Android gives JemRec silent.
     *  The silence left out of the noise, the quietest of its words was
     *  taken for it, and the call barely raised (review round 2,
     *  2026-12-15): its sound never runs a second without a pause. */
    @Test
    public void raisesACallWhosePausesAreSilence() {
        short[] both = call(40, 4, -28, -28, -200, 38);
        Loudness loudness = new Loudness(RATE);
        run(loudness, both, null);
        assertTrue("came at " + loudness.cameLufs() + ", raised by " + loudness.maxGainDb(), loudness.maxGainDb() > 9);
        assertEquals(TARGET, loudness.latelyLufs(), 1);

        short[] theirs = call(40, 4, -28, -28, -200, 39);
        for (int i = 0; i < theirs.length; i += 2) {
            theirs[i] = 0;
        }
        Loudness one = new Loudness(RATE);
        run(one, theirs, null);
        assertTrue("came at " + one.cameLufs() + ", raised by " + one.maxGainDb(), one.maxGainDb() > 9);
        assertEquals(TARGET, one.latelyLufs(), 1);
    }

    /** 40 s of loud noise, then a voice over it: the voice raised so the
     *  present is not over -16 LUFS while the window still holds the noise
     *  (review, 2026-12-15: -14 to -16 for 20 s). */
    @Test
    public void holdsTheVoiceAfterNoiseUnderTheGuard() {
        short[] pcm = then(hiss(40, -46, 22), call(40, 4, -24, -24, -70, 23));
        Loudness loudness = new Loudness(RATE);
        run(loudness, pcm, null);
        assertTrue(loudness.maxGainDb() > 3);
        double most = loudestShortTerm(pcm, 40);
        assertTrue("the present at " + most + " LUFS", most <= SHORT_MAX + 0.5);
    }

    /** One signal, two talkers 13 dB apart - a Pixel's mix: after 30 s of
     *  the quiet one, the loud one is not taken over -16 LUFS by the raise
     *  the window still asks, from 3 s into its talk: the guard's own
     *  measure is 3 s long, and before that the ceiling holds its peaks. */
    @Test
    public void holdsALouderTalkerUnderTheGuard() {
        short[] quiet = call(30, 30, -35, -35, -80, 24);
        short[] loud = call(20, 20, -22, -22, -80, 25);
        short[] pcm = then(quiet, loud);
        for (int i = 0; i + 1 < pcm.length; i += 2) {
            short mix = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, pcm[i] + pcm[i + 1]));
            pcm[i] = mix;
            pcm[i + 1] = mix;
        }
        Loudness loudness = new Loudness(RATE);
        run(loudness, pcm, null);
        assertTrue(loudness.maxGainDb() > 10);
        double most = loudestShortTerm(pcm, 33);
        assertTrue("the louder talker at " + most + " LUFS", most <= SHORT_MAX + 0.5);
    }

    /** No true peak past -2 dBTP - either channel, or the two mixed as both
     *  ears hear them - where it raises, however the gain stands: peaks in
     *  both channels at once, each under it, meet the ceiling in the mix; a
     *  peak that came in over it is brought to it. */
    @Test
    public void holdsEveryTruePeakUnderMinusTwo() {
        short[] pcm = call(30, 4, -30, -30, 8);
        // Every 2 s from 6 s, 50 ms of a tone at -9 dBFS in both channels,
        // in phase: -6 dBFS mixed, past -2 at any raise over 4 dB.
        for (int s = 6; s < 20; s += 2) {
            short[] tone = sine(0.05, -9, 0);
            System.arraycopy(tone, 0, pcm, 2 * s * RATE, tone.length);
        }
        // At 21 s a peak at -0.5 dBFS, over the ceiling as it came.
        short[] over = sine(0.05, -0.5, 0);
        System.arraycopy(over, 0, pcm, 2 * 21 * RATE, over.length);
        Loudness loudness = new Loudness(RATE);
        run(loudness, pcm, null);
        assertTrue(loudness.maxGainDb() > 4);
        double peak = truePeak(tail(pcm, 5), CEILING);
        // The interpolator reads within 0.2 dB of a finer one this low.
        assertTrue("true peak " + MicLevel.db(peak) + " dBTP", peak <= CEILING * Math.pow(10, 0.2 / 20));
        assertTrue(loudness.limitedShare() > 0);
    }

    /** The same after a peak that falls for longer than the look-ahead: one
     *  cycle of a 30 Hz thump in a pause of a raised call, then clicks. The
     *  look-ahead's running minimum, filled before it was emptied, overran
     *  on the thump's 5 ms of rising cuts, and the clicks after it went to
     *  +3.2 dBTP (review round 4, 2026-12-15). */
    @Test
    public void holdsTheCeilingAfterAThump() {
        short[] pcm = call(40, 4, -30, -30, -80, 5);
        int at = 12 * RATE + RATE * 26 / 100;
        double thump = 32768 * Math.pow(10, -10 / 20.0);
        for (int i = 0; i < RATE / 30; i++) {
            short v = (short) Math.round(thump * Math.sin(2 * Math.PI * 30 * i / RATE));
            pcm[2 * (at + i)] += v;
            pcm[2 * (at + i) + 1] += v;
        }
        java.util.Random r = new java.util.Random(77);
        for (double t = 14; t < 39; t += 0.7) {
            int c = (int) (t * RATE) + r.nextInt(RATE / 10);
            double click = 32768 * Math.pow(10, (-14 + 6 * r.nextDouble()) / 20);
            for (int i = 0; i < RATE / 1000; i++) {
                short v = (short) Math.round(click * Math.sin(2 * Math.PI * 2000 * i / RATE));
                pcm[2 * (c + i)] += v;
                pcm[2 * (c + i) + 1] += v;
            }
        }
        Loudness loudness = new Loudness(RATE);
        run(loudness, pcm, null);
        assertTrue(loudness.maxGainDb() > 10);
        double peak = truePeak(java.util.Arrays.copyOfRange(pcm, 2 * 12 * RATE, pcm.length), CEILING);
        assertTrue("true peak " + MicLevel.db(peak) + " dBTP", peak <= CEILING * Math.pow(10, 0.2 / 20));
    }

    /** A loud hello does not hold the gain back: measured over the last 30 s,
     *  a call that opens at -13 LUFS and goes on at -30 is at -18 within a
     *  minute (the P7 ear call opened at -16.6 for 5 s). */
    @Test
    public void followsTheCallNotItsHello() {
        short[] pcm = then(call(5, 5, -10, -10, 15), call(70, 4, -27, -27, 16));
        Loudness loudness = new Loudness(RATE);
        run(loudness, pcm, null);
        assertEquals(TARGET, measured(tail(pcm, 50)), 1);
    }

    /** The meter's window: what is older than it is out. */
    @Test
    public void forgetsWhatIsPastTheWindow() {
        Loudness.Meter m = new Loudness.Meter(RATE, 10);
        short[] pcm = then(sine(20, -20, 0), sine(20, -30, 0));
        short[] block = new short[2 * READ];
        for (int at = 0; at + 2 * READ <= pcm.length; at += 2 * READ) {
            System.arraycopy(pcm, at, block, 0, 2 * READ);
            m.measure(block, READ);
        }
        assertEquals(-30, m.integrated(), 0.1);
        assertEquals(10, m.gatedSeconds(), 0.11);
    }

    /** A move to another way: the gain held until 3 s of it is heard, then
     *  measured from the move alone - a quieter way raised though the
     *  window still holds the louder one. */
    @Test
    public void measuresAgainAfterAMove() {
        short[] loud = call(20, 4, -12, -12, 9);
        short[] quiet = call(20, 4, -30, -30, 10);
        double whole = measured(then(loud, quiet));
        Loudness loudness = new Loudness(RATE);
        run(loudness, loud, null);
        double held = loudness.gainNowDb();
        assertEquals(0, held, 0);
        loudness.restart();
        double[] gains = new double[quiet.length / (2 * READ)];
        run(loudness, quiet, gains);
        // The first 2 s after the move: held where it stood.
        for (int b = 0; b < 2 * RATE / READ; b++) {
            assertEquals("gain after the move", held, gains[b], 0);
        }
        // Measured from the move alone: the quiet way is raised.
        assertTrue("gain " + gains[gains.length - 1], gains[gains.length - 1] > 10);
        // The whole recording as it came is still measured whole.
        assertEquals(whole, loudness.cameLufs(), 0.05);
    }

    /** A move to a louder way: the raise comes down within half a second,
     *  not held for 3 s on the limiter; the last 30 s said as saved. */
    @Test
    public void comesDownAtOnceOnALouderWay() {
        Loudness loudness = new Loudness(RATE);
        run(loudness, call(20, 4, -30, -30, 19), null);
        assertTrue(loudness.gainNowDb() > 10);
        double limitedBefore = loudness.limitedShare() * loudness.frames();
        long framesBefore = loudness.frames();
        loudness.restart();
        short[] loud = call(10, 4, -8, -8, 20);
        double[] gains = new double[loud.length / (2 * READ)];
        run(loudness, loud, gains);
        assertEquals(0, gains[RATE / 2 / READ + 1], 0);
        // The limiter worked through the first block and its release, about
        // half a second; held 3 s, it worked 3 s.
        double limited = (loudness.limitedShare() * loudness.frames() - limitedBefore) / RATE;
        assertTrue("limited " + limited + " s of " + (loudness.frames() - framesBefore) / RATE, limited < 1);
        assertEquals(10, loudness.latelySeconds(), 0.5);
        assertEquals(measured(loud), loudness.latelyLufs(), 0.3);
    }

    /** A raise standing at a move is held through it, not dropped to 0 dB
     *  until the new way is measured. */
    @Test
    public void holdsTheRaiseThroughAMove() {
        Loudness loudness = new Loudness(RATE);
        run(loudness, call(20, 4, -30, -30, 17), null);
        double held = loudness.gainNowDb();
        assertTrue("held " + held, held > 10);
        loudness.restart();
        short[] next = call(10, 4, -30, -30, 18);
        double[] gains = new double[next.length / (2 * READ)];
        run(loudness, next, gains);
        // The limiter may take a little off a peak, no more.
        for (int b = 0; b < 2 * RATE / READ; b++) {
            assertTrue("gain " + gains[b] + " after the move, held " + held, gains[b] >= held - 3);
        }
    }

    /** A peak between the samples, 3 dB over them, is seen: 5 ms bursts of
     *  12 kHz at 45 degrees, its peak at -15.5 dBFS, its samples at -18.5 -
     *  raised 15 dB, the samples stay under -2, the peak would not. Short,
     *  so the short-term guard does not take the raise down for them. */
    @Test
    public void seesAPeakBetweenTheSamples() {
        short[] pcm = call(30, 4, -30, -30, -80, 29);
        for (int s = 10; s < 30; s += 2) {
            for (int i = 0; i < RATE / 200; i++) {
                short v = (short) Math.round(32768 * Math.pow(10, -15.5 / 20)
                        * Math.sin(2 * Math.PI * 12000 * i / RATE + Math.PI / 4));
                pcm[2 * (s * RATE + i)] = v;
                pcm[2 * (s * RATE + i) + 1] = 0;
            }
        }
        Loudness loudness = new Loudness(RATE);
        double[] gains = new double[pcm.length / (2 * READ)];
        run(loudness, pcm, gains);
        assertTrue("raised by " + gains[gains.length - 1], gains[gains.length - 1] > 14);
        double peak = truePeak(tail(pcm, 9), CEILING);
        assertTrue("true peak " + MicLevel.db(peak) + " dBTP", peak <= CEILING * Math.pow(10, 0.2 / 20));
    }

    /** The same where the move lands on half a second of room noise, at
     *  -60 dBFS: held too, not dropped to 0 dB until 3 s of the new way are
     *  in (review, 2026-12-15: 0 dB from 0.5 to 3.3 s, back only at 6.1). */
    @Test
    public void holdsTheRaiseThroughAMoveInAPause() {
        Loudness loudness = new Loudness(RATE);
        run(loudness, call(20, 4, -30, -30, -80, 26), null);
        double held = loudness.gainNowDb();
        assertTrue("held " + held, held > 10);
        loudness.restart();
        short[] next = then(hiss(0.5, -60, 27), call(10, 4, -30, -30, -80, 28));
        double[] gains = new double[next.length / (2 * READ)];
        run(loudness, next, gains);
        for (int b = 0; b < 5 * RATE / READ; b++) {
            assertTrue("gain " + gains[b] + " after the move, held " + held, gains[b] >= held - 3);
        }
    }
}
