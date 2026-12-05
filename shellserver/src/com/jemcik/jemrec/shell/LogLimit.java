package com.jemcik.jemrec.shell;

/**
 * One kind of log line, said at most once in [gapMs], with how many there
 * have been: for what a client can cause in a loop - refusals, before the
 * proof and after, connections past the session limit, bare pings gone
 * before their answer (LoopbackServer). One per kind, as Linux's
 * printk_ratelimited keeps one per call site (include/linux/printk.h): one
 * shared by the refusals and the session limit let a refusal hide a dropped
 * connection's line, and its count mixed the two (review R36 of 1.14). On
 * SystemClock.elapsedRealtime, which starts at the boot: the first is said
 * even within [gapMs] of it. Plain Java, tested in ../tests (LogLimitTest).
 */
final class LogLimit {

    private final long gapMs;
    private long lastSaid;
    /** A long: an int would turn negative, and mute its kind, after 2^31. */
    private long count;

    LogLimit(long gapMs) {
        this.gapMs = gapMs;
        this.lastSaid = -gapMs;
    }

    /** One more at [now]: how many so far, if it is to be said now; 0 if not. */
    synchronized long count(long now) {
        count++;
        if (now - lastSaid < gapMs) {
            return 0;
        }
        lastSaid = now;
        return count;
    }
}
