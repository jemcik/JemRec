package com.jemcik.jemrec.shell;

import static com.jemcik.jemrec.shell.LagSearchTest.echo;
import static com.jemcik.jemrec.shell.LagSearchTest.noise;
import static com.jemcik.jemrec.shell.LagSearchTest.plus;
import static com.jemcik.jemrec.shell.LagSearchTest.talker;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import org.junit.Test;

/**
 * EchoLineUp: their side delayed onto their voice in your microphone (or
 * yours onto theirs), moved where it goes unheard. The calls are made of
 * LagSearchTest's talker at 48 kHz, their voice back in your microphone as
 * on the Honor's earpiece: 74 ms late, upside down, 14 dB under
 * (2026-12-15).
 */
public class EchoLineUpTest {

    private static final int RATE = EchoLineUp.RATE;
    private static final int FRAMES = 960;
    private static final int HONOR = (int) Math.round(73.98 * RATE / 1000);

    /** Their side, talking in turns: 3 s on, 1.5 s off. */
    private static double[] theirTurns(int n, long seed) {
        double[] voice = talker(n, -20, seed, RATE);
        for (int i = 0; i < n; i++) {
            if (i % (RATE * 9 / 2) >= RATE * 3) {
                voice[i] = 0;
            }
        }
        return voice;
    }

    /** What went into the file. */
    private static final class Written {
        final short[] mine;
        final short[] theirs;

        Written(int n) {
            mine = new short[n];
            theirs = new short[2 * n];
        }
    }

    private static short clip(double v) {
        return (short) Math.max(-32768, Math.min(32767, Math.round(v)));
    }

    /** Frames [from] to [to] of a call through [up], read by read. */
    private static void run(EchoLineUp up, double[] mic, double[] copy, int from, int to, Written out) {
        short[] mine = new short[FRAMES];
        short[] theirs = new short[2 * FRAMES];
        for (int at = from; at + FRAMES <= to; at += FRAMES) {
            for (int i = 0; i < FRAMES; i++) {
                mine[i] = clip(mic[at + i]);
                theirs[2 * i] = clip(copy[at + i]);
                theirs[2 * i + 1] = clip(copy[at + i] * 0.9);
            }
            up.feed(mine, true, theirs, FRAMES);
            up.apply(mine, theirs, FRAMES);
            System.arraycopy(mine, 0, out.mine, at, FRAMES);
            System.arraycopy(theirs, 0, out.theirs, 2 * at, 2 * FRAMES);
        }
    }

    private static Written run(EchoLineUp up, double[] mic, double[] copy) {
        Written out = new Written(mic.length);
        run(up, mic, copy, 0, mic.length, out);
        return out;
    }

    private static EchoLineUp inPlace() {
        return new EchoLineUp(RATE, Runnable::run);
    }

    @Test
    public void theirSideLandsOnItsEchoToTheFrame() {
        int n = 20 * RATE;
        double[] copy = theirTurns(n, 1);
        double[] mic = plus(echo(copy, 73.98, 14, true, RATE), noise(n, -60, 2));
        EchoLineUp up = inPlace();
        Written out = run(up, mic, copy);
        assertEquals(1, up.moves());
        assertEquals(0, up.forced());
        assertEquals(HONOR * 1000.0 / RATE, up.appliedMs(), 1000.0 / RATE);
        assertTrue(up.upsideDown());
        assertEquals(73.98, up.lastFoundMs(), 0.1);
        // Lined up from their first turn: 2 s of history, three searches.
        assertTrue("at " + up.firstMovedS(), up.firstMovedS() > 2 && up.firstMovedS() < 7);
        // From then on their side is their copy as captured, that much later,
        // each channel; your side untouched.
        int lag = (int) Math.round(up.appliedMs() * RATE / 1000);
        int after = (int) (up.firstMovedS() * RATE) + FRAMES;
        for (int i = after; i < n; i++) {
            assertEquals("frame " + i, clip(copy[i - lag]), out.theirs[2 * i]);
            assertEquals("frame " + i, clip(copy[i - lag] * 0.9), out.theirs[2 * i + 1]);
            assertEquals(clip(mic[i]), out.mine[i]);
        }
        assertNotNull(up.takeNote());
        assertNull("said once", up.takeNote());
    }

