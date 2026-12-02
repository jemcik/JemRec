package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The app's call tracker's picture of apps' own calls, taken in place of
 *  Telecom's list only if told since the mode changed, and only where it can
 *  say (AppCallPicture). */
public class AppCallPictureTest {

    private long now = 10_000L;
    private int slept;

    @Test
    public void aPictureSinceTheChangeIsTaken() {
        AppCallPicture p = new AppCallPicture();
        p.received(1, 0, 1, 10_000L);
        assertEquals(AppCallPicture.Told.IN_FRONT, p.since(9_500L));
        p.received(0, 0, 0, 10_400L);
        assertEquals(AppCallPicture.Told.NONE_IN_FRONT, p.since(9_500L));
        // Held calls are no call in front either.
        p.received(0, 0, 2, 10_500L);
        assertEquals(AppCallPicture.Told.NONE_IN_FRONT, p.since(9_500L));
        assertEquals("2 app calls, 0 in front, 0 ringing", p.words());
    }

    @Test
    public void aPictureFromBeforeTheChangeIsNot() {
        AppCallPicture p = new AppCallPicture();
        p.received(0, 0, 0, 9_000L);
        assertEquals(AppCallPicture.Told.NOTHING_SINCE, p.since(9_500L));
        assertEquals(AppCallPicture.Told.NOTHING_SINCE, new AppCallPicture().since(0L));
    }

    @Test
    public void aRingingCallAloneCannotBeTold() {
        // RINGING to the tracker may be ANSWERED in Telecom's list, which
        // counted it in front: the list says.
        AppCallPicture p = new AppCallPicture();
        p.received(0, 1, 1, 10_000L);
        assertEquals(AppCallPicture.Told.CANNOT_SAY, p.since(9_500L));
        assertNull(p.await(9_500L, 2_500L, () -> now, ms -> slept += ms));
        assertEquals("the list at once, no wait", 0, slept);
        // One in front besides: in front whatever the ringing one is.
        p.received(1, 1, 2, 10_100L);
        assertEquals(AppCallPicture.Told.IN_FRONT, p.since(9_500L));
    }

    @Test
    public void aPictureOfATrackerGoneQuietIsNotTaken() {
        // Made after the change, then the app went quiet - frozen, killed,
        // tracking switched off: the capture's look a few seconds on, at the
        // same change, and a look with no change known (0), read the list
        // (review round 1).
        AppCallPicture p = new AppCallPicture();
        p.received(0, 0, 0, 10_000L);
        now = 13_000L;
        assertNull(p.await(9_500L, 2_500L, () -> now, ms -> slept += ms));
        assertNull(p.await(0L, 2_500L, () -> now, ms -> slept += ms));
        assertEquals("no wait for a tracker gone quiet", 0, slept);
    }

    @Test
    public void theTrackerTellsForLiveMsAfterItsLastPicture() {
        AppCallPicture p = new AppCallPicture();
        assertFalse(p.live(10_000L));
        p.received(0, 0, 0, 10_000L);
        assertTrue(p.live(10_000L + AppCallPicture.LIVE_MS));
        assertFalse(p.live(10_001L + AppCallPicture.LIVE_MS));
    }

    @Test
    public void noTrackerTellingIsNoWait() {
        // Tracking off: the list at once, as before 1.13.5.
        AppCallPicture p = new AppCallPicture();
        assertNull(p.await(9_000L, 2_500L, () -> now, ms -> slept += ms));
        assertEquals(0, slept);
    }

    @Test
    public void theNextPictureIsWaitedForWhileTheTrackerTells() {
        AppCallPicture p = new AppCallPicture();
        p.received(0, 0, 0, 9_800L);
        // The mode changed at 10 000; the tracker's next picture comes 600 ms on.
        Boolean told = p.await(10_000L, 2_500L, () -> now, ms -> {
            slept += ms;
            now += ms;
            if (now >= 10_600L) {
                p.received(1, 0, 1, now);
            }
        });
        assertEquals(Boolean.TRUE, told);
        assertEquals(600, slept);
    }

    @Test
    public void aWaitEndsAtItsTime() {
        // The main looper's short wait: no picture since, the tracker still
        // telling - the list after 100 ms.
        AppCallPicture p = new AppCallPicture();
        p.received(0, 0, 0, 9_800L);
        assertNull(p.await(10_000L, 100L, () -> now, ms -> {
            slept += ms;
            now += ms;
        }));
        assertEquals(100, slept);
    }

    @Test
    public void aTrackerThatStopsTellingIsNotWaitedForToTheEnd() {
        AppCallPicture p = new AppCallPicture();
        p.received(0, 0, 0, 9_000L);
        Boolean told = p.await(10_000L, 5_000L, () -> now, ms -> {
            slept += ms;
            now += ms;
        });
        assertNull(told);
        // Still live at 2.5 s exactly (11 500 ms), quiet one 50 ms step on.
        assertEquals("waited until it went quiet, past 2.5 s after its last", 1_550, slept);
    }
}
