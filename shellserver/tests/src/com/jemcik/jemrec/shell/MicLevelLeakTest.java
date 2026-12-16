package com.jemcik.jemrec.shell;

import static com.jemcik.jemrec.shell.MicLevelTest.noise;
import static com.jemcik.jemrec.shell.MicLevelTest.pcm;
import static com.jemcik.jemrec.shell.MicLevelTest.stereo;
import static com.jemcik.jemrec.shell.MicLevelTest.voice;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Their voice coming back into your microphone, as on the loudspeaker, brought
 * down while they talk, and you heard over it raised (MicLevel.level), against
 * the plan's table (tmp/issue-198-gate/PLAN.md): the leak 10 dB or more under
 * their side in the file, never raised; you over them kept; where the leak is
 * louder than you, your words over theirs brought down with it (the stated
 * cost); a headset, with no leak, nothing brought down.
 *
 * A call here is turns of 2 s, yours first, after 6 s of you alone: their copy
 * MicLevelTest's speech-like voice, zeros between their words; yours a voice
 * of its own rhythm; the leak that copy late by [lag], at [couplingDb] under
 * it, over noise at -75 dBFS.
 */
public class MicLevelLeakTest {

    private static final int RATE = 48_000;
    private static final int BLOCK = 960;
    private static final double LEAK_UNDER = 10;

    /** One call: [mine] and [theirs] as read, [leak] the part of [mine]
     *  that is their voice, [you] the part that is yours. */
    private static final class Call {
        final short[] mine;
        final short[] theirs;
        final double[] leak;
        final double[] you;

        Call(short[] mine, short[] theirs, double[] leak, double[] you) {
            this.mine = mine;
            this.theirs = theirs;
            this.leak = leak;
            this.you = you;
        }
    }

    /** Whether second [t] of a call is in their turn: 6 s of you alone, then
     *  turns of 2 s, yours first. */
    private static boolean theirTurn(double t) {
        return t >= 6 && ((int) ((t - 6) / 2)) % 2 == 1;
    }

    /**
     * [seconds] of a call: your voice at [youDbfs] in your turns, and in
     * their turns from [overFrom] to [overTo] s; theirs at -20 in their
     * turns, back in your microphone [lagMs] late (negative: their copy is
     * read that much after it comes, and waits) at [couplingDb] under it.
     */
    private static Call call(double seconds, double youDbfs, double couplingDb, int lagMs,
            double overFrom, double overTo, long seed) {
        return call(seconds, youDbfs, -20, couplingDb, lagMs, overFrom, overTo, seed);
    }

    /** The same, theirs at [themDbfs]. */
    private static Call call(double seconds, double youDbfs, double themDbfs, double couplingDb, int lagMs,
            double overFrom, double overTo, long seed) {
        int n = (int) (seconds * RATE);
        double[] them = voice(seconds, themDbfs, -200, seed);
        double[] you = yourVoice(seconds, youDbfs, seed + 1);
        double[] room = noise(n, -75, seed + 2);
        for (int i = 0; i < n; i++) {
            double t = i / (double) RATE;
            if (theirTurn(t)) {
                if (t < overFrom || t >= overTo) {
                    you[i] = 0;
                }
            } else {
                them[i] = 0;
            }
        }
        int lag = lagMs * RATE / 1000;
        double[] leak = new double[n];
        double k = Math.pow(10, couplingDb / 20);
        for (int i = 0; i < n; i++) {
            int j = i - lag;
            if (j >= 0 && j < n) {
                leak[i] = them[j] * k;
            }
        }
        double[] mine = new double[n];
        for (int i = 0; i < n; i++) {
            mine[i] = room[i] + leak[i] + you[i];
        }
        return new Call(pcm(mine), stereo(pcm(them)), leak, you);
    }

    /**
     * Your voice: MicLevelTest's, at 140 Hz, in bursts of 150 to 400 ms with
     * gaps of 80 to 250 ms, drawn by [seed]: a rhythm of its own. Theirs
     * keeps its own 0.4 s beat, as two people's words do not keep in step.
     */
    private static double[] yourVoice(double seconds, double dbfs, long seed) {
        int n = (int) (seconds * RATE);
        double[] x = new double[n];
        java.util.Random r = new java.util.Random(seed);
        double peak = MicLevelTest.amplitude(dbfs) / Math.sqrt(5 / 2.0);
        int fade = RATE / 50;
        int at = r.nextInt(RATE / 4);
        while (at < n) {
            int burst = RATE * (150 + r.nextInt(251)) / 1000;
            for (int t = 0; t < burst && at + t < n; t++) {
                double env = Math.min(1, Math.min(t, burst - 1 - t) / (double) fade);
                double v = 0;
                for (int h = 1; h <= 5; h++) {
                    v += Math.sin(2 * Math.PI * 140 * h * (at + t) / RATE + h);
                }
                x[at + t] = env * peak * v;
            }
            at += burst + RATE * (80 + r.nextInt(171)) / 1000;
        }
        return x;
    }

    /** [c] through [level] as Voip.Capture reads it: your block levelled,
     *  then their block balanced, in place; the gain after each block into
     *  [gains]. [lagMs] negative: what of their side waits is passed on. */
    private static void run(MicLevel level, Call c, double[] gains, int lagMs) {
        run(level, c, gains, lagMs, -1);
    }

    /** The same, the call's volume moved before block [volumeAt]. */
    private static void run(MicLevel level, Call c, double[] gains, int lagMs, int volumeAt) {
        run(level, c, gains, lagMs, volumeAt, level::volumeChanged, new double[gains.length]);
    }