    @Test
    public void theMoveWaitsForQuietAcrossAllItRepeats() {
        // Their voice ends; the next 20 ms is quiet, but the 74 ms before it
        // still holds their last word: moved there, the word is heard twice
        // (CallVault moves at a quiet 20 ms). Not before 74 ms + 20 ms of quiet.
        EchoLineUp.DelayLine line = new EchoLineUp.DelayLine(1, EchoLineUp.MAX_THEIRS);
        short[] block = new short[FRAMES];
        java.util.Arrays.fill(block, (short) 3000);
        line.process(block, FRAMES);
        line.moveTo(HONOR);
        java.util.Arrays.fill(block, (short) 0);
        int quiet = 0;
        while (line.applied == 0) {
            java.util.Arrays.fill(block, (short) 0);
            line.process(block, FRAMES);
            quiet += FRAMES;
            for (short v : block) {
                assertEquals("nothing of the loud block played again", 0, v);
            }
        }
        assertTrue("quiet for " + quiet, quiet >= HONOR + FRAMES);
        assertTrue("quiet for " + quiet, quiet < HONOR + 3 * FRAMES);
        assertFalse(line.wasForced);
    }

    @Test
    public void everyWordIsWrittenOnceAcrossAMove() {
        // Words with pauses between: whichever way the delay moves, each is
        // in the file once and whole.
        int n = 6 * RATE;
        short[] in = new short[n];
        for (int w = 0; w < 10; w++) {
            for (int i = 0; i < RATE / 4; i++) {
                in[w * RATE / 2 + RATE / 10 + i] = (short) (w + 1000);
            }
        }
        for (int[] move : new int[][] {{0, HONOR}, {HONOR, 0}, {HONOR, 4800}, {9600, 2000}}) {
            EchoLineUp.DelayLine line = new EchoLineUp.DelayLine(1, EchoLineUp.MAX_THEIRS);
            line.moveTo(move[0]);
            short[] out = new short[n];
            short[] block = new short[FRAMES];
            for (int at = 0; at < n; at += FRAMES) {
                if (at == 2 * RATE + 2 * FRAMES) {
                    line.moveTo(move[1]); // mid-word
                }
                System.arraycopy(in, at, block, 0, FRAMES);
                line.process(block, FRAMES);
                System.arraycopy(block, 0, out, at, FRAMES);
            }
            assertEquals(move[1], line.applied);
            int[] heard = new int[10];
            for (short v : out) {
                if (v >= 1000) {
                    heard[v - 1000]++;
                }
            }
            for (int w = 0; w < 10 && (w + 1) * RATE / 2 + move[1] < n; w++) {
                assertEquals(move[0] + " to " + move[1] + ", word " + w, RATE / 4, heard[w]);
            }
        }
    }

    @Test
    public void withNoQuietTheMoveIsMadeAfterTenSecondsFaded() {
        EchoLineUp.DelayLine line = new EchoLineUp.DelayLine(1, EchoLineUp.MAX_THEIRS);
        short[] block = new short[FRAMES];
        double[] hum = new double[FRAMES];
        line.moveTo(HONOR);
        // Quiet first: the ring is silence, so the first move is made at once.
        line.process(new short[FRAMES], FRAMES);
        assertEquals(HONOR, line.applied);
        line.moveTo(2 * HONOR);
        int frames = 0;
        int previous = 0;
        int phase = 0;
        while (line.applied != 2 * HONOR) {
            for (int i = 0; i < FRAMES; i++, phase++) {
                hum[i] = 8000 * Math.sin(2 * Math.PI * 200 * phase / RATE);
                block[i] = (short) Math.round(hum[i]);
            }
            line.process(block, FRAMES);
            frames += FRAMES;
            for (short v : block) {
                // A 200 Hz hum moves 105 a sample at most: a jump would click.
                assertTrue("from " + previous + " to " + v, Math.abs(v - previous) <= 8000 * 2 * Math.PI * 200 / RATE + 60);
                previous = v;
            }
        }
        assertTrue(line.wasForced);
        assertTrue("after " + frames, frames >= EchoLineUp.FORCE_AFTER && frames < EchoLineUp.FORCE_AFTER + 2 * FRAMES);
    }

