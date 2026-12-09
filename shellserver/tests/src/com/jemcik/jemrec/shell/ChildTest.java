package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Child: one tool run as a child, capped, its pipes apart. Real processes,
 * each case one way a run can go on the phone.
 */
public class ChildTest {

    /** /bin/sh running [script]. */
    private static String[] sh(String script) {
        return new String[] {"/bin/sh", "-c", script};
    }

    private static long msSince(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000L;
    }

    @Test
    public void theExitAndBothPipesComeApart() {
        Child.Ran ran = Child.run(10_000, sh("echo out; echo err >&2; exit 3"));
        assertEquals(Integer.valueOf(3), ran.exit);
        assertEquals("out\n", ran.out);
        assertEquals("err\n", ran.err);
        assertNull(ran.failure);
        assertEquals("out\nerr\n", ran.both());
    }

    @Test
    public void theEnvironmentGivenReachesTheChildBesideItsOwn() {
        // A fresh recorder's settings and token ride here, never in its
        // command line (Launch).
        Child.Ran ran = Child.run(10_000, java.util.Map.of("JEMREC_TOKEN", "t0k3n"), sh("echo \"$JEMREC_TOKEN $HOME\""));
        assertEquals(Integer.valueOf(0), ran.exit);
        assertEquals("t0k3n " + System.getenv("HOME") + "\n", ran.out);
    }

    @Test
    public void morethanAPipeHoldsIsReadWhole() {
        // Past a pipe's 64 KiB: read only after the end, this waited for the
        // cap and gave nothing (1.16.1's review).
        long started = System.nanoTime();
        Child.Ran ran = Child.run(10_000, sh("head -c 200000 /dev/zero | tr '\\0' a"));
        assertEquals(Integer.valueOf(0), ran.exit);
        assertEquals(200_000, ran.out.length());
        assertTrue(msSince(started) + " ms", msSince(started) < 5_000);
    }

    @Test
    public void aChildPastItsCapIsEndedThen() {
        long started = System.nanoTime();
        Child.Ran ran = Child.run(300, "sleep", "5");
        assertNull(ran.exit);
        assertEquals("did not finish within 300 ms", ran.failure);
        assertTrue(msSince(started) + " ms", msSince(started) < 2_000);
    }

    @Test
    public void aChildOfItsOwnHoldingThePipesDoesNotHoldTheRun() {
        // A script's own child lives on when the script is ended (Process
        // destroy ends the child alone), and holds stdout: the run ends at
        // the cap all the same.
        long started = System.nanoTime();
        Child.Ran ran = Child.run(300, sh("sleep 5; echo 1"));
        assertNull(ran.exit);
        assertEquals("did not finish within 300 ms", ran.failure);
        assertTrue(msSince(started) + " ms", msSince(started) < 2_500);
    }

    @Test
    public void outputHeldOpenPastTheEndIsNoValue() {
        // Exited 0, a child it left behind still holding stdout: what it
        // printed is not known whole. The shell outlives the first read by a
        // second, not the 300 ms first tried: one that ends before it is
        // read as the process reaper left the pipe (Child, "Output held
        // open") - which failed this test once in a full run (2026-12-07)
        // when it ended at once. A second, then OUTPUT_END_MS's second.
        long started = System.nanoTime();
        Child.Ran ran = Child.run(10_000, sh("echo 1; sleep 4 & sleep 1"));
        assertNull(ran.exit);
        assertEquals("exit 0, its output held open past its end", ran.failure);
        assertTrue(msSince(started) + " ms", msSince(started) < 3_000);
    }

    @Test
    public void aChildThatLivesOnPastItsEndIsNotWaitedFor() {
        // It ignores SIGTERM, which is all Process.destroy sends (on Android
        // destroyForcibly too): the run ends at the cap all the same, where a
        // waitFor() after the kill waited for it (review round 2).
        long started = System.nanoTime();
        Child.Ran ran = Child.run(300, sh("trap '' TERM; sleep 4"));
        assertNull(ran.exit);
        assertEquals("did not finish within 300 ms", ran.failure);
        assertTrue(msSince(started) + " ms", msSince(started) < 2_000);
    }

    @Test
    public void aToolThatCannotRunSaysSo() {
        Child.Ran ran = Child.run(10_000, "/nonexistent/cmd", "settings");
        assertNull(ran.exit);
        assertTrue(ran.failure, ran.failure.startsWith("could not run: "));
    }

    @Test
    public void stderrIsKeptToItsStart() {
        Child.Ran ran = Child.run(10_000, sh("head -c 40000 /dev/zero | tr '\\0' e >&2"));
        assertEquals(Integer.valueOf(0), ran.exit);
        assertEquals(16 * 1024, ran.err.length());
    }
}