    /** The same, [move] before block [moveAt]; the coupling after each block
     *  into [couplings]. */
    private static void run(MicLevel level, Call c, double[] gains, int lagMs, int moveAt, Runnable move,
            double[] couplings) {
        short[] block = new short[BLOCK];
        short[] other = new short[2 * BLOCK];
        short[] copy = c.theirs.clone();
        int waits = lagMs < 0 ? -lagMs * RATE / 1000 : 0;
        for (int b = 0; (b + 1) * BLOCK <= c.mine.length; b++) {
            if (b == moveAt) {
                move.run();
            }
            System.arraycopy(c.mine, b * BLOCK, block, 0, BLOCK);
            System.arraycopy(c.theirs, 2 * b * BLOCK, other, 0, 2 * BLOCK);
            double ahead = waits == 0 ? -120
                    : MicLevel.loudest(copy, 2 * (b + 1) * BLOCK,
                            Math.min(2 * waits, copy.length - 2 * (b + 1) * BLOCK), 2 * BLOCK);
            level.level(block, other, BLOCK, ahead);
            level.balance(other, BLOCK);
            System.arraycopy(block, 0, c.mine, b * BLOCK, BLOCK);
            System.arraycopy(other, 0, c.theirs, 2 * b * BLOCK, 2 * BLOCK);
            gains[b] = level.gainDb();
            couplings[b] = level.couplingDb();
        }
    }

    /** Block [b]'s power of [x], one channel of [channels]. */
    private static double power(short[] x, int channels, int b) {
        double sum = 0;
        for (int i = b * BLOCK; i < (b + 1) * BLOCK; i++) {
            double v = x[channels * i];
            sum += v * v;
        }
        return sum / BLOCK;
    }

    private static double power(double[] x, int b) {
        double sum = 0;
        for (int i = b * BLOCK; i < (b + 1) * BLOCK; i++) {
            sum += x[i] * x[i];
        }
        return sum / BLOCK;
    }

    /** Their voice in your side of the file against their side, dB, over
     *  their turns from second [from] on, where you are quiet. */
    private static double leakAgainstTheirs(Call c, double from) {
        double mic = 0;
        double theirs = 0;
        for (int b = (int) (from * RATE / BLOCK); (b + 1) * BLOCK <= c.mine.length; b++) {
            if (theirTurn(b * BLOCK / (double) RATE) && power(c.you, b) == 0) {
                mic += power(c.mine, 1, b);
                theirs += power(c.theirs, 2, b);
            }
        }
        return 10 * Math.log10(mic / theirs);
    }

    /** Leaks at 0, 6 and 12 dB under their copy, 20, 80 and 140 ms late,
     *  and read before their copy (40 and 140 ms waiting, the most the
     *  follow check looks either way): with you quiet, never raised,
     *  and 10 dB or more under their side in the file once learnt. Shown to
     *  follow their copy after 4 s of their talk: here at 20.1 s, at 17.3
     *  and 16.0 s where their copy waits 40 and 140 ms; measured from 24 s. */
    @Test
    public void theirVoiceInYourMicrophoneIsBroughtDownAndNeverRaised() {
        long seed = 1;
        for (double coupling : new double[] {0, -6, -12}) {
            for (int lag : new int[] {20, 80, -40, 140, -140}) {
                Call c = call(40, -32, coupling, lag, 0, 0, seed++);
                double[] in = new double[c.mine.length / BLOCK];
                for (int b = 0; b < in.length; b++) {
                    in[b] = power(c.leak, b);
                }
                MicLevel level = new MicLevel(RATE);
                double[] gains = new double[in.length];
                run(level, c, gains, lag);
                String at = "coupling " + coupling + ", lag " + lag;
                for (int b = 0; b < gains.length; b++) {
                    // Their voice in the block; the copy's -200 dBFS noise
                    // between their words is none.
                    if (MicLevel.db(Math.sqrt(in[b])) > -90 && power(c.you, b) == 0) {
                        assertTrue(at + ", block " + b + " raised " + gains[b], gains[b] <= 0);
                    }
                }
                double against = leakAgainstTheirs(c, 24);
                assertTrue(at + ": " + against + " dB", against <= -LEAK_UNDER);
                assertTrue(at, level.maxDuckDb() > 0);
            }
        }
    }

    @Test
    public void youOverThemAreRaised() {
        // Their voice back 22 dB under their copy, at -42; yours at -32,
        // over it by 10 dB: talking over them through their turn from 16 to
        // 18 s, raised as when they are quiet. 1.18 held it at 0 dB.
        for (long seed : new long[] {30, 50, 51, 52}) {
            Call c = call(30, -32, -22, 20, 16, 18, seed);
            MicLevel level = new MicLevel(RATE);
            double[] gains = new double[c.mine.length / BLOCK];
            run(level, c, gains, 20);
            double alone = gains[(int) (15.9 * RATE / BLOCK)];
            assertTrue("alone " + alone, alone > 3);
            int raised = 0;
            int words = 0;
            for (int b = (int) (16.1 * RATE / BLOCK); b < (int) (17.9 * RATE / BLOCK); b++) {
                // Inside your words: from their third block (the first,
                // fading in, may be under the bar), to the one before the
                // last, fading out. Your words begun in their pauses come up
                // over 0.2 s, as after their turn.
                if (word(c.you, b)) {
                    words++;
                    if (gains[b] >= alone - 1) {
                        raised++;
                    }
                }
            }
            assertTrue("seed " + seed + ": " + raised + " of " + words, raised >= words * 9 / 10);
            // Heard over them, for the report: not all of it, as once heard
            // over their pauses' echo, you are taken as they are quiet
            // until they talk again (0.48 s of 0.66, seed 51).
            assertTrue("seed " + seed + ": " + level.overSeconds() + " s", level.overSeconds() > 0.3);
        }
    }

    /** Block [b] inside a word of [you]: it and the two before and one
     *  after over -40 dBFS. */
    private static boolean word(double[] you, int b) {
        for (int k = b - 2; k <= b + 1; k++) {
            if (MicLevel.db(Math.sqrt(power(you, k))) <= -40) {
                return false;
            }
        }
        return true;
    }

