package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * A phone call's two sides balanced on the call capture (CallSides), against
 * the plan (tmp/issue-198-gate/PLAN.md, P9): the Honor's phone call - you
 * 8 dB under them - comes within 3 dB, as a messenger call does; one signal
 * in both channels, as a Pixel gives, is left sample for sample; nothing is
 * changed in the first second of sound; with your side silent, theirs is
 * not brought down.
 */
public class CallSidesTest {

    private static final int RATE = 48_000;
    /** The call capture's reads: 1024 frames. */
    private static final int READ = 1024;

    /** [pcm] through [sides] read by read, in place. */
    private static void run(CallSides sides, short[] pcm) {
        short[] block = new short[2 * READ];
        for (int b = 0; (b + 1) * 2 * READ <= pcm.length; b++) {
            System.arraycopy(pcm, b * 2 * READ, block, 0, 2 * READ);
            sides.process(block, READ);
            System.arraycopy(block, 0, pcm, b * 2 * READ, 2 * READ);
        }
    }

    /** Channel [c]'s RMS, dBFS, over the frames from [fromS] s that hold sound
     *  at over -50 dBFS in a 20 ms stretch: its voice, not its pauses. */
    private static double voiceDbfs(short[] pcm, int c, double fromS) {
        double sum = 0;
        long n = 0;
        int block = RATE / 50;
        for (int f = (int) (fromS * RATE); (f + block) * 2 <= pcm.length; f += block) {
            double s = 0;
            for (int i = f; i < f + block; i++) {
                s += (double) pcm[2 * i + c] * pcm[2 * i + c];
            }
            if (MicLevel.db(Math.sqrt(s / block)) > -50) {
                sum += s;
                n += block;
            }
        }
        return MicLevel.db(Math.sqrt(sum / n));
    }

    /** The Honor's phone calls: you 3.6 to 10.2 dB under them, 7.8 at the
     *  median. Brought within 3 dB, theirs never louder than it came. */
    @Test
    public void balancesTheHonorsPhoneCall() {
        short[] pcm = LoudnessTest.call(60, 4, -30, -22, 11);
        short[] before = pcm.clone();
        CallSides sides = new CallSides(new MicLevel(RATE), RATE);
        run(sides, pcm);
        assertTrue(sides.apart());
        double you = voiceDbfs(pcm, 0, 30);
        double them = voiceDbfs(pcm, 1, 30);
        assertTrue("you at " + you + ", them at " + them, Math.abs(them - you) <= 3);
        assertTrue(voiceDbfs(before, 1, 30) - voiceDbfs(before, 0, 30) >= 7);
        for (int i = 1; i < pcm.length; i += 2) {
            assertTrue(Math.abs(pcm[i]) <= Math.abs(before[i]));
        }
    }

    /** A Pixel's one mix in both channels: left as it came. */
    @Test
    public void leavesOneSignalAlone() {
        short[] call = LoudnessTest.call(20, 4, -30, -22, 12);
        short[] pcm = new short[call.length];
        for (int i = 0; i + 1 < call.length; i += 2) {
            short mix = (short) ((call[i] + call[i + 1]) / 2);
            pcm[i] = mix;
            pcm[i + 1] = mix;
        }
        short[] before = pcm.clone();
        CallSides sides = new CallSides(new MicLevel(RATE), RATE);
        run(sides, pcm);
        assertTrue(sides.oneSignal());
        assertFalse(sides.apart());
        assertArrayEquals(before, pcm);
    }

    /** Nothing changed until a second of sound says which it is. */
    @Test
    public void waitsForASecondOfSound() {
        short[] pcm = LoudnessTest.call(10, 4, -30, -22, 13);
        // Two seconds of zeros first: no sound, nothing counted.
        short[] all = new short[pcm.length + 2 * 2 * RATE];
        System.arraycopy(pcm, 0, all, 2 * 2 * RATE, pcm.length);
        CallSides sides = new CallSides(new MicLevel(RATE), RATE);
        short[] before = all.clone();
        short[] first = java.util.Arrays.copyOf(all, 2 * 2 * RATE + 2 * (RATE - READ));
        run(sides, first);
        assertFalse(sides.apart() || sides.oneSignal());
        assertArrayEquals(java.util.Arrays.copyOf(before, first.length), first);
    }

    /** Your side silent - the phone gave it nothing: theirs is not brought
     *  down to meet a voice never heard. */
    @Test
    public void bringsNothingDownForASilentSide() {
        short[] pcm = LoudnessTest.call(30, 4, -30, -15, 14);
        for (int i = 0; i < pcm.length; i += 2) {
            pcm[i] = 0;
        }
        short[] before = pcm.clone();
        CallSides sides = new CallSides(new MicLevel(RATE), RATE);
        run(sides, pcm);
        assertTrue(sides.apart());
        assertArrayEquals(before, pcm);
    }

