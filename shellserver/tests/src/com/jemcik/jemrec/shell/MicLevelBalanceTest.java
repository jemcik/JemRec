package com.jemcik.jemrec.shell;

import static com.jemcik.jemrec.shell.MicLevelTest.amplitude;
import static com.jemcik.jemrec.shell.MicLevelTest.on;
import static com.jemcik.jemrec.shell.MicLevelTest.pcm;
import static com.jemcik.jemrec.shell.MicLevelTest.stereo;
import static com.jemcik.jemrec.shell.MicLevelTest.voice;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Their side brought down to meet yours (MicLevel.balance), against the plan's
 * table (tmp/issue-198-balance/PLAN.md): the reporter's call meets within
 * 3 dB, a balanced call is left sample for sample, their side is never made
 * louder, the cut moves no faster than 6 dB a second and holds while either
 * side is not known.
 *
 * A call here is turns: you, then them, each a few seconds of MicLevelTest's
 * speech-like voice; their copy is zeros between their words, as WhatsApp's
 * and Viber's are.
 */
public class MicLevelBalanceTest {

    private static final int RATE = 48_000;
    private static final int BLOCK = 960;

    // The plan's figures, written out here.
    private static final double TARGET = -25;
    private static final double MAX_CUT = 10;
    private static final double CUT_PER_S = 6;

    /** Whether sample [i] is in your turn, turns of [turn] seconds, yours first. */
    private static boolean yours(int i, double turn) {
        return ((int) (i / (turn * RATE))) % 2 == 0;
    }

    /** [seconds] of a call in turns of [turn] s: your voice at [youDbfs] over
     *  room noise in yours, their copy at [themDbfs] in theirs, zeros else. */
    private static short[][] call(double seconds, double turn, double youDbfs, double themDbfs, long seed) {
        double[] you = voice(seconds, youDbfs, -75, seed);
        double[] room = MicLevelTest.noise(you.length, -75, seed + 100);
        double[] them = voice(seconds, themDbfs, -200, seed + 1);
        for (int i = 0; i < you.length; i++) {
            if (yours(i, turn)) {
                them[i] = 0;
            } else {
                you[i] = room[i];
            }
        }
        return new short[][] {pcm(you), stereo(pcm(them))};
    }

    /** The call through [level] as Voip.Capture reads it: your block levelled
     *  (where [mic] has it), then their block balanced, every read. The cut
     *  after each block into [cuts], if given. In place. */
    private static void run(MicLevel level, short[] mine, short[] theirs, double[] cuts, boolean[] mic) {
        short[] block = new short[BLOCK];
        short[] other = new short[2 * BLOCK];
        for (int b = 0; (b + 1) * BLOCK <= mine.length; b++) {
            System.arraycopy(mine, b * BLOCK, block, 0, BLOCK);
            System.arraycopy(theirs, 2 * b * BLOCK, other, 0, 2 * BLOCK);
            if (mic == null || mic[b]) {
                level.level(block, other, BLOCK, -120);
            }
            level.balance(other, BLOCK);
            System.arraycopy(block, 0, mine, b * BLOCK, BLOCK);
            System.arraycopy(other, 0, theirs, 2 * b * BLOCK, 2 * BLOCK);
            if (cuts != null) {
                cuts[b] = level.cutDb();
            }
        }
    }

    private static void run(MicLevel level, short[] mine, short[] theirs) {
        run(level, mine, theirs, null, null);
    }

    /** RMS in dBFS of channel [ch] of [x] ([channels] of them) from second
     *  [from] to [to], inside the voice's bursts, in your turns or theirs. */
    private static double dbfs(short[] x, int channels, int ch, double from, double to, double turn, boolean yourTurn) {
        double sum = 0;
        long n = 0;
        for (int i = (int) (from * RATE); i < (int) (to * RATE); i++) {
            if (on(i) && yours(i, turn) == yourTurn) {
                double v = x[channels * i + ch];
                sum += v * v;
                n++;
            }
        }
        return MicLevel.db(Math.sqrt(sum / n));
    }