    @Test
    public void theirVoiceHeardBeforeItsCopyDelaysYourSide() {
        // Their copy read late, waiting in the capture: the microphone has
        // their voice 40 ms before it (the emulators read up to 90).
        int n = 16 * RATE;
        double[] copy = theirTurns(n, 3);
        double[] mic = plus(echo(copy, -40, 14, false, RATE), noise(n, -60, 4));
        EchoLineUp up = inPlace();
        Written out = run(up, mic, copy);
        assertEquals(-40, up.appliedMs(), 1000.0 / RATE);
        assertEquals(-40, up.lastFoundMs(), 0.1);
        int lag = (int) Math.round(-up.appliedMs() * RATE / 1000);
        int after = (int) (up.firstMovedS() * RATE) + FRAMES;
        for (int i = after; i < n; i++) {
            assertEquals(clip(mic[i - lag]), out.mine[i]);
            assertEquals(clip(copy[i]), out.theirs[2 * i]);
        }
    }

    @Test
    public void underTwentyMsNothingMoves() {
        // The Honor's speaker: 4.4 ms, heard as one voice.
        int n = 16 * RATE;
        double[] copy = theirTurns(n, 5);
        double[] mic = plus(echo(copy, 4.4, 4, false, RATE), noise(n, -60, 6));
        EchoLineUp up = inPlace();
        Written out = run(up, mic, copy);
        assertEquals(0, up.moves());
        assertTrue(up.searched() > 5);
        assertEquals(0, up.found());
        assertTrue(Double.isNaN(up.lastFoundMs()));
        for (int i = 0; i < n; i++) {
            assertEquals(clip(copy[i]), out.theirs[2 * i]);
        }
    }

    @Test
    public void noEchoNothingMoves() {
        // A headset: you and your room, talking over them now and then.
        int n = 16 * RATE;
        double[] copy = theirTurns(n, 7);
        double[] mic = plus(talker(n, -26, 8, RATE), noise(n, -55, 9));
        EchoLineUp up = inPlace();
        run(up, mic, copy);
        // A search now and then finds two voices alike at some lag (3 of 13
        // here; 7 of 6048 with the Mac's own speech voices, 2026-12-15): never
        // the same one in four of five searches, as an echo is.
        assertTrue(up.searched() > 10);
        assertEquals(0, up.moves());
    }

    @Test
    public void yourVoiceOverTheirsLinesUpStill() {
        int n = 20 * RATE;
        double[] copy = theirTurns(n, 10);
        double[] mic = plus(echo(copy, 73.98, 14, true, RATE), talker(n, -26, 11, RATE), noise(n, -60, 12));
        EchoLineUp up = inPlace();
        run(up, mic, copy);
        assertEquals(HONOR * 1000.0 / RATE, up.appliedMs(), 1000.0 / RATE);
    }

    @Test
    public void aRouteChangeGoesBackToNoneAndLearnsAgain() {
        int n = 30 * RATE;
        double[] copy = theirTurns(n, 13);
        // The earpiece for 12 s, then the speaker: 4.4 ms, then the earpiece again.
        double[] ear = echo(copy, 73.98, 14, true, RATE);
        double[] speaker = echo(copy, 4.4, 4, false, RATE);
        double[] mic = noise(n, -60, 14);
        for (int i = 0; i < n; i++) {
            mic[i] += i < 12 * RATE || i >= 21 * RATE ? ear[i] : speaker[i];
        }
        EchoLineUp up = inPlace();
        Written out = new Written(n);
        run(up, mic, copy, 0, 12 * RATE, out);
        assertEquals(HONOR * 1000.0 / RATE, up.appliedMs(), 1000.0 / RATE);
        up.relearn();
        run(up, mic, copy, 12 * RATE, 21 * RATE, out);
        assertEquals("back as captured on the speaker", 0, up.appliedMs(), 0);
        up.relearn();
        run(up, mic, copy, 21 * RATE, n, out);
        assertEquals(HONOR * 1000.0 / RATE, up.appliedMs(), 1000.0 / RATE);
        assertEquals(3, up.moves());
    }

