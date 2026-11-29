package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

/** A capture outside a call's recording gives way to the call (1.13.1). */
public class SideCaptureTest {

    @Test
    public void onlyWithNoCallUpAndNoneRecorded() {
        assertTrue(CallDecisions.sideCaptureAllowed(false, false));
        assertFalse(CallDecisions.sideCaptureAllowed(true, false));
        assertFalse(CallDecisions.sideCaptureAllowed(false, true));
        assertFalse(CallDecisions.sideCaptureAllowed(true, true));
    }

    /** Whichever comes first, the owner's stopWith or the call's end, the
     *  capture is stopped - by both, maybe: its stop is idempotent - and the
     *  call goes on once it is released. */
    @Test
    public void endingStopsItAndWaitsForItsRelease() throws Exception {
        SideCapture side = new SideCapture("a test capture");
        AtomicInteger stops = new AtomicInteger();
        CountDownLatch stopped = new CountDownLatch(1);
        // The owner's capture thread: stopped, it releases its capture.
        Thread owner = new Thread(() -> {
            side.stopWith(() -> {
                stops.incrementAndGet();
                stopped.countDown();
            });
            try {
                stopped.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            side.released();
        });
        owner.start();
        assertTrue(side.end(SideCapture.END_WAIT_MS));
        assertTrue(side.ended());
        owner.join();
        assertTrue(stops.get() >= 1);
    }

    /** Ended between the claim and the start: stopped as it says how. */
    @Test
    public void endedBeforeItRunsIsStoppedAsItStarts() {
        SideCapture side = new SideCapture("a test capture");
        assertFalse(side.end(0));
        AtomicInteger stops = new AtomicInteger();
        side.stopWith(stops::incrementAndGet);
        assertEquals(1, stops.get());
        assertTrue(side.ended());
    }

    /** One that will not let go: the call waits no longer than END_WAIT_MS. */
    @Test
    public void aCaptureThatWillNotLetGoHoldsTheCallUpOnlySoLong() {
        SideCapture side = new SideCapture("a stuck capture");
        side.stopWith(() -> { });
        long began = System.nanoTime();
        assertFalse(side.end(50));
        long tookMs = (System.nanoTime() - began) / 1_000_000;
        assertTrue("waited " + tookMs + " ms", tookMs >= 40 && tookMs < 1_000);
    }

    /** Two that will not let go share the one wait: the call is held up
     *  once, not once for each. */
    @Test
    public void twoThatWillNotLetGoShareTheOneWait() {
        SideCapture a = new SideCapture("one");
        SideCapture b = new SideCapture("two");
        long began = System.nanoTime();
        java.util.List<SideCapture> held = SideCapture.endAll(java.util.Arrays.asList(a, b), 200);
        long tookMs = (System.nanoTime() - began) / 1_000_000;
        assertEquals(java.util.Arrays.asList(a, b), held);
        assertTrue("waited " + tookMs + " ms", tookMs >= 190 && tookMs < 390);
        assertTrue(a.ended() && b.ended());
    }

    /** One let go, one did not: only the one held is named. */
    @Test
    public void endAllNamesOnlyTheOnesThatHeldOn() {
        SideCapture gone = new SideCapture("gone");
        gone.released();
        SideCapture stuck = new SideCapture("stuck");
        assertEquals(java.util.Collections.singletonList(stuck),
                SideCapture.endAll(java.util.Arrays.asList(gone, stuck), 20));
    }

    /** Released already - it ended on its own: no wait at all. */
    @Test
    public void oneAlreadyReleasedEndsAtOnce() {
        SideCapture side = new SideCapture("a finished capture");
        side.released();
        assertTrue(side.end(SideCapture.END_WAIT_MS));
    }
}