    @Test
    public void theReportersCallMeetsWithin3dB() {
        // The POCO on speaker (#198, 1.18's report): your voice in at -28.9,
        // their side louder than -17.9 over the call.
        short[][] c = call(40, 2, -29, -15, 1);
        short[] in = c[1].clone();
        MicLevel level = new MicLevel(RATE);
        run(level, c[0], c[1]);
        double you = dbfs(c[0], 1, 0, 20, 40, 2, true);
        double them = dbfs(c[1], 2, 0, 20, 40, 2, false);
        assertEquals(-15, dbfs(in, 2, 0, 20, 40, 2, false), 0.5);
        assertEquals(TARGET, you, 2);
        assertEquals(TARGET, them, 1.5);
        assertTrue("you " + you + ", them " + them, Math.abs(you - them) <= 3);
        // Both channels of their copy brought down alike.
        for (int i = 0; i < c[1].length; i += 2) {
            assertEquals("frame " + i / 2, c[1][i], c[1][i + 1]);
        }
        // What the report will say of it. Their level counts the bursts'
        // fades: a little under -15, the cut a little under 10 dB.
        assertEquals(TARGET - level.theirsInDb(), -level.maxCutDb(), 0.5);
        assertEquals(-15, level.theirsInDb(), 1.5);
        assertTrue(level.theirCutDb() > 7);
        assertTrue(level.speechSeconds() > 5);
    }

    @Test
    public void theHonorsMedianCallIsLeftSampleForSample() {
        // The Honor's 35 messenger calls: -18.6 you, -17.4 them (2026-11-16).
        short[][] c = call(30, 2, -18.6, -17.4, 2);
        short[] in = c[1].clone();
        MicLevel level = new MicLevel(RATE);
        run(level, c[0], c[1]);
        assertArrayEquals(in, c[1]);
        assertEquals(0, level.maxCutDb(), 0);
        assertEquals(-17.4, level.theirsInDb(), 1.5);
    }

    @Test
    public void theirSideQuieterThanYoursIsLeftAsItCame() {
        short[][] c = call(30, 2, -20, -30, 3);
        short[] in = c[1].clone();
        run(new MicLevel(RATE), c[0], c[1]);
        assertArrayEquals(in, c[1]);
    }

    @Test
    public void nothingIsBroughtDownBeforeASecondOfEachSide() {
        // They talk the first 6 s, you after: their side as it came until
        // your voice is heard a second past its warm-up.
        short[][] c = call(30, 6, -29, -15, 4);
        // Their turn first: swap the turns by taking 6 s off the front.
        short[] mine = java.util.Arrays.copyOfRange(c[0], 6 * RATE, 30 * RATE);
        short[] theirs = java.util.Arrays.copyOfRange(c[1], 2 * 6 * RATE, 2 * 30 * RATE);
        short[] in = theirs.clone();
        double[] cuts = new double[mine.length / BLOCK];
        run(new MicLevel(RATE), mine, theirs, cuts, null);
        for (int i = 0; i < 2 * 6 * RATE; i++) {
            assertEquals("sample " + i, in[i], theirs[i]);
        }
        // Your first 1.5 s of speech - the warm-up, then the second the
        // balance waits for - take at least 2 s of your turn: at most 0.29
        // s of each 0.4 s is a block with your voice in it. No cut before.
        for (int b = 0; b < (int) (7.9 * RATE / BLOCK); b++) {
            assertEquals("block " + b, 0, cuts[b], 0);
        }
        assertTrue(cuts[cuts.length - 1] > 9);
    }

    @Test
    public void youNeverSpeakingLeavesTheirSideAsItCame() {
        short[][] c = call(30, 2, -29, -15, 5);
        short[] mine = MicLevelTest.pcm(MicLevelTest.noise(c[0].length, -75, 6));
        short[] in = c[1].clone();
        MicLevel level = new MicLevel(RATE);
        run(level, mine, c[1]);
        assertArrayEquals(in, c[1]);
        assertEquals(0, level.maxCutDb(), 0);
    }

    @Test
    public void theirSideIsNeverMadeLouderAndItsZerosStayZeros() {
        java.util.Random r = new java.util.Random(7);
        for (int run = 0; run < 6; run++) {
            double you = -55 + 40 * r.nextDouble();
            double them = -45 + 40 * r.nextDouble();
            double turn = 0.5 + 3 * r.nextDouble();
            short[][] c = call(20, turn, you, them, 10 + run);
            short[] in = c[1].clone();
            run(new MicLevel(RATE), c[0], c[1]);
            for (int i = 0; i < in.length; i++) {
                assertTrue("run " + run + " sample " + i, Math.abs(c[1][i]) <= Math.abs(in[i]));
                if (in[i] == 0) {
                    assertEquals(0, c[1][i]);
                }
            }
        }
    }