    @Test
    public void aKnockWhileTheyTalkIsNotTakenForYou() {
        // Their voice back 12 dB under their copy; at 17 s, in their turn,
        // a knock in your room: one block of noise at -16 dBFS, over their
        // voice in your microphone by far more than 9 dB, so taken for you:
        // but the raise is never more than 3 dB over what your last half
        // second asks, and that is none for a sound at -16.
        Call c = call(30, -32, -12, 20, 0, 0, 38);
        int knock = 17 * RATE / BLOCK;
        double[] bang = noise(BLOCK, -16, 39);
        for (int i = 0; i < BLOCK; i++) {
            c.mine[knock * BLOCK + i] = (short) Math.max(Short.MIN_VALUE,
                    Math.min(Short.MAX_VALUE, Math.round(c.mine[knock * BLOCK + i] + bang[i])));
        }
        MicLevel level = new MicLevel(RATE);
        double[] gains = new double[c.mine.length / BLOCK];
        run(level, c, gains, 20);
        assertTrue("the knock's block " + gains[knock], gains[knock] <= 0);
        assertTrue("the block after " + gains[knock + 1], gains[knock + 1] <= 0);
    }

    @Test
    public void aRingingToneTeachesNoCoupling() {
        // An outgoing call on the speaker: 20 s of a ringing tone in their
        // copy at -20 dBFS, 1 s on and 3 s off, back in your microphone 24
        // dB under it; then the call, their voice back 8 dB under its copy.
        // Learnt from the tone, their voice after the answer stood 16 dB
        // over the learnt leak: taken for you over them, and raised (review,
        // simulated with recorded speech: up to +7.9 dB, 2026-12-14). A tone
        // teaches nothing: never raised. Europe's 425 Hz, held at one level,
        // is a sound held too (HELD_DB); North America's 440 and 480 Hz beat
        // 40 times a second, its 20 ms blocks rising and falling 1.9 dB, none
        // held, and only its spread tells it: learnt from, it raised their
        // voice by 7.7 dB (2026-12-14). And quiet, at -40 dBFS, as the
        // POCO's quiet calling tone (issue #198): its samples' rounding read
        // a tone as no tone (Shape), and their voice was raised by up to
        // 7.7 dB (review, 2026-12-14).
        for (double dbfs : new double[] {-20, -40}) {
            for (double[] hz : new double[][] {{425}, {440, 480}, {350, 440}}) {
                ringingTone(hz, dbfs);
            }
        }
    }

    private static void ringingTone(double[] hz, double dbfs) {
        int ring = 20 * RATE;
        double[] tone = MicLevelTest.sines(ring, hz, dbfs);
        for (int i = 0; i < ring; i++) {
            if (i % (4 * RATE) >= RATE) {
                tone[i] = 0;
            }
        }
        Call c = call(40, -32, -8, 20, 0, 0, 38);
        double[] lead = MicLevelTest.noise(ring, -75, 39);
        int lag = 20 * RATE / 1000;
        double k = Math.pow(10, -24 / 20.0);
        for (int i = lag; i < ring; i++) {
            lead[i] += tone[i - lag] * k;
        }
        double[] leak = new double[ring + c.leak.length];
        System.arraycopy(c.leak, 0, leak, ring, c.leak.length);
        double[] you = new double[ring + c.you.length];
        System.arraycopy(c.you, 0, you, ring, c.you.length);
        short[] mine = new short[ring + c.mine.length];
        System.arraycopy(pcm(lead), 0, mine, 0, ring);
        System.arraycopy(c.mine, 0, mine, ring, c.mine.length);
        short[] theirs = new short[2 * (ring + c.mine.length)];
        System.arraycopy(stereo(pcm(tone)), 0, theirs, 0, 2 * ring);
        System.arraycopy(c.theirs, 0, theirs, 2 * ring, c.theirs.length);
        Call whole = new Call(mine, theirs, leak, you);
        MicLevel level = new MicLevel(RATE);
        double[] gains = new double[mine.length / BLOCK];
        run(level, whole, gains, 20);
        double most = 0;
        for (int b = ring / BLOCK; b < gains.length; b++) {
            if (MicLevel.db(Math.sqrt(power(leak, b))) > -90 && power(you, b) == 0) {
                most = Math.max(most, gains[b]);
            }
        }
        assertEquals(hz[0] + " Hz at " + dbfs + ": raised", 0, most, 0);
        assertTrue(hz[0] + " Hz at " + dbfs + ": brought down " + level.maxDuckDb(), level.maxDuckDb() > 5);
    }

    @Test
    public void theirVoiceComingBackLateIsNeverRaised() {
        // Their voice back 100 to 240 ms after their copy, a slower phone's
        // speaker; their words 250 ms long, 150 ms apart. Learnt over every
        // block of their talk, the coupling counted each word's first blocks,
        // where the echo has not come yet: from 120 ms on more than half of
        // them, the coupling learnt 50 dB low, and their voice taken for you
        // over them, raised by up to 8 dB (2026-12-14). Learnt at each
        // delay: never raised. Up to 300 ms: the hold after their words
        // waits for their voice at the learnt delay, and the end of their
        // words is weighed against their copy as it was then; ended at
        // 0.1 s by a quiet that came before it, at 280 ms their voice was
        // raised by up to 4.6 dB as it came. The stated limit: their first
        // turn, before the delay is learnt, from 280 ms late, raised by up to
        // 2 dB for 60 ms as each of their words ends, its echo too, which
        // comes that much after the turn (2026-12-14).
        for (int lag : new int[] {100, 140, 180, 240, 260, 280, 300}) {
            for (double coupling : new double[] {0, -6}) {
                Call c = call(30, -32, coupling, lag, 0, 0, 80 + lag);
                MicLevel level = new MicLevel(RATE);
                double[] gains = new double[c.mine.length / BLOCK];
                run(level, c, gains, lag);
                for (int b = 0; b < gains.length; b++) {
                    if (MicLevel.db(Math.sqrt(power(c.leak, b))) > -90 && power(c.you, b) == 0) {
                        double most = lag > 260 && b * BLOCK < 10 * RATE + lag * RATE / 1000 ? 2.5 : 0;
                        assertTrue("lag " + lag + ", coupling " + coupling + ", block " + b + " raised " + gains[b],
                                gains[b] <= most);
                    }
                }
            }
        }
    }