    /** [pcm] through [level] as the mixer's capture feeds it: 20 ms blocks,
     *  your side the left, theirs the right in both channels. */
    private static void mixer(MicLevel level, short[] pcm) {
        int n = RATE / 50;
        short[] mine = new short[n];
        short[] theirs = new short[2 * n];
        for (int b = 0; (b + 1) * 2 * n <= pcm.length; b++) {
            for (int i = 0; i < n; i++) {
                mine[i] = pcm[2 * (b * n + i)];
                theirs[2 * i] = pcm[2 * (b * n + i) + 1];
                theirs[2 * i + 1] = theirs[2 * i];
            }
            level.level(mine, theirs, n, -120);
            level.balance(theirs, n);
        }
    }

    /** Back from the mixer to a call capture that is one signal: the
     *  leveller is not touched - its raise, and what the report says of the
     *  mixer's stretch, stay (review, 2026-12-15: it was reset as the
     *  capture started). */
    @Test
    public void leavesTheLevellerAloneForOneSignal() {
        MicLevel level = new MicLevel(RATE);
        level.reset(MicLevel.Feed.MIXER);
        mixer(level, LoudnessTest.call(20, 4, -40, -30, 15));
        double raised = level.gainDb();
        long blocks = level.blocks();
        assertTrue("raised by " + raised, raised > 3);
        short[] call = LoudnessTest.call(5, 4, -30, -22, 16);
        for (int i = 0; i + 1 < call.length; i += 2) {
            call[i + 1] = call[i];
        }
        CallSides sides = new CallSides(level, RATE);
        run(sides, call);
        assertTrue(sides.oneSignal());
        assertEquals(raised, level.gainDb(), 0);
        assertEquals(blocks, level.blocks());
    }

    /** Back from the mixer to a call capture with its sides apart: their
     *  side is learnt anew from the call capture's own level, not judged
     *  against the mixer's - there 20 dB louder - for 10 s. */
    @Test
    public void learnsTheirSideAnewAfterTheMixer() {
        MicLevel level = new MicLevel(RATE);
        level.reset(MicLevel.Feed.MIXER);
        mixer(level, LoudnessTest.call(20, 4, -30, -10, 17));
        assertTrue("cut " + level.cutDb(), level.cutDb() > 12);
        CallSides sides = new CallSides(level, RATE);
        short[] call = LoudnessTest.call(8, 4, -30, -30, 18);
        run(sides, call);
        assertTrue(sides.apart());
        assertTrue("their side still brought down by " + level.cutDb() + " dB", level.cutDb() < 3);
    }

    /** And their side does not step down as levelling starts: its first
     *  second went out as it came, so the leveller starts from no cut, not
     *  from the mixer's 14 dB, applied from one sample to the next (review
     *  round 2, 2026-12-15). Here both sides come alike, so no cut is asked. */
    @Test
    public void startsTheirSideFromHowItWentOut() {
        MicLevel level = new MicLevel(RATE);
        level.reset(MicLevel.Feed.MIXER);
        mixer(level, LoudnessTest.call(20, 4, -30, -10, 17));
        assertTrue("cut " + level.cutDb(), level.cutDb() > 12);
        CallSides sides = new CallSides(level, RATE);
        short[] call = LoudnessTest.call(8, 4, -30, -30, 18);
        short[] came = call.clone();
        run(sides, call);
        assertTrue(sides.apart());
        int n = RATE / 50;
        for (int b = 0; (b + 1) * n * 2 <= call.length; b++) {
            double in = 0;
            double out = 0;
            for (int i = b * n; i < (b + 1) * n; i++) {
                in += (double) came[2 * i + 1] * came[2 * i + 1];
                out += (double) call[2 * i + 1] * call[2 * i + 1];
            }
            if (in / n > Math.pow(32768 * Math.pow(10, -50 / 20.0), 2)) {
                double db = 10 * Math.log10(out / in);
                assertTrue("their side at " + db + " dB at " + b * 0.02 + " s", db > -1.5);
            }
        }
    }

    /** The rule is the report's: 99% of the frames with sound the same in both. */
    @Test
    public void takesTheReportsRule() {
        assertTrue(CallReport.oneSignal(100, 99));
        assertFalse(CallReport.oneSignal(100, 98));
        assertFalse(CallReport.oneSignal(0, 0));
        assertEquals(0.99, CallReport.ONE_SIGNAL_SHARE, 0);
    }
}