    @Test
    public void theCutMovesNoFasterThan6dBASecond() {
        short[][] c = call(40, 2, -29, -12, 8);
        double[] cuts = new double[c[0].length / BLOCK];
        run(new MicLevel(RATE), c[0], c[1], cuts, null);
        double before = 0;
        for (double cut : cuts) {
            assertTrue(Math.abs(cut - before) <= CUT_PER_S * BLOCK / RATE + 1e-9);
            before = cut;
        }
        // Their -12 is 13 dB over the target: the cut stops at its most.
        assertEquals(MAX_CUT, before, 0.01);
    }

    @Test
    public void theCutGrowsWithTheGapWithoutAJump() {
        assertEquals(0, MicLevel.cutFor(0), 0);
        assertEquals(0, MicLevel.cutFor(3), 0);
        assertEquals(3, MicLevel.cutFor(4.5), 1e-9);
        assertEquals(6, MicLevel.cutFor(6), 1e-9);
        assertEquals(9, MicLevel.cutFor(9), 1e-9);
        assertEquals(MAX_CUT, MicLevel.cutFor(13), 0);
        assertEquals(0, MicLevel.cutFor(-20), 0);
        assertEquals(0, MicLevel.cutFor(Double.NaN), 0);
        double before = 0;
        for (double gap = 0; gap <= 15; gap += 0.01) {
            double cut = MicLevel.cutFor(gap);
            assertTrue("at " + gap, cut >= before && cut - before <= 0.021);
            before = cut;
        }
    }

    @Test
    public void aVoiceTooQuietToReachTheTargetDoesNotTakeTheirSideUnderIt() {
        // Your voice at -50, raised +18 to -32; their side 5 dB over the
        // target is brought down 4 dB (the knee), not to -32.
        short[][] c = call(40, 2, -50, -20, 9);
        MicLevel level = new MicLevel(RATE);
        run(level, c[0], c[1]);
        // Brought toward -25: 2 to 4 dB down by the knee. Toward your -32,
        // it would be 10.
        double them = dbfs(c[1], 2, 0, 25, 40, 2, false);
        assertTrue("them " + them, them > -25 && them < -22);
        assertTrue("cut " + level.cutDb(), level.cutDb() > 1.5 && level.cutDb() < 4.5);
    }

    /** Twenty seconds of the reporter's call, then your level learnt anew
     *  ([reset]: the microphone opened anew; else the route changed). */
    private static void heldThrough(boolean reset) {
        short[][] c = call(20, 2, -29, -15, 11);
        MicLevel level = new MicLevel(RATE);
        run(level, c[0], c[1]);
        double cut = level.cutDb();
        assertTrue("cut " + cut, cut > 8.5);
        if (reset) {
            level.reset();
        } else {
            level.relearn();
        }
        // Only they talk for 5 s: the cut holds, your level not known.
        short[] theirs = MicLevelTest.stereo(MicLevelTest.pcm(voice(5, -15, -200, 13)));
        double[] cuts = new double[theirs.length / 2 / BLOCK];
        run(level, MicLevelTest.pcm(MicLevelTest.noise(theirs.length / 2, -75, 14)), theirs, cuts, null);
        for (double each : cuts) {
            assertEquals(cut, each, 0);
        }
        // Then your voice, louder through this microphone, on its own: once
        // heard a second, the cut goes, at 6 dB a second.
        short[] mine = MicLevelTest.pcm(voice(7, -15, -75, 15));
        cuts = new double[mine.length / BLOCK];
        run(level, mine, new short[2 * mine.length], cuts, null);
        assertEquals(cut, cuts[(int) (1.5 * RATE / BLOCK)], 0);
        assertTrue("cut " + cuts[cuts.length - 1], cuts[(int) (6 * RATE / BLOCK)] < 1);
    }

    @Test
    public void aRouteChangeHoldsTheCutUntilYourVoiceIsHeardAgain() {
        heldThrough(false);
    }

    @Test
    public void aMicrophoneOpenedAnewHoldsTheCutToo() {
        heldThrough(true);
    }