    @Test
    public void theirSoftSyllablesTeachNoLowerCoupling() {
        // You alone for 6 s, then their voice throughout: a syllable for 100
        // or 150 ms, then 15 or 18 dB softer for 300 or 250 ms, each pair
        // within 3 dB of one level; back 6 dB under its copy, 0 to 300 ms
        // late, or with their copy read 40 to 200 ms after it. Read against
        // their copy's loudest of the last 150 ms - the loud syllable - each
        // soft one's echo read 7 to 23 dB low, and their level, its loud
        // blocks capped near the soft ones' median (LEVEL_OUTLIER_DB), let
        // the soft ones teach: the coupling learnt 9 to 16 dB low, and their
        // voice taken for you over them, raised by up to 7.6 dB, 1.5 to 4.5
        // dB under their own side; with their copy read 100 to 200 ms after
        // it, every block read against the loudest of what waits, up to 18
        // dB low (2026-12-14). Taught only where their copy is within
        // NEAR_COPY_DB of the loudest it is read against, and ahead of their
        // copy too (AHEAD_BLOCKS): never raised, brought down where it
        // follows, from 140 ms ahead to 140 ms late, and its delay learnt
        // within a block.
        int[][] shapes = {{100, 300, 18}, {150, 250, 15}};
        for (int[] shape : shapes) {
            for (int lag : new int[] {-200, -140, -100, -40, 0, 20, 60, 140, 200, 300}) {
                int n = 40 * RATE;
                int you0 = 6 * RATE;
                double[] you = yourVoice(6, -32, 97);
                you = java.util.Arrays.copyOf(you, n);
                double[] them = new double[n];
                double peak = MicLevelTest.amplitude(-20) / Math.sqrt(5 / 2.0);
                double soft = Math.pow(10, -shape[2] / 20.0);
                int loud = shape[0] * RATE / 1000;
                int period = (shape[0] + shape[1]) * RATE / 1000;
                int fade = RATE / 100;
                java.util.Random r = new java.util.Random(7);
                double wobble = 1;
                for (int i = you0; i < n; i++) {
                    int t = (i - you0) % period;
                    if (t == 0) {
                        wobble = Math.pow(10, (r.nextDouble() * 6 - 3) / 20);
                    }
                    double env = wobble * (t < loud ? Math.min(1, Math.min(t, loud - 1 - t) / (double) fade) : soft);
                    double v = 0;
                    for (int h = 1; h <= 5; h++) {
                        v += Math.sin(2 * Math.PI * 180 * h * i / RATE + h);
                    }
                    them[i] = env * peak * v;
                }
                int late = lag * RATE / 1000;
                double k = Math.pow(10, -6 / 20.0);
                double[] leak = new double[n];
                double[] mine = noise(n, -75, 98);
                for (int i = 0; i < n; i++) {
                    leak[i] = i >= late && i - late < n ? them[i - late] * k : 0;
                    mine[i] += leak[i] + you[i];
                }
                Call c = new Call(pcm(mine), stereo(pcm(them)), leak, you);
                MicLevel level = new MicLevel(RATE);
                double[] gains = new double[n / BLOCK];
                run(level, c, gains, lag);
                String at = java.util.Arrays.toString(shape) + ", lag " + lag;
                // Your raise before their voice comes into your microphone.
                int before = Math.min(you0, you0 + late) / BLOCK - 1;
                assertTrue(at + ": raised before " + gains[before], gains[before] > 5);
                for (int b = you0 / BLOCK; b < gains.length; b++) {
                    if (MicLevel.db(Math.sqrt(power(leak, b))) > -90) {
                        assertTrue(at + ", block " + b + " raised " + gains[b], gains[b] <= 0);
                    }
                }
                double mic = 0;
                double theirs = 0;
                for (int b = 20 * RATE / BLOCK; b < gains.length; b++) {
                    mic += power(c.mine, 1, b);
                    theirs += power(c.theirs, 2, b);
                }
                double against = 10 * Math.log10(mic / theirs);
                assertTrue(at + ": " + against + " dB", Math.abs(lag) > 140 || against <= -LEAK_UNDER);
                assertEquals(at + ": delay", lag / 20.0, level.echoDelayBlocks(), 1);
                // Not learnt low: -6.6 at worst (2026-12-14).
                assertTrue(at + ": coupling " + level.couplingDb(), level.couplingDb() >= -7);
            }
        }
    }

    @Test
    public void theirVoiceSteppingDownIsMeasuredAgainstTheirLoudest() {
        // You alone for 6 s, then their voice for 24: a second at -20, then
        // 0.2 s 16 dB softer, over and over, back in your microphone 180 ms
        // late. As their copy steps down, the echo of the loud second still
        // comes for 180 ms: under their copy's loudest of the last 150 ms,
        // falling 60 dB a second after. Against their copy falling from each
        // block's own level, its last blocks were taken for you over them
        // and raised 4 dB (2026-12-14).
        int n = 30 * RATE;
        int lag = 180 * RATE / 1000;
        double[] you = yourVoice(30, -32, 95);
        double[] them = MicLevelTest.sines(n, new double[] {200, 400, 600, 800, 1000}, -20);
        double soft = Math.pow(10, -16 / 20.0);
        for (int i = 0; i < n; i++) {
            if (i < 6 * RATE) {
                them[i] = 0;
            } else {
                you[i] = 0;
                if ((i - 6 * RATE) % (RATE * 6 / 5) >= RATE) {
                    them[i] *= soft;
                }
            }
        }
        double[] leak = new double[n];
        double[] mine = noise(n, -75, 96);
        double k = Math.pow(10, -6 / 20.0);
        for (int i = 0; i < n; i++) {
            leak[i] = i >= lag ? them[i - lag] * k : 0;
            mine[i] += leak[i] + you[i];
        }
        Call c = new Call(pcm(mine), stereo(pcm(them)), leak, you);
        MicLevel level = new MicLevel(RATE);
        double[] gains = new double[n / BLOCK];
        run(level, c, gains, 180);
        assertTrue("your voice raised " + gains[6 * RATE / BLOCK - 1], gains[6 * RATE / BLOCK - 1] > 3);
        for (int b = 6 * RATE / BLOCK; b < gains.length; b++) {
            assertTrue("block " + b + " raised " + gains[b], gains[b] <= 0);
        }
    }

