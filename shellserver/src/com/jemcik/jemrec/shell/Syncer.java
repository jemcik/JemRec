package com.jemcik.jemrec.shell;

import java.io.IOException;
import java.util.function.LongSupplier;

/**
 * A recording's file put on the disk every few seconds while it is written,
 * and once at its end ({@link #look}; {@link #last} at the stop, {@link
 * #finish} for an encoder that ended before it), so a phone that loses
 * power or crashes mid-call keeps the call up to a few seconds before.
 *
 * WHY. Nothing synced the recorder's file, and Android leaves what is written
 * to the kernel: AOSP's init.rc (android15-release) sets userdata's f2fs
 * checkpoint to 200 s and warns that this "may bring userdata loss, if they
 * are not aware of using fsync()/sync() to prepare sudden power-cut". On the
 * Android 17 AVD, 2026-12-01, a check run's cold boot mid-call left the
 * file's last 1464 bytes as zeros, saved as 122 empty Opus packets
 * (tmp/torn-tail/PLAN.md). BCR syncs its recording once, at its end; no other
 * recorder read syncs while it records.
 *
 * Plain Java, its clock and its sync given: tested off the phone (SyncerTest).
 */
final class Syncer {

    /** How often a recording is synced while it is written. A call's audio at
     *  32 kbps is about 20 KB in that time. */
    static final long EVERY_MS = 5_000L;

    interface Sync {
        void sync() throws IOException;
    }

    private final Sync sync;
    private final LongSupplier clock;
    private long last;
    private int syncs;
    private long longestMs = -1;
    private int failures;
    private String firstFailure = "";
    /** The file closed ({@link #last}): nothing more to sync. */
    private boolean closed;

    Syncer(Sync sync, LongSupplier clock) {
        this.sync = sync;
        this.clock = clock;
        this.last = clock.getAsLong();
    }

    /** Looked at each second while the recording is written: a sync once
     *  {@link #EVERY_MS} have passed since the last. */
    synchronized void look() {
        if (!closed && clock.getAsLong() - last >= EVERY_MS) {
            syncNow();
        }
    }

    /** The encoder ended early, the call still up: what it wrote, synced
     *  then rather than at the stop. Nothing once the stop has closed the
     *  file. */
    synchronized void finish() {
        if (!closed) {
            syncNow();
        }
    }

    /**
     * The stop's: the last sync, then [close] - the file's - under the same
     * lock, after which a look or a finish does nothing.
     *
     * WHY UNDER THE LOCK. The watch's own finish for an encoder that ended
     * early checks the stop, then syncs: a stop that came between the two,
     * and closed the file, left it syncing a closed descriptor - a failure
     * counted that was none, in the stop's line if it came before the line
     * was written (review round 2 of 1.13.5, L5: read in the code, never seen
     * in a run). Joining the watch's thread instead would be a wait with a
     * cap in the stop, and a race no test off the phone can make; here the
     * lock the sync already holds closes it (SyncerTest).
     */
    synchronized void last(Runnable close) {
        if (!closed) {
            syncNow();
            closed = true;
            close.run();
        }
    }

    private void syncNow() {
        long from = clock.getAsLong();
        try {
            sync.sync();
            syncs++;
        } catch (IOException | RuntimeException e) {
            // Said once, at the end (words): a full phone or a failing disk
            // fails every one the same way, and the recording goes on.
            if (failures++ == 0) {
                firstFailure = String.valueOf(e);
            }
        }
        long now = clock.getAsLong();
        longestMs = Math.max(longestMs, now - from);
        last = now;
    }

    /** What the syncs came to, for the recorder's log at the end. */
    synchronized String words() {
        String said = syncs + " sync(s), the longest " + Math.max(0, longestMs) + " ms";
        return failures == 0 ? said : said + "; " + failures + " failed, first: " + firstFailure;
    }

    synchronized int syncs() {
        return syncs;
    }

    synchronized int failures() {
        return failures;
    }
}