    @Test
    public void aRouteChangeMidRampHoldsTheCutWhereItIs() {
        // The reporter's pattern: the call moved to the speaker early, as
        // the cut starts. It holds where it is, not going on toward what
        // your old level asked, until your voice is heard again.
        short[][] c = call(20, 2, -29, -15, 21);
        double[] cuts = new double[c[0].length / BLOCK];
        run(new MicLevel(RATE), c[0].clone(), c[1].clone(), cuts, null);
        int at = 0;
        while (cuts[at] < 2) {
            at++;
        }
        MicLevel level = new MicLevel(RATE);
        run(level, java.util.Arrays.copyOfRange(c[0], 0, (at + 1) * BLOCK),
                java.util.Arrays.copyOfRange(c[1], 0, 2 * (at + 1) * BLOCK));
        double cut = level.cutDb();
        assertTrue("cut " + cut, cut >= 2 && cut < 8);
        level.relearn();
        // Your voice, louder through this microphone, alone for 1.6 s: under
        // the 1.5 s of speech your level needs (at most 0.29 s of each 0.4 s
        // is a block with it). The cut must not move.
        short[] mine = pcm(voice(1.6, -15, -75, 22));
        cuts = new double[mine.length / BLOCK];
        run(level, mine, new short[2 * mine.length], cuts, null);
        for (double each : cuts) {
            assertEquals(cut, each, 0);
        }
    }

    @Test
    public void theirSideIsHeardASecondBeforeAnyCut() {
        // Your level known from 6 s of you alone; then they talk, loud. Their
        // first blocks are no measure of them: no cut before a second of
        // their sound.
        short[] mine = concat(pcm(voice(6, -29, -75, 23)), pcm(MicLevelTest.noise(6 * RATE, -75, 24)));
        short[] theirs = concat(new short[2 * 6 * RATE], stereo(pcm(voice(6, -15, -200, 25))));
        short[] in = theirs.clone();
        double[] cuts = new double[mine.length / BLOCK];
        run(new MicLevel(RATE), mine, theirs, cuts, null);
        int heard = 0;
        for (int b = 0; b < cuts.length; b++) {
            if (blockDb(in, b) > -50) {
                heard++;
            }
            if (heard < 50) {
                assertEquals("block " + b + ", " + heard + " of their sound", 0, cuts[b], 0);
            }
        }
        assertTrue("cut " + cuts[cuts.length - 1], cuts[cuts.length - 1] > 9);
    }

    @Test
    public void aClickAsTheirCopyOpensIsNotTheirLevel() {
        // 20 ms at -3 dBFS before their first word, then their voice 4 to 5
        // dB over the target: the cut as it is without the click, near
        // enough. Counted whole, the click held a cut of 2.7 dB at 5.8, 4 s
        // on (review, 2026-12-13).
        double[] cutsWith = clickCall(true);
        double[] cutsWithout = clickCall(false);
        double worst = 0;
        for (int b = (int) (10 * RATE / BLOCK); b < cutsWith.length; b++) {
            worst = Math.max(worst, Math.abs(cutsWith[b] - cutsWithout[b]));
        }
        System.err.println("click: worst " + worst + ", end " + cutsWith[cutsWith.length - 1] + " / "
                + cutsWithout[cutsWithout.length - 1]);
        assertTrue("the click moved the cut by " + worst + " dB", worst <= 1.5);
    }

    /** 6 s of you alone at -29, then turns of 2 s, theirs first, at -20,
     *  for 16 s, [click]: a block at -3 dBFS just before their first. */
    private static double[] clickCall(boolean click) {
        short[][] c = call(16, 2, -29, -20, 26);
        // Their turn first: the call's turns swapped.
        short[] mine = concat(pcm(voice(6, -29, -75, 27)), concat(java.util.Arrays.copyOfRange(c[0], 2 * RATE, 16 * RATE),
                pcm(MicLevelTest.noise(2 * RATE, -75, 28))));
        short[] theirs = concat(new short[2 * 6 * RATE], concat(java.util.Arrays.copyOfRange(c[1], 2 * 2 * RATE, 2 * 16 * RATE),
                new short[2 * 2 * RATE]));
        if (click) {
            int from = 2 * (6 * RATE - BLOCK);
            for (int i = 0; i < 2 * BLOCK; i++) {
                theirs[from + i] = (short) ((i / 2) % 2 == 0 ? 23197 : -23197);
            }
        }
        double[] cuts = new double[mine.length / BLOCK];
        run(new MicLevel(RATE), mine, theirs, cuts, null);
        return cuts;
    }