    @Test
    public void atTheEarYourRaiseHoldsThroughTheirTalk() {
        // Their voice back 35 dB under their copy, at -55, the ear's or a
        // headset's; yours at -32 talking over them from 16 to 18 s. Your
        // gain is the one you have alone, through their words and your own:
        // raised only on your words over theirs, it went up and down with
        // them, 8.4 to 9.5 times a second (review, recorded speech,
        // 2026-12-14). Their voice stays well under their side.
        for (long seed : new long[] {30, 50, 51, 52}) {
            Call c = call(30, -32, -35, 20, 16, 18, seed);
            MicLevel level = new MicLevel(RATE);
            double[] gains = new double[c.mine.length / BLOCK];
            run(level, c, gains, 20);
            double alone = gains[(int) (15.9 * RATE / BLOCK)];
            assertTrue("alone " + alone, alone > 5);
            for (int b = (int) (16.1 * RATE / BLOCK); b < (int) (17.9 * RATE / BLOCK); b++) {
                assertEquals("seed " + seed + ", block " + b, alone, gains[b], 1);
            }
            double against = leakAgainstTheirs(c, 20);
            assertTrue("seed " + seed + ": " + against + " dB", against <= -LEAK_UNDER - 4);
        }
    }

    @Test
    public void yourRaiseIsKeptWhileTheyTalkOnlyAsFarAsTheirVoiceStaysUnder() {
        // Your voice at -40 asks for 15 dB; theirs back 24 dB under their
        // copy, 20 and 80 ms late. Kept whole while they talk, it would put
        // their voice 9 dB under their side; kept to what leaves it 14 dB
        // under, with their side brought down a little, it is 13.4 under
        // (2026-12-14), and the rest of your raise comes back as they stop.
        for (long seed : new long[] {60, 61, 62}) {
            for (int lag : new int[] {20, 80}) {
                Call c = call(40, -40, -24, lag, 0, 0, seed);
                MicLevel level = new MicLevel(RATE);
                double[] gains = new double[c.mine.length / BLOCK];
                run(level, c, gains, lag);
                String at = "seed " + seed + ", lag " + lag;
                double against = leakAgainstTheirs(c, 24);
                assertEquals(at, -13.4, against, 1);
                double most = 0;
                for (int b = 24 * RATE / BLOCK; b < gains.length; b++) {
                    if (theirTurn(b * BLOCK / (double) RATE) && power(c.you, b) == 0
                            && MicLevel.db(Math.sqrt(power(c.leak, b))) > -90) {
                        most = Math.max(most, gains[b]);
                    }
                }
                assertTrue(at + ": kept " + most, most > 5 && most < gains[gains.length - 1] - 3);
            }
        }
    }

    @Test
    public void aRingBeforeTheAnswerLeavesTheirDuckAsItWas() {
        // 10 or 30 s of a 425 Hz ring, 1 s on and 3 off, back in your
        // microphone 24 dB under their copy; then their voice from the
        // answer, back 8 dB under. A tone says nothing of their voice: its
        // blocks are not counted in the check that their voice follows their
        // copy. Counted, the ring moved the duck: here to 1.9 s after the
        // answer, judged on the tone with under 2 s of their voice, where
        // your voice through theirs is not yet told from it; with recorded
        // voices, the other way, to 8.3 to 9.7 s from 4.4 (review,
        // 2026-12-14). Nor a sound held at one level: the melodic ring of
        // aMelodicRingBeforeTheAnswerTeachesNothing, no tone, counted, moved
        // it to 1.1 and 1.6 s after the answer; not counted, to 5.3 and 5.8
        // s, from 6.1 with no ring, its notes' changes still counted
        // (2026-12-14).
        double[] first = new double[5];
        int[] rings = {0, 10, 30, 10, 30};
        for (int r = 0; r < rings.length; r++) {
            int ring = rings[r] * RATE;
            int n = ring + 30 * RATE;
            double[] them = new double[n];
            double amp = MicLevelTest.amplitude(-20) * Math.sqrt(2);
            double[] notes = {440, 554.4, 659.3, 880};
            for (int i = 0; i < ring; i++) {
                double t = i / (double) RATE;
                if (r < 3 && (long) i * 1000 / RATE % 4000 < 1000) {
                    them[i] = amp * Math.sin(2 * Math.PI * 425 * i / RATE);
                } else if (r >= 3 && t % 5 < 2) {
                    double f = notes[(int) (t / 0.25) % 4];
                    for (int h = 1; h <= 5; h++) {
                        them[i] += amp / 1.2 * Math.sin(2 * Math.PI * f * h * t) / h;
                    }
                }
            }
            System.arraycopy(voice(30, -20, -200, 38), 0, them, ring, 30 * RATE);
            int lag = 20 * RATE / 1000;
            double[] mine = noise(n, -75, 39);
            double[] leak = new double[n];
            for (int i = lag; i < n; i++) {
                leak[i] = them[i - lag] * Math.pow(10, (i - lag < ring ? -24 : -8) / 20.0);
                mine[i] += leak[i];
            }
            Call c = new Call(pcm(mine), stereo(pcm(them)), leak, new double[n]);
            MicLevel level = new MicLevel(RATE);
            double[] gains = new double[n / BLOCK];
            run(level, c, gains, 20);
            first[r] = -1;
            for (int b = ring / BLOCK; b < gains.length; b++) {
                if (gains[b] < -1) {
                    first[r] = (b - ring / BLOCK) * BLOCK / (double) RATE;
                    break;
                }
            }
        }
        assertTrue("with no ring " + first[0], first[0] > 4 && first[0] < 8);
        assertEquals("a 10 s ring", first[0], first[1], 0);
        assertEquals("a 30 s ring", first[0], first[2], 0);
        assertEquals("a 10 s melodic ring", first[0], first[3], 1);
        assertEquals("a 30 s melodic ring", first[0], first[4], 1);
    }