    @Test
    public void aSearchAskedBeforeARestartIsDropped() {
        int n = 12 * RATE;
        double[] copy = theirTurns(n, 15);
        double[] mic = plus(echo(copy, 73.98, 14, true, RATE), noise(n, -60, 16));
        List<Runnable> held = new ArrayList<>();
        EchoLineUp up = new EchoLineUp(RATE, held::add);
        Written out = new Written(n);
        run(up, mic, copy, 0, 3 * RATE, out);
        assertEquals("one search asked", 1, held.size());
        up.relearn();
        held.remove(0).run();
        run(up, mic, copy, 3 * RATE, 3 * RATE + FRAMES, out);
        assertEquals("its answer was for before", 0, up.searched());
    }

    @Test
    public void aSearchStillRunningSkipsTheNextSecond() {
        int n = 6 * RATE;
        double[] copy = theirTurns(n, 17);
        double[] mic = echo(copy, 73.98, 14, true, RATE);
        List<Runnable> held = new ArrayList<>();
        EchoLineUp up = new EchoLineUp(RATE, held::add);
        run(up, mic, copy);
        assertEquals("not queued behind the one running", 1, held.size());
    }

    @Test
    public void withoutTheMicrophoneTheSearchWaitsAndTheDelayStays() {
        int n = 20 * RATE;
        double[] copy = theirTurns(n, 18);
        double[] mic = plus(echo(copy, 73.98, 14, true, RATE), noise(n, -60, 19));
        int[] asked = new int[1];
        EchoLineUp up = new EchoLineUp(RATE, task -> {
            asked[0]++;
            task.run();
        });
        Written out = new Written(n);
        run(up, mic, copy, 0, 10 * RATE, out);
        int before = asked[0];
        double lined = up.appliedMs();
        short[] mine = new short[FRAMES];
        short[] theirs = new short[2 * FRAMES];
        for (int at = 10 * RATE; at < 15 * RATE; at += FRAMES) {
            up.feed(mine, false, theirs, FRAMES);
            up.apply(mine, theirs, FRAMES);
        }
        assertEquals(before, asked[0]);
        assertEquals(lined, up.appliedMs(), 0);
    }

    @Test
    public void aFailedSearchLeavesEverythingAsItIsAndIsSaidOnce() {
        int n = 6 * RATE;
        double[] copy = theirTurns(n, 20);
        double[] mic = echo(copy, 73.98, 14, true, RATE);
        EchoLineUp up = new EchoLineUp(RATE, task -> {
            throw new RejectedExecutionException("gone");
        });
        Written out = run(up, mic, copy);
        assertNotNull(up.failure());
        String note = up.takeFailure();
        assertNotNull(note);
        assertTrue(note, note.contains("failed"));
        assertNull("said once", up.takeFailure());
        assertNull(up.takeNote());
        assertEquals(0, up.moves());
        for (int i = 0; i < n; i++) {
            assertEquals(clip(copy[i]), out.theirs[2 * i]);
        }
    }