    @Test
    public void theCutStaysSteadyThroughLoudAndSoftTurns() {
        // Their turns two loud (-16), then two soft (-22), yours at -29: a
        // balance between two people over 10 s of their sound, not a gain
        // riding their last turn or two. A 3 s window swings with them.
        double seconds = 80;
        short[][] c = call(seconds, 2, -29, -16, 29);
        short[] soft = stereo(pcm(voice(seconds, -22, -200, 30)));
        for (int i = 0; i < c[0].length; i++) {
            int turn = (int) (i / (2.0 * RATE));
            if (turn % 2 == 1 && (turn / 2 / 2) % 2 == 1) { // their turns, two in four
                c[1][2 * i] = soft[2 * i];
                c[1][2 * i + 1] = soft[2 * i + 1];
            }
        }
        double[] cuts = new double[c[0].length / BLOCK];
        run(new MicLevel(RATE), c[0], c[1], cuts, null);
        double least = Double.MAX_VALUE;
        double most = 0;
        for (int b = (int) (40 * RATE / BLOCK); b < cuts.length; b++) {
            least = Math.min(least, cuts[b]);
            most = Math.max(most, cuts[b]);
        }
        System.err.println("steady: " + least + " to " + most);
        // 6.2 to 6.4 dB; with a 3 s window, 1.4 to 7.9 (2026-12-13).
        assertTrue("the cut from " + least + " to " + most + " dB", most - least <= 1);
    }

    @Test
    public void aQuietRingingToneHoldsTheirLevelLowForAWhile() {
        // An outgoing call: 20 s of a ringing tone at -40 dBFS in their copy
        // (1 s on, 3 s off), then turns, yours at -29 and theirs at -15. The
        // ring is their sound too, taken into their level, which 10 s of
        // their sound replace: the cost the docs state.
        int ring = 20 * RATE;
        short[] tone = new short[2 * ring];
        for (int i = 0; i < ring; i++) {
            if (i % (4 * RATE) < RATE) {
                tone[2 * i] = tone[2 * i + 1] = (short) Math.round(amplitude(-40) * Math.sqrt(2)
                        * Math.sin(2 * Math.PI * 425 * i / RATE));
            }
        }
        short[][] c = call(40, 2, -29, -15, 31);
        short[] mine = concat(pcm(MicLevelTest.noise(ring, -75, 32)), c[0]);
        short[] theirs = concat(tone, c[1]);
        double[] cuts = new double[mine.length / BLOCK];
        run(new MicLevel(RATE), mine, theirs, cuts, null);
        // 2026-12-13: 0.3 dB 12 s after the answer, 6.1 at 20 s, 8.0 at 28
        // s, 9.2 at 36 s, of 9.3 at the end: about half a minute, as the
        // docs say. Each block of their voice counts no more than 10 dB over
        // their level, which the ring set low, and 10 s of their sound is
        // 28 s of a call in turns of 2 s.
        int answered = ring / BLOCK;
        double full = cuts[cuts.length - 1];
        assertTrue("full cut " + full, full > 9);
        assertTrue("12 s after the answer " + cuts[answered + 12 * RATE / BLOCK],
                cuts[answered + 12 * RATE / BLOCK] < full - 3);
        assertTrue("36 s after the answer " + cuts[answered + 36 * RATE / BLOCK],
                cuts[answered + 36 * RATE / BLOCK] > full - 0.5);
    }