    @Test
    public void aMelodicRingBeforeTheAnswerTeachesNothing() {
        // Your voice alone at -40 for 6 s, raised by 15 dB; then 10 s of a
        // ring of four notes, 2 s on and 3 off (made up: no messenger's
        // ringback was measured), back in
        // your microphone 24 or 30 dB under their copy; then their voice from
        // the answer, back 8 dB under. Each note held at one level taught
        // that their voice comes back 24 or 30 dB under, at every delay, and
        // their voice after the answer, 16 to 22 dB louder than that, was
        // taken for you over them: raised by up to 11.7 dB for 3.3 s, to 18
        // dB over their own side (2026-12-14). Held, it teaches nothing. And
        // a ring's notes as a phone plays them: each dying away from its
        // start (3 or 48 dB a second), or each at its own level, 0.25 or 1
        // dB apart. Held flat alone, those taught it again: up to 109 blocks
        // raised (review, 2026-12-14). And each note rising over 20 or 40
        // ms, and a ring of 60 s: judged as each block came, a held run's
        // first four blocks taught, in every burst, and their voice was
        // raised in 11 to 40 blocks by up to 11.7 dB (code review,
        // 2026-12-14). And a ring of 60 s of notes rising over 40 ms: with a
        // hangover of 4 blocks, not 6, it raised their voice by 11.7 dB.
        double[][] kinds = {{0, 0}, {1, 3}, {1, 48}, {2, 0.25}, {2, 1}, {3, 0.02}, {3, 0.04}};
        for (double[] kind : kinds) {
            for (double ringDb : new double[] {-24, -30}) {
                melodicRing(kind, ringDb, 10);
            }
        }
        melodicRing(new double[] {0, 0}, -24, 60);
        melodicRing(new double[] {3, 0.04}, -24, 60);
    }

    /** [kind] {0, 0}: notes held flat; {1, dB a second}: each dying away
     *  from its start; {2, dB}: notes at 0, -2, -1 and -3 times that; {3,
     *  seconds}: each rising over that from its start. [ringS] seconds of
     *  ring. */
    private static void melodicRing(double[] kind, double ringDb, int ringS) {
        int you = 6 * RATE;
        int ring = ringS * RATE;
        int n = you + ring + 20 * RATE;
        double[] them = new double[n];
        double amp = MicLevelTest.amplitude(-20) * Math.sqrt(2) / 1.2;
        double[] notes = {440, 554.4, 659.3, 880};
        for (int i = you; i < you + ring; i++) {
            double t = (i - you) / (double) RATE;
            if (t % 5 < 2) {
                int note = (int) (t / 0.25) % 4;
                double f = notes[note];
                double e = kind[0] == 1 ? Math.pow(10, -kind[1] * (t % 0.25) / 20)
                        : kind[0] == 2 ? Math.pow(10, new double[] {0, -2, -1, -3}[note] * kind[1] / 20)
                        : kind[0] == 3 ? Math.min(1, (t % 0.25) / kind[1]) : 1;
                for (int h = 1; h <= 5; h++) {
                    them[i] += e * amp * Math.sin(2 * Math.PI * f * h * t) / h;
                }
            }
        }
        System.arraycopy(voice(20, -20, -200, 38), 0, them, you + ring, 20 * RATE);
        double[] mine = noise(n, -75, 39);
        double[] yours = new double[n];
        System.arraycopy(voice(6, -40, -200, 40), 0, yours, 0, you);
        int lag = 20 * RATE / 1000;
        double[] leak = new double[n];
        for (int i = 0; i < n; i++) {
            mine[i] += yours[i];
            if (i >= lag) {
                leak[i] = them[i - lag] * Math.pow(10, (i - lag < you + ring ? ringDb : -8) / 20.0);
                mine[i] += leak[i];
            }
        }
        Call c = new Call(pcm(mine), stereo(pcm(them)), leak, yours);
        MicLevel level = new MicLevel(RATE);
        double[] gains = new double[n / BLOCK];
        run(level, c, gains, 20);
        String name = java.util.Arrays.toString(kind) + ", " + ringDb + ", " + ringS + " s";
        assertTrue(name + ": raised before " + gains[you / BLOCK - 1], gains[you / BLOCK - 1] > 10);
        for (int b = (you + ring) / BLOCK; b < gains.length; b++) {
            if (MicLevel.db(Math.sqrt(power(leak, b))) > -90) {
                assertTrue(name + ": block " + b + " raised " + gains[b], gains[b] <= 0.5);
            }
        }
    }

    @Test
    public void afterYourMicrophoneIsMutedTheirVoiceIsNotRaised() {
        // On speaker, their voice back 10 dB under their copy; your
        // microphone muted from 6 to 14 s, zeros, as Android gives a muted
        // call. No sound is no measure of your noise or of their voice in
        // your microphone: after it, their voice is never raised.
        Call c = call(30, -32, -10, 20, 0, 0, 70);
        for (int i = 6 * RATE; i < 14 * RATE; i++) {
            c.mine[i] = 0;
        }
        MicLevel level = new MicLevel(RATE);
        double[] gains = new double[c.mine.length / BLOCK];
        run(level, c, gains, 20);
        assertTrue("raised before " + gains[6 * RATE / BLOCK - 1], gains[6 * RATE / BLOCK - 1] > 5);
        for (int b = 14 * RATE / BLOCK; b < gains.length; b++) {
            if (MicLevel.db(Math.sqrt(power(c.leak, b))) > -90 && power(c.you, b) == 0) {
                assertTrue("block " + b + " raised " + gains[b], gains[b] <= 0);
            }
        }
    }

