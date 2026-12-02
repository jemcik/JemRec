package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import org.junit.Test;

/** A recording's file synced every few seconds and at its end (Syncer). */
public class SyncerTest {

    private long now = 1_000L;
    private int synced;

    private Syncer syncer() {
        return new Syncer(() -> synced++, () -> now);
    }

    @Test
    public void syncedOnlyOnceTheIntervalHasPassed() {
        Syncer syncer = syncer();
        for (int s = 1; s <= 4; s++) {
            now += 1_000L;
            syncer.look();
        }
        assertEquals(0, synced);
        now += 1_000L;
        syncer.look();
        assertEquals(1, synced);
        now += 1_000L;
        syncer.look();
        assertEquals("counted from the last sync, not the first", 1, synced);
    }

    @Test
    public void aMinuteOfLooksSyncsTwelveTimes() {
        Syncer syncer = syncer();
        for (int s = 1; s <= 60; s++) {
            now += 1_000L;
            syncer.look();
        }
        assertEquals(12, synced);
    }

    @Test
    public void theEndSyncsWhateverTheInterval() {
        Syncer syncer = syncer();
        now += 300L;
        syncer.finish();
        assertEquals(1, synced);
        assertEquals("1 sync(s), the longest 0 ms", syncer.words());
    }

    @Test
    public void theLongestSyncIsSaid() {
        long[] took = {40L};
        Syncer syncer = new Syncer(() -> now += took[0], () -> now);
        now += Syncer.EVERY_MS;
        syncer.look();
        took[0] = 120L;
        syncer.finish();
        assertEquals("2 sync(s), the longest 120 ms", syncer.words());
    }

    @Test
    public void aFailingSyncIsCountedSaidOnceAndTheRecordingGoesOn() {
        Syncer syncer = new Syncer(() -> {
            throw new IOException("EIO");
        }, () -> now);
        now += Syncer.EVERY_MS;
        syncer.look();
        now += Syncer.EVERY_MS;
        syncer.look();
        syncer.finish();
        assertEquals(3, syncer.failures());
        assertEquals(0, syncer.syncs());
        assertTrue(syncer.words(), syncer.words().endsWith("; 3 failed, first: java.io.IOException: EIO"));
    }

    @Test
    public void theStopSyncsThenClosesAndNothingSyncsAfter() {
        // A descriptor closed fails its sync, as FileDescriptor.sync does
        // (EBADF): the watch's finish after the stop's close counted one.
        boolean[] open = {true};
        int[] closes = {0};
        Syncer syncer = new Syncer(() -> {
            if (!open[0]) {
                throw new IOException("sync failed");
            }
            synced++;
        }, () -> now);
        syncer.last(() -> {
            assertEquals("synced before it is closed", 1, synced);
            open[0] = false;
            closes[0]++;
        });
        syncer.finish();
        now += Syncer.EVERY_MS;
        syncer.look();
        syncer.last(() -> closes[0]++);
        assertEquals(1, synced);
        assertEquals("closed once", 1, closes[0]);
        assertEquals("no sync of a closed file", 0, syncer.failures());
        assertEquals("1 sync(s), the longest 0 ms", syncer.words());
    }

    @Test
    public void anEarlyEndIsSyncedAndTheStopSyncsAgain() {
        Syncer syncer = syncer();
        syncer.finish();
        syncer.last(() -> { });
        assertEquals(2, synced);
    }

    @Test
    public void aFailureDoesNotHoldTheNextLookBack() {
        boolean[] fail = {true};
        Syncer syncer = new Syncer(() -> {
            if (fail[0]) {
                throw new IOException("EIO");
            }
            synced++;
        }, () -> now);
        now += Syncer.EVERY_MS;
        syncer.look();
        fail[0] = false;
        now += Syncer.EVERY_MS;
        syncer.look();
        assertEquals(1, synced);
    }
}
