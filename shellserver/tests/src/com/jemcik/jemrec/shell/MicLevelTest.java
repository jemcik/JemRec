package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Your side's level against what the plan asks of it (tmp/issue-198/PLAN.md):
 * a quiet voice raised toward the target, a loud one left sample for sample,
 * nothing raised while the other side talks, the noise kept down, no sample
 * pushed past -1 dBFS, the gain rising no faster than 6 dB a second.
 *
 * The voice here is speech-like, not speech: bursts of a 180 Hz voice with its
 * harmonics, 250 ms on and 150 ms off, over steady noise. The level only looks
 * at loudness block by block, which this has the shape of.
 */
public class MicLevelTest {

    private static final int RATE = 48_000;
    /** The capture's read: 20 ms. */
    private static final int BLOCK = 960;

    // The plan's figures, written out here so that a change to the class's
    // own constants fails a test rather than moving it.
    private static final double TARGET = -25;
    private static final double MAX_GAIN = 18;
    private static final double NOISE_OUT_MAX = -50;
    private static final double RISE_PER_S = 6;
    /** -1 dBFS as a whole sample: 32768 * 10^(-1/20) = 29204.6. */
    private static final int LIMIT = 29204;
    private static final double HOLD_S = 0.4;
    private static final double OPEN_S = 0.2;

    /** A sample of [dbfs] RMS. */
    private static double amplitude(double dbfs) {
        return 32768 * Math.pow(10, dbfs / 20);
    }

    /** Noise at [dbfs] RMS, the same for the same [seed]. */
    private static double[] noise(int n, double dbfs, long seed) {
        java.util.Random r = new java.util.Random(seed);
        double a = amplitude(dbfs);
        double[] x = new double[n];
        for (int i = 0; i < n; i++) {
            x[i] = a * r.nextGaussian();
        }
        return x;
    }

    /** Whether sample [i] is inside a burst of the voice. */
    private static boolean on(int i) {
        return i % (RATE * 4 / 10) < RATE / 4;
    }

    /**
     * [seconds] of the voice at [voiceDbfs] RMS inside its bursts, over noise
     * at [noiseDbfs]. Each burst fades in and out over 20 ms.
     */
    private static double[] voice(double seconds, double voiceDbfs, double noiseDbfs, long seed) {
        int n = (int) (RATE * seconds);
        double[] x = noise(n, noiseDbfs, seed);
        // Five harmonics of equal weight: their sum's RMS is sqrt(5/2) of one's peak.
        double peak = amplitude(voiceDbfs) / Math.sqrt(5 / 2.0);
        int burst = RATE / 4;
        int fade = RATE / 50;
        for (int i = 0; i < n; i++) {
            if (!on(i)) {
                continue;
            }
            int t = i % (RATE * 4 / 10);
            double env = Math.min(1, Math.min(t, burst - 1 - t) / (double) fade);
            double v = 0;
            for (int h = 1; h <= 5; h++) {
                v += Math.sin(2 * Math.PI * 180 * h * i / RATE + h);
            }
            x[i] += env * peak * v;
        }
        return x;
    }

