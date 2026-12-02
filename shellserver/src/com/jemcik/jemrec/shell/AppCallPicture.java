package com.jemcik.jemrec.shell;

import java.util.function.LongSupplier;

/**
 * What the app's call tracker sees of apps' own calls - self-managed ones:
 * WhatsApp, Meet - told each second while Telecom keeps the tracker bound,
 * and at each change (Wire.COMMAND_APP_CALLS; the app's AppCalls, 1.13.5).
 * In place of Telecom's list (`dumpsys telecom`) where Telecom says an app is
 * in a call (Platform.appCallOfItsOwn): a stale yes cost a dump a second,
 * about 40-50 ms of CPU, on a Galaxy S23 (2026-12-01, tmp/torn-tail/PLAN.md,
 * option C).
 *
 * Taken only if made at or after the audio mode changed - the app's own
 * stamp, SystemClock.elapsedRealtime, the same clock in both processes: a
 * picture from before can miss an app's call that took the mode just then.
 * And only while the tracker is telling (exact call tracking on and
 * allowed, a picture within LIVE_MS): a picture of a tracker gone quiet -
 * the app frozen, killed or switched off mid-call - is never taken, however
 * new it was at the mode's change (review round 1). Otherwise Telecom's list,
 * as before, with no wait added.
 *
 * Plain Java, its clock and its sleep given: tested off the phone
 * (AppCallPictureTest).
 */
final class AppCallPicture {

    /** The app tells each second; past this, the tracker is not telling. */
    static final long LIVE_MS = 2_500L;

    private static final long STEP_MS = 50L;

    static final AppCallPicture CURRENT = new AppCallPicture();

    interface Sleep {
        void ms(long ms) throws InterruptedException;
    }

    private long receivedAt = -1L;
    private int inFront;
    private int ringing;
    private int total;

    /** A picture: the apps' calls in front, those ringing - which may be
     *  ANSWERED, a state the tracker is shown as RINGING - and all of them,
     *  made at [atMs] (the app's SystemClock.elapsedRealtime). */
    synchronized void received(int inFront, int ringing, int total, long atMs) {
        this.inFront = inFront;
        this.ringing = ringing;
        this.total = total;
        this.receivedAt = atMs;
    }

    /** What a picture can say. */
    enum Told { NOTHING_SINCE, CANNOT_SAY, IN_FRONT, NONE_IN_FRONT }

    /**
     * What the picture told at or after [notBeforeMs] says. CANNOT_SAY where
     * none is in front but one rings: Telecom shows an in-call service an
     * ANSWERED call as RINGING (ParcelableCallUtils.getParcelableState,
     * android17-release, read 2026-12-01), and its list - which names
     * ANSWERED - counted such a call in front (Checks.appCallInFront).
     */
    synchronized Told since(long notBeforeMs) {
        if (receivedAt < 0 || receivedAt < notBeforeMs) {
            return Told.NOTHING_SINCE;
        }
        if (inFront > 0) {
            return Told.IN_FRONT;
        }
        return ringing > 0 ? Told.CANNOT_SAY : Told.NONE_IN_FRONT;
    }

    /** Whether the tracker is telling: a picture within LIVE_MS. */
    synchronized boolean live(long nowMs) {
        return receivedAt >= 0 && nowMs - receivedAt <= LIVE_MS;
    }

    /** The last picture, for the log: "1 app call, 1 in front, 0 ringing". */
    synchronized String words() {
        return total + (total == 1 ? " app call, " : " app calls, ") + inFront + " in front, " + ringing + " ringing";
    }

    /**
     * Whether an app's call is in front, by a picture told at or after
     * [notBeforeMs], waited for [waitMs] at most - only while the tracker is
     * telling; null where none came or it cannot say (Telecom's list then,
     * as before 1.13.5).
     */
    @Nullable Boolean await(long notBeforeMs, long waitMs, LongSupplier clock, Sleep sleep) {
        long end = clock.getAsLong() + waitMs;
        while (true) {
            long now = clock.getAsLong();
            if (!live(now)) {
                return null;
            }
            switch (since(notBeforeMs)) {
                case IN_FRONT:
                    return Boolean.TRUE;
                case NONE_IN_FRONT:
                    return Boolean.FALSE;
                case CANNOT_SAY:
                    return null;
                case NOTHING_SINCE:
                default:
                    break;
            }
            if (now >= end) {
                return null;
            }
            try {
                sleep.ms(Math.min(STEP_MS, end - now));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
    }
}