    @Test
    public void aRumbleWhileTheyTalkIsNotTakenForYou() {
        // On speaker, their voice back 10 dB under their copy; half a second
        // of a 60 Hz rumble at -24 and at -18 dBFS in their turn, a car or a
        // fan, over their voice in your microphone. Not your speech: not
        // taken for you over them, and not raised.
        for (double rumble : new double[] {-24, -18}) {
            Call c = call(30, -32, -10, 20, 0, 0, 71);
            double[] hum = MicLevelTest.sines(RATE / 2, new double[] {60}, rumble);
            int at = 33 * RATE / 2;
            for (int i = 0; i < hum.length; i++) {
                c.mine[at + i] = (short) Math.max(Short.MIN_VALUE,
                        Math.min(Short.MAX_VALUE, Math.round(c.mine[at + i] + hum[i])));
            }
            MicLevel level = new MicLevel(RATE);
            double[] gains = new double[c.mine.length / BLOCK];
            run(level, c, gains, 20);
            for (int b = at / BLOCK; b < (at + hum.length) / BLOCK; b++) {
                assertTrue("rumble " + rumble + ", block " + b + " raised " + gains[b], gains[b] <= 0);
            }
            assertEquals("rumble " + rumble, 0, level.overSeconds(), 0);
        }
    }

    @Test
    public void theDuckIsAtMost30dB() {
        // Your voice at -50, raised 18 dB to -32 and no further; theirs at
        // -13, brought down 18 dB, the most; their voice back at their
        // copy's own level: 0 + 18 + 14 = 32 asked; never past MAX_DUCK_DB.
        Call c = call(40, -50, -13, 0, 20, 0, 0, 41);
        MicLevel level = new MicLevel(RATE);
        double[] gains = new double[c.mine.length / BLOCK];
        run(level, c, gains, 20);
        assertEquals(30, level.maxDuckDb(), 0.01);
    }

    @Test
    public void youUnderALouderLeakAreBroughtDownWithIt() {
        // The stated cost: their voice back at their copy's own level, -20,
        // yours at -32 under it: your words over theirs cannot be told from
        // it, and are brought down with it, once their voice is shown to
        // follow their copy (4 s of their talk, at 20.1 s).
        Call c = call(34, -32, 0, 20, 24, 26, 31);
        MicLevel level = new MicLevel(RATE);
        double[] gains = new double[c.mine.length / BLOCK];
        run(level, c, gains, 20);
        for (int b = (int) (24.5 * RATE / BLOCK); b < (int) (25.9 * RATE / BLOCK); b++) {
            if (MicLevel.db(Math.sqrt(power(c.you, b))) > -40) {
                assertTrue("block " + b + ": " + gains[b], gains[b] < -5);
            }
        }
        assertEquals(0, level.overSeconds(), 0.1);
    }

    @Test
    public void withNoLeakNothingIsBroughtDownAndYouOverThemAreRaised() {
        // A headset: none of their voice in your microphone; you talk over
        // them through their turn from 16 to 18 s.
        Call c = call(30, -40, -200, 20, 16, 18, 32);
        MicLevel level = new MicLevel(RATE);
        double[] gains = new double[c.mine.length / BLOCK];
        run(level, c, gains, 20);
        for (double g : gains) {
            assertTrue("gain " + g, g >= 0);
        }
        assertEquals(0, level.maxDuckDb(), 0);
        double alone = gains[(int) (15.9 * RATE / BLOCK)];
        assertTrue("alone " + alone, alone > 10);
        assertTrue("over them " + gains[(int) (17 * RATE / BLOCK)], gains[(int) (17 * RATE / BLOCK)] >= alone - 1);
    }

    @Test
    public void youTalkingThroughAllTheirTalkAreNotBroughtDown() {
        // Both talking at once the whole call. Your voice is most of what
        // your microphone hears while they talk, and is learnt as the
        // coupling, 12 dB under their copy; it does not rise and fall with
        // their copy. Learnt as their voice, it held you down by up to 8 dB
        // (simulated with recorded speech, 2026-12-14). On a headset, none of
        // their voice in your microphone: never brought down. On the
        // speaker, their voice back 26 dB under their copy, 14 dB under
        // yours: your microphone does not follow their copy (r 0.34), and
        // nothing is brought down. Over 4 s at 0.4 it was taken for theirs
        // (r 0.57) and brought you down 4.6 dB (2026-12-14).
        // Recorded speech, which comes and goes on its own: none of it
        // brought down, in 48 calls (review, 2026-12-14).
        long seed = 40;
        for (double coupling : new double[] {-200, -26}) {
            Call c = call(40, -32, coupling, 20, 6, 40, seed++);
            MicLevel level = new MicLevel(RATE);
            double[] gains = new double[c.mine.length / BLOCK];
            run(level, c, gains, 20);
            String at = "coupling " + coupling + ", r " + level.followsR() + ", learnt " + level.couplingDb();
            if (coupling < -100) {
                assertEquals(at, 0, level.maxDuckDb(), 0);
                for (int b = 6 * RATE / BLOCK; b < gains.length; b++) {
                    if (word(c.you, b)) {
                        assertTrue(at + ", block " + b + ": " + gains[b], gains[b] >= 0);
                    }
                }
            } else {
                assertTrue(at + ": " + level.maxDuckDb(), level.maxDuckDb() <= 1);
            }
        }
    }