    private static short[] pcm(double[] x) {
        short[] s = new short[x.length];
        for (int i = 0; i < x.length; i++) {
            s[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(x[i])));
        }
        return s;
    }

    /** [mono] as the copy gives it: the same in both channels. */
    private static short[] stereo(short[] mono) {
        short[] s = new short[mono.length * 2];
        for (int i = 0; i < mono.length; i++) {
            s[2 * i] = mono[i];
            s[2 * i + 1] = mono[i];
        }
        return s;
    }

    private static short[] silence(int n) {
        return new short[n];
    }

    /** [mine] levelled block by block against [theirs] (stereo); the gain
     *  after each block into [gains], if given. Returns the output. */
    private static short[] run(MicLevel level, short[] mine, short[] theirs, double[] gains) {
        return run(level, mine, theirs, gains, null);
    }

    /** As above, with [ahead]: for each block, the loudest of their side
     *  come and waiting, dBFS. */
    private static short[] run(MicLevel level, short[] mine, short[] theirs, double[] gains, double[] ahead) {
        short[] out = mine.clone();
        short[] block = new short[BLOCK];
        short[] other = new short[2 * BLOCK];
        for (int b = 0; (b + 1) * BLOCK <= out.length; b++) {
            System.arraycopy(out, b * BLOCK, block, 0, BLOCK);
            System.arraycopy(theirs, 2 * b * BLOCK, other, 0, 2 * BLOCK);
            level.level(block, other, BLOCK, ahead == null ? -120 : ahead[b]);
            System.arraycopy(block, 0, out, b * BLOCK, BLOCK);
            if (gains != null) {
                gains[b] = level.gainDb();
            }
        }
        return out;
    }

    private static short[] run(MicLevel level, short[] mine, short[] theirs) {
        return run(level, mine, theirs, null);
    }

    /** RMS in dBFS of [x] from second [from] to [to], inside the bursts or
     *  outside them. */
    private static double dbfs(short[] x, double from, double to, boolean inBursts) {
        double sum = 0;
        long n = 0;
        for (int i = (int) (from * RATE); i < (int) (to * RATE); i++) {
            if (on(i) == inBursts) {
                sum += (double) x[i] * x[i];
                n++;
            }
        }
        return MicLevel.db(Math.sqrt(sum / n));
    }

    @Test
    public void aQuietVoiceComesOutNearTheTarget() {
        short[] in = pcm(voice(12, -40, -80, 1));
        MicLevel level = new MicLevel(RATE);
        short[] out = run(level, in, silence(2 * in.length));
        assertEquals(-40, dbfs(in, 6, 12, true), 0.5);
        assertEquals(TARGET, dbfs(out, 6, 12, true), 2);
        // What the report will say of it.
        assertEquals(-40, level.speechInDb(), 1.5);
        assertEquals(15, level.maxGainDb(), 2);
        assertTrue(level.speechGainDb() > 10);
        assertFalse(level.theirsSounded());
    }

    @Test
    public void aVoiceAsLoudAsTheHonorsIsLeftSampleForSample() {
        // The Honor's owner counting: -23.1 dBFS at the ear (2026-12-12).
        short[] in = pcm(voice(10, -23, -75, 2));
        MicLevel level = new MicLevel(RATE);
        assertArrayEquals(in, run(level, in, silence(2 * in.length)));
        assertEquals(0, level.maxGainDb(), 0);
    }

    @Test
    public void whileTheirSideTalksNothingIsRaised() {
        short[] in = pcm(voice(10, -40, -80, 3));
        short[] theirs = stereo(pcm(voice(10, -20, -90, 4)));
        // Their voice is steady here: no stretch of 0.4 s without it.
        for (int i = 0; i < in.length; i++) {
            if (!on(i)) {
                theirs[2 * i] = theirs[2 * i + 1] = (short) (amplitude(-30) * Math.sin(2 * Math.PI * 300 * i / RATE));
            }
        }
        MicLevel level = new MicLevel(RATE);
        assertArrayEquals(in, run(level, in, theirs));
        assertTrue(level.theirsSounded());
        assertEquals(0, level.speechBlocks());
    }

    @Test
    public void theirVoiceLeakingInIsNeverTakenForYoursNorRaised() {
        // On speaker their voice comes back into your microphone, 25 dB down,
        // 60 ms after their copy: the speaker plays it after the mixer gave it.
        double[] theirVoice = voice(10, -20, -90, 5);
        double[] leak = noise(theirVoice.length, -80, 6);
        int lag = RATE * 6 / 100;
        for (int i = lag; i < leak.length; i++) {
            leak[i] += theirVoice[i - lag] * Math.pow(10, -25 / 20.0);
        }
        short[] leakIn = pcm(leak);
        short[] theirs = stereo(pcm(theirVoice));
        // Their pauses are 150 ms: held through each, the microphone not
        // quiet before 0.1 s, so they talk all along.
        MicLevel level = new MicLevel(RATE);
        assertArrayEquals(leakIn, run(level, leakIn, theirs));
        assertEquals(0, level.speechBlocks());

        // Then you talk alone, quietly: raised.
        short[] yours = pcm(voice(8, -40, -80, 7));
        short[] out = run(level, yours, silence(2 * yours.length));
        assertEquals(TARGET, dbfs(out, 5, 8, true), 2);
        double learned = level.gainDb();
        assertTrue(learned > 10);

        // They talk again: back to 0 dB within the first block of theirs.
        long heard = level.speechBlocks();
        double[] gains = new double[leakIn.length / BLOCK];
        short[] again = run(level, leakIn, theirs, gains);
        assertEquals(0, gains[0], 0);
        // Their voice in your microphone untouched, past their first block.
        // In their pauses, once it has gone quiet for long enough, your
        // noise may be raised (under -50 dBFS); their next word is heard
        // in the copy before it reaches your microphone.
        for (int i = BLOCK; i < again.length; i++) {
            if (i >= lag && on(i - lag)) {
                assertEquals("sample " + i, leakIn[i], again[i]);
            }
        }
        assertEquals(heard, level.speechBlocks());
        // The report still has the most it was raised by.
        assertTrue(level.maxGainDb() >= learned);

        // They stop: your gain comes back within the hold and 0.2 s.
        gains = new double[yours.length / BLOCK];
        run(level, yours, silence(2 * yours.length), gains);
        int back = (int) Math.ceil((HOLD_S + OPEN_S) * RATE / BLOCK) + 1;
        assertEquals(learned, gains[back], 1);
    }

    @Test
    public void aSteadyLeakOfTheirVoiceDoesNotLiftYourFloor() {
        // You talk, then they talk for 7 s without a pause, on speaker: their
        // voice comes into your microphone at -45 dBFS all along. Their
        // stretch, longer than the floor's window, would be your floor if it
        // were let into it.
        MicLevel level = new MicLevel(RATE);
        run(level, pcm(voice(8, -40, -80, 22)), silence(2 * 8 * RATE));
        double learned = level.gainDb();
        assertTrue(learned > 10);
        double[] steady = noise(7 * RATE, -80, 23);
        short[] theirs = new short[2 * steady.length];
        for (int i = 0; i < steady.length; i++) {
            double v = Math.sin(2 * Math.PI * 220 * i / RATE);
            steady[i] += amplitude(-45) * Math.sqrt(2) * v;
            theirs[2 * i] = theirs[2 * i + 1] = (short) Math.round(amplitude(-20) * Math.sqrt(2) * v);
        }
        run(level, pcm(steady), theirs);
        // They stop; you talk: your gain is back within the hold and 0.2 s.
        short[] yours = pcm(voice(2, -40, -80, 24));
        double[] gains = new double[yours.length / BLOCK];
        run(level, yours, silence(2 * yours.length), gains);
        int back = (int) Math.ceil((HOLD_S + OPEN_S) * RATE / BLOCK) + 1;
        assertEquals(learned, gains[back], 1);
    }

    @Test
    public void zerosStayZeros() {
        MicLevel level = new MicLevel(RATE);
        // Raised first, then the microphone gives zeros (the guard's drop).
        run(level, pcm(voice(8, -40, -80, 8)), silence(2 * 8 * RATE));
        assertTrue(level.gainDb() > 10);
        short[] zeros = silence(2 * RATE);
        assertArrayEquals(zeros, run(level, zeros, silence(4 * RATE)));
    }

    @Test
    public void zerosTeachTheFloorNothing() {
        // Android silencing the microphone for a while gives zeros, with no
        // reopen; the floor taken from them would let the noise be raised.
        // 1.2 s of them: three whole bursts, so the voice after keeps its place.
        double[] before = voice(8, -40, -62, 18);
        double[] after = voice(4, -40, -62, 19);
        int zeros = RATE * 12 / 10;
        double[] x = new double[before.length + zeros + after.length];
        System.arraycopy(before, 0, x, 0, before.length);
        System.arraycopy(after, 0, x, before.length + zeros, after.length);
        short[] in = pcm(x);
        short[] out = run(new MicLevel(RATE), in, silence(2 * in.length));
        // The 2 s after the zeros, between the bursts.
        assertTrue("noise out at " + dbfs(out, 9.2, 11.2, false),
                dbfs(out, 9.2, 11.2, false) <= NOISE_OUT_MAX);
    }

    @Test
    public void theNoiseNeverComesOutOverMinus50() {
        // Your voice 20 dB under the target, over noise at -60 dBFS: raising
        // the voice all the way would bring the noise to -40.
        short[] in = pcm(voice(12, -45, -60, 9));
        MicLevel level = new MicLevel(RATE);
        short[] out = run(level, in, silence(2 * in.length));
        assertTrue(level.maxGainDb() > 5);
        // Between the bursts, past their 20 ms fades.
        assertTrue("noise out at " + dbfs(out, 3, 12, false),
                dbfs(out, 3, 12, false) <= NOISE_OUT_MAX);
    }

    @Test
    public void aNoiseRisingMidCallIsRaisedForUnder6Seconds() {
        // You walk out into a street: the noise rises from -80 to -55 dBFS.
        double[] quiet = voice(8, -40, -80, 16);
        double[] street = voice(8, -40, -55, 17);
        double[] x = new double[quiet.length + street.length];
        System.arraycopy(quiet, 0, x, 0, quiet.length);
        System.arraycopy(street, 0, x, quiet.length, street.length);
        short[] in = pcm(x);
        MicLevel level = new MicLevel(RATE);
        short[] out = run(level, in, silence(2 * in.length));
        assertTrue(dbfs(out, 4, 8, false) < -60);
        // The floor's window is 5 s; then the gain falls at 60 dB a second.
        assertTrue("noise out at " + dbfs(out, 13.6, 16, false),
                dbfs(out, 13.6, 16, false) <= NOISE_OUT_MAX);
    }

    @Test
    public void noRaisedSampleGoesPastMinus1dBFS() {
        double[] x = voice(10, -40, -80, 10);
        // A knock at 8 s: 5 ms peaking at -6 dBFS, under -1 dBFS as it came.
        for (int i = 8 * RATE; i < 8 * RATE + RATE / 200; i++) {
            x[i] = amplitude(-6) * Math.sin(2 * Math.PI * 1000 * i / RATE);
        }
        short[] in = pcm(x);
        MicLevel level = new MicLevel(RATE);
        short[] out = run(level, in, silence(2 * in.length));
        for (int i = 0; i < out.length; i++) {
            assertTrue("sample " + i, Math.abs(out[i]) <= LIMIT);
            // Never lowered.
            assertTrue("sample " + i, Math.abs(out[i]) >= Math.abs(in[i]));
        }
        // And the gain comes back after the knock: it was 15 dB before, the
        // knock let 5 dB through.
        assertTrue(level.gainDb() > 13);
    }

    @Test
    public void aSoundAlreadyPastMinus1dBFSIsNotLowered() {
        // The reporter's left side peaked at 0.0 dB (#198).
        double[] x = voice(6, -40, -80, 11);
        x[5 * RATE] = 32767;
        short[] in = pcm(x);
        short[] out = run(new MicLevel(RATE), in, silence(2 * in.length));
        assertEquals(32767, out[5 * RATE]);
    }

    @Test
    public void theGainRisesNoFasterThan6dBASecond() {
        short[] in = pcm(voice(10, -45, -80, 12));
        double[] gains = new double[in.length / BLOCK];
        run(new MicLevel(RATE), in, silence(2 * in.length), gains);
        double step = RISE_PER_S * BLOCK / RATE;
        for (int b = 1; b < gains.length; b++) {
            assertTrue("block " + b, gains[b] - gains[b - 1] <= step + 1e-9);
        }
        assertTrue(gains[gains.length - 1] > 15);
    }

    @Test
    public void aVeryQuietVoiceIsRaisedBy18dBAtMost() {
        short[] in = pcm(voice(10, -55, -88, 20));
        MicLevel level = new MicLevel(RATE);
        short[] out = run(level, in, silence(2 * in.length));
        assertEquals(MAX_GAIN, level.maxGainDb(), 0.01);
        assertEquals(-55 + MAX_GAIN, dbfs(out, 5, 10, true), 1);
    }

    @Test
    public void aSoundUnderMinus60IsNotTakenForYourVoice() {
        // A television across the room, in a quiet one.
        short[] in = pcm(voice(10, -65, -88, 21));
        MicLevel level = new MicLevel(RATE);
        assertArrayEquals(in, run(level, in, silence(2 * in.length)));
        assertEquals(0, level.speechBlocks());
    }

    /**
     * [seconds] of speech on speaker in a room: sentences of 3 s, each
     * syllables of 200 ms with 40 ms between, then 1 s of quiet; the room's
     * echo of each syllable 6 dB under it, dying away 60 dB in 0.3 s, so it
     * fills the gaps between them (review, 2026-12-12). The voice at
     * [voiceDbfs] inside its syllables, over noise at [noiseDbfs].
     */
    private static double[] inARoom(double seconds, double voiceDbfs, double noiseDbfs, long seed) {
        int n = (int) (RATE * seconds);
        double[] x = noise(n, noiseDbfs, seed);
        java.util.Random r = new java.util.Random(seed + 1);
        double peak = amplitude(voiceDbfs) / Math.sqrt(5 / 2.0);
        double echo = amplitude(voiceDbfs - 6);
        double sinceSyllable = Double.POSITIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            if (syllable(i)) {
                double v = 0;
                for (int h = 1; h <= 5; h++) {
                    v += Math.sin(2 * Math.PI * 180 * h * i / RATE + h);
                }
                x[i] += peak * v;
                sinceSyllable = 0;
            } else {
                sinceSyllable += 1.0 / RATE;
            }
            // The echo is there through the syllables too, under them.
            x[i] += echo * Math.pow(10, -200 * Math.min(sinceSyllable, 1) / 20) * r.nextGaussian();
        }
        return x;
    }

    /** Whether sample [i] of inARoom is inside a syllable. */
    private static boolean syllable(int i) {
        int inSentence = i % (4 * RATE);
        return inSentence < 3 * RATE && inSentence % (RATE * 24 / 100) < RATE / 5;
    }

    @Test
    public void onSpeakerInARoomTheGainHoldsThroughEachSentence() {
        short[] in = pcm(inARoom(24, -40, -75, 18));
        double[] gains = new double[in.length / BLOCK];
        run(new MicLevel(RATE), in, silence(2 * in.length), gains);
        // The gain over the blocks wholly inside a syllable, from 8 s on.
        java.util.List<Double> spoken = new java.util.ArrayList<>();
        for (int b = 8 * RATE / BLOCK; b < gains.length; b++) {
            if (syllable(b * BLOCK) && syllable(b * BLOCK + BLOCK - 1)) {
                spoken.add(gains[b]);
            }
        }
        java.util.Collections.sort(spoken);
        double median = spoken.get(spoken.size() / 2);
        assertTrue("median " + median, median > 12);
        int under = 0;
        for (double g : spoken) {
            if (g < median - 3) {
                under++;
            }
        }
        // With the floor's window at 2 s, 30% of them.
        assertTrue(under + " of " + spoken.size(), under * 20 <= spoken.size());
    }

    @Test
    public void aCoughDoesNotKeepYourVoiceDownAfterIt() {
        double[] x = voice(12, -40, -80, 19);
        // A cough at 8.1 s, 150 ms at -16 dBFS (review, 2026-12-12).
        double[] cough = noise(RATE * 15 / 100, -16, 20);
        System.arraycopy(cough, 0, x, RATE * 81 / 10, cough.length);
        short[] in = pcm(x);
        double[] gains = new double[in.length / BLOCK];
        run(new MicLevel(RATE), in, silence(2 * in.length), gains);
        double before = gains[RATE * 8 / BLOCK];
        assertTrue("before " + before, before > 13);
        // Half a second after it ends.
        double after = gains[(int) (8.75 * RATE) / BLOCK];
        assertTrue("before " + before + ", after " + after, after >= before - 3);
    }

    @Test
    public void aLimitersCutDoesNotStepAtTheBlocksStart() {
        double[] x = voice(9, -40, -80, 21);
        // A knock mid-block, inside a burst: 8.1 s is a block's start.
        int knock = RATE * 81 / 10 + BLOCK / 2;
        for (int i = knock; i < knock + RATE / 200; i++) {
            x[i] = amplitude(-6) * Math.sin(2 * Math.PI * 1000 * i / RATE);
        }
        short[] in = pcm(x);
        short[] out = run(new MicLevel(RATE), in, silence(2 * in.length));
        // The gain sample by sample up to the knock, from the block before:
        // 10 dB taken off over 480 samples is 0.02 dB a sample, a step at the
        // block's start all 10 at once. Samples near zero say little of it.
        double last = Double.NaN;
        int lastAt = 0;
        for (int i = knock - BLOCK; i < knock; i++) {
            if (Math.abs(in[i]) < 100) {
                continue;
            }
            double g = 20 * Math.log10((double) out[i] / in[i]);
            if (!Double.isNaN(last)) {
                assertTrue("sample " + i + ": " + last + " to " + g + " dB",
                        Math.abs(g - last) < 0.1 + 0.05 * (i - lastAt));
            }
            last = g;
            lastAt = i;
        }
        assertTrue("gain at the knock " + last, last < 6);
    }

    @Test
    public void aCallMovedToALouderMicrophoneIsLearntAgain() {
        MicLevel level = new MicLevel(RATE);
        run(level, pcm(voice(8, -40, -80, 22)), silence(2 * 8 * RATE));
        double was = level.gainDb();
        assertTrue(was > 10);
        level.relearn();
        // The earpiece gives your voice as loud as the Honor's.
        short[] in = pcm(voice(4, -22, -75, 23));
        short[] out = run(level, in, silence(2 * in.length));
        // No step: the first block's gain starts where it was.
        int first = 0;
        while (Math.abs(in[first]) < 100) {
            first++;
        }
        assertTrue(first < BLOCK);
        assertEquals(was, 20 * Math.log10((double) out[first] / in[first]), 1);
        // Then back to 0 dB, sample for sample, from the next block on.
        for (int i = BLOCK; i < in.length; i++) {
            assertEquals("sample " + i, in[i], out[i]);
        }
        // The report's figures are the whole recording's.
        assertEquals(was, level.maxGainDb(), 3);
    }

    /** The other side's voice as their copy brings it, mono: [words] of
     *  240 ms at -20 dBFS, [pause] seconds between them, none after the last. */
    private static double[] theirWords(int words, double pause) {
        int word = RATE * 24 / 100;
        int gap = (int) Math.round(pause * RATE);
        double[] x = new double[words * (word + gap) - gap];
        double peak = amplitude(-20) / Math.sqrt(5 / 2.0);
        for (int w = 0; w < words; w++) {
            for (int i = w * (word + gap); i < w * (word + gap) + word; i++) {
                double v = 0;
                for (int h = 1; h <= 5; h++) {
                    v += Math.sin(2 * Math.PI * 140 * h * i / RATE + h);
                }
                x[i] = peak * v;
            }
        }
        return x;
    }

    /** [a] then [b]. */
    private static double[] then(double[] a, double[] b) {
        double[] x = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, x, a.length, b.length);
        return x;
    }

    @Test
    public void aQuickReplyAtTheEarIsRaisedFromNearItsStart() {
        MicLevel level = new MicLevel(RATE);
        run(level, pcm(voice(8, -40, -80, 25)), silence(2 * 8 * RATE));
        double learned = level.gainDb();
        assertTrue(learned > 10);
        // They talk for 2 s, 60 ms between their words. At the ear none of
        // it comes into your microphone; you answer 0.1 s after they stop.
        double[] talk = theirWords(7, 0.06);
        double[] mine = then(noise(talk.length + RATE / 10, -80, 26), voice(2, -40, -80, 27));
        short[] theirs = stereo(pcm(java.util.Arrays.copyOf(talk, mine.length)));
        double[] gains = new double[mine.length / BLOCK];
        run(level, pcm(mine), theirs, gains);
        // Held while they talk, between their words too: your noise does
        // not rise and fall with them.
        int stopped = talk.length / BLOCK;
        for (int b = 0; b < stopped; b++) {
            assertEquals("block " + b, 0, gains[b], 0);
        }
        // The hold ends at 0.1 s: its fifth quiet block (0.02 s summed five
        // times compared with no margin made it the sixth).
        assertEquals(0, gains[stopped + 3], 0);
        assertTrue("gain " + gains[stopped + 4], gains[stopped + 4] > 0);
        // Your reply raised 0.35 s after they stopped, where a hold of 0.4 s
        // and its 0.2 s back left it as it came.
        assertTrue("gain " + gains[stopped + 17] + " of " + learned, gains[stopped + 17] >= learned - 3);
    }

    @Test
    public void onSpeakerAReplyInsideTheirEchoWaitsForTheWholeHold() {
        MicLevel level = new MicLevel(RATE);
        run(level, pcm(voice(8, -40, -80, 28)), silence(2 * 8 * RATE));
        double learned = level.gainDb();
        assertTrue(learned > 10);
        // Their voice comes into your microphone 60 ms after their copy, at
        // -45 dBFS, and the room echoes it 6 dB under, dying away 60 dB in
        // 0.3 s. They pause once for 0.3 s, long enough for the echo to die
        // and your microphone to go quiet: that quiet is theirs, and must not
        // end a hold after their next words. You answer 0.1 s after they
        // stop, inside the echo.
        double[] talk = then(then(theirWords(3, 0.06), new double[RATE * 3 / 10]), theirWords(4, 0.06));
        double[] mine = then(noise(talk.length + RATE / 10, -80, 29), voice(2, -40, -80, 30));
        int lag = RATE * 6 / 100;
        java.util.Random r = new java.util.Random(31);
        double since = Double.POSITIVE_INFINITY;
        for (int i = lag; i < mine.length; i++) {
            boolean on = i - lag < talk.length && talk[i - lag] != 0;
            since = on ? 0 : since + 1.0 / RATE;
            if (on) {
                mine[i] += talk[i - lag] * Math.pow(10, -25 / 20.0);
            }
            mine[i] += amplitude(-51) * Math.pow(10, -200 * Math.min(since, 1) / 20) * r.nextGaussian();
        }
        short[] in = pcm(mine);
        short[] theirs = stereo(pcm(java.util.Arrays.copyOf(talk, mine.length)));
        double[] gains = new double[mine.length / BLOCK];
        short[] out = run(level, in, theirs, gains);
        // Their voice in your microphone untouched, past their first block.
        for (int i = BLOCK + lag; i < talk.length + lag; i++) {
            if (talk[i - lag] != 0) {
                assertEquals("sample " + i, in[i], out[i]);
            }
        }
        // Nor anything after while your reply, begun in their echo, keeps
        // your microphone from going quiet: its first pause, 0.35 s after
        // they stopped, ends the hold. A hold of 0.1 s would have raised it
        // from 0.1 s.
        int stopped = talk.length;
        for (int i = stopped; i < stopped + (int) (0.34 * RATE); i++) {
            assertEquals("sample " + i, in[i], out[i]);
        }
        // Then your reply is.
        assertTrue(gains[(stopped + RATE) / BLOCK] >= learned - 3);
    }

    @Test
    public void theirCopyWaitingBehindYourMicrophoneStillHoldsTheirVoice() {
        MicLevel level = new MicLevel(RATE);
        run(level, pcm(voice(8, -40, -80, 32)), silence(2 * 8 * RATE));
        assertTrue(level.gainDb() > 10);
        // They talk: their voice reaches your microphone 60 ms after the
        // mixer gave it, but their copy is read 150 ms after: it waits
        // behind the microphone, which paces the reads. What waits is known.
        double[] talk = theirWords(7, 0.06);
        int lag = RATE * 6 / 100;
        int wait = RATE * 15 / 100;
        double[] mine = noise(talk.length + RATE, -80, 33);
        for (int i = lag; i < mine.length; i++) {
            if (i - lag < talk.length) {
                mine[i] += talk[i - lag] * Math.pow(10, -25 / 20.0);
            }
        }
        double[] seen = new double[mine.length];
        System.arraycopy(talk, 0, seen, wait, Math.min(talk.length, seen.length - wait));
        double[] ahead = new double[mine.length / BLOCK];
        for (int b = 0; b < ahead.length; b++) {
            // What has come past this block: the copy up to now.
            double most = 0;
            for (int c = (b + 1) * BLOCK; c + BLOCK <= (b + 1) * BLOCK + wait && c + BLOCK <= seen.length; c += BLOCK) {
                double sum = 0;
                for (int i = c; i < c + BLOCK; i++) {
                    sum += seen[i] * seen[i];
                }
                most = Math.max(most, sum / BLOCK);
            }
            ahead[b] = MicLevel.db(Math.sqrt(most));
        }
        short[] in = pcm(mine);
        short[] out = run(level, in, stereo(pcm(seen)), null, ahead);
        // Their voice in your microphone untouched.
        for (int i = lag; i < talk.length + lag; i++) {
            if (talk[i - lag] != 0) {
                assertEquals("sample " + i, in[i], out[i]);
            }
        }
    }

    @Test
    public void theirWordsReachingYourMicrophoneWithTheirCopyAreNotRaised() {
        MicLevel level = new MicLevel(RATE);
        run(level, pcm(voice(8, -40, -80, 34)), silence(2 * 8 * RATE));
        assertTrue(level.gainDb() > 10);
        // Their voice in your microphone at -45 dBFS as their copy brings it,
        // no later: in the same block. Their pauses, 0.3 s, let the gain all
        // the way back, and their words start mid-block (review, 2026-12-12:
        // the gain went down across the block, their first 10 ms raised).
        double[] talk = then(new double[BLOCK / 2], theirWords(4, 0.3));
        double[] mine = noise(talk.length + RATE, -80, 35);
        for (int i = 0; i < talk.length; i++) {
            mine[i] += talk[i] * Math.pow(10, -25 / 20.0);
        }
        short[] in = pcm(mine);
        short[] out = run(level, in, stereo(pcm(java.util.Arrays.copyOf(talk, mine.length))));
        for (int i = 0; i < talk.length; i++) {
            if (talk[i] != 0) {
                assertEquals("sample " + i, in[i], out[i]);
            }
        }
    }

    @Test
    public void aThumpBeforeYourFirstWordsDoesNotHoldYourVoiceDown() {
        MicLevel level = new MicLevel(RATE);
        // First at the ear, a voice the gain needs little for.
        run(level, pcm(voice(8, -30, -80, 36)), silence(2 * 8 * RATE));
        // Moved to the speaker: 0.1 s on, the phone set down makes a thump
        // of 40 ms at -12 dBFS, then your voice comes at -40 (review,
        // 2026-12-12: counted whole, the gain was +4.8 dB 4 s on, against
        // +15.6, simulated). A thump in the first block would be the
        // floor, not speech.
        level.relearn();
        double[] x = then(noise(RATE / 5, -80, 41), voice(8, -40, -80, 37));
        double[] thump = noise(RATE / 25, -12, 38);
        for (int i = 0; i < thump.length; i++) {
            x[RATE / 10 + i] += thump[i];
        }
        short[] in = pcm(x);
        double[] gains = new double[in.length / BLOCK];
        run(level, in, silence(2 * in.length), gains);
        double learned = gains[gains.length - 1];
        assertTrue("learnt " + learned, learned > 13);
        assertTrue("at 4 s " + gains[4 * RATE / BLOCK], gains[4 * RATE / BLOCK] >= learned - 3);
    }

    @Test
    public void aReplyQuickerThanATenthOfASecondIsRaisedSoon() {
        MicLevel level = new MicLevel(RATE);
        run(level, pcm(voice(8, -40, -80, 39)), silence(2 * 8 * RATE));
        double learned = level.gainDb();
        assertTrue(learned > 10);
        // You answer 40 ms after they stop, at the ear: the block at 0.1 s
        // is your voice. The quiet before it ends the hold, as it would if
        // it came at 0.1 s (review, 2026-12-12: asking for the block at
        // 0.1 s quiet held the reply until its first pause, 0.3 s here).
        double[] talk = theirWords(7, 0.06);
        double[] mine = then(noise(talk.length + RATE * 4 / 100, -80, 40), voice(2, -40, -80, 42));
        short[] theirs = stereo(pcm(java.util.Arrays.copyOf(talk, mine.length)));
        double[] gains = new double[mine.length / BLOCK];
        run(level, pcm(mine), theirs, gains);
        int stopped = talk.length / BLOCK;
        assertTrue("gain " + gains[stopped + 15] + " of " + learned, gains[stopped + 15] >= learned - 3);
    }

    @Test
    public void aVoiceThatDropsIsFollowedWithinSeconds() {
        // A normal "hello" at -20 dBFS, then a whisper at -45: the Honor,
        // 2026-12-12. A running mean of power held the gain at +3.1 dB at
        // most over the 15 s of the whisper; the 3 s window lets the hello
        // go (+14.6 dB 6 s on, simulated).
        double[] x = then(voice(4, -20, -80, 43), voice(14, -45, -80, 44));
        short[] in = pcm(x);
        double[] gains = new double[in.length / BLOCK];
        run(new MicLevel(RATE), in, silence(2 * in.length), gains);
        assertEquals(0, gains[4 * RATE / BLOCK - 1], 0);
        double at6 = gains[10 * RATE / BLOCK];
        assertTrue("6 s into the whisper " + at6, at6 >= 12);
    }

    @Test
    public void yourVoiceBackFromAWhisperIsHeldUnderTheLimitAndLeftWithin3Seconds() {
        // A normal voice, a whisper long enough to be raised, then the
        // normal voice again: a known limit, raised for a while (+10.7 dB a
        // second on, simulated), never past -1 dBFS, and under 1 dB 3 s on.
        double[] x = then(then(voice(4, -20, -80, 43), voice(10, -45, -80, 44)), voice(5, -20, -80, 45));
        short[] in = pcm(x);
        double[] gains = new double[in.length / BLOCK];
        short[] out = run(new MicLevel(RATE), in, silence(2 * in.length), gains);
        int back = 14 * RATE / BLOCK;
        assertTrue("whisper " + gains[back - 1], gains[back - 1] > 15);
        for (int i = back * BLOCK; i < out.length; i++) {
            assertTrue("sample " + i + " " + out[i], Math.abs(out[i]) <= MicLevel.LIMIT);
        }
        double atThree = gains[back + 3 * RATE / BLOCK];
        assertTrue("3 s back " + atThree, atThree <= 1);
    }

    @Test
    public void whatWaitsOfTheirSideIsReadAsTheLoudestOfIt() {
        short[] ring = new short[4000];
        // 2500 samples waiting from 3900, round the ring's end: a block of
        // 1920, then 580, loud from the block's end on.
        for (int i = 1920; i < 2500; i++) {
            ring[(3900 + i) % ring.length] = 10_000;
        }
        assertEquals(MicLevel.db(10_000), MicLevel.loudest(ring, 3900, 2500, 1920), 1e-9);
        // Under 1 ms of stereo at the end says nothing: 30 samples.
        assertEquals(-120, MicLevel.loudest(ring, 3900, 1950, 1920), 0);
        assertEquals(-120, MicLevel.loudest(ring, 3900, 0, 1920), 0);
    }

    @Test
    public void aResetGoesBackTo0dB() {
        MicLevel level = new MicLevel(RATE);
        run(level, pcm(voice(8, -40, -80, 13)), silence(2 * 8 * RATE));
        assertTrue(level.gainDb() > 10);
        level.reset();
        assertEquals(0, level.gainDb(), 0);
        // And what it learned is gone: a loud voice now is left alone.
        short[] loud = pcm(voice(4, -20, -75, 14));
        assertArrayEquals(loud, run(level, loud, silence(2 * loud.length)));
    }

    @Test
    public void aNoisyRoomWithNoVoiceIsNotRaisedAndSaysSo() {
        // Noise over -60 dBFS: only rising 10 dB over it makes a voice.
        short[] in = pcm(noise(6 * RATE, -55, 15));
        MicLevel level = new MicLevel(RATE);
        assertArrayEquals(in, run(level, in, silence(2 * in.length)));
        assertEquals(0, level.speechBlocks());
        assertEquals(-120, level.speechInDb(), 0);
        assertEquals(0, level.speechGainDb(), 0);
        assertEquals(0, level.maxGainDb(), 0);
    }
}