    private static short[] concat(short[] a, short[] b) {
        short[] x = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, x, a.length, b.length);
        return x;
    }

    /** Block [b] of a stereo copy, the mean of its channels, as dBFS. */
    private static double blockDb(short[] stereo, int b) {
        double sum = 0;
        for (int i = 0; i < BLOCK; i++) {
            int mono = (stereo[2 * (b * BLOCK + i)] + stereo[2 * (b * BLOCK + i) + 1]) / 2;
            sum += (double) mono * mono;
        }
        return MicLevel.db(Math.sqrt(sum / BLOCK));
    }

    @Test
    public void aDroppedMicrophoneKeepsTheCutApplied() {
        short[][] c = call(20, 2, -29, -15, 16);
        MicLevel level = new MicLevel(RATE);
        run(level, c[0], c[1]);
        // No microphone for 5 s, their side talking: balance alone.
        short[] theirs = MicLevelTest.stereo(MicLevelTest.pcm(voice(5, -15, -200, 17)));
        short[] in = theirs.clone();
        short[] mine = new short[theirs.length / 2];
        boolean[] mic = new boolean[mine.length / BLOCK];
        double cut = level.cutDb();
        assertTrue("cut " + cut, cut > 8.5);
        run(level, mine, theirs, null, mic);
        // Their level still moves with their words; yours, unheard, stays.
        assertEquals(cut, level.cutDb(), 0.2);
        double before = 0;
        double after = 0;
        for (int i = 0; i < in.length; i++) {
            before += (double) in[i] * in[i];
            after += (double) theirs[i] * theirs[i];
        }
        assertEquals(-cut, 10 * Math.log10(after / before), 0.2);
    }

    @Test
    public void aShoutMovesTheCutByItsShareOnly() {
        // Their side about 5 dB over the target (a cut of 2 to 4 dB), then a
        // second of them at -2 dBFS, then 3 s of them as before.
        short[][] c = call(30, 2, -29, -20, 18);
        MicLevel level = new MicLevel(RATE);
        run(level, c[0], c[1]);
        double cut = level.cutDb();
        assertTrue("cut " + cut, cut > 1.5 && cut < 4.5);
        double[] then = new double[4 * RATE];
        double[] shout = voice(1, -2, -200, 19);
        double[] after = voice(3, -20, -200, 20);
        System.arraycopy(shout, 0, then, 0, shout.length);
        System.arraycopy(after, 0, then, shout.length, after.length);
        short[] theirs = MicLevelTest.stereo(MicLevelTest.pcm(then));
        double[] cuts = new double[then.length / BLOCK];
        run(level, new short[then.length], theirs, cuts, null);
        double most = 0;
        for (double each : cuts) {
            most = Math.max(most, each);
        }
        // Counted no more than 10 dB over their level: the cut grows by the
        // shout's share of their 10 s, not to its most.
        assertTrue("cut grew " + (most - cut), most - cut <= 4.5);
    }

    @Test
    public void aRingingToneInTheirCopyIsFollowedByTheirVoiceWithinSeconds() {
        // 10 s of a ring (2.5 s on, 3.5 s off) at -15 dBFS, you saying hello
        // in its gaps; then their voice at -25, as yours is raised to.
        int ring = 10 * RATE;
        short[][] c = call(46, 2, -29, -25, 20);
        for (int i = 0; i < ring; i++) {
            boolean tone = i % (6 * RATE) < 5 * RATE / 2;
            short v = (short) (tone ? amplitude(-15) * Math.sqrt(2) * Math.sin(2 * Math.PI * 425 * i / RATE) : 0);
            c[1][2 * i] = v;
            c[1][2 * i + 1] = v;
            if (tone) {
                c[0][i] = 0;
            }
        }
        double[] cuts = new double[c[0].length / BLOCK];
        run(new MicLevel(RATE), c[0], c[1], cuts, null);
        double most = 0;
        for (int b = 0; b < ring / BLOCK; b++) {
            most = Math.max(most, cuts[b]);
        }
        assertTrue("the ring was brought down " + most + " dB", most > 3);
        // 10 s of their sound takes 20 s of turns; then the cut is gone.
        assertTrue(cuts[cuts.length - 1] < 1);
    }

    @Test
    public void theirLevelIsTheFilesAndBothChannelsComeDownAlike() {
        // Their copy on its left channel only: the file's right channel is
        // the mean of the two, 6 dB under.
        short[][] c = call(40, 2, -29, -9, 21);
        for (int i = 0; i < c[1].length; i += 2) {
            c[1][i + 1] = 0;
        }
        short[] in = c[1].clone();
        MicLevel level = new MicLevel(RATE);
        run(level, c[0], c[1]);
        assertEquals(-15, level.theirsInDb(), 1.5);
        double cut = level.cutDb();
        assertTrue("cut " + cut, cut > 8.5);
        // The other channel's zeros stay zeros; the left comes down by the cut.
        for (int i = 1; i < c[1].length; i += 2) {
            assertEquals(0, c[1][i]);
        }
        assertEquals(dbfs(in, 2, 0, 30, 40, 2, false) - cut, dbfs(c[1], 2, 0, 30, 40, 2, false), 0.2);
    }
}