    @Test
    public void aFailedSearchStillTakesTheDelayBackOnARouteChange() {
        // No search after the failure; but a lag kept from the earpiece would
        // put their voice 74 ms off its copy on the speaker.
        int n = 24 * RATE;
        double[] copy = theirTurns(n, 21);
        double[] mic = plus(echo(copy, 73.98, 14, true, RATE), noise(n, -60, 22));
        boolean[] reject = new boolean[1];
        int[] asked = new int[1];
        EchoLineUp up = new EchoLineUp(RATE, task -> {
            if (reject[0]) {
                throw new RejectedExecutionException("gone");
            }
            asked[0]++;
            task.run();
        });
        Written out = new Written(n);
        run(up, mic, copy, 0, 12 * RATE, out);
        assertEquals(HONOR * 1000.0 / RATE, up.appliedMs(), 1000.0 / RATE);
        reject[0] = true;
        run(up, mic, copy, 12 * RATE, 14 * RATE, out);
        assertNotNull(up.failure());
        int searchedThen = up.searched();
        up.relearn();
        run(up, mic, copy, 14 * RATE, n, out);
        assertEquals("back as captured", 0, up.appliedMs(), 0);
        assertEquals(2, up.moves());
        assertEquals("no search after it", searchedThen, up.searched());
    }

    @Test
    public void aNewCaptureDropsWhatTheLastLeftInTheDelay() {
        // The last capture's end, held back by the delay, is never written:
        // the new capture starts with its own first frame, at no delay.
        int n = 12 * RATE;
        double[] copy = theirTurns(n, 23);
        double[] mic = plus(echo(copy, 73.98, 14, true, RATE), noise(n, -60, 24));
        EchoLineUp up = inPlace();
        Written before = new Written(n);
        run(up, mic, copy, 0, 10 * RATE, before); // ends 1 s into their third turn
        assertEquals(HONOR * 1000.0 / RATE, up.appliedMs(), 1000.0 / RATE);
        up.cut();
        double[] fresh = theirTurns(2 * RATE, 25);
        double[] quiet = new double[2 * RATE];
        Written after = run(up, quiet, fresh);
        assertEquals(0, up.appliedMs(), 0);
        for (int i = 0; i < 2 * RATE; i++) {
            assertEquals("frame " + i, clip(fresh[i]), after.theirs[2 * i]);
        }
        assertEquals(0, up.targetMs(), 0);
    }

    @Test
    public void whileOneSideHasMovedAndTheOtherNotTheReportSaysTheTwoApart() {
        // Their side 74 ms later, then their voice heard 40 ms ahead, over a
        // hiss that keeps both sides from a quiet moment: nothing moves. Then
        // your side falls silent: yours moves, theirs still waits.
        int n = 12 * RATE;
        double[] copy = theirTurns(n, 26);
        EchoLineUp up = inPlace();
        run(up, plus(echo(copy, 73.98, 14, true, RATE), noise(n, -60, 27)), copy, 0, n, new Written(n));
        assertEquals(HONOR, up.appliedMs() * RATE / 1000, 1);
        double theirs = up.appliedMs();
        double[] hissy = plus(talker(n, -20, 28, RATE), noise(n, -30, 29));
        double[] ahead = plus(echo(hissy, -40, 14, true, RATE), noise(n, -60, 30));
        Written out = new Written(n);
        int at = 0;
        while (up.targetMs() >= 0 && at + FRAMES <= n) {
            run(up, ahead, hissy, at, at + FRAMES, out);
            at += FRAMES;
        }
        assertEquals(-40, up.targetMs(), 1000.0 / RATE);
        assertEquals(theirs, up.appliedMs(), 0);
        run(up, new double[n], hissy, at, at + 4 * FRAMES, out);
        assertEquals(theirs - 40, up.appliedMs(), 1e-9);
    }

    @Test(expected = IllegalArgumentException.class)
    public void onlyAtTheCapturesRate() {
        new EchoLineUp(44_100);
    }

    @Test
    public void aDelayPastTheRangeIsHeldToIt() {
        EchoLineUp.DelayLine line = new EchoLineUp.DelayLine(2, EchoLineUp.MAX_THEIRS);
        line.moveTo(EchoLineUp.MAX_THEIRS + 500);
        assertEquals(EchoLineUp.MAX_THEIRS, line.target);
        line.moveTo(-3);
        assertEquals(0, line.target);
    }
}