    @Test
    public void theirVoiceComingBackLouderIsLearntWithinSeconds() {
        // 20 s with their voice back 22 dB under their copy, then, the phone
        // moved nearer with no route change and no volume move (those have it
        // learnt again, from their talk after the move), 6 dB under: louder
        // than the learnt leak by 16 dB, so taken for you over them until
        // learnt.
        Call far = call(20, -32, -22, 20, 0, 0, 36);
        Call near = call(40, -32, -6, 20, 0, 0, 37);
        int from = 20 * RATE;
        short[] mine = java.util.Arrays.copyOf(far.mine, near.mine.length);
        System.arraycopy(near.mine, from, mine, from, mine.length - from);
        short[] theirs = java.util.Arrays.copyOf(far.theirs, near.theirs.length);
        System.arraycopy(near.theirs, 2 * from, theirs, 2 * from, theirs.length - 2 * from);
        double[] leak = java.util.Arrays.copyOf(far.leak, near.leak.length);
        System.arraycopy(near.leak, from, leak, from, leak.length - from);
        double[] you = java.util.Arrays.copyOf(far.you, near.you.length);
        System.arraycopy(near.you, from, you, from, you.length - from);
        Call c = new Call(mine, theirs, leak, you);
        MicLevel level = new MicLevel(RATE);
        double[] gains = new double[mine.length / BLOCK];
        run(level, c, gains, 20);
        // Their turns from 20 s: 20 to 22, 24 to 26, 28 to 30. Learnt within
        // their next 2 s of talk, a median over their last 4 s: raised in
        // the first turn and part of the second (its last block from 25.3 s,
        // 2026-12-14),
        // never after.
        for (int b = 26 * RATE / BLOCK; b < gains.length; b++) {
            if (MicLevel.db(Math.sqrt(power(leak, b))) > -90 && power(you, b) == 0) {
                assertTrue("block " + b + " raised " + gains[b], gains[b] <= 0);
            }
        }
        assertTrue(level.couplingDb() > -8);
        assertTrue(leakAgainstTheirs(c, 28) <= -LEAK_UNDER);
    }

    @Test
    public void aMoveForgetsTheirVoiceAheadOfItsCopyToo() {
        // Their copy read 100 ms after their voice, back 6 dB under it; at
        // 21.5 s the call to the earpiece, their voice back 60 dB under, or
        // its volume turned down 16 dB, back 22 under. How loud it comes back
        // is learnt again at every delay, those ahead of their copy too: kept
        // there, the 6 dB under from before the move would be the highest
        // when it is learnt again, 2 s of their talk on, and your raise not
        // kept while they talk (review, 2026-12-14).
        for (boolean route : new boolean[] {true, false}) {
            Call far = call(40, -32, -6, -100, 0, 0, 36);
            Call near = call(40, -32, route ? -60 : -22, -100, 0, 0, 36);
            int from = (int) (21.5 * RATE);
            short[] mine = far.mine.clone();
            System.arraycopy(near.mine, from, mine, from, mine.length - from);
            Call c = new Call(mine, far.theirs, far.leak, far.you);
            MicLevel level = new MicLevel(RATE);
            double[] gains = new double[mine.length / BLOCK];
            double[] couplings = new double[gains.length];
            run(level, c, gains, -100, from / BLOCK, route ? level::relearn : level::volumeChanged, couplings);
            assertEquals("before", -6, couplings[from / BLOCK - 1], 1.5);
            int b = from / BLOCK;
            while (b < couplings.length && Double.isNaN(couplings[b])) {
                b++;
            }
            assertTrue(route + ": learnt again", b < couplings.length);
            assertTrue(route + ": first learnt " + couplings[b], couplings[b] < (route ? -40 : -19));
        }
    }

    @Test
    public void theCallsVolumeTurnedUpLearnsTheirVoiceAgain() {
        // Their voice back 22 dB under their copy, then the call's volume
        // turned up 16 dB halfway through their turn at 21.5 s: back 6 dB
        // under, their copy as it was (a policy mix's output is at unit
        // gain). Unsaid, their voice was taken for yours over theirs and
        // raised by up to 7.6 dB in 123 blocks of that turn and their next
        // two, ending 1.2 dB under their own side from 24 s, against 8.2
        // said (2026-12-14). Said (Voip.Capture.noteRoute), how loud it
        // comes back is learnt again from their next 2 s of talk. The
        // route's look comes every 10 reads, so up to 0.2 s after the move:
        // until then their voice can be raised as yours over theirs, in 9
        // blocks at most by up to 7.6 dB (moves at 20 to 29 s, 2026-12-14),
        // never after it; their next turn comes mostly as it is, and from
        // the one after (28 s) their voice is 13.6 dB under their side.
        Call far = call(40, -32, -22, 20, 0, 0, 36);
        Call near = call(40, -32, -6, 20, 0, 0, 36);
        int from = (int) (21.5 * RATE);
        short[] mine = far.mine.clone();
        System.arraycopy(near.mine, from, mine, from, mine.length - from);
        double[] leak = far.leak.clone();
        System.arraycopy(near.leak, from, leak, from, leak.length - from);
        Call c = new Call(mine, far.theirs, leak, far.you);
        MicLevel level = new MicLevel(RATE);
        double[] gains = new double[mine.length / BLOCK];
        int seen = from / BLOCK + 10;
        run(level, c, gains, 20, seen);
        for (int b = from / BLOCK; b < gains.length; b++) {
            if (MicLevel.db(Math.sqrt(power(leak, b))) > -90 && power(far.you, b) == 0) {
                assertTrue("block " + b + " raised " + gains[b], gains[b] <= (b < seen ? 8 : 0));
            }
        }
        double against = leakAgainstTheirs(c, 26);
        assertTrue(against + " dB", against <= -MicLevel.LEAK_UNDER_DB + 1);
    }

    @Test
    public void aRouteChangeLearnsTheLeakAgain() {
        // 30 s on the speaker, the leak learnt (shown to follow after 4 s of
        // their talk, at 20.1 s); then the earpiece, none of their voice in
        // your microphone: nothing brought down until a second of their talk
        // has taught it again, and little after.
        Call speaker = call(30, -32, -6, 20, 0, 0, 33);
        MicLevel level = new MicLevel(RATE);
        double[] gains = new double[speaker.mine.length / BLOCK];
        run(level, speaker, gains, 20);
        assertTrue(level.maxDuckDb() > 5);
        level.relearn();
        // Their turn alone at the earpiece, 3 s.
        double[] them = voice(3, -20, -200, 34);
        Call ear = new Call(pcm(noise(them.length, -75, 35)), stereo(pcm(them)), new double[them.length],
                new double[them.length]);
        double[] earGains = new double[them.length / BLOCK];
        run(level, ear, earGains, 20);
        for (double g : earGains) {
            assertTrue("gain " + g, g >= -1);
        }
        assertEquals(0, earGains[earGains.length - 1], 0.01);
    }
}
