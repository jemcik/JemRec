package com.jemcik.jemrec.shell;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A capture this recorder opens outside a call's recording: the self-test's
 * (Commands 'R') and the greeting take (Greeting). Never beside a call's own:
 * on a OnePlus 12 a second voice capture open beside a call's made the
 * recording lose its owner's side, with no error anywhere (CallVault, A/B on
 * real calls, 2026-08-23). Android's own rule is that the call always
 * receives audio (developer.android.com, Sharing audio input) - the loss is
 * the vendor's, and measured. So one is refused while a call is up or
 * recorded (CallDecisions.sideCaptureAllowed, Calls.claimSideCapture), and a
 * call's recording that starts while one is open ends it first, its capture
 * released, before the call's opens (Calls.onCallStart, and beginRecording
 * for a recording asked for later) - the call never waits more than
 * END_WAIT_MS for them all. Until 1.13.1 the self-test refused
 * only at its start, and the take not at all (1.13's review).
 *
 * The owner says how it is stopped once its capture runs (stopWith), and that
 * its capture is released (released) - always, in a finally, after the
 * release, a capture that never opened included. Plain Java (SideCaptureTest).
 */
final class SideCapture {

    /** The longest a call's recording waits for a side capture to let go. */
    static final long END_WAIT_MS = 1_000L;

    /** What it is, for the log: "the self-test's capture", "the greeting take". */
    final String what;

    private final CountDownLatch released = new CountDownLatch(1);
    private volatile boolean ended;
    private volatile @Nullable Runnable stopper;

    SideCapture(String what) {
        this.what = what;
    }

    /** How its capture is stopped, once it runs. Ended already - a call came
     *  between the claim and the start - it is stopped at once. */
    void stopWith(Runnable stop) {
        stopper = stop;
        if (ended) {
            stop.run();
        }
    }

    /** Ended for a call: the owner opens nothing more, and stops. */
    boolean ended() {
        return ended;
    }

    /** Its capture is released, or was never opened. */
    void released() {
        released.countDown();
    }

    /** Ended for a call that begins: stopped now, its release waited for
     *  next (awaitReleased) - every side capture is stopped before any is
     *  waited for, so two share the call's one wait. */
    void stop() {
        ended = true;
        Runnable stop = stopper;
        if (stop != null) {
            stop.run();
        }
    }

    /** Whether its capture is released within [waitMs]. */
    boolean awaitReleased(long waitMs) {
        try {
            return released.await(Math.max(0, waitMs), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * [sides] all stopped, then each waited for until released, within one
     * [waitMs] for them all - the call's lock is held meanwhile, so two must
     * not take twice as long. The ones that did not let go in time.
     */
    static java.util.List<SideCapture> endAll(java.util.List<SideCapture> sides, long waitMs) {
        for (SideCapture side : sides) {
            side.stop();
        }
        long deadline = System.nanoTime() / 1_000_000 + waitMs;
        java.util.List<SideCapture> held = new java.util.ArrayList<>();
        for (SideCapture side : sides) {
            if (!side.awaitReleased(deadline - System.nanoTime() / 1_000_000)) {
                held.add(side);
            }
        }
        return held;
    }

    /** Stopped, and waited for until released, at most [waitMs]: whether it
     *  let go in time. The call's capture opens either way. */
    boolean end(long waitMs) {
        stop();
        return awaitReleased(waitMs);
    }
}
